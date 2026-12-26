# infra - Terraform으로 prod 환경 구축

AWS 스택은 prod 한 벌이고, `envs/prod`가 `modules/`의 모듈을 불러 짓는다.
콘솔로 먼저 짓고 나중에 코드를 맞추는 순서는 금지다.

이 파일은 무엇이 있고 어디를 보면 되는지만 담는다. 운영 절차는 [`docs/ops/`](../docs/ops), 실증 기록과 설계
결정은 [`docs/wiki/`](../docs/wiki)에 있다.

## 문서 지도

| 하려는 일 | 문서 |
| --- | --- |
| Terraform 작업 규칙, 처음 구축, 재구축, 철거 | [`docs/ops/teardown.md`](../docs/ops/teardown.md) |
| GitHub 환경, 변수, 브랜치 보호, Dependabot | [`docs/ops/github.md`](../docs/ops/github.md) |
| 이미지 배포, 롤백, Release 승격, 정적 자산 게시(App Link, 등급 이미지), 모델 베이스 이미지 push | [`docs/ops/deploy.md`](../docs/ops/deploy.md) |
| backend Fargate 서비스(크기와 태스크 수) | [`docs/ops/backend.md`](../docs/ops/backend.md) |
| ai 호스트(ASG, 이름 등록, 부팅, AMI 갱신, 교체) | [`docs/ops/ai-host.md`](../docs/ops/ai-host.md) |
| SSM 파라미터, 시크릿 회전, 재구축 뒤 자리 표시 값 주입 | [`docs/ops/secrets-ssm.md`](../docs/ops/secrets-ssm.md) |
| WAF, 전송 구간 TLS, GuardDuty와 CloudTrail | [`docs/ops/waf-edge.md`](../docs/ops/waf-edge.md) |
| 경보, 슬랙 알림 | [`docs/ops/alarms.md`](../docs/ops/alarms.md) |
| 관측성 지표 | [`docs/ops/observability.md`](../docs/ops/observability.md) |
| RDS 운영자 접속, Flyway 이력 복구 | [`docs/ops/rds-flyway.md`](../docs/ops/rds-flyway.md) |
| 실증 결과와 측정치 | [`docs/wiki/infra-history.md`](../docs/wiki/infra-history.md) |
| 설계 결정과 그 이유 | [`docs/wiki/infra-decisions.md`](../docs/wiki/infra-decisions.md) |
| 개인정보처리방침, App Link 검증 파일, 등급 이미지 원본 | [`privacy/`](privacy/README.md), [`well-known/`](well-known/README.md), [`share-assets/`](share-assets/README.md) |

## 구조

```
infra/
  bootstrap/          계정 공유 리소스. 여기만 로컬 state.
                      state 백엔드(S3), ECR 리포지토리 3개, GitHub OIDC 공급자, ECS 서비스 연결 역할,
                      음성 전용 버킷 accentury-voice-<계정>(voice.tf), CloudTrail과 GuardDuty(audit.tf)
  modules/
    network/          VPC, 서브넷, 보안 그룹 4종(alb, backend, rds, ai), 내부 호출용 프라이빗 DNS 영역
    data/             RDS PostgreSQL 16
    fargate/          backend ECS Fargate 서비스 - 클러스터, 태스크 정의(ARM64 0.25 vCPU / 1 GB), 서비스(태스크 1개), 실행 역할과 태스크 역할, 로그 그룹
    ai-host/          ai 전용 EC2 - ASG(1대 고정)와 시작 수명 주기 훅, 부팅 자산 S3 버킷, 운영 compose, 기동 스크립트, systemd 유닛, egress 가드와 health 타이머(이름 등록과 상태 보고)
    ai-ami/           ai 호스트 사전 적재 AMI용 EC2 Image Builder 파이프라인. 쓰지 않아 꺼 두었다.
    config/           backend, ai 환경 변수의 정본인 SSM 파라미터와 시크릿 (write-only 시크릿은 state에 값이 없다)
    edge/             internal ALB(대상 그룹 ip), VPC 오리진, CloudFront, web S3 버킷
    waf/              CloudFront 앞단 웹 ACL. us-east-1 프로바이더로 호출한다
    monitoring/       SNS 이메일과 CloudWatch 경보 15개
    slack-alerts/     슬랙 Chatbot 채널 설정, AI 인스턴스 교체 알림 Lambda(scale_notify), 음성 수집 리포트 Lambda와 Scheduler,
                      GuardDuty 결과 규칙과 전달 실패 경보
    deploy/           GitHub Actions가 OIDC로 맡는 역할 - 이미지 배포, 웹 배포, 이미지 빌드
  envs/
    prod/             main.tf + terraform.tfvars + backend.tf(state key)
  privacy/            개인정보처리방침 원본과 게시 테스트
  well-known/         App Link 검증 파일 원본
  share-assets/       등급 공유 이미지 원본
```

workspace가 아니라 디렉토리 분리를 쓴다. workspace는 현재 선택된 환경이 눈에
보이지 않아 prod에 실수로 apply할 위험이 있다. 디렉토리가 갈려 있으면 어느
환경을 만지는지 경로로 드러난다.

환경마다 달라질 값은 `envs/prod`의 `terraform.tfvars`와 `backend.tf`(state key)에 모은다. `main.tf`를 비롯한
나머지 파일은 환경 이름을 직접 쓰지 않고 `var.env` 같은 변수로 받는다.

## 구성도

요청은 위에서 아래로 한 줄로만 내려가고, 각 단계는 바로 앞 단계의 보안 그룹만 허용한다 (참조 사슬).
인터넷에서 ALB, 8080, 8000, 5432에 직접 닿을 길이 없고, ai는 backend 태스크만 8000으로 부를 수 있으며
backend는 요청마다 공유 시크릿 헤더를 싣는다.

```
사용자 (Android, iOS 앱 / 스탠드얼론 웹)
  │  https://accentury.app
  ▼
Route 53 호스팅 영역 ── Porkbun에서 NS 위임 ── ACM 인증서 2장 (us-east-1, 서울)
  │
  ▼
┌──────────────────────────────────────────────────────────────────┐
│ CloudFront 배포 (단일 출처, PriceClass_200)                         │
│   [WAF 웹 ACL us-east-1: 관리형 3종 + 본문 규칙 차단 1종 + rate 3종]   │
│   기본 /*            → S3 web 버킷 (SPA 재작성 Function)          │
│   /v0/*  /admin/v0/* → VPC 오리진 (캐싱 끔)                       │
└──────┬─────────────────────────────────┬─────────────────────────┘
       │                                 │ VPC 오리진 ENI
       ▼                                 │ (CloudFront-VPCOrigins-Service-SG)
  S3 web 버킷                            │
  (웹 번들, 등급 이미지,                 │
   개인정보처리방침,                     │
   App Link 검증 파일)                   │
                                         │
═══════ VPC 10.0.0.0/16 (피어링/NAT/VPC 엔드포인트 없음) ═══════
                                         │
  사설 서브넷 x2 (AZ a, c)               ▼
  ┌──────────────────────────────────────────────────────────────┐
  │ internal ALB  alb-sg: VPC 오리진 SG → 443만 (HTTPS)             │
  │   대상 그룹 ip:8080, 헬스체크 /actuator/health 10초 x 3          │
  │   등록 해제 지연 30초                                            │
  └──────────────────────────┬───────────────────────────────────┘
                             │ 8080 (backend-sg: alb-sg만)
  퍼블릭 서브넷 x2           ▼
  ┌──────────────────────────────────────────────────────────────┐
  │ ECS 클러스터 accentury-{env}  용량 공급자 FARGATE만               │
  │   서비스 backend  태스크 1개, 롤링 배포, 회로 차단기 + 자동 롤백 │
  │   태스크 정의 accentury-{env}-backend  0.25 vCPU / 1 GB, ARM64   │
  │   ┌──────────────┐  awsvpc ENI + 퍼블릭 IP                      │
  │   │ backend :8080│ Spring Boot, secrets = SSM 27개, 로그 → CloudWatch │
  │   └──┬───────┬───┘  stopTimeout 120초, 회로 상태 지표              │
  └──────┼───────┼────────────────────────────────────────────────┘
         │       │ http://ai.accentury.internal:8000 (= 준비된 AI 인스턴스가 쓰는 A 레코드)
         │       │ + X-Accentury-Internal-Token (ai-sg: backend-sg만 8000)
         │       ▼
         │      ┌──────────────────────────────────────────────────────┐
         │      │ ai 호스트 EC2 t3.small x86, ASG 1대 고정              │
         │      │   health 200 뒤 레코드 UPSERT, 그다음 시작 훅 완료     │
         │      │   루트 40GiB, ai 컨테이너 mem_limit 1400m              │
         │      │   iptables DOCKER-USER: 컨테이너 → VPC 밖 egress DROP  │
         │      │   IMDSv2 hop limit 1, health 타이머 → CloudWatch       │
         │      │   docker compose (docker-compose.ai.yml)               │
         │      │   ┌────────────────┐                                   │
         │      │   │ ai :8000        │ FastAPI 워커 1 + 실모델 워커 프로세스 1 │
         │      │   └────────────────┘                                   │
         │      └──────────────────────────────────────────────────────┘
         │ 5432 (rds-sg: backend-sg만)
         ▼  사설 서브넷 x2 (AZ a, c)
  ┌──────────────────────────────────────────────────────────┐
  │ RDS PostgreSQL 16  db.t4g.micro, 단일 AZ, 백업 7일          │
  │   마스터 비밀번호 = Secrets Manager 관리형                 │
  │   스키마 = Flyway 마이그레이션                              │
  │   Refresh 토큰, 게스트 발급 상한, 번역 일일 한도 테이블     │
  └──────────────────────────────────────────────────────────┘

밖으로 거는 연결 (퍼블릭 서브넷 + 퍼블릭 IP라 NAT도 VPC 엔드포인트도 없다)
  ├─ backend 실행 역할: ECR pull, CloudWatch Logs, SSM /accentury/{env}/* → secrets
  │    (태스크가 시작할 때 ECS 에이전트가 읽어 컨테이너 env로 준다. 정본은 config 모듈)
  ├─ backend 태스크 역할: Secrets Manager RDS 마스터 시크릿(연결 시점, 7일 회전 추종)
  │    CloudWatch PutMetricData accentury/backend (Micrometer)
  │    S3 음성 버킷 accentury-voice-<계정>/<env>/* PutObject (동의한 세션만)
  │    S3 번역 기록 버킷 accentury-translator-prompt-<계정>/translations/* PutObject
  ├─ backend → Gemini API (번역, HTTPS 443)
  ├─ ai 호스트: SSM Session Manager, SSM /accentury/{env}/ai/*와 IMAGE_TAG → ai.env, ECR pull,
  │    부팅 자산 S3 버킷, CloudWatch accentury/ai (health 타이머)
  ├─ SSM IMAGE_TAG (배포 파이프라인이 쓴다): ai 호스트가 compose 보간에, Terraform이 backend
  │    태스크 정의 image에 읽는다 - 두 서비스가 같은 SHA다
  ├─ ECR accentury/backend, accentury/ai (commit SHA 태그)
  └─ ECR accentury/ai-model (실모델 베이스 이미지, 모델 해시 태그, 사람이 push)

배포 파이프라인 (GitHub Actions, OIDC, modules/deploy의 빌드 역할과 prod 배포 역할)
  infra PR test.yml terraform job → fmt, validate (AWS 자격 증명 없음, plan과 apply는 사람이 로컬에서)
  이미지 deploy.yml
    Dev 병합     → 이미지 빌드 → ECR push(SHA)
                   → 러너 검증(올린 backend + 가짜 AI compose 풀스택 스모크, 실모델 ai 1400MiB 상한 기동과 계약 스위트,
                      arm64 러너에서 backend arm64 변형 스모크) → verified 태그
    Release 병합 → 재빌드 없이 Dev 이력의 최신 빌드 SHA(verified 필수) → (environment 승인) → SSM IMAGE_TAG 갱신
                   → ai 호스트 Run Command reload → healthy
                   → backend 태스크 정의 리비전 등록 → ecs update-service → rolloutState COMPLETED
                   → 실패 시 역순 롤백(backend 직전 태스크 정의, ai 직전 SHA) → E2E 스모크
    롤백         → 수동 실행(prod)에 이전 SHA 입력, 같은 절차
  웹 번들은 Accentury_App의 web-deploy.yml이 Release 병합 때 S3 업로드 + CloudFront 무효화를 한다.

운영
  ├─ CloudWatch 경보 16개(monitoring 15 + GuardDuty 전달 실패 1) → SNS 이메일 (일부는 슬랙)
  ├─ 슬랙 Chatbot: 인프라 알림 채널, AI 인스턴스 교체 알림(EventBridge → Lambda scale_notify),
  │    음성 수집 리포트(Scheduler → Lambda voice_report)
  ├─ 감사: CloudTrail(관리 이벤트), GuardDuty(S3 보호, 심각도 4 이상은 인프라 알림 채널로)
  └─ Terraform: bootstrap + envs/prod (환경 값은 terraform.tfvars)
```

## 환경 값

Terraform 입력 중 환경에 딸린 값은 `envs/prod`의 `terraform.tfvars`와 `backend.tf`의 state key가 전부다. 그 값이 어디로
흘러가는지의 표다.

| 항목 | prod | 흘러가는 곳 |
| --- | --- | --- |
| 도메인 | `accentury.app` | CloudFront 대체 도메인, Route 53, `ACCENTURY_RESULT_WEBTESTURL`, `ACCENTURY_RESULT_ASSETBASEURL` |
| VPC CIDR | `10.0.0.0/16` | 서브넷 4개, `ACCENTURY_TRUSTEDPROXIES` |
| RDS 엔드포인트 | `accentury-prod.<id>.ap-northeast-2.rds.amazonaws.com` | `SPRING_DATASOURCE_URL` (apply 후 output `rds_endpoint`) |
| RDS 마스터 시크릿 | `rds!db-<uuid>` | `SPRING_DATASOURCE_URL`의 `secretsManagerSecretId`, backend 태스크 역할 정책 |
| SSM 경로 | `/accentury/prod/*` | backend 실행 역할 정책과 태스크 정의 secrets, ai 호스트 역할 정책과 기동 스크립트, backend 태스크 정의의 `IMAGE_TAG` 조회 |
| backend secrets 개수 | 27개 | 공통 24개 + 음성 저장 2개 + 번역 기록 버킷 1개 (`modules/config/outputs.tf`의 `parameter_names`) |
| RDS 삭제 보호, 최종 스냅샷 | 켬, 남김 | `db_deletion_protection`, `db_skip_final_snapshot` |
| 배포 역할 ECR push | 불가 | `ci_image_push` - `modules/deploy` image-deploy 정책 (승격 모델) |
| 이미지 빌드 역할 | 있음 | `github_build_environment = "build"` - `modules/deploy` image-build 정책(ECR 읽기와 push만). 계정에 하나뿐이라 prod 스택이 갖는다 |
| 음성 저장 | 켬 | `training_bucket_enabled` - 음성 전용 버킷 `accentury-voice-<계정>`의 `prod/` 접두사, 태스크 역할 PutObject, SSM 파라미터 2개 |
| 번역 기록 S3 | 켬 | `translation_records_enabled` - 버킷 `accentury-translator-prompt-<계정>`(prevent_destroy), 태스크 역할 PutObject, SSM `ACCENTURY_TRANSLATION_RECORDBUCKET` |
| 음성 수집 리포트 | 켬 | `voice_report_enabled` - slack-alerts 모듈의 리포트 Lambda와 Scheduler |
| 슬랙 채널 설정 소유 | 소유 | `slack_channel_configs_enabled`, `slack_infra_alerts_peer_envs = []`. 채널당 Chatbot 설정이 1개라 한 환경이 갖는다. 함께 붙일 다른 환경 토픽은 없다 |
| GuardDuty 결과 슬랙 알림 | 켬 | `slack_guardduty_findings_enabled` - slack-alerts 모듈의 GuardDuty 결과 규칙, 대상, infra 토픽 정책의 `events.amazonaws.com` 허용, 전달 실패 경보. GuardDuty가 계정 단위라 한 환경만 켠다 |
| AI AMI 파이프라인 | 끔 | `ai_ami_pipeline_enabled` - `modules/ai-ami`. 구운 AMI를 쓰지 않아 끈다. 다시 실험할 때만 켠다 |

그 밖의 주요 값과 정하는 곳: backend 태스크 ARM64 0.25 vCPU / 1 GB 1개(`modules/fargate` 기본값), AI 호스트 1대
t3.small과 루트 40GiB(tfvars `ai_instance_type`, `ai_root_volume_size`), 관리자 토큰과 내부 호출 토큰(환경별 난수, write-only).

역할 권한은 자기 환경으로 좁혀져 있다. backend 실행 역할과 태스크 역할, ai 호스트 역할은 자기 환경의 SSM 경로와
시크릿 ARN만 허용하고, 프라이빗 영역 `accentury.internal`은 그 환경 VPC에만 연결된다. ai 호스트 역할에 붙은
`AmazonSSMManagedInstanceCore`는 `ssm:GetParameter(s)`를 `*`로 열지만, 인라인 정책의 명시 Deny가 자기 환경 ai 경로와
`IMAGE_TAG` 밖의 파라미터 읽기를 막는다 (자세한 것은 [`docs/ops/secrets-ssm.md`](../docs/ops/secrets-ssm.md)).

## 옛 절 이름 색인

코드 주석이나 옛 PR, Jira가 이 파일의 옛 절 이름을 가리키면 아래에서 지금 위치를 찾는다.

| 옛 절 이름 | 지금 위치 |
| --- | --- |
| 사전 요건, 실행 절차, teardown 절차 | [`docs/ops/teardown.md`](../docs/ops/teardown.md) |
| GitHub 설정 (KAN-127) | [`docs/ops/github.md`](../docs/ops/github.md) |
| App Link 검증 파일 (KAN-32), 등급 공유 이미지 (KAN-132), 이미지 배포 파이프라인과 롤백 (KAN-128), 실모델 베이스 이미지 push (KAN-173) | [`docs/ops/deploy.md`](../docs/ops/deploy.md) |
| backend Fargate 서비스 (KAN-165), 크기와 태스크 수 (KAN-381) | [`docs/ops/backend.md`](../docs/ops/backend.md) |
| 종료 내결함성 실증 (KAN-169) | [`docs/wiki/infra-history.md`](../docs/wiki/infra-history.md) |
| 로그 전송 차단 실증 (KAN-203, `modules/ai-host/docker-compose.ai.yml` 주석이 가리킨다) | [`docs/wiki/infra-history.md`](../docs/wiki/infra-history.md)의 "로그 전송 차단 실증" 항목, 재현 절차는 [`docs/ops/observability.md`](../docs/ops/observability.md) "로그 전송 차단 재현 절차" |
| ai 호스트 컨테이너 기동 (KAN-124, KAN-36, KAN-201) | [`docs/ops/ai-host.md`](../docs/ops/ai-host.md), SSM과 시크릿 부분은 [`docs/ops/secrets-ssm.md`](../docs/ops/secrets-ssm.md) |
| WAF 웹 ACL (KAN-149), 전송 구간과 엣지 보안 (KAN-245) | [`docs/ops/waf-edge.md`](../docs/ops/waf-edge.md) |
| 경보와 알림 (KAN-134) | [`docs/ops/alarms.md`](../docs/ops/alarms.md) |
| 관측성 지표 (KAN-38) | [`docs/ops/observability.md`](../docs/ops/observability.md) |
| RDS 운영자 접속과 Flyway 재베이스라인 (KAN-220) | [`docs/ops/rds-flyway.md`](../docs/ops/rds-flyway.md) |
| 환경별 값 차이 (KAN-129), 구조, 구성도 | 이 파일. 환경별 값 차이는 "환경 값" 절이다 |
| 설계 결정 기록 | [`docs/wiki/infra-decisions.md`](../docs/wiki/infra-decisions.md) |
