# 구축, 재구축, 철거

bootstrap과 환경 스택을 처음 짓고, 다시 짓고, 철거하는 절차다. 환경 스택은 prod 하나다. staging은 2026-12-12 계정 이전 때
다시 짓지 않기로 했고(KAN-372) 코드는 KAN-379에서 지웠다. 다시 필요하면 아래 "staging 되살리기"를 따른다.

관련 코드:

- `../../infra/bootstrap/` (state 버킷, ECR, OIDC 공급자, 서비스 연결 역할, 음성 버킷 `voice.tf`, CloudTrail과 GuardDuty `audit.tf`)
- `../../infra/envs/prod/` (`main.tf`, `terraform.tfvars`, `backend.tf`, `outputs.tf`)
- `../../infra/modules/` (network, data, edge, fargate, ai-host, config, deploy, monitoring, slack-alerts, waf, ai-ami)
- `../../.github/workflows/deploy.yml` (Image Deploy, `DEPLOY_PAUSED`, verified 태그)
- `../../scripts/push-images.sh`, `../../scripts/publish-share-assets.sh`, `../../scripts/publish-well-known.sh`, `../../scripts/publish-privacy.sh`

실증 기록은 [docs/wiki/infra-history.md](../wiki/infra-history.md)의 KAN-140, KAN-165, KAN-36, KAN-201 항목에 있다.

## 사전 요건

- Terraform >= 1.11. S3 네이티브 잠금 `use_lockfile`은 1.10부터, write-only 인자 `value_wo`는 1.11부터다. envs는
  `required_version = ">= 1.11.0"`, bootstrap은 `">= 1.10.0"`이다. DynamoDB 잠금 테이블은 필요 없다.
- AWS CLI 프로파일(관리자 IAM 사용자 accentury_admin의 키, ap-northeast-2). Terraform 실행용이다. 배포 파이프라인은 이 프로파일이 아니라 GitHub
  OIDC 역할을 쓴다 (KAN-127, [github.md](github.md)).
- 선행 완료 상태: Route 53 호스팅 영역과 ACM 인증서 2장 (KAN-119). us-east-1 인증서는 CloudFront 뷰어 구간, 서울 인증서는
  ALB 오리진 구간(KAN-125)에 쓴다. 셋 다 Terraform이 소유하지 않고 data 소스로 조회만 한다. destroy에도 지워지지 않는다.
- 인증서 2장에는 태그 `accentury-role = wildcard`가 붙어 있어야 한다. 조회가 도메인 + 이 태그로 고정돼 있어서(apex 전용
  인증서가 추가돼도 잘못 잡히지 않게), 태그가 없으면 plan이 "empty result"로 실패한다. 인증서를 재발급하면 다시 붙인다.

  ```
  aws acm add-tags-to-certificate --region us-east-1      --certificate-arn <arn> --tags Key=accentury-role,Value=wildcard
  aws acm add-tags-to-certificate --region ap-northeast-2 --certificate-arn <arn> --tags Key=accentury-role,Value=wildcard
  ```

- ECR 이미지 (KAN-120): backend Fargate 태스크는 ARM64(Graviton, KAN-381)이고 ai 호스트(c7i.large)는 x86_64다. 그래서
  backend 이미지는 linux/amd64와 linux/arm64를 함께 담은 멀티 아키텍처 이미지이고 ai 이미지는 linux/amd64 하나다
  (`scripts/push-images.sh`의 `BACKEND_PLATFORMS`와 `PLATFORM`). 태스크나 호스트의 아키텍처가 이미지에 없으면 exec format error로
  바로 죽고, backend는 회로 차단기가 되돌린다 ([deploy.md "이미지 배포 파이프라인과 롤백"](deploy.md#이미지-배포-파이프라인과-롤백-kan-128)).
  ECR 리포지토리 자체는 bootstrap 스택이 소유한다. 실모델 베이스 이미지(`accentury/ai-model`)도 같은 이유로 linux/amd64여야
  한다. 이 리포지토리만 CI가 아니라 모델 담당이 직접 push한다 ([deploy.md "실모델 베이스 이미지 push"](deploy.md#실모델-베이스-이미지-push-kan-173), KAN-173).
- 첫 apply 전에 SSM `/accentury/{env}/IMAGE_TAG`가 있어야 한다 (KAN-165). fargate 모듈이 이 값을 태스크 정의 image에 읽으므로
  없으면 plan이 ParameterNotFound로 멈춘다. 이 파라미터는 Terraform 소유가 아니라 destroy 뒤에도 남는다. 새로 짓는
  환경에는 Dev 푸시의 러너 검증을 통과해 ECR에 `verified-<sha>` 태그가 붙은 SHA를 먼저 넣는다
  ([deploy.md "러너 검증과 verified 표시"](deploy.md#러너-검증과-verified-표시-kan-376)).

  ```
  aws ssm put-parameter --name /accentury/prod/IMAGE_TAG --type String --value <verified SHA>
  ```

## Terraform 작업 규칙

- 콘솔로 먼저 짓고 나중에 코드를 맞추는 순서는 금지다 (KAN-140). 리소스는 Terraform으로만 만든다.
- 모듈 `depends_on`은 쓰지 않는다. 모듈 안 data 소스까지 apply 시점으로 미뤄 user_data나 태스크 정의가 unknown이 되고,
  값 하나만 바뀌어도 인스턴스가 교체된다. 순서가 필요하면 출력값(이름 목록 등)을 참조해 의존을 만든다.
- 살아 있는 스택에서 보안 그룹을 갈아 끼울 때는 규칙의 참조를 새 그룹으로 먼저 apply한다. 옛 그룹을 참조하는 규칙이
  남아 있는 동안은 옛 그룹을 지울 수 없어 DependencyViolation으로 재시도만 반복한다(2026-09-02 ec2-sg 제거 때 실측, 그때는
  `aws ec2 modify-security-group-rules`로 참조를 먼저 바꿔 풀었다). 좁은 egress 규칙을 넣는 경우는
  [`waf-edge.md`](waf-edge.md)의 적용 순서를 따른다.
- 살아 있는 스택에서 보안 그룹 `description`을 바꾸지 않는다. 교체 강제 속성이고 이름이 고정이라 SG 교체가 RDS와 ASG 부착
  때문에 실패한다. alb, rds, ai SG description에 남은 "ec2-sg" 문구는 스택을 처음부터 지을 때 고친다.
- 변경을 미리 시험해 볼 환경이 없다. 이미지는 Dev 푸시의 러너 검증이 대신한다
  ([deploy.md "러너 검증과 verified 표시"](deploy.md#러너-검증과-verified-표시-kan-376)). 인프라 변경은 plan을 끝까지 읽은 뒤
  사용자가 적은 시간에 prod에 apply하고, 큰 변경은 단계마다 볼 것과 되돌리는 기준을 먼저 적어 둔다
  ([ai-host.md "내부 ALB에서 옮기는 순서"](ai-host.md#내부-alb에서-옮기는-순서-kan-381-한-번만)가 예다). WAF 규칙은 prod에서
  규칙별 변수(예: `waf_ip_reputation_enforce`)로 Count 관찰한 뒤 Block으로 바꾸고(prod에서 `waf_enforce`를 내리면 이미 Block인 규칙까지 풀린다,
  [waf-edge.md "Count 관찰 후 Block 전환"](waf-edge.md#count-관찰-후-block-전환)), AI 호스트 AMI는 prod의 instance refresh로
  바꾼다. 새 인스턴스를 먼저 띄우고, 그 인스턴스가 시작 수명 주기 훅 `ai-ready`를 완료해 InService가 될 때까지 옛 인스턴스가
  서비스한다 ([ai-host.md "AMI 갱신과 무중단 교체"](ai-host.md#ami-갱신과-무중단-교체-kan-246)).

## 구축 절차

### 0. bootstrap (계정에 한 번만)

state 버킷은 Terraform state를 담을 곳이라 처음에는 자기 자신을 원격 state로 만들 수 없다 (닭과 달걀). 지금은 그 버킷의
`bootstrap/terraform.tfstate`에 state가 있다 (`backend.tf`, KAN-245). envs와 똑같이 `terraform init`만 하면 원격 state를
읽는다. 버킷부터 다시 만들어야 하는 계정에서는 `backend.tf`를 잠시 빼고 로컬로 apply한 뒤 `terraform init -migrate-state`로
되돌린다.

```
cd infra/bootstrap
terraform init
terraform plan
terraform apply
```

생성물:

| 리소스 | 비고 |
| --- | --- |
| `accentury-tfstate-<account_id>` 버킷 | 버전 관리, 암호화, 퍼블릭 차단, 이전 버전 30일 만료, TLS 강제 정책 (KAN-242). `prevent_destroy` |
| 음성 전용 버킷 `accentury-voice-<account_id>` | KAN-269. 버전 관리, 암호화, 퍼블릭 차단, 만료 규칙 없음, TLS 강제와 객체 읽기 주체 제한 정책. `prevent_destroy`, `force_destroy` 없음. envs/*가 이 버킷에 쓰므로 bootstrap apply가 먼저다 ([secrets-ssm.md "음성 전용 S3"](secrets-ssm.md#음성-전용-s3-kan-269)) |
| ECR `accentury/backend`, `accentury/ai`, `accentury/ai-model` | IMMUTABLE. 라이프사이클: 태그 없는 이미지 1일. backend와 ai는 `verified-` 태그가 붙은 이미지 최근 20개(빌드 20번)를 남기고, 그 밖의 태그 있는 이미지는 모든 이미지를 센 최근 10개 항목 안에 들 때만 남긴다. ai-model은 다시 만들 수 없어 개수로 지우지 않는다. 롤백이 이전 SHA를 다시 당기므로 prod 이미지와 그 직전 이미지가 남아 있어야 한다 |
| GitHub Actions OIDC 공급자 `token.actions.githubusercontent.com` | KAN-127. 계정에 1개뿐이라 여기서 만든다. envs/*의 deploy 모듈이 data 소스로 조회하므로 bootstrap apply가 먼저다 |
| ECS 서비스 연결 역할 `AWSServiceRoleForECS` | KAN-165. 계정에 1개뿐이다. 없으면 envs apply의 클러스터 생성이 실패한다 |
| `AWSServiceRoleForApplicationAutoScaling_ECSService` | KAN-168. backend 오토스케일링의 scalable target 등록에 필요했다. KAN-381에서 오토스케일링을 걷어 내 envs는 더 쓰지 않지만 bootstrap에 남아 있다 |
| CloudTrail trail `accentury-account-audit`, 로그 버킷 `accentury-cloudtrail-<account_id>`, GuardDuty detector | KAN-245 ([waf-edge.md "전송 구간과 엣지 보안"](waf-edge.md#전송-구간과-엣지-보안-kan-245)) |

세 리포지토리(`accentury/backend`, `accentury/ai`, `accentury/ai-model`)는 모두 `ecr.tf`가 처음 만든다. 옛 계정에서 배포용 둘을
흡수하던 import 블록은 새 계정 이전(2026-12, KAN-373) 때 지웠다. 콘솔에서 먼저 만든 리포지토리가 있거나 state를 잃었으면 apply가
`RepositoryAlreadyExistsException`으로 실패하므로, 그 리포지토리를 먼저 state로 가져온다. 라이프사이클 정책은 가져오지 않아도
apply가 코드 값으로 덮어쓴다(PutLifecyclePolicy는 만들기와 고치기를 겸한다).

```
terraform import 'aws_ecr_repository.this["accentury/backend"]' accentury/backend
terraform import 'aws_ecr_repository.this["accentury/ai"]' accentury/ai
terraform import 'aws_ecr_repository.this["accentury/ai-model"]' accentury/ai-model
```

버킷이 이미 있는데 state를 잃었다면:

```
terraform import aws_s3_bucket.tfstate accentury-tfstate-<account_id>
```

### 1. prod

```
aws ssm put-parameter --name /accentury/prod/IMAGE_TAG --type String --value <verified SHA>   # 사전 요건
cd infra/envs/prod
terraform init
terraform plan
terraform apply
```

첫 apply 후 확인:

- `terraform plan` 재실행이 "No changes"인가 (KAN-140 AC).
- 잠금 동작: 터미널 2개에서 동시에 `terraform apply`를 걸면 뒤쪽이 state lock 오류로 거부되는가 (KAN-140 AC).
- backend 서비스 (KAN-165): apply 자체가 서비스 안정(태스크 RUNNING + healthy)까지 기다린다 (`wait_for_steady_state`). 그래도
  확인한다.

  ```
  aws ecs describe-services --cluster "$(terraform output -raw ecs_cluster_name)" --services backend \
    --query 'services[0].[runningCount,deployments[0].rolloutState,taskDefinition]' --output text
  aws elbv2 describe-target-health --target-group-arn <대상 그룹 arn>   # 태스크 IP 하나가 healthy
  ```

- backend 태스크 수 (KAN-381): 서비스 desired가 1이고 오토스케일링 대상이 없다. KAN-168의 오토스케일링(1~3)은 걷어 냈다.

- ai 호스트 (KAN-36, KAN-381): ASG에 인스턴스 1대가 InService이고, 프라이빗 영역의 `ai.accentury.internal`이 그 인스턴스의
  사설 IP를 가리키는 일반 A 레코드(TTL 10)인지. 레코드는 Terraform이 아니라 인스턴스가 health 200을 본 뒤 쓴다 - 새 인스턴스가
  준비되기까지 약 3분 20초 걸린다 (docker 설치 + 이미지 pull + 모델 적재, 실측은 history의 KAN-201 항목). ASG를 처음 만드는 apply에서는
  시작 수명 주기 훅이 ASG 뒤에 생겨 첫 인스턴스가 훅 없이 InService가 된다 - 정상이다 ([ai-host.md "이름 등록과 교체"](ai-host.md#이름-등록과-교체-kan-381)).

  ```
  aws autoscaling describe-auto-scaling-groups --auto-scaling-group-names "$(terraform output -raw ai_asg_name)" \
    --query 'AutoScalingGroups[0].Instances[].[InstanceId,LifecycleState,HealthStatus]' --output table
  aws route53 list-resource-record-sets --hosted-zone-id "$(terraform output -raw private_zone_id)" \
    --query "ResourceRecordSets[?Type=='A'].[Name,TTL,ResourceRecords[0].Value]" --output table
  aws autoscaling describe-lifecycle-hooks --auto-scaling-group-name "$(terraform output -raw ai_asg_name)" \
    --query 'LifecycleHooks[].[LifecycleHookName,HeartbeatTimeout,DefaultResult]' --output table
  ```

- 음성 전용 S3 (KAN-201, KAN-269): 버킷은 bootstrap이 만든다. **bootstrap apply가 이 apply보다 먼저다.** 여기서는
  버킷이 있고 퍼블릭 액세스가 차단됐는지, 두 파라미터가 생겼는지 본다. **이 apply가 backend 코드 배포보다 먼저다.** 태스크
  정의 secrets에 `ACCENTURY_TRAINING_BUCKET`과 `ACCENTURY_TRAINING_KEYPREFIX`가 늘어 apply가 태스크 정의를 새 리비전으로 갈고,
  그 파라미터가 없으면 파이프라인의 리비전 등록이 실패한다 (KAN-132 교훈, [secrets-ssm.md "음성 전용 S3"](secrets-ssm.md#음성-전용-s3-kan-269)).

  ```
  aws s3api get-public-access-block --bucket "$(terraform output -raw training_bucket)"
  aws s3api get-bucket-versioning --bucket "$(terraform output -raw training_bucket)"      # Status = Enabled
  aws ssm get-parameters-by-path --path /accentury/prod --query "Parameters[?contains(Name, 'TRAINING')].[Name,Value]" --output table
  ```

### 2. apply 뒤 남는 수동 단계

새로 짓거나 다시 지은 환경마다 아래를 한다. Terraform이 만들지 않는 것들이라 apply만으로는 생기지 않는다.

1. **자리 표시 시크릿을 실제 값으로 넣는다.** config 모듈은 사람만 아는 외부 시크릿 5종(카카오 Admin 키, 후기 슬랙 웹훅,
   네이버 Client Secret, 애플 p8 개인 키, Gemini API 키)을 자리 표시 값으로 만든다. 그 값인 동안 해당 기능만 꺼지거나 401,
   503이다. 넣는 명령과 재기동 순서는 [secrets-ssm.md "재구축 뒤 넣는 시크릿 5종"](secrets-ssm.md#재구축-뒤-넣는-시크릿-5종)에 있다.
2. 이미지 태그 반영: backend 태스크는 apply 시점의 SSM `IMAGE_TAG`로 이미 떠 있다. ai 호스트는 같은 태그를 읽어 첫 부팅에
   기동한다. 다른 SHA를 반영하려면 Actions "Image Deploy"를 Release 브랜치에서 environment `prod`로, `image_tag`에 verified
   SHA를 넣어 수동 실행한다. SSM 갱신, ai 호스트 reload, backend 리비전 배포를 한 번에 한다
   ([deploy.md "이미지 배포 파이프라인과 롤백"](deploy.md#이미지-배포-파이프라인과-롤백-kan-128)).
3. GitHub environment 변수 6개를 apply 출력으로 채운다 ([github.md "environment 변수"](github.md#environment-변수)). Server의
   prod environment에는 `AWS_DEPLOY_ROLE_ARN`(출력 `github_deploy_role_arn`)과 `APP_DOMAIN`, build environment에는
   `AWS_BUILD_ROLE_ARN`(출력 `github_build_role_arn`, KAN-376), App의 prod environment에는 `AWS_WEB_DEPLOY_ROLE_ARN`(출력
   `github_web_deploy_role_arn`), `WEB_BUCKET`, `CLOUDFRONT_DISTRIBUTION_ID`다 (KAN-306). 역할 변수는 역할마다 이름이 다르지만
   맞는 변수에 다른 출력의 ARN을 넣는 값 혼동은 막지 못하고, 그때는 Not authorized로 실패한다 (github.md "environment 변수"의
   확인 순서). 비어 있으면 Server `deploy.yml`의 deploy job과 App `web-deploy.yml`은 "environment 변수 확인" 스텝이 이름을 찍고
   실패하고, Server `deploy.yml`의 build job, verify job과 `e2e-smoke.yml`은 자격 증명 오류로 실패한다. 그 뒤 웹 번들은
   Accentury_App 레포의 Web Deploy 워크플로가 올린다 (KAN-127).
4. **등급 공유 이미지 5장을 올린다** (KAN-132). `scripts/publish-share-assets.sh <env>`를 환경마다 한 번 돌린다. backend는 SSM
   `ACCENTURY_RESULT_ASSETBASEURL`(= `https://<도메인>/share`)에 등급 code를 붙여 `/result`의 `share.imageUrl`을 만들므로, 버킷에
   `share/<code>.png`가 없으면 결과 화면과 카카오 카드의 이미지가 깨진다. 캐릭터가 바뀌면 다시 돌린다. 서버 배포는 없다
   ([deploy.md "등급 공유 이미지"](deploy.md#등급-공유-이미지-kan-132)).
5. **개인정보처리방침을 게시한다** (KAN-133). `scripts/publish-privacy.sh <env>`를 환경마다 한 번 돌린다. 웹 버킷의
   `privacy.html` 객체 하나라 apply로도, 웹 배포로도 생기지 않는다. 확장자 없는 `/privacy`는 SPA 재작성 함수가 앱 화면으로
   돌리므로 주소는 `/privacy.html`이다. 본문이 바뀌면 다시 돌린다 (자세한 것은 `infra/privacy/README.md`).
6. **SNS 이메일 구독을 확인한다** (KAN-134). apply 직후 수신함에 AWS 확인 메일이 오고, 링크를 누르기 전에는 경보가 울려도
   메일이 나가지 않는다. 확인 명령은 [alarms.md "수신 주소와 구독 확인"](alarms.md#수신-주소와-구독-확인)에 있다.
7. **App Link 검증 파일을 올린다** (KAN-32). `scripts/publish-well-known.sh <env>`를 환경마다 한 번 돌린다. 버킷 안의 객체
   2개라 apply만으로는 생기지 않는다. 서명 키나 애플 팀 ID가 바뀌면 다시 돌린다 (`infra/well-known/README.md`).
8. 철거 때 `DEPLOY_PAUSED`를 걸어 뒀으면 두 레포에서 지운다 (아래 철거 절).

## staging 되살리기

2026-10-14부터 계정 이전 전까지 staging은 쓰지 않는 동안 수동으로 꺼 두었다. 그 실측은
[infra-history.md](../wiki/infra-history.md#2026-10-14-staging-수동-정지-운영-시작)에 있고, 끄고 켜던 명령은
`git show e8a36da:docs/ops/teardown.md`의 "staging 끄기와 켜기" 절에 있다. 그 명령은 KAN-381 전 구성(backend 오토스케일링,
AI 대상 그룹) 기준이라 그대로는 맞지 않는다. staging이 다시 필요해지면 아래 순서로 되살린다.

1. staging 코드가 남아 있던 마지막 Dev 커밋(e8a36da)에서 두 디렉터리를 되살린다.

   ```
   git checkout e8a36da -- infra/envs/staging infra/well-known/staging
   ```

2. 옛 계정 값과 그 뒤 바뀐 것을 고친다.

   | 파일 | 고칠 것 |
   | --- | --- |
   | `infra/envs/staging/providers.tf` | provider 세 개의 `allowed_account_ids`가 옛 계정 `325771561913`이다. 새 계정 `668774618333`으로 바꾼다 |
   | `infra/envs/staging/backend.tf` | 옛 state 버킷 `accentury-tfstate-325771561913`은 옛 계정과 함께 없어졌다. `accentury-tfstate-668774618333`으로 바꾸고 key `envs/staging/terraform.tfstate`는 그대로 둔다 |
   | `infra/envs/staging/terraform.tfvars` | `domain`을 정한다(되살린 파일에는 옛 staging 도메인이 들어 있다). `ci_image_push = true`는 옛 승격 모델의 값이라 false로 바꾸고 `github_build_environment`는 넣지 않는다. 이미지는 prod 스택의 빌드 역할이 만든다(KAN-376). 나머지는 prod tfvars와 diff해 맞춘다 |
   | `infra/envs/staging/main.tf`, `variables.tf`, `outputs.tf` | e8a36da 시점에도 staging 파일은 prod보다 뒤처져 있었다(빌드 역할 배선 `github_build_environment`와 출력 `github_build_role_arn`이 없고, 번역 기록 읽기 주체가 옛 계정 사용자다). 지금 prod 것과 diff해 맞춘다 |
   | `infra/modules/network/variables.tf` | `env` 검증이 prod만 받는다(`contains(["prod"], var.env)`). 목록에 "staging"을 다시 넣는다 |
   | `scripts/publish-share-assets.sh`, `scripts/publish-privacy.sh`, `scripts/publish-well-known.sh` | 환경 `case`가 prod만 받는다. staging 도메인 줄을 다시 넣는다 |
   | `infra/modules/edge/spa-rewrite.test.mjs` | 검증 파일을 보는 환경 목록 `ENVS`가 prod뿐이다. "staging"을 더해야 되살린 검증 파일을 테스트가 본다 |
   | `.github/workflows/e2e-smoke.yml` | 수동 실행 선택지 `options`가 `[prod]`뿐이다. 원격 스모크를 staging에도 돌리려면 더한다 |

3. SSM `/accentury/staging/IMAGE_TAG`에 verified SHA를 먼저 넣고(위 "사전 요건") plan을 끝까지 읽은 뒤 apply한다. 나머지
   파라미터는 config 모듈이 `/accentury/prod`와 같은 이름으로 `/accentury/staging` 아래에 만든다.
4. 위 "apply 뒤 남는 수동 단계"의 1번(외부 시크릿 5종)과 4번에서 7번까지를 staging으로 밟는다. 2번과 3번은 아래 5번처럼
   파이프라인을 둘 때만 한다. 슬랙 `#infra-alerts`로 알림을 받으려면 prod 채널 설정에 staging 토픽을 붙인다
   ([alarms.md "다른 환경의 토픽 붙이기"](alarms.md#다른-환경의-토픽-붙이기)).
5. 배포 파이프라인으로 반영하려면 Server 레포에 GitHub `staging` environment(branch policy, 변수)를 다시 만들고 `deploy.yml`에
   그 갈래를 더한다. 지금 `deploy.yml`의 수동 실행 대상은 `build`와 `prod`뿐이다. 웹 번들도 App 레포가 staging environment를
   지운 뒤(KAN-378) Release에서 prod로만 배포하므로 App 레포에도 같은 일이 필요하다. 파이프라인 없이 손으로만 쓸 때는 둘 다
   만들지 않는다.

음성은 같은 음성 전용 버킷의 `staging/` 접두사 아래에 쌓인다. 그 접두사에는 2026-12 계정 이전 때 옛 계정에서 옮긴 객체가 이미
있다. 지우지 않는다.

## 철거 (teardown)

환경 스택은 `terraform destroy`로 제거한다. 호스팅 영역과 인증서는 data 참조라 삭제 대상에 포함되지 않는다 (KAN-140 AC).

```
cd infra/envs/prod
terraform destroy
```

destroy 전에:

- **prod는 번역 기록 버킷 때문에 그대로는 destroy가 실패한다.** `aws_s3_bucket.translation_records`(`accentury-translator-prompt-<account_id>`,
  KAN-266)는 `translation_records_enabled = true`(prod만)일 때 생기고 `prevent_destroy`라 plan 단계에서 막힌다. 기록은 다시 만들
  수 없으므로 버킷을 지우지 않는다. 그래도 환경을 철거해야 하면 사람이 판단해 그 버킷 관련 리소스(`aws_s3_bucket.translation_records`,
  `_versioning`, `_server_side_encryption_configuration`, `_public_access_block`, `aws_s3_bucket_policy.translation_records`)를
  `terraform state rm`으로 state에서 먼저 뺀 뒤 destroy한다. 버킷과 객체는 그대로 남는다.
- prod는 RDS 삭제 보호가 켜져 있다. 먼저 `terraform.tfvars`에서 `db_deletion_protection = false`로 바꿔 apply한 뒤 destroy한다.
  최종 스냅샷(`accentury-prod-final-<suffix>`)이 남는다. 접미사는 스택마다 다른 고정 난수라 재구축 후 다시 destroy해도 이름이
  충돌하지 않고, 남은 스냅샷은 필요 없어지면 콘솔에서 직접 지운다.
- prod를 철거하면 prod가 소유한 슬랙 Chatbot 채널 설정(`#infra-alerts`, `#daily-user`)도 함께 지워진다 (채널당 계정에 설정이
  하나뿐이라 prod가 갖는다).
  GuardDuty 결과 알림(KAN-310)도 규칙이 prod에 있어 함께 지워진다. prod를 다시 지으면 다시 생긴다.
- **destroy 직후 그 환경의 GitHub environment 변수 `DEPLOY_PAUSED`를 `true`로 둔다. 두 레포 모두다.** 환경이 없는데 병합이
  일어나면 배포 워크플로가 역할 부재로 `AssumeRoleWithWebIdentity` 거부라는 헷갈리는 메시지로 실패한다 (2026-08-27 실제 발생).
  이 레포(Accentury_Server)에서는 Image Deploy(`deploy.yml`)의 deploy job이, Accentury_App에서는 Web Deploy가 이 변수를 본다.
  변수가 `true`면 워크플로는 배포를 건너뛰고 요약에 "환경 철거 중"을 남긴다. 재구축과 "apply 뒤 남는 수동 단계" 3번의 변수
  갱신 뒤 지운다. 빌드 역할(`accentury-prod-github-build`)도 prod 스택에 있어 함께 지워지므로, 그동안 Dev 푸시의 build job도
  같은 메시지로 실패한다. build job은 이 변수를 보지 않는다.

  ```
  # destroy 직후
  gh variable set DEPLOY_PAUSED -e prod --body true -R AISWM-2PL1/Accentury_Server
  gh variable set DEPLOY_PAUSED -e prod --body true -R AISWM-2PL1/Accentury_App
  # apply와 변수 갱신 뒤
  gh variable delete DEPLOY_PAUSED -e prod -R AISWM-2PL1/Accentury_Server
  gh variable delete DEPLOY_PAUSED -e prod -R AISWM-2PL1/Accentury_App
  ```

destroy가 지우는 것과 남기는 것:

| 대상 | destroy 뒤 |
| --- | --- |
| web S3 버킷 | `force_destroy = true`라 객체째 지워진다. 번들은 파이프라인이 다시 만들 수 있는 산출물이다 |
| ai 부팅 자산 버킷 `accentury-{env}-ai-boot-<account_id>` | `force_destroy = true`라 객체째 지워진다. 재구축 apply가 다시 올린다 |
| CloudFront 배포 | 비활성화 전파 때문에 삭제에 수 분 걸린다 |
| ECS 서비스 | 태스크를 먼저 내린다 (등록 해제 30초 + stopTimeout 최대 120초) |
| 로그 그룹 `/accentury/{env}/backend`, `/accentury/{env}/ai`(KAN-203) | Terraform 소유라 로그째 지워진다. ai 스트림은 인스턴스마다 쌓이지만 그룹 하나에 딸려 있다 |
| 태스크 정의 | Terraform은 자기가 아는 리비전(최신 ACTIVE)만 deregister한다. 파이프라인이 만든 옛 리비전은 INACTIVE로 남는다. 요금이 없고 잔존 확인 대상이 아니다. 치우려면 `aws ecs delete-task-definitions` |
| 프라이빗 영역과 `ai.accentury.internal` A 레코드 | KAN-201부터 레코드는 Terraform 소유(ALB alias)라 함께 지워진다. KAN-36 시절 인스턴스가 만든 레코드가 남아 있어도 영역이 `force_destroy = true`라 레코드째 지운다 |
| AI ASG | 인스턴스를 먼저 종료한 뒤 삭제된다 |
| SNS 토픽과 이메일 구독 | 미확인 구독은 AWS가 지워 주지 않아 state에서만 빠지지만, 토픽이 삭제되면 딸린 구독도 함께 사라져 잔존물이 남지 않는다 (KAN-134). 재구축 때는 토픽이 새로 생기므로 확인 메일을 다시 눌러야 한다 |
| SSM `/accentury/{env}/IMAGE_TAG` | Terraform이 만들지 않아 남는다. 다음 재구축 때 backend 태스크와 ai 호스트가 그 SHA로 뜬다. 재구축 plan이 이 값을 요구하므로(사전 요건) 지우지 않는 편이 맞다 |
| Terraform 소유 SSM 시크릿 | 지워진다. 재구축하면 자리 표시 값으로 다시 생기므로 위 "apply 뒤 남는 수동 단계" 1번을 다시 한다 |
| 음성 전용 버킷 `accentury-voice-<account_id>` (KAN-269) | bootstrap 소유라 환경 destroy로 지워지지 않는다. bootstrap에서도 `prevent_destroy`이고 `force_destroy`가 없다. 음성은 Terraform으로 지우지 않는다 |
| prod 번역 기록 버킷 `accentury-translator-prompt-<account_id>` | 지우지 않는다 (위 destroy 전에 참고) |
| bootstrap state 버킷 | `prevent_destroy`로 보호된다. 버킷 안의 state가 전부 필요 없어진 것이 확실할 때만 코드에서 보호를 풀고 지운다 |

잔존 확인은 `terraform state list`에 더해 아래로 본다 (SCP가 `tag:GetResources`를 막는다).

```
aws ecs list-clusters
aws ecs list-task-definitions --status ACTIVE
aws logs describe-log-groups --log-group-name-prefix /accentury
```
