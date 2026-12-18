variable "env" {
  type        = string
  description = "환경 이름 (staging | prod)"
}

variable "subnet_ids" {
  type        = list(string)
  description = "퍼블릭 서브넷 (2026-08-20 결정, NAT 회피). ASG가 전부를 vpc_zone_identifier로 써 AZ 장애에도 교체가 된다."

  validation {
    condition     = length(var.subnet_ids) >= 1
    error_message = "subnet_ids는 1개 이상이어야 합니다."
  }
}

variable "security_group_id" {
  type        = string
  description = "ai-sg (backend-sg만 8000, SSH 없음. KAN-121, KAN-36, KAN-165, KAN-381)."
}

variable "ami_id" {
  type        = string
  description = "AI 호스트의 AMI ID (KAN-246, KAN-285). AL2023 x86_64여야 한다 - user_data가 dnf와 AL2023 루트 디바이스(/dev/xvda)를 전제한다. 값을 바꾸면 시작 템플릿이 새 버전이 되어 인스턴스가 교체된다. 맨 AL2023(SSM 퍼블릭 파라미터 /aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64)을 넣는다 (docs/ops/ai-host.md \"AMI 갱신과 무중단 교체 (KAN-246)\"). ai-ami 파이프라인이 구운 사전 적재 AMI도 user_data가 받아들이지만(docker, compose, 이미지가 있으면 건너뛴다) EBS 지연 로딩 때문에 부팅이 더 느리고 불규칙해 쓰지 않는다 (2026-10-14 실측). GPU(g4dn)로 가면 NVIDIA 드라이버 AMI와 docker runtime 설정이 함께 바뀐다 (KAN-57 판정 후)."

  validation {
    condition     = can(regex("^ami-[0-9a-f]{8,17}$", var.ami_id))
    error_message = "ami_id는 ami-로 시작하는 AMI ID여야 합니다."
  }
}

variable "instance_type" {
  type        = string
  description = "인스턴스 타입. x86_64 전제 - 이미지도 linux/amd64로 빌드해야 한다. 두 환경 tfvars c7i.large (KAN-370). 바꾸면 docker-compose.ai.yml의 mem_limit과 monitoring 모듈 ai_memory_threshold를 함께 본다."
}

variable "ssm_prefix" {
  type        = string
  description = "이 환경의 SSM Parameter Store 경로 접두사 (/accentury/staging 등, KAN-129). 이 호스트는 그 아래 /ai 하위 경로와 IMAGE_TAG만 읽는다 (KAN-36)."

  validation {
    condition     = startswith(var.ssm_prefix, "/accentury/")
    error_message = "ssm_prefix는 /accentury/로 시작해야 합니다 (KAN-129 경로 규약)."
  }
}

variable "compose_version" {
  type        = string
  description = "설치할 docker compose 플러그인 버전 (재현 가능한 프로비저닝을 위해 고정)"
  default     = "v2.39.1"
}

variable "root_volume_size" {
  type        = number
  description = "루트 볼륨 GiB. 스텁 20, 실모델(KAN-36 B단계) tfvars 40 - ai 이미지 약 6GB x SHA 태그 2개 공존 + pull 임시 공간 (근거는 envs tfvars 주석). 값을 바꾸면 시작 템플릿이 새 버전이 되어 인스턴스가 교체된다."
  default     = 20
}

variable "config_parameter_names" {
  type        = list(string)
  description = "config 모듈이 만든 ai 하위 경로 파라미터 이름 목록 (ai_parameter_names). 값은 쓰지 않는다 - 인스턴스가 파라미터 생성 뒤에 첫 부팅하도록 순서만 잡는다 (KAN-129)."
}

variable "log_retention_days" {
  type        = number
  description = "ai 컨테이너 로그의 CloudWatch Logs 보존 일수 (KAN-203). backend 로그 그룹(fargate 모듈의 같은 이름 변수)과 기본값이 같고 두 환경 모두 tfvars로 덮지 않는다 - 사후 추적 창이 계층마다 다르면 한쪽 로그만 남은 시점이 생겨 correlationId로 이을 수 없다."
  default     = 14
}

variable "metric_namespace" {
  type        = string
  description = "이 호스트의 EC2 역할이 PutMetricData 할 수 있는 유일한 CloudWatch 네임스페이스 (KAN-36). health 타이머(ai-health-metric.sh)가 쓰고 monitoring 모듈의 ai-unhealthy 경보가 같은 이름을 본다."
}

variable "private_zone_id" {
  type        = string
  description = "backend가 AI를 부르는 이름이 있는 프라이빗 호스팅 영역 (network 모듈 private_zone_id, KAN-36). 호스트가 이 영역의 그 이름 하나만 UPSERT할 수 있다 (KAN-381, IAM RegisterAiRecord)."
}

variable "dns_name" {
  type        = string
  description = "backend의 ai-base-url 호스트 이름 (network 모듈 ai_dns_name, KAN-36). 레코드는 Terraform이 아니라 준비된 인스턴스가 자기 사설 IP로 UPSERT한다 (KAN-381, ai-health-metric.sh)."

  validation {
    condition     = !endswith(var.dns_name, ".")
    error_message = "dns_name은 끝에 점이 없어야 합니다 - Route 53 IAM 조건 키(ChangeResourceRecordSetsNormalizedRecordNames)가 끝 점 없는 이름과 비교합니다."
  }
}

variable "health_check_grace_period" {
  type        = number
  description = "ASG가 InService가 된 인스턴스의 상태 검사(EC2)와 호스트가 알린 Unhealthy를 무시하는 시간(초, KAN-381). 시작 수명 주기 훅이 있으면 유예는 InService부터 세고(AWS 문서), 인스턴스는 준비된 뒤에야 InService가 되므로 첫 부팅을 덮을 필요가 없다 - 예전 값 900초(ALB 시절, 첫 부팅 실측 3분 22초를 덮는 값)를 줄인다. 0이 아니라 300인 이유는 훅 없이 뜨는 경우(ASG를 처음 만드는 apply)에도 EC2 상태 검사가 자리 잡을 시간을 남기기 위해서다."
  default     = 300
}

variable "launch_ready_timeout" {
  type        = number
  description = "새 인스턴스가 시작 수명 주기 훅을 완료해야 하는 시간(초, KAN-381). 넘기면 ABANDON으로 그 인스턴스만 버린다 - refresh 중이면 옛 인스턴스가 그대로 남는다. 첫 부팅 실측 3분 22초(docker 설치 + 이미지 pull + 모델 적재, KAN-246)에 accentury-up.sh의 재시도(약 4분)와 health 타이머 주기(1분)를 더하고 여유를 둔 값이다. 사전 적재 AMI(KAN-285)는 최대 5분 34초였다."
  default     = 900

  validation {
    condition     = var.launch_ready_timeout >= 600 && var.launch_ready_timeout <= 7200
    error_message = "launch_ready_timeout은 600초(첫 부팅 + 재시도) 이상 7200초(AWS 상한) 이하여야 합니다."
  }
}

variable "vpc_cidr" {
  type        = string
  description = "컨테이너 egress 허용 대역 - 그 밖(인터넷, IMDS)은 호스트 iptables가 버린다 (ai-egress-guard.sh, KAN-36)."
}
