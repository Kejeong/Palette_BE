# 상품 이미지 버킷. market-service가 products/{상품ID}/{UUID}.확장자로 올리고, 브라우저는 공개 주소로 바로 읽는다(팀 버킷과 같은 방식).
# 버킷 이름은 전 세계에서 하나뿐이어야 해서 계정 ID를 붙인다. 여러 명이 각자 계정에 만들어도 겹치지 않는다.

data "aws_caller_identity" "current" {}

resource "aws_s3_bucket" "product_images" {
  bucket = "palette-product-images-${data.aws_caller_identity.current.account_id}"

  # destroy 때 사진이 남아 있으면 버킷을 지우지 않고 멈춘다. 실수로 사진을 날리지 않게 하려는 것이다(README "다 쓰면" 참고)
  force_destroy = false

  tags = { Name = "palette-product-images" }
}

# 기본값은 공개를 전부 막는다. 아래 버킷 정책(products/* 공개 읽기)만 쓸 수 있게 정책 쪽 차단만 푼다. ACL로 공개하는 길은 계속 막는다
resource "aws_s3_bucket_public_access_block" "product_images" {
  bucket = aws_s3_bucket.product_images.id

  block_public_acls       = true
  ignore_public_acls      = true
  block_public_policy     = false
  restrict_public_buckets = false
}

# 누구나 상품 이미지(products/*)를 읽을 수 있다. 목록 보기·쓰기·지우기는 열지 않는다
resource "aws_s3_bucket_policy" "product_images_public_read" {
  bucket = aws_s3_bucket.product_images.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "PublicReadProductImages"
      Effect    = "Allow"
      Principal = "*"
      Action    = "s3:GetObject"
      Resource  = "${aws_s3_bucket.product_images.arn}/products/*"
    }]
  })

  # 차단 설정이 먼저 풀려야 공개 정책을 넣을 수 있다
  depends_on = [aws_s3_bucket_public_access_block.product_images]
}
