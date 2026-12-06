# 팀 AWS 때와 같은 대역: VPC 10.0.0.0/16, 퍼블릭 서브넷 10.0.0.0/20 하나(ap-northeast-2a)에 서버 2대.
# 두 서버가 같은 서브넷이라 사설 IP(10.0.x.x)로 바로 통한다.

resource "aws_vpc" "palette" {
  cidr_block           = "10.0.0.0/16"
  enable_dns_support   = true
  enable_dns_hostnames = true

  tags = { Name = "palette-vpc" }
}

resource "aws_subnet" "public" {
  vpc_id            = aws_vpc.palette.id
  cidr_block        = "10.0.0.0/20"
  availability_zone = "${var.region}a"

  tags = { Name = "palette-public-subnet" }
}

resource "aws_internet_gateway" "palette" {
  vpc_id = aws_vpc.palette.id

  tags = { Name = "palette-igw" }
}

# 서브넷의 바깥 방향 트래픽을 인터넷 게이트웨이로 보낸다(패키지 설치·git clone·외부 접속)
resource "aws_route_table" "public" {
  vpc_id = aws_vpc.palette.id

  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.palette.id
  }

  tags = { Name = "palette-public-rt" }
}

resource "aws_route_table_association" "public" {
  subnet_id      = aws_subnet.public.id
  route_table_id = aws_route_table.public.id
}
