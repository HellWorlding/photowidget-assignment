# 배포 (AWS Lightsail 1대, Docker 없음)

구성: Ubuntu 24.04 LTS 1대 + systemd(앱) + Caddy(자동 HTTPS, 리버스 프록시). 데이터(H2 파일·사진·생성 이미지)는 서버의 `/var/lib/photowidget` 에 남는다.
주소는 고정 IP 로 만든 `https://<IP를-대시로>.sslip.io`(예: `https://3-35-1-2.sslip.io`) 이다. 도메인을 사지 않아도 된다.

선택한 사양(`aws lightsail get-blueprints`·`get-bundles --region ap-northeast-2` 로 확인한 값):
- 블루프린트 `ubuntu_24_04`(Ubuntu 24.04 LTS)
- 번들 `small_3_0`: RAM 2GB, vCPU 2, SSD 60GB, 전송 3TB, **월 12달러**(공개 IPv4 포함). `-Xmx1g` 로 돌린다. 더 싼 `micro_3_0`(RAM 1GB, 월 7달러)도 있지만 Spring Boot + Caddy 에 여유가 없다.
- 고정 IP 는 인스턴스에 붙어 있는 동안 무료. 하루 약 0.4달러(서버 비용)이고, 키(OpenAI·Anthropic) 사용 한도는 별도로 `set-secrets.sh` 의 하루 호출 상한이 막는다.

필요한 것: `aws` CLI(Lightsail 권한이 있는 프로필 로그인 완료), `ssh`·`scp`·`curl`, JDK 21(로컬 빌드). 아래 명령은 저장소 루트에서 실행한다.

## 1. 처음 만들기
```bash
./deploy/create-instance.sh            # 이름을 바꾸려면 ./deploy/create-instance.sh 내이름
```
인스턴스, 고정 IP, 방화벽(22·80·443)을 만들고 첫 부팅 때 `user-data.sh` 가 Java·Caddy·systemd 유닛을 설치한다. 고정 IP 가 출력된다.

SSH 키(Lightsail 기본 키)를 받아 둔다(한 번만):
```bash
aws lightsail download-default-key-pair --region ap-northeast-2 --query privateKeyBase64 --output text > ~/.ssh/lightsail-seoul.pem
chmod 600 ~/.ssh/lightsail-seoul.pem
```
(출력이 `\n` 이 글자로 들어 있으면 `printf '%b' "$(cat ~/.ssh/lightsail-seoul.pem)" > ~/.ssh/lightsail-seoul.pem` 으로 풀어 준다. 이 파일은 커밋하지 않는다.)

## 2. 비밀값 넣기
```bash
./deploy/set-secrets.sh ~/.ssh/lightsail-seoul.pem
```
`OPENAI_API_KEY`, `ANTHROPIC_API_KEY`, 접근 코드, 하루 이미지·LLM 호출 상한을 차례로 묻는다(공급자는 키가 있으면 자동으로 진짜가 된다)(입력은 화면에 보이지 않는다). 값은 ssh 표준입력으로만 가서 서버의 `/etc/photowidget/env`(root 소유, 권한 600)에 저장된다. 접근 코드를 비우면 무작위 값을 만들어 **지금 화면에만 한 번** 보여 주니 적어 둔다. 키를 비워 두면 그 공급자는 가짜(fake)로 돈다. 이 단계는 `deploy.sh` 뒤에 해도 된다(서비스를 재시작한다). 파일을 통째로 다시 쓰므로 바꿀 때는 모든 항목을 다시 넣는다.

## 3. 배포
```bash
./deploy/deploy.sh ~/.ssh/lightsail-seoul.pem
```
`./gradlew bootJar` → 서버 첫 설치 완료 대기 → jar 와 Caddyfile 업로드 → 서비스 재시작 → `/api/health` 가 200 이 될 때까지 대기 → 공개 주소 출력. 코드를 바꾼 뒤 다시 배포할 때도 같은 명령이다.

## 4. 확인
```bash
curl -s https://<IP-대시>.sslip.io/api/health          # {"ok":true}
ssh -i ~/.ssh/lightsail-seoul.pem ubuntu@<IP> 'sudo journalctl -u photowidget -n 50 --no-pager'
```
앱의 서버 주소를 `https://<IP-대시>.sslip.io` 로, 접근 코드를 2단계 값으로 설정한다(릴리스 빌드는 HTTPS 만 쓴다).

업로드 원본 사진은 24시간 뒤 서버에서 지워진다(`app.retention.photo-hours`). 생성된 캐릭터 이미지와 DB 는 남는다. 백업은 이 MVP 에 없다.

## 5. 지우기
```bash
./deploy/destroy.sh                    # 이름을 입력해 확인한 뒤 인스턴스와 고정 IP 삭제. 서버의 데이터도 사라진다
```

## 파일
| 파일 | 하는 일 |
|---|---|
| `create-instance.sh` | 인스턴스·고정 IP·방화벽 생성 |
| `user-data.sh` | 첫 부팅 설치(Java 21, Caddy, 사용자, 폴더, systemd) |
| `Caddyfile` | HTTPS·프록시·업로드 16MB. 접속 로그를 켜지 않아 쿼리·헤더(접근 코드)가 남지 않는다 |
| `deploy.sh` | 빌드·업로드·재시작·상태 확인 |
| `set-secrets.sh` | 비밀값 입력(화면 비표시, 표준입력 전송) |
| `destroy.sh` | 삭제 |

서버 안 배치: jar `/opt/photowidget/server.jar`, 데이터 `/var/lib/photowidget`(700), 비밀값 `/etc/photowidget/env`(600), 유닛 `photowidget.service`, 로그 journald(상한 200MB).

## 알려진 한계
- 앱이 재시작 중일 때 Caddy 오류 로그에 요청 헤더(접근 코드)가 남는지 확인하지 못했다. 데모가 끝나면 `set-secrets.sh` 로 접근 코드를 바꾼다.
- 22 포트는 전체 인터넷에 열려 있다(Lightsail 기본, 키 인증만 허용).
