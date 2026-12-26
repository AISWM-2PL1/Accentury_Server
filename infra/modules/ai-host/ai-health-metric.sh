#!/bin/bash
# ai 상태 지표 -> CloudWatch 커스텀 지표 (KAN-36 health와 호스트 디스크와 메모리, KAN-38 임시파일 잔존, KAN-204 단계별 지연)
# + 이름 등록과 자기 ASG에 상태 보고 (KAN-381). systemd 타이머가 1분마다 부른다.
#
# 호스트가 스스로 /internal/v0/health를 찔러 Healthy 0|1을 올리고, monitoring 모듈의 ai-unhealthy 경보가 3분 연속
# 0(또는 결측)에 선다. 워밍업 중(503 STARTING)도 0이다 - backend도 그 상태를 살아 있는 것으로 보지 않는다.
# 토큰 없이 두드린다 - health는 인증 예외다 (ai/app/auth.py).
#
# 같은 결과로 두 가지를 더 한다 (KAN-381, 내부 ALB를 걷어 낸 자리). 상태 파일은 /run/accentury(tmpfs, root 전용)에 둔다 -
# 재부팅하면 처음부터 다시 한다.
#   1. 이름 등록: health 200을 처음 보면 backend가 부르는 이름(AI_DNS_NAME)을 자기 사설 IP로 UPSERT하고, 성공하면 ASG의
#      시작 수명 주기 훅(LAUNCH_HOOK_NAME)을 CONTINUE로 완료한다. 새 인스턴스는 그때 InService가 되고, instance refresh는
#      그 뒤에야 옛 인스턴스를 종료한다. 순서가 핵심이다 - 레코드보다 훅을 먼저 완료하면 refresh가 아직 호출을 받지 않는
#      인스턴스를 준비된 것으로 보고, health를 보기 전에 레코드를 바꾸면 모델을 올리는 중인 인스턴스로 호출이 간다.
#      이름은 자기가 훅에서 기다리는 새 인스턴스(Pending:Wait)이거나 ASG에 살아 있는 인스턴스가 자기뿐일 때만 쓴다 - refresh
#      워밍업 중에 재부팅한 옛 인스턴스가 이름을 도로 가져가지 않게 한다.
#   2. 이름 되찾기: 등록한 뒤에도 매 회차 이름이 자기 IP를 가리키는지 본다. 다른 IP인데 ASG에 살아 있는 인스턴스가 자기뿐이면
#      다시 UPSERT한다. 이름을 넘겨받은 새 인스턴스가 버려지거나(훅 제한 시간, 취소하거나 되돌린 refresh) 먼저 종료되면 이름이
#      죽은 IP에 남는데, 남은 인스턴스가 1분 안에 되찾는다. 함께 살아 있는 동안에는 손대지 않는다 (refresh 워밍업).
#   3. 고장 보고: 등록한 뒤 health 실패가 3회 연속이면(ai-unhealthy 경보와 같은 기준) SetInstanceHealth로 Unhealthy를
#      알려 ASG가 교체하게 한다 - 대상 그룹 상태 검사가 하던 일이다. docker health가 starting이면(배포 reload 뒤의 모델
#      적재, 컨테이너 재기동) 세지 않고 연속 횟수도 0으로 되돌린다 - 실패한 배포와 롤백이 겹쳐도 옛 컨테이너가 내려가는 순간들이
#      3회로 쌓이지 않게 한다. 배포는 reload 동안 ASG의 ReplaceUnhealthy를 멈추는데, 그사이 찍힌 Unhealthy는 재개하자마자
#      교체된다 (AWS 문서). 그래서 Unhealthy를 보낸 뒤 health가 돌아오면 Healthy로 되돌리고, 배포의 원격 스크립트는 재개 전에
#      이 스크립트를 한 번 더 돌린다 (deploy.yml). ASG는 유예(health_check_grace_period) 안에 온 Unhealthy를 무시하므로 실패가
#      이어지는 동안 매 회차 다시 보낸다.
# 이 타이머가 돌지 못하는 호스트(userland 정지)는 스스로 알리지 못해 교체되지 않는다 - ai-unhealthy 경보(결측은 장애)가 사람에게
# 알린다 (docs/ops/ai-host.md).
#
# 여기에 임시 디렉터리 잔존 파일 수를 더한다 (KAN-38). AI는 BE와 달리 추론 라이브러리가 파형 파일을
# 읽으므로 오디오가 디스크를 한 번 거치고(ai/app/tempstore.py), 그 파일을 지우는 세 겹 중 마지막이
# 청소 잡이다. 잔존이 쌓인다는 것은 그 잡이 막혔다는 뜻이고, 원본 음성이 파기되지 않은 채 호스트에
# 남아 있다는 뜻이다 (NFR-PR-03) - 그래서 지표로 내고 경보(ai-temp-residue)가 본다.
#
# 그 값을 주는 /internal/v0/metrics는 health와 달리 <b>토큰이 필요하다</b>. SSM을 매분 다시 읽지 않고
# accentury-up.sh가 기동 때 만들어 둔 /run/accentury/ai.env에서 가져온다 - root 전용 tmpfs 파일이고
# 컨테이너에 들어가는 것과 같은 값이다. 그 파일이 아직 없거나(첫 부팅, compose 기동 전) 토큰이 비어
# 있으면 임시파일 지표만 건너뛴다 - health는 그것과 무관하게 계속 나가야 한다.
set -uo pipefail

# shellcheck source=/dev/null
. /etc/accentury/env.conf

AI_ENV_FILE=/run/accentury/ai.env

# 이름 등록과 상태 보고의 상태 파일 (KAN-381). accentury-up.sh가 같은 디렉터리를 root 전용으로 만든다 - 첫 부팅에서는
# 이 타이머가 먼저 돌 수 있어 여기서도 만든다.
STATE_DIR=/run/accentury
REGISTERED="$STATE_DIR/ai-registered"
LAUNCH_DONE="$STATE_DIR/launch-hook-done"
FAILURES="$STATE_DIR/health-failures"
REPORTED_UNHEALTHY="$STATE_DIR/reported-unhealthy"
# 이 횟수만큼 연속으로 실패하면 Unhealthy를 알린다 - ai-unhealthy 경보(3분 연속)와 같은 기준이다.
UNHEALTHY_AFTER=3
# 레코드 TTL(초). backend(JDK)가 이름을 30초 캐시하므로 그보다 짧으면 된다.
RECORD_TTL=10
umask 077
mkdir -p "$STATE_DIR"

# 연결이 안 되면 curl이 000을 찍고 0이 아닌 값으로 끝난다 - 그 값을 그대로 쓴다 (|| echo 000이면 000000이 된다).
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8000/internal/v0/health)
code=${code:-000}
value=0
if [ "$code" = 200 ]; then
  value=1
fi

metric_data="MetricName=Healthy,Dimensions=[{Name=env,Value=$ACCENTURY_ENV}],Value=$value,Unit=Count"

# 호스트 디스크와 메모리 사용률 (KAN-36 B단계). 이 호스트는 CloudWatch agent를 깔지 않는다 - 이 타이머가
# 이미 같은 네임스페이스로 지표를 올리고 있어 경로 하나로 끝난다. 둘 다 health와 무관하게 매분 나간다 -
# 컨테이너가 죽어 있어도 디스크가 차는 것(이미지 pull 실패의 원인)은 봐야 한다.
#
# 디스크는 루트 파일시스템 하나다. ai 이미지(7GB)와 docker 사본 로그, 임시 오디오가 전부 루트 볼륨에 있고
# 다른 마운트는 없다. df의 Use%는 이미 예약 블록을 뺀 정수 백분율이라 그대로 쓴다.
#
# 메모리는 호스트 전체 대비 (total - available) / total 이다. 컨테이너 mem_limit(1400MiB) 대비가 아니라 호스트
# 대비인 이유는 티켓 결정 그대로다 - 경보가 지키려는 것은 "호스트 OOM 킬러가 SSM 에이전트나 docker를
# 고르는" 상황이고 그 기준은 호스트 메모리다. available(page cache 회수분 포함)을 쓰므로 캐시로 찬 메모리는
# 사용으로 세지 않는다. 값은 정수로 내림한다.
root_disk_used=$(df --output=pcent / 2>/dev/null | tail -1 | tr -dc '0-9')
mem_used=$(awk '/^MemTotal:/ {t=$2} /^MemAvailable:/ {a=$2} END {if (t > 0) printf "%d", (t - a) * 100 / t}' /proc/meminfo 2>/dev/null)
# 값을 못 읽었으면 올리지 않는다 - 0은 "여유 있다"라서 조회가 막힌 순간에 경보가 거꾸로 조용해진다
# (아래 임시파일 지표와 같은 판단). 결측은 경보의 notBreaching이 다룬다.
if [ -n "$root_disk_used" ]; then
  metric_data="$metric_data MetricName=RootDiskUsedPercent,Dimensions=[{Name=env,Value=$ACCENTURY_ENV}],Value=$root_disk_used,Unit=Percent"
fi
if [ -n "$mem_used" ]; then
  metric_data="$metric_data MetricName=MemoryUsedPercent,Dimensions=[{Name=env,Value=$ACCENTURY_ENV}],Value=$mem_used,Unit=Percent"
fi

# JSON에서 이름 하나의 정수를 뽑는다. 이 응답의 값은 전부 정수다 (tempstore.metrics()는
# 건수와 반올림한 초만 담는다) - jq를 깔지 않으려고 sed 하나로 끝낸다.
json_int() {
  sed -n "s/.*\"$1\"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p"
}

token=""
if [ "$value" = 1 ] && [ -r "$AI_ENV_FILE" ]; then
  # 값을 읽기만 한다 - source 하지 않는다. 이 파일은 docker의 env-file이지 셸 스크립트가 아니라
  # (accentury-up.sh가 KEY=VALUE로 쓴다) 따옴표 규칙이 없다. 지금 토큰은 영숫자 48자라
  # (config 모듈 random_password, special=false) source 해도 무사하지만, 나중에 이 파일에 공백이나
  # $가 든 값이 하나만 들어와도 셸이 그것을 해석한다.
  token=$(grep -m1 '^ACCENTURY_AI_INTERNAL_TOKEN=' "$AI_ENV_FILE" | cut -d= -f2-)
fi

# 토큰이 필요한 내부 조회 (health와 달리 인증 예외가 아니다).
ask() {
  curl -s --max-time 3 -H "X-Accentury-Internal-Token: $token" "http://127.0.0.1:8000$1" || true
}

# 단계별 소요 시간 지표(StageDuration)는 기본으로 올리지 않는다 (2026-12 비용 절감, KAN-372). 계열이 17개라
# 커스텀 지표 요금(계열당 월 0.30달러)의 가장 큰 몫이었고, 같은 값이 요청 종료 로그의 stages=에도 남아
# 필요할 때 Logs Insights로 p50과 p95를 낼 수 있다. 재야 할 때는 호스트에 아래 표시 파일을 만들면 다음
# 회차부터 올라간다(끌 때는 지운다). 표본은 꺼 둔 동안에도 매 회차 읽어서 버린다 (KAN-381, KAN-373 리뷰) -
# 읽지 않으면 앱이 계열마다 표본을 150개까지 쌓아 두었다가(ai/app/stages.py), 켜는 순간 그것이 현재 분으로
# 한꺼번에 올라가 첫 분의 p50과 p95가 틀어진다.
STAGE_METRICS_FLAG=/etc/accentury/stage-metrics.on

temp_metrics=""
stage_samples=""
if [ -n "$token" ]; then
  temp_metrics=$(ask /internal/v0/metrics)
  # 추론 단계별 소요 시간 표본 (KAN-204). **읽으면 비워진다** - 아래 put-metric-data가 실패하면
  # 그 회차의 표본은 사라진다. 지표는 최선 노력이고, 재시도 큐를 두면 CloudWatch가 오래 막힌
  # 동안 추론 프로세스가 그 대가를 메모리로 치른다 (ai/app/stages.py).
  stage_samples=$(ask /internal/v0/metrics/stages)
  if [ ! -e "$STAGE_METRICS_FLAG" ]; then
    stage_samples=""
  fi
fi

temp_files=""
temp_oldest_age=""
temp_scan_failures=""
if [ -n "$temp_metrics" ]; then
  temp_files=$(printf '%s' "$temp_metrics" | json_int tempFiles)
  temp_oldest_age=$(printf '%s' "$temp_metrics" | json_int tempOldestAgeSeconds)
  temp_scan_failures=$(printf '%s' "$temp_metrics" | json_int tempScanFailures)
fi

# 값을 못 읽었으면 0을 올리지 않는다 - 0은 "깨끗하다"라서, 조회가 막힌 그 순간에 경보가
# 거꾸로 조용해진다 (tempstore.py의 scanned=false 처리와 같은 판단). 결측은 경보 쪽에서
# 다룬다 (ai-temp-residue는 notBreaching - 잔존을 모르는 것과 잔존이 쌓인 것은 다르다).
if [ -n "$temp_files" ]; then
  metric_data="$metric_data MetricName=TempFiles,Dimensions=[{Name=env,Value=$ACCENTURY_ENV}],Value=$temp_files,Unit=Count"
fi
# 최장 잔존 시간(tempOldestAge)과 조회 실패 수(tempScanFailures)는 경보가 읽지 않아 지표로 올리지 않고
# 맨 아래 로그 줄에만 남긴다 (2026-12 비용 절감, KAN-372). ai-temp-residue 경보가 울리면
# `journalctl -u accentury-ai-health.service`에서 tempOldestAge가 보존 기간(1800초)을 넘었는지 본다 -
# 건수는 처리 중인 파일로도 오르지만 이 값은 그렇지 않아, 청소 잡 고장의 정확한 신호다.

# 단계별 소요 시간 (KAN-204). 한 줄이 계열 하나이고 모양은 `<단계> <콜드|웜> <ms,ms,...>`다.
# 관측값을 낱개로 올린다(Value가 아니라 Values) - 평균이나 합만 올리면 CloudWatch가 p50과 p95를
# 계산할 수 없고, 그 백분위가 이 티켓이 필요로 하는 값이다. 앱이 표본을 150개에서 끊으므로
# (Values 하나의 API 상한) 여기서 다시 세지 않는다.
stage_series=0
while read -r stage warm values; do
  [ -n "$values" ] || continue
  # 앱이 만든 값이지만 그대로 명령줄에 들어가므로 모양을 확인한다 - 지표 하나 때문에 이
  # 스크립트가 임의의 문자열을 실행하는 경로가 생기지 않게 한다. 단계 이름에 숫자를 허용하는
  # 것이 중요하다 - f0이 그 이름이라, 글자만 받으면 F0 추출 표본이 통째로 버려진다.
  case "$stage" in "" | *[!A-Za-z0-9]*) continue ;; esac
  case "$warm" in warm | cold) ;; *) continue ;; esac
  case "$values" in *[!0-9,]*) continue ;; esac
  metric_data="$metric_data MetricName=StageDuration,Dimensions=[{Name=env,Value=$ACCENTURY_ENV},{Name=stage,Value=$stage},{Name=warm,Value=$warm}],Values=[$values],Unit=Milliseconds"
  stage_series=$((stage_series + 1))
done <<EOF
$stage_samples
EOF

# 지표를 못 올려도(자격 증명 전파 전, API 일시 장애) 타이머의 다음 회차가 다시 시도한다.
# shellcheck disable=SC2086 -- metric_data는 우리가 만든 공백 구분 목록이라 분리되어야 한다.
aws cloudwatch put-metric-data \
  --region "$AWS_REGION" \
  --namespace "$METRIC_NAMESPACE" \
  --metric-data $metric_data \
  || echo "CloudWatch put-metric-data 실패 (health=$code) - 다음 회차에 재시도" >&2

# ---- 이름 등록과 상태 보고 (KAN-381) ----

# IMDSv2로 메타데이터 한 항목을 읽는다. 컨테이너는 IMDS에 닿지 못한다 (시작 템플릿의 hop limit 1) - 호스트만 읽는다.
# -f가 없으면 IMDS의 4xx/5xx 본문이 종료 코드 0과 함께 값으로 잡힌다 (accentury-up.sh의 read_identity와 같은 이유).
imds() {
  local imds_token
  imds_token=$(curl -fsS --max-time 2 -X PUT "http://169.254.169.254/latest/api/token" \
    -H "X-aws-ec2-metadata-token-ttl-seconds: 60") || return 1
  curl -fsS --max-time 2 -H "X-aws-ec2-metadata-token: $imds_token" "http://169.254.169.254/latest/meta-data/$1"
}

instance_id() {
  local id
  id=$(imds instance-id) || return 1
  [[ "$id" =~ ^i-[0-9a-f]+$ ]] || return 1
  printf '%s' "$id"
}

# backend가 부르는 이름을 자기 사설 IP로 바꾼다. alias(예전 내부 ALB)였어도 UPSERT 한 번으로 일반 A 레코드가 된다
# (2026-12-16 시험 영역에서 확인). IAM은 이 영역의 이 이름, A 타입, UPSERT만 허용한다 (main.tf RegisterAiRecord).
# 자기 사설 IP (IMDS). 형태까지 본다 - 그대로 Route 53 요청 JSON에 들어간다.
private_ip() {
  local ip
  ip=$(imds local-ipv4) || return 1
  [[ "$ip" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || return 1
  printf '%s' "$ip"
}

# 자기 ASG를 본다: "<내 수명 주기 상태> <나 말고 살아 있는 인스턴스 수>"를 낸다. 살아 있다 = 종료나 분리 중이 아닌 것.
# DescribeAutoScalingGroups는 리소스 수준 제한이 없는 읽기 API다 (main.tf ReadOwnAsgState).
asg_view() {
  local me="$1" out
  if ! out=$(aws autoscaling describe-auto-scaling-groups --region "$AWS_REGION" --auto-scaling-group-names "$ASG_NAME" \
      --query 'AutoScalingGroups[0].Instances[].[InstanceId,LifecycleState]' --output text 2>&1); then
    echo "ASG 조회 실패 - 다음 회차에 재시도: $out" >&2
    return 1
  fi
  awk -v me="$me" '
    $1 == me { mine = $2; next }
    NF >= 2 && $2 !~ /^(Terminating|Terminated|Detaching|Detached)/ { others++ }
    END { printf "%s %d\n", (mine == "" ? "unknown" : mine), others }' <<<"$out"
}

# backend가 부르는 이름을 이 IP로 바꾼다. alias(예전 내부 ALB)였어도 UPSERT 한 번으로 일반 A 레코드가 된다
# (2026-12-16 시험 영역에서 확인). IAM은 이 영역의 이 이름, A 타입, UPSERT만 허용한다 (main.tf RegisterAiRecord).
register_record() {
  local ip="$1" out
  if out=$(aws route53 change-resource-record-sets --region "$AWS_REGION" --hosted-zone-id "$PRIVATE_ZONE_ID" \
      --change-batch "{\"Comment\":\"accentury ai host self-register (KAN-381)\",\"Changes\":[{\"Action\":\"UPSERT\",\"ResourceRecordSet\":{\"Name\":\"$AI_DNS_NAME\",\"Type\":\"A\",\"TTL\":$RECORD_TTL,\"ResourceRecords\":[{\"Value\":\"$ip\"}]}}]}" \
      --query 'ChangeInfo.Id' --output text 2>&1); then
    printf '%s %s\n' "$ip" "$out" > "$REGISTERED"
    echo "이름 등록: $AI_DNS_NAME -> $ip ($out)"
    return 0
  fi
  echo "이름 등록 실패 - 다음 회차에 재시도: $out" >&2
  return 1
}

# 시작 수명 주기 훅을 완료한다. "No active Lifecycle Action"(대기 중인 작업 없음)은 완료로 친다 - 훅보다 먼저 뜬 인스턴스
# (ASG를 처음 만든 apply), 재부팅한 인스턴스, 이미 완료한 경우다. 그 밖의 실패(이름 오설정, 권한, 스로틀)는 다음 회차에 다시
# 하고, 끝내 못 하면 훅 제한 시간이 이 인스턴스를 버린다 - 그러면 남은 인스턴스가 이름을 되찾는다 (위 2).
complete_launch() {
  local id out
  id=$(instance_id) || { echo "수명 주기 완료 보류: 인스턴스 ID 조회 실패" >&2; return 1; }
  if out=$(aws autoscaling complete-lifecycle-action --region "$AWS_REGION" \
      --auto-scaling-group-name "$ASG_NAME" --lifecycle-hook-name "$LAUNCH_HOOK_NAME" \
      --instance-id "$id" --lifecycle-action-result CONTINUE 2>&1); then
    : > "$LAUNCH_DONE"
    echo "시작 수명 주기 훅 완료 ($LAUNCH_HOOK_NAME, $id)"
    return 0
  fi
  if grep -q "No active Lifecycle Action" <<<"$out"; then
    : > "$LAUNCH_DONE"
    echo "시작 수명 주기 훅: 대기 중인 작업 없음 - 넘어간다 ($out)"
    return 0
  fi
  echo "시작 수명 주기 훅 완료 실패 - 다음 회차에 재시도: $out" >&2
  return 1
}

# 자기 인스턴스의 상태를 ASG에 알린다 ($1 = Healthy | Unhealthy). 유예를 존중하는 기본 동작을 그대로 쓴다.
report_health() {
  local id out
  id=$(instance_id) || { echo "상태 보고 보류: 인스턴스 ID 조회 실패" >&2; return 1; }
  if out=$(aws autoscaling set-instance-health --region "$AWS_REGION" --instance-id "$id" --health-status "$1" 2>&1); then
    echo "ASG에 $1 보고 ($id)"
    return 0
  fi
  echo "ASG에 $1 보고 실패 - 다음 회차에 재시도: $out" >&2
  return 1
}

# docker가 보는 ai 컨테이너 상태: starting(기동 뒤 start_period 안), healthy, unhealthy, missing(도는 컨테이너 없음).
container_health() {
  local cid
  cid=$(docker ps -q --filter label=com.docker.compose.service=ai 2>/dev/null | head -n1)
  if [ -z "$cid" ]; then
    echo missing
    return
  fi
  docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$cid" 2>/dev/null || echo missing
}

failures=$(cat "$FAILURES" 2>/dev/null || echo 0)
[[ "$failures" =~ ^[0-9]+$ ]] || failures=0
health_note=""
if [ "$value" = 1 ]; then
  failures=0
  if ip=$(private_ip) && id=$(instance_id); then
    if [ ! -e "$REGISTERED" ]; then
      # 처음 준비됐다. 이름은 훅에서 기다리는 새 인스턴스이거나 혼자 살아 있을 때만 쓴다 (머리 주석 1). ASG 조회가 실패하면
      # 다음 회차에 다시 본다 - 끝내 못 보면 새 인스턴스는 훅 제한 시간에 버려지고 옛 인스턴스가 그대로 호출을 받는다.
      if view=$(asg_view "$id"); then
        read -r my_state others <<<"$view"
        if [ "$my_state" = Pending:Wait ] || [ "$others" = 0 ]; then
          register_record "$ip" || true
        else
          # 다른 인스턴스가 이름을 갖고 있다 (refresh 워밍업 중에 재부팅한 옛 인스턴스, 훅이 없던 교체). 등록한 것으로 치고
          # 되찾기에 맡긴다 - 혼자 남으면 그때 이름을 가져온다.
          printf '%s skipped\n' "$ip" > "$REGISTERED"
          health_note="다른 인스턴스 ${others}대가 살아 있어 이름을 쓰지 않음 ($my_state)"
        fi
      fi
    else
      # 이름 되찾기 (머리 주석 2). 이름을 못 풀면(리졸버 일시 장애) 아무것도 하지 않는다.
      current=$(getent ahostsv4 "$AI_DNS_NAME" 2>/dev/null | awk 'NR == 1 {print $1}')
      if [ -n "$current" ] && [ "$current" != "$ip" ] && view=$(asg_view "$id"); then
        read -r my_state others <<<"$view"
        if [ "$my_state" = InService ] && [ "$others" = 0 ]; then
          echo "이름이 다른 IP($current)를 가리키는데 살아 있는 인스턴스가 이 하나뿐이다 - 되찾는다"
          register_record "$ip" || true
        fi
      fi
    fi
  else
    echo "IMDS 조회 실패 - 이름 등록과 되찾기를 다음 회차로 미룬다" >&2
  fi
  if [ -e "$REGISTERED" ] && [ ! -e "$LAUNCH_DONE" ]; then
    complete_launch || true
  fi
  if [ -e "$REPORTED_UNHEALTHY" ] && report_health Healthy; then
    rm -f "$REPORTED_UNHEALTHY"
  fi
elif [ ! -e "$REGISTERED" ]; then
  # 아직 호출을 받은 적이 없는 인스턴스다 (첫 부팅의 이미지 pull과 모델 적재). 끝내 준비되지 않으면 시작 수명 주기 훅의
  # 제한 시간이 그 인스턴스를 버린다 - 여기서 따로 알리지 않는다.
  health_note="이름 등록 전이라 세지 않음"
else
  container=$(container_health)
  if [ "$container" = starting ]; then
    # 컨테이너가 막 (다시) 떴다 - 배포 reload나 재기동이다. 앞서 옛 컨테이너가 내려가며 센 실패도 지운다 (머리 주석 3).
    failures=0
    health_note="docker starting(모델 적재 중)이라 세지 않고 연속 횟수를 0으로"
  else
    failures=$((failures + 1))
    health_note="연속 실패 ${failures}회 (docker $container)"
    if [ "$failures" -ge "$UNHEALTHY_AFTER" ] && report_health Unhealthy; then
      : > "$REPORTED_UNHEALTHY"
    fi
  fi
fi
echo "$failures" > "$FAILURES"

registered=no
if [ -e "$REGISTERED" ]; then
  registered=yes
fi

echo "ai health=$code -> Healthy=$value, registered=$registered${health_note:+ ($health_note)}, rootDisk=${root_disk_used:-미확인}%, mem=${mem_used:-미확인}%, tempFiles=${temp_files:-미확인}, tempOldestAge=${temp_oldest_age:-미확인}, tempScanFailures=${temp_scan_failures:-미확인}, stageSeries=$stage_series ($METRIC_NAMESPACE env=$ACCENTURY_ENV)"
