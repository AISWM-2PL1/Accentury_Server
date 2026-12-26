# 경보와 알림

CloudWatch 경보 전체 목록, 이메일(SNS)과 슬랙(AWS Chatbot) 알림 경로, 구독 확인과 경보 실증 절차다 (KAN-134, KAN-165, KAN-36, KAN-201, KAN-273, KAN-310).

관련 코드:

- [`infra/modules/monitoring/main.tf`](../../infra/modules/monitoring/main.tf) - SNS 토픽 `accentury-{env}-alerts`, 이메일 구독, 경보 15개
- [`infra/modules/monitoring/outputs.tf`](../../infra/modules/monitoring/outputs.tf) - `alarm_names`, `alerts_topic_arn`
- [`infra/modules/ai-host/ai-health-metric.sh`](../../infra/modules/ai-host/ai-health-metric.sh) - `accentury/ai` 지표를 올리는 호스트 타이머
- [`infra/modules/slack-alerts`](../../infra/modules/slack-alerts) - 슬랙 토픽, Chatbot 채널 설정, EventBridge 규칙, Lambda `scale_notify`와 `voice_report`, Scheduler, GuardDuty 결과 규칙과 전달 실패 경보(prod만, KAN-310)
- `infra/envs/*/variables.tf` - `alert_email`, `slack_team_id`, `slack_infra_alerts_channel_id`, `slack_daily_user_channel_id` 기본값
- `infra/envs/*/terraform.tfvars` - `voice_report_enabled`, `slack_channel_configs_enabled`, `slack_infra_alerts_peer_envs`

실증 기록과 측정치는 [docs/wiki/infra-history.md](../wiki/infra-history.md)의 KAN-134, KAN-165, KAN-36, KAN-273 항목에, 경보 설계 이유는 [docs/wiki/infra-decisions.md](../wiki/infra-decisions.md)에 있다. 관측성 지표와 그 위의 경보 상세는 [observability.md](./observability.md)다.

## 경보 전체 목록

prod는 무인으로 돈다. 서버가 죽은 것을 사용자보다 먼저 알아야 하므로 SNS 토픽
하나(`accentury-{env}-alerts`)에 이메일 구독을 걸고 CloudWatch 경보를 붙인다. 환경마다 1벌이고 지금 환경은 prod 하나다.
경보 이름은 전부 `accentury-{env}-` 접두사가 붙는다. 아래 표는 2026-12-16 코드 기준이다 (KAN-381).

### monitoring 모듈 (15개, 알림 경보)

전부 같은 토픽으로 ALARM과 OK 양쪽을 알린다. 해제 알림이 없으면 아직 죽어 있는지를 콘솔에서 확인해야 하기 때문이다. "슬랙"은 `#infra-alerts`에도 가는 경보다.

| 경보 | 지표 | 조건 | 결측 처리 | 슬랙 | 출처 |
| --- | --- | --- | --- | --- | --- |
| `no-healthy-target` | `AWS/ApplicationELB` `HealthyHostCount` (backend 대상 그룹) | 1분 최소 < 1이 2회 연속 | `breaching` | | KAN-165 |
| `alb-5xx` | `HTTPCode_ELB_5XX_Count` + `HTTPCode_Target_5XX_Count` 합 (지표 math) | 1분 합계 > 5가 2회 연속 | `notBreaching` | | KAN-134 |
| `rds-free-storage` | `FreeStorageSpace` | 5분 최소 < 2GiB | `missing` | | KAN-134 |
| `backend-cpu-high` | `AWS/ECS` `CPUUtilization` (ClusterName + ServiceName) | 1분 평균 >= 80%가 5회 연속 | `notBreaching` | | KAN-165 |
| `backend-mem-high` | `AWS/ECS` `MemoryUtilization` (ClusterName + ServiceName) | 1분 평균 >= 85%가 3회 연속 | `notBreaching` | | KAN-165 |
| `ai-unhealthy` | `accentury/ai` `Healthy` (차원 env, ai 호스트 타이머) | 1분 최대 < 1이 3회 연속 | `breaching` | | KAN-36, 통계는 KAN-201, 정본은 KAN-381 |
| `ai-circuit-open` | `accentury/backend` `accentury.ai.circuit.state.value` (차원 env, backend Micrometer) | 1분 최대 >= 2(열림)가 2회 연속 | `notBreaching` | | KAN-36 |
| `ai-disk-high` | `accentury/ai` `RootDiskUsedPercent` (차원 env, ai 호스트 타이머) | 1분 최대 >= 80%가 3회 연속 | `notBreaching` | 예 | KAN-36 B단계 |
| `ai-mem-high` | `accentury/ai` `MemoryUsedPercent` (차원 env, 호스트 대비, ai 호스트 타이머) | 1분 최대 >= 82%가 2회 연속 | `notBreaching` | | KAN-36 B단계, KAN-370 |
| `ai-temp-residue` | `accentury/ai` `TempFiles` | 5분 최대 >= 20이 2회 연속 | `notBreaching` | | KAN-38 |
| `analysis-backlog-high` | `accentury.analysis.processing.value` | 1분 최대 >= 12가 5회 연속 | `notBreaching` | | KAN-38, 임계 KAN-172 |
| `analysis-timeouts-high` | `accentury.analysis.timeouts.count` (stuck + lost 합) | 5분 합 > 5 | `notBreaching` | | KAN-38 |
| `analysis-unscorable-high` | `accentury.analysis.judged.count` (reason unscorable) | 5분 합 > 5 | `notBreaching` | | KAN-272 |
| `translation-quota-exhausted` | `accentury.translation.llm.calls.count` (outcome rate_limited) | 5분 합 > 0 | `notBreaching` | | KAN-266 |
| `result-wait-high` | `accentury.result.wait.percentile.value` (phi 0.95) | 1분 최대 >= 30초가 3회 연속 | `notBreaching` | 예 | KAN-284 |

앞의 아홉 개는 "서버가 죽었다"를 알리는 층이고, 뒤의 여섯 개는 "서버는 살아 있는데 파이프라인이 고장 났다"를 보는 관측성 층이다. 관측성 경보의 임계 근거와 지표는 [observability.md](./observability.md)에 있다.

"받아 줄 healthy AI가 없다"의 정본은 `ai-unhealthy`다 (KAN-381 - 내부 ALB가 있던 동안에는 대상 그룹의 `ai-alb-no-healthy-host`였다). 호스트 타이머가 준비 상태 게이트(`/internal/v0/health`, 워밍업 전 503)를 1분마다 찔러 올리는 값이라 모델이 적재된 인스턴스만 1이다. 같은 타이머가 같은 기준(3회 연속)으로 ASG에 Unhealthy를 알려 인스턴스를 교체한다 ([ai-host.md "이름 등록과 교체"](ai-host.md#이름-등록과-교체-kan-381)). 통계가 Maximum인 이유는 instance refresh 동안 잠시 2대가 같은 차원(env)으로 섞여 올라오기 때문이고, `Maximum < 1`은 "어느 인스턴스도 healthy가 아니다"라는 뜻이다.

`ai-unhealthy`, `ai-disk-high`, `ai-mem-high`, `ai-temp-residue`의 지표는 ai 호스트의 systemd 타이머(`ai-health-metric.sh`)가 1분마다 `aws cloudwatch put-metric-data`로 올린다(호스트 역할의 PutMetricData는 네임스페이스 `accentury/ai`로만 허용, CloudWatch agent 없음). 지표는 health와 무관하게 호스트가 뜬 직후부터 나간다. backend 지표(`accentury/backend`)는 Micrometer CloudWatch 레지스트리(`CloudWatchMetricsConfig`, 배포 프로파일에서만)가 `accentury.*`만 1분마다 올리고, 게이지는 이름에 `.value`가 붙는다. 회로 상태 값은 0 닫힘, 1 반열림, 2 열림이다.

### slack-alerts 모듈 (1개, prod만)

GuardDuty 결과를 `#infra-alerts`로 보내는 규칙의 전달 실패를 본다 (KAN-310, 아래 "GuardDuty 결과"). `slack_guardduty_findings_enabled`인
환경(prod)만 만든다. 이메일 토픽으로만 가고 `alarm_names`에는 없다.

| 경보 | 지표 | 조건 | 결측 처리 | 슬랙 |
| --- | --- | --- | --- | --- |
| `guardduty-delivery-failed` | `AWS/Events` `FailedInvocations` (RuleName `accentury-prod-guardduty-findings`) | 5분 합 > 0이 1회 | `notBreaching` | |

### 결측 처리와 해제의 특성

- `no-healthy-target`, `ai-unhealthy`는 결측을 장애로 센다. 그래서 스택을 새로 apply한 직후와 ai 인스턴스 교체 직후 몇 분은 한 번 울고, 대상이 뜨면 OK 알림이 따라온다.
- 나머지는 결측을 정상으로 센다. 트래픽이 0인 시간대에는 지표가 나오지 않기 때문이다.
- `alb-5xx`가 이미 ALARM인 상태에서 트래픽이 완전히 끊기면 해제되지 않고 ALARM에 머물 수 있다. 경보를 다시 평가하려면 데이터포인트가 최소 하나는 필요하다. 정상 요청이 들어오면 OK로 돌아온다.
- `rds-free-storage`는 `missing`이라 결측을 장애로도 정상으로도 세지 않는다. RDS가 멈춰 평가 구간이 전부 결측이면 ALARM이 아니라 INSUFFICIENT_DATA로 가고, 그 상태에는 액션이 없어 메일이 나가지 않는다.
- 토픽에 SSE를 켜지 않는다. 켜면 경보는 ALARM인데 메일만 조용히 안 오는 상태가 된다(이유는 decisions).

## 수신 주소와 구독 확인

수신 주소는 `envs/{env}/variables.tf`의 `alert_email` 기본값이다.
환경이 늘어도 같은 주소를 쓰도록 `github_server_repository`와 같은 이유로 tfvars가 아니라 기본값에 둔다.
환경별로 나누려면 해당 tfvars에 `alert_email = "..."` 한 줄을 넣으면 된다.

SNS 이메일 구독은 Terraform이 확인까지 해 줄 수 없다. apply 직후 상태는
`PendingConfirmation`이고 수신자가 AWS 메일의 링크를 눌러야 활성화된다. **누르기
전에는 경보가 울려도 메일이 나가지 않는다.** 환경을 새로 지을 때마다 확인한다.

```
aws sns list-subscriptions-by-topic \
  --topic-arn "$(terraform output -raw alerts_topic_arn)" \
  --query 'Subscriptions[].[Protocol,Endpoint,SubscriptionArn]' --output table
```

`SubscriptionArn`이 `PendingConfirmation`이면 아직 안 누른 것이고, `arn:aws:sns:...`
형태면 활성이다.

## 경보 상태 확인

```
aws cloudwatch describe-alarms \
  --alarm-names $(terraform output -json alarm_names | jq -r '.[]') \
  --query 'MetricAlarms[].[AlarmName,StateValue,StateReason]' --output table
```

output `alarm_names`는 14개만 준다. `translation-quota-exhausted`가 빠져 있다. 전부 보려면 접두사로 조회한다 (monitoring 모듈 15개, prod는 slack-alerts의 `guardduty-delivery-failed`를 더해 16개). AI와 backend의 오토스케일링 경보는 KAN-381에서 정책과 함께 없어졌다.

```
aws cloudwatch describe-alarms --alarm-name-prefix accentury-prod- \
  --query 'MetricAlarms[].[AlarmName,StateValue]' --output table
```

## 경보 실증 절차

측정 결과는 [docs/wiki/infra-history.md](../wiki/infra-history.md)에 있다.

### backend 경보 (`no-healthy-target`, `alb-5xx`)

실제 조건으로 세우려면 서비스의 태스크 수를 0으로 내린 채 요청을 3분 동안 흘려보내야 한다. 태스크 하나를
`stop-task`로 죽이면 ECS가 2분에서 3분 안에 교체해 버려 `no-healthy-target`의 2회 연속과 `alb-5xx`의 2분이 채 안 차고,
`alb-5xx`는 결측이 `notBreaching`이라 요청을 한 분에 몰아 보내면 "2회 연속"이 성립하지 않는다. 이 실증은
KAN-134(2026-08-28)와 KAN-165(2026-09-02) 때 했고 측정치는 history에 있다. prod에서 태스크를 0으로 내리면 그동안 모든
API 요청이 503이므로 이 실증은 하지 않는다. 알림 경로만 경보 상태를 잠깐 바꿔 본다.

```
aws cloudwatch set-alarm-state --alarm-name accentury-prod-no-healthy-target --state-value ALARM --state-reason "알림 경로 확인"
```

이메일이 오는지 본다. 경보는 곧 실제 상태(OK)로 돌아오고 OK 메일이 따라온다.

### AI 경보 (`ai-unhealthy`, `ai-circuit-open`)

ai 호스트의 컨테이너를 내려서 실증한다. 회로는 backend가 AI 호출에
연속 5회 실패하면 열리므로(`circuit-failure-threshold: 5`, KAN-28) 컨테이너를 내린 채 녹음 업로드를 5건 이상 보낸다 (E2E
스모크의 업로드 단계, 또는 앱). `ai-unhealthy`는 트래픽 없이 3분 안팎에 선다. 같은 3분에 호스트가 ASG에 Unhealthy를 알려
인스턴스 교체가 시작된다 (KAN-381) - 회로 경보만 보고 교체는 보지 않으려면 3분 안에 아래 복구를 보낸다.

**prod에서 하므로 그동안 분석이 멈춘다.** AI가 1대라(KAN-381) 컨테이너를 내린 동안 들어온 녹음은 분석되지 않고, 회로가
열린 뒤에는 업로드가 503 `ANALYSIS_UNAVAILABLE`로 끊긴다. 사용자가 적은 시각을 정하고 채널에 미리 알린 뒤에 한다.
[ai-host.md "내부 ALB에서 옮기는 순서"](ai-host.md#내부-alb에서-옮기는-순서-kan-381-한-번만) 7번의 실패 주입과 같은 일이다.

```
aws ssm send-command --document-name AWS-RunShellScript \
  --targets Key=tag:Name,Values=accentury-prod-ai \
  --parameters 'commands=["cd /opt/accentury && docker compose --env-file /run/accentury/compose.env stop ai"]'
# 복구
aws ssm send-command --document-name AWS-RunShellScript \
  --targets Key=tag:Name,Values=accentury-prod-ai \
  --parameters 'commands=["systemctl reload accentury"]'
```

ASG 교체는 위처럼 컨테이너를 3분 넘게 내려 두거나(호스트가 Unhealthy를 알린다) 인스턴스를 강제 종료해 본다. 어느 쪽이든
새 인스턴스가 준비될 때까지(첫 부팅 약 3분 20초) 분석이 멈춘다. 새 인스턴스가
뜨고 이름을 넘겨받아(레코드 UPSERT, 시작 수명 주기 훅 완료) backend 회로가 닫힐 때까지의 시간을 티켓에 기록한다.

```
id=$(aws autoscaling describe-auto-scaling-groups --auto-scaling-group-names accentury-prod-ai \
  --query 'AutoScalingGroups[0].Instances[0].InstanceId' --output text)
aws ec2 terminate-instances --instance-ids "$id"
```

교체 중 업로드가 없으면 회로는 닫힌 채다.

### AI 호스트 자원 경보 (`ai-disk-high`, `ai-mem-high`)

임계를 잠깐 낮춰 실증한다. `put-metric-alarm`으로 임계만 낮춰(예: 디스크 80 -> 20, 메모리 82 -> 50)
ALARM을 보고, `terraform apply`가 그 드리프트를 되돌리는 것으로 OK를 본다. **실증 뒤 반드시 apply로 임계를 되돌리고** `terraform plan`이 No changes인지 본다. 디스크를 실제로
채우는 방법(`fallocate`)도 지표 경로가 같아 결과가 다르지 않다. 실제 임계(80, 82)로 ALARM이 서는
데는 조건 길이(디스크 3분, 메모리 2분)가 더해진다.

## 슬랙 알림 (KAN-273)

이메일과 별도로 AWS Chatbot(콘솔 이름 "Amazon Q Developer in chat applications")이 SNS 토픽을 슬랙 채널로 옮긴다
(`infra/modules/slack-alerts`). 이메일 토픽(`accentury-{env}-alerts`)에는 Chatbot을 붙이지 않는다. 붙이면 모든
경보가 슬랙으로 간다.

| 채널 | 환경 | 내용 | 경로 |
| --- | --- | --- | --- |
| `#infra-alerts` | 환경마다 (지금 prod) | AI 인스턴스 교체(시작과 종료)와 시작 실패. KAN-381 전에는 오토스케일링 확대와 축소였다 | ASG 이벤트 -> EventBridge 규칙 3개 -> Lambda `accentury-{env}-scale-notify`(희망 용량 조회) -> `accentury-{env}-slack-infra-alerts` -> Chatbot |
| `#infra-alerts` | 환경마다 (지금 prod) | `ai-disk-high`와 `result-wait-high`(KAN-284)의 ALARM과 OK (이메일도 그대로 간다) | 경보 -> `accentury-{env}-slack-infra-alerts` -> Chatbot |
| `#infra-alerts` | prod만 (`slack_guardduty_findings_enabled`, GuardDuty는 계정 단위) | GuardDuty 결과 중 심각도 4 이상 (Medium, High, Critical) | GuardDuty -> EventBridge 규칙 `accentury-prod-guardduty-findings` -> `accentury-prod-slack-infra-alerts` -> Chatbot |
| `#daily-user` | prod만 (`voice_report_enabled`) | 응시 현황 리포트, KST 08시부터 24시까지 짝수 정각 | Scheduler -> Lambda `accentury-prod-voice-report` -> `accentury-prod-slack-daily-user` -> Chatbot |

- 배포의 instance refresh(이미지 배포, AMI 교체)가 내는 시작과 종료는 알리지 않는다. 규칙이 이벤트의 `Cause`에
  `instance refresh`가 들어 있으면 거른다. 시작 실패는 원인과 무관하게 알린다.
- Lambda가 만드는 메시지(교체 알림, 리포트)는 머리에 환경 라벨 `[prod]`가 붙는다. 환경을 더 지어 `#infra-alerts`를 함께 쓰면 이 라벨로 구분한다.
- 1대 고정(KAN-381) 뒤에는 교체할 때 `AI 호스트 1대 늘었습니다 (현재: 1대)`와 `1대 줄었습니다 (현재: 1대)`가 이어서 온다 -
  문구는 확대와 축소 시절 그대로다. 확대와 축소 알림의 제목은 `[prod] AI 호스트 1대 늘었습니다 (현재: 3대)`처럼 변경 뒤 희망 용량을 붙인다. 슬랙 배너에는
  제목만 보인다. 이벤트에는 대수 필드가 없어(Cause 문장 끝 `from 2 to 3`에만 있다) Lambda `scale_notify`가 ASG의
  `DesiredCapacity`를 조회해 붙이고, 조회가 실패하면 Cause의 숫자로, 그것도 없으면 대수 없이 보낸다. 시작 실패 제목에는
  붙이지 않는다 (희망 용량은 늘었지만 실제로 늘지 않았다). 문구는 `scale_notify/scale_notify.py`의 `TITLES`다.
- Chatbot 채널 설정은 서울에 API가 없어 `aws.chatbot` provider(us-east-2)로 만든다. 토픽과 규칙과 Lambda는 서울이다.
- 슬랙 채널 하나에는 계정당 Chatbot 채널 설정을 하나만 만들 수 있다. 그래서 prod(`slack_channel_configs_enabled = true`)가 두 채널 설정을 모두 갖는다.
  같은 계정에 다른 환경을 지으면 그 환경은 토픽과 규칙, 경보만 만들고, 그 토픽은 prod의 `#infra-alerts` 설정이
  `slack_infra_alerts_peer_envs`로 붙인다 (아래 "다른 환경의 토픽 붙이기"). 지금 값은 `[]`다.
- 채널 역할에는 정책이 없고 가드레일은 `CloudWatchReadOnlyAccess`다. 슬랙에서 AWS 명령을 실행하지 않는다.

### GuardDuty 결과 (KAN-310)

GuardDuty 결과 중 **심각도 4 이상**만 `#infra-alerts`로 온다. 심각도 구간은 Low 1~3.9, Medium 4~6.9, High 7~8.9,
Critical 9~10이다. Low는 잡음이 많아 보내지 않으므로 콘솔 GuardDuty에서만 본다.

- GuardDuty는 계정 단위라 `slack_guardduty_findings_enabled = true`인 환경(prod) 하나만 규칙
  `accentury-prod-guardduty-findings`를 만든다(slack-alerts 모듈). 환경을 더 지어 그쪽도 켜면 같은 결과가 두 번 온다. 환경 머리
  `[prod]`가 붙지 않는다. 결과의 리소스(인스턴스, 버킷, 역할 이름)로 환경을 가린다.
- 메시지는 입력 변환 없이 Chatbot이 GuardDuty 이벤트를 자체 형식으로 그린다. 제목 줄(`GuardDuty Finding | <리전> | Account: <계정>`)이
  콘솔 링크이고, 본문에 Finding type, 설명, First Seen과 Last Seen, Severity(`HIGH`처럼 등급 이름), Threat Count, Affected Resource가 나온다.
- 이미 있는 결과가 다시 생기면 GuardDuty가 6시간마다 묶어서 다시 보낸다(detector 기본 `SIX_HOURS`). 같은 결과가
  6시간 간격으로 다시 오면 아직 이어지고 있다는 뜻이다.
- EventBridge가 토픽에 넣으려면 토픽 정책에 `events.amazonaws.com` 허용이 있어야 한다. 조건이 규칙 ARN이라 다른 규칙은
  넣지 못한다. 규칙, 대상, 이 허용, 전달 실패 경보가 같은 모듈에 있어 prod apply 한 번으로 같이 생기고 같이 지워진다.
- **전달 실패 경보 `accentury-prod-guardduty-delivery-failed`.** EventBridge는 publish에 실패한 이벤트를 24시간 재시도한 뒤
  버린다. 이 경보 메일(이메일 토픽)이 오면 슬랙에 오지 않은 결과가 있다는 뜻이니 GuardDuty 콘솔에서 결과를 직접 본다(90일
  보관). 슬랙 토픽으로 보내지 않는 이유는 실패한 곳이 그 토픽일 수 있어서다.

### 다른 환경의 토픽 붙이기

같은 계정에 prod 말고 다른 환경을 지으면 그 환경은 채널 설정 없이 슬랙 토픽과 규칙, 경보만 만든다. 그 토픽은 prod의
`#infra-alerts` 채널 설정에 붙여야 슬랙으로 온다. 지금 prod tfvars의 `slack_infra_alerts_peer_envs`는 `[]`다.

1. 그 환경을 먼저 apply해 토픽(`accentury-<env>-slack-infra-alerts`)을 만든다.
2. prod tfvars의 `slack_infra_alerts_peer_envs`에 그 환경 이름을 넣고(`["<env>"]`) prod를 apply한다.
3. `aws sns list-subscriptions-by-topic --topic-arn <그 환경 토픽 ARN>`에 `global.sns-api.chatbot.amazonaws.com` 구독이 있는지 본다.

**그 환경을 부수고 다시 지으면 토픽이 새로 생겨 구독이 끊긴다.** 토픽 ARN은 이름 규칙이라 그대로여서 prod plan은
"No changes"로 나오고 그냥 apply해서는 복구되지 않는다. 값이 이미 들어 있으면 prod에서 채널 설정을 다시 만든다.

```
terraform -chdir=infra/envs/prod apply -replace='module.slack_alerts.aws_chatbot_slack_channel_configuration.infra[0]'
```

2026-12 계정 이전(KAN-373) 전에는 staging 토픽이 이렇게 붙어 있었다.

### 처음 한 번 사람이 하는 일

Terraform이 못 한다.

1. 슬랙에 `#infra-alerts`와 `#daily-user` 채널을 만든다.
2. https://us-east-2.console.aws.amazon.com/chatbot/home#/chat-clients 에서 **Configure new client** > Slack을
   골라 워크스페이스를 승인한다. 콘솔 검색의 "Amazon Q Developer"는 Kiro(코딩 도구) 화면이라 다른 곳이다.
3. 승인 화면의 워크스페이스 ID와 두 채널 ID(채널 이름 클릭 > 맨 아래)를 `envs/*/variables.tf`의
   `slack_team_id`, `slack_infra_alerts_channel_id`, `slack_daily_user_channel_id` 기본값에 넣는다. 시크릿이 아니다.
4. 두 채널에서 `/invite`로 승인한 앱(슬랙에 "Amazon Q" 계열 이름으로 보인다)을 초대한다. 초대 전에는 apply가 성공해도 메시지가 오지 않는다.

### 응시 현황 리포트의 숫자 정의

`voice_report/voice_report.py`가 정의한다. 세션 수는 음성 버킷의 키와 `LastModified`만 보고 센다. Lambda 역할의 S3 권한은
`prod/` 접두의 `s3:ListBucket`뿐이고 `GetObject`가 없다. 유입 구분용으로 backend 로그 그룹의 조회 권한(`logs:StartQuery`)이 따로 있다. 음성 버킷 정책은 List를 거부하지 않으므로 bootstrap은 바꾸지 않는다.

| 값 | 정의 |
| --- | --- |
| 동의 세션 | WAV가 하나라도 있다 |
| 미동의 세션 | `_no-audio` 아래 JSON만 있다 (`_no-audio`에는 미동의 세션의 음성 라벨과 모든 세션의 단어 정오가 함께 쌓인다) |
| 완주 | 서로 다른 문항(itemId) 수가 그 버전의 기록 문항 수 이상. 기본 7, `gn-2026.10.1`은 3(단어 정오 기록 전), `gn-2026.09.4`는 5 |
| 진행 중 / 이탈 | 완주 전이고 마지막 객체가 30분(세션 TTL) 안이면 진행 중, 아니면 이탈 |
| 완주율 | 완주 / (완주 + 이탈) |
| 유입 | backend 로그 "세션 생성" 줄의 `platform`. 웹은 `WEB`, 앱은 `IOS`와 `ANDROID`. 로그에서 못 찾은 세션은 "확인 안 됨"이다 |
| 구간 소속 | 세션의 첫 객체 시각. 08시 리포트는 00~08시, 00시(24시) 리포트의 "오늘"은 막 끝난 날 |

`_no-audio`가 아닌 다른 밑줄 조각(`_learning` 등, 학습 기능의 음성)은 레벨테스트 세션이 아니라 세지 않는다. 학습 녹음은 이 리포트에 나오지 않는다.

유입은 최근 구간과 오늘 누적에만 나온다. backend 로그 보존이 14일이라 전체 누적은 가를 수 없다. 로그 조회가 실패하면
리포트는 그대로 가고 유입 자리에 "확인 실패"가 뜬다. 스토어 앱과 TestFlight 같은 테스트 빌드는 구분하지 못한다.
backend의 "세션 생성" 로그 문구를 바꾸면 `voice_report.py`의 `PLATFORM_QUERY`도 함께 바꾼다.

새 레벨테스트 버전이 7문항이 아니면 `voice_report.py`의 `DEFAULT_ITEMS_PER_VERSION`에 더한다. 세션 시작만 하고
문항을 하나도 내지 않은 방문자는 S3에 흔적이 없어 세지 않는다.

### 확인과 실증

```
# 리포트를 지금 한 번 보내기 (prod)
aws lambda invoke --function-name accentury-prod-voice-report /dev/stdout

# 디스크 경보를 슬랙에 띄웠다 되돌리기 (이메일도 함께 간다. prod 경보라 채널에 미리 알린다)
aws cloudwatch set-alarm-state --alarm-name accentury-prod-ai-disk-high --state-value ALARM --state-reason "알림 경로 확인"
aws cloudwatch set-alarm-state --alarm-name accentury-prod-ai-disk-high --state-value OK --state-reason "알림 경로 확인"

# 교체 알림 - ASG가 1대 고정이라(KAN-381) 희망 대수를 올려 볼 수 없다. 위 "ASG 교체"로 인스턴스를 바꾸면 종료와 시작 알림이 온다
```

GuardDuty 알림은 샘플 결과로 시험한다. 샘플은 실제 리소스와 무관한 가짜 결과다. 콘솔에서는 제목 앞에 `[SAMPLE]`이
붙고, 결과 JSON의 `additionalInfo`에 `"sample": true`가 있다. 심각도 4 미만인 타입은 규칙이 거르므로 High(8)인 타입을
쓴다. 확인이 끝나면 샘플만 골라 보관 처리한다. 같은 타입의 진짜 결과가 있을 수 있으므로 타입만으로 고르지 않는다.

**슬랙 메시지에는 `[SAMPLE]` 표시가 없어 진짜 경보와 모양이 같다.** 샘플은 리소스가 `i-99999999`이고 이름에
`GeneratedFinding`이 들어가는 것으로만 구분된다. 시험 전에 채널에 미리 알린다.

```
REGION=ap-northeast-2
DETECTOR=$(aws guardduty list-detectors --region "$REGION" --query 'DetectorIds[0]' --output text)
TYPE=UnauthorizedAccess:IAMUser/InstanceCredentialExfiltration.OutsideAWS
aws guardduty create-sample-findings --region "$REGION" --detector-id "$DETECTOR" --finding-types "$TYPE"

# 규칙이 맞았는지와 토픽에 넣었는지 (1~2분 뒤, FailedInvocations가 0이어야 한다)
# date -v는 macOS, date -d는 Linux 문법이라 되는 쪽을 쓴다
START=$(date -u -v-30M +%FT%TZ 2>/dev/null || date -u -d '30 minutes ago' +%FT%TZ)
for m in MatchedEvents Invocations FailedInvocations; do
  echo "$m $(aws cloudwatch get-metric-statistics --region "$REGION" --namespace AWS/Events --metric-name "$m" \
    --dimensions Name=RuleName,Value=accentury-prod-guardduty-findings --statistics Sum --period 300 \
    --start-time "$START" --end-time "$(date -u +%FT%TZ)" --query 'sum(Datapoints[].Sum)' --output text)"
done

# 샘플 보관 처리. 같은 타입의 보관 안 된 결과를 모은 뒤 sample 표시가 있는 것만 남긴다 (진짜 결과를 보관하지 않도록).
# get-findings는 ID를 한 번에 50개까지만 받으므로 최근에 바뀐 50개만 본다. 비어 있으면 보관하지 않고 끝난다.
IDS=$(aws guardduty list-findings --region "$REGION" --detector-id "$DETECTOR" \
  --finding-criteria "{\"Criterion\":{\"type\":{\"Eq\":[\"$TYPE\"]},\"service.archived\":{\"Eq\":[\"false\"]}}}" \
  --sort-criteria AttributeName=updatedAt,OrderBy=DESC --max-items 50 --query 'FindingIds' --output text)
SAMPLES=""
if [ -n "$IDS" ] && [ "$IDS" != "None" ]; then
  SAMPLES=$(aws guardduty get-findings --region "$REGION" --detector-id "$DETECTOR" --finding-ids $IDS \
    --query "Findings[?Service.AdditionalInfo.Value && contains(Service.AdditionalInfo.Value, '\"sample\":true')].Id" --output text)
fi
echo "보관할 샘플: ${SAMPLES:-없음}"
if [ -n "$SAMPLES" ] && [ "$SAMPLES" != "None" ]; then
  aws guardduty archive-findings --region "$REGION" --detector-id "$DETECTOR" --finding-ids $SAMPLES
fi
```

### 끄기

끄려면 채널 설정을 지운다(`aws_chatbot_slack_channel_configuration`). 리포트만 끄려면 prod tfvars의
`voice_report_enabled = false`다.
GuardDuty 알림만 끄려면 prod tfvars의 `slack_guardduty_findings_enabled = false`로 apply한다. 규칙, 대상, 토픽 정책 허용,
전달 실패 경보가 같이 지워진다.

## 비용

CloudWatch 표준 경보는 개당 월 0.10달러, 지표 math 경보는 지표 수만큼 센다(`alb-5xx`는 2개라 0.20달러). 아래는 2026-09-10 시점(KAN-134, KAN-165, KAN-36의 9종) 산정이다. 경보 9종에 환경당 월 약 1.00달러, 커스텀 지표(`Healthy`, `RootDiskUsedPercent`,
`MemoryUsedPercent` 3개 + backend `accentury.*` 약 5개)가 이름당 월 0.30달러로 약 2.40달러다. SNS 이메일 알림은 월 1000건까지 무료다. 두 환경
합산 월 5달러 안팎이라 상시 켜 둔다. 그 뒤 더해진 경보(관측성 6종. KAN-201의 `ai-alb-no-healthy-host`는 KAN-381에서 없앴다)와 지표의 몫은 [observability.md](./observability.md)의 비용을 본다.

슬랙 알림의 EventBridge 규칙과 Scheduler, Lambda(리포트 하루 9회 + 스케일 이벤트마다 1회, 수 초), SNS는 모두 무료 한도 안이다.
리포트의 유입 조회(Logs Insights)는 읽은 양만큼 과금된다. 하루 9회, 한 번에 0.1MB 안팎(2026-12-26)이라 월 0.01달러 미만이다.
GuardDuty 결과 규칙(KAN-310)도 AWS 서비스가 기본 버스에 내는 이벤트라 EventBridge 요금이 없다. 전달 실패 경보는 prod에
1개라 월 0.10달러다.
