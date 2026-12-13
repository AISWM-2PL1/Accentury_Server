#!/usr/bin/env bash
# 루트 compose 풀스택(backend + 가짜 엔진 AI + PostgreSQL + Redis)을 띄워 E2E 스모크를 돌리고 내린다 (KAN-376).
#
#   scripts/compose-smoke.sh                                  # backend와 가짜 AI를 소스에서 빌드한다 (test.yml의 compose-smoke)
#   BACKEND_IMAGE=<pull해 둔 이미지> scripts/compose-smoke.sh   # 그 backend 이미지를 그대로 쓴다 (deploy.yml의 verify)
#
# staging이 없어진 뒤(KAN-372) "배포 구성으로 떠서 도는 전 구간"을 처음 보는 자리다. 보는 것은 backend Dockerfile
# 빌드, 실제 PostgreSQL에 대한 Flyway와 Hibernate validate, Redis, backend와 AI의 내부 호출(토큰 포함), 세션
# 생성부터 결과 조회까지의 시나리오(scripts/e2e_smoke.py)다. AI는 가짜 엔진이라 점수는 추론이 아니다 - 실모델
# 이미지가 뜨는지는 deploy.yml의 verify가 따로 본다(scripts/ai-image-check.sh).
#
# AWS 자격 증명이 필요 없어 Dependabot PR에서도 돈다. 관리자 토큰은 docker-compose.yml의 로컬 고정값이다.
# 로컬에서 돌릴 때 기본 스택(docker compose up)이 떠 있으면 포트(8080, 5433)가 겹치므로 먼저 내린다.
set -euo pipefail

cd "$(dirname "$0")/.."

# 개발자의 로컬 스택(기본 프로젝트 이름)과 볼륨이 겹치지 않게 프로젝트 이름을 따로 둔다 - 끝에서 down -v로
# 지우는 볼륨이 이 실행의 것뿐이어야 한다.
PROJECT="${COMPOSE_SMOKE_PROJECT:-accentury-smoke}"
# docker-compose.yml의 backend ACCENTURY_ADMIN_TOKEN과 같은 로컬 전용 고정값이다. 스모크 세션을 합성 트래픽으로
# 표시하고, 집계 분리가 실제로 듣는지까지 본다(e2e_smoke.py의 verify_traffic_separation).
ADMIN_TOKEN=local-e2e-admin-token-0123456789abcdef

files=(-f docker-compose.yml)
if [[ -n "${BACKEND_IMAGE:-}" ]]; then
  files+=(-f scripts/compose-smoke.backend-image.yml)
fi
compose() { docker compose -p "$PROJECT" "${files[@]}" "$@"; }

finish() {
  local rc=$?
  if [[ $rc -ne 0 ]]; then
    echo "--- 실패. 컨테이너 상태와 로그 ---"
    compose ps -a || true
    compose logs --no-color --tail 200 || true
  fi
  compose down -v --remove-orphans >/dev/null 2>&1 || true
  exit "$rc"
}
trap finish EXIT

if [[ -n "${BACKEND_IMAGE:-}" ]]; then
  # backend는 이미 받아 둔 이미지다(오버레이의 pull_policy never). 가짜 AI만 소스에서 빌드한다.
  compose build ai
  compose up -d --no-build --wait --wait-timeout 600
else
  compose up -d --build --wait --wait-timeout 900
fi

python3 scripts/e2e_smoke.py --base-url http://127.0.0.1:8080 --synthetic-key "$ADMIN_TOKEN"
