# 검토: 접근 코드·하루 상한 (feat/server/access-guard)

대상: `git diff main...HEAD` (dc5399c, b767331). 사양: api-contract 1절, 1.1, 2.3·2.4·2.7, 2.13. 사용자 결정(Spring Security, FREE_TIER, fail-closed, 하루 이미지 호출 상한).

## 차단
없음.

## 중요

1. **헤더 값에 비ASCII가 있으면 방화벽 거부 → 500 또는 404 (기존 응답이 바뀜)**: `server/src/main/kotlin/com/photowidget/server/security/Security.kt:112`, `web/GlobalExceptionHandler.kt:51`
   - 문제: 보안을 넣으면서 StrictHttpFirewall 이 요청을 감싼다. 헤더 값은 `getHeader` 를 부를 때 검사하므로, 앱이 실제로 읽는 헤더에 비ASCII(ISO-8859-1 로 디코딩하면 제어문자가 생김)가 있으면 `RequestRejectedException` 이 난다. 필터 밖에서 나면 `HttpStatusRequestRejectedHandler(404)` 가 받고, 컨트롤러 인자를 해석하다 나면 `Exception` 처리기로 가서 500 INTERNAL_ERROR 가 되고 ERROR 로그가 남는다.
   - 재현(직접): `POST /api/sessions/{id}/rounds` 요청에 `X-Demo-Access-Code: rv-code` 와 `Idempotency-Key: 한글` 을 보내면 `500 INTERNAL_ERROR` 가 나고 로그에 `RequestRejectedException` 이 찍힌다. main 에서는 같은 키가 `requireKey` 를 통과한다(길이 검사만 함. 코드를 읽고 내린 판단이고 main 에서 돌려 보지는 않았다). `X-Demo-Access-Code: 한글` 은 401 이 아니라 `404 NOT_FOUND` 다.
   - 제안: `GlobalExceptionHandler` 에 `RequestRejectedException` 을 받아 400 `INVALID_REQUEST` 로 돌려주는 처리기를 둔다. 방화벽 처리기 404 는 경로 거부에만 쓰는 것이 맞다. 아니면 `StrictHttpFirewall.setAllowedHeaderValues` 를 완화한다. 테스트 1개를 추가한다.
   - 영향: 앱은 UUID 키를 보내므로 실제로 일어날 가능성은 낮다. 그래도 계약상 500 은 서버 결함 신호다.

2. **확인 필요(범위·정책): LLM 호출에는 상한이 없다**: `session/SessionService.kt:64`(설문 분류기), `round/EditService.kt:55`(수정 분류기)·`:94`(planEdit), `round/RoundRunner.kt:72`(Brief)
   - 문제: 하루 상한은 이미지 공급자만 센다. 코드를 가진 사람은 `PUT /survey` 를 횟수 제한 없이 부를 수 있다. 설문은 세션 quota 도 없다. 진짜 분류기(Haiku)가 붙으면 그만큼 LLM 호출이 나간다. 라운드가 상한 때문에 전부 CAPPED 로 끝나도 Brief(Sonnet)는 매번 불린다. 사용자 결정의 범위("이미지 호출 상한")에는 맞지만 "비용 방어" 목적에는 빈틈이다.
   - 재현: 추정이다. 지금은 분류기와 Brief 가 가짜라 비용이 나가지 않는다.
   - 제안: 직접 고치지 말고 콘솔에 올린다(횟수 정책은 의사결정 콘솔 대상). 예: 같은 `daily_usage` 에 `llm_calls` 를 두어 분류기·Brief 에도 같은 데코레이터를 씌운다.

## 사소 (눈에 띈 것만)
- 동시에 시작한 라운드들: 시작 검사는 예약이 아니라서 상한이 7일 때 라운드 4개가 모두 202 를 받았다. 후보 성공 합계는 정확히 7장(1+3+2+1)이어서 **총 호출 상한은 지켜졌다(직접 확인)**. 다만 후보 1장만 성공한 세션도 라운드 1회가 차감된다(계약 2.13 "성공 장수로 판정"과 일치).
- 작업 도중 상한에 걸려 실패하면 `UPSTREAM_FAILED` 로 보인다(`DAILY_LIMIT_REACHED` 아님). 앱은 다시 시도를 안내하고, 다시 시도하면 429 를 받는다.
- 레이아웃만 바꾸는 수정(`layoutOnly`, 이미지 호출 없음)도 상한에 닿으면 시작에서 429 로 막힌다(`EditService.kt:61`).
- Security 기본 헤더 때문에 `/api/assets/*.png` 에 `Cache-Control: no-store` 가 새로 붙는다(직접 확인). 바뀌지 않는 자산인데 URLCache 가 캐시하지 않는다.
- BPP 가 빈을 `LimitedImageProvider` 로 바꾸므로, 구현 클래스 타입으로 주입하면 부팅이 실패한다(RoundsTest 가 이 때문에 바뀌었다). 조용히 우회되지는 않고 부팅 실패로 드러나므로 안전한 쪽이다.
- 계약 `docs/api-contract.md:260` "필수 헤더가 없으면 그 400 이 먼저" 는 사실과 다르다. `Idempotency-Key` 없이 코드도 없이 보내면 401 이 난다(직접 확인). 400 이 401 보다 먼저 나는 경우는 깨진 JSON(직접 확인)과 415 뿐이다.
- 사진 올리기는 코드 없이 된다(계약대로). 나중에 사진 분석(비전 LLM, `PERSON_NOT_SUPPORTED`)을 켜면 그 비용 경로는 막혀 있지 않다.

## 확인한 항목(문제 없음)
| 항목 | 위치 | 테스트 | 판정 |
|---|---|---|---|
| 세 엔드포인트에 `@PreAuthorize` 가 실제로 적용됨(plugin.spring 이 `@RestController` 를 열어 줌, 자기 호출 없음) | RoundController 22·38, SessionController 51 | AccessGuardTest | 통과, curl 로 401 확인 |
| 그 밖에 비용이 나가는 경로 없음: 선택·채택·조회·자산·같은 키 재요청·StartupSweeper | grep 으로 공급자·분류기 호출처는 RoundRunner·EditService·SessionService 뿐 | - | 통과 |
| fail-closed: 빈 값·공백만이면 expected=null | Security.kt:47 | AccessGuardTest 124- | 통과 |
| 헤더 이름 대소문자 무시, 값 대소문자 구분, 앞뒤 공백은 Tomcat 이 잘라 냄 | Security.kt:49 | 일부 | 통과(직접 확인) |
| 중복 헤더는 첫 값만 씀(틀린 값이 먼저면 401) | Security.kt:49 | - | 통과(직접 확인) |
| 상수 시간 비교(SHA-256 + `MessageDigest.isEqual`) | Security.kt:51 | - | 통과 |
| 코드 값이 로그에 남지 않음, 기본 비밀번호 로그 없음 | Security.kt, noUsers | AccessGuardTest 115 | 통과(부트 로그 grep) |
| JSESSIONID 없음, `WWW-Authenticate` 없음, 401 본문 JSON, `/login`·`/logout` 404, Basic 인증 헤더를 보내도 401 JSON | SecurityConfig | 일부 | 통과(직접 확인) |
| 기존 400·404·405·415 응답 형태 유지(경로 `;`·`%2e%2e`·`//` 404, `%2F` 400, DELETE 405) | | 기존 테스트 | 통과. 단 중요 1 |
| 하루 상한: 호출 **전**에 세고 synchronized 로 직렬화하며 DB 에 저장, 서울 날짜 | DailyImageLimit.kt:35 | DailyLimitTest(동시 40·자정·재시작) | 통과, 동시 라운드 4개로 7/7 확인 |
| 재시도·실패도 셈, CAPPED 는 공급자에 나가지 않음 | DailyImageLimit.kt:49 | DailyLimitTest | 통과 |
| 상한 거절 429 는 quota 를 차감하지 않고 작업 행을 만들지 않음 | RoundService:51, EditService:61 | DailyLimitTest | 통과 |
| BPP 가 가짜와 진짜 구현을 가리지 않고 감쌈(`ImageProvider` 를 구현한 모든 빈. AOP 프록시여도 `is ImageProvider` 가 참) | DailyImageLimit.kt:63 | RoundsTest 캐스트 | 통과. 단 진짜 구현은 아직 없다 |

## 테스트 결과
- `./gradlew test --rerun-tasks`: 테스트 92개, 실패 0, 오류 0.
- bootRun(:18133, access-code=rv-code, limit=7)에서 curl 로 위 항목을 직접 확인했고 서버는 종료했다.
- 운영 메모: 처음 띄운 서버의 data-dir 로 고른 `scratchpad/ag-data` 는 다른 에이전트가 이미 쓰던 폴더였다. 그 서버가 그 폴더의 DB 에 세션 5개와 사진을 써 넣었다. 그 DB 에 이미 있던 라운드(3회 호출) 때문에 첫 동시 시험은 429 가 났다. 다시 시험할 때는 새 폴더 `scratchpad/rv-data-fresh` 를 썼다. 같은 scratchpad 의 `sid`·`ph`·`sessions`·`p.jpg` 도 이번 검토에서 썼다(전에 있던 파일인지는 확인하지 못함).

차단 0건
