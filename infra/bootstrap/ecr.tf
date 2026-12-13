# ECR 리포지토리 3개. 배포용 2개(KAN-124)와 실모델 베이스 이미지용 1개(KAN-173).
#
# 환경 스택(envs/*)이 아니라 여기 있는 이유: staging과 prod가 같은 리포지토리의 같은 SHA
# 태그를 승격 모델로 나눠 쓴다 (KAN-128). 환경별 state에 넣으면 소유자가 둘이 된다.
#
# accentury/backend와 accentury/ai는 옛 계정에서 KAN-120이 콘솔로 먼저 만들고 import 블록으로
# state에 흡수했다. 2026-12 계정 이전(KAN-373) 뒤에는 세 리포지토리 모두 이 코드가 처음 만들므로
# import 블록을 지웠다. 없는 리포지토리를 import 대상에 두면 새 계정 첫 plan이 실패하기 때문이다.

locals {
  # KAN-120이 콘솔에서 먼저 만든 배포용 리포지토리. CI(scripts/push-images.sh)만 push한다.
  ecr_imported_repositories = toset(["accentury/backend", "accentury/ai"])

  # 실모델 베이스 이미지(KAN-159, accentury-track1). ai/Dockerfile의 FROM이 가리키고,
  # CI가 아니라 모델 담당(IAM 사용자 jaeyoung)이 모델 해시 태그로 직접 push한다 (KAN-173).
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

  # 리포지토리가 사라지면 두 환경의 롤백 대상이 함께 사라진다.
  lifecycle {
    prevent_destroy = true
  }
}

# 오래된 태그 정리 (KAN-120 후속). 롤백은 "이전 SHA로 같은 절차 재실행"이라(KAN-128) 최근
# 이미지가 남아 있어야 한다. 50개면 Dev 병합 50번 분량이고, prod가 그보다 오래된 태그를
# 돌리고 있으면 그 태그는 만료돼 재기동 시 pull이 실패한다 - Release 주기가 그만큼 벌어지면
# 값을 올린다. 태그 없는 이미지는 재푸시 잔여물이라 하루 뒤 지운다.
#
# accentury/ai-model도 같은 정책을 쓴다 (KAN-173 결정). 이미지 하나가 약 5GB라 50개가
# 실제로 차면 저장 비용(GB당 월 0.10달러)이 드러나지만, 모델 해시가 바뀔 때만 push하므로
# 상한에 닿을 일이 없다.
# 보관 개수 (2026-12 비용 절감, KAN-372). 배포용 backend와 ai는 최근 10개만 남긴다 - 배포마다 이미지가 하나씩
# 쌓이고 ai 이미지는 수 GB라, 50개를 두면 저장 요금이 월 2만 원대까지 올랐다(옛 계정). 10개면 열흘치 넘는 롤백 범위다.
# ai-model은 레포로 다시 만들 수 없어 개수로 지우지 않고 태그 없는 이미지만 정리한다.
locals {
  ecr_keep_tagged_images = { for name in local.ecr_repositories : name => contains(local.ecr_imported_repositories, name) ? 10 : null }
}

resource "aws_ecr_lifecycle_policy" "this" {
  for_each = aws_ecr_repository.this

  repository = each.value.name

  policy = jsonencode({
    rules = concat([
      {
        rulePriority = 1
        description  = "태그 없는 이미지는 1일 후 정리"
        selection = {
          tagStatus   = "untagged"
          countType   = "sinceImagePushed"
          countUnit   = "days"
          countNumber = 1
        }
        action = { type = "expire" }
      },
      ], local.ecr_keep_tagged_images[each.key] == null ? [] : [
      {
        rulePriority = 2
        description  = "최근 ${local.ecr_keep_tagged_images[each.key]}개만 유지 (롤백 범위)"
        selection = {
          tagStatus   = "any"
          countType   = "imageCountMoreThan"
          countNumber = local.ecr_keep_tagged_images[each.key]
        }
        action = { type = "expire" }
      },
    ])
  })
}

output "ecr_repository_urls" {
  value       = { for k, r in aws_ecr_repository.this : k => r.repository_url }
  description = "scripts/push-images.sh와 EC2 compose가 가리키는 이미지 주소. accentury/ai-model은 ai/Dockerfile의 FROM과 docs/ops/deploy.md \"실모델 베이스 이미지 push (KAN-173)\"의 모델 push 절차가 쓴다"
}
