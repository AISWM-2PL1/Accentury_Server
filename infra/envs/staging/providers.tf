provider "aws" {
  region = var.region
  # staging은 옛 계정(325771561913)에만 있었고 그 계정은 2026-12-13에 지워진다 (KAN-373). 이 디렉터리는 KAN-379에서 지운다.
  # 그 전에 새 계정 자격 증명으로 plan이나 apply를 하면 리소스를 만들거나 state를 쓰기 전에 provider 설정에서 멈춘다. backend.tf의
  # 버킷 이름은 옛 계정 것이라, 그 이름을 남이 다시 만들면 시크릿이 든 state가 그 버킷에 써질 수 있기 때문이다. 다만 잠금 파일
  # (.tflock)은 provider 설정 전에 그 버킷에 쓰이고, terraform state 하위 명령은 provider를 거치지 않아 막지 못한다. 이 디렉터리에서는
  # 어떤 terraform 명령도 돌리지 않는다.
  allowed_account_ids = ["325771561913"]

  # 모든 생성 리소스에 env 태그를 일괄 적용한다 (KAN-140, KAN-35 비용 태그 AC).
  default_tags {
    tags = {
      env        = var.env
      project    = "accentury"
      managed-by = "terraform"
    }
  }
}

# CloudFront는 us-east-1 인증서만 읽는다 (KAN-119). 인증서 data 조회 전용.
provider "aws" {
  alias  = "us_east_1"
  region = "us-east-1"
  # 위 기본 provider와 같은 이유로 옛 계정에서만 돈다.
  allowed_account_ids = ["325771561913"]

  default_tags {
    tags = {
      env        = var.env
      project    = "accentury"
      managed-by = "terraform"
    }
  }
}

# AWS Chatbot 채널 설정 전용 (KAN-273). Chatbot API는 서울과 us-east-1에 없고 us-east-2 등 몇 리전에만 있다
# (2026-10-13 CLI 확인). 채널 설정만 여기서 만들고 거기 붙는 SNS 토픽은 서울에 둔다.
provider "aws" {
  alias  = "chatbot"
  region = "us-east-2"
  # 위 기본 provider와 같은 이유로 옛 계정에서만 돈다.
  allowed_account_ids = ["325771561913"]

  default_tags {
    tags = {
      env        = var.env
      project    = "accentury"
      managed-by = "terraform"
    }
  }
}
