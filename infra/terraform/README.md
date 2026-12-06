# 팔레트 AWS 서버 다시 만들기 (Terraform)

팀 AWS(2026-12 종료) 때와 같은 구성을 **자기 AWS 계정**에 만든다. 누구나 자기 계정으로 따로 띄울 수 있다.

| 만드는 것 | 값 |
| --- | --- |
| 네트워크 | VPC 10.0.0.0/16, 퍼블릭 서브넷 10.0.0.0/20 (서울 2a), 인터넷 게이트웨이 |
| EC2-1 앱 서버 | t3.large, Ubuntu 26.04, gp3 50GB, 사설 IP 10.0.1.122, 고정 IP, 처음 켜질 때 Docker·k3s 설치 |
| EC2-2 데이터 서버 | t3.medium, Ubuntu 26.04, gp3 50GB, 사설 IP 10.0.9.187, 고정 IP, 처음 켜질 때 Docker·ES 커널 설정 |
| 보안 그룹 | 앱: 22·80·443 공개, 3100·9090은 데이터 서버에서만 / 데이터: 22·9200·5432·6379·9092는 앱 서버에서만, 22는 내 IP에서도 |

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

3. 앱 서버: `.env` 올리고 배포

   ```powershell
   scp -i <pem> <백업 폴더>\ec2-1.env ubuntu@<앱 서버 IP>:palette/infra/.env
   ```

   ```bash
   # 처음엔 바뀐 앱만이 아니라 전부 빌드한다
   cd ~/palette && DEPLOY_ALL=1 bash infra/scripts/deploy.sh
   ```

   nginx 설정이 Let's Encrypt 인증서(`/etc/letsencrypt`)를 읽으므로, 인증서가 없으면 nginx가 안 뜰 수 있다. 그때는 4번을 먼저 한다.

4. 도메인·HTTPS(쓸 때만): duckdns에서 IP를 앱 서버 IP로 바꾸고, Let's Encrypt 인증서를 새로 받는다(`infra/scripts/renew-cert.sh` 참고).

## 다 쓰면

```powershell
terraform destroy   # yes 입력. 서버·디스크·고정 IP·네트워크가 전부 지워진다
```

DB에 남길 데이터가 있으면 지우기 전에 덤프를 받는다:

```bash
docker exec palette-postgres sh -c 'pg_dumpall -U "$POSTGRES_USER"' | gzip > ~/palette-db-$(date +%Y%m%d).sql.gz
```
