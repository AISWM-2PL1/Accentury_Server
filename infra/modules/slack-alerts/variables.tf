variable "env" {
  type        = string
  description = "환경 이름 (prod). 이름 접두와 메시지 머리 라벨, 리포트가 세는 음성 버킷 접두에 쓴다."
}

variable "slack_team_id" {
  type        = string
  description = "AWS Chatbot 콘솔에서 승인한 슬랙 워크스페이스 ID (T로 시작). 시크릿이 아니다."
}

variable "infra_alerts_channel_id" {
  type        = string
  description = "#infra-alerts 채널 ID (C로 시작). 환경이 늘어도 같은 채널을 쓰고 메시지 머리의 [env]로 구분한다."
}

variable "daily_user_channel_id" {
  type        = string
  description = "#daily-user 채널 ID (C로 시작). report_enabled가 false면 쓰지 않는다."
}

variable "ai_asg_name" {
  type        = string
  description = "스케일 이벤트를 받을 AI 호스트 ASG 이름 (ai-host 모듈 asg_name)."
}

variable "report_enabled" {
  type        = bool
  description = "응시 현황 2시간 리포트(Lambda, Scheduler, #daily-user 채널 설정)를 만들지. prod만 true (2026-10-13 결정)."
}

variable "voice_bucket_name" {
  type        = string
  description = "음성 전용 버킷 이름 (bootstrap/voice.tf). 리포트 Lambda가 <env>/ 접두만 나열한다."
}

variable "backend_log_group_name" {
  type        = string
  description = "backend 로그 그룹 이름 (fargate 모듈 log_group_name). 리포트 Lambda가 세션의 platform(웹, iOS, Android)을 여기서 조회한다."
}

variable "log_retention_days" {
  type        = number
  description = "리포트 Lambda 로그 보존 일수."
  default     = 30
}

variable "channel_configs_enabled" {
  type        = bool
  description = "Chatbot 채널 설정(과 채널 역할)을 이 환경이 가질지. 채널당 계정에 하나만 허용되므로 한 환경(prod)만 true다."
}

variable "infra_alerts_peer_envs" {
  type        = list(string)
  description = "#infra-alerts 채널 설정에 토픽을 함께 붙일 다른 환경 (channel_configs_enabled인 환경에서만 쓴다). 토픽 이름은 accentury-<env>-slack-infra-alerts 규칙이다."
  default     = []
}

variable "guardduty_findings_enabled" {
  type        = bool
  description = "GuardDuty 결과(심각도 4 이상)를 이 환경의 #infra-alerts 토픽으로 보낼지 (KAN-310). 규칙, 대상, 토픽 정책 허용, 전달 실패 경보를 만든다. GuardDuty는 계정 단위라 한 환경(prod)만 true다 - 둘 다 켜면 같은 결과가 두 번 온다."
  default     = false
}

variable "alerts_topic_arn" {
  type        = string
  description = "GuardDuty 결과 전달 실패 경보를 보낼 이메일 토픽 (monitoring 모듈의 alerts_topic_arn). guardduty_findings_enabled가 false면 쓰지 않는다."
}
