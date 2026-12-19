# 검토: 이미지 공급자 (feat/server/image)

범위: `git diff main...HEAD` (091caf0, 4a0901e). 기준 사양: docs/api-contract.md 1.3·2.4·2.5·2.7·2.13, port/Ports.kt, quota/DailyImageLimit.kt, CLAUDE.md 절대 규칙.

## 차단
없음.

## 중요

### I-1. 작업 시간 초과(170초)가 Brief 시간을 빼고 계산됨. 시간 초과 뒤에도 재시도 호출이 계속 나가서 돈이 나간다
- 위치: server/src/main/resources/application.properties:39-40 (`app.job.timeout-ms=170000`), round/RoundRunner.kt:72,83-90, job/JobExecutor.kt:37-43
- 문제: 라운드 한 번은 `briefs.generate` + 후보마다 (80초 + 재시도 80초)이다. 170초는 "80초 × 2"만 계산했다. 진짜 Brief(Sonnet)를 붙이면 최악의 경우 Brief 시간 + 160초가 170초를 넘는다. watchdog 은 라운드를 FAILED 로 닫기만 하고 작업 스레드를 멈추지 않는다. 그래서 닫힌 라운드의 후보 스레드가 2차 시도(유료)를 계속 보내고, 결과는 조건부 UPDATE 에서 버려진다. 사용자는 실패한 라운드를 바로 다시 돌릴 수 있다(차감 없음). 그러면 한 세션에서 옛 라운드의 미완료 호출과 새 라운드 호출 6회가 겹친다. 또 Failed("timeout")도 재시도한다. 클라이언트가 80초에 끊어도 OpenAI 쪽 생성은 끝까지 돌아 과금될 수 있으니, 시간 초과 한 번에 2배 비용이 될 수 있다(과금 여부는 계약 4절에 "스파이크에서 확인"으로 남아 있음).
- 재현: 추정(코드 경로로 판단, 실호출 없음). Brief 지연 + 이미지 지연 80초를 가짜로 주면 bootRun 으로 재현할 수 있다.
- 한 라운드 호출 수: 후보 3 × 시도 2 = 최대 6. 이 브랜치에서 6을 넘는 길은 없다. 하루 상한(LimitedImageProvider)이 시도마다 세므로 총량은 막힌다. 새는 것은 "시간 초과 후 버려지는 유료 호출"이다.
- 제안: (a) 재시도 직전에 라운드가 아직 RUNNING 인지 확인하고, 이미 닫혔으면 재시도하지 않는다. (b) timeout 은 재시도하지 않는다(429/5xx/network 만 재시도). (c) 계약 문서의 170초 근거에 Brief 시간을 넣거나, 남은 작업 시간으로 응답 시간 초과를 정한다.

### I-2. HEIC 업로드는 받아 놓고, 진짜 공급자에서는 라운드가 항상 실패한다. 하루 상한도 6회 깎인다
- 위치: image/OpenAiImageProvider.kt:48-51,141-144, round/RoundRunner.kt:27,84-90, quota/DailyImageLimit.kt:50-51
- 문제: 계약 2.x(api-contract.md:33,86)는 업로드에서 JPG·PNG·HEIC 를 허용한다. 새 공급자는 `image/heic` 이면 네트워크 호출 없이 Failed("unsupported input")를 돌려준다. RoundRunner 는 이것을 재시도하므로 후보 3장이 전부 FAILED 가 되고 라운드는 `UPSTREAM_FAILED` 로 끝난다. 사용자는 이유를 알 수 없다. 또 LimitedImageProvider 가 delegate 를 부르기 전에 `tryConsume()` 하므로, 실호출 0회인데 하루 상한이 라운드당 6씩 줄어든다.
- 재현: 일부 직접 확인. OpenAiImageProviderTest 의 "HEIC 참조 사진은 호출하지 않고 Failed" 로 공급자 동작을 확인했다. 라운드 전체 결과는 추정이다. iOS 앱은 항상 JPEG 로 바꿔 올리므로(ios/App/Flow/FlowModel.swift:114) 앱 경로에서는 일어나지 않는다. API 를 직접 부르거나 앱 경로가 바뀌면 일어난다.
- 제안: 업로드 단계에서 HEIC → JPEG 로 바꾸거나 공급자 호출 전에 바꾼다. 아니면 계약에서 HEIC 를 빼고 415 로 거절한다. 최소한 "unsupported input" 은 재시도하지 않게 하고 상한도 깎지 않게 한다.

## 사소
- image/OpenAiImageProvider.kt:68: `BodyHandlers.ofByteArray()` 는 응답 크기 상한이 없다(b64 문자열과 디코딩 결과까지 메모리에 3벌). base-url 은 설정값이라 믿을 수 있는 호스트 전제다. 상한(예: 20MB)을 두면 충분하다.
- image/ImageConfig.kt:38, OpenAiImageProvider.kt:24: 기본 모델 `gpt-image-2.5-sunburst` 는 확인 필요. 이름이 틀리면 매 호출이 400 → Failed 가 되고 재시도까지 하루 상한을 깎는다. 첫 실호출 전에 공식 문서 모델 목록과 대조한다.
- 테스트 설정 고정(src/test/resources/config/application.properties)은 OS 환경변수 `APP_PROVIDERS_IMAGE` 가 있으면 덮인다(Spring 우선순위). 지금 그런 변수는 없다. 참고만.
- OpenAiImageProviderTest 의 시간 초과 테스트는 헤더 지연만 본다. 본문을 천천히 보내는 경우(future.get 으로 자르는 이유)는 테스트가 없다.

## 확인한 것(문제 없음)
- 데코레이터: 진짜·가짜 빈은 Real/FakeImageCondition 으로 서로 배타다. 둘 다 `ImageProvider` 타입 @Bean 이라 ImageLimitPostProcessor 가 감싼다. ImageBeanTest 3종(auto 키 없음/auto 키 있음/fake 강제)이 delegate 타입까지 확인한다. `@Primary`·별도 프록시 경로는 없다.
- 테스트 실호출 경로: test/resources/config/application.properties 에 `app.providers.image=fake` 를 고정했다. `@SpringBootTest(properties=…)` 에서 auto 로 바꾸는 곳은 ImageBeanAutoKeyTest 하나뿐이다. 거기 키는 가짜 `sk-test-x` 이고 컨텍스트 시작 때 이미지를 호출하지 않는다(StartupSweeper 는 FAILED 로 닫기만 한다). OpenAiImageProviderTest 는 127.0.0.1 HttpServer 만 쓴다.
- 누출: 로그는 kind·model·지연·상태·토큰 수만 남긴다. `Failed.message` 는 예외 클래스 단순 이름·HTTP 코드·error.code 뿐이고 라운드·수정 오류는 고정 코드(`UPSTREAM_FAILED`·`SAFETY_REJECTED`)라 앱으로 가지 않는다. ProviderKeys·OpenAiImageSettings 의 toString 은 키를 가린다. 로그 누출 테스트가 있다.
- 타임아웃: `future.get(timeout)` 이 본문까지 포함한 전체 시간을 자르고 `cancel(true)` 한다(JDK 21 은 sendAsync 가 돌려준 future 를 취소하면 교환도 중단된다). 예외는 전부 ImageResult 로 바뀐다.
- 멀티파트: 경계는 무작위 UUID, 마지막 `--boundary--` CRLF 와 필드(model, prompt, background=transparent, output_format=png, size, quality, n=1, `image[]`+filename+Content-Type)가 맞다. 파싱 실패·빈 b64·깨진 b64 는 Failed, 400 moderation_blocked 는 Rejected.

## 테스트 결과
`cd server && ./gradlew test --rerun-tasks` (로컬, JDK 21.0.13): 15개 클래스 105건, 실패 0, 오류 0, 건너뜀 0. 실호출은 없다(키 없음).

차단 0건
