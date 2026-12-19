# server

Kotlin + Spring Boot 단일 앱(JDK 21, Gradle wrapper, H2 파일 DB). API 사양은 `docs/api-contract.md`, 배포는 `deploy/README.md`.

## 실행
`server/` 폴더에서 `./gradlew bootRun`, 또는 `./gradlew bootJar` 뒤
`java -jar build/libs/server-0.0.1-SNAPSHOT.jar --app.data-dir=/경로 --app.security.access-code=<값>`.
실행 중 생기는 파일(업로드 사진·생성 이미지·로컬 DB)은 `app.data-dir`(기본 `./data`, 실행 위치 기준, git 제외) 아래에만 둔다.
키는 환경변수 또는 `server/.env`(git 제외, `KEY=VALUE` 한 줄씩)에서 읽는다. 키 없이도 가짜 공급자로 뜬다.
상태 확인: `GET /api/health` → `{"ok":true}`.

테스트: `./gradlew test`.

## 설정값(값은 문서에 적지 않는다)
속성 이름은 환경변수로도 쓴다(`app.limits.daily-image-calls` = `APP_LIMITS_DAILY_IMAGE_CALLS`).

| 키 | 뜻 |
|---|---|
| `app.data-dir` | 데이터 뿌리 폴더(DB·사진·자산) |
| `server.port`, `server.address` | 포트(8080)·바인드 주소 |
| `app.security.access-code` | 데모 접근 코드(헤더 `X-Demo-Access-Code`). 비면 라운드·수정·설문 저장이 모두 거부된다 |
| `app.limits.daily-image-calls` | 하루 이미지 공급자 호출 상한 |
| `app.limits.daily-llm-calls` | 하루 LLM 호출 상한(LLM 조각에서 사용) |
| `app.retention.photo-hours` | 업로드 원본 사진 보관 시간(기본 24). 1시간마다 정리 |
| `app.providers.brief` / `image` / `classifier` | `fake`(기본) 또는 `real` |
| `ANTHROPIC_API_KEY`, `OPENAI_API_KEY` | 공급자 키(환경변수 전용) |
| `app.job.timeout-ms` | 작업 시간 초과 |
| `spring.servlet.multipart.max-file-size` | 업로드 상한(15MB) |
