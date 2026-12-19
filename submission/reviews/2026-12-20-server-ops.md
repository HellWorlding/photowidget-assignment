# 검토: 배포 준비물·사진 자동 삭제 (feat/server/ops)

대상: `git diff main...HEAD` (89ac2a7, 9d6b8bf, 4f5f827). 사양: docs/api-contract.md 2.2·2.4·2.14, docs/design.md, CLAUDE.md. 구현자 보고서는 보지 않았다.

## 차단

### B1. set-secrets.sh:226 — 접근 코드를 비우면 스크립트가 아무 말 없이 죽는다
- 문제: `ACCESS_CODE="$(LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 24)"` 는 `set -o pipefail` 아래에서 `head` 가 닫은 뒤 `tr` 가 SIGPIPE(141)로 끝나 파이프라인 전체가 141 이 되고, `set -e` 로 즉시 종료된다. 오류 문구 없이 끝나고 env 파일도 안 써진다.
- 근거: 같은 셸 옵션으로 그 줄만 돌려 봤다 → `exit=141`, 다음 줄(echo) 도달 못 함. README 2단계가 "비우면 무작위 값을 만든다" 를 기본 흐름으로 안내한다.
- 재현: `./deploy/set-secrets.sh key.pem` → 접근 코드 질문에 Enter.
- 제안: `ACCESS_CODE="$(LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 24 || true)"` 뒤 길이 24 확인, 또는 `openssl rand -hex 12` / `od` 사용.

### B2. set-secrets.sh:243-247 — Anthropic 키를 넣으면 서버가 뜨지 않는다(진짜 Brief·분류 구현 없음)
- 문제: 키가 있으면 `APP_PROVIDERS_BRIEF=real`, `APP_PROVIDERS_CLASSIFIER=real` 을 쓴다. 이 브랜치와 main, `feat/server/llm`(main 대비 diff 없음) 어디에도 `havingValue="real"` 인 BriefGenerator·CommentClassifier 빈이 없다(Fakes.kt:95,106 은 `fake`/미설정일 때만). → 빈 없음으로 기동 실패, `Restart=on-failure` 재시작 반복, `/api/health` 도 죽는다.
- 재현: Anthropic 키를 넣고 set-secrets 실행(직후 재시작) 또는 그 뒤 deploy.sh → 5분 대기 후 실패.
- 같은 문제(이미지): `APP_PROVIDERS_IMAGE=real`(241) 도 이 브랜치 기준 구현 없음. `feat/server/image` 가 먼저 병합되면 해결(그 브랜치는 `auto` 기본 + real 구현). 병합 순서 의존.
- 제안: 진짜 LLM 공급자가 병합되기 전에는 `APP_PROVIDERS_BRIEF/CLASSIFIER` 를 쓰지 않는다(키만 쓰거나 image 처럼 `auto` 로). 병합 순서를 image → ops 로 못박는다.

## 중요

### M1. set-secrets.sh:223,238 / deploy/README.md:29 — 하루 LLM 호출 상한이 서버에서 읽히지 않는다
- `APP_LIMITS_DAILY_LLM_CALLS` 를 쓰지만 서버 어디에도 `app.limits.daily-llm-calls` 가 없다(grep 0건, 이미지 상한만 있음). README 는 "키 사용 한도는 set-secrets 의 하루 호출 상한이 막는다" 고 적어 Anthropic 비용 상한이 있는 것처럼 보인다. 사용자가 승인한 "하루 LLM 호출 상한(기본 300)" 이 구현되지 않은 상태에서 거짓 보장(CLAUDE.md 절대 규칙: 구현 안 한 것을 했다고 쓰지 않는다).
- 제안: 상한 구현 조각이 병합될 때까지 README 문구를 "이미지 호출만 상한, LLM 상한은 미구현" 으로 고치거나 LLM 키 입력을 막는다.

### M2. Caddyfile:2, README.md:77 — "접근 코드가 로그에 남지 않는다" 는 단정이 근거 부족(확인 필요)
- access log 는 기본 꺼짐이 맞다. 그러나 reverse_proxy 가 업스트림 실패(예: deploy.sh·set-secrets.sh 의 재시작 중 502 "connection refused")를 낼 때 `http.log.error` 로거가 ERROR 로 요청 객체(헤더 포함)를 남기는 것으로 알고 있다. Caddy 가 기본으로 가리는 헤더는 Cookie·Authorization 계열뿐이라 `X-Demo-Access-Code` 는 그대로 journald 에 남는다(ubuntu 사용자는 adm 그룹이라 읽을 수 있음).
- 확인: 서버에서 앱을 멈추고 헤더를 붙여 요청한 뒤 `journalctl -u caddy | grep -i x-demo`.
- 제안: 확인되면 전역 `log { exclude http.log.error }` 또는 오류 로그 레벨 조정, 혹은 `handle_errors` 로 처리. 최소한 문서의 단정을 내린다.

### M3. user-data.sh:264-271 — 첫 부팅 apt 잠금 경합 시 설치가 중단되고 복구 경로가 없다(확인 필요)
- Ubuntu 첫 부팅에는 apt-daily/unattended-upgrades 가 돌 수 있다. `apt-get` 이 잠금을 기다리지 않고 실패하면 `set -e` 로 스크립트가 끝나 `/var/lib/photowidget-provisioned` 가 안 생기고, deploy.sh 는 10분 뒤 "설치가 끝나지 않았다" 로만 끝난다(재실행 방법 안내 없음).
- 제안: `apt-get -o DPkg::Lock::Timeout=600 ...`, README 에 실패 시 `sudo cat /var/log/cloud-init-output.log` 와 수동 재실행(`sudo bash user-data.sh`) 안내.

### M4. docs/design.md:181 — "24시간 자동 삭제 배치" 는 MVP 제외 목록에 있는데 문서 갱신 없이 구현됨
- 개인정보(보관 기간) 정책이라 CLAUDE.md 상 콘솔 상정 대상. 사용자 지시("원래 계획한 거 전부")로 포함 가능하나 design.md 제외 목록과 모순이 남는다. 또 업로드 동의 화면 문구에 보관 기간이 있다면 맞춰야 한다(확인 필요).
- 제안: design.md 범위 갱신, ADR/결정 기록 한 줄.

## 사소(눈에 띈 것만)
- SessionService.kt:73 세션 조회의 사진 목록이 지워진 사진도 그대로 돌려준다 → 앱이 만료 사진을 골라 409 를 받는다. `deleted_at` 노출 또는 제외.
- RoundService 의 `isDeleted` 확인과 RoundRunner.kt:68 `readPhoto` 사이에 정리가 끼면 라운드가 FAILED(사진 없음)로 닫힌다. 확률 낮음, 차감 여부만 확인.
- create-instance.sh 재실행 시 이미 있는 자원에서 `set -e` 로 중간 종료(멱등 아님). 22 포트 0.0.0.0/0 개방(`cidrs` 로 좁힐 수 있음).
- deploy.sh:150 `head -n 1` — 버전이 바뀌면 옛 jar 를 집을 수 있다(`build/libs` 정리 없음). deploy.sh:167 curl 에 `--max-time` 없음.
- EnvironmentFile 은 따옴표·백슬래시를 해석한다. 사용자가 고른 접근 코드에 `"`·`\` 가 있으면 값이 달라진다.

## 확인한 것(문제 없음)
- 비밀값: `read -s` 로 받고 builtin `printf` 로 ssh 표준입력에만 흘림 → 프로세스 인자·셸 기록·로컬 임시 파일 없음. 원격 명령 문자열에 값 없음. `/etc/photowidget`(700 root), env(600 root, umask 077 로 재작성). systemd `EnvironmentFile` 은 root 로 읽어 서비스 사용자에게는 파일 접근 불필요. deploy.sh·user-data.sh 는 비밀값을 출력하지 않음(생성 접근 코드만 의도적으로 stderr 1회).
- 노출: 앱 `--server.address=127.0.0.1`, Lightsail 포트 22·80·443 만(put-instance-public-ports 로 목록 교체). `/api/health` 는 `{"ok":true}` 만, 접근 코드 불필요(HealthTest 엄격 비교).
- 접근 코드가 비면 보호 엔드포인트 전부 거부(Security.kt:91) — 첫 배포(비밀값 전) 상태가 안전.
- systemd: `ProtectSystem=strict` + `ReadWritePaths=/var/lib/photowidget`(H2·사진·자산·`.env` 위치·홈) + `PrivateTmp=true`(Tomcat 멀티파트 임시 파일은 /tmp 로 쓰기 가능). 깨지는 경로 못 찾음.
- 패키지·절차: `openjdk-21-jre-headless`(noble 존재), Caddy cloudsmith 키·목록 절차가 공식 문서와 같음.
- `aws lightsail ... help` 로 옵션 확인: create-instances(`--instance-names --availability-zone --blueprint-id --bundle-id --user-data`), allocate/attach/get/release-static-ip, put-instance-public-ports(`--port-infos fromPort=,toPort=,protocol=` 축약형), get-instance-state, delete-instance 모두 실제 옵션과 일치.
- sslip.io 이름 `${IP//./-}.sslip.io`, Caddyfile 치환 정상. destroy.sh 는 이름 재입력 확인.
- 사진 삭제: `FileStore.deletePhoto` 는 `validId` 통과 id 만, photos 폴더 안 정해진 확장자만 지움(경로 탈출 없음), 자산 폴더는 건드리지 않음. 수정(EditService)은 원본 사진을 다시 읽지 않음. Brief 는 라운드 시작 시 1회 읽음. 시각 문자열은 모두 초 단위 `Instant.toString()` 이라 사전순 비교가 맞다.

## 테스트 결과
- `cd server && ./gradlew test --rerun-tasks`: 95건, 실패 0, 건너뜀 0 (12개 결과 파일 합계).
- `bash -n deploy/*.sh`: 5개 모두 통과.
- B1 은 해당 줄을 같은 셸 옵션으로 따로 실행해 재현(exit 141). 배포 스크립트 자체와 AWS 변경 명령은 실행하지 않았다.

## 불변식 대조
| 불변식 | 코드 위치 | 테스트 | 판정 |
|---|---|---|---|
| 키는 서버 env 파일에만, 커밋·출력 금지 | set-secrets.sh, user-data.sh:277-279 | 없음(스크립트) | 충족 |
| 8080 외부 비노출 | user-data.sh:293, create-instance.sh:119 | 없음 | 충족 |
| /api/health 정보 노출 없음·인증 없음 (2.14) | HealthController.kt | HealthTest | 충족 |
| 원본 사진 24h 삭제, 자산 유지 (2.2) | PhotoRetention.kt, FileStore.kt:42 | PhotoRetentionTest(사진만 검증, 자산 유지는 미검증) | 충족 |
| 만료 사진 라운드 409 INVALID_STATE (2.4) | RoundService.kt:52 | PhotoRetentionTest | 충족 |
| 하루 LLM 호출 상한 | 없음 | 없음 | 미충족(M1) |
| 접근 코드 로그 미기록 | Caddyfile | 없음 | 확인 필요(M2) |

차단 2건
