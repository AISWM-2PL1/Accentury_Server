#!/usr/bin/env bash
# 실모델 ai 이미지 안에서 엔진 계약 적합성 스위트(ai/tests/contract, 11항목)를 돌린다 (KAN-380).
#
#   scripts/ai-contract-check.sh <pull해 둔 이미지>
#
# 스위트는 전달본(전사 모델과 참조)이 든 이미지 안에서만 돈다(ai/README.md "엔진 계약 적합성 스위트").
# 그래서 Dev 병합 뒤 verify job이 ai-image-check.sh로 기동을 본 바로 그 이미지를 다시 받지 않고 쓴다. 실패하면
# verify job이 실패하고 verified 태그가 붙지 않는다.
#
# 이미지의 app/을 그대로 검사한다. 레포의 ai/tests만 읽기 전용으로 붙이고(.dockerignore가 tests/를 이미지에서
# 뺀다), 운영 이미지에는 pytest가 없어 컨테이너 안에서 --user로 깐다. 이미지 자체는 바뀌지 않는다.
#
# 입력 음성은 대본 "1|5"를 AWS Polly(Seoyeon, neural)로 읽힌 합성음이다(ai/tests/contract/audio). 실사용자 음성은
# 쓰지 않는다. 메모리 상한은 운영 호스트와 같은 1400m(swap 없음)이고, 끝에 걸린 시간과 cgroup 최대 메모리를 찍는다.
set -euo pipefail

IMAGE="${1:?사용법: scripts/ai-contract-check.sh <이미지>}"
MEM_LIMIT="${AI_MEM_LIMIT:-1400m}"
# 정상 추론은 2초 안팎이다. 느린 러너와 x86 에뮬레이션(애플 실리콘)까지 덮는 값이다. 상한 초과 항목(503)은 스위트가
# 그 항목 동안만 상한을 바꾸므로 이 값과 무관하다.
ANALYSIS_TIMEOUT="${AI_CONTRACT_ANALYSIS_TIMEOUT:-300}"
AUDIO="tests/contract/audio/1-5-polly-seoyeon.wav"
# 테스트 도구는 버전을 고정한다. 이미지 안에서만 쓰고 이미지에 남지 않는다.
TEST_DEPS="pytest==9.2.0 httpx2==2.18.2"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [[ ! -f "$ROOT/ai/$AUDIO" ]]; then
  echo "입력 음성이 없다: ai/$AUDIO" >&2
  exit 1
fi

NAME="ai-contract-check-$$"
LOG="$(mktemp)"
cleanup() { docker rm -f "$NAME" >/dev/null 2>&1 || true; rm -f "$LOG"; }
trap cleanup EXIT

start=$(date +%s)
# 컨테이너가 스스로 자기 cgroup의 memory.peak를 마지막 줄에 남긴다. 끝난 뒤에는 cgroup이 사라져 밖에서 못 읽는다.
docker run --name "$NAME" \
  --memory "$MEM_LIMIT" --memory-swap "$MEM_LIMIT" \
  -v "$ROOT/ai/tests:/app/tests:ro" -v "$ROOT/ai/pytest.ini:/app/pytest.ini:ro" \
  -e ACCENTURY_AI_ANALYSIS_TIMEOUT_SECONDS="$ANALYSIS_TIMEOUT" \
  -e TEST_DEPS="$TEST_DEPS" -e AUDIO="$AUDIO" \
  "$IMAGE" sh -c '
    # 이미지에 이미 있는 패키지의 버전을 제약으로 묶는다. --user 설치가 더 새 공용 패키지(packaging 등)를 사용자
    # site에 깔면 이미지의 것을 가려 검사 대상이 운영과 달라진다. 맞출 수 없으면 설치가 실패해 드러난다.
    pip freeze --all > /tmp/image-constraints.txt
    pip install -q --user --no-cache-dir --disable-pip-version-check --no-warn-script-location -c /tmp/image-constraints.txt $TEST_DEPS || exit 3
    python -m pytest -p no:cacheprovider -rA tests/contract --contract-audio="$AUDIO"
    code=$?
    echo "CONTRACT_PEAK_BYTES=$(cat /sys/fs/cgroup/memory.peak 2>/dev/null || echo unknown)"
    echo "CONTRACT_OOM_KILLS=$(awk "/^oom_kill /{print \$2}" /sys/fs/cgroup/memory.events 2>/dev/null)"
    exit $code
  ' 2>&1 | tee "$LOG" || true
code=$(docker inspect -f '{{.State.ExitCode}}' "$NAME" 2>/dev/null || echo 1)
oom=$(docker inspect -f '{{.State.OOMKilled}}' "$NAME" 2>/dev/null || echo unknown)
elapsed=$(( $(date +%s) - start ))

peak_bytes=$(grep -o 'CONTRACT_PEAK_BYTES=[0-9]*' "$LOG" | tail -1 | cut -d= -f2 || true)
if [[ "$peak_bytes" =~ ^[0-9]+$ ]]; then
  peak=$(awk -v b="$peak_bytes" 'BEGIN { printf "%.2fGiB", b / 1073741824 }')
else
  peak="(측정 안 됨)"
fi
summary=$(grep -E '^=+ .*(passed|failed|error|skipped|deselected|xfailed|xpassed|no tests ran).* =+$' "$LOG" | tail -1 \
  | tr -d '=' | sed 's/^ *//; s/ *$//' || true)

# 전부 건너뛴 실행(전달본이 없는 이미지)도 pytest는 0으로 끝난다. 그것을 통과로 치면 계약을 아무도 검사하지 않은
# 실행과 지킨 실행이 같아 보이므로, 건너뛰거나 기대 실패로 넘긴 항목이 하나라도 있거나 통과가 없으면 실패다.
if [[ "$code" == 0 ]] && { [[ "$summary" != *passed* ]] || [[ "$summary" =~ skipped|xfailed|xpassed|deselected ]]; }; then
  echo "계약 스위트가 전부 돌지 않았다: ${summary:-결과 줄 없음}" >&2
  code=4
fi

# 추론 워커가 OOM으로 죽어도 앱이 다시 적재해 재시도하므로 pytest는 통과할 수 있다. 상한이 모자란다는 뜻이라 실패다.
oom_kills=$(grep -o 'CONTRACT_OOM_KILLS=[0-9]*' "$LOG" | tail -1 | cut -d= -f2 || true)
if [[ "$oom" == true || "${oom_kills:-0}" -gt 0 ]]; then
  echo "메모리 상한 ${MEM_LIMIT}에서 OOM이 났다 (oom_kill ${oom_kills:-?})." >&2
  [[ "$code" == 0 ]] && code=5
fi

if [[ "$code" == 0 ]]; then result="통과"; else result="실패(종료 코드 $code, OOMKilled=$oom)"; fi
echo "계약 스위트 ${result}: ${summary:-결과 줄 없음}, ${elapsed}초, 최대 메모리 ${peak} (상한 ${MEM_LIMIT})"
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  {
    echo "| 계약 스위트 | 결과 | 걸린 시간 | 최대 메모리 | 상한 |"
    echo "| --- | --- | --- | --- | --- |"
    echo "| ${IMAGE##*/} | ${result}: ${summary:-결과 줄 없음} | ${elapsed}초 | ${peak} | ${MEM_LIMIT} |"
  } >> "$GITHUB_STEP_SUMMARY"
fi
exit "$code"
