variable "env" {
  type        = string
  description = "환경 이름 (staging | prod)"
}

variable "subnet_ids" {
  type        = list(string)
  description = "태스크 ENI를 둘 퍼블릭 서브넷 2개 (AZ 2개). 사설 서브넷은 NAT도 VPC 엔드포인트도 없어 ECR pull과 SSM에 닿을 길이 없다 (KAN-121, KAN-165)."

  validation {
    condition     = length(var.subnet_ids) >= 2
    error_message = "subnet_ids는 2개 이상이어야 합니다 (AZ 장애 시 다른 AZ에 태스크를 띄운다)."
  }
}

variable "security_group_id" {
  type        = string
  description = "backend-sg (alb-sg만 8080). network 모듈 출력 backend_sg_id."
}

variable "ssm_prefix" {
  type        = string
  description = "이 환경의 SSM Parameter Store 경로 접두사 (/accentury/staging 등, KAN-129). IMAGE_TAG를 여기서 읽는다."

  validation {
    condition     = startswith(var.ssm_prefix, "/accentury/") && !endswith(var.ssm_prefix, "/")
    error_message = "ssm_prefix는 /accentury/로 시작하고 끝에 /가 없어야 합니다 (KAN-129 경로 규약)."
  }
}

variable "config_parameter_names" {
  type        = list(string)
  description = "config 모듈이 만든 backend용 SSM 파라미터 이름 목록 (parameter_names). 전부 태스크 정의 secrets로 주입되고 실행 역할이 그것만 읽는다. 정본은 backend DeploymentConfigGuard.SSM_NAMES다."
}

variable "rds_master_user_secret_arn" {
  type        = string
  description = "이 환경 RDS의 관리형 마스터 시크릿 ARN. 태스크 역할에 이 시크릿 1개의 GetSecretValue만 준다 (KAN-129)."
}

variable "metric_namespace" {
  type        = string
  description = "태스크 역할이 PutMetricData 할 수 있는 유일한 CloudWatch 네임스페이스 (KAN-36). application-deploy.yml의 namespace, monitoring 모듈의 backend_metric_namespace와 같아야 한다."
}

variable "target_group_arn" {
  type        = string
  description = "서비스가 태스크를 등록할 ALB 대상 그룹 (edge 모듈, target_type ip)."
}

variable "alb_listener_arn" {
  type        = string
  description = "대상 그룹이 붙은 리스너 (edge 모듈). 값은 쓰지 않는다 - 서비스 생성이 리스너 뒤에 오도록 순서만 잡는다."
}

variable "task_cpu" {
  type        = number
  description = "태스크 CPU 단위 (1024 = 1 vCPU). 0.25 vCPU (KAN-381, 2026-12-10 결정 - 그 전 0.5 vCPU는 2026-08-28 확정). Fargate는 버스트가 없어 이 값이 곧 상한이다. 2026-12-10 prod 실측(0.5 vCPU)은 평소 CPU p99 6.7%, 기동을 뺀 최고 34%라 0.25에서는 각각 약 13%와 68%다. 기동이 못 버티면 0.5로 물러선다 (KAN-381 되돌리기 표)."
  default     = 256
}

variable "task_memory" {
  type        = number
  description = "태스크 메모리 MiB. 1 GB (KAN-381 - 그 전 2 GB). JVM 힙 상한은 이 값의 60% (backend/Dockerfile MaxRAMPercentage) = 약 614 MB이고, 나머지 약 400 MB가 힙 밖 메모리(클래스 정보, JIT 코드, 스레드, AWS 클라이언트 버퍼, 200~300 MB)다. 2026-12-10 prod 실측 사용량은 약 675 MB로 일정했다. 모자라면 2 GB로 물러선다."
  default     = 1024
}

variable "cpu_architecture" {
  type        = string
  description = "태스크 CPU 아키텍처 (KAN-381). ARM64(Graviton)는 같은 크기의 X86_64보다 싸다. backend 이미지가 두 아키텍처를 함께 담으므로(scripts/push-images.sh) X86_64로 되돌려도 같은 이미지가 돈다 - 이 변경 전의 amd64 전용 이미지로 롤백할 때만 X86_64가 필수다."
  default     = "ARM64"

  validation {
    condition     = contains(["ARM64", "X86_64"], var.cpu_architecture)
    error_message = "cpu_architecture는 ARM64 또는 X86_64여야 합니다."
  }
}

variable "desired_count" {
  type        = number
  description = "서비스의 태스크 수. 1개 고정이다 (KAN-381 - KAN-168의 오토스케일링 1~3을 걷어 냈다). 늘리면 인메모리 상태(요청 제한, 회로, 혼잡 판정)가 태스크마다 갈라진다 (KAN-167)."
  default     = 1

  validation {
    condition     = var.desired_count >= 1
    error_message = "desired_count는 1 이상이어야 합니다 - 0이면 요청을 받을 태스크가 없다."
  }
}

variable "stop_timeout" {
  type        = number
  description = "SIGTERM 뒤 SIGKILL까지의 초 (KAN-166 종료 예산). Fargate 상한 120. backend의 웹 유예 15초 + 분석 워커 예산 90초보다 길어야 한다."
  default     = 120

  validation {
    condition     = var.stop_timeout >= 105 && var.stop_timeout <= 120
    error_message = "stop_timeout은 105(웹 유예 15초 + 워커 예산 90초) 이상 120(Fargate 상한) 이하여야 합니다 (KAN-166)."
  }
}

variable "health_check_grace_period_seconds" {
  type        = number
  description = "태스크 시작 뒤 ALB와 컨테이너 헬스체크 실패를 무시하는 초. JVM 기동(Flyway + 컨텍스트)이 끝나기 전에 ECS가 태스크를 죽이지 않게 한다. 0.5 vCPU에서는 기동이 약 85초(프로세스 시작부터 90초, 2026-12-10 prod 실측)라 150초였다. 0.25 vCPU에서는 기동이 약 170초로 늘어날 것으로 보고(추정) 거기에 ALB 정상 판정 약 30초와 여유를 더해 300초로 늘렸다 (KAN-381). 2026-12-16 맥 arm64 실측 배율로 다시 추정하면 기본 JIT은 약 240초, backend/Dockerfile의 C1 한정(TieredStopAtLevel=1)으로는 약 95초다. 값은 prod 실측으로 확정한다 - 기준은 배포 2회 모두 기동이 이 값보다 30초 이상 짧은 것이다. 이보다 짧으면 기동 중 태스크가 교체를 반복하고, 길면 죽은 이미지의 회로 차단기 판정(3회)이 그만큼 늦어진다."
  default     = 300
}

variable "container_health_start_period" {
  type        = number
  description = "컨테이너 healthCheck의 startPeriod 초 - 이 동안의 실패는 retries에 세지 않는다. ECS 상한은 300이다. 0.25 vCPU의 기동 추정 약 170초(KAN-381)에 여유를 둔 값이고, 그 뒤로도 retries 6 x interval 10초가 더 있어 unhealthy 판정은 최소 300초 뒤다. 2026-12-16 맥 arm64 실측 배율로 다시 추정한 기동은 backend/Dockerfile의 C1 한정으로 약 95초, 기본 JIT이면 약 240초다."
  default     = 240

  validation {
    condition     = var.container_health_start_period >= 0 && var.container_health_start_period <= 300
    error_message = "container_health_start_period는 0 이상 300 이하여야 합니다 (ECS 상한)."
  }
}

variable "log_retention_days" {
  type        = number
  description = "CloudWatch Logs 보존 일수. EC2 시절 json-file 50MB 로테이션의 자리다."
  default     = 14
}

variable "training_bucket_arn" {
  type        = string
  description = "음성 전용 S3 버킷 ARN (KAN-201, KAN-269 - bootstrap이 만든 accentury-voice-<계정 ID>). 값이 있으면 태스크 역할에 그 버킷의 training_key_prefix 접두사 아래로 한정한 s3:PutObject 문장이 생긴다 - Get, List, Delete는 없다 (backend는 쓰기만 한다). null이면 문장 자체가 없다."
  default     = null
}

variable "training_key_prefix" {
  type        = string
  description = "음성 버킷 안에서 이 환경이 쓰는 키 접두사 (KAN-269). 끝에 슬래시가 없는 환경 이름(staging, prod)이다. PutObject가 <버킷 ARN>/<이 값>/* 로만 열려 다른 환경의 접두사에는 쓰지 못한다. training_bucket_arn이 있으면 반드시 함께 넘긴다."
  default     = null

  validation {
    condition     = var.training_key_prefix == null || can(regex("^[a-z0-9-]+$", var.training_key_prefix))
    error_message = "training_key_prefix는 슬래시와 와일드카드가 없는 환경 이름이어야 합니다 (소문자, 숫자, 하이픈)."
  }

  validation {
    condition     = var.training_bucket_arn == null || var.training_key_prefix != null
    error_message = "training_bucket_arn이 있으면 training_key_prefix(환경 이름)도 있어야 합니다 (KAN-269)."
  }
}

variable "translation_record_bucket_arn" {
  type        = string
  description = "번역 기록 버킷 ARN (KAN-266 - accentury-translator-prompt-<계정 ID>, prod만). 값이 있으면 태스크 역할에 그 버킷의 translations/ 아래로 한정한 s3:PutObject 문장이 생긴다 - Get, List, Delete는 없다. null이면 문장 자체가 없다."
  default     = null
}
