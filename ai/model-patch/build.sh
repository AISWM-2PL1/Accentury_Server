#!/usr/bin/env bash
# 모델 이미지를 다시 만든다.
#
#   ai/model-patch/build.sh           로컬에만 빌드한다 (accentury-ai-model:<태그>)
#   ai/model-patch/build.sh --push    ECR accentury/ai-model:<태그>로 올린다
#
# 태그는 모델 레포 커밋이 아니라 sha256("base=<BASE_TAG>" + 빌드 입력 파일)의 앞 7자리다. ECR 태그가 IMMUTABLE이라
# 같은 태그가 이미 있으면 push하지 않는다. 베이스 7860a53은 이 이미지를 다시 만들 때와 Whisper로 되돌릴 때 필요하므로
# ECR에서 지우지 않는다.
#
# 베이스가 로컬에 있으면 REGISTRY로 그 이미지의 레지스트리 이름을 넘겨 내려받기를 건너뛸 수 있다. 태그 계산에는 들어가지
# 않는다 (같은 태그는 어느 레지스트리에서든 같은 이미지다).
set -euo pipefail
cd "$(dirname "$0")"

BASE_TAG=7860a53
REGISTRY="${REGISTRY:-668774618333.dkr.ecr.ap-northeast-2.amazonaws.com}"
TAG=$( { printf 'base=%s' "$BASE_TAG"; cat Dockerfile stt.lock serve.py mfa_one.py track2_asr.py; } | shasum -a 256 | cut -c1-7)
echo "base ${BASE_TAG} -> tag ${TAG}"

if [[ "${1:-}" == "--push" ]]; then
  aws ecr get-login-password --region ap-northeast-2 | docker login --username AWS --password-stdin "$REGISTRY" >/dev/null
  if aws ecr describe-images --region ap-northeast-2 --repository-name accentury/ai-model \
       --image-ids imageTag="$TAG" >/dev/null 2>&1; then
    echo "ECR에 ${TAG}가 이미 있다. 다시 올리지 않는다."
    exit 0
  fi
  docker buildx build --platform linux/amd64 --build-arg MODEL_REGISTRY="$REGISTRY" --build-arg BASE_TAG="$BASE_TAG" \
    --build-arg CODE_HASH="$TAG" -t "$REGISTRY/accentury/ai-model:$TAG" --push .
else
  docker buildx build --platform linux/amd64 --load --build-arg MODEL_REGISTRY="$REGISTRY" --build-arg BASE_TAG="$BASE_TAG" \
    --build-arg CODE_HASH="$TAG" -t "accentury-ai-model:$TAG" .
fi
echo "$TAG"
