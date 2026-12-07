# 사람마다 다른 값만 변수로 둔다. 네트워크 대역·사설 IP·사양은 팀 AWS 때 값 그대로 network.tf·ec2.tf에 적었다.

variable "region" {
  description = "AWS 리전"
  type        = string
  default     = "ap-northeast-2"
}

variable "aws_profile" {
  description = "AWS CLI 프로필 이름(~/.aws/credentials). null이면 기본 프로필"
  type        = string
  default     = null
}

variable "admin_ssh_cidrs" {
  description = "데이터 서버(EC2-2)에 SSH로 바로 들어올 내 IP. 예: [\"1.2.3.4/32\"]"
  type        = list(string)
}

variable "public_key_path" {
  description = "서버에 등록할 SSH 공개키 경로. 팀 때 쓰던 pem에서 뽑으면 기존 키로 그대로 접속된다(README 참고)"
  type        = string
}

variable "repo_branch" {
  description = "서버가 처음 켜질 때 받을 레포 브랜치"
  type        = string
  default     = "main"
}
