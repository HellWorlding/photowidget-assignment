# 검토: 서버 골격 (feat/server/skeleton)

- 대상: `<워크트리>/feat/server/skeleton`, `git diff 0781e13..HEAD -- server` (3a804b1, 16bbeec)
- 사양: `<저장소>/docs/api-contract.md` (브랜치 `chore/repository/skeleton-and-api-contract`, 8fff1fe)
- 구현자 보고서는 받지 않았다. diff·사양·직접 실행 결과만으로 판단했다.
- 표기: **[재현]** = 내가 bootRun(포트 8080, 기본 설정, cwd=`server/`)에 curl 을 보내 확인한 것. **[코드]** = 코드만 읽고 추정한 것.

## 차단

### B-1. 깨진 JSON·본문 없음·타입이 틀린 JSON 이 `400 INVALID_REQUEST` 가 아니라 `500 INTERNAL_ERROR` 로 나간다 [재현]
- 위치: `server/src/main/kotlin/com/photowidget/server/web/GlobalExceptionHandler.kt:37-39` (그리고 `:22-35`)
- 문제: `HttpMessageNotReadableException` 은 Spring 7 에서 `ErrorResponse` 를 구현하지 않는다. 그래서 `internal()` 의 `e is ErrorResponse` 분기에 들어가지 못하고 `unexpected()` 로 가서 500 이 된다. 계약 1.1 표에는 "깨진 JSON 처럼 필드를 짚을 수 없으면 `detail` 없음" 인 **400** 이 적혀 있다. 앱은 500 을 받으면 "다시 시도" 를 안내한다(계약 1.1 500 행). 그래서 클라이언트 버그가 서버 장애처럼 보이고, 다시 시도해도 계속 실패한다. 서버 로그에도 매번 ERROR 가 찍힌다.
- 재현:
  ```
  curl -s -w ' [%{http_code}]' -XPUT -H 'Content-Type: application/json' -d '{' localhost:8080/api/sessions/$SID/survey
  {"error":{"code":"INTERNAL_ERROR","message":"서버에 문제가 생겼어요."}} [500]
  ```
  아래 경우에도 모두 같은 500 이 난다: 본문 없음(`-XPUT -H 'Content-Type: application/json'`), `null`, `{"widgets":"todo",...}`(배열 자리에 문자열), `{"widgets":[null],...}`.
  서버 로그: `ERROR ... GlobalExceptionHandler : 처리하지 못한 오류: org.springframework.http.converter.HttpMessageNotReadableException`
- 테스트 공백: `ApiTest.kt:167` 이 `putSurvey(sid, "{")` 를 보내지만 경로가 새는지만 보고 상태·코드는 확인하지 않는다. 그래서 이 결함이 테스트를 통과한다.
- 제안: `HttpMessageNotReadableException` 에 `@ExceptionHandler` 를 따로 두어 `400 INVALID_REQUEST`(detail 없음)로 보낸다. 타입이 틀린 경우 필드를 짚을 수 있으면(`MismatchedInputException` 의 path) `detail.field` 를 넣는 것은 선택이다. `MethodArgumentTypeMismatchException`·`TypeMismatchException` 처럼 `ErrorResponse` 가 아닌 다른 프레임워크 4xx 도 함께 확인한다. 테스트에는 `{`·빈 본문·타입 오류 각각에 대해 400 과 `$.error.code` 를 검증하는 항목을 넣는다.

## 중요

### M-1. `Accept` 헤더가 JSON 을 받지 않는 요청이면 오류가 404 대신 500 이 되고, 본문이 비거나 HTML 이 된다 [재현]
- 위치: `GlobalExceptionHandler.kt:46-47` (`respond` 가 `ResponseEntity<ErrorBody>` 를 돌려주는데, 콘텐츠 협상이 요청의 Accept 를 따른다)
- 문제: 오류 본문을 JSON 으로 쓰려다 `HttpMediaTypeNotAcceptableException` 이 나고, 처리가 Tomcat 의 `/error` 로 넘어간다. 그래서 상태가 404 에서 500 으로 바뀌고, 계약 1.1 모양도 깨진다. 계약 2.12 는 "오류: `404`(JSON 오류 형식)" 이다. 이미지 로더는 `Accept: image/*` 를 보내는 경우가 흔하다(iOS 앱이 실제로 무엇을 보내는지는 **확인 필요**. URLSession 기본값은 `*/*` 라서 기본 설정에서는 재현되지 않는다).
- 재현:
  ```
  curl -s -w ' [%{http_code}] ct=%{content_type}' -H 'Accept: image/*' localhost:8080/api/assets/ast_missing.png
   [500] ct=                       (본문 없음)
  curl -s -w ' [%{http_code}]' -H 'Accept: text/html' localhost:8080/api/sessions/ses_none
  <html><body><h1>Whitelabel Error Page</h1>... (type=Internal Server Error, status=500) [500]
  ```
  서버 로그에는 `Failure in @ExceptionHandler ... HttpMediaTypeNotAcceptableException` 과 스택 트레이스가 남는다. `Accept: image/png,*/*;q=0.8` 이면 정상적으로 404 JSON 이 나온다.
- 제안: `respond` 에서 `contentType(MediaType.APPLICATION_JSON)` 을 명시하는 것만으로는 Accept 협상을 피하지 못할 수 있으니 **확인 필요**. 직접 직렬화한 바이트나 문자열로 응답하거나, `server.error.whitelabel.enabled=false` 와 함께 `/error` 를 계약 모양으로 바꾸는 `ErrorController` 를 둔다. 테스트에 `Accept: image/*` 와 `Accept: text/html` 경우를 넣는다.

### M-2. widgets 에 같은 값이 여러 번 오면 DB 열 길이를 넘어 500 이 난다. 그보다 짧으면 중복이 그대로 저장되고 되돌아간다 [재현]
- 위치: `web/SessionController.kt:47-50` (중복 검사 없음), `session/SessionRepository.kt:30` (`joinToString(",")`), `resources/schema.sql:12` (`widgets VARCHAR(64)`)
- 문제: 계약 2.3 의 `widgets` 는 "`todo`|`dday`|`calendar` 중 1개 이상" 이다. `containsAll` 만 보므로 중복이 통과한다. 이어 붙인 문자열이 64자를 넘으면 H2 `Value too long` 이 나고 500 이 된다. 64자 이하라면 `["todo","todo"]` 가 저장되고 그대로 돌려준다.
- 재현:
  ```
  curl -s -w ' [%{http_code}]' -XPUT -H 'Content-Type: application/json' \
    -d '{"widgets":["calendar",...(10회)...,"todo"],"style":"pixel","mood":"a"}' localhost:8080/api/sessions/$SID/survey
  {"error":{"code":"INTERNAL_ERROR","message":"서버에 문제가 생겼어요."}} [500]
  ```
  로그: `처리하지 못한 오류: org.springframework.dao.DataIntegrityViolationException`
- 제안: 중복을 `400 INVALID_REQUEST`(`detail.field=widgets`)로 거부하거나 순서를 유지한 채 중복을 없앤다. 어느 쪽인지는 계약 문구로 정한다(현재 계약에는 중복 처리가 적혀 있지 않아 **확인 필요**). 같은 이유로 DB 길이를 넘는 모든 입력은 앱 검사에서 먼저 걸러야 한다. mood 40·comment 300 은 이모지로 확인한 결과 Kotlin `length` 와 H2 VARCHAR 의 길이 계산이 맞았다(이모지 20개 mood, 150개 comment 저장 성공) [재현].

### M-3. 실행 파일 위치가 작업 폴더(cwd)를 따른다. `server/` 밖에서 띄우면 git 이 무시하지 않는 `data/` 가 생긴다 (I-20) [코드 + git check-ignore 로 재현]
- 위치: `resources/application.properties:5` (`app.data-dir=./data`), `:7` (`jdbc:h2:file:${app.data-dir}/db/app`)
- 문제: 상대 경로라서 저장소 루트에서 `java -jar server/build/libs/*.jar` 로 띄우거나, IDE 실행 설정의 cwd 가 루트이면 `<repo>/data/{db,photos,assets}` 가 생긴다. `.gitignore` 는 `server/data/` 만 무시한다. `git check-ignore -v data/x` 는 아무것도 출력하지 않았다. 이 경우 업로드한 사용자 사진이 커밋 후보가 된다(CLAUDE.md 절대 규칙: 업로드 사진 커밋 금지).
- 제안: (a) `.gitignore` 에 루트 `data/` 도 추가하거나, (b) 시작할 때 data-dir 이 `server/data` 아래가 아니면 경고·중단하거나, (c) 실행 방법(`cd server && ./gradlew bootRun`)을 README 에 고정한다. 어느 쪽으로 할지는 팀장이 정한다.

## 사소

- S-1. Tomcat 단계에서 거부하는 URL 은 Tomcat HTML 400 으로 나가 계약 1.1 모양이 아니다 [재현]. `GET /api/assets/..%2F..%2Fphotos%2Fpho_x.png`, `..%5Cx.png`, `/api/sessions/a%00b`, `/api/sessions/%zz` 는 모두 `text/html` `HTTP Status 400 – Bad Request` 이다. 경로 탈출 자체는 막힌다. 다만 "모든 4xx·5xx 가 1.1 모양" 이라는 불변식은 이 경우에 성립하지 않는다. 제안: 고칠지(Tomcat `ErrorReportValve` 교체) 한계로 문서에 적을지 정한다.
- S-2. `GET /error` 를 직접 부르면 Boot 기본 본문 `{"timestamp":...,"status":999,"error":"None"}` 이 `500` 으로 나간다 [재현]. 계약 모양이 아니다. M-1 의 `ErrorController` 로 함께 해결할 수 있다.
- S-3. `ApiTest.kt:159` 의 경로 탈출 테스트(`..%2F..%2Fapp.png` → 404)는 MockMvc 에서만 성립한다. 실제 Tomcat 은 같은 URL 에 HTML 400 을 준다(S-1). 테스트 이름이 보여 주는 보장과 실제 HTTP 동작이 다르다.
- S-4. `ApiTest.kt:92-98` 의 11MB→413 테스트는 MockMvc `MockMultipartFile` 을 쓰므로 서블릿 multipart 한도(`max-file-size=10MB`, `max-request-size=11MB`)와 `MaxUploadSizeExceededException` 처리 경로를 지나지 않고 앱 검사(`SessionService.kt:36`)만 확인한다. 실제 HTTP 로는 맞게 동작한다 [재현]. 정확히 10,485,760 B → 201, 10,485,761 B·11MB·30MB → 모두 413 `FILE_TOO_LARGE` + `detail.maxBytes=10485760`(30MB 에서도 연결 끊김 없음). 실제 HTTP 경로 테스트(`@SpringBootTest(webEnvironment=RANDOM_PORT)`)가 없어서 설정을 바꿔도 테스트가 잡지 못한다.
- S-5. 설문은 검증을 세션 존재 확인보다 먼저 한다(`SessionController.kt:40-41` → `SessionService.kt:45`). 없는 세션에 잘못된 본문을 보내면 404 가 아니라 400 이 나온다 [재현: `PUT /api/sessions/ses_none/survey -d '{}'` → 400 field=widgets]. 업로드는 반대 순서(세션 먼저)라서 두 엔드포인트가 다르게 동작한다. 계약에 우선순위가 없으므로 **확인 필요**.
- S-6. 0바이트 파일은 `400 file` 이 아니라 `415 UNSUPPORTED_MEDIA_TYPE` 이다 [재현]. 파일이 아예 없으면 400 이다.
- S-7. 업로드 주소에 multipart 가 아닌 요청(JSON·Content-Type 없음)을 보내면 `415 UNSUPPORTED_MEDIA_TYPE` "지원하지 않는 형식이에요." 가 나온다 [재현]. 계약의 415 는 "JPG·PNG·HEIC 가 아님" 이라는 뜻이라, 앱이 사진 형식 오류로 잘못 안내할 수 있다. 설문에 `text/plain` 을 보내도 같은 415 다.
- S-8. mood 가 공백뿐일 때도 메시지가 "분위기는 40자 이하로 적어 주세요." 다(`SessionController.kt:54`) [재현]. 화면에 그대로 나가는 문장이므로 맞지 않는다.
- S-9. 매직 넘버 판정이 느슨하다(`storage/ImageSniffer.kt:10-13`) [코드 + 부분 재현]. JPEG 는 앞 3바이트 `FF D8 FF` 만 보므로 7바이트짜리 `FF D8 FF E0 'abc'` 도 201 로 저장된다 [재현]. HEIC 는 major brand 만 보고, 집합에 `mif1`·`msf1` 이 들어 있어 major brand 가 `mif1` 인 AVIF 등 다른 HEIF 계열도 HEIC 로 받는다 [코드]. 계약이 요구하는 것은 "앞부분 바이트로 판정" 이라 위반은 아니다. 다만 뒤 조각의 이미지 모델 호출 단계에서 실패하게 된다.
- S-10. 컨트롤러가 `file?.bytes` 로 파일 전체를 메모리에 읽은 뒤에야 세션 존재·consent 를 확인한다(`SessionController.kt:37` → `SessionService.kt:33-34`). 없는 세션·consent 누락에도 최대 10MB 를 읽는다. Tomcat 은 업로드 본문을 `java.io.tmpdir` 의 임시 파일로 받으므로(`file-size-threshold` 기본 0), 요청 처리 중에는 사진 바이트가 `server/data/` 밖에 잠시 놓인다 [코드, Spring Boot 기본값 기준. 디스크에서 직접 확인하지는 않음]. I-20 의 문구("`server/data/` 아래에만")와 엄밀하게는 어긋난다. `spring.servlet.multipart.location` 을 data-dir 아래로 두는 것을 검토한다.
- S-11. H2 가 `server/data/db/app.trace.db` 에 SQL 오류와 **입력값**을 기록한다 [재현: M-2 재현 뒤 파일 안에 `Value too long ... 'calendar,calendar,...'; SQL statement: MERGE INTO surveys ...`]. data-dir 안이고 git 이 무시하므로 I-20 위반은 아니다. 하지만 사용자 입력(코멘트 포함)이 앱 로그 정책 밖에 남는다. `TRACE_LEVEL_FILE=0` 을 검토한다.
- S-12. `ProviderKeys`(`config/AppProperties.kt:16-21`): (a) 이 조각에서 쓰는 곳이 없는 AI 키 자리다(범위상 AI 호출은 없지만 키 빈은 미리 들어왔다). (b) `${ANTHROPIC_API_KEY:}` 의 빈 기본값은 키 값은 아니지만 "기본값 없음" 문구에 걸리는지 **확인 필요**. (c) `@Value` 는 환경변수뿐 아니라 `application.properties`·`-D`·명령행 인자에서도 읽으므로 "환경변수에서만" 이 코드로 강제되지는 않는다. (d) `anthropicApiKey` 가 public `val` 이라 나중에 이 객체를 직렬화하면 그대로 나간다. 키 값이나 예시 값은 코드·설정·테스트 어디에도 없다(`grep -rn "ANTHROPIC\|sk-" server/src server/*.kts` → 이 줄 하나).
- S-13. `unexpected()` 는 예외 클래스 이름만 로그에 남긴다(`GlobalExceptionHandler.kt:41-42`). 경로는 새지 않지만, 원인(스택·메시지)이 사라져 500 을 조사할 수 없다. 반면 M-1 경로에서는 Spring/Tomcat 이 스택 트레이스 전체를 로그에 찍는다. 스택은 남기되 메시지에서 경로를 가리는 쪽을 검토한다.
- S-14. `framework()` 는 404·405·415 를 뺀 모든 프레임워크 4xx(406, 400 등)를 **상태까지 400 으로 바꾼다**(`GlobalExceptionHandler.kt:29-30`) [코드]. 예를 들어 406 이 400 `INVALID_REQUEST` 가 된다. 계약 표에 없는 상태를 400 으로 모으는 것이 의도라면 문제없다. 다만 원래 상태가 사라진다.
- S-15. 같은 초에 올린 사진들은 `ORDER BY created_at, id` 에서 id 가 무작위라서 순서가 업로드 순서와 다를 수 있다(`SessionRepository.kt:25`, created_at 은 초 단위) [코드]. 계약에 순서 규정은 없다. 앱이 마지막 사진을 최신으로 가정하면 틀린다.
- S-16. 파일을 쓴 뒤 DB 에 넣는다(`SessionService.kt:39-40`). DB 삽입이 실패하면 고아 사진 파일이 data-dir 에 남는다 [코드].
- S-17. 테스트 임시 폴더(`ApiTest.kt:34`, `Files.createTempDirectory`)를 지우지 않는다. 테스트를 돌릴 때마다 `java.io.tmpdir` 에 H2 DB·사진이 남는다 [코드]. `@TempDir` 또는 종료 훅을 검토한다.

## 불변식 대조표

| 불변식 | 코드 위치 | 테스트 | 판정 |
|---|---|---|---|
| I-12 응답에 키·이미지 바이트·서버 경로·원래 파일 이름 없음 | `GlobalExceptionHandler.kt` 고정 메시지, `SessionService.kt:38-39`(파일 이름 미사용) | `ApiTest.kt:162-174`(경로·`secret-name` 부분 문자열 검사, 4개 요청만) | 응답은 충족 [재현: 모든 탐침 응답에 경로·파일 이름 없음]. 테스트 범위가 좁다(B-1 의 500 경로를 상태 확인 없이 통과시킴) |
| I-12 로그에 같은 것 없음 | `application.properties:13-17`, `GlobalExceptionHandler.kt:42` | `ApiTest.kt:169-171`(out.all 에 tmp 경로·`server/data` 없음) | bootRun 로그 336줄에서 `/Users`·`server/data`·`./data`·`jdbc:`·`pho_`·`secret` 없음 [재현]. H2 `app.trace.db` 에 입력값이 남음(S-11). 키 로그는 `toString` 만 막았고 테스트 없음 |
| I-13/AC9 키는 환경변수에서만, 키·기본값·예시 값 없음 | `AppProperties.kt:18` | 없음 | 키·예시 값 없음. 빈 기본값과 환경변수 외 출처는 **확인 필요**(S-12) |
| I-19 quota 는 서버가 줌(고정 자리 0/2/5) | `Models.kt:4-13`, `SessionController.kt:29`, `SessionService.kt:54` | `ApiTest.kt:64-71`(6필드 전부), `:145`(editsLeft 만) | 충족 [재현] |
| I-20 실행 파일은 `server/data/` 아래, git 추적 안 함 | `application.properties:5,7`, `FileStore.kt:15-22` | 테스트는 임시 폴더(`ApiTest.kt:34-40`) | cwd 가 `server/` 일 때만 충족(M-3). multipart 임시 파일(S-10), 테스트 폴더 미정리(S-17) |
| 업로드 JPG·PNG·HEIC 만 | `ImageSniffer.kt`, `SessionService.kt:37` | `ApiTest.kt:74-80`, `:101-105` | 충족. 판정이 느슨함(S-9) |
| 10MB 이하 | `application.properties:10-11`, `SessionService.kt:36`, `GlobalExceptionHandler.kt:19-20` | `ApiTest.kt:92-98`(앱 검사만, S-4) | 실제 HTTP 에서 충족 [재현: 경계 10,485,760/10,485,761, 11MB, 30MB] |
| `consent=true` 필수 | `SessionService.kt:34` | `ApiTest.kt:82-89` | 충족. `TRUE`·중복 파라미터도 400 [재현] |
| 형식 판정은 앞부분 바이트 | `ImageSniffer.kt`, `SessionService.kt:37` | `ApiTest.kt:101-105`(텍스트를 .jpg 로) | 충족 |
| 저장 이름은 서버 id | `FileStore.kt:24-27`, `SessionRepository.kt:9` | 간접(`:173` 이 응답만 봄) | 충족 [재현: `server/data/photos/pho_70e4e82a12894ff1.jpg`] |
| 원본 사진은 `/api/assets` 로 안 내려감 | `FileStore.kt:16-17,36-40`(photos/assets 폴더 분리) | **없음**(올린 photoId 로 자산 조회가 404 인지 확인하는 테스트 없음) | 코드상 충족 |
| 자산 id 로 경로 탈출 불가 | `FileStore.kt:48` | `ApiTest.kt:159`(MockMvc 만, S-3) | 충족 [재현: `..`, `%2F`, `%5C`, `a.b` 모두 탈출 실패]. 다만 일부는 HTML 400(S-1) |
| 모든 4xx·5xx 가 1.1 모양 | `GlobalExceptionHandler.kt` | 개별 항목만. 405·500 테스트 없음 | **불충족**: 깨진 JSON 이 500(B-1), Accept 협상 실패(M-1), Tomcat 400(S-1), `/error`(S-2) |

## 계약 대조 — 계약에 없거나 계약과 다른 동작

| 경우 | 계약 | 실제 | 근거 |
|---|---|---|---|
| 깨진 JSON·빈 본문·타입 오류 | 400 `INVALID_REQUEST`(detail 없음) | 500 `INTERNAL_ERROR` | B-1 [재현] |
| widgets 중복 | 규정 없음 | 64자 이하면 저장 후 그대로 반환, 넘으면 500 | M-2 [재현] |
| Accept 가 JSON 을 받지 않음 | 1.1 모양 | 500 빈 본문 / Whitelabel HTML | M-1 [재현] |
| 잘못된 퍼센트 인코딩·`%2F`·`%5C`·`%00` | 1.1 모양 | Tomcat HTML 400 | S-1 [재현] |
| `GET /error` | — | Boot 기본 JSON, status 999, HTTP 500 | S-2 [재현] |
| 업로드에 multipart 아닌 Content-Type | 규정 없음(400 이 자연스러움) | 415 `UNSUPPORTED_MEDIA_TYPE` | S-7 [재현] |
| 0바이트 파일 | 규정 없음 | 415 | S-6 [재현] |
| 없는 세션 + 잘못된 설문 본문 | 400·404 우선순위 없음 | 400 | S-5 [재현] |
| 404·405·415 이외 프레임워크 4xx | 규정 없음 | 상태까지 400 으로 바뀜 | S-14 [코드] |
| `OPTIONS /api/sessions` | 규정 없음 | 200, 본문 없음(Allow 헤더) | [재현] |
| `HEAD /api/assets/x.png` | 규정 없음 | 404, JSON Content-Type | [재현] |
| 없는 메서드(`DELETE /api/sessions/{id}`, `GET /api/sessions`) | 405 `METHOD_NOT_ALLOWED` | 405, 1.1 모양 | 일치 [재현] |
| 없는 경로·`/h2-console` | 404 | 404 `NOT_FOUND` 1.1 모양 | 일치 [재현]. H2 콘솔은 꺼져 있음 |
| 2.11 세션 조회 | `photos`, `survey`(null), `rounds:[]`, `activeJob:null`, `characterId:null`, `quota` | 일치 | [재현] |
| 2.2 응답 | `{"photoId","analysis":null}` 201 | 일치 | [재현] |

범위: 2.4~2.10 엔드포인트, 횟수 차감, 상태 머신, 멱등 키, AI 호출은 diff 에 없다. 들어온 것은 AI 키 자리 빈 `ProviderKeys` 하나뿐이다(S-12). 자산을 넣는 `FileStore.putAsset` 은 테스트만 쓴다.

## 보안 점검 결과(위에 없는 것)
- SQL 주입: 모든 쿼리가 `?` 바인딩을 쓴다(`SessionRepository.kt`). `x' OR '1'='1` 세션 id → 404 [재현]. 5000자 세션 id → 404 [재현].
- 스택 트레이스·예외 메시지는 응답에 나가지 않는다 [재현, 모든 탐침].
- H2 콘솔·actuator·devtools 의존성 없음 [코드: `build.gradle.kts`].
- multipart 파일 이름은 어디에도 쓰이지 않는다 [코드].
- 저장한 사진 권한은 `-rw-------` 다(`createTempFile` 의 영향) [재현].

## 테스트 공백
- B-1·M-1·M-2 경우 전부, 405·500 응답 모양, 0바이트 파일, 업로드 Content-Type 오류.
- 실제 서블릿 multipart 한도 경로(S-4)와 실제 Tomcat 의 경로 탈출 처리(S-3).
- 올린 사진 id 로 `/api/assets/{photoId}.png` 가 404 인지(원본 비노출 불변식).
- 키가 로그·응답에 나오지 않는지(`ProviderKeys.toString` 포함).
- 정확히 10MB 가 통과하는지(경계값). 실제로는 통과한다 [재현].

## 실행 결과
- `cd server && ./gradlew test --rerun-tasks` → 마지막 줄 `BUILD SUCCESSFUL in 5s` (`TEST-com.photowidget.server.ApiTest.xml`: tests="11" failures="0" errors="0" skipped="0")
- `./gradlew bootRun`(내가 띄운 PID 28228, 검사 뒤 이 프로세스만 종료). 이 검사로 생긴 파일:
  - `server/data/photos/pho_70e4e82a12894ff1.jpg` (10,485,760 B, 0으로 채운 가짜 JPEG)
  - `server/data/db/app.trace.db` (365 B, M-2 의 H2 오류 기록)
  - `server/data/db/app.mv.db` 갱신(세션 1개, 사진 1장, 설문 1건 추가)
  - 검사 전부터 있던 것: `server/data/photos/pho_abd7372998be43bf.jpg` (320,795 B, 22:47 생성. 내가 만든 것이 아니다) 와 `server/data/{assets,db}`
  - 지우지 않았다. `server/data/` 는 git 이 무시한다(`git status --ignored` → `!! server/data/`).

## 크기
생성 파일(`gradlew`, `gradlew.bat`, `gradle/wrapper/*`)을 뺀 변경: **+629 / -0** (main 409 = Kotlin 376 + resources 33, test 175, 빌드 설정 45 = `build.gradle.kts` 41 + `settings.gradle.kts` 1 + `.gitattributes` 3). 판정은 하지 않는다.

차단 1건

## 재검토 (2회차)

- 대상: `git diff 16bbeec..HEAD -- server` (7eb4153, 06d7bea, 5701891). 차단·중요만 봤다(캡틴 방침: MVP).
- 방법: bootRun(포트 8080, cwd=`server/`, 내가 띄운 PID 32529, 검사 뒤 이 프로세스만 종료)에 curl 을 보냈다. 아래 응답은 모두 [재현] 이다.

### 1회차 항목
- **B-1 고쳐짐.** `-XPUT -H 'Content-Type: application/json' -d '{' .../survey` → `{"error":{"code":"INVALID_REQUEST","message":"요청을 확인해 주세요."}} [400]`. 본문 없음, `null`, `"widgets":"todo"`, `[null]`, `[1]`, `mood:5`, `mood:true`, `comment:1.5`, `style:{}` 도 모두 같은 400 이고 detail 은 없다. 서버 로그에 ERROR 가 남지 않는다.
- **M-1 고쳐짐.** `-H 'Accept: image/*' /api/assets/ast_missing.png` → 404 JSON, `ct=application/json`. `Accept: text/html`·`application/xml` 로 `/api/sessions/ses_none` 을 보내면 404 JSON 이 온다. `Accept: text/html` 에 깨진 JSON 을 보내면 400 JSON 이 온다. 업로드 11MB 에 `Accept: image/*` → 413 `FILE_TOO_LARGE` JSON.
- **M-2 고쳐짐.** `["calendar"×10,"todo"]`·`["todo","todo"]` → 400 `detail.field=widgets`. 500·저장이 없다. 공백 mood → 400 "분위기를 적어 주세요." (S-8 도 함께 고쳐짐)
- **M-3 부분 처리(README 안내 = 1회차 제안 (c)).** `server/README.md` 에 실행 위치를 적었다. 코드와 `.gitignore` 는 그대로라서 루트에서 띄우면 여전히 `<repo>/data/` 가 생긴다. 1회차에서 선택을 팀장에게 맡긴 항목이므로 차단으로 올리지 않는다. 팀장이 (c) 로 충분하다고 보는지 **확인 필요**.
- 함께 해소된 사소: S-1(`..%2F..`, `%zz`, `a%00b`, `..%5C` → 400 JSON, `application/json;charset=UTF-8`), S-2(`GET/POST /error` → 404 JSON, timestamp 없음), S-11(`TRACE_LEVEL_FILE=0`. 검사 뒤 `app.trace.db` 시각이 22:50 그대로여서 새 기록이 없다).

### 회귀 점검
- 새 JSON 설정의 정상 요청: 정상 설문 `{"widgets":["todo","dday","calendar"],"style":"pixel","mood":"밝은 \"따옴표\" 😀","comment":"한글 코멘트"}` → 200, 그대로 되돌아온다. `comment:null` → 200(`""`). 모르는 필드 `extra:1` → 200(무시). 세션 조회 200, 모양은 1회차와 같다. 사진 업로드 201. 요청 DTO 에 숫자·불리언 필드가 없어 Textual 강제 금지가 정상 입력을 깨는 경우는 찾지 못했다.
- 오류 응답 이스케이프: `GlobalExceptionHandler.respond` 와 `ErrorEndpoint` 는 Jackson 으로 직렬화한다. 메시지가 모두 고정 한글이고, 응답의 한글이 깨지지 않았다. `JsonErrorReportValve` 는 문자열 보간을 쓰지만 넣는 값이 고정 상수뿐이라 문제가 없다.
- 경로·스택 노출: 밸브와 `/error` 응답에 경로·예외·스택이 없다. bootRun 로그에서 `ERROR|WARN|Exception|/Users|server/data` 를 찾으면 0건이다.
- H2 URL 변경: 기동이 정상이고 세션·설문·사진 저장과 조회가 모두 된다.
- 범위: 라운드·수정·AI 호출·인증 추가 없음. 새 파일은 JsonConfig·TomcatErrorConfig·ErrorEndpoint 와 테스트뿐이다.

### 새 차단·중요
없음.

### 사소(눈에 띈 것만)
- S-18. `ErrorEndpoint.kt:30-35` 와 밸브는 404·405·415·5xx 가 아닌 컨테이너 4xx(예: 413)를 각각 400 상태(엔드포인트)와 `INVALID_REQUEST` 코드(밸브, 상태는 유지)로 바꾼다. 실제 413 은 `MaxUploadSizeExceededException` 처리기를 거치므로 지금 재현되는 경로는 없다 [코드].

### 테스트 결과
- `cd server && ./gradlew test --rerun-tasks` → `BUILD SUCCESSFUL in 5s`, `tests="23" failures="0" errors="0" skipped="0"`. B-1·M-1·M-2 경우와 405·`/error` 는 테스트가 있다. M-1 테스트는 MockMvc 기준이다. 실제 HTTP 로는 위에서 따로 확인했다.
- 이 검사로 생긴 파일: `server/data/` 에 세션 2개, 설문, 사진 `pho_6e5f2948656c48e2.png`(21 B)가 추가됐다(git 무시 경로). 지우지 않았다.

차단 0건
