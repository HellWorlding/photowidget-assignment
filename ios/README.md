# ios

SwiftUI 앱 + WidgetKit 익스텐션 (iOS 17+). Xcode 프로젝트는 `project.yml` 에서 생성하며 git 에 넣지 않는다.

## 프로젝트 생성·빌드
```
brew install xcodegen   # 최초 1회
cd ios && xcodegen generate
xcodebuild -scheme CharacterWidget -destination 'platform=iOS Simulator,id=<시뮬레이터 id>' build   # id: xcrun simctl list devices
```
테스트는 같은 명령에서 `build` 대신 `test`. (이름 대신 id 를 쓴다: 이 환경에서 `name=iPhone 16 Pro` 는 macOS 로 해석돼 실패했다.)

## 폴더 규칙 (project.yml 은 폴더 단위로 소스를 잡는다 — 파일만 더하고 project.yml 은 고치지 않는다)
- `Shared/` 앱+위젯+테스트 모두 컴파일. 공유 저장소·WidgetData·ColorContrast.
- `Widget/` 위젯만. `App/` 앱만(`Api/`, `Flow/`, `Home/`). `Tests/` 단위 테스트(Shared 를 직접 컴파일하므로 `import` 불필요).
- 새 폴더를 App 아래에 만들어도 자동 포함된다.

## 설정
`Base.xcconfig`(커밋)에 기본값. 개인 값은 `Local.xcconfig.example` 을 `Local.xcconfig`(git 제외)로 복사해 `DEVELOPMENT_TEAM`, `BUNDLE_ID_PREFIX`, `API_BASE_URL` 을 채운다. 시뮬레이터 빌드는 파일 없이 된다. 코드에서는 `AppConfig.apiBaseURL`.

## 위젯 확인(사람이)
1. 앱을 실행하고 "샘플 넣기" 를 누른다(또는 실행 인자 `-seedSample`).
2. 홈 화면 빈 곳을 길게 눌러 + → "캐릭터 위젯" → "할 일"(medium), "디데이"(small), "캘린더"(medium) 중 고른다.
3. 캐릭터와 글자가 보이면 정상. 앱에서 캐릭터를 만들기 전에는 "앱에서 캐릭터를 만들어 주세요" 가 보인다.

템플릿 렌더 PNG 다시 만들기: `TEST_RUNNER_WIDGET_RENDER_DIR=<폴더> xcodebuild test …` (환경변수가 없으면 렌더 테스트는 건너뛴다). 템플릿 뷰와 D-day 계산은 `Shared/` 에 있어 앱의 위젯 미리보기도 같은 뷰를 쓴다.

자동으로 확인한 것은 앱 화면과 위젯 익스텐션의 앱 임베드뿐이다. 홈 화면에서 위젯이 그려지는 것은 아직 확인하지 못했다. 실기기도 확인하지 못했다.

## 로컬 서버에 붙여 실행하기
1. 서버: `cd server && ./gradlew bootRun --args='--app.security.access-code=<임의 값>'` (가짜 이미지 공급자, 포트 8080).
2. `ios/Local.xcconfig` 에 `API_BASE_URL = http:/$()/localhost:8080` 과 `DEMO_ACCESS_CODE = <같은 값>` 두 줄을 쓰고 다시 빌드한다.
3. 다시 빌드해 연다. `API_BASE_URL` 이 있으면 진짜 서버가 기본이다(가짜로 돌리려면 실행 인자 `-fakeApi`, 가짜일 때는 화면 맨 위에 주황색 "가짜 데이터 모드" 띠가 뜬다). 시뮬레이터의 localhost 는 ATS 예외 없이 열렸다. 실기기는 Mac 의 LAN 주소를 쓰는데 `http` 라 ATS 가 막을 수 있다(확인 못 함).
4. 화면을 누르는 자동 확인: `TEST_RUNNER_LIVE_E2E=1 xcodebuild test …` (`UITests/LiveFlowUITests.swift`, 서버가 떠 있어야 하며 앱을 지운 상태에서 시작).
