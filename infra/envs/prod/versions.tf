# Terraform과 provider 버전 고정. 환경을 다시 늘리면 그 환경도 이 파일과 같게 둔다. 환경 간 차이는
# terraform.tfvars와 backend.tf(state key)뿐이다 (KAN-140 AC).

terraform {
  # 1.10 미만은 S3 백엔드의 use_lockfile(네이티브 잠금)이 없다. 1.11 미만은 write-only 인자
  # (modules/config의 aws_ssm_parameter.value_wo, KAN-164)가 없어 plan부터 실패한다.
  required_version = ">= 1.11.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    # 리포트 Lambda 코드를 zip으로 묶는다 (KAN-273 slack-alerts 모듈의 archive_file).
    archive = {
      source  = "hashicorp/archive"
      version = "~> 2.0"
    }
  }
}
