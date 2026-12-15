variable "env" {
  type        = string
  description = "환경 이름 (staging | prod)"
}

variable "region" {
  type        = string
  description = "AWS 리전"
}

variable "domain" {
  type        = string
  description = "이 환경의 도메인 (prod = accentury.app, staging = staging.accentury.app)"
}

variable "hosted_zone_name" {
  type        = string
  description = "Route 53 호스팅 영역 이름 (data 조회용, Terraform 소유 아님)"
}

variable "acm_certificate_domain" {
  type        = string
  description = "us-east-1 인증서의 주 도메인 이름 (2026-08-24 CLI 확인: accentury.app)"
}

variable "vpc_cidr" {
  type        = string
  description = "VPC CIDR"
}

variable "azs" {
  type        = list(string)
  description = "가용 영역 2개"
}

variable "public_subnet_cidrs" {
  type        = list(string)
  description = "퍼블릭 서브넷 CIDR 2개 (backend 태스크, ai 호스트)"
}

variable "private_subnet_cidrs" {
  type        = list(string)
  description = "사설 서브넷 CIDR 2개 (internal ALB, RDS)"
}

variable "ai_instance_type" {
  type        = string
  description = "AI 추론 호스트 인스턴스 타입 (KAN-36). c7i.large다 (KAN-370) - 파인튜닝 Whisper small 이미지의 RSS 최대 2.62GiB(KAN-364)가 4GiB에 들어간다. 지속 추론이라 t 계열은 쓰지 않는다. prod의 AMI 사전 적재 빌드 인스턴스(modules/ai-ami)도 이 값을 쓴다."
}

variable "ai_max_size" {
  type        = number
  description = "AI 호스트 ASG 최대 대수 (KAN-201). 두 환경 tfvars 3. 평시 1대이고 진행 중 분석이 6건 이상으로 밀리면 1대씩 늘린다 (ai-host 모듈 스케일링 정책). 비용 상한이지 쿼터 한계가 아니다 - 계정 vCPU 쿼터로는 64대까지 된다."
  default     = 1
}

variable "training_bucket_enabled" {
  type        = bool
  description = "이 환경에서 음성 저장을 켤지 (KAN-201, KAN-269). true면 SSM ACCENTURY_TRAINING_BUCKET(음성 전용 버킷 accentury-voice-<계정 ID>)과 ACCENTURY_TRAINING_KEYPREFIX(환경 이름)가 생기고 태스크 역할이 그 버킷의 자기 환경 접두사 아래로 PutObject를 얻는다. 버킷 자체는 bootstrap 스택이 만들며 이 스위치와 무관하게 남는다. 저장 대상은 음성 저장에 동의한 세션뿐이다. 두 환경 모두 true다 (2026-10-04 결정). 값을 바꾸면 태스크 정의 secrets가 바뀌어 backend 태스크가 새로 뜬다."
  default     = false
}

variable "ai_ami_id" {
  type        = string
  description = "AI 호스트의 AMI ID (KAN-246, KAN-285). ai-ami 파이프라인이 구운 사전 적재 AMI(accentury-ai-host-<빌드 날짜>, AL2023 x86_64 + docker + compose + 활성 ai 이미지)다. 월 1회 파이프라인을 돌려 staging, prod 순으로 새 값으로 바꾼다 (docs/ops/ai-host.md \"AMI 갱신과 무중단 교체 (KAN-246)\"). 맨 AL2023 AMI를 넣어도 user_data가 같은 호스트를 만들지만 첫 부팅이 약 2분 30초 길다."
}

variable "ai_ami_pipeline_enabled" {
  type        = bool
  description = "AI 호스트 AMI 사전 적재 파이프라인(EC2 Image Builder, modules/ai-ami)을 이 환경이 가질지 (KAN-285). 구운 AMI는 두 환경이 함께 쓰므로 켤 때는 prod에서만 켠다. 지금은 쓰지 않아 꺼 두었다(terraform.tfvars, 2026-12 KAN-372 비용 점검). 빌드는 수동이고 이 환경의 SSM IMAGE_TAG를 담는다."
  default     = false
}

variable "ai_root_volume_size" {
  type        = number
  description = "AI 호스트 루트 볼륨 GiB (KAN-36). 스텁 20, 실모델(B단계) 40 - ai 이미지 7GB x SHA 태그 2개 공존 + pull 임시 공간. 근거는 tfvars 주석."
  default     = 20
}

variable "db_instance_class" {
  type        = string
  description = "RDS 인스턴스 클래스"
}

variable "ssm_prefix" {
  type        = string
  description = "SSM Parameter Store 경로 접두사 (KAN-129). /accentury/{env}와 정확히 같아야 한다."

  # 접두사가 환경 이름과 어긋나면(prod tfvars에 /accentury/staging 오타) prod EC2 역할이 staging
  # 경로를 읽는다. "staging 설정으로 prod에 닿지 않는다"는 AC가 여기서 깨지므로 plan에서 세운다.
  validation {
    condition     = var.ssm_prefix == "/accentury/${var.env}"
    error_message = "ssm_prefix는 /accentury/${var.env}이어야 합니다 (env와 결합, KAN-129)."
  }
}

variable "ci_image_push" {
  type        = bool
  description = "배포 역할의 ECR push 권한 (KAN-128). prod는 false다 - 이미지는 빌드 역할(github_build_environment, KAN-376)이 만들고 배포 역할은 러너 검증을 통과한 SHA를 고르기만 한다."
}

variable "github_build_environment" {
  type        = string
  default     = null
  description = "이미지 빌드 역할(accentury-prod-github-build)을 맡는 Accentury_Server의 GitHub environment 이름 (KAN-376). 그 environment의 deployment branch policy는 Dev 하나다. null이면 역할을 만들지 않는다."
}

variable "waf_enforce" {
  type        = bool
  description = "WAF 규칙을 차단(Block)으로 돌릴지 (KAN-149). false면 전부 Count(기록만). 먼저 false로 관찰한 뒤 오탐 기록을 남기고 true로 바꾼다."
}

variable "waf_rate_limit" {
  type        = number
  description = "WAF rate-based rule: IP당 5분 창의 세션 생성 + 음성 업로드(레벨테스트와 억양 학습) + 후기 허용 수 (KAN-149). 산정 근거는 docs/ops/waf-edge.md 'rate limit 임계값의 근거'."
}

variable "waf_auth_rate_limit" {
  type        = number
  description = "WAF rate-based rule: IP당 5분 창의 로그인 + refresh 허용 수 (KAN-244). 근거는 docs/ops/waf-edge.md '인증 경로 rate 규칙 (KAN-244)'."
}

variable "waf_admin_rate_limit" {
  type        = number
  description = "WAF rate-based rule: IP당 5분 창의 관리자 경로 요청 허용 수 (KAN-244). 근거는 docs/ops/waf-edge.md '관리자 경로 rate 규칙 (KAN-244)'."
}

variable "waf_ip_reputation_enforce" {
  type        = bool
  description = "IP 평판 관리형 규칙을 차단으로 돌릴지 (KAN-244). waf_enforce와 둘 다 true여야 차단한다. Count로 관찰한 뒤 true로 바꾼다."
}

variable "db_deletion_protection" {
  type        = bool
  description = "RDS 삭제 보호 (prod true)"
}

variable "db_skip_final_snapshot" {
  type        = bool
  description = "RDS 삭제 시 최종 스냅샷 생략 (staging true)"
}

variable "github_owner" {
  type        = string
  description = "배포 워크플로가 도는 GitHub 저장소들의 소유자(조직). OIDC 신뢰 정책의 sub 조건에 들어간다 (KAN-127). 두 환경이 같은 값이라 tfvars가 아니라 기본값이다."
  default     = "AISWM-2PL1"
}

# 불변 subject claim용 숫자 ID (KAN-127). 확인: gh api repos/AISWM-2PL1/<repo> --jq '[.owner.id, .id]'
variable "github_owner_id" {
  type    = number
  default = 295795156
}

# 배포 역할을 맡는 저장소 (KAN-221 레포 분리, KAN-306 역할 분리). Server는 이미지 배포 역할(github-deploy)로
# 이미지 배포와 스모크를, App은 웹 배포 역할(github-web-deploy)로 웹 번들 업로드만 한다. 두 역할은 서로의
# 레포 토큰을 받지 않는다. 분리 전 저장소 Accentury(id 1308814203, 지금은 Accentury_Prototype)는 아카이브라 없다.
variable "github_server_repository" {
  type    = object({ name = string, id = number })
  default = { name = "Accentury_Server", id = 1380964825 }
}

variable "github_app_repository" {
  type    = object({ name = string, id = number })
  default = { name = "Accentury_App", id = 1380964859 }
}

variable "alert_email" {
  type        = string
  description = "CloudWatch 경보 수신 주소 (KAN-134, 2026-08-28 확정). 두 환경이 같은 값이라 tfvars가 아니라 기본값이다. 환경별로 나누려면 tfvars에 한 줄 넣으면 된다."
  default     = "team2pl1@gmail.com"
}

# ---- 앱 계정 인증 (KAN-223) ----
# IdP 콘솔(KAN-224)에서 값을 받기 전에는 자리 표시 값이다 - backend는 그 IdP 로그인만 401로 막고 나머지는 정상이다.

variable "auth_google_client_id" {
  type        = string
  description = "구글 서버용(웹) OAuth 클라이언트 ID - ID 토큰의 aud (KAN-223)"
  default     = "unset-put-parameter-after-apply"
}

variable "auth_apple_bundle_id" {
  type        = string
  description = "iOS 번들 ID - 애플 identityToken의 aud (KAN-223)"
  default     = "unset-put-parameter-after-apply"
}

variable "auth_kakao_app_id" {
  type        = string
  description = "카카오 앱 ID(숫자) - access_token_info의 app_id (KAN-223)"
  default     = "unset-put-parameter-after-apply"
}

variable "auth_naver_client_id" {
  type        = string
  description = "네이버 로그인 Client ID - SDK refresh token 교환용 (KAN-243). Secret은 apply 뒤 put-parameter로 넣는다"
  default     = "unset-put-parameter-after-apply"
}

variable "auth_apple_team_id" {
  type        = string
  description = "애플 개발자 팀 ID - 탈퇴 때 애플 토큰 revoke용 (KAN-241). 키 원문은 apply 뒤 put-parameter로 넣는다"
  default     = "unset-put-parameter-after-apply"
}

variable "auth_apple_key_id" {
  type        = string
  description = "Sign in with Apple 키의 Key ID - 탈퇴 때 애플 토큰 revoke용 (KAN-241)"
  default     = "unset-put-parameter-after-apply"
}

variable "translation_records_enabled" {
  type        = bool
  description = "이 환경에 번역 기록 버킷(accentury-translator-prompt-<계정 ID>)을 만들고 backend가 번역 요청마다 기록을 남길지 (KAN-266). true면 버킷, 버킷 정책, SSM ACCENTURY_TRANSLATION_RECORDBUCKET, 태스크 역할의 translations/ PutObject가 생긴다. prod만 true다 (2026-10-08 결정 - staging은 비용 때문에 저장하지 않는다). 버킷은 prevent_destroy라 true에서 false로 바꾸는 apply는 plan이 실패한다 - 끄려면 사람이 판단해 state에서 먼저 뺀다."
  default     = false
}

variable "translation_record_reader_principal_arns" {
  type        = list(string)
  description = "번역 기록 버킷의 객체를 읽을 수 있는 IAM 주체 ARN 목록 (KAN-266, 2026-10-08 결정 - 팀 전원). null이면 IAM 사용자 accentury_admin과 seongju다(2026-12 계정 이전 때 관리자 사용자 이름이 바뀌고 jaeyoung은 새 계정에 만들지 않았다). 이 목록 밖의 주체는 관리자 자격 증명이어도 버킷 정책이 객체 읽기를 거부한다. 팀원이 늘면 이 목록만 고친다."
  default     = null
}

variable "translation_model" {
  type        = string
  description = "번역 LLM 모델 이름 (KAN-266). SSM ACCENTURY_TRANSLATION_MODEL로 backend에 들어간다. 품질이 모자라면 gemini-3.8-flash로 바꾸는 선택지가 있다 (2026-10-08 결정)."
  default     = "gemini-3.5-flash-lite"
}

# ---- 슬랙 알림 (KAN-273) ----

# 워크스페이스와 채널 ID는 시크릿이 아니고 두 환경이 같은 값이라 alert_email처럼 기본값으로 둔다.
variable "slack_team_id" {
  type        = string
  description = "AWS Chatbot 콘솔에서 승인한 슬랙 워크스페이스 ID (2026-10-13 승인)."
  default     = "T0BC03GKAM7"
}

variable "slack_infra_alerts_channel_id" {
  type        = string
  description = "#infra-alerts 채널 ID. AI 스케일 이벤트와 ai-disk-high 경보가 두 환경에서 온다."
  default     = "C0C9KN2NA2C"
}

variable "slack_daily_user_channel_id" {
  type        = string
  description = "#daily-user 채널 ID. 응시 현황 2시간 리포트가 온다 (voice_report_enabled인 환경만)."
  default     = "C0C8L27E9BP"
}

variable "voice_report_enabled" {
  type        = bool
  description = "음성 버킷 응시 현황 2시간 리포트를 #daily-user로 보낼지. prod만 true다 (2026-10-13 결정)."
  default     = false
}

variable "slack_channel_configs_enabled" {
  type        = bool
  description = "Chatbot 채널 설정을 이 환경이 가질지. 슬랙 채널 하나에 계정당 설정이 하나만 허용되므로(2026-10-13 실측) prod만 true다."
  default     = false
}

variable "slack_infra_alerts_peer_envs" {
  type        = list(string)
  description = "#infra-alerts 채널 설정에 토픽을 함께 붙일 다른 환경. staging이 있으면 slack_channel_configs_enabled인 환경(prod)에서 [\"staging\"]이다. 새 계정(2026-12, KAN-373)에는 staging이 없어 []다."
  default     = []
}

variable "slack_guardduty_findings_enabled" {
  type        = bool
  description = "GuardDuty 결과(심각도 4 이상)를 이 환경의 #infra-alerts로 보낼지 (KAN-310). 규칙과 전달 실패 경보를 만든다. GuardDuty는 계정 단위라 prod만 true다 - 둘 다 켜면 같은 결과가 두 번 온다."
  default     = false
}
