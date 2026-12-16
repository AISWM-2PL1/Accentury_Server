#!/usr/bin/env bash
# BE, AI 이미지를 빌드해 ECR로 올린다 (KAN-120).
#
#   scripts/push-images.sh              # 현재 커밋으로 빌드 후 푸시
#   DRY_RUN=1 scripts/push-images.sh    # 푸시 없이 태그만 확인
#
# 이 스크립트가 정본인 이유는 태그 규칙 때문이다. 이미지는 언제나 commit SHA로만 올라간다 -
# 배포된 컨테이너를 보고 어느 소스에서 나왔는지 되짚을 수 없으면 롤백(KAN-128)이 성립하지
# 않는다. ECR 리포지토리는 IMMUTABLE로 만들어 같은 태그의 덮어쓰기를 AWS가 거부하지만,
# 그것만으로는 "SHA로 올린다"가 강제되지 않으므로 여기서 태그를 만든다.
set -euo pipefail

AWS_REGION="${AWS_REGION:-ap-northeast-2}"
AWS_ACCOUNT_ID="${AWS_ACCOUNT_ID:-$(aws sts get-caller-identity --query Account --output text)}"
REGISTRY="${AWS_ACCOUNT_ID}.dkr.ecr.${AWS_REGION}.amazonaws.com"

# 빌드 대상 아키텍처. 이미지마다 다르다.
#   ai       linux/amd64 하나 (c7i.large, KAN-370). 빌드 머신을 따르면 애플 실리콘에서 arm64 이미지가 나오는데, 태그가
#            IMMUTABLE이라 잘못 올린 SHA는 다시 올릴 수 없다 (그 커밋은 영영 배포 불가). 로컬 arm64 확인용이면
#            PLATFORM=linux/arm64 로 넘긴다.
#   backend  linux/amd64와 linux/arm64를 함께 담은 멀티 아키텍처 이미지 (KAN-381). Fargate 태스크는 ARM64(Graviton)이고,
#            두 아키텍처를 다 담아야 같은 이미지를 X86_64 태스크 정의로도 되돌릴 수 있다. BACKEND_PLATFORMS로 바꾼다.
PLATFORM="${PLATFORM:-linux/amd64}"
PLATFORM_ARG=(--platform "$PLATFORM")
BACKEND_PLATFORMS="${BACKEND_PLATFORMS:-linux/amd64,linux/arm64}"

cd "$(dirname "$0")/.."

# 커밋되지 않은 변경이 있으면 멈춘다 - 그 상태로 만든 이미지는 SHA가 가리키는 소스와
# 내용이 다르고, 그러면 태그가 거짓말이 된다.
if [[ -n "$(git status --porcelain)" ]]; then
  echo "작업 트리가 깨끗하지 않습니다. 커밋하거나 되돌린 뒤 다시 실행하세요." >&2
  git status --short >&2
  exit 1
fi

SHA="$(git rev-parse --short=7 HEAD)"
echo "커밋 ${SHA} 기준으로 빌드합니다 (region=${AWS_REGION}, backend=${BACKEND_PLATFORMS}, ai=${PLATFORM})."

build_and_push() {
  local context="$1" repo="$2"
  local ref="${REGISTRY}/${repo}:${SHA}"

  echo "==> ${repo}:${SHA} 빌드"
  # ai 이미지의 베이스는 같은 계정의 ECR에 있는 모델 전달본이다 (KAN-22). 레지스트리 주소만
  # 넘기고 태그는 ai/Dockerfile이 쥔다 - 모델 교체가 그 파일 한 줄이어야 하기 때문이다.
  # 확장을 ${...+...}로 감싼 이유가 있다. macOS 기본 bash(3.2)는 set -u 아래에서 빈 배열의
  # "${arr[@]}"를 unbound variable로 친다 - PLATFORM을 주지 않는 기본 사용법에서 첫 빌드부터 죽는다.
  docker build ${PLATFORM_ARG[@]+"${PLATFORM_ARG[@]}"} \
    --build-arg "MODEL_REGISTRY=${REGISTRY}" -t "$ref" "$context"

  if [[ "${DRY_RUN:-0}" == "1" ]]; then
    echo "    DRY_RUN - 푸시하지 않고 넘어갑니다: ${ref}"
    return
  fi

  echo "==> ${repo}:${SHA} 푸시"
  docker push -q "$ref"
  echo "    ${ref}"
}

# backend 멀티 아키텍처 빌드 (KAN-381). 여러 아키텍처는 buildx의 docker-container 빌더가 레지스트리로 바로 내보낸다 -
# 기본 docker 빌더의 로컬 이미지 저장소는 한 아키텍처만 담는다 (CI는 deploy.yml이 QEMU와 그 빌더를 먼저 준비하고,
# 로컬에서는 `docker buildx create --use`로 고른다). jar는 아키텍처와 무관해 Dockerfile의 빌드 스테이지는 빌드 머신
# 아키텍처로 한 번만 돌고(FROM --platform=$BUILDPLATFORM), 실행 스테이지만 아키텍처마다 만든다(arm64는 QEMU).
# provenance와 SBOM 증명은 끈다 - 붙이면 인덱스에 아키텍처마다 증명 manifest가 하나씩 더 붙어 ECR 수명 규칙의
# "그 밖의 이미지" 개수(infra/bootstrap/ecr.tf)를 그만큼 더 먹는다. 인덱스가 참조하는 manifest는 태그가 없어도
# 수명 규칙이 지우지 않는다 (ECR 문서).
build_and_push_multiarch() {
  local context="$1" repo="$2"
  local ref="${REGISTRY}/${repo}:${SHA}"
  local args=(buildx build --platform "$BACKEND_PLATFORMS" --provenance=false --sbom=false -t "$ref")

  echo "==> ${repo}:${SHA} 빌드 (${BACKEND_PLATFORMS})"
  if [[ "${DRY_RUN:-0}" == "1" ]]; then
    # 출력 없이 빌드만 한다 - 결과는 빌드 캐시에만 남는다.
    docker "${args[@]}" "$context"
    echo "    DRY_RUN - 푸시하지 않고 넘어갑니다: ${ref}"
    return
  fi
  docker "${args[@]}" --push "$context"

  # 올라간 인덱스에 아키텍처가 다 들어 있는지 본다. 빠진 채로 승격되면 그 아키텍처의 태스크가 exec format error로
  # 죽는데, 그것은 prod 배포에서야 드러난다. 아키텍처를 하나만 주면 buildx가 인덱스가 아닌 단일 manifest를 올리므로 볼
  # 목록이 없다 - 그때는 건너뛴다 (빌드가 이미 그 아키텍처로 고정됐다).
  if [[ "$BACKEND_PLATFORMS" != *,* ]]; then
    echo "    ${ref} (${BACKEND_PLATFORMS} 하나)"
    return
  fi
  local have p
  have=" $(docker buildx imagetools inspect "$ref" --format '{{range .Manifest.Manifests}}{{.Platform.OS}}/{{.Platform.Architecture}} {{end}}') "
  for p in ${BACKEND_PLATFORMS//,/ }; do
    if [[ "$have" != *" $p "* ]]; then
      echo "${ref} 에 ${p} 가 없습니다 (있는 것:${have}). 태그가 IMMUTABLE이라 콘솔에서 그 태그를 지우고 다시 실행하세요." >&2
      exit 1
    fi
  done
  echo "    ${ref} (${have# })"
}

# DRY_RUN에서도 로그인한다 - ai 이미지의 베이스가 이 레지스트리의 accentury/ai-model이라
# (KAN-22) 로그인 없이는 push가 아니라 빌드가 먼저 실패한다.
aws ecr get-login-password --region "$AWS_REGION" \
  | docker login --username AWS --password-stdin "$REGISTRY" > /dev/null

build_and_push_multiarch ./backend accentury/backend
build_and_push ./ai      accentury/ai

echo
echo "완료. 배포는 이 두 태그를 그대로 가리킵니다:"
echo "  ${REGISTRY}/accentury/backend:${SHA}"
echo "  ${REGISTRY}/accentury/ai:${SHA}"
echo "latest 태그는 만들지 않습니다 - 어느 소스가 떠 있는지 태그만 보고 알 수 있어야 합니다."
