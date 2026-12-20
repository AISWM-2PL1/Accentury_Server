# AI 추론 전용 EC2 호스트 (KAN-36 A단계). ASG가 인스턴스(accentury-{env}-ai)를 1대로 고정해 소유하고 (KAN-381),
# backend가 부르는 고정 이름(ai.accentury.internal)은 그 인스턴스가 스스로 자기 사설 IP로 UPSERT하는 A 레코드다.
#
# backend는 이 호스트에 없다 - ECS Fargate 서비스다 (modules/fargate, KAN-165). KAN-124의 역할별 호스트 모듈
# (modules/compute, role = backend | ai)에서 backend 역할을 떼어 낸 것이 이 모듈이다. 남은 것은 ai 컨테이너만
# 띄우고 8000을 발행하는 호스트다.
#
# 이름을 누가 쓰는가: KAN-36에서는 인스턴스가 부팅 때 자기 A 레코드를 UPSERT했고, KAN-201에서 내부 ALB와 오토스케일링
# (1대에서 3대)이 그 자리를 맡았다. KAN-381(2026-12)에서 ALB(월 약 2.5만 원)와 오토스케일링을 걷어 내고 다시 인스턴스가
# 레코드를 쓴다. KAN-36과 다른 점은 순서다 - 호스트의 health 타이머(ai-health-metric.sh)가 health 200을 처음 본 뒤에
# 레코드를 바꾸고, 그다음에 ASG 시작 수명 주기 훅을 완료한다. 그래서 instance refresh는 새 인스턴스가 실제로 호출을
# 받게 된 뒤에야 옛 인스턴스를 종료한다 (아래 "시작 수명 주기 훅"). EC2는 살아 있는데 AI가 응답하지 않으면 그
# 타이머가 SetInstanceHealth로 Unhealthy를 알려 ASG가 교체한다 - 대상 그룹 상태 검사가 하던 일이다.
#
# 파일들(docker-compose.ai.yml, accentury-up.sh, egress 가드와 health 스크립트)은 부팅 자산 버킷에 두고
# user_data가 첫 부팅에 /opt/accentury로 내려받으며(KAN-38, 아래 "부팅 자산 S3 버킷"), 환경별 값은 부팅마다
# SSM Parameter Store에서 읽으므로 환경이 늘어도 호스트 구성은 완전히 같다. 리소스 이름(역할 accentury-{env}-ai-ec2, 정책 ai-host-access, ASG accentury-{env}-ai)은
# KAN-36 그대로다 - 살아 있는 state에서 주소만 바뀌고(module.ai_compute -> module.ai_host, envs의 moved 블록)
# 리소스는 교체되지 않는다. user_data(스크립트 정리)만 바뀌어 시작 템플릿 새 버전 + instance refresh가 한 번 돈다.

locals {
  name = "accentury-${var.env}-ai"

  # 새 인스턴스가 준비를 알리는 ASG 시작 수명 주기 훅의 이름 (KAN-381). user_data가 env.conf로 호스트에 넘긴다.
  launch_hook_name = "ai-ready"
}

data "aws_caller_identity" "current" {}
data "aws_region" "current" {}

locals {
  # 이미지는 계정 공유 ECR(infra/bootstrap)에서 당긴다. 러너 검증을 통과한 SHA 태그를
  # 그대로 승격해 쓴다 (KAN-128, KAN-376).
  ecr_registry = "${data.aws_caller_identity.current.account_id}.dkr.ecr.${data.aws_region.current.region}.amazonaws.com"
}

# ---- 컨테이너 로그 그룹 (KAN-203) ----

# ai 컨테이너의 stdout과 stderr가 여기 쌓인다. compose의 로깅 드라이버가 json-file이던 동안 로그는 호스트
# 디스크에만 있었고, ASG가 인스턴스를 교체하면(호스트가 알린 Unhealthy, 시작 템플릿 갱신에 따른 instance refresh)
# 추론 실패의 원인이 함께 사라졌다 - 실모델 전환(KAN-22) 뒤 그 원인(내용 게이트 판정 실패, 워커 재적재,
# 시간 초과)은 이 컨테이너 로그에만 있다.
#
# 이름은 backend 로그 그룹 /accentury/{env}/backend(fargate 모듈)와 같은 슬래시 경로 규약이다. Logs Insights에서
# 접두사 /accentury/{env}/ 하나로 두 계층을 함께 골라 correlationId로 이을 수 있고, teardown의 잔존 확인
# (aws logs describe-log-groups --log-group-name-prefix /accentury)에도 그대로 걸린다.
#
# 그룹을 Terraform이 만들므로 드라이버에 awslogs-create-group을 주지 않는다 - 역할에서 logs:CreateLogGroup이
# 빠지고, 이름이 어긋나면 조용히 새 그룹이 생기는 대신 컨테이너가 뜨지 않아 배포에서 바로 드러난다.
resource "aws_cloudwatch_log_group" "ai" {
  name              = "/accentury/${var.env}/ai"
  retention_in_days = var.log_retention_days
}

# ---- IAM: SSM Session Manager 접속 + ECR pull + 자기 하위 경로 파라미터 읽기 + 지표 + 로그 + A 레코드 + 자기 ASG에 상태 보고 ----

data "aws_iam_policy_document" "assume" {
  statement {
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "this" {
  name               = "${local.name}-ec2"
  assume_role_policy = data.aws_iam_policy_document.assume.json
}

# SSH 키 대신 SSM Session Manager로 접속한다 (KAN-124).
resource "aws_iam_role_policy_attachment" "ssm_core" {
  role       = aws_iam_role.this.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

# ECR에서 이미지를 당긴다 (KAN-120).
resource "aws_iam_role_policy_attachment" "ecr_read" {
  role       = aws_iam_role.this.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonEC2ContainerRegistryReadOnly"
}

locals {
  parameter_arn_prefix = "arn:aws:ssm:${data.aws_region.current.region}:${data.aws_caller_identity.current.account_id}:parameter${var.ssm_prefix}"

  # 자기 환경 경로 안에서도 하위 경로 /ai와 IMAGE_TAG만 읽는다 (KAN-36) - DB URL, 관리자 토큰 같은 backend
  # 시크릿이 신뢰하지 않는 오디오를 받는 호스트에 내려가지 않는다. backend 쪽은 반대로 /ai 하위 경로를 못 읽는다
  # (fargate 모듈 실행 역할이 config 파라미터 목록만 허용) - 내부 호출 토큰은 어차피 양쪽이 같은 값이다.
  # 이 목록은 accentury-up.sh가 읽는 이름(get-parameters-by-path /ai, get-parameter IMAGE_TAG)과 짝이다. 아래
  # DenyOtherParameters가 이 목록 밖을 전부 막으므로, 스크립트가 새 이름을 읽게 되면 여기도 함께 늘려야 한다 - 빠뜨리면
  # 기동이 AccessDenied로 실패하고, 새 인스턴스는 시작 수명 주기 훅을 완료하지 못해 제한 시간 뒤 버려진다 (KAN-381).
  readable_parameters = [
    "${local.parameter_arn_prefix}/ai",
    "${local.parameter_arn_prefix}/ai/*",
    "${local.parameter_arn_prefix}/IMAGE_TAG",
  ]
}

data "aws_iam_policy_document" "host" {
  statement {
    sid = "ReadEnvParameters"
    actions = [
      "ssm:GetParameter",
      "ssm:GetParameters",
      "ssm:GetParametersByPath",
    ]
    resources = local.readable_parameters
  }

  # 위 Allow만으로는 경계가 서지 않는다 - 같은 역할에 붙은 AmazonSSMManagedInstanceCore(ssm_core)가 ssm:GetParameter와
  # GetParameters를 리소스 *에 허용해서, 이름을 아는 파라미터는 자기 환경의 backend 시크릿(DB URL, 관리자 토큰)과 다른 환경의
  # JWT 시크릿까지 읽혔다 - GetParameters는 한 호출에 10개까지다 (KAN-305, 2026-11-03 simulate-principal-policy로 확인).
  # IAM은 Allow의 합집합이라 Allow를 좁혀도 관리형 정책의 범위는 줄지 않고, Deny가 Allow를 이기므로 읽는 세 경로 밖을 전부
  # 막는다. 액션은 ssm:GetParameter* 하나로 적는다 - 지금 매칭되는 것은 GetParameter, GetParameters, GetParametersByPath,
  # GetParameterHistory 넷이고, 같은 접두사의 읽기 API가 늘어도 따라간다.
  #
  # 같이 고칠 것: modules/ai-ami/main.tf의 DenyOtherParameters(KAN-285)가 같은 문장이다 (not_resources만 다르다). 한쪽을
  # 바꾸면 다른 쪽도 맞춘다.
  #
  # 기동에는 영향이 없다 - 호스트가 SSM을 읽는 곳은 accentury-up.sh의 /ai 하위 경로와 IMAGE_TAG 둘뿐이고(위 readable_parameters),
  # 이 호스트에 보내는 SSM 문서(deploy.yml의 AWS-RunShellScript, Session Manager)는 {{ssm:...}}, {{ssm-secure:...}} 파라미터
  # 참조를 쓰지 않는다. 그런 참조가 든 문서를 보내면 에이전트가 인스턴스 역할로 GetParameters를 불러 이 Deny에 걸린다.
  # 퍼블릭 파라미터(arn:aws:ssm:<region>::parameter/aws/service/*)도 막힌다 - 호스트는 읽지 않고, AMI 갱신 런북의
  # /aws/service/ami-amazon-linux-latest 조회는 운영자 PC에서 돈다 (docs/ops/ai-host.md). 관리형 정책을 고객 관리형으로 바꾸는
  # 안은 에이전트 요구 권한이 바뀔 때 따라가야 해서 쓰지 않는다. 경계 재검증 명령은 docs/ops/secrets-ssm.md "읽기 권한".
  statement {
    sid           = "DenyOtherParameters"
    effect        = "Deny"
    actions       = ["ssm:GetParameter*"]
    not_resources = local.readable_parameters
  }

  # 호스트 타이머의 health 지표 (ai-health-metric.sh, KAN-36). PutMetricData는 리소스 수준 제한이 없는 API라
  # 네임스페이스 조건으로 좁힌다 - 이 호스트가 다른 서비스 이름으로 지표를 위조하지 못한다.
  statement {
    sid       = "PutHostMetrics"
    actions   = ["cloudwatch:PutMetricData"]
    resources = ["*"]

    condition {
      test     = "StringEquals"
      variable = "cloudwatch:namespace"
      values   = [var.metric_namespace]
    }
  }

  # 컨테이너 로그를 자기 로그 그룹에 쓴다 (KAN-203). 쓰기 전용이다 - 그룹 생성(logs:CreateLogGroup)도
  # 되읽기(logs:GetLogEvents)도 없다. 그룹은 위에서 Terraform이 만들고, 호스트에서 읽는 일은 도커의
  # 이중 로깅 덕에 `docker logs`가 그대로 한다. 대상도 이 그룹의 스트림뿐이라(:* 접미사) backend 로그
  # 그룹에는 쓰지 못한다.
  statement {
    sid = "WriteContainerLogs"
    actions = [
      "logs:CreateLogStream",
      "logs:PutLogEvents",
    ]
    resources = ["${aws_cloudwatch_log_group.ai.arn}:*"]
  }

  # 부팅 자산(compose 파일과 스크립트 3개)을 내려받는다 (KAN-38). 버킷 전체가 아니라 ai-host/ 접두사만이고
  # 읽기 전용이다 - 이 호스트가 뚫려도 자기 부팅 파일을 바꿔치기하지 못한다.
  statement {
    sid       = "ReadBootAssets"
    actions   = ["s3:GetObject"]
    resources = ["${aws_s3_bucket.boot.arn}/ai-host/*"]
  }

  # backend가 부르는 이름을 자기 사설 IP로 바꾼다 (KAN-381, ai-health-metric.sh). 이 영역의 그 이름 하나, A 타입, UPSERT만이다 -
  # 호스트가 뚫려도 다른 이름을 만들거나 지우지 못한다. 조건 키의 이름은 소문자이고 끝의 점이 없어야 한다 (Route 53 문서
  # "Using IAM policy conditions for fine-grained access control"). 호스트는 레코드를 읽지 않는다 - 쓰기만 한다.
  statement {
    sid       = "RegisterAiRecord"
    actions   = ["route53:ChangeResourceRecordSets"]
    resources = ["arn:aws:route53:::hostedzone/${var.private_zone_id}"]

    condition {
      test     = "ForAllValues:StringEquals"
      variable = "route53:ChangeResourceRecordSetsNormalizedRecordNames"
      values   = [lower(var.dns_name)]
    }

    condition {
      test     = "ForAllValues:StringEquals"
      variable = "route53:ChangeResourceRecordSetsRecordTypes"
      values   = ["A"]
    }

    condition {
      test     = "ForAllValues:StringEquals"
      variable = "route53:ChangeResourceRecordSetsActions"
      values   = ["UPSERT"]
    }
  }

  # 자기 ASG에 준비 완료(시작 수명 주기 훅)와 고장(SetInstanceHealth)을 알린다 (KAN-381). 대상 그룹 상태 검사가 하던 두 가지 -
  # instance refresh가 새 인스턴스의 준비를 기다리는 일과 EC2는 살아 있는데 AI가 응답하지 않는 인스턴스의 교체 - 를 이 둘이
  # 대신한다. 그룹 ARN의 UUID 자리는 *다 - 같은 이름으로 다시 만든 그룹에도 맞는다 (Auto Scaling IAM 문서의 그룹 ARN 예).
  statement {
    sid = "ReportToOwnAsg"
    actions = [
      "autoscaling:CompleteLifecycleAction",
      "autoscaling:SetInstanceHealth",
    ]
    resources = ["arn:aws:autoscaling:${data.aws_region.current.region}:${data.aws_caller_identity.current.account_id}:autoScalingGroup:*:autoScalingGroupName/${local.name}"]
  }

  # 자기 ASG의 인스턴스 상태를 읽는다 (KAN-381, ai-health-metric.sh). 이름을 쓰거나 되찾기 전에 다른 인스턴스가 살아 있는지 본다 -
  # refresh 워밍업 중에는 두 인스턴스가 함께 살아 있고, 그때 옛 인스턴스가 이름을 도로 가져가면 안 된다. DescribeAutoScalingGroups는
  # 리소스 수준 제한을 지원하지 않는 읽기 API라 리소스가 *다.
  statement {
    sid       = "ReadOwnAsgState"
    actions   = ["autoscaling:DescribeAutoScalingGroups"]
    resources = ["*"]
  }
}

# 정책 이름은 교체 강제 속성이라 바꾸지 않는다 - 바꾸면 삭제 후 생성 사이에 인스턴스가 SSM 권한을 잃는다.
resource "aws_iam_role_policy" "host" {
  name   = "ai-host-access"
  role   = aws_iam_role.this.id
  policy = data.aws_iam_policy_document.host.json
}

resource "aws_iam_instance_profile" "this" {
  name = "${local.name}-ec2"
  role = aws_iam_role.this.name
}

# ---- 부팅 자산 S3 버킷 (KAN-38) ----

# compose 파일과 스크립트 3개를 user_data에 gzip + base64로 박던 방식(KAN-129 리뷰)은 EC2 raw 16KB 상한의
# 75%를 먹었다. KAN-38이 health 스크립트를 늘리면서 상한을 넘어 plan이 precondition에서 멈췄고, 그 자리에서
# error_message가 제시하던 두 갈래("주석을 줄이거나 S3 배치로 옮기세요") 중 뒤를 골랐다 - 주석을 깎는 쪽은
# 결정 근거를 태우면서 KAN-36 B단계(compose 확장)에 다시 걸린다. 옮긴 뒤 user_data는 약 29%만 쓴다.
resource "aws_s3_bucket" "boot" {
  # S3 버킷 이름은 전역 유일이라 계정 ID를 붙인다 (edge 모듈 web 버킷과 같은 규약).
  bucket = "${local.name}-boot-${data.aws_caller_identity.current.account_id}"

  # teardown 시 객체가 남아 있어도 버킷을 지울 수 있게 한다. 내용물은 이 모듈이 다시 올리는 산출물이다.
  force_destroy = true
}

resource "aws_s3_bucket_public_access_block" "boot" {
  bucket = aws_s3_bucket.boot.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# TLS가 아닌 요청 거부 (KAN-245, 보안 검토 #11). 호스트는 부팅 때 aws s3 cp(HTTPS)로 받으므로 영향이 없다.
data "aws_iam_policy_document" "boot_bucket" {
  statement {
    sid     = "DenyInsecureTransport"
    effect  = "Deny"
    actions = ["s3:*"]
    resources = [
      aws_s3_bucket.boot.arn,
      "${aws_s3_bucket.boot.arn}/*",
    ]

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }
}

resource "aws_s3_bucket_policy" "boot" {
  bucket = aws_s3_bucket.boot.id
  policy = data.aws_iam_policy_document.boot_bucket.json

  # 같은 버킷의 퍼블릭 액세스 차단과 정책을 동시에 바꾸면 S3가 OperationAborted로 거절할 수 있어 순서를
  # 고정한다 (tfstate 버킷과 같은 이유). Deny뿐이라 퍼블릭 정책으로 판정되지 않는다.
  depends_on = [aws_s3_bucket_public_access_block.boot]
}

locals {
  # 키는 모듈 안 파일 이름이고 그대로 ai-host/ 아래의 오브젝트 키가 된다. 호스트에 놓이는 경로는
  # user_data의 fetch 호출이 정한다 - compose만 이름이 docker-compose.yml로 바뀐다.
  boot_assets = toset([
    "docker-compose.ai.yml",
    "accentury-up.sh",
    "ai-egress-guard.sh",
    "ai-health-metric.sh",
  ])

  # 네 파일 내용의 지문. user_data에 주석으로 실려서, 파일이 바뀌면 user_data가 바뀌고 시작 템플릿 새 버전과
  # instance refresh가 돈다. 이 값이 없으면 S3만 갱신되고 도는 인스턴스는 옛 스크립트를 계속 쓴다 - 파일을
  # 박아 넣던 시절에는 내용이 곧 user_data라 공짜로 성립하던 성질이다.
  boot_assets_hash = md5(join("", [for f in sort(tolist(local.boot_assets)) : filemd5("${path.module}/${f}")]))
}

resource "aws_s3_object" "boot" {
  for_each = local.boot_assets

  bucket = aws_s3_bucket.boot.id
  key    = "ai-host/${each.value}"
  source = "${path.module}/${each.value}"

  # 내용이 바뀌면 오브젝트를 다시 올린다 - source만으로는 Terraform이 변경을 못 본다.
  etag = filemd5("${path.module}/${each.value}")
}

# ---- user_data ----

locals {
  user_data = templatefile("${path.module}/user_data.sh.tftpl", {
    compose_version  = var.compose_version
    env              = var.env
    ssm_prefix       = var.ssm_prefix
    ecr_registry     = local.ecr_registry
    region           = data.aws_region.current.region
    metric_namespace = var.metric_namespace
    # 컨테이너 로깅 드라이버가 쓰는 그룹 (KAN-203). 리소스를 참조하므로 그룹이 인스턴스보다 먼저 생긴다.
    ai_log_group = aws_cloudwatch_log_group.ai.name
    vpc_cidr     = var.vpc_cidr
    # 부팅 자산은 S3에서 받는다 (KAN-38). 해시는 파일 변경을 instance refresh로 잇는 고리다.
    boot_bucket      = aws_s3_bucket.boot.id
    boot_assets_hash = local.boot_assets_hash
    # health 타이머가 레코드를 쓰고 자기 ASG에 알릴 때 쓰는 이름들 (KAN-381). 위 IAM 문장이 같은 값으로 묶여 있다.
    asg_name         = local.name
    launch_hook_name = local.launch_hook_name
    private_zone_id  = var.private_zone_id
    ai_dns_name      = lower(var.dns_name)
  })

  # 첫 부팅의 accentury-up.sh가 SSM을 읽을 때 config 모듈의 파라미터가 이미 있어야 한다 (KAN-129).
  # "반드시 있어야 하는 이름" 하나를 본다 - 접두사 일치까지 함께 검사되는 셈이다.
  required_parameter = "${var.ssm_prefix}/ai/ACCENTURY_AI_INTERNAL_TOKEN"

  # EC2 user_data 상한은 raw 16KB다. Terraform length()는 글자 수라 한글 주석의 바이트를 못 세므로
  # base64 길이로 환산한다. 실모델 전환(B단계)에서 compose가 자라면 여기서 plan이 먼저 멈춘다.
  user_data_bytes     = floor(length(base64encode(local.user_data)) * 3 / 4)
  user_data_max_bytes = 16384
}

# ---- backend가 부르는 이름 (KAN-36, KAN-201, KAN-381) ----

# KAN-201부터 이 모듈이 내부 ALB의 alias로 만들던 레코드다. KAN-381에서 ALB를 걷어 내며 인스턴스가 자기 사설 IP로
# UPSERT하는 일반 A 레코드로 돌아갔다 (ai-health-metric.sh). Terraform이 계속 소유하면 plan마다 인스턴스가 쓴 값을
# alias로 되돌리려 하므로 state에서만 뺀다 - 레코드 자체는 지우지 않는다(destroy = false). 철거 때는 영역(network 모듈)의
# force_destroy가 함께 지운다. UPSERT 한 번으로 alias가 일반 A로 바뀌고 반대로도 되는 것은 2026-12-16 시험 영역에서
# 확인했다 - ALB를 다시 둘 때 되돌리기도 UPSERT 한 번이다.
removed {
  from = aws_route53_record.ai

  lifecycle {
    destroy = false
  }
}

# ---- 시작 템플릿 + ASG(1대 고정, KAN-381) ----

# 인스턴스 자체가 아니라 ASG가 소유한다 (KAN-36). 호스트가 Unhealthy를 알리면 자동 교체되고(KAN-381), user_data(compose,
# 스크립트)나 AMI(var.ami_id)가 바뀌면 새 템플릿 버전으로 instance refresh가 돈다. 교체는 새 인스턴스를 먼저
# 띄우고 옛 인스턴스를 나중에 종료하는 순서라 1대일 때도 분석이 끊기지 않는다 (KAN-246, 아래 instance_refresh와 시작 수명 주기 훅).
resource "aws_launch_template" "ai" {
  # 오브젝트가 먼저 올라가 있어야 첫 부팅의 fetch가 성공한다. 버킷 자체는 IAM 정책을 통해 이미 엮여 있지만
  # 오브젝트는 참조가 없어 순서가 보장되지 않는다 (KAN-129의 SSM 파라미터 선행과 같은 성격).
  depends_on = [aws_s3_object.boot]

  name_prefix = "${local.name}-"
  # AMI는 tfvars에 명시한다 (KAN-246). SSM의 "최신 AMI" 파라미터를 직접 읽으면 값이 시간에 따라 바뀌어
  # 손대지 않은 plan에 교체가 끼어든다. 그걸 막으려고 ignore_changes로 묶어 뒀더니(KAN-36) 이번에는 최초
  # 생성 시점의 AMI에 영구히 고정돼 OS 보안 업데이트가 들어오지 않았다. 갱신 절차는 docs/ops/ai-host.md "AMI 갱신과 무중단 교체 (KAN-246)".
  image_id      = var.ami_id
  instance_type = var.instance_type

  iam_instance_profile {
    name = aws_iam_instance_profile.this.name
  }

  # 퍼블릭 서브넷의 map_public_ip_on_launch가 퍼블릭 IP를 준다 (ECR pull, SSM, Route 53, Auto Scaling API). 외부 미노출은
  # 서브넷이 아니라 ai-sg(backend-sg만 8000, KAN-381)로 성립한다.
  vpc_security_group_ids = [var.security_group_id]

  user_data = base64encode(local.user_data)
  # 템플릿을 고치면 새 버전이 기본이 된다 - ASG가 그 번호(latest_version)를 참조해 instance refresh가 돈다.
  update_default_version = true

  block_device_mappings {
    device_name = "/dev/xvda" # AL2023 루트 디바이스

    ebs {
      volume_size           = var.root_volume_size
      volume_type           = "gp3"
      encrypted             = true
      delete_on_termination = true
    }
  }

  metadata_options {
    http_tokens = "required" # IMDSv2 강제
    # 컨테이너가 IMDS에 닿지 못하게 한다 (KAN-36). 호스트의 aws CLI(SSM, ECR 로그인, Route 53, CloudWatch)는
    # 1로도 되고, ai 컨테이너는 인스턴스 자격 증명이 필요 없다 - 신뢰하지 않는 오디오를 받는 컨테이너에
    # Route 53 변경 권한이 흘러가면 안 된다. 인터넷 차단은 호스트 iptables가 한다 (ai-egress-guard.sh).
    http_put_response_hop_limit = 1
  }

  tag_specifications {
    resource_type = "instance"
    # 프로바이더 default_tags는 ASG가 띄우는 인스턴스에 전파되지 않으므로 여기 다시 적는다 (KAN-35 비용 태그).
    tags = {
      Name       = local.name
      env        = var.env
      project    = "accentury"
      managed-by = "terraform"
    }
  }

  tag_specifications {
    resource_type = "volume"
    tags = {
      Name       = local.name
      env        = var.env
      project    = "accentury"
      managed-by = "terraform"
    }
  }

  lifecycle {
    precondition {
      condition     = contains(var.config_parameter_names, local.required_parameter)
      error_message = "config 모듈의 SSM 파라미터 ${local.required_parameter}가 config_parameter_names에 있어야 합니다 (KAN-36)."
    }

    precondition {
      condition     = local.user_data_bytes <= local.user_data_max_bytes
      error_message = "ai 호스트 user_data가 EC2 상한 ${local.user_data_max_bytes} 바이트를 넘습니다 (약 ${local.user_data_bytes} 바이트). compose와 스크립트는 이미 부팅 자산 버킷에 있으므로(KAN-38), 남은 것은 user_data.sh.tftpl 본문입니다 - 주석을 main.tf나 docs/ops/ai-host.md로 옮기거나 systemd 유닛 정의도 부팅 자산으로 내리세요."
    }
  }

  tags = { Name = local.name }
}

resource "aws_autoscaling_group" "ai" {
  name = local.name

  # 1대 고정이다 (KAN-381, 2026-12-08 결정). 오토스케일링 정책이 없어 희망 대수를 움직이는 것이 없고, ASG는 죽은 인스턴스를
  # 다시 띄우는 용도다. 2대가 함께 InService가 되면 레코드를 서로 덮어써 마지막에 준비된 1대만 호출을 받는다 - 대수를
  # 늘리려면 앞단에 다시 로드 밸런서를 둬야 한다. instance refresh 동안 잠시 2대가 되는 것은 아래 instance_refresh가 연다.
  # 대가는 저녁 피크에 AI가 늘어나지 않는 것이다 (2026-11-17 밤 결과 대기 P95 135초, KAN-363).
  min_size            = 1
  max_size            = 1
  desired_capacity    = 1
  vpc_zone_identifier = var.subnet_ids

  # 대상 그룹을 붙이지 않는다 (KAN-381). 인자를 지우기만 하면 프로바이더가 이미 붙은 대상 그룹을 그대로 두므로 빈 목록을
  # 적는다 (aws provider 문서: "To remove all target group attachments an empty list should be specified").
  target_group_arns = []

  # EC2 상태 검사만 본다 (KAN-381). EC2는 살아 있는데 AI가 응답하지 않는 인스턴스는 호스트의 health 타이머가 SetInstanceHealth로
  # Unhealthy를 알려 교체된다 (ai-health-metric.sh, ai-unhealthy 경보와 같은 3회). 시작 수명 주기 훅이 있으면 유예는 InService부터
  # 센다 (AWS 문서) - 새 인스턴스는 준비된 뒤에야 InService가 되므로, 첫 부팅 전체(docker 설치 + 이미지 pull + 모델 적재)를 덮던
  # 예전 값 900초가 필요 없다 (variables.tf).
  health_check_type         = "EC2"
  health_check_grace_period = var.health_check_grace_period

  # 첫 apply에서 인스턴스 프로파일이 IAM에 전파되기 전에 ASG가 시작을 시도하면 "Authentication Failure"로
  # 한 번 실패하고, ASG는 몇 십 초 뒤 스스로 다시 띄운다 (2026-09-01 staging 실측). 이 값이 false(기본)면
  # Terraform이 그 실패 활동을 보고 곧바로 apply를 실패시키고 리소스를 tainted로 남긴다 - 다음 apply가
  # 멀쩡한 인스턴스를 지우고 다시 만든다. true면 재시도가 성공해 capacity가 찰 때까지 기다린다.
  ignore_failed_scaling_activities = true

  # 버전을 숫자로 참조한다 - "$Latest" 문자열이면 템플릿이 바뀌어도 이 블록이 그대로라 instance refresh가
  # 시작되지 않고, 새 user_data는 다음 우연한 교체 때까지 반영되지 않는다 (Codex P2).
  launch_template {
    id      = aws_launch_template.ai.id
    version = aws_launch_template.ai.latest_version
  }

  # 템플릿이 바뀌면 인스턴스를 갈아 끼운다. 먼저 띄우고 나중에 종료한다 (KAN-246) - 최소 100%라 지금 대수가 줄지 않고,
  # 최대 200%라 그 위로 새 인스턴스를 얹을 수 있다. 예전 값 50%는 1대일 때 내림으로 0대 유지라 교체 동안 분석이 끊겼다.
  #
  # 새 인스턴스는 시작 수명 주기 훅을 완료해야 InService가 되고(그때 레코드는 이미 새 IP다, 아래 훅), refresh는 그 뒤 워밍업
  # 120초를 더 기다렸다가 옛 인스턴스를 종료한다 (AWS 문서: refresh는 훅 완료를 기다리고 워밍업은 InService부터 센다). 워밍업은
  # backend의 DNS 캐시(JDK 기본 30초)가 새 IP를 읽고, 옛 인스턴스에서 진행 중인 추론(상한 75초)이 끝날 시간이다. 그래도 남은
  # 요청은 compose의 stop_grace_period(90초)가 마저 끝낸다 - ALB 시절 deregistration_delay의 자리다.
  #
  # max_size가 1이어도 최대 200%면 교체 동안 2대가 될 수 있다 (AWS Compute 블로그 2023-11-15, instance maintenance policy 소개).
  # 그렇지 않더라도 최소 100%라 옛 인스턴스를 먼저 끄지 않고 refresh가 실패로 끝난다 - 그때는 max_size만 2로 올린다.
  instance_refresh {
    strategy = "Rolling"

    preferences {
      min_healthy_percentage = 100
      max_healthy_percentage = 200
      instance_warmup        = 120
    }
  }

  # 배포 파이프라인의 Run Command 대상(tag:Name)과 deploy 모듈의 조건이 이 태그를 본다.
  tag {
    key                 = "Name"
    value               = local.name
    propagate_at_launch = true
  }
}

# ---- 시작 수명 주기 훅 (KAN-381) ----

# 새 인스턴스는 여기서 Pending:Wait로 멈춰 있다가, health 타이머가 health 200을 보고 레코드를 자기 IP로 바꾼 뒤 CONTINUE로
# 완료해야 InService가 된다 (ai-health-metric.sh). ALB 시절에는 대상 그룹 상태 검사가 "준비됨"을 판정했다. EC2 상태 검사만
# 있으면 모델을 올리는 중인 인스턴스도 준비된 것으로 보여, instance refresh가 새 AI가 일하기 전에 옛 인스턴스를 종료한다.
#
# 제한 시간 안에 완료하지 못하면 ABANDON - 그 새 인스턴스만 버리고 다시 띄운다. refresh 중이면 옛 인스턴스가 그대로 호출을 받고,
# 1시간 안에 성공하지 못하면 refresh가 실패로 끝난다 (AWS 문서). 레코드는 완료 전에 바뀌므로, UPSERT가 성공했는데 완료 호출만
# 실패한 드문 경우에는 버려지는 인스턴스로 이름이 넘어가 있다 - 타이머가 매 회차 완료를 다시 시도해 그 창을 줄인다.
#
# ASG 안의 initial_lifecycle_hook이 아니라 별도 리소스인 이유: 그 블록은 ASG를 새로 만들 때만 적용된다 (aws provider 문서). 그래서
# ASG를 처음 만드는 apply(철거 뒤 재구축)에서는 첫 인스턴스가 훅 없이 InService가 되고, 타이머의 완료 호출은 "진행 중인 수명 주기
# 작업 없음"으로 실패한다 - 타이머는 그 실패를 무시하고 레코드만 쓴다.
resource "aws_autoscaling_lifecycle_hook" "launch_ready" {
  name                   = local.launch_hook_name
  autoscaling_group_name = aws_autoscaling_group.ai.name
  lifecycle_transition   = "autoscaling:EC2_INSTANCE_LAUNCHING"
  heartbeat_timeout      = var.launch_ready_timeout
  default_result         = "ABANDON"
}

# KAN-36 A단계에서는 이 리소스들이 role 변수로 갈리는 compute 모듈의 count 리소스였다. 살아 있는 state에서 주소만 옮긴다.
moved {
  from = aws_launch_template.ai[0]
  to   = aws_launch_template.ai
}

moved {
  from = aws_autoscaling_group.ai[0]
  to   = aws_autoscaling_group.ai
}
