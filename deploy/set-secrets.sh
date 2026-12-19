#!/usr/bin/env bash
# 캡틴이 직접 실행한다. 키·접근 코드를 화면에 보이지 않게 받아 서버의 /etc/photowidget/env 를 통째로 다시 쓰고 재시작한다.
# 값은 명령 인자·셸 기록·파일에 남기지 않고 ssh 의 표준입력으로만 보낸다. (이 파일에 값을 적지 않는다)
# 사용: ./set-secrets.sh <SSH-키-경로> [인스턴스이름]
set -euo pipefail

KEY="${1:?사용: ./set-secrets.sh <SSH-키-경로> [인스턴스이름]}"
NAME="${2:-photowidget-demo}"
REGION="ap-northeast-2"

ask() { # 변수이름 안내 → 변수에 저장(화면에 에코 없음)
  local v
  read -r -s -p "$2: " v; echo >&2
  case "$v" in *$'\r'*) echo "줄바꿈이 들어 있다" >&2; exit 1;; esac
  printf -v "$1" '%s' "$v"
}

ask OPENAI_API_KEY "OPENAI_API_KEY (비우면 이미지는 가짜 공급자)"
ask ANTHROPIC_API_KEY "ANTHROPIC_API_KEY (비우면 브리프·분류는 가짜 공급자)"
ask ACCESS_CODE "데모 접근 코드 (비우면 무작위로 만든다)"
ask DAILY_IMAGE "하루 이미지 호출 상한 (비우면 60)"
ask DAILY_LLM "하루 LLM 호출 상한 (비우면 300)"

if [ -z "$ACCESS_CODE" ]; then
  ACCESS_CODE="$(LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 24)"
  echo "만든 접근 코드(지금 한 번만 보인다. 앱에 입력할 값): $ACCESS_CODE" >&2
fi
: "${DAILY_IMAGE:=60}"
: "${DAILY_LLM:=300}"
case "$DAILY_IMAGE$DAILY_LLM" in *[!0-9]*) echo "상한은 숫자여야 한다" >&2; exit 1;; esac

IP="$(aws lightsail get-static-ip --region "$REGION" --static-ip-name "${NAME}-ip" --query 'staticIp.ipAddress' --output text)"

{
  printf 'APP_SECURITY_ACCESS_CODE=%s\n' "$ACCESS_CODE"
  printf 'APP_LIMITS_DAILY_IMAGE_CALLS=%s\n' "$DAILY_IMAGE"
  printf 'APP_LIMITS_DAILY_LLM_CALLS=%s\n' "$DAILY_LLM"
  if [ -n "$OPENAI_API_KEY" ]; then
    printf 'OPENAI_API_KEY=%s\n' "$OPENAI_API_KEY"
    printf 'APP_PROVIDERS_IMAGE=real\n'
  fi
  if [ -n "$ANTHROPIC_API_KEY" ]; then
    printf 'ANTHROPIC_API_KEY=%s\n' "$ANTHROPIC_API_KEY"
    printf 'APP_PROVIDERS_BRIEF=real\n'
    printf 'APP_PROVIDERS_CLASSIFIER=real\n'
  fi
} | ssh -i "$KEY" -o StrictHostKeyChecking=accept-new "ubuntu@${IP}" \
  'sudo sh -c "umask 077; cat > /etc/photowidget/env" && sudo chmod 600 /etc/photowidget/env && sudo systemctl restart photowidget'

echo "저장하고 재시작했다. 확인: curl -s https://${IP//./-}.sslip.io/api/health"
