# 팀 AWS 때 인바운드 규칙 그대로(2026-12-06 콘솔 캡처).
# 서버끼리 여는 포트는 소스를 IP가 아니라 상대 보안 그룹으로 둔다. 서버 IP가 바뀌어도 규칙을 안 고쳐도 된다.

resource "aws_security_group" "app" {
  name        = "palette-app-sg"
  description = "EC2-1 app server"
  vpc_id      = aws_vpc.palette.id

  tags = { Name = "palette-app-sg" }
}

resource "aws_security_group" "data" {
  name        = "palette-data-sg"
  description = "EC2-2 data server"
  vpc_id      = aws_vpc.palette.id

  tags = { Name = "palette-data-sg" }
}

# ---------- 앱 서버(EC2-1) ----------

locals {
  # 인터넷 전체에 여는 포트. 22는 GitHub Actions 배포가 들어오는 길이라 IP를 좁힐 수 없다(비밀번호 로그인은 꺼져 있고 키로만 들어온다)
  app_public_ports = {
    ssh   = 22
    http  = 80
    https = 443
  }

  # 데이터 서버의 alloy가 로그·지표를 보내는 포트
  app_ports_from_data = {
    loki       = 3100
    prometheus = 9090
  }

  # 앱 서버만 들어오게 여는 데이터 서버 포트
  data_ports_from_app = {
    ssh           = 22
    elasticsearch = 9200
    postgres      = 5432
    redis         = 6379
    kafka         = 9092
  }
}

resource "aws_vpc_security_group_ingress_rule" "app_public" {
  for_each = local.app_public_ports

  security_group_id = aws_security_group.app.id
  description       = each.key
  ip_protocol       = "tcp"
  from_port         = each.value
  to_port           = each.value
  cidr_ipv4         = "0.0.0.0/0"
}

resource "aws_vpc_security_group_ingress_rule" "app_from_data" {
  for_each = local.app_ports_from_data

  security_group_id            = aws_security_group.app.id
  description                  = "${each.key} from data server"
  ip_protocol                  = "tcp"
  from_port                    = each.value
  to_port                      = each.value
  referenced_security_group_id = aws_security_group.data.id
}

# ---------- 데이터 서버(EC2-2) ----------

resource "aws_vpc_security_group_ingress_rule" "data_from_app" {
  for_each = local.data_ports_from_app

  security_group_id            = aws_security_group.data.id
  description                  = "${each.key} from app server"
  ip_protocol                  = "tcp"
  from_port                    = each.value
  to_port                      = each.value
  referenced_security_group_id = aws_security_group.app.id
}

resource "aws_vpc_security_group_ingress_rule" "data_admin_ssh" {
  for_each = toset(var.admin_ssh_cidrs)

  security_group_id = aws_security_group.data.id
  description       = "admin SSH"
  ip_protocol       = "tcp"
  from_port         = 22
  to_port           = 22
  cidr_ipv4         = each.value
}

# ---------- 나가는 트래픽: 둘 다 전체 허용(팀 때 기본값) ----------
# Terraform으로 만든 보안 그룹은 콘솔과 달리 기본 아웃바운드 규칙이 없어서 직접 넣는다

resource "aws_vpc_security_group_egress_rule" "all" {
  for_each = {
    app  = aws_security_group.app.id
    data = aws_security_group.data.id
  }

  security_group_id = each.value
  ip_protocol       = "-1"
  cidr_ipv4         = "0.0.0.0/0"
}
