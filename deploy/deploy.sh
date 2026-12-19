#!/usr/bin/env bash
# jar 를 빌드해 올리고 서비스를 재시작한다.
# 사용: ./deploy.sh <SSH-키-경로> [인스턴스이름]   (이름 기본 photowidget-server)
set -euo pipefail

KEY="${1:?사용: ./deploy.sh <SSH-키-경로> [인스턴스이름]}"
NAME="${2:-photowidget-server}"
REGION="ap-northeast-2"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SERVER_DIR="${HERE}/../server"

IP="$(aws lightsail get-static-ip --region "$REGION" --static-ip-name "${NAME}-ip" --query 'staticIp.ipAddress' --output text)"
HOST="${IP//./-}.sslip.io"
SSH=(ssh -i "$KEY" -o StrictHostKeyChecking=accept-new -o ConnectTimeout=10 "ubuntu@${IP}")
SCP=(scp -i "$KEY" -o StrictHostKeyChecking=accept-new)

echo "빌드 중"
(cd "$SERVER_DIR" && ./gradlew bootJar -q)
JAR="$(find "$SERVER_DIR/build/libs" -name 'server-*.jar' ! -name '*-plain.jar' | head -n 1)"
[ -f "$JAR" ] || { echo "jar 를 찾지 못했다" >&2; exit 1; }

echo "서버 첫 설치가 끝나길 기다리는 중(처음 한 번 몇 분)"
for _ in $(seq 1 60); do
  if "${SSH[@]}" 'test -f /var/lib/photowidget-provisioned' 2>/dev/null; then break; fi
  sleep 10
done
"${SSH[@]}" 'test -f /var/lib/photowidget-provisioned' || { echo "설치가 10분 안에 끝나지 않았다" >&2; exit 1; }

echo "올리는 중"
"${SCP[@]}" "$JAR" "ubuntu@${IP}:/tmp/server.jar"
sed "s/__HOST__/${HOST}/" "${HERE}/Caddyfile" | "${SSH[@]}" 'sudo tee /etc/caddy/Caddyfile >/dev/null'
"${SSH[@]}" 'sudo chown root:root /tmp/server.jar && sudo chmod 644 /tmp/server.jar && sudo mv /tmp/server.jar /opt/photowidget/server.jar && sudo systemctl restart photowidget && (sudo systemctl reload caddy || sudo systemctl restart caddy)'

echo "상태 확인 대기 중(인증서 발급에 1분쯤 걸릴 수 있다)"
for _ in $(seq 1 60); do
  if [ "$(curl -s -o /dev/null -w '%{http_code}' "https://${HOST}/api/health" || true)" = "200" ]; then
    echo "공개 주소: https://${HOST}"
    exit 0
  fi
  sleep 5
done
echo "5분 안에 /api/health 가 200 이 되지 않았다. 'ssh ... journalctl -u photowidget -n 100' 로 확인하라." >&2
exit 1
