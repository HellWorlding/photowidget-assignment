#!/usr/bin/env bash
# Lightsail 시작 스크립트(첫 부팅에 root 로 한 번 실행, 또는 이미 있는 인스턴스에 ssh 로 sudo bash -s). Ubuntu 22.04·24.04.
# 설치: OpenJDK 21 JRE, Caddy. 만듦: photowidget 사용자, 폴더, systemd 유닛.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive

apt-get -o DPkg::Lock::Timeout=600 update -y
apt-get -o DPkg::Lock::Timeout=600 install -y openjdk-21-jre-headless debian-keyring debian-archive-keyring apt-transport-https curl gpg

# Caddy 공식 저장소
curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/gpg.key' | gpg --dearmor -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt' > /etc/apt/sources.list.d/caddy-stable.list
apt-get -o DPkg::Lock::Timeout=600 update -y
apt-get -o DPkg::Lock::Timeout=600 install -y caddy

# RAM 이 1.5GB 보다 작으면(micro 번들) 1GB 스왑을 만든다.
MEM_MB=$(awk '/MemTotal/{print int($2/1024)}' /proc/meminfo)
if [ "$MEM_MB" -lt 1500 ] && [ ! -f /swapfile ]; then
  fallocate -l 1G /swapfile && chmod 600 /swapfile && mkswap /swapfile >/dev/null && swapon /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
# 힙: RAM 의 절반(1GB 인스턴스면 약 450MB).
XMX_MB=$(( MEM_MB / 2 ))

id photowidget >/dev/null 2>&1 || useradd --system --home-dir /var/lib/photowidget --shell /usr/sbin/nologin photowidget

install -d -o root -m 755 /opt/photowidget
install -d -o photowidget -g photowidget -m 700 /var/lib/photowidget
install -d -o root -g root -m 700 /etc/photowidget
# 비밀값 파일: 처음엔 비어 있다. deploy/set-secrets.sh 가 채운다.
install -o root -g root -m 600 /dev/null /etc/photowidget/env

cat > /etc/systemd/system/photowidget.service <<UNIT
[Unit]
Description=PhotoWidget server
After=network-online.target
Wants=network-online.target

[Service]
User=photowidget
Group=photowidget
WorkingDirectory=/var/lib/photowidget
EnvironmentFile=/etc/photowidget/env
ExecStart=/usr/bin/java -Xmx${XMX_MB}m -jar /opt/photowidget/server.jar --app.data-dir=/var/lib/photowidget --server.address=127.0.0.1 --server.port=8080
Restart=on-failure
RestartSec=5
NoNewPrivileges=true
ProtectSystem=strict
ReadWritePaths=/var/lib/photowidget
PrivateTmp=true
# 로그는 journald (journalctl -u photowidget)
StandardOutput=journal
StandardError=journal

[Install]
WantedBy=multi-user.target
UNIT

systemctl daemon-reload
systemctl enable photowidget   # jar 가 올라오기 전이므로 시작은 deploy.sh 가 한다
systemctl enable caddy
# 로그가 디스크를 채우지 않게 journald 상한
mkdir -p /etc/systemd/journald.conf.d
printf '[Journal]\nSystemMaxUse=200M\n' > /etc/systemd/journald.conf.d/photowidget.conf
systemctl restart systemd-journald

touch /var/lib/photowidget-provisioned
