# 앱 서버(EC2-1)에 붙이는 역할. market-service의 S3 클라이언트가 액세스 키 없이 이 역할로 버킷에 접근한다(ProductS3ClientConfig).
# 앱이 하는 일(사진 올리기·지우기)만 허용한다. 읽기는 버킷 공개 주소로 하므로 넣지 않는다.

resource "aws_iam_role" "app" {
  name = "palette-app-server"

  # EC2만 이 역할을 쓸 수 있다
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "ec2.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

resource "aws_iam_role_policy" "app_product_images" {
  name = "product-images-write"
  role = aws_iam_role.app.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["s3:PutObject", "s3:DeleteObject"]
      Resource = "${aws_s3_bucket.product_images.arn}/products/*"
    }]
  })
}

# EC2에 역할을 붙이려면 인스턴스 프로필로 감싸야 한다
resource "aws_iam_instance_profile" "app" {
  name = "palette-app-server"
  role = aws_iam_role.app.name
}
