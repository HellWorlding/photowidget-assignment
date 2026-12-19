# server

Kotlin + Spring Boot 단일 앱. 골격은 T-004 에서 만든다. API 사양은 `docs/api-contract.md`.

실행 중 생기는 파일(업로드 사진·생성 이미지·로컬 DB)은 `server/data/` 에만 둔다(git 제외).

실행은 `server/` 폴더에서 한다(`cd server && ./gradlew bootRun`). 데이터 폴더 `./data` 는 실행 위치를 기준으로
잡히므로 다른 곳에서 띄우면 그곳에 만들어진다. 위치는 `app.data-dir`(예: `--app.data-dir=/경로`)로 바꿀 수 있다.
