# backend 서비스

backend를 띄우는 ECS Fargate 서비스의 구성, 이미지 태그 정합, 태스크 재기동, 태스크 크기와 수, 종료 동작을 다룬다.

관련 코드:
- [infra/modules/fargate](../../infra/modules/fargate) (클러스터, 태스크 정의, 서비스, 역할 2개)
- [infra/modules/config/outputs.tf](../../infra/modules/config/outputs.tf) (`parameter_names` = 태스크 정의 secrets 목록)
- [.github/workflows/deploy.yml](../../.github/workflows/deploy.yml) (이미지 반영)
- [scripts/load_resilience.py](../../scripts/load_resilience.py) (종료 내결함성 부하 생성기)
- `backend/src/main/java/app/accentury/backend/common/DeploymentConfigGuard.java` (기동 시 필수 설정 검사)
- [backend/Dockerfile](../../backend/Dockerfile) (JVM 힙 비율 `MaxRAMPercentage`, JIT 한정 `TieredStopAtLevel`)

이미지 반영 절차는 [deploy.md](deploy.md)에 있다. 실증 기록은 docs/wiki/infra-history.md의 KAN-165, KAN-168, KAN-169 항목이고, 크기와 수를 줄인 결정은 docs/wiki/infra-decisions.md의 KAN-381 항목이다.

## 구성 (KAN-165)

backend는 `modules/fargate`가 만드는 ECS Fargate 서비스다. EC2 위 docker compose(KAN-124)를 대체했고, ai는 그대로 전용 EC2(ASG)다.

| 구성 | 값 | 비고 |
| --- | --- | --- |
| 클러스터 | `accentury-{env}`, 용량 공급자 `FARGATE`만 | `FARGATE_SPOT`은 연결하지 않는다(2026-09-01 결정). Container Insights 끔 |
| 태스크 정의 | 패밀리 `accentury-{env}-backend`, 0.25 vCPU / 1 GB, `ARM64`(Graviton, KAN-381), 컨테이너 `backend` 1개 | image = ECR `accentury/backend:<SSM IMAGE_TAG>`, secrets = config 모듈의 SSM 파라미터(staging 26개, prod 27개, 아래), `stopTimeout` 120초, awslogs `/accentury/{env}/backend`(14일), 컨테이너 healthCheck = compose와 같은 bash `/dev/tcp` 검사(interval 10초, retries 6, startPeriod 240초). 이미지는 amd64와 arm64를 함께 담는다(`scripts/push-images.sh`) |
| 서비스 | `backend`, desired 1 고정, 용량 공급자 전략 `FARGATE` weight 1 | 롤링 배포(min 100% / max 200%), 회로 차단기 + 자동 롤백, `health_check_grace_period_seconds` 300초, 퍼블릭 서브넷 + 퍼블릭 IP, `backend-sg`, 대상 그룹 ip:8080. 오토스케일링은 없다(아래 "태스크 크기와 수") |
| 실행 역할 | `accentury-{env}-backend-execution` | `AmazonECSTaskExecutionRolePolicy`(ECR pull, 로그) + 이 환경 config 파라미터(secrets 목록과 같다)의 `ssm:GetParameters`. ECS 에이전트 몫이라 컨테이너 안에서는 보이지 않는다 |
| 태스크 역할 | `accentury-{env}-backend-task` | 아래 표. 애플리케이션이 SDK 기본 체인으로 받는다. IMDS hop limit 조정이 없다 |

secrets 목록은 `modules/config/outputs.tf`의 `parameter_names`다. 이 중 기동 때 비어 있으면 안 되는 이름과 프로퍼티의 대응은 backend의 `DeploymentConfigGuard.SSM_NAMES`가 정본이다 ([`secrets-ssm.md`](secrets-ssm.md)). 공통 24개에 음성 저장 파라미터 2개(`training_bucket_enabled`, 두 환경 true)가 붙어 staging 26개, 번역 기록 버킷 파라미터 1개(`translation_records_enabled`, prod만 true)가 더 붙어 prod 27개다. 저장을 끈 환경의 목록에는 그 이름이 없다.

태스크 역할의 권한은 애플리케이션이 실제로 부르는 것뿐이다.

| 권한 | 대상 | 환경 |
| --- | --- | --- |
| `secretsmanager:GetSecretValue` | RDS 마스터 시크릿(KAN-129, 7일 회전이라 값을 복사하지 않는다) | 두 환경 |
| `cloudwatch:PutMetricData` | 네임스페이스 `accentury/backend` 조건(KAN-36) | 두 환경 |
| `s3:PutObject` | 음성 전용 버킷의 `<env>/*`(KAN-201, KAN-269). Get, List, Delete는 없다 | 두 환경(`training_bucket_enabled`) |
| `s3:PutObject` | 번역 기록 버킷의 `translations/*`(KAN-266). Get, List, Delete는 없다 | prod만(`translation_records_enabled`) |

ECS Exec(대화형 접속)은 일부러 켜지 않았다(2026-09-02 결정). 태스크 안에서 재현해야 하는 상황이 오면 서비스에 `enable_execute_command = true`를 주고 태스크 역할에 ssmmessages 4종(CreateControlChannel, CreateDataChannel, OpenControlChannel, OpenDataChannel)을 더한 뒤 새 배포를 강제한다.

## 이미지 태그 정합

**이미지 태그의 정본은 SSM `IMAGE_TAG` 하나다.** Terraform은 그 값을 data 소스로 읽어 태스크 정의 image에 넣고, 파이프라인은 서비스가 도는 리비전을 복제해 image만 바꾼 리비전을 등록한다. 태스크 정의가 `track_latest = true`라 Terraform은 자기가 만든 리비전이 아니라 패밀리의 최신 ACTIVE 리비전을 state로 읽는다. 그래서 파이프라인 배포 뒤에도 "SSM 태그 = 배포된 태그 = 최신 리비전의 image"가 성립해 `terraform plan`이 No changes다.

반대로 `modules/fargate`의 태스크 정의(cpu, secrets, stopTimeout 등)를 고쳐 apply하면 Terraform이 새 리비전을 만들고 서비스를 갱신해 굴린다. apply가 서비스 안정까지 기다린다. 두 주체가 같은 패밀리에 리비전을 쌓되 바꾸는 것이 다르고, **파이프라인이 실패한 리비전을 deregister하는 것이 이 정합의 조건이다.** 파이프라인이 만든 리비전에는 프로바이더 default_tags가 없어 태스크 정의의 태그는 `ignore_changes`다(비용 태그는 서비스가 태스크에 전파한다).

첫 구축에서는 SSM `IMAGE_TAG`가 먼저 있어야 plan이 선다.

**인프라 apply와 이미지 배포는 겹치지 않게 한다.** IMAGE_TAG를 plan 시점에 읽으므로, plan과 apply 사이(또는 `-out`으로 저장한 plan을 나중에 쓰는 사이)에 파이프라인이 배포하면 apply가 서비스를 옛 이미지로 되돌리고도 성공으로 끝난다. state 잠금은 apply끼리만 막고 파이프라인과는 안 겹친다. **apply 전에 Actions "Image Deploy"가 도는 중인지 확인하고, 저장한 plan은 재사용하지 않는다.**

**필수 SSM 파라미터를 더하는 변경은 apply가 먼저, 그 코드를 실은 이미지 배포가 다음이다.** 파이프라인은 태스크 정의의 secrets를 바꾸지 않으므로, 순서가 뒤집히면 `DeploymentConfigGuard`가 기동을 세우고 자동 롤백된다([deploy.md "필수 SSM 파라미터를 더할 때의 순서"](deploy.md#필수-ssm-파라미터를-더할-때의-순서)).

## 설정 값을 바꾼 뒤 재기동

secrets는 태스크가 시작할 때 한 번 읽힌다. SSM 값이 바뀌어도(관리자 토큰 재발급 등) 도는 태스크에는 반영되지 않으므로 태스크를 새로 띄운다.

```
aws ecs update-service --cluster accentury-staging --service backend --force-new-deployment
```

## 운영 확인

```
cd infra/envs/staging
cluster=$(terraform output -raw ecs_cluster_name)
aws ecs describe-services --cluster "$cluster" --services backend \
  --query 'services[0].[status,runningCount,taskDefinition,deployments[].[id,status,rolloutState,rolloutStateReason]]' --output json
aws ecs list-tasks --cluster "$cluster" --service-name backend                       # 도는 태스크
aws logs tail "$(terraform output -raw backend_log_group)" --since 10m --follow       # 컨테이너 로그
aws ecs describe-services --cluster "$cluster" --services backend --query 'services[0].events[:10]'  # 서비스 이벤트 (배포, 교체 사유)
```

## 헬스체크 유예와 회로 차단기

`health_check_grace_period_seconds`(300초)와 컨테이너 healthCheck `startPeriod`(240초)는 0.25 vCPU의 기동 추정 약 170초에 ALB 정상 판정 약 30초와 여유를 더한 값이다 (KAN-381). 0.5 vCPU에서는 기동이 약 85초(2026-12-10 prod 실측, 2026-09-02 staging 실측은 Spring 기동 71초)라 150초와 120초였고, 0.25 vCPU는 버스트가 없어 그 두 배로 봤다. 2026-12-16 맥 arm64 실측에서는 0.25 vCPU가 0.5 vCPU보다 2.8배 느려 기본 JIT이면 약 240초로 추정됐고, 그래서 JIT을 C1까지만 쓰게 했다(아래 "태스크 크기와 수"의 JIT 컴파일러). 그러면 약 95초로 추정된다. 값은 prod 배포 2회의 실측으로 확정한다 - 기준은 두 번 모두 기동이 유예보다 30초 이상 짧은 것이다. 이보다 짧으면 기동 중인 태스크를 ECS가 unhealthy로 판정해 교체를 반복하고, 회로 차단기가 3회에 배포를 접는다. 길면 죽은 이미지를 배포했을 때 회로 차단기 판정(실패 3회, 회당 grace period + 헬스체크 + 교체)이 그만큼 늦어진다.

회로 차단기가 실패 3회를 채우는 데 15분 안팎이 걸린다(0.5 vCPU와 유예 150초 시절 기준, 유예 300초에서는 더 길다). 회당 태스크 시작 45초 + (pull 재시도 약 1분 30초 또는 grace + 헬스체크 판정) + 교체 대기이고, ECS가 실패 횟수를 평가하는 주기가 더해진다. 파이프라인의 rolloutState 대기 상한 20분은 이 값 기준이다. 그보다 빨리 되돌리려면 `thresholdConfiguration`(COUNT)이 필요한데 프로바이더 6.61에 아직 없다.

## 태스크 크기와 수 (KAN-381)

태스크는 ARM64(Graviton) 0.25 vCPU / 1 GB 1개로 고정이다 (2026-12-08, 2026-12-10 결정). 그 전에는 x86 0.5 vCPU / 2 GB를
Application Auto Scaling이 1개에서 3개로 조절했다 (KAN-168, 목표 추적 `ALBRequestCountPerTarget` 태스크당 분당 1000건).
결정의 근거는 2026-12-10 prod 실측이다.

| 항목 | 0.5 vCPU, 2 GB (실측) | 0.25 vCPU, 1 GB (추정) |
| --- | --- | --- |
| 평소 CPU (최근 14일 분당 최댓값) | p99 6.7%, 기동을 뺀 최고 34% | p99 약 13%, 최고 약 68% |
| 요청량 | 피크 분당 68건, 응답 p99(시간별) 중앙값 0.16초 | 같음 |
| 기동 시간 | 약 85초, 그동안 CPU 100% | 약 95초(C1 한정, 기본 JIT이면 약 240초) |
| 메모리 | 약 675 MB로 일정(33%) | 약 66%. 힙 상한은 60%(약 614 MB, `backend/Dockerfile`) |

| 값 | 어디서 바꾸나 | 비고 |
| --- | --- | --- |
| CPU, 메모리, 아키텍처 | `modules/fargate/variables.tf`의 `task_cpu`, `task_memory`, `cpu_architecture` 기본값 | 두 환경이 같아야 해서 tfvars가 아니다. 이미지가 두 아키텍처를 담아 `X86_64`로 되돌려도 같은 이미지가 돈다. |
| JVM 힙 비율 | `backend/Dockerfile`의 `JAVA_OPTS`(`MaxRAMPercentage` 60) | 75%면 1 GB에서 힙이 찰 때 힙 밖 메모리(200 MB에서 300 MB)와 합쳐 한도를 넘어 Java 오류 로그 없이 강제 종료될 수 있다. 2 GB로 물러서도 60%면 힙 1.2 GB라 충분하다. |
| JIT 컴파일러 | `backend/Dockerfile`의 `JAVA_OPTS`(`TieredStopAtLevel=1`, C1까지만) | 기본값이면 C2 컴파일이 기동 중의 적은 CPU를 Spring 초기화와 나눠 써 0.25 vCPU에서 기동이 크게 늘어나는 것으로 본다. 2026-12-16 맥 arm64 실측(0.25 vCPU, 1 GB 한도)의 Spring 기동은 기본 75.2초, C1만 29.4초(0.5 vCPU 기본 27.2초)였다. 대가는 최고 처리 성능이 C2보다 낮은 것인데 평소 CPU p99가 6.7%(0.5 vCPU 기준)라 여유가 있다. |
| 태스크 수 | `desired_count`(1) | 오토스케일링이 없어 Terraform이 이 값을 다시 소유한다. 늘리면 인메모리 상태(요청 제한, 회로, 혼잡 판정)가 태스크마다 갈라진다 (KAN-167). |

1개 고정의 대가는 태스크가 죽으면 새 태스크가 기동할 때까지(0.25 vCPU에서 C1 한정 기준 약 2분 추정) 서비스가 멈추는 것이다. 배포는 롤링이라
새 태스크가 healthy가 된 뒤 옛 태스크를 내린다. 확인 기준과 물러서는 크기는 다음과 같다 (KAN-381).

| 확인 | 기준 | 못 넘으면 |
| --- | --- | --- |
| 기동 시간 | 배포 2회 모두 헬스 체크 유예(300초)보다 30초 이상 짧다 | ARM 0.5 vCPU / 1 GB (backend 월 약 3.1만 원) |
| 메모리 | 실사용 피크에서 최대 80% 이하이고 강제 종료가 없다 | ARM 0.25 vCPU / 2 GB (월 약 2.5만 원) |
| 응답 시간 | p99가 바꾸기 전보다 크게 나빠지지 않는다 | 위 둘 중 원인에 맞는 쪽 |
| 복구 시간 | 태스크를 강제로 멈춘 뒤 다시 healthy가 되기까지를 잰다 | 기록만 한다 |

통과하면 backend는 월 약 2.1만 원이다 (공인 IP 포함, 그 전 x86 0.5 vCPU / 2 GB는 약 4.3만 원). 운영 확인:

```
aws ecs describe-services --cluster accentury-prod --services backend \
  --query 'services[0].[desiredCount,runningCount,taskDefinition]' --output text
aws ecs describe-task-definition --task-definition accentury-prod-backend \
  --query 'taskDefinition.[cpu,memory,runtimePlatform.cpuArchitecture]' --output text
aws cloudwatch get-metric-statistics --namespace AWS/ECS --metric-name MemoryUtilization \
  --dimensions Name=ClusterName,Value=accentury-prod Name=ServiceName,Value=backend --statistics Maximum --period 300 \
  --start-time "$(date -u -v-24H +%FT%TZ)" --end-time "$(date -u +%FT%TZ)" --output table   # 하루 메모리 최대
```

## 종료 동작 (KAN-166, KAN-169)

**진행 중 분석은 SIGTERM에 잡히지 않는다.** stop-task든 롤링 배포든 ECS는 먼저 ALB 대상을 등록 해제하고 드레인(대상 그룹 `deregistration_delay` 30초)을 끝낸 뒤에야 SIGTERM을 보낸다. 실측으로 호출부터 SIGTERM까지 약 50초였다. 그 사이 새 요청은 오지 않고 이미 받은 분석은 `ai-timeout`(실모델 85초, KAN-172) 안에 끝나므로, KAN-166 4단계 종료가 시작될 때 실행 중이거나 대기 중인 작업은 정상 경로에서 0건이다. KAN-166의 워커 배수(예산 90초)는 AI 응답이 ECS 드레인 창보다 길어질 때만 쓰이는 두 번째 방어선이다. `stopTimeout` 120초가 그 종료 예산이다.

실패 격리와 재녹음이 실제로 쓰이는 곳은 롤링 배포의 ai 컨테이너 reload 창(약 25초)이다. 그 창에 접수된 문항은 `RETRYABLE_FAILED(ANALYSIS_UNAVAILABLE)`로 격리되고 재업로드로 COMPLETED가 된다.

Flyway는 미래 버전 이력을 기본으로 무시하므로, 스키마가 앞선 DB에 옛 backend 이미지를 띄워도 기동은 막히지 않는다(KAN-169에서 확인). 옛 이미지로 되돌려도 되는지는 Flyway가 아니라 마이그레이션 내용으로 판단한다.

부하를 걸어 다시 확인하려면 `scripts/load_resilience.py`를 쓴다. CloudFront 경유 정의 조회 GET을 초당 N건 보내면서 응시자 스레드가 세션 생성, 음성 업로드, 폴링, 실패 문항 재업로드, 어휘 제출, 완료 확정을 반복하고, 세션에는 합성 트래픽 표시(KAN-138)를 붙인다.
