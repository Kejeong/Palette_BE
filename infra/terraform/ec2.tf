# 서버 2대 + 고정 IP. 사양·디스크·사설 IP는 팀 AWS 때 값 그대로다.
# 사설 IP를 같게 두면 서버의 .env(DATA_HOST, APP_SERVER_IP, MONITORING_HOST 등)를 고치지 않고 그대로 올려 쓸 수 있다.

# Canonical이 올린 Ubuntu 26.04 이미지 중 가장 최신. 팀 때 AMI ID는 계정·시점마다 달라 그대로 쓸 수 없다
data "aws_ami" "ubuntu" {
  most_recent = true
  owners      = ["099720109477"] # Canonical (팀 서버가 쓰던 이미지도 이 계정 것)

  filter {
    name   = "name"
    values = ["ubuntu/images/hvm-ssd-gp3/ubuntu-*-26.04-amd64-server-*"]
  }

  filter {
    name   = "architecture"
    values = ["x86_64"]
  }
}

resource "aws_key_pair" "palette" {
  key_name   = "palette-key-pair"
  public_key = file(pathexpand(var.public_key_path))
}

locals {
  repo_url = "https://github.com/prgrms-be-adv-devcourse/beadv8_2_TRSS_BE.git"

  servers = {
    app = {
      name          = "palette-ec2-1"
      instance_type = "t3.large"
      private_ip    = "10.0.1.122"
      sg_id         = aws_security_group.app.id
      # 상품 이미지 S3 업로드용 역할(iam.tf). 데이터 서버는 AWS API를 쓰지 않아 붙이지 않는다
      instance_profile = aws_iam_instance_profile.app.name
    }
    data = {
      name             = "palette-ec2-2"
      instance_type    = "t3.medium"
      private_ip       = "10.0.9.187"
      sg_id            = aws_security_group.data.id
      instance_profile = null
    }
  }
}

resource "aws_instance" "server" {
  for_each = local.servers

  ami                    = data.aws_ami.ubuntu.id
  instance_type          = each.value.instance_type
  subnet_id              = aws_subnet.public.id
  private_ip             = each.value.private_ip
  vpc_security_group_ids = [each.value.sg_id]
  key_name               = aws_key_pair.palette.key_name
  iam_instance_profile   = each.value.instance_profile

  # 처음 켜질 때 한 번만 실행된다: 레포를 받고 기존 세팅 스크립트를 돌린다. 진행 로그는 서버의 /var/log/cloud-init-output.log
  user_data = templatefile("${path.module}/user-data/${each.key}.sh", {
    repo_url    = local.repo_url
    repo_branch = var.repo_branch
  })

  root_block_device {
    volume_type = "gp3"
    volume_size = 50
  }

  # 메타데이터 조회에 토큰을 요구한다(IMDSv2). 서버 안 프로그램이 속아서 자격 증명을 흘리는 공격을 막는다
  metadata_options {
    http_tokens = "required"
    # Docker 컨테이너 안에서 메타데이터를 부르면 네트워크를 한 단계 더 거친다. 1이면 컨테이너 안의 앱이 역할 자격 증명을 못 받아 S3 업로드가 실패한다
    http_put_response_hop_limit = 2
  }

  tags = { Name = each.value.name }

  lifecycle {
    # 새 Ubuntu 이미지가 나오거나 user_data를 고쳐도 이미 떠 있는 서버를 지우고 다시 만들지 않는다
    ignore_changes = [ami, user_data]
  }
}

resource "aws_eip" "server" {
  for_each = local.servers

  domain   = "vpc"
  instance = aws_instance.server[each.key].id

  tags = { Name = "${each.value.name}-eip" }

  # 인터넷 게이트웨이가 VPC에 붙기 전에는 고정 IP를 연결할 수 없다(AWS 문서 권장)
  depends_on = [aws_internet_gateway.palette]
}
