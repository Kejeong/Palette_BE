# 팀 AWS(2026-12 종료) 때와 같은 서버 2대 구성을 개인 계정에 다시 만든다. 쓰는 법은 README.md.
terraform {
  required_version = ">= 1.6"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}

provider "aws" {
  region  = var.region
  profile = var.aws_profile

  # 여기서 만드는 모든 리소스에 붙는다. 콘솔에서 이 프로젝트 것만 골라 볼 수 있다
  default_tags {
    tags = {
      Project   = "palette"
      ManagedBy = "terraform"
    }
  }
}
