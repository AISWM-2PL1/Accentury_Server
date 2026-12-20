# ECR 리포지토리 3개. 배포용 2개(KAN-124)와 실모델 베이스 이미지용 1개(KAN-173).
#
# 환경 스택(envs/*)이 아니라 여기 있는 이유: 이미지는 환경이 아니라 계정에 속한다. 빌드가 만든 SHA 태그를
# 검증 뒤 그대로 승격하고(KAN-128, KAN-376), 환경이 늘어도 같은 리포지토리를 나눠 쓴다. 환경별 state에 넣으면
# 소유자가 여럿이 된다.
#
# accentury/backend와 accentury/ai는 옛 계정에서 KAN-120이 콘솔로 먼저 만들고 import 블록으로
# state에 흡수했다. 2026-12 계정 이전(KAN-373) 뒤에는 세 리포지토리 모두 이 코드가 처음 만들므로
# import 블록을 지웠다. 없는 리포지토리를 import 대상에 두면 새 계정 첫 plan이 실패하기 때문이다.

locals {
  # KAN-120이 콘솔에서 먼저 만든 배포용 리포지토리. CI(scripts/push-images.sh)만 push한다.
  ecr_imported_repositories = toset(["accentury/backend", "accentury/ai"])

  # 실모델 베이스 이미지(KAN-159, accentury-track1). ai/Dockerfile의 FROM이 가리키고,
  # CI가 아니라 사람이 IAM 사용자 자격으로 모델 해시 태그를 직접 push한다 (KAN-173). 2026-12 계정 이전(KAN-373) 뒤에는
  # accentury_admin과 seongju(둘 다 AdministratorAccess)가 그 사용자다. 옛 계정의 jaeyoung은 새 계정에 없다.
  ecr_model_repositories = toset(["accentury/ai-model"])

  ecr_repositories = setunion(local.ecr_imported_repositories, local.ecr_model_repositories)
}

resource "aws_ecr_repository" "this" {
  for_each = local.ecr_repositories

  name = each.key
  # 같은 태그 덮어쓰기를 AWS가 거부한다. 배포용은 태그가 commit SHA 하나뿐이라
  # (scripts/push-images.sh) "떠 있는 컨테이너 = 그 커밋"이 성립하는 근거다 (KAN-120).
  # 모델용은 태그가 모델 해시라 "베이스 이미지 = 그 모델"이 같은 방식으로 성립한다 (KAN-173).
  image_tag_mutability = "IMMUTABLE"

  image_scanning_configuration {
    scan_on_push = true
  }

  encryption_configuration {
    encryption_type = "AES256"
  }

  # 리포지토리가 사라지면 prod의 롤백 대상이 함께 사라진다.
  lifecycle {
    prevent_destroy = true
  }
}

# 오래된 이미지 정리 (KAN-120 후속). 롤백은 "이전 SHA로 같은 절차 재실행"이라(KAN-128) prod가 쓰는 이미지와 그 직전
# 이미지가 남아 있어야 한다. 만료된 태그는 재기동, 확장, 자동 롤백 때 pull이 실패한다. 태그 없는 이미지는 하루 뒤 지운다.
#
# 개수는 태그 수가 아니라 ECR 이미지 항목 수이고, 오래된 push부터 지운다. 2026-12-13 CI 빌드(3593c39)는 인덱스 1개와 태그 없는
# 하위 매니페스트 2개(이미지, provenance 증명)로 3개를 차지했다. 인덱스가 가리키는 하위 매니페스트는 인덱스가 남아 있는 동안
# "태그 없음" 규칙으로도 지워지지 않는다. 그래서 모든 이미지를 세는 "최근 N개"는 빌드 N/3번 분량이다.
#
# 배포용 backend와 ai의 규칙 (2026-12, KAN-372 비용 절감 뒤 KAN-373 리뷰에서 고침):
#   - verified-<sha>가 붙은 이미지(러너 검증 통과, prod 반영의 전제)는 최근 20개를 남긴다. 태그가 붙는 것은 인덱스 하나라 이
#     규칙은 빌드 수를 센다. 이 규칙에 걸리는 이미지는 우선순위가 낮은 규칙이 지우지 못한다.
#   - Dev 병합마다 빌드하므로(KAN-376) prod가 쓰는 이미지는 그 Release 뒤 Dev 병합 19번까지 남고 20번째에 만료된다. 그 직전
#     이미지(수동 롤백 대상)는 "직전 Release 간격의 Dev 병합 수 + 그 뒤 Dev 병합 수"가 19를 넘으면 만료된다. 반영 중 자동
#     롤백은 Release 간격이 19번 이하이면 된다. 2026-09-22 레포 분리 뒤 Release 사이 Dev 병합은 많을 때 15번이었다. 그보다
#     길어지면 Release를 먼저 하거나 값을 올린다.
#   - 그 밖의 태그 있는 이미지(검증을 통과하지 못한 빌드)는 모든 이미지를 센 최근 10개 항목 안에 들 때만 남는다. prod로 갈 수
#     없는 이미지다.
#   - 같은 리포지토리 안에서 베이스 레이어는 한 번만 저장되므로 빌드마다 늘어나는 저장량은 앱 레이어뿐이다(docs/ops/deploy.md
#     "이미지 크기와 ECR 상한"). 이미지 크기 그대로 더해도 20개는 월 4달러 남짓이다(ai 약 1.8GB, backend 약 0.2GB).
# ai-model은 레포로 다시 만들 수 없어 개수로 지우지 않고 태그 없는 이미지만 정리한다.
locals {
  ecr_keep_verified_images = 20
  ecr_keep_other_images    = 10

  ecr_rule_untagged = {
    rulePriority = 1
    description  = "태그 없는 이미지는 1일 후 정리"
    selection = {
      tagStatus   = "untagged"
      countType   = "sinceImagePushed"
      countUnit   = "days"
      countNumber = 1
    }
    action = { type = "expire" }
  }

  ecr_rule_verified = {
    rulePriority = 2
    description  = "검증된 빌드(verified-) 최근 ${local.ecr_keep_verified_images}개 유지 (prod와 롤백 대상)"
    selection = {
      tagStatus     = "tagged"
      tagPrefixList = ["verified-"]
      countType     = "imageCountMoreThan"
      countNumber   = local.ecr_keep_verified_images
    }
    action = { type = "expire" }
  }

  # tagStatus any는 우선순위가 가장 낮아야 한다(ECR 규칙). 위 두 규칙에 걸리는 이미지는 지우지 못하고 세기만 한다.
  ecr_rule_other = {
    rulePriority = 3
    description  = "그 밖의 이미지는 최근 ${local.ecr_keep_other_images}개 항목까지 (검증 실패 빌드 정리)"
    selection = {
      tagStatus   = "any"
      countType   = "imageCountMoreThan"
      countNumber = local.ecr_keep_other_images
    }
    action = { type = "expire" }
  }
}

resource "aws_ecr_lifecycle_policy" "this" {
  for_each = aws_ecr_repository.this

  repository = each.value.name

  # 배포용 둘은 세 규칙, ai-model은 태그 없는 이미지 규칙 하나다. 규칙마다 selection 모양이 달라 목록끼리는 조건식으로 고를 수
  # 없으므로(Terraform 타입 규칙) JSON 문자열 둘 중에서 고른다.
  policy = contains(local.ecr_imported_repositories, each.key) ? jsonencode({
    rules = [local.ecr_rule_untagged, local.ecr_rule_verified, local.ecr_rule_other]
  }) : jsonencode({ rules = [local.ecr_rule_untagged] })
}

output "ecr_repository_urls" {
  value       = { for k, r in aws_ecr_repository.this : k => r.repository_url }
  description = "scripts/push-images.sh와 EC2 compose가 가리키는 이미지 주소. accentury/ai-model은 ai/Dockerfile의 FROM과 docs/ops/deploy.md \"실모델 베이스 이미지 push (KAN-173)\"의 모델 push 절차가 쓴다"
}
