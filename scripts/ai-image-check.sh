#!/usr/bin/env bash
# 실모델 ai 이미지가 운영과 같은 메모리 상한에서 워밍업을 마치고 healthy가 되는지 본다 (KAN-376).
#
#   scripts/ai-image-check.sh <pull해 둔 이미지>
#
# staging이 있던 동안은 Dev 병합마다 staging AI 호스트가 새 이미지를 띄워 봤다. 그 자리를 러너가 한다.
# 보는 것은 컨테이너 기동, 모델 적재(워밍업), /internal/v0/health의 200 UP이다. 채점이 맞는지는 보지 않는다
# (계약은 같은 job에서 이어 도는 scripts/ai-contract-check.sh가 본다, KAN-380).
#
# 운영과 맞추는 것은 메모리 상한(infra/modules/ai-host/docker-compose.ai.yml의 mem_limit 1400m, 운영 호스트처럼 swap
# 없음), 내부 호출 토큰 필수, 헬스 체크 명령과 간격이다. 상한을 넘는 이미지는 여기서 OOM으로 죽어 verified를 받지
# 못한다. 끝에 기동부터 healthy까지 걸린 시간과 그때의 메모리, cgroup이 기록한 최대 메모리를 찍는다.
set -euo pipefail

IMAGE="${1:?사용법: scripts/ai-image-check.sh <이미지>}"
MEM_LIMIT="${AI_MEM_LIMIT:-1400m}"
# 운영 배포의 healthy 대기와 같은 600초다(deploy.yml의 원격 반영 스크립트).
TIMEOUT="${AI_HEALTH_TIMEOUT:-600}"
NAME="ai-image-check-$$"

cleanup() { docker rm -f "$NAME" >/dev/null 2>&1 || true; }
trap cleanup EXIT

# 이 실행에만 쓰는 난수 토큰이다. 운영 값과 무관하고, 헬스 체크 경로는 토큰 없이 열려 있다.
token=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')

start=$(date +%s)
docker run -d --name "$NAME" \
  --memory "$MEM_LIMIT" --memory-swap "$MEM_LIMIT" \
  -e ACCENTURY_AI_INTERNAL_TOKEN_REQUIRED=true \
  -e ACCENTURY_AI_INTERNAL_TOKEN="$token" \
  --health-cmd "python -c \"import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/internal/v0/health').read()\"" \
  --health-interval 10s --health-timeout 3s --health-retries 6 --health-start-period 90s \
  "$IMAGE" >/dev/null

while :; do
  status=$(docker inspect -f '{{.State.Health.Status}}' "$NAME" 2>/dev/null || echo missing)
  running=$(docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null || echo false)
  elapsed=$(( $(date +%s) - start ))
  if [[ "$status" == healthy ]]; then break; fi
  if [[ "$status" == unhealthy || "$running" != true || $elapsed -ge $TIMEOUT ]]; then
    echo "실모델 ai 이미지가 healthy가 되지 않았다 (상태 $status, 실행 중 $running, ${elapsed}초)."
    docker inspect -f 'OOMKilled={{.State.OOMKilled}} ExitCode={{.State.ExitCode}} RestartCount={{.RestartCount}}' "$NAME" 2>/dev/null || true
    docker logs --tail 80 "$NAME" 2>&1 || true
    exit 1
  fi
  sleep 5
done

# 워밍업 중 워커가 OOM으로 죽고 다시 떠서 healthy가 됐을 수도 있다. 상한이 모자란다는 뜻이라 실패다.
oom_kills=$(docker exec "$NAME" awk '/^oom_kill /{print $2}' /sys/fs/cgroup/memory.events 2>/dev/null || true)
if [[ "${oom_kills:-0}" -gt 0 ]]; then
  echo "메모리 상한 ${MEM_LIMIT}에서 워밍업 중 OOM이 났다 (oom_kill ${oom_kills})."
  docker logs --tail 80 "$NAME" 2>&1 || true
  exit 1
fi

usage=$(docker stats --no-stream --format '{{.MemUsage}}' "$NAME")
# cgroup v2의 memory.peak(커널 5.19 이상). 컨테이너 안에서 보면 자기 cgroup이다. 없으면 표시만 비운다.
peak_bytes=$(docker exec "$NAME" cat /sys/fs/cgroup/memory.peak 2>/dev/null || true)
if [[ "$peak_bytes" =~ ^[0-9]+$ ]]; then
  peak=$(awk -v b="$peak_bytes" 'BEGIN { printf "%.2fGiB", b / 1073741824 }')
else
  peak="(측정 안 됨)"
fi

echo "실모델 ai healthy: ${elapsed}초, 메모리 ${usage}, 최대 ${peak} (상한 ${MEM_LIMIT})"
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  {
    echo "| 실모델 ai 이미지 | healthy까지 | 메모리(그때) | 최대 메모리 | 상한 |"
    echo "| --- | --- | --- | --- | --- |"
    echo "| ${IMAGE##*/} | ${elapsed}초 | ${usage} | ${peak} | ${MEM_LIMIT} |"
  } >> "$GITHUB_STEP_SUMMARY"
fi
