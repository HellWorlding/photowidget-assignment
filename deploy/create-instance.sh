#!/usr/bin/env bash
# Lightsail 인스턴스·고정 IP·방화벽을 만든다. 처음 한 번만 캡틴이 실행한다.
# 사용: ./create-instance.sh [인스턴스이름]   (기본 photowidget-server)
set -euo pipefail

NAME="${1:-photowidget-server}"
REGION="ap-northeast-2"
ZONE="${REGION}a"
BLUEPRINT="ubuntu_24_04"   # Ubuntu 24.04 LTS (get-blueprints 로 확인)
BUNDLE="small_3_0"         # RAM 2GB, vCPU 2, SSD 60GB, 월 12달러 (get-bundles 로 확인)
IP_NAME="${NAME}-ip"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

aws lightsail create-instances --region "$REGION" --instance-names "$NAME" \
  --availability-zone "$ZONE" --blueprint-id "$BLUEPRINT" --bundle-id "$BUNDLE" \
  --user-data "file://${HERE}/user-data.sh" >/dev/null
echo "인스턴스 만드는 중: $NAME"

state=""
for _ in $(seq 1 60); do
  state="$(aws lightsail get-instance-state --region "$REGION" --instance-name "$NAME" --query 'state.name' --output text 2>/dev/null || true)"
  [ "$state" = "running" ] && break
  sleep 5
done
[ "$state" = "running" ] || { echo "인스턴스가 5분 안에 running 이 되지 않았다. 콘솔에서 확인하라." >&2; exit 1; }

aws lightsail allocate-static-ip --region "$REGION" --static-ip-name "$IP_NAME" >/dev/null
aws lightsail attach-static-ip --region "$REGION" --static-ip-name "$IP_NAME" --instance-name "$NAME" >/dev/null

# 포트 목록을 통째로 바꾼다: 22(SSH), 80(인증서 발급·리다이렉트), 443(HTTPS).
aws lightsail put-instance-public-ports --region "$REGION" --instance-name "$NAME" \
  --port-infos fromPort=22,toPort=22,protocol=tcp fromPort=80,toPort=80,protocol=tcp fromPort=443,toPort=443,protocol=tcp >/dev/null

IP="$(aws lightsail get-static-ip --region "$REGION" --static-ip-name "$IP_NAME" --query 'staticIp.ipAddress' --output text)"
echo "고정 IP: $IP"
echo "공개 주소(배포 뒤): https://${IP//./-}.sslip.io"
echo "다음: README 의 '배포' 단계(첫 부팅 설치에 몇 분 걸린다. deploy.sh 가 끝날 때까지 기다린다)."
