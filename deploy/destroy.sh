#!/usr/bin/env bash
# 인스턴스와 고정 IP 를 지운다(데이터·사진·DB 도 함께 사라진다). 캡틴이 직접 실행한다.
# 사용: ./destroy.sh [인스턴스이름]
set -euo pipefail

NAME="${1:-photowidget-server}"
REGION="ap-northeast-2"

echo "지울 것: 인스턴스 '$NAME' 과 고정 IP '${NAME}-ip' (서버의 DB·사진·생성 이미지가 모두 사라진다)"
read -r -p "계속하려면 인스턴스 이름을 그대로 입력: " answer
[ "$answer" = "$NAME" ] || { echo "취소했다."; exit 1; }

aws lightsail release-static-ip --region "$REGION" --static-ip-name "${NAME}-ip"
aws lightsail delete-instance --region "$REGION" --instance-name "$NAME"
echo "지웠다. 콘솔에서 남은 자원이 없는지 확인하라."
