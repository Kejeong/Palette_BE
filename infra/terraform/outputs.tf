output "app_public_ip" {
  description = "앱 서버(EC2-1) 공인 IP. duckdns와 GitHub Actions 배포 주소에 넣는다"
  value       = aws_eip.server["app"].public_ip
}

output "data_public_ip" {
  description = "데이터 서버(EC2-2) 공인 IP"
  value       = aws_eip.server["data"].public_ip
}

output "ssh_app" {
  description = "앱 서버 접속"
  value       = "ssh -i <pem 경로> ubuntu@${aws_eip.server["app"].public_ip}"
}

output "ssh_data" {
  description = "데이터 서버 접속(admin_ssh_cidrs에 넣은 IP에서)"
  value       = "ssh -i <pem 경로> ubuntu@${aws_eip.server["data"].public_ip}"
}
