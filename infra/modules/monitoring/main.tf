# 최소 알림: SNS 이메일 + CloudWatch 경보 (KAN-134), AI 호스트 경보 (KAN-36), Fargate 전환 재구성 (KAN-165).
#
# 목적은 하나다. prod를 무인으로 운영하니 서버가 죽은 것을 사용자보다 먼저 알아야 한다.
# KAN-38(전체 관측성: 지표 수집, 대시보드, correlation ID 규약)의 최소 선행분만 앞당긴
# 것이고, KAN-38 본체는 그대로 남는다. 지표를 새로 수집하지 않는다 - AI 호스트 지표 4종을 빼면
# 전부 AWS가 이미 내보내는 표준 지표다.
#
#   필수 (KAN-134 Requirements)
#     no-healthy-target 대상 그룹에 healthy 대상이 없다 = backend가 죽었거나 헬스체크 실패 (KAN-165에서 지표 교체)
#     alb-5xx           사용자가 본 5xx가 연속으로 임계치를 넘었다
#   선택 (KAN-134 "선택" 항목, 2026-08-28 두 환경 모두 포함으로 확정)
#     rds-free-storage  RDS 여유 스토리지 하한
#   backend Fargate 서비스 (KAN-165, EC2 크레딧 경보 ec2-cpu-surplus의 자리)
#     backend-cpu-high  서비스 CPU 평균이 지속적으로 높다 - 0.5 vCPU는 버스트가 없어 크기 상향 신호
#     backend-mem-high  서비스 메모리 평균이 높다 - JVM OOM(ExitOnOutOfMemoryError로 태스크 사망) 전 조기 신호
#   AI 전용 호스트 (KAN-36)
#     ai-unhealthy      AI 호스트의 health 프로브 실패 (호스트 타이머가 올리는 커스텀 지표)
#     ai-circuit-open   backend의 AI 회로가 열렸다 (backend가 Micrometer로 올리는 커스텀 지표)
#     ai-disk-high      AI 호스트 루트 볼륨 사용률 (B단계, 실모델 이미지 7GB x 2 공존 - 호스트 타이머 지표)
#     ai-mem-high       AI 호스트 메모리 사용률, 호스트 대비 (컨테이너 상한 3GiB 직전 신호 - 호스트 타이머 지표)
#
# 전부 ap-northeast-2다. WAF 로그 그룹(KAN-149)만 us-east-1인데 그것은 CLOUDFRONT 스코프
# 웹 ACL의 제약이고, 여기서 보는 ALB, RDS, ECS 지표는 리소스와 같은 서울 리전에 있다.

locals {
  name = "accentury-${var.env}"
}

# ---- 알림 채널 ----

# 토픽 정책을 따로 주지 않는다. 기본 정책이 "같은 계정(AWS:SourceOwner)"의 publish를
# 허용하고 CloudWatch 경보는 그 계정 안에서 publish하므로 그대로 동작한다.
#
# SSE(kms_master_key_id)도 켜지 않는다. AWS 관리형 키 alias/aws/sns는 키 정책에
# cloudwatch.amazonaws.com이 없어서, 켜면 경보가 조용히 publish에 실패한다(알림이 안 오는데
# 경보 상태는 ALARM으로 정상이라 원인 찾기가 오래 걸린다). 켜려면 고객 관리형 키를 만들어
# 그 서비스 주체에 Decrypt와 GenerateDataKey를 줘야 하는데, 이 토픽이 나르는 내용은
# "어느 경보가 어느 상태로 바뀌었다"뿐이라 그 비용과 복잡도를 쓸 이유가 없다.
resource "aws_sns_topic" "alerts" {
  name         = "${local.name}-alerts"
  display_name = "accentury ${var.env}"

  tags = { Name = "${local.name}-alerts" }
}

# 이메일 구독은 Terraform이 확인까지 해 줄 수 없다. apply 직후 상태는 PendingConfirmation이고
# 수신자가 AWS가 보낸 메일의 확인 링크를 눌러야 활성화된다. 누르기 전에는 경보가 울려도
# 메일이 오지 않으므로, 환경을 새로 지을 때마다 이 단계를 먼저 확인한다 (docs/ops/alarms.md '수신 주소와 구독 확인').
#
# destroy 시에도 미확인 구독은 AWS에서 지워지지 않고 state에서만 빠진다. 다만 토픽을 지우면
# 딸린 구독이 함께 사라지므로 실제로 잔존물이 남지는 않는다.
resource "aws_sns_topic_subscription" "email" {
  topic_arn = aws_sns_topic.alerts.arn
  protocol  = "email"
  endpoint  = var.alert_email
}

locals {
  # 복구도 알린다. 경보만 오고 해제가 안 오면 "아직 죽어 있는지"를 콘솔에서 확인해야 한다.
  alarm_actions = [aws_sns_topic.alerts.arn]
}

# ---- 필수 경보 1: healthy 대상 없음 (backend 다운) ----

# KAN-134의 unhealthy-hosts(UnHealthyHostCount >= 1)를 KAN-165에서 HealthyHostCount < 1로 바꿨다. EC2 대상은
# 컨테이너가 죽어도 인스턴스가 등록된 채 unhealthy로 남아 그 지표가 1이 됐지만, Fargate 태스크는 죽는 순간
# ECS가 대상 그룹에서 등록 해제해 UnHealthyHostCount가 0에 머문다 - 헬스체크만 실패하는 태스크도 ECS가
# 곧 교체해 unhealthy 구간이 1분 안팎이라 "2회 연속"에 못 미친다. 사용자 관점의 장애는 "받아 줄 healthy
# 대상이 없다"이고, 그것은 대상이 교체 중이든 등록 해제됐든 HealthyHostCount 0으로 나타난다. 오토스케일링
# (KAN-168) 뒤에는 "여럿 중 하나가 죽었다"는 이 경보에 안 잡히지만 그것은 부분 장애라 ECS가 알아서 교체한다.
#
# 1분 x 2회 + CloudWatch 평가 지연으로 약 3분 안에 메일이 나간다 (티켓 AC "수 분 내"). 태스크 교체(이미지
# pull + JVM 기동 + healthy)가 2분에서 3분이라 교체 한 번은 경보 직전에 끝나거나 한 번 울리고 OK가 따라온다.
#
# treat_missing_data = "breaching": 이 지표는 대상 그룹에 등록된 대상이 있는 한 계속 나온다. 데이터가
# 끊겼다는 것은 등록된 대상이 하나도 없거나(서비스가 태스크를 못 띄움) ALB나 대상 그룹 자체가 사라졌다는
# 뜻이라 그것도 장애로 센다. 대가로 스택을 새로 apply한 직후 첫 태스크가 뜨는 몇 분 동안 한 번 울린다.
resource "aws_cloudwatch_metric_alarm" "no_healthy_target" {
  alarm_name        = "${local.name}-no-healthy-target"
  alarm_description = "accentury ${var.env}: ALB 대상 그룹에 healthy 대상이 없습니다. backend ECS 서비스의 태스크와 배포 상태를 확인하세요. (KAN-134, KAN-165)"

  namespace   = "AWS/ApplicationELB"
  metric_name = "HealthyHostCount"
  dimensions = {
    TargetGroup  = var.target_group_arn_suffix
    LoadBalancer = var.alb_arn_suffix
  }

  statistic           = "Minimum"
  period              = 60
  evaluation_periods  = 2
  comparison_operator = "LessThanThreshold"
  threshold           = 1
  treat_missing_data  = "breaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-no-healthy-target" }
}

# ---- 필수 경보 2: ALB 5xx 급증 ----

# 두 지표를 더한다. 사용자가 받은 5xx 전부가 대상이기 때문이다.
#   HTTPCode_ELB_5XX_Count     ALB가 스스로 낸 502, 503, 504. 대상이 없거나 응답하지 않을 때.
#   HTTPCode_Target_5XX_Count  backend가 낸 500대. 코드 오류, DB 장애 등.
# 앞의 것만 보면 backend가 500을 쏟는 상황을 놓치고, 뒤의 것만 보면 backend가 아예 죽은
# 상황을 놓친다. 합계 하나로 보면 경보는 한 개로 유지되어 "이 티켓은 경보 2종만"이라는
# KAN-38 경계도 지켜진다.
#
# treat_missing_data = "notBreaching": 트래픽이 없으면 이 지표는 아예 나오지 않는다.
# 무인 프로토타입에서 새벽에 요청이 0인 것은 정상이고, 그때 5xx 경보를 울릴 이유가 없다.
# 서버가 죽은 것은 위의 no-healthy-target이 트래픽과 무관하게 잡는다.
resource "aws_cloudwatch_metric_alarm" "alb_5xx" {
  alarm_name        = "${local.name}-alb-5xx"
  alarm_description = "accentury ${var.env}: 5xx 응답이 ${var.alb_5xx_evaluation_periods}분 연속 분당 ${var.alb_5xx_threshold}건을 넘었습니다. ALB 자체 5xx와 backend 5xx의 합입니다. (KAN-134)"

  evaluation_periods  = var.alb_5xx_evaluation_periods
  comparison_operator = "GreaterThanThreshold"
  threshold           = var.alb_5xx_threshold
  treat_missing_data  = "notBreaching"

  metric_query {
    id          = "total_5xx"
    expression  = "SUM([elb_5xx, target_5xx])"
    label       = "5xx 합계 (ALB + backend)"
    return_data = true
  }

  metric_query {
    id = "elb_5xx"

    metric {
      namespace   = "AWS/ApplicationELB"
      metric_name = "HTTPCode_ELB_5XX_Count"
      dimensions  = { LoadBalancer = var.alb_arn_suffix }
      period      = 60
      stat        = "Sum"
    }
  }

  metric_query {
    id = "target_5xx"

    metric {
      namespace   = "AWS/ApplicationELB"
      metric_name = "HTTPCode_Target_5XX_Count"
      dimensions  = { LoadBalancer = var.alb_arn_suffix }
      period      = 60
      stat        = "Sum"
    }
  }

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-alb-5xx" }
}

# ---- 선택 경보: RDS 여유 스토리지 ----

# gp3 20GiB 고정에 자동 확장이 없다(KAN-122). 다 차면 인스턴스가 storage-full 상태로 멈추고
# 복구는 스토리지 증설뿐이라 미리 알아야 한다.
#
# treat_missing_data = "missing": staging RDS는 미사용 기간에 중지할 수 있다(KAN-122).
# 중지된 인스턴스는 지표를 내지 않는데 그것을 장애로 셀 이유가 없다.
resource "aws_cloudwatch_metric_alarm" "rds_free_storage" {
  alarm_name        = "${local.name}-rds-free-storage"
  alarm_description = "accentury ${var.env}: RDS 여유 스토리지가 ${floor(var.rds_free_storage_threshold_bytes / 1073741824)}GiB 아래로 떨어졌습니다. 스토리지가 다 차면 인스턴스가 멈춥니다. (KAN-134)"

  namespace   = "AWS/RDS"
  metric_name = "FreeStorageSpace"
  dimensions  = { DBInstanceIdentifier = var.db_instance_identifier }

  statistic           = "Minimum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "LessThanThreshold"
  threshold           = var.rds_free_storage_threshold_bytes
  treat_missing_data  = "missing"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-rds-free-storage" }
}

# ---- backend Fargate 서비스 경보 2종 (KAN-165) ----

# KAN-134의 ec2-cpu-surplus(t3.small 초과 CPU 크레딧)는 backend EC2와 함께 사라졌다. ai EC2(c7i.large)는
# 버스트 계열이 아니라 크레딧 지표 자체가 없어 옮길 곳이 없다. 그 자리에 ECS 서비스의 표준 지표 둘을 둔다 -
# 둘 다 Container Insights 없이 AWS/ECS 네임스페이스에 서비스 단위 평균으로 나온다.
#
# CPU: Fargate 0.5 vCPU는 버스트가 없다. t3.small은 순간 2 vCPU까지 끌어 썼지만 여기서는 항상 정확히 0.5라,
# 평균이 지속적으로 높으면 요청이 느려지고 있다는 뜻이자 크기(태스크 cpu) 상향 신호다. 오토스케일링(KAN-168)은
# CPU가 아니라 요청 수로 늘리므로 이 경보와 겹치지 않는다. 5분 연속을 요구해 기동 직후 JVM JIT 스파이크와
# 스모크 한 바퀴로는 서지 않는다.
#
# treat_missing_data = "notBreaching": 태스크가 하나도 없으면 지표가 끊기는데 그것은 no-healthy-target이 잡는다.
resource "aws_cloudwatch_metric_alarm" "backend_cpu_high" {
  alarm_name        = "${local.name}-backend-cpu-high"
  alarm_description = "accentury ${var.env}: backend 서비스 CPU 평균이 ${var.backend_cpu_evaluation_periods}분 연속 ${var.backend_cpu_threshold}%를 넘었습니다. Fargate 0.5 vCPU는 버스트가 없습니다 - 태스크 크기 상향 또는 오토스케일링(KAN-168)을 검토하세요. (KAN-165)"

  namespace   = "AWS/ECS"
  metric_name = "CPUUtilization"
  dimensions = {
    ClusterName = var.ecs_cluster_name
    ServiceName = var.ecs_service_name
  }

  statistic           = "Average"
  period              = 60
  evaluation_periods  = var.backend_cpu_evaluation_periods
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = var.backend_cpu_threshold
  treat_missing_data  = "notBreaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-backend-cpu-high" }
}

# 메모리: JVM 힙은 태스크 2 GB의 75%(1.5 GB)이고 힙이 마르면 ExitOnOutOfMemoryError로 즉시 죽어 ECS가 태스크를
# 교체한다 (backend/Dockerfile). 그 사망은 no-healthy-target으로 사후에 알지만, 이 경보는 그 전에 "차오르고
# 있다"를 알린다 - 메모리 누수와 크기 부족을 재기동 반복 전에 잡는다. 3분 연속이면 GC 뒤에도 안 내려가는 상태다.
resource "aws_cloudwatch_metric_alarm" "backend_memory_high" {
  alarm_name        = "${local.name}-backend-mem-high"
  alarm_description = "accentury ${var.env}: backend 서비스 메모리 평균이 ${var.backend_memory_evaluation_periods}분 연속 ${var.backend_memory_threshold}%를 넘었습니다. 힙이 마르면 태스크가 죽고 교체됩니다 - 누수 또는 태스크 메모리 상향을 검토하세요. (KAN-165)"

  namespace   = "AWS/ECS"
  metric_name = "MemoryUtilization"
  dimensions = {
    ClusterName = var.ecs_cluster_name
    ServiceName = var.ecs_service_name
  }

  statistic           = "Average"
  period              = 60
  evaluation_periods  = var.backend_memory_evaluation_periods
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = var.backend_memory_threshold
  treat_missing_data  = "notBreaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-backend-mem-high" }
}

# ---- AI 호스트 경보 0: 대상 그룹에 healthy 대상 없음 (KAN-201) ----

# AI 호스트가 내부 ALB 뒤로 가면서(KAN-201) backend의 관점과 같은 신호가 생겼다 - "받아 줄 healthy AI가
# 없다". 대상 그룹 상태 검사는 준비 상태 게이트(/internal/v0/health, 워밍업 전 503)를 보므로 모델이 적재된
# 대상만 센다. 아래 ai-unhealthy(호스트 타이머 지표)보다 이쪽이 정본이다 - 같은 조건을 ALB가 직접 판정한다.
# 오토스케일링으로 늘어난 대상 중 하나가 죽은 것은 여기 안 잡히지만 ASG가 교체한다 (no-healthy-target과 같다).
#
# treat_missing_data = "breaching": 등록된 대상이 하나도 없으면 지표가 끊기는데 그것도 장애다 (ASG가 인스턴스를
# 못 띄움). 대가로 apply 직후와 1대 교체 직후 몇 분은 한 번 운다 - OK 알림이 따라온다.
resource "aws_cloudwatch_metric_alarm" "ai_no_healthy_host" {
  alarm_name        = "${local.name}-ai-alb-no-healthy-host"
  alarm_description = "accentury ${var.env}: AI 대상 그룹에 healthy 대상이 없습니다. ai 컨테이너 준비 상태(STARTING), ASG 인스턴스, 인스턴스 교체 진행을 확인하세요. (KAN-201)"

  namespace   = "AWS/ApplicationELB"
  metric_name = "HealthyHostCount"
  dimensions = {
    TargetGroup  = var.ai_target_group_arn_suffix
    LoadBalancer = var.ai_alb_arn_suffix
  }

  statistic           = "Minimum"
  period              = 60
  evaluation_periods  = var.ai_unhealthy_evaluation_periods
  comparison_operator = "LessThanThreshold"
  threshold           = 1
  treat_missing_data  = "breaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-ai-alb-no-healthy-host" }
}

# ---- AI 호스트 경보 1: health 프로브 실패 (KAN-36) ----

# 호스트의 systemd 타이머(ai-host 모듈 ai-health-metric.sh)가 1분마다 /internal/v0/health를 찔러
# Healthy 0|1을 올린다 (네임스페이스 accentury/ai, 차원 env). 워밍업 중(503 STARTING)도 0이다.
# 내부 ALB(KAN-201) 이후 정본은 위 ai-alb-no-healthy-host이고, 이 경보는 ALB나 대상 그룹 자체가
# 사라진 경우까지 덮는 이중 안전망이다.
#
# 통계는 Maximum이다 (KAN-201) - 인스턴스가 여럿이면 전부 같은 차원(env)으로 올라와 한 지표로 섞인다.
# Minimum이면 오토스케일링으로 새로 뜬 인스턴스가 워밍업 동안 올리는 0이 3분 연속 잡혀 확대할 때마다
# 운다. Maximum < 1은 "어느 인스턴스도 healthy가 아니다"라 KAN-36의 1대 시절과 같은 뜻이다.
#
# treat_missing_data = "breaching": 지표가 끊겼다는 것은 타이머가 도는 호스트 자체가 없거나
# (ASG 교체 중, 스택 철거) 지표를 못 올리는 상태라 그것도 장애로 센다. 대가로 apply 직후와
# 인스턴스 교체 직후 몇 분은 한 번 운다 - no-healthy-target과 같은 성격이고 OK 알림이 따라온다.
# 3회 연속을 요구해 reload 한 번(컨테이너 재생성 수십 초)으로는 서지 않는다.
resource "aws_cloudwatch_metric_alarm" "ai_unhealthy" {
  alarm_name        = "${local.name}-ai-unhealthy"
  alarm_description = "accentury ${var.env}: AI 호스트의 health 프로브가 ${var.ai_unhealthy_evaluation_periods}분 연속 실패했습니다. ai 컨테이너, ASG 인스턴스, 준비 상태(STARTING)를 확인하세요. (KAN-36)"

  namespace   = var.ai_metric_namespace
  metric_name = "Healthy"
  dimensions  = { env = var.env }

  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = var.ai_unhealthy_evaluation_periods
  comparison_operator = "LessThanThreshold"
  threshold           = 1
  treat_missing_data  = "breaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-ai-unhealthy" }
}

# ---- AI 호스트 경보 2: backend의 AI 회로 열림 (KAN-36) ----

# backend가 Micrometer CloudWatch 레지스트리로 회로 상태 게이지(accentury.ai.circuit.state,
# 0 닫힘 / 1 반열림 / 2 열림)를 1분마다 올린다 (AnalysisDispatchConfig, application-deploy.yml).
# 레지스트리는 게이지 이름에 .value를 붙여 내보낸다. 회로가 열리면 업로드가 전부 503이므로
# ai-unhealthy보다 사용자에게 가까운 신호다 - AI가 떠 있어도 추론만 죽은 장애(계약 위반,
# 타임아웃 연속)는 이 경보만 잡는다. 태스크가 여럿이면(KAN-168) 회로는 태스크별이라 이 지표는
# 그중 최대값이다 - 하나라도 열리면 경보다.
#
# 임계값은 2(열림)다. 반열림(1)은 health가 UP이라 "다음 업로드 1건으로 시험한다"는 대기 상태이고,
# 트래픽이 없으면 시험이 없어 밤새 1에 머문다 - 1 이상으로 걸면 잠깐 죽었다 복구된 AI가 아침까지
# ALARM으로 남는다 (리뷰 P2). 사용자 요청이 503으로 끊기는 것은 열림(2)뿐이고, 추론이 죽은 채
# 시험이 반복 실패하는 장애는 쿨다운(최대 80초)마다 2로 돌아와 1분 최대값이 2를 유지한다.
#
# treat_missing_data = "notBreaching": backend가 죽으면 지표가 끊기는데 그것은 no-healthy-target이
# 잡는다. 2회 연속을 요구해 반열림 시험 실패로 잠깐 다시 열린 1분으로는 서지 않는다.
resource "aws_cloudwatch_metric_alarm" "ai_circuit_open" {
  alarm_name        = "${local.name}-ai-circuit-open"
  alarm_description = "accentury ${var.env}: backend의 AI 회로가 열려 있습니다(상태 2). 업로드가 503으로 끊기는 중입니다. AI 호스트 상태와 backend 로그(AI 회로 열림 사유)를 확인하세요. (KAN-36)"

  namespace   = var.backend_metric_namespace
  metric_name = "accentury.ai.circuit.state.value"
  dimensions  = { env = var.env }

  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = 2
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = 2
  treat_missing_data  = "notBreaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-ai-circuit-open" }
}

# ---- AI 호스트 경보 3, 4: 루트 디스크와 호스트 메모리 사용률 (KAN-36 B단계, 2026-09-10) ----

# 실모델 전환으로 이 호스트의 두 자원이 빠듯해졌다. ai 이미지가 7GB라 reload 중 SHA 태그 2개와 pull 임시
# 공간이 함께 루트 볼륨(40GiB)에 놓이고, 컨테이너 RSS 최대 6.2GB(KAN-57 bf16)가 8GB 인스턴스에 올라간다.
# 디스크가 차면 이미지 pull과 임시 오디오 쓰기가 실패하고(배포 롤백, 분석 실패), 메모리가 차면 OOM으로
# 워커가 죽어 재적재 31초가 반복된다 - 둘 다 health는 UP인 채 조용히 나빠지는 종류라 ai-unhealthy가
# 못 잡는다. 지표는 health 타이머(ai-host 모듈 ai-health-metric.sh)가 같은 네임스페이스로 1분마다
# 올린다 - CloudWatch agent를 깔지 않고 이미 있는 경로 하나를 쓴다.
#
# 디스크 임계 80%: 정상 reload의 순간 최대치(OS 2.5 + 이미지 7 x 2 + pull 임시 4 = 약 21GB)가 40GiB의
# 약 51%라 정상 경로는 닿지 않고, 로그 사본이나 임시파일이 새는 상태에는 pull 실패(100%) 전에 걸린다.
# 3회 연속을 요구하는 것은 reload 중 두 이미지가 공존하는 1~2분을 넘기기 위해서다.
#
# treat_missing_data = "notBreaching": 타이머가 값을 못 읽으면 올리지 않고(0은 "여유 있다"라서 덮지
# 않는다), 호스트 자체가 없는 것은 ai-unhealthy(breaching)가 잡는다 - 같은 사건에 메일을 셋 보내지 않는다.
resource "aws_cloudwatch_metric_alarm" "ai_disk_high" {
  alarm_name        = "${local.name}-ai-disk-high"
  alarm_description = "accentury ${var.env}: AI 호스트의 루트 볼륨 사용률이 ${var.ai_disk_evaluation_periods}분 연속 ${var.ai_disk_threshold}%를 넘었습니다. 다음 배포의 이미지 pull이 실패할 수 있습니다. docker system df와 /var/lib/docker/containers의 로그 사본, 임시 오디오 디렉터리를 확인하세요. (KAN-36)"

  namespace   = var.ai_metric_namespace
  metric_name = "RootDiskUsedPercent"
  dimensions  = { env = var.env }

  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = var.ai_disk_evaluation_periods
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = var.ai_disk_threshold
  treat_missing_data  = "notBreaching"

  # 이메일에 더해 슬랙 #infra-alerts로도 보낸다 (KAN-273) - 이것과 result-wait-high(KAN-284) 말고는 이메일만이다.
  alarm_actions = concat(local.alarm_actions, var.slack_alarm_topic_arns)
  ok_actions    = concat(local.alarm_actions, var.slack_alarm_topic_arns)

  tags = { Name = "${local.name}-ai-disk-high" }
}

# 메모리 임계 82%는 <b>호스트 대비</b>다 (컨테이너 mem_limit 대비가 아니다 - 티켓 결정). 지키려는 것이
# "호스트 OOM 킬러가 SSM 에이전트나 docker를 고르는" 상황이라 기준도 호스트 메모리다. c7i.large(KAN-370)에서
# 호스트 몫은 약 0.35GB라 82%(호스트 3.73GiB 중 약 3.06GiB)는 컨테이너가 약 2.7GiB일 때 울린다. 컨테이너 상한
# 3GiB까지 약 0.3GiB가 남고, KAN-364 실측 최대(프로세스 RSS 합 2.62GiB, 호스트의 약 79%)보다는 위라 정상 부하로는
# 울지 않는다. 85%였을 때는 상한까지 약 0.18GiB뿐이라 낮췄다 (PR #90 리뷰). 값은 (total - available) / total 이라
# page cache는 사용으로 세지 않는다. 추론 1건이 도는 동안 잠깐 오르는 것은 정상이므로 1분 최대값 2회 연속을
# 요구한다. 그래서 1분 안에 상한까지 치솟는 급증은 경보 없이 컨테이너 OOM으로 끝날 수 있다 - 그때는 워커
# 재적재(31초)와 요청 재시도로 회복하고, 호스트는 mem_limit이 지킨다. KAN-364 c7i.large 실측 110건 뒤 사용률은
# 약 73%(MemAvailable 1.02GiB)였다.
resource "aws_cloudwatch_metric_alarm" "ai_memory_high" {
  alarm_name        = "${local.name}-ai-mem-high"
  alarm_description = "accentury ${var.env}: AI 호스트의 메모리 사용률(호스트 대비)이 ${var.ai_memory_evaluation_periods}분 연속 ${var.ai_memory_threshold}%를 넘었습니다. 컨테이너 상한(3GiB) 직전입니다 - OOM으로 워커가 죽어 재적재가 반복되는지(ai 로그 그룹), RSS가 KAN-364 실측(2.62GiB)을 넘었는지 확인하세요. (KAN-36, KAN-370)"

  namespace   = var.ai_metric_namespace
  metric_name = "MemoryUsedPercent"
  dimensions  = { env = var.env }

  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = var.ai_memory_evaluation_periods
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = var.ai_memory_threshold
  treat_missing_data  = "notBreaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-ai-mem-high" }
}

# ---- KAN-38 경보 3종: 관측성 지표가 실제로 사람을 부르는 자리 ----
#
# KAN-134가 "서버가 죽었다"를 알리고, 아래 셋은 "서버는 살아 있는데 파이프라인이 고장 났다"를
# 알린다. 죽음은 사용자가 바로 알지만 이쪽은 대기 화면이 길어지는 것으로만 드러나 아무도
# 신고하지 않는다 - 무인 운영에서 조용히 나빠지는 구간이다.
#
# 셋 다 같은 SNS 토픽으로 간다. 심각도별 채널을 나누지 않는 것은 KAN-38의 제약 그대로다
# (경보와 화면을 최소로) - 3인 팀에 채널이 여럿이면 어느 쪽도 보지 않게 된다.

# ---- 경보 1: AI 임시 디렉터리 잔존 파일 (KAN-27 청소 잡 실패) ----

# AI는 BE와 달리 오디오가 디스크를 한 번 거친다 (ai/app/tempstore.py - 추론 라이브러리가 파형
# 파일을 읽는다). 지우는 겹이 셋인데(요청 종료 시 finally, 기동 정리, 주기 스윕) 전부 실패하면
# 원본 음성이 호스트에 남는다 - 즉시 파기(NFR-PR-03, §5.5) 위반이라 사람이 봐야 한다.
#
# 임계치가 20인 이유: 이 지표는 <b>처리 중인 파일도 센다</b>(스윕은 보존 기간 안의 파일을 잔존으로
# 집계한다). AI가 동시에 받는 호출은 backend 태스크당 워커 3개(dispatch-concurrency, KAN-272) x
# 태스크 최대 3개(KAN-168)라 구조적으로 9를 넘지 못하므로(전부 한 호스트에 몰려도 9다), 20이면 정상 부하가
# 닿지 않으면서 "안 지워지고 쌓인다"는 신호에는 걸린다. 롤링 배포 중 태스크가 6개로 겹친 순간의 이론상 최대는
# 18이다. 그 9라는 상한이 바뀌면(워커 수, 오토스케일링 상한) 여기도 함께 본다.
#
# 정확한 고장 신호는 잔존 시간(tempOldestAge)이다 - 보존 기간 30분을 넘긴 파일은 삭제가 실패한
# 것뿐이다. 다만 티켓 AC가 "잔존 파일 수 임계치"라 경보는 건수로 걸고, 잔존 시간은 경보가 울렸을 때
# 호스트 health 타이머 로그로 원인을 가른다 (건수만 오르면 부하, 시간까지 오르면 청소 잡 고장). 잔존 시간은
# 2026-12부터 지표로 올리지 않는다 (KAN-372 비용 절감, ai-health-metric.sh).
#
# treat_missing_data = "notBreaching": 호스트 타이머가 값을 못 읽으면 이 지표를 아예 올리지 않는다
# (스크립트가 0으로 덮지 않는다 - 0은 "깨끗하다"라서 조회가 막힌 순간에 경보가 조용해진다).
# 그 결측은 잔존이 쌓인 것과 다르고, 타이머나 호스트 자체가 죽은 것은 ai-unhealthy가 잡는다.
resource "aws_cloudwatch_metric_alarm" "ai_temp_residue" {
  alarm_name        = "${local.name}-ai-temp-residue"
  alarm_description = "accentury ${var.env}: AI 호스트의 임시 디렉터리에 파일이 ${var.ai_temp_residue_threshold}개 이상 남아 있습니다. 청소 잡(KAN-27)이 막혔는지, 원본 음성이 파기되지 않고 있는지 확인하세요. AI 호스트에서 journalctl -u accentury-ai-health.service의 tempOldestAge가 1800초를 넘었으면 삭제 실패입니다. (KAN-38)"

  namespace   = var.ai_metric_namespace
  metric_name = "TempFiles"
  dimensions  = { env = var.env }

  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 2
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = var.ai_temp_residue_threshold
  treat_missing_data  = "notBreaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-ai-temp-residue" }
}

# ---- 경보 2: 분석 진행 중 건수 적체 ----

# 큐가 없는 구조라(HTTP 디스패치) 진행 중 건수가 곧 AI에 걸린 압력이다. 이 값이 지속적으로 높다는
# 것은 추론이 유입을 못 따라간다는 뜻이고, 사용자에게는 대기 화면 체류로 나타난다 - 그러다 실행
# 잔류 한도(60초)에 닿으면 재녹음 안내를 받는다.
#
# 보는 값은 <b>전 인스턴스</b> 합(DB의 PROCESSING 행 수)이다. 태스크별 인메모리 카운터
# (accentury.analysis.inflight)로 걸면 태스크 셋이 임계치를 나눠 가져 아무도 울지 않는다 - KAN-167이
# 혼잡 판정을 DB로 옮긴 것과 같은 이유다. 태스크가 여럿이면 이 지표는 태스크마다 같은 값을 올리므로
# Maximum으로 읽는다 (합이 아니다 - 합하면 태스크 수만큼 부풀려진다).
#
# 임계치 20은 폴링 혼잡 임계치(congestion-threshold 10, application.yml - KAN-326)의 두 배다. 10에서는 서버가
# 폴링 간격을 올려 스스로 압력을 빼는 것으로 충분하고, 그 조치에도 두 배로 쌓였다면 사람이 볼 일이다.
# AI 1대가 분당 약 11건이라 20건은 대기열 약 2분이다.
# 5분 연속을 요구해 업로드가 몰린 순간(다섯 문항 연속 제출)으로는 서지 않는다.
#
# treat_missing_data = "notBreaching": backend가 죽으면 지표가 끊기는데 그것은 no-healthy-target이 잡는다.
resource "aws_cloudwatch_metric_alarm" "analysis_backlog_high" {
  alarm_name        = "${local.name}-analysis-backlog-high"
  alarm_description = "accentury ${var.env}: 진행 중 분석이 ${var.analysis_backlog_evaluation_periods}분 연속 ${var.analysis_backlog_threshold}건을 넘었습니다. AI가 유입을 못 따라가는 중입니다 - AI 호스트 부하와 backend 워커 수(dispatch-concurrency)를 확인하세요. (KAN-38)"

  namespace   = var.backend_metric_namespace
  metric_name = "accentury.analysis.processing.value"
  dimensions  = { env = var.env }

  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = var.analysis_backlog_evaluation_periods
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = var.analysis_backlog_threshold
  treat_missing_data  = "notBreaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-analysis-backlog-high" }
}

# ---- 경보 3: 분석 타임아웃 급증 ----

# 적체 경보가 "밀리고 있다"라면 이쪽은 "이미 버려지고 있다"이다. 타임아웃 종결은 그 사용자가
# 재녹음 안내를 받았다는 뜻이라 적체보다 늦고 더 아픈 신호다 - 둘 다 두는 이유이고, AC의
# "AI 진행 중 건수 또는 타임아웃"의 "또는"이기도 하다. 지표 하나로 합치지 않는 것은 단위가 달라서다
# (건수 게이지와 누적 카운터를 더하면 어느 쪽이 울렸는지 알 수 없다).
#
# 두 사유를 합해서 본다 - 실행 잔류(stuck)든 큐 유실(lost)든 사용자에게는 같은 실패이고, 어느
# 쪽이었는지는 reason 차원별로 지표를 조회해 가른다. 합을 쓰는 이유는 alb-5xx와 같다: 한쪽만 보면 다른 쪽 장애를
# 놓치고, 경보를 둘로 늘리면 이 티켓의 "경보 최소" 제약을 깬다.
#
# 임계치 5는 5분에 5건이다. 정상 운영에서 타임아웃은 0이다(워커가 죽거나 AI가 60초 넘게 붙들려야
# 난다) - 1~2건은 배포 중 태스크 교체로도 나므로, 그 위를 사람이 볼 선으로 잡는다.
#
# treat_missing_data = "notBreaching": 카운터는 0도 발행하지만, backend가 죽으면 끊긴다 -
# 그것은 no-healthy-target이 잡는다.
resource "aws_cloudwatch_metric_alarm" "analysis_timeouts_high" {
  alarm_name        = "${local.name}-analysis-timeouts-high"
  alarm_description = "accentury ${var.env}: 분석 타임아웃이 5분 동안 ${var.analysis_timeout_threshold}건을 넘었습니다. 실행 잔류와 큐 유실의 합이며, 그만큼의 사용자가 재녹음 안내를 받았습니다. accentury.analysis.timeouts.count를 reason 차원(stuck, lost)으로 나눠 보세요. (KAN-38)"

  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = var.analysis_timeout_threshold
  treat_missing_data  = "notBreaching"

  metric_query {
    id          = "total_timeouts"
    expression  = "SUM([stuck, lost])"
    label       = "타임아웃 합계 (실행 잔류 + 큐 유실)"
    return_data = true
  }

  metric_query {
    id = "stuck"

    metric {
      namespace   = var.backend_metric_namespace
      metric_name = "accentury.analysis.timeouts.count"
      dimensions  = { env = var.env, reason = "stuck" }
      period      = 300
      stat        = "Sum"
    }
  }

  metric_query {
    id = "lost"

    metric {
      namespace   = var.backend_metric_namespace
      metric_name = "accentury.analysis.timeouts.count"
      dimensions  = { env = var.env, reason = "lost" }
      period      = 300
      stat        = "Sum"
    }
  }

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-analysis-timeouts-high" }
}

# ---- 경보 4: 채점 불가 급증 (KAN-272) ----

# AI가 음성을 끝까지 분석했는데 결과에 NaN이 섞여 점수를 못 낸 건수다 (ANALYSIS_UNSCORABLE, backend의
# accentury.analysis.judged 중 reason=unscorable). 사용자의 발화가 아니라 모델 쪽 결함의 신호다.
#
# 이 경보가 필요한 이유: KAN-272 전에는 이 경우가 AI 500이라 재전송 3회 뒤 INTERNAL_ERROR로 끝났고
# 연속되면 회로가 열려 ai-circuit-open이 울었다. 지금은 계약대로 온 판정(422)이라 회로에 성공으로 세고
# 사용자에게는 재녹음만 열린다 - 모델이나 참조 데이터가 바뀌어 모든 발화에 NaN이 나오는 회귀가 생기면
# 응시자 전원이 재녹음을 되풀이하는데 다른 경보는 아무것도 울지 않는다 (검증자 리뷰 P2).
#
# 임계치 5는 5분에 5건이다 (analysis-timeouts-high와 같은 선). 2026-10-05부터 이틀간 prod에서는 분석의
# 약 5%가 이 경우였고, AI 1대의 처리량(분당 약 11건, KAN-326)에서 그것은 5분에 3건 안팎이다. 5건을 넘으면 평소
# 비율이 아니다. 한 사람이 음성 문항 전부에서 걸리고 다시 녹음해 또 걸리면 넘을 수 있는데, 그것도 사람이
# 볼 일이다. 원인은 AI 로그의 "채점 불가 ... fields="와 backend 로그의 "채점 불가 판정 ... scriptKey="로 찾는다.
#
# treat_missing_data = "notBreaching": 카운터는 0도 발행하지만, backend가 죽으면 끊긴다 -
# 그것은 no-healthy-target이 잡는다.
resource "aws_cloudwatch_metric_alarm" "analysis_unscorable_high" {
  alarm_name        = "${local.name}-analysis-unscorable-high"
  alarm_description = "accentury ${var.env}: 채점 불가(ANALYSIS_UNSCORABLE)가 5분 동안 ${var.analysis_unscorable_threshold}건을 넘었습니다. AI가 분석 결과에 NaN을 내고 있고, 그만큼의 사용자가 재녹음 안내를 받았습니다. AI 로그의 '채점 불가'(fields, scriptKey)와 최근 모델 배포를 확인하세요. (KAN-272)"

  namespace   = var.backend_metric_namespace
  metric_name = "accentury.analysis.judged.count"
  dimensions  = { env = var.env, reason = "unscorable" }

  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = var.analysis_unscorable_threshold
  treat_missing_data  = "notBreaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-analysis-unscorable-high" }
}

# ---- 경보: 번역 무료 한도 소진 (KAN-266) ----

# Gemini API 무료 등급이 429(RESOURCE_EXHAUSTED)를 돌려준 횟수다 (backend의 accentury.translation.llm.calls 중
# outcome=rate_limited). 무료 등급이라 과금이 없으므로 비용 경보 대신 이 경보를 둔다 (2026-10-08 결정). 우리 쪽 사용량
# 제한은 없지만 사업자 한도는 있어서, 넘으면 그 시각의 번역 요청이 전부 503 TRANSLATION_UNAVAILABLE이다.
# 분당 한도(RPM)면 몇 분 뒤 풀리고, 일일 한도(RPD)면 태평양 시간 자정까지 풀리지 않는다 - 원인은 backend 로그의
# "Gemini 무료 한도 소진(429)" 빈도와 accentury.translation.requests로 가른다.
#
# 결제 수단을 연결하지 않는다. 나중에 유료 등급으로 바꾸면 그때 비용 경보를 다시 둔다.
# treat_missing_data = "notBreaching": 번역 요청이 없으면 카운터가 0이고, backend가 죽으면 no-healthy-target이 잡는다.
resource "aws_cloudwatch_metric_alarm" "translation_quota_exhausted" {
  alarm_name        = "${local.name}-translation-quota-exhausted"
  alarm_description = "accentury ${var.env}: Gemini API 무료 한도 소진(429)이 5분 동안 ${var.translation_quota_exhausted_threshold}건을 넘었습니다. 그동안의 번역 요청은 503 TRANSLATION_UNAVAILABLE입니다. AI Studio의 rate limit 화면에서 분당, 일일 한도를 확인하세요. (KAN-266)"

  namespace   = var.backend_metric_namespace
  metric_name = "accentury.translation.llm.calls.count"
  dimensions  = { env = var.env, outcome = "rate_limited" }

  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = var.translation_quota_exhausted_threshold
  treat_missing_data  = "notBreaching"

  alarm_actions = local.alarm_actions
  ok_actions    = local.alarm_actions

  tags = { Name = "${local.name}-translation-quota-exhausted" }
}

# ---- 경보: 결과 화면 대기 (KAN-284) ----

# backend의 accentury.result.wait - 세션의 첫 /complete 호출부터 READY를 돌려준 호출까지, 사용자가 결과 화면에서
# 기다린 시간이다. analysis-backlog-high가 "AI가 밀린다"라면 이쪽은 "그래서 사용자가 실제로 오래 기다린다"이다.
# 값에 폴링 간격이 들어가므로 혼잡 간격(pollAfterMs 최대 60초, KAN-272)이 길게 걸리면 그만큼 운다 - 그것이 의도다.
#
# 백분위 게이지(.percentile.value, phi=0.95)는 태스크마다 따로 올라오므로 Maximum으로 접는다 - "가장 나쁜 태스크의 P95"다
# (docs/wiki/observability.md). 단위는 ms라 임계는 초 변수에 1000을 곱한다.
#
# 임계 30초는 초기값이다. 혼잡 시 pollAfterMs 상한(60초)의 절반이고, 운영 1주 뒤 실측 분포로 다시 정한다.
# 3분 연속을 요구하는 것은 한 세션의 긴 대기(표본이 적은 분의 P95는 그 한 건이다)로는 서지 않게 하기 위해서다.
#
# treat_missing_data = "notBreaching": 완주가 없는 분에는 백분위가 비어 있는 것이 정상이고, backend가 죽은 것은
# no-healthy-target이 잡는다.
resource "aws_cloudwatch_metric_alarm" "result_wait_high" {
  alarm_name        = "${local.name}-result-wait-high"
  alarm_description = "accentury ${var.env}: 결과 화면 대기 P95가 ${var.result_wait_evaluation_periods}분 연속 ${var.result_wait_threshold_seconds}초를 넘었습니다. 사용자가 마지막 문항 뒤 결과를 받기까지 그만큼 기다리고 있습니다. analysis-backlog-high 경보 상태와 AI 호스트 대수를 확인하세요. (KAN-284)"

  namespace   = var.backend_metric_namespace
  metric_name = "accentury.result.wait.percentile.value"
  dimensions  = { env = var.env, phi = "0.95" }

  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = var.result_wait_evaluation_periods
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = var.result_wait_threshold_seconds * 1000
  treat_missing_data  = "notBreaching"

  # 사용자 체감 지표라 ai-disk-high처럼 슬랙 #infra-alerts로도 보낸다 (KAN-284 결정).
  alarm_actions = concat(local.alarm_actions, var.slack_alarm_topic_arns)
  ok_actions    = concat(local.alarm_actions, var.slack_alarm_topic_arns)

  tags = { Name = "${local.name}-result-wait-high" }
}
