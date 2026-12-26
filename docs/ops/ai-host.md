# AI 호스트 운영

ai 컨테이너가 도는 전용 EC2(1대 고정 ASG)의 구성, 부팅, 이름 등록과 교체, 배포 reload, AMI 갱신, 분석 시간 예산을 다룬다. SSM 파라미터와 시크릿은 [secrets-ssm.md](secrets-ssm.md)에 있다.

관련 코드:

- [`infra/modules/ai-host/`](../../infra/modules/ai-host) - 시작 템플릿, ASG와 시작 수명 주기 훅, 부팅 자산 버킷, IAM
  - [`user_data.sh.tftpl`](../../infra/modules/ai-host/user_data.sh.tftpl), [`accentury-up.sh`](../../infra/modules/ai-host/accentury-up.sh), [`ai-egress-guard.sh`](../../infra/modules/ai-host/ai-egress-guard.sh), [`ai-health-metric.sh`](../../infra/modules/ai-host/ai-health-metric.sh), [`docker-compose.ai.yml`](../../infra/modules/ai-host/docker-compose.ai.yml)
- [`infra/modules/ai-ami/`](../../infra/modules/ai-ami) - 사전 적재 AMI 파이프라인 (미채택, prod 스택이 소유)
- [`infra/modules/config/main.tf`](../../infra/modules/config/main.tf) - 분석 시간 예산 파라미터
- [`infra/modules/monitoring/`](../../infra/modules/monitoring) - `ai-unhealthy`, `ai-disk-high`, `ai-mem-high`
- [`infra/envs/prod/terraform.tfvars`](../../infra/envs/prod/terraform.tfvars) - `ai_instance_type`, `ai_ami_id`, `ai_root_volume_size`, `ai_ami_pipeline_enabled`
- [`.github/workflows/deploy.yml`](../../.github/workflows/deploy.yml) - `reload_host`, "ASG 프로세스 정리" 스텝
- `backend/src/main/java/.../RestAiAnalysisClient.java`, `AnalysisDispatchConfig.java`, [`ai/app/track1.py`](../../ai/app/track1.py), [`ai/app/config.py`](../../ai/app/config.py)

실증 기록은 [docs/wiki/infra-history.md](../wiki/infra-history.md)의 KAN-201, KAN-246, KAN-285, KAN-272 항목, 결정 경위는 [docs/wiki/infra-decisions.md](../wiki/infra-decisions.md)에 있다.

## 개요

ai 호스트는 무상태이고 1대로 고정된 ASG다 (KAN-381). `modules/ai-host`의 첫 부팅 user_data가 docker와 compose
플러그인을 깔고(AMI에 이미 있으면 건너뛴다), 운영 compose 파일(`modules/ai-host/docker-compose.ai.yml`, 호스트에서는
`/opt/accentury/docker-compose.yml`)과 스크립트 3개(`accentury-up.sh`, `ai-egress-guard.sh`, `ai-health-metric.sh`)를
**부팅 자산 버킷에서 내려받은 뒤**(아래 "부팅 자산 버킷") systemd 유닛 `accentury.service`를 놓는다. 호스트 구성에는
환경 값이 없고, 환경별 값은 전부 SSM Parameter Store에서 온다.

compose 파일이나 스크립트를 고치면 user_data가 바뀌어 **인스턴스가 교체된다** (시작 템플릿 새 버전 + ASG instance
refresh). 그래도 되는 이유가 무상태다. 교체는 새 인스턴스가 준비되고 이름을 넘겨받은 뒤에 옛 인스턴스를 종료하는
순서라 1대여도 분석이 끊기지 않는다 (아래 "이름 등록과 교체"). user_data는 raw 16KB 상한이 있어 ai-host 모듈의
precondition이 plan에서 크기를 검사한다.

backend는 이 호스트에 없다. KAN-165 전의 backend 호스트(`accentury-{env}`, t3.small, `aws_instance`)는 Fargate 서비스로
대체됐다.

## 호스트 사양

| | ai 호스트 `accentury-{env}-ai` |
| --- | --- |
| 인스턴스 | ASG 1대 고정 (KAN-381), `t3.small`(vCPU 2, 메모리 2GiB) (tfvars `ai_instance_type`, KAN-383). 메모리를 이 컨테이너 혼자 쓴다 (Zipformer 이미지 RSS 최대 1,152MiB) |
| 루트 볼륨 | 40GiB gp3 암호화 (tfvars `ai_root_volume_size`). 이미지 약 6GB x 2 공존 + pull 임시 공간 |
| 컨테이너 메모리 상한 | `mem_limit: 1400m`. 호스트 1909MiB에서 OS와 에이전트 몫을 뺀 값이다. 근거는 `docker-compose.ai.yml` 주석. 이미지와 호스트를 바꾸는 순서는 `ai/README.md` "MFA 상주화와 Zipformer 전사"의 적용과 롤백 |
| 보안 그룹 | ai-sg (backend-sg만 8000, KAN-381) |
| 컨테이너 | ai (호스트 8000, backend 태스크만 닿는다) |
| SSM 읽기 | `/accentury/{env}/ai`, `/accentury/{env}/ai/*`, `/accentury/{env}/IMAGE_TAG` 셋만 읽는다. 같은 역할에 붙은 `AmazonSSMManagedInstanceCore`(`modules/ai-host/main.tf`의 `ssm_core`)가 `ssm:GetParameter`, `ssm:GetParameters`를 `*`에 허용하지만, 인라인 정책의 `DenyOtherParameters`가 그 세 경로 밖의 `ssm:GetParameter*`를 명시 Deny로 막는다. 기동 스크립트가 읽는 것은 `/ai` 하위와 `IMAGE_TAG` 둘뿐이다. 이 호스트에 보내는 Run Command 문서에 `{{ssm:...}}`, `{{ssm-secure:...}}` 참조를 넣으면 에이전트가 인스턴스 역할로 읽으려다 AccessDenied가 난다. 퍼블릭 파라미터(`/aws/service/*`) 조회도 호스트 안에서는 막히므로 아래 AMI 갱신 절의 조회는 운영자 PC에서 한다 |
| IMDSv2 hop limit | 1 (컨테이너는 IMDS를 못 본다) |
| 추가 | iptables egress 가드, health 타이머 (이름 등록과 ASG 상태 보고를 함께 한다, KAN-381) |

## 이름 등록과 교체 (KAN-381)

backend가 부르는 이름 `ai.accentury.internal`은 프라이빗 영역의 일반 A 레코드이고, 값은 지금 InService인 AI 인스턴스의
사설 IP다. 레코드는 Terraform이 아니라 인스턴스가 쓴다 - health 타이머(`ai-health-metric.sh`)가 health 200을 처음 본 뒤
UPSERT한다. backend 쪽 설정은 `ACCENTURY_ANALYSIS_AIBASEURL`(`http://ai.accentury.internal:8000`)과 `dispatch-concurrency`
3이다. AI는 추론을 한 번에 하나만 돌리므로 뒤의 호출은 AI 안에서 차례를 기다린다 (아래 "분석 시간 예산").
KAN-201부터 KAN-381 전까지는 이 이름이 내부 ALB의 alias였고 ASG가 1대에서 3대로 늘었다 줄었다. ALB(월 약 2.5만 원)와
오토스케일링을 걷어 낸 대가는 저녁 피크에 AI가 늘어나지 않아 결과 대기가 길어지는 것이다 (decisions의 KAN-381 항목).

| 항목 | 값 | 근거 |
| --- | --- | --- |
| ASG | 최소, 최대, 희망 모두 1 | 2대가 함께 InService면 레코드를 서로 덮어써 마지막에 준비된 1대만 호출을 받는다. 대수를 늘리려면 앞단에 로드 밸런서를 다시 둬야 한다. |
| ASG 상태 검사 | EC2, 유예 300초 | AI가 응답하지 않는 인스턴스는 호스트가 `SetInstanceHealth`로 Unhealthy를 알려 교체된다 (아래 표). 시작 수명 주기 훅이 있으면 유예는 InService부터 센다 (AWS 문서). |
| 시작 수명 주기 훅 | `ai-ready`, 제한 900초, 기본 결과 ABANDON | 새 인스턴스는 레코드를 자기 IP로 바꾼 뒤 훅을 완료해야 InService가 된다. 제한 안에 못 하면 그 인스턴스만 버리고 다시 띄운다. 첫 부팅 실측 3분 22초와 기동 스크립트 재시도 약 4분을 덮는다. |
| instance refresh | 최소 100%, 최대 200%, 워밍업 120초 | 새 인스턴스가 InService(레코드는 이미 새 IP)가 되고 120초 뒤에 옛 인스턴스를 종료한다. 120초는 backend의 DNS 캐시(JDK 기본 30초)와 옛 인스턴스에서 진행 중인 추론(상한 75초)을 덮는다. 최대가 1이어도 교체 동안은 2대가 된다 (AWS Compute 블로그 2023-11-15). |
| 종료 유예 | compose `stop_grace_period` 90초 | 종료되는 인스턴스의 uvicorn이 진행 중 요청을 마칠 시간이다. ALB 시절 등록 해제 지연 90초의 자리다. |
| 레코드 TTL | 10초 | backend(JDK)가 이름을 30초 캐시하므로 그보다 짧으면 된다. |
| SG | backend-sg -> ai-sg (8000) | backend 태스크가 호스트에 바로 닿는다. |

health 타이머가 1분마다 하는 일이다. 상태 파일은 `/run/accentury`(tmpfs)에 있어 재부팅하면 처음부터 다시 한다.

| 상태 | 하는 일 |
| --- | --- |
| health 200이고 아직 등록 전 | 자기가 훅에서 기다리는 새 인스턴스(Pending:Wait)이거나 ASG에 살아 있는 인스턴스가 자기뿐이면 레코드를 자기 사설 IP로 UPSERT한다(`ai-registered`). 다른 인스턴스가 살아 있으면(refresh 워밍업 중에 재부팅한 옛 인스턴스) 쓰지 않고 등록한 것으로만 친다. 이어서 훅을 CONTINUE로 완료한다(`launch-hook-done`). "No active Lifecycle Action"(훅보다 먼저 뜬 인스턴스, 재부팅)은 완료로 친다. |
| health 200이고 등록 뒤 | 이름이 자기 IP를 가리키는지 본다(`getent`). 다른 IP인데 살아 있는 인스턴스가 자기뿐이면 되찾는다(UPSERT). 넘겨받은 새 인스턴스가 버려지거나(훅 제한 시간, 취소하거나 되돌린 refresh) 먼저 종료돼 이름이 죽은 IP에 남는 경우다. 함께 살아 있는 동안에는 손대지 않는다. |
| health 실패, 등록 전 | 세지 않는다. 끝내 준비되지 않으면 훅 제한 시간이 그 인스턴스를 버린다. |
| health 실패, docker health가 starting | 세지 않고 연속 횟수를 0으로 되돌린다. 배포 reload나 재기동 뒤 모델을 올리는 중이다 - 실패한 배포와 롤백이 겹쳐도 옛 컨테이너가 내려가는 순간들이 3회로 쌓이지 않는다. |
| health 실패 3회 연속 | ASG에 Unhealthy를 알린다(`reported-unhealthy`). 유예 안에서는 ASG가 무시하므로 실패가 이어지는 동안 매 회차 다시 보낸다. |
| Unhealthy를 보낸 뒤 health 200 | ASG에 Healthy로 되돌린다. 배포가 ReplaceUnhealthy를 멈춘 동안 찍힌 Unhealthy는 재개하자마자 교체되기 때문이다 (AWS 문서). 배포의 원격 스크립트가 재개 전에 이 타이머를 한 번 돌려 1분을 기다리지 않는다. |

호스트 역할에는 이 일을 위한 권한 세 문장이 있다 (`modules/ai-host/main.tf`). `RegisterAiRecord`는 이 영역의 이 이름, A
타입, UPSERT만 허용하고(Route 53 조건 키), `ReportToOwnAsg`는 자기 ASG에만 `CompleteLifecycleAction`과
`SetInstanceHealth`를 허용하고, `ReadOwnAsgState`는 `DescribeAutoScalingGroups`(리소스 수준 제한이 없는 읽기)다.

남는 위험 둘은 받아들였다.

| 위험 | 받아들인 이유와 대응 |
| --- | --- |
| 타이머가 돌지 못하는 호스트(userland 정지)는 스스로 알리지 못해 교체되지 않는다 | EC2 상태 검사만 남아 대상 그룹 상태 검사가 잡던 경우다. `ai-unhealthy`(결측은 장애)가 3분 안에 사람에게 알린다 - 그때 인스턴스를 손으로 종료하면 ASG가 새로 띄운다. |
| 부하가 이어지는 동안 교체하면 backend의 연결 재사용(keep-alive)이 옛 인스턴스에 붙어 있다가 종료 때 끊긴다 | 그 요청은 backend가 재전송한다. 옛 인스턴스는 종료 때 진행 중 요청을 마친다(`stop_grace_period` 90초) - EC2가 OS 종료를 얼마나 기다리는지는 AWS 문서에 없다. AMI 갱신 같은 교체는 한산한 시간에 한다. |

지금 상태 확인:

```
aws autoscaling describe-auto-scaling-groups --auto-scaling-group-names "$(terraform output -raw ai_asg_name)" \
  --query 'AutoScalingGroups[0].Instances[].[InstanceId,LifecycleState,HealthStatus]' --output text
aws route53 list-resource-record-sets --hosted-zone-id "$(terraform output -raw private_zone_id)" \
  --query "ResourceRecordSets[?Type=='A'].[Name,TTL,ResourceRecords[0].Value]" --output text
aws ec2 describe-instances --instance-ids <위 InService 인스턴스> \
  --query 'Reservations[0].Instances[0].PrivateIpAddress' --output text
```

레코드 값과 InService 인스턴스의 사설 IP가 같아야 한다. 인스턴스가 하나뿐인데 다르면 그 인스턴스가 1분 안에 되찾는다. 그래도
다르면(타이머가 멈춘 호스트) 그 인스턴스에서 `sudo systemctl start accentury-ai-health.service`로 한 번 돌리고 로그를 본다.
호스트 쪽 기록은 `journalctl -u accentury-ai-health | grep -E "이름 등록|되찾는다|이름을 쓰지 않음|수명 주기|ASG에"`로 본다.

### backend의 AI 호출 판정

앞단 로드 밸런서가 없으므로 ALB가 만든 응답(`Server: awselb/2.0`의 502, 503, 504)은 더 오지 않는다. `RestAiAnalysisClient`의
그 분기는 남아 있지만 타지 않는다. 교체 중에 옛 IP로 거는 연결이 거절되거나 응답이 없으면 연결 타임아웃(5초,
`AnalysisDispatchConfig.AI_CONNECT_TIMEOUT`) 뒤 미도달(UNREACHED)로 접어 시도 예산(§2.5)에서 빼고 재전송한다. AI가
직접 낸 503(분석 시간 초과)은 uvicorn 헤더로 오므로 도달한 장애다.

### 배포 시 순차 reload

파이프라인(`deploy.yml`의 `reload_host`)은 ASG의 InService 인스턴스(보통 1대, instance refresh가 겹치면 2대)를 한 대씩
돈다. SSM 에이전트 등록 대기, Run Command로 `accentury-up.sh` 재실행(docker healthy까지), 같은 명령 안에서 호스트의
`/internal/v0/health` 200 확인과 health 타이머 한 번 실행(reload 중에 알린 Unhealthy를 재개 전에 되돌린다), ASG에 대상 그룹이
붙어 있으면 그 대상의 healthy 대기(내부 ALB를 걷어 내는 전환 중에만), 다음 인스턴스 순이다. AI가 1대라 reload 동안(이미지 pull 뒤 컨테이너 재생성과 모델 적재,
약 2분에서 4분) 분석이 끊긴다. 내부 ALB가 있던 동안에도 1대일 때는 같았다.

reload 동안에는 ASG 프로세스 `HealthCheck`, `ReplaceUnhealthy`, `AlarmNotification`을 멈춘다. 컨테이너가 내려간 동안
인스턴스가 unhealthy로 교체되면 정상 배포가 "인스턴스 사라짐"으로 실패하고 롤백하기 때문이다. KAN-381부터 그 판정은
호스트가 보내는 Unhealthy이고, health 타이머가 docker starting을 세지 않고 회복 뒤 Healthy로 되돌리므로 이 정지는 한 겹
더 막는 장치다. `AlarmNotification`은 스케일링 정책이 있던 시절의 몫이고 지금은 걸리는 경보가 없지만, 정리 스텝과 수동
절차가 같은 목록을 쓰므로 그대로 둔다. 어느 경로로 끝나든 스크립트가 resume하고, job이 중간에 죽어도(수동 취소,
`timeout-minutes` 초과) 그 뒤의 "ASG 프로세스 정리" 스텝(`always()`)이 마커 파일 `$RUNNER_TEMP/asg-suspended`에 적힌
ASG를 되살린다 (KAN-212). 마커는 파이프라인의 suspend가 성공했을 때만 쓰이고 resume이 성공하면 지워지므로, 반영 전에
실패한 실행이나 정상 완료에서는 "재개할 ASG 없음"으로 끝나고 누가 손으로 멈춘 프로세스는 건드리지 않는다. 정지 뒤
1시간이 지나 역할 세션이 만료된 경우(timeout)를 위해 재개할 것이 있을 때만 세션을 다시 받는다.

러너 자체가 사라지면 어떤 스텝도 돌지 않으므로 그때만 아래 명령으로 손으로 되돌린다. 멈춘 채 두면 죽은 인스턴스가
교체되지 않고, `terraform apply`의 instance refresh도 시작되지 않거나 취소된다 (refresh가 Cancelled나 Failed면 먼저
SuspendedProcesses를 본다). **같은 이유로 배포 파이프라인이 도는 동안에는 apply를 걸지 않는다.**

```
aws autoscaling describe-auto-scaling-groups --auto-scaling-group-names "$(terraform output -raw ai_asg_name)" \
  --query 'AutoScalingGroups[0].SuspendedProcesses[].ProcessName' --output text
aws autoscaling resume-processes --auto-scaling-group-name "$(terraform output -raw ai_asg_name)" \
  --scaling-processes HealthCheck ReplaceUnhealthy AlarmNotification
```

배포 역할은 그 조회와 정지/재개 권한(`autoscaling:DescribeAutoScalingGroups`, `autoscaling:SuspendProcesses`와
`ResumeProcesses`는 이 환경 ai ASG로 한정, `ssm:DescribeInstanceInformation`, `elasticloadbalancing:DescribeTarget*`)을
갖는다 (deploy 모듈). 대상 그룹 조회는 ASG에 대상 그룹이 붙어 있을 때만 쓰인다 (KAN-381).

### 경보와 비용

**경보.** 호스트 타이머 지표의 `ai-unhealthy`(`Healthy` Maximum < 1, 3분)가 AI 상태 경보의 정본이다 (KAN-381 - 그 전에는
대상 그룹의 `ai-alb-no-healthy-host`가 정본이었다). Maximum인 이유는 instance refresh 동안 잠시 2대라서다 - Minimum이면
새 인스턴스가 모델을 올리는 동안 보내는 0에 교체할 때마다 운다. 같은 타이머가 같은 기준(3회 연속)으로 Unhealthy를 알려
교체하므로, 이 경보가 오래 울리면 교체로도 못 고치는 상태(이미지, SSM 값, 계정 한도)다. `ai-disk-high`, `ai-mem-high`도
Maximum이다. 경보 전체 표는 [alarms.md](alarms.md)에 있다.

**비용.** 내부 ALB(환경당 월 약 20달러)가 없어졌다. 인스턴스는 교체하는 몇 분 동안만 2대다.

### 내부 ALB에서 옮기는 순서 (KAN-381, 한 번만)

살아 있는 prod를 ALB 경로에서 호스트 직접 연결로 옮길 때의 순서다. 코드는 PR 하나로 들어가고 apply만 나눈다. 목표는 AI
이름이 비는 시간 없이 경로를 넘기는 것이다. 모든 apply는 사용자가 적은 시간에 하고, 앞뒤로 분석 결과 로그를 본다.
KAN-382의 ElastiCache 삭제 apply가 먼저다 - 그 전이면 5번의 `module.network` 대상에 Redis SG 삭제가 함께 든다.

| 순서 | 할 일 | 확인 |
| --- | --- | --- |
| 1 | Release 승격 배포. 새 deploy.yml(health 200 확인, 대상 그룹은 붙어 있을 때만 대기)과 멀티 아키텍처 backend 이미지가 나간다. ALB는 아직 있어 AI reload 뒤 대상 그룹 대기도 돈다. | 배포 성공, AI reload 뒤 "호스트 health 200"과 "대상 ... healthy" 줄 |
| 2 | 새 SG 규칙만 apply: `-target=module.network.aws_vpc_security_group_egress_rule.backend_to_ai -target=module.network.aws_vpc_security_group_ingress_rule.ai_from_backend` | plan에 add 2건만 |
| 3 | 레코드를 state에서만 뺀다: `-target=module.ai_host.aws_route53_record.ai` | plan에 "will no longer be managed" 1건, destroy 0 |
| 4 | 부팅 자산, 시작 템플릿, 호스트 IAM만 apply: `-target=module.ai_host.aws_s3_object.boot -target=module.ai_host.aws_launch_template.ai -target=module.ai_host.aws_iam_role_policy.host`. 시작 수명 주기 훅은 넣지 않는다 - 훅은 ASG를 참조하므로 대상에 넣으면 ASG의 대상 그룹 떼기까지 끌려온다(2026-12-16 prod plan으로 확인). ASG는 대상 그룹과 ELB 상태 검사를 단 채로 두고 instance refresh를 손으로 시작한다: `aws autoscaling start-instance-refresh --auto-scaling-group-name accentury-prod-ai --desired-configuration '{"LaunchTemplate":{"LaunchTemplateId":"<시작 템플릿 ID>","Version":"<새 버전 번호>"}}' --preferences '{"MinHealthyPercentage":100,"MaxHealthyPercentage":200,"InstanceWarmup":120}'`. 이 교체의 준비 판정은 아직 대상 그룹 상태 검사다. | plan에 change 5건(IAM, 시작 템플릿, 부팅 자산 3개)만. refresh Successful, 옛 인스턴스가 종료되고 1분 안에 새 인스턴스가 레코드를 자기 IP로 UPSERT(일반 A, TTL 10, 이 단계에는 훅이 없어 새 인스턴스는 혼자 남을 때 이름을 되찾는다 - 그 사이에는 ALB가 새 인스턴스로 보낸다), 분석 성공. **이 확인이 끝나야 5번이다** - refresh가 실패했는데 5번을 하면 시작 템플릿 교체와 대상 그룹 떼기가 한 apply에 섞인다 |
| 5 | AI 경로를 넘긴 나머지를 apply: `-target=module.ai_host -target=module.network -target=module.monitoring.aws_cloudwatch_metric_alarm.ai_no_healthy_host -target=module.fargate.aws_appautoscaling_policy.backend_requests -target=module.fargate.aws_appautoscaling_target.backend`. ALB, 대상 그룹, 리스너, ai-alb-sg와 옛 규칙, AI 확대와 축소 정책과 경보, `ai-alb-no-healthy-host`, ASG의 대상 그룹 떼기와 EC2 상태 검사와 1대 고정, 시작 수명 주기 훅 생성, backend 오토스케일링이 바뀐다. | plan에 backend 태스크 정의, 서비스, deploy 모듈 변경이 없고 ASG의 시작 템플릿 버전이 그대로다(2026-12-16 prod plan으로 대상 범위 확인). 분석 성공, ASG InService 1대 |
| 6 | 전체 apply. backend 태스크 정의(ARM64, 0.25 vCPU, 1GB, 헬스 체크 유예 300초와 240초)가 새 리비전이 되어 새 태스크가 롤링으로 뜨고, 경보 설명이 바뀐다. | ECS 배포 COMPLETED, 스모크, 기동 시간과 메모리 최대, plan No changes |
| 7 | 실패 주입(사용자가 정한 시각, 한 번): ai 컨테이너를 멈춘다(`docker compose stop ai`). | 3분 안에 Unhealthy 보고, ASG 교체, 새 인스턴스가 이름을 넘겨받고 분석이 돌아온다 |

5번을 대상으로 좁히는 이유: `-target`은 대상이 기대는 리소스의 변경까지 함께 적용한다 (2026-12-16 로컬 시험). deploy 모듈의
IAM과 monitoring 모듈의 backend 경보는 backend 서비스를 참조하므로 그것을 대상으로 넣으면 backend 크기 변경이 5번에 섞인다.
설정에서 지운 리소스를 대상으로 파괴할 때는 그런 일이 없다(같은 시험). 6번의 태스크 정의에는 크기와 헬스 체크 유예가 함께
있어 더 나눌 수 없다 - 유예가 같은 서비스 갱신에 실리므로 새 태스크는 늘어난 유예로 뜬다. 6번은 backend 이미지가 두
아키텍처를 담은 뒤(1번)여야 한다 - amd64 전용 이미지를 ARM64 태스크에 올리면 exec format error로 죽는다 (회로 차단기가
되돌린다).

되돌리기다.

| 시점 | 방법 |
| --- | --- |
| 4번 전 | 아무것도 바뀌지 않았다 (SG 규칙 2개만 더해졌다). |
| 4번 뒤, 5번 전 | 레코드를 ALB alias로 UPSERT하면 원래 경로다 (`aws route53 change-resource-record-sets`, alias 대상은 `accentury-prod-ai-alb`의 DNS 이름과 영역 ID). 2026-12-16 시험 영역에서 확인한 동작이다. |
| 5번 뒤 | 이전 커밋으로 apply해 내부 ALB를 다시 만들고, 레코드를 ALB alias로 UPSERT한 뒤 `import` 블록으로 state에 가져온다. ALB를 다시 만드는 동안에도 호스트 직접 연결은 그대로 동작한다. |
| 6번 뒤 | `modules/fargate` 변수 셋(`cpu_architecture`, `task_cpu`, `task_memory`)을 되돌려 apply한다. 멀티 아키텍처 이미지는 양쪽에서 돈다. 메모리만 모자라면 1GB를 2GB로, 기동만 느리면 0.25 vCPU를 0.5로 하나씩 물러선다. |

## 기동 순서 (`accentury-up.sh`)

부팅마다 그리고 reload마다 돈다.

1. IMDSv2로 자기 인스턴스 ID를 읽는다. 컨테이너 로그 스트림 이름(`ai/<인스턴스 ID>`)에 쓴다 (KAN-203).
2. SSM 읽기. `get-parameters-by-path --path /accentury/{env}/ai`와 `get-parameter --name /accentury/{env}/IMAGE_TAG`.
3. 파라미터 이름의 마지막 조각을 환경 변수 이름으로 삼아 `/run/accentury/`(tmpfs, root 전용)에 env 파일 2개(compose.env,
   ai.env)를 쓴다. `IMAGE_TAG`는 compose.env(compose 보간 전용, 컨테이너에 안 들어간다), 그 외는 ai.env다. ai.env에
   `ACCENTURY_ENV`(env.conf)를 더한다 - 지표 차원이다. compose.env에는 로깅 드라이버가 보간하는 `AWS_REGION`,
   `AI_LOG_GROUP`, `INSTANCE_ID`도 적는다.
4. 인스턴스 프로파일로 ECR 로그인.
5. `docker compose --env-file /run/accentury/compose.env up -d --remove-orphans`
6. 어느 컨테이너도 쓰지 않는 이미지 정리 (`docker image prune -af`). 이전 SHA가 루트 볼륨에 쌓이지 않게 한다. 롤백은
   ECR에서 다시 당긴다. 정리가 실패해도 기동에는 영향이 없다.

1, 2, 4, 5는 일시 장애(IAM 전파 지연, 네트워크)에 대비해 최대 8회 백오프 재시도한다 (합계 약 4분). `IMAGE_TAG`
부재는 "배포 전" 상태라 재시도 없이 바로 실패한다. 스크립트는 자기 주소를 어디에도 알리지 않는다. 이 스크립트는
compose up 직후(모델 적재 전)에 끝나므로, 이름 등록은 health 200을 보는 health 타이머가 한다 (위 "이름 등록과 교체").

ai 호스트의 env 파일은 tmpfs라 재부팅 시 사라졌다가 다시 만들어진다 (낡은 사본이 쌓이지 않는다). docker 자체는 컨테이너
환경 변수를 `/var/lib/docker/containers/*/config.v2.json`(암호화된 루트 볼륨, root 전용)에 기록하므로 호스트 디스크에
평문이 전혀 없는 것은 아니다. 값 형식 제약은 [secrets-ssm.md](secrets-ssm.md#값-형식-제약)에 있다.

## egress 가드와 health 타이머 (KAN-36)

`accentury-egress-guard.service`는 docker 뒤, `accentury.service` 앞에 iptables `DOCKER-USER` 체인에 "컨테이너
브리지에서 시작되는 연결 중 목적지가 VPC 대역 밖이면 DROP"과 IMDS(169.254.169.254) DROP을 넣는다. 실패하면 compose도
뜨지 않는다. `accentury-ai-health.timer`는 1분마다 `ai-health-metric.sh`로 `127.0.0.1:8000/internal/v0/health`를 찔러
CloudWatch `accentury/ai` `Healthy` 0|1(차원 env)을 올린다. 같은 스크립트가 루트 디스크와 메모리 사용률도 올린다
(`ai-disk-high`, `ai-mem-high`의 원천). 같은 결과로 이름 등록, 시작 수명 주기 훅 완료, ASG에 Unhealthy와 Healthy 보고도
한다 (KAN-381, 위 "이름 등록과 교체").

확인 (ai 호스트, SSM Session Manager):

```
iptables -S DOCKER-USER                         # DROP 4줄 (docker0, br+ 각각 VPC 밖 NEW, IMDS)
systemctl list-timers accentury-ai-health.timer  # 다음 실행 시각
journalctl -u accentury-ai-health -n 3           # health=200 -> Healthy=1, registered=yes 줄
docker logs --tail 20 $(docker compose ps -q ai)  # 이중 로깅으로 그대로 읽힌다 (KAN-203). 교체 뒤 로그는 CloudWatch
docker compose exec ai python -c "import urllib.request; urllib.request.urlopen('http://169.254.169.254/latest/meta-data/', timeout=2)"  # 실패해야 정상
```

## 부팅 자산 버킷 (KAN-38)

compose 파일과 스크립트 3개, 네 파일은 `accentury-{env}-ai-boot-{계정}` 버킷의 `ai-host/` 접두사 아래에 있고 Terraform이
`aws_s3_object`로 올린다. 퍼블릭 접근은 전면 차단이고, EC2 역할은 그 접두사에 `s3:GetObject`만 가진다 - 호스트가 뚫려도
자기 부팅 파일을 바꿔치기하지 못한다. 호스트가 퍼블릭 서브넷에 있어 ECR과 SSM을 쓰던 경로를 그대로 쓴다.

| 항목 | 값 |
| --- | --- |
| user_data 크기 | 템플릿 원문(`user_data.sh.tftpl`)이 5,890바이트라 렌더링 결과는 약 6KB, 16KB 상한의 약 36%다 (추정). 상한을 넘으면 precondition이 plan을 멈춘다. 그때는 템플릿 본문의 주석을 옮기거나 systemd 유닛 정의도 부팅 자산으로 내린다 |
| 변경 감지 | 네 파일의 `filemd5`를 묶은 해시가 user_data에 주석으로 들어간다. 파일이 바뀌면 해시가 바뀌고 시작 템플릿 새 버전과 instance refresh가 돈다 |
| 첫 부팅 실패 대비 | `fetch`가 5회까지 늘려 가며 재시도한다 (최대 약 75초). 다 실패하면 `set -e`가 부팅을 세우고 ASG가 교체한다 |
| 순서 | 시작 템플릿에 `depends_on = [aws_s3_object.boot]`. 오브젝트가 인스턴스보다 먼저 올라간다 |

해시가 핵심이다. 이 값이 없으면 스크립트를 고쳐도 user_data가 그대로라 S3만 갱신되고 도는 인스턴스는 옛 파일을 계속
쓴다. **해시를 user_data에서 빼지 않는다.**

## AMI 갱신과 무중단 교체 (KAN-246)

AI 호스트의 OS(AL2023)는 tfvars `ai_ami_id`에 적힌 AMI 그대로다. 인스턴스 안에서 `dnf update`를 돌리지 않으므로 커널,
glibc, OpenSSL의 보안 업데이트는 **AMI를 바꿔 인스턴스를 교체해야** 들어온다. docker는 user_data가 첫 부팅에 그 AMI의
저장소 버전으로 깔기 때문에 함께 올라간다. **월 1회, 사용자가 적은 시간에 prod에서 한다.** 먼저 띄워 볼 환경이 따로 없어
교체 순서가 안전장치다. 새 인스턴스는 모델을 올리고 health 200을 낸 뒤에야 InService가 되고 옛 인스턴스는 그다음에 종료되므로,
새 AMI에서 준비되지 못하면 refresh가 실패한 채 옛 인스턴스가 계속 받는다 (아래 "교체는 무중단이다"와 주의 표). Dependabot의 월 1회
갱신 PR(`.github/dependabot.yml`)과 같은 주기다. 넣는 값은 **맨 AL2023 AMI**다 (사전 적재 AMI는 쓰지 않는다, 아래).

```
# 1. 최신 AMI ID와 이름을 읽는다 (이름의 날짜가 지금 값보다 뒤여야 한다)
ami=$(aws ssm get-parameter --name /aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64 \
  --query Parameter.Value --output text)
aws ec2 describe-images --image-ids "$ami" --query 'Images[0].[ImageId,Name]' --output text

# 2. envs/prod/terraform.tfvars의 ai_ami_id와 그 위 주석의 이름을 바꾸고 plan을 본다.
#    변경은 2건이어야 한다 - 시작 템플릿의 image_id, 그리고 그 새 버전 번호를 따라가는 ASG의 launch_template.version
cd infra/envs/prod && terraform plan

# 3. apply. 교체가 끝날 때까지 기다린다 (약 7분)
terraform apply

# 4. 교체 확인 - refresh가 Successful이고 인스턴스가 새 AMI로 1대다
aws autoscaling describe-instance-refreshes --auto-scaling-group-name "$(terraform output -raw ai_asg_name)" \
  --max-records 1 --query 'InstanceRefreshes[0].[Status,PercentageComplete,StartTime,EndTime]' --output text
aws ec2 describe-instances --filters "Name=tag:Name,Values=$(terraform output -raw ai_asg_name)" \
  "Name=instance-state-name,Values=running" --query 'Reservations[].Instances[].[InstanceId,ImageId,LaunchTime]' --output text

# 5. 스모크 한 바퀴(secrets-ssm.md의 "원격 스모크 수동 실행")를 돌린다.
```

**교체는 무중단이다.** instance refresh가 `min_healthy_percentage = 100`, `max_healthy_percentage = 200`이라 새
인스턴스를 먼저 띄운다. 새 인스턴스는 모델을 올리고 이름을 자기 IP로 바꾼 뒤에야 시작 수명 주기 훅을 완료해 InService가
되고, 워밍업 120초가 더 지나야 옛 인스턴스가 종료된다. 옛 인스턴스는 종료될 때 진행 중이던 추론을 마친다(compose
`stop_grace_period` 90초). 교체하는 몇 분 동안 인스턴스가 2대라 그만큼 과금된다 (위 "이름 등록과 교체").

| 주의 | 이유 |
| --- | --- |
| 배포 파이프라인이 도는 동안에는 하지 않는다 | reload가 ASG 프로세스를 멈추므로 refresh가 시작되지 않거나 취소된다 (위 "배포 시 순차 reload"). |
| AL2023 x86_64 AMI만 넣는다 | user_data가 dnf와 루트 디바이스 `/dev/xvda`를 전제한다. 파라미터 이름의 `kernel-default`가 가리키는 커널 계열이 바뀌면(AMI 이름의 `kernel-6.x`) 교체 뒤 스모크와 ai 컨테이너 로그를 반드시 본다. |
| 되돌리려면 `ai_ami_id`를 옛 값으로 바꿔 다시 apply한다 | 옛 AMI는 지원 종료(DeprecationTime) 뒤에도 ID로는 시작할 수 있다. 같은 무중단 교체가 한 번 더 돈다. |
| 새 인스턴스가 준비되지 못하면 refresh가 실패하고 옛 인스턴스가 남는다 | 훅 제한(900초) 안에 완료하지 못한 새 인스턴스는 ABANDON으로 버려지고, ASG가 1시간 동안 다시 시도한 뒤 refresh를 실패로 끝낸다. 먼저 띄우는 순서라 그동안 서비스는 옛 인스턴스로 이어진다. 원인은 새 인스턴스의 `/var/log/cloud-init-output.log`, `journalctl -u accentury-ai-health`, ai 컨테이너 로그를 본다. |

### 사전 적재 AMI는 쓰지 않는다 (KAN-285)

EC2 Image Builder로 docker와 ai 이미지를 미리 넣은 AMI(`modules/ai-ami`)는 EBS 지연 로딩 때문에 부팅이 더 느리고
불규칙해 **tfvars에 넣지 않는다.** 실측은 history의 KAN-285 항목, 판단 근거는 decisions에 있다. 지연 로딩을
넘는 길은 Fast Snapshot Restore뿐이고 쓰지 않기로 했다.

남은 것은 `modules/ai-ami`(파이프라인, 레시피, 빌드 역할과 SG - prod 스택, tfvars `ai_ami_pipeline_enabled`)와 user_data의
"있으면 건너뛰기"(docker, compose 버전 검사)다. 파이프라인은 2026-12 새 계정 이전(KAN-372 비용 점검)부터 꺼 두었다.
FSR을 켜 보거나 가중치를 이미지 밖으로 빼는 날 prod tfvars의 `ai_ami_pipeline_enabled`를 true로 apply해 다시 쓸 수 있다.
켠 동안의 비용은 구운 AMI의 스냅샷(20GiB, 월 1달러 미만)뿐이다 - 되돌림용으로 하나 두고 그 전 것은 등록 해제한다. 다시 false로
apply하면 파이프라인만 지워지고 AMI는 남는다.

| 항목 | 값 |
| --- | --- |
| 실행 | 파이프라인을 켠 뒤에만 쓴다. 꺼 둔 동안은 출력 `ai_ami_pipeline_arn`이 null이라 아래 명령이 실패한다. `aws imagebuilder start-image-pipeline-execution --image-pipeline-arn "$(terraform -chdir=infra/envs/prod output -raw ai_ami_pipeline_arn)"` (약 20분). 결과는 `list-image-pipeline-images`, 실패 로그는 출력 `ai_ami_build_log_group` |
| 부모 이미지 | SSM 퍼블릭 파라미터 참조 `ssm:/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64` - 빌드 때마다 그때의 최신 AL2023. Image Builder 관리형 AL2023 이미지는 이 리전에 DOCKER 형식뿐이라 못 쓴다 |
| 컴포넌트 | `modules/ai-ami/component.yml` - docker 설치, compose 플러그인, SSM `/accentury/prod/IMAGE_TAG`를 읽어 ECR pull, docker 정지. user_data.sh.tftpl의 같은 단계를 옮긴 것이라 두 파일이 같은 결과를 만들어야 한다. 로그인 토큰은 AMI에 남기지 않는다 |
| 빌드 인스턴스 | ai 호스트와 같은 타입(tfvars `ai_instance_type`, 지금 t3.small), prod 퍼블릭 서브넷, 전용 SG(인바운드 없음, 아웃바운드 443만), IMDSv2, 실패 시 종료. `resource_tags`에 `Name`은 예약 키라 못 넣는다 |
| 빌드 역할 | SSM 코어 + Image Builder 관리형 + ECR 읽기 + `IMAGE_TAG` 1개, 그 밖의 파라미터 읽기는 명시 Deny. `AmazonSSMManagedInstanceCore`가 `ssm:GetParameter`를 `*`에 허용하므로 Allow를 좁히는 것만으로는 경계가 서지 않는다. ai 호스트 역할도 같은 Deny를 둔다 (위 "호스트 사양") |
| 루트 볼륨 | 20GiB gp3 암호화 - 호스트 시작 템플릿(40GiB)보다 작아야 띄울 수 있다 |
| 이미지 테스트 | 끔 (instance refresh가 대신한다. 새 인스턴스는 health 200을 내야 InService가 된다) |
| 버전 | `recipe_version`(1.0.0). component.yml이나 레시피 인자를 바꾸면 올린다 - 같은 이름과 버전의 레시피는 다시 못 만든다 |

## 분석 시간 예산 (KAN-172 확정)

`modules/config`가 환경마다 넣는 값이다. 코드 기본값(`application.yml`, `ai/app/config.py`)과 같은 값이고, SSM은 실측이
바뀌었을 때 재빌드 없이 조정하는 자리다. 근거 실측은 KAN-57의 c7i.xlarge 값(bf16 + MFA `align_one`, 1건 P50 10.1초,
P95 11.1초, 콜드 스타트 31초, 호스트당 동시 처리 1건)이다. 지금 구성은 t3.small에서 1건 P95 1.68초, 모델 적재 9~22초(KAN-383)라
아래 관계가 모두 여유 있게 성립해 값을 바꾸지 않았다.

| 파라미터 | 값 | 뜻 |
| --- | --- | --- |
| `ACCENTURY_ANALYSIS_AITIMEOUT` | `85s` | backend가 AI 호출에 거는 연결과 읽기 타임아웃. AI 상한 75초보다 10초 길다. |
| `ACCENTURY_ANALYSIS_PROCESSINGTIMEOUT` | `300s` | 실행 잔류 한도. `ai-timeout x 3 + 백오프`(255.9초)보다 길어야 backend가 뜬다. |
| `ACCENTURY_ANALYSIS_DISPATCHCONCURRENCY` | `3` | 태스크당 전달 워커 수. KAN-201의 AI 최대 대수(3)에 맞춘 값이다. AI는 호스트마다 추론을 한 번에 하나만 돌리므로(8GB에서 2건이면 OOM) AI가 1대 고정인 지금(KAN-381) 뒤의 2건은 AI 안에서 차례를 기다린다. |
| `ai/ACCENTURY_AI_ANALYSIS_TIMEOUT_SECONDS` | `75` | AI 자신의 상한 (lock 대기와 워커 재적재 대기 포함). backend보다 짧아야 AI가 먼저 끊고 503을 돌려준다. 한 호스트에 겹친 호출 6건(태스크당 전달 워커 3개 x 롤링 배포 중 태스크 2개)의 6 x P95 11초 = 67초와 워커 재적재 31초 + 추론 11초 = 42초를 각각 덮는 값이다. 짧으면(25초, 40초) 추론 중인 요청을 끊어 멀쩡한 워커를 죽이고 재전송이 새 워커를 또 죽이는 연쇄가 된다. 두 시나리오의 합(97.6초)은 덮지 않는다 - 그때는 backend 회로 차단기가 연속 5회 실패에서 열려 호출을 멈추므로 연쇄가 자기수렴한다 (KAN-28). |

같은 티켓의 관련 값: backend의 읽기 타임아웃은 재전송하지 않는다 (`ANALYSIS_TIMEOUT` 즉시 종결, 연결 실패와 5xx만 2회
재전송). 폴링 혼잡 임계치는 10(AI 1분 처리량 약 11건), 디스패처 큐 용량은 30(1건 약 6초면 약 3분이라 `queued-timeout` 5분 안이다), AI compose
`start_period`는 90초, `analysis-backlog-high` 경보 임계치는 혼잡 임계치의 두 배인 20이다. **값을 바꿀 때는 위 관계를 함께
본다** - backend는 기동 시점에 이 관계를 검사하고 어긋나면 뜨지 않는다 (`AnalysisDispatchConfig`).

**`dispatch-concurrency`는 전역 상한이 아니다.** 태스크 하나가 보내는 동시 호출만 묶으므로, 롤링 배포로 태스크가 둘
뜨면 그만큼 AI에 동시에 들어간다. 한 호스트에 겹치는 호출 수는 "태스크 수 x 3 / AI 대수"이고, backend 태스크와 AI는
KAN-381부터 둘 다 1대 고정이다 (값의 근거는 `modules/config/main.tf`).

| backend 태스크 | AI 1대에 겹치는 호출 | 맨 뒤 요청의 소요 | AI 상한 75초 |
| --- | --- | --- | --- |
| 1 (평시) | 3 | 약 33초 | 안 |
| 2 (롤링 배포 중) | 6 | 약 67초 | 안 |
| 3 (KAN-168의 스케일아웃) | 9 | 약 100초 | 밖. KAN-381부터 태스크가 1개 고정이라 생기지 않는다 |

상한 밖 구간에서 일곱 번째 요청을 그대로 추론에 넣으면 66.6초에 시작해 **추론 도중** 75초 상한에 걸리고, 그 취소가
멀쩡한 워커를 죽여 재적재 31초가 뒤 요청까지 민다. 그래서 AI는 lock을 잡은 시점에 상한까지 남은 시간이 여유분(기본
15초, `ACCENTURY_AI_INFERENCE_RESERVE_SECONDS`)보다 적으면 추론을 시작하지 않고 429로 돌려준다 (KAN-272,
`ai/app/track1.py`의 `_require_inference_budget`). 추론 전 거절이라 backend는 시도 예산을 깎지 않고 재전송 예산(2회)
안에서 다시 보내고, 다 쓰면 `ANALYSIS_UNAVAILABLE`로 종결해 재업로드를 연다. AI 로그의 `과부하로 추론 전 거절`이 이
경우다 - 보이면 한 호스트에 호출이 너무 많이 겹친 것이다.

기다리는 요청이 **도는 추론을 방해하지는 않는다** - 취소는 자기 차례를 기다리는 지점에서 끊기고 워커를 죽이지 않는다
(`ai/app/track1.py`). 그래서 증상은 "느려지고 일부가 재전송된다"이지 "전부 죽는다"가 아니다. 전역 한 건으로 묶는 일은
다중 인스턴스 상태를 다루는 KAN-167의 몫이다.

## 운영 확인

ai 호스트는 SSM Session Manager로 접속한 뒤 본다.

```
systemctl status accentury          # 마지막 기동 결과
journalctl -u accentury -n 50       # 기동 스크립트 로그 (어느 태그를 읽었는지)
docker compose -f /opt/accentury/docker-compose.yml --env-file /run/accentury/compose.env ps
```

backend는 호스트가 없다 - [`backend.md`](backend.md)의 `describe-services`와 `logs tail`로 본다. ai 컨테이너는
호스트 8000(ai-sg가 backend-sg만 허용)을 발행하고 `restart: unless-stopped`라 프로세스가 죽으면 docker가 다시 띄우며,
호스트가 재부팅되면 systemd 유닛이 SSM 값을 새로 읽어 `up -d`를 다시 건다. ai 호스트 자체가 죽거나 호스트가 Unhealthy를
알리면 ASG가 교체하고, 새 인스턴스는 준비된 뒤 이름을 자기 IP로 바꾼다 (KAN-381). backend 태스크가 죽으면 ECS 서비스가
새 태스크를 띄운다 - 1개 고정이라 그동안(0.25 vCPU에서 C1 한정 기준 약 2분 추정) 서비스가 멈춘다.
