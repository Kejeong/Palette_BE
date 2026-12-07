#!/bin/bash
# 앱 서버(EC2-1)가 처음 켜질 때 root로 한 번 실행된다(cloud-init). 로그: /var/log/cloud-init-output.log
# Terraform templatefile이 repo_url·repo_branch를 채운다.
set -euo pipefail

# 고정 IP는 서버가 켜진 뒤에 붙어서, 그 전에는 인터넷이 안 된다. 될 때까지 최대 10분 기다린다
for _ in $(seq 1 120); do curl -sf --max-time 5 -o /dev/null https://github.com && break; sleep 5; done

sudo -u ubuntu git clone --branch "${repo_branch}" "${repo_url}" /home/ubuntu/palette
cd /home/ubuntu/palette

# 시간대·Docker·스왑 2GB 준비. 데이터 서버용 이름이지만 하는 일이 앱 서버에도 같다(ES용 커널 값은 앱 서버엔 영향 없음).
# SUDO_USER를 넣어야 스크립트가 ubuntu를 docker 그룹에 넣고, k3s 관리자 파일을 ubuntu가 읽게 한다
SUDO_USER=ubuntu bash infra/scripts/setup-data-server.sh
SUDO_USER=ubuntu bash infra/scripts/setup-k3s.sh
