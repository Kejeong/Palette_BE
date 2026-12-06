#!/bin/bash
# 데이터 서버(EC2-2)가 처음 켜질 때 root로 한 번 실행된다(cloud-init). 로그: /var/log/cloud-init-output.log
# Terraform templatefile이 repo_url·repo_branch를 채운다.
set -euo pipefail

sudo -u ubuntu git clone --branch "${repo_branch}" "${repo_url}" /home/ubuntu/palette
cd /home/ubuntu/palette

# 시간대·Docker·스왑·ES 커널 설정. SUDO_USER를 넣어야 ubuntu가 sudo 없이 docker를 쓴다
SUDO_USER=ubuntu bash infra/scripts/setup-data-server.sh
