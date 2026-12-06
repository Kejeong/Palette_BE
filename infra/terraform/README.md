# 팔레트 AWS 서버 다시 만들기 (Terraform)

팀 AWS(2026-12 종료) 때와 같은 구성을 **자기 AWS 계정**에 만든다. 누구나 자기 계정으로 따로 띄울 수 있다.

| 만드는 것 | 값 |
| --- | --- |
| 네트워크 | VPC 10.0.0.0/16, 퍼블릭 서브넷 10.0.0.0/20 (서울 2a), 인터넷 게이트웨이 |
| EC2-1 앱 서버 | t3.large, Ubuntu 26.04, gp3 50GB, 사설 IP 10.0.1.122, 고정 IP, 처음 켜질 때 Docker·k3s 설치 |
| EC2-2 데이터 서버 | t3.medium, Ubuntu 26.04, gp3 50GB, 사설 IP 10.0.9.187, 고정 IP, 처음 켜질 때 Docker·ES 커널 설정 |
| 보안 그룹 | 앱: 22·80·443 공개, 3100·9090은 데이터 서버에서만 / 데이터: 22·9200·5432·6379·9092는 앱 서버에서만, 22는 내 IP에서도 |
| S3 상품 이미지 버킷 | `palette-product-images-<계정ID>`, `products/*`만 공개 읽기 |
| IAM 역할 (앱 서버) | 위 버킷 `products/*`에 올리기·지우기만. market-service가 액세스 키 없이 쓴다 |

비용(서울, 부가세 포함 대략): 켜 두면 서버 2대 합쳐 1시간에 약 250원 + 디스크·고정 IP 월 약 26,000원. **다 쓰면 `terraform destroy`로 지워야 0원이다.**

## 여러 명이 쓸 때

- 리소스는 **각자 계정 안에** 생긴다. 같은 이름·같은 사설 IP라도 계정이 다르면 서로 부딪히지 않는다.
- 상태 파일(`terraform.tfstate`, 무엇을 만들었는지 기록)은 각자 PC에 생기고 git에 올리지 않는다.
- 겹치는 것은 계정 밖에 있는 것뿐이다.
  - 도메인 `palette-shop.duckdns.org`는 IP 하나만 가리킨다. 다른 사람은 IP로 접속하거나 자기 duckdns 주소를 쓴다.
  - GitHub Actions 배포는 저장소 시크릿에 적힌 서버 한 곳으로만 간다.
- `.env`(비밀값)와 DB 덤프는 git에 없다. 필요하면 관리하는 사람에게 따로 받는다.

## 준비 (처음 한 번)

1. Terraform 설치: `winget install Hashicorp.Terraform` → 새 터미널에서 `terraform -version`
2. AWS CLI에 내 계정 등록: `aws configure --profile palette` (IAM 사용자 액세스 키. 키는 절대 git에 넣지 않는다)
   - 이 사용자는 EC2·VPC·S3·IAM(역할 만들기)을 다룰 수 있어야 한다. 개인 계정이면 `AdministratorAccess`가 가장 간단하다.
3. SSH 키 준비. 팀 때 pem이 있으면 공개키만 뽑는다(그러면 기존 pem으로 그대로 접속된다).

   ```powershell
   ssh-keygen -y -f $HOME\.ssh\team02-palette-key-pair.pem > $HOME\.ssh\team02-palette-key-pair.pub
   ```

   pem이 없으면 새로 만든다: `ssh-keygen -t ed25519 -f $HOME\.ssh\palette`

4. 값 파일 만들기: `terraform.tfvars.example`을 `terraform.tfvars`로 복사하고 내 IP·공개키 경로·프로필을 채운다.

## 띄우기

```powershell
cd infra/terraform
terraform init
terraform plan     # 무엇이 생기는지 미리 본다
terraform apply    # yes 입력. 끝나면 공인 IP가 출력된다
```

서버가 켜진 뒤 Docker·k3s 설치에 5~10분 걸린다. 끝났는지 보기:

```bash
ssh -i <pem> ubuntu@<IP> 'tail -5 /var/log/cloud-init-output.log; cloud-init status'
# status: done 이면 끝
```

## 앱 올리기

사설 IP가 팀 때와 같아서 `.env`를 고치지 않고 그대로 쓴다.

1. 데이터 서버: `.env` 올리고 데이터 컨테이너 띄우기

   ```powershell
   scp -i <pem> <백업 폴더>\ec2-2.env ubuntu@<데이터 서버 IP>:palette/infra/.env
   ```

   ```bash
   cd ~/palette && docker compose -f infra/compose.data.yaml up -d --build
   ```

2. 데이터 서버: DB 덤프 넣기(postgres가 healthy가 된 뒤). `already exists` 몇 줄은 초기화 스크립트가 계정을 먼저 만들어서 나는 것이라 괜찮다.

   ```bash
   gunzip -c palette-db-YYYYMMDD.sql.gz | docker exec -i palette-postgres psql -U <DB_USERNAME> -d postgres
   ```

3. 상품 사진 올리기: 백업 폴더의 `s3` 폴더를 새 버킷에 그대로 올린다(PC에서). DB의 `product_image`는 경로만 저장해서 고칠 필요가 없다.

   ```powershell
   aws s3 sync <백업 폴더>\s3 s3://<product_image_s3_bucket 출력값>/ --profile <프로필>
   ```

   AI 추천 테이블은 전체 주소를 저장하므로 데이터 서버에서 주소 앞부분만 바꾼다.

   ```bash
   docker exec -i palette-postgres psql -U <DB_USERNAME> -d palette -c \
     "UPDATE ai.recommend_product SET thumbnail_url = replace(thumbnail_url, 'https://team02-palette-dev-product-images.s3.ap-northeast-2.amazonaws.com', '<product_image_s3_base_url 출력값>');"
   ```

4. 앱 서버: `.env`의 이미지 저장소 값을 새 버킷으로 바꿔 올리고 배포

   ```text
   PRODUCT_IMAGE_STORAGE=s3
   PRODUCT_IMAGE_S3_BUCKET=<product_image_s3_bucket 출력값>
   PRODUCT_IMAGE_S3_BASE_URL=<product_image_s3_base_url 출력값>
   ```

   ```powershell
   scp -i <pem> <백업 폴더>\ec2-1.env ubuntu@<앱 서버 IP>:palette/infra/.env
   ```

   ```bash
   # 처음엔 바뀐 앱만이 아니라 전부 빌드한다
   cd ~/palette && DEPLOY_ALL=1 bash infra/scripts/deploy.sh
   ```

   nginx 설정이 Let's Encrypt 인증서(`/etc/letsencrypt`)를 읽으므로, 인증서가 없으면 nginx가 안 뜰 수 있다. 그때는 5번을 먼저 한다.

5. 도메인·HTTPS(쓸 때만): duckdns에서 IP를 앱 서버 IP로 바꾸고, Let's Encrypt 인증서를 새로 받는다(`infra/scripts/renew-cert.sh` 참고).

6. GitHub Actions 자동 배포 연결(쓸 때만): 새 서버에는 배포 키가 등록돼 있지 않아 develop에 머지해도 자동 배포가 접속 실패로 끝난다. 수동 배포(3·4번의 `deploy.sh`)는 이것 없이도 된다.
   - **저장소 Secrets는 팀 전체가 하나를 같이 쓴다.** 바꾸면 자동 배포가 그 서버 한 곳으로만 가므로, 바꾸기 전에 팀에 알린다.

   앱 서버의 `~/.ssh/authorized_keys`에 배포 전용 공개키를 한 줄 추가한다. 이 키로 들어오면 `deploy-remote.sh`만 실행되게 묶는다(키가 새도 develop 커밋 배포 말고는 못 한다).

   ```bash
   echo 'command="bash ~/palette/infra/scripts/deploy-remote.sh",no-pty,no-port-forwarding,no-agent-forwarding,no-X11-forwarding <배포 공개키 한 줄>' >> ~/.ssh/authorized_keys
   ```

   - 배포 공개키는 Secrets의 `EC2_SSH_KEY`(비밀키)와 짝인 키다. 짝을 모르면 새로 만들고(`ssh-keygen -t ed25519 -f palette_deploy`) 비밀키를 `EC2_SSH_KEY`에 새로 넣는다.

   GitHub 저장소 → Settings → Secrets and variables → Actions에서 서버 주소와 지문을 바꾼다.

   | Secret | 넣을 값 |
   | --- | --- |
   | `EC2_HOST` | `app_public_ip` 출력값(또는 duckdns 주소) |
   | `EC2_USER` | `ubuntu` |
   | `EC2_KNOWN_HOSTS` | PC에서 `ssh-keyscan -t ed25519 <앱 서버 IP>`를 실행한 결과 한 줄 |

   확인: Actions 탭에서 마지막 Deploy 실행을 Re-run 해서 성공하는지 본다.

## 다 쓰면

사진 버킷은 실수로 사진을 날리지 않게, 비어 있지 않으면 destroy가 멈춘다. 사진을 백업했으면 비우고 지운다.

```powershell
aws s3 sync s3://<버킷>/ <백업 폴더>\s3 --profile <프로필>   # 새로 올라온 사진까지 받아 두기
aws s3 rm s3://<버킷>/ --recursive --profile <프로필>
terraform destroy   # yes 입력. 서버·디스크·고정 IP·네트워크·버킷·역할이 전부 지워진다
```

DB에 남길 데이터가 있으면 지우기 전에 덤프를 받는다:

```bash
docker exec palette-postgres sh -c 'pg_dumpall -U "$POSTGRES_USER"' | gzip > ~/palette-db-$(date +%Y%m%d).sql.gz
```
