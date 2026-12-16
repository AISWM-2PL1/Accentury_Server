# 배포 파이프라인용 IAM 역할 (KAN-127). GitHub Actions가 OIDC로 맡는다 - 장기 액세스 키 없음.
#
# 환경마다 역할이 따로 있고, 신뢰 정책의 sub 조건이 GitHub environment 이름(staging | prod)에
# 묶인다. staging 워크플로가 받은 토큰으로는 prod 역할을 맡을 수 없다 (KAN-35 자격 증명 분리
# AC의 CI 쪽 경계). 어느 브랜치가 그 environment로 배포할 수 있는지는 GitHub 저장소의
# environment deployment branch policy가 정한다 (prod = Release, build = Dev. staging = Dev는
# 2026-12까지, docs/ops/github.md "deployment branch policy"). 이미지 빌드 역할(아래 github-build,
# KAN-376)은 환경이 아니라 빌드 전용 environment(build)에 묶인다.
#
# sub 형식은 repo:OWNER/REPO:environment:NAME이다. 워크플로 job이 `environment:`를 지정하면
# 토큰의 sub가 ref(브랜치) 형식이 아니라 environment 형식으로 나온다. 브랜치 형식(ref:refs/heads/Dev)
# 으로 묶지 않는 이유: KAN-128의 prod 승인 게이트가 GitHub environment의 required reviewers라
# job이 어차피 environment를 지정해야 하고, 그러면 sub가 environment 형식이 된다.
#
# 2026-07-15 이후 만든 저장소(두 레포 포함)는 sub에 소유자와 저장소의 숫자 ID가 붙는 불변 형식
# (repo:OWNER@ID/REPO@ID:environment:NAME)을 쓴다 - 이름이 재활용돼도 다른 주체가 못 맡게 하는
# 장치다. 2026-08-26 첫 실행이 "Not authorized"로 실패한 원인이 이것이었다. 두 형식을 모두 허용한다
# (StringEquals의 값 목록은 OR). 실제 형식은 `gh api repos/OWNER/REPO/actions/oidc/customization/sub`의
# sub_claim_prefix로 확인한다.

# 역할은 레포마다 하나다 (KAN-306, 2026-11-04). 레포 분리(KAN-221) 뒤로 Server와 App이 역할 하나를 같이 맡았는데,
# 그 역할에 웹 배포 정책과 이미지 배포 정책이 함께 붙어 있어 웹 번들만 올리는 App 레포의 environment 토큰으로도
# AI 호스트 Run Command(root 셸), ECS 서비스 갱신, 관리자 토큰 읽기가 됐다. App 레포의 워크플로나 서드파티 액션이
# 오염되면 신뢰 경계가 두 레포 중 약한 쪽으로 내려간다. 지금은 github-deploy(이미지 배포, Server만)와
# github-web-deploy(웹 배포, App만)로 나뉘어 있고, 각 역할의 신뢰 정책 sub에는 자기 레포 두 줄(구형식, 불변 형식)만 있다.
# 분리 전 저장소(Accentury_Prototype, id 1308814203)는 아카이브라 어디에도 없다.
locals {
  name = "accentury-${var.env}"

  # 역할마다 맡을 수 있는 (저장소, environment). 빌드 역할은 github_build_environment가 있을 때만 있다 (KAN-376).
  role_principals = merge(
    {
      server = { repo = var.github_server_repository, environment = var.env }
      app    = { repo = var.github_app_repository, environment = var.env }
    },
    var.github_build_environment == null ? {} : {
      build = { repo = var.github_server_repository, environment = var.github_build_environment }
    },
  )

  # 역할별 sub 목록. 형식 문자열은 여기 한 곳에만 둔다 - 두 벌로 복사해 두면 sub 형식을 바꿀 때
  # 한쪽만 고쳐 한 역할만 Not authorized로 남는 실수가 난다 (PR #63 리뷰).
  subjects = {
    for key, p in local.role_principals : key => [
      "repo:${var.github_owner}/${p.repo.name}:environment:${p.environment}",
      "repo:${var.github_owner}@${var.github_owner_id}/${p.repo.name}@${p.repo.id}:environment:${p.environment}",
    ]
  }
}

# 공급자는 계정에 1개뿐이라 bootstrap 스택이 소유한다 (infra/bootstrap/github-oidc.tf).
# bootstrap apply 전이면 여기서 plan이 실패한다 - 조용히 빈 역할을 만드는 것보다 낫다.
data "aws_iam_openid_connect_provider" "github" {
  url = "https://token.actions.githubusercontent.com"
}

# 신뢰 정책 두 벌 - 역할마다 자기 레포의 sub만 (KAN-306).
data "aws_iam_policy_document" "assume" {
  for_each = local.subjects

  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]

    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }

    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = each.value
    }
  }
}

# 이미지 배포 역할 - Accentury_Server의 deploy.yml과 e2e-smoke.yml이 맡는다. 정책은 image-deploy 하나다.
resource "aws_iam_role" "github_deploy" {
  name               = "${local.name}-github-deploy"
  assume_role_policy = data.aws_iam_policy_document.assume["server"].json
}

# 웹 배포 역할 - Accentury_App의 web-deploy.yml이 맡는다 (KAN-306). 정책은 web-deploy 하나다.
resource "aws_iam_role" "github_web_deploy" {
  name               = "${local.name}-github-web-deploy"
  assume_role_policy = data.aws_iam_policy_document.assume["app"].json
}

# 웹 번들 업로드와 캐시 무효화만 (KAN-127). 이 환경의 버킷 1개와 배포 1개로 한정한다.
# DeleteObject는 주지 않는다 - 파이프라인이 sync --delete를 쓰지 않기 때문이다. 구 index.html을
# 아직 든 브라우저가 이전 해시 자산을 계속 받아야 하고, 등급 이미지(KAN-132)와 개인정보처리방침
# (KAN-133)이 같은 버킷에 산다. 지울 권한이 없으면 파이프라인 결함이 그것들을 지울 수도 없다.
# KAN-306부터 이 정책은 웹 배포 역할(github-web-deploy)에만 붙는다 - 이미지 배포 문장은 아래 image-deploy에
# 따로 있고 그 역할은 이 버킷을 만지지 못한다.
data "aws_iam_policy_document" "web_deploy" {
  statement {
    sid       = "ListWebBucket"
    actions   = ["s3:ListBucket"]
    resources = [var.web_bucket_arn]
  }

  statement {
    sid       = "PutWebObjects"
    actions   = ["s3:PutObject"]
    resources = ["${var.web_bucket_arn}/*"]
  }

  # GetInvalidation은 `aws cloudfront wait invalidation-completed`가 쓴다.
  statement {
    sid       = "InvalidateDistribution"
    actions   = ["cloudfront:CreateInvalidation", "cloudfront:GetInvalidation"]
    resources = [var.cloudfront_distribution_arn]
  }
}

resource "aws_iam_role_policy" "web_deploy" {
  name   = "web-deploy"
  role   = aws_iam_role.github_web_deploy.id
  policy = data.aws_iam_policy_document.web_deploy.json
}

# ---- 이미지 배포 (KAN-128, Fargate 전환 KAN-165) ----
#
# 파이프라인(.github/workflows/deploy.yml)이 하는 일과 1:1로 대응한다. 태그 조회와 SSM IMAGE_TAG
# 갱신, Run Command로 ai 호스트에 reload 지시와 결과 조회, backend 태스크 정의 리비전 등록과
# update-service, 배포 상태 조회, 스모크용 관리자 토큰 읽기. ECR push는 주지 않는다(ci_image_push, prod는
# false) - 이미지는 빌드 역할(아래 github-build, KAN-376)이 만들고, 배포 역할은 러너 검증을 통과한 SHA를
# 고를 수만 있다. staging이 있던 동안(KAN-128에서 KAN-372까지)은 staging 배포 역할이 push했다.
#
# Run Command는 ASG의 InService 인스턴스를 한 대씩 순서대로 보낸다 (KAN-201 - ALB 뒤 여러 대가 한꺼번에
# reload하면 전부 대상 그룹에서 빠진다). 인스턴스 ID는 실행 때마다 ASG에서 읽으므로(DescribeAutoScalingGroups)
# GitHub 변수에 박히지 않고, 보낼 수 있는 대상은 여전히 이 환경 이름 태그(accentury-{env}-ai)가 붙은
# 인스턴스뿐이다(SendCommand의 태그 조건). 한 대를 reload한 뒤 같은 Run Command 안에서 호스트 health 200을 보고(KAN-381),
# ASG에 대상 그룹이 붙어 있으면 그 대상이 healthy가 되기도 기다린다(DescribeTargetHealth - 내부 ALB를 걷어 내는 전환 중에만
# 쓰인다). backend는 EC2가 아니라 ECS 서비스라(KAN-165) Run Command 대상이 아니고,
# 아래 ECS 문장들이 그 자리다. 파이프라인은 ai를 먼저, backend를 다음에 반영한다.

data "aws_caller_identity" "current" {}
data "aws_region" "current" {}

locals {
  ecr_repository_arns = [
    for repo in ["accentury/backend", "accentury/ai"] :
    "arn:aws:ecr:${data.aws_region.current.region}:${data.aws_caller_identity.current.account_id}:repository/${repo}"
  ]
  # ai 이미지의 베이스인 모델 전달본 (KAN-22, ai/Dockerfile의 FROM). 파이프라인이 ai 이미지를 빌드하려면
  # 이 리포지토리에서 pull할 수 있어야 한다 - 없으면 docker build가 manifest HEAD에서 403으로 죽는다
  # (2026-09-07 Dev 빌드 실패의 원인). 읽기만이다 - 모델은 모델 담당이 CLI 자격으로 올린다 (KAN-173).
  ecr_base_image_arns = [
    "arn:aws:ecr:${data.aws_region.current.region}:${data.aws_caller_identity.current.account_id}:repository/accentury/ai-model"
  ]
  parameter_arn_prefix = "arn:aws:ssm:${data.aws_region.current.region}:${data.aws_caller_identity.current.account_id}:parameter${var.ssm_prefix}"
}

data "aws_iam_policy_document" "image_deploy" {
  # 배포마다 바뀌는 유일한 파라미터. Terraform 소유가 아니라 파이프라인이 쓴다 (KAN-129 결정).
  statement {
    sid       = "ReadWriteImageTag"
    actions   = ["ssm:GetParameter", "ssm:PutParameter"]
    resources = ["${local.parameter_arn_prefix}/IMAGE_TAG"]
  }

  # E2E 스모크(KAN-138)가 합성 트래픽 표시에 쓰는 토큰. SecureString의 AWS 관리 키(aws/ssm)는
  # SSM 경유 호출에 계정 내 주체를 허용하므로 별도 kms 권한이 없다 (compute 모듈과 같은 근거).
  statement {
    sid       = "ReadAdminToken"
    actions   = ["ssm:GetParameter"]
    resources = ["${local.parameter_arn_prefix}/ACCENTURY_ADMIN_TOKEN"]
  }

  statement {
    sid       = "RunDeployOnOwnInstances"
    actions   = ["ssm:SendCommand"]
    resources = ["arn:aws:ec2:${data.aws_region.current.region}:${data.aws_caller_identity.current.account_id}:instance/*"]

    condition {
      test     = "StringEquals"
      variable = "ssm:resourceTag/Name"
      values   = ["${local.name}-ai"]
    }
  }

  statement {
    sid       = "RunShellScriptDocument"
    actions   = ["ssm:SendCommand"]
    resources = ["arn:aws:ssm:${data.aws_region.current.region}::document/AWS-RunShellScript"]
  }

  # 명령 결과 조회는 리소스 수준 제한이 없는 API다.
  statement {
    sid       = "ReadCommandResult"
    actions   = ["ssm:ListCommandInvocations", "ssm:GetCommandInvocation"]
    resources = ["*"]
  }

  # 순차 reload의 재료 (KAN-201): ASG의 InService 인스턴스 목록, 각 인스턴스의 SSM 에이전트 등록 여부(갓 뜬
  # 인스턴스는 1.5분에서 2분 뒤에야 등록된다), reload 뒤 대상 그룹 healthy. 전부 Describe라 리소스 수준
  # 제한이 없는 API다. 대상 그룹 조회 둘은 AI 앞에 내부 ALB가 없는 지금(KAN-381)은 ASG에 대상 그룹이 붙어 있을 때만 쓰인다 -
  # 전환 중의 대기와, 다시 로드 밸런서를 둘 때를 위해 남긴다.
  statement {
    sid = "InspectAiHostRollout"
    actions = [
      "autoscaling:DescribeAutoScalingGroups",
      "ssm:DescribeInstanceInformation",
      "elasticloadbalancing:DescribeTargetGroups",
      "elasticloadbalancing:DescribeTargetHealth",
    ]
    resources = ["*"]
  }

  # reload 동안 ASG의 상태 검사 교체와 스케일링을 멈췄다 되돌린다 (KAN-201, Codex 리뷰 P1). ELB 상태 검사를 보는 ASG는
  # reload로 컨테이너가 내려간 인스턴스를 유예 기간이 지난 뒤 unhealthy로 교체해 버린다. 이 환경의 ai ASG 하나로
  # 좁힌다 - 리소스 태그 조건이 아니라 ASG ARN의 이름 조각이다.
  statement {
    sid       = "PauseAiAsgDuringRollout"
    actions   = ["autoscaling:SuspendProcesses", "autoscaling:ResumeProcesses"]
    resources = ["arn:aws:autoscaling:${data.aws_region.current.region}:${data.aws_caller_identity.current.account_id}:autoScalingGroup:*:autoScalingGroupName/${local.name}-ai"]
  }

  # ---- backend Fargate 서비스 (KAN-165) ----
  # 서비스가 도는 태스크 정의를 읽어(DescribeTaskDefinition) image만 바꾼 리비전을 등록하고
  # (RegisterTaskDefinition) update-service로 굴린 뒤 rolloutState를 본다(DescribeServices). 실패한 리비전과
  # 지난 실행의 잔존 리비전은 지운다(ListTaskDefinitions로 찾고 DeregisterTaskDefinition) - Terraform이 패밀리의
  # 최신 ACTIVE 리비전을 읽으므로(track_latest) 남기면 drift다. AWS 서비스 권한 레퍼런스 기준(2026-09-02 확인)
  # RegisterTaskDefinition만 task-definition 리소스 수준 권한을 지원해 이 환경 패밀리로 좁히고, Describe와
  # Deregister와 List는 지원하지 않아 *다 - staging 역할이 prod 패밀리의 리비전을 deregister할 수 있는 표면이
  # 남는데(등록은 못 함), 삭제가 아니라 INACTIVE 전환이고 도는 서비스에는 영향이 없어 수용한다. 서비스 둘은
  # 이 환경 서비스 ARN으로, 태스크 조회는 클러스터 조건으로 좁힌다.
  statement {
    sid       = "EcsRegisterBackendTaskDefinition"
    actions   = ["ecs:RegisterTaskDefinition"]
    resources = [var.ecs.task_definition_family_arn, "${var.ecs.task_definition_family_arn}:*"]
  }

  statement {
    sid = "EcsTaskDefinitions"
    actions = [
      "ecs:DeregisterTaskDefinition",
      "ecs:DescribeTaskDefinition",
      "ecs:ListTaskDefinitions",
    ]
    resources = ["*"]
  }

  statement {
    sid       = "EcsDeployBackendService"
    actions   = ["ecs:UpdateService", "ecs:DescribeServices"]
    resources = [var.ecs.service_arn]
  }

  statement {
    sid       = "EcsInspectBackendTasks"
    actions   = ["ecs:ListTasks", "ecs:DescribeTasks"]
    resources = ["*"]

    condition {
      test     = "ArnEquals"
      variable = "ecs:cluster"
      values   = [var.ecs.cluster_arn]
    }
  }

  # 리비전 등록은 태스크 정의에 적힌 두 역할을 ECS에 넘긴다(PassRole). 그 둘만, ECS 태스크 서비스에만.
  statement {
    sid       = "PassBackendTaskRoles"
    actions   = ["iam:PassRole"]
    resources = [var.ecs.task_role_arn, var.ecs.execution_role_arn]

    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["ecs-tasks.amazonaws.com"]
    }
  }

  statement {
    sid       = "EcrAuth"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }

  # 태그 실재 확인(describe-images)과 pull. 두 환경 공통.
  statement {
    sid = "EcrRead"
    actions = [
      "ecr:DescribeImages",
      "ecr:BatchGetImage",
      "ecr:GetDownloadUrlForLayer",
      "ecr:BatchCheckLayerAvailability",
    ]
    resources = concat(local.ecr_repository_arns, local.ecr_base_image_arns)
  }

  # 배포 역할의 push는 ci_image_push가 true일 때만이다(옛 staging 스택만 true였다). 삭제 권한은 어디에도 없다 -
  # IMMUTABLE 태그를 지워 다시 올리는 일은 사람이 콘솔에서 의도적으로만 한다.
  dynamic "statement" {
    for_each = var.ci_image_push ? [1] : []

    content {
      sid = "EcrPush"
      actions = [
        "ecr:InitiateLayerUpload",
        "ecr:UploadLayerPart",
        "ecr:CompleteLayerUpload",
        "ecr:PutImage",
      ]
      resources = local.ecr_repository_arns
    }
  }
}

resource "aws_iam_role_policy" "image_deploy" {
  name   = "image-deploy"
  role   = aws_iam_role.github_deploy.id
  policy = data.aws_iam_policy_document.image_deploy.json
}

# ---- 이미지 빌드 역할 (KAN-376) ----
#
# staging이 없어진 뒤(KAN-372) 이미지를 만들고 검증 표시를 붙이는 주체다. Dev push의 build job과 verify job
# (.github/workflows/deploy.yml)이 GitHub environment `build`로 맡는다. 할 수 있는 일은 ECR 세 리포지토리 읽기와
# 배포용 두 리포지토리 push(verified 태그 붙이기 포함)뿐이다. SSM, Run Command, ECS 권한이 없어 이 역할로는 어느
# 환경에도 반영할 수 없다 - 반영은 배포 역할(github-deploy)만 하고, 그 역할은 ECR을 조회만 한다.
#
# prod environment에 묶지 않는 이유: prod에는 required reviewers가 걸려 있어 Dev push마다 승인을 기다리게 된다.
# 어느 브랜치가 build environment를 쓸 수 있는지는 GitHub deployment branch policy(Dev)가 정한다
# (docs/ops/github.md "deployment branch policy"). 계정에 하나만 있으면 되므로 prod 스택만 만든다.
resource "aws_iam_role" "github_build" {
  count = var.github_build_environment == null ? 0 : 1

  name               = "${local.name}-github-build"
  assume_role_policy = data.aws_iam_policy_document.assume["build"].json
}

data "aws_iam_policy_document" "image_build" {
  statement {
    sid       = "EcrAuth"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }

  # 빌드는 ai 이미지의 베이스(accentury/ai-model)를 pull하고, 검증은 방금 올린 두 이미지를 다시 pull한다.
  # 태그 실재 확인(describe-images)과 verified 태그용 매니페스트 읽기(batch-get-image)도 여기다.
  statement {
    sid = "EcrRead"
    actions = [
      "ecr:DescribeImages",
      "ecr:BatchGetImage",
      "ecr:GetDownloadUrlForLayer",
      "ecr:BatchCheckLayerAvailability",
    ]
    resources = concat(local.ecr_repository_arns, local.ecr_base_image_arns)
  }

  # 배포용 두 리포지토리에만 push한다. verified 태그는 같은 매니페스트에 태그를 하나 더 붙이는 PutImage다.
  # ai-model은 모델 담당이 사람 자격으로 올리는 곳이라 넣지 않는다 (KAN-173). 삭제 권한은 없다.
  statement {
    sid = "EcrPush"
    actions = [
      "ecr:InitiateLayerUpload",
      "ecr:UploadLayerPart",
      "ecr:CompleteLayerUpload",
      "ecr:PutImage",
    ]
    resources = local.ecr_repository_arns
  }
}

resource "aws_iam_role_policy" "image_build" {
  count = var.github_build_environment == null ? 0 : 1

  name   = "image-build"
  role   = aws_iam_role.github_build[0].id
  policy = data.aws_iam_policy_document.image_build.json
}
