import XCTest

/// 로컬 서버(가짜 이미지 공급자)에 붙여 화면을 실제로 누르는 확인. 서버가 떠 있고 `TEST_RUNNER_LIVE_E2E=1` 일 때만 돈다.
/// 스크린샷은 `TEST_RUNNER_LIVE_SHOTS` 폴더에 쓴다. 앱을 미리 지워 첫 실행 상태에서 시작한다(simctl uninstall).
final class LiveFlowUITests: XCTestCase {
    private var app: XCUIApplication!
    private let env = ProcessInfo.processInfo.environment

    override func setUpWithError() throws {
        try XCTSkipUnless(env["LIVE_E2E"] == "1", "LIVE_E2E=1 일 때만 실행")
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchArguments = ["-liveApi"]
    }

    private func shot(_ name: String) {
        guard let dir = env["LIVE_SHOTS"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(name).png"))
    }

    private func tap(_ label: String, timeout: TimeInterval = 10) {
        let b = app.buttons[label].firstMatch
        XCTAssertTrue(b.waitForExistence(timeout: timeout), "버튼 없음: \(label)")
        b.tap()
    }

    /// "다시 뽑기" → 입력창에서 예시 칩을 눌러 요청을 채우고 보낸다.
    private func reroll(send: Bool = true) {
        tap("다시 뽑기")
        tap("더 귀엽게")
        if send { tap("이 요청으로 다시 뽑기") }
    }

    private func see(_ text: String, timeout: TimeInterval = 90) {
        XCTAssertTrue(app.staticTexts[text].firstMatch.waitForExistence(timeout: timeout), "글 없음: \(text)")
    }

    private func toSurvey() {
        tap("시작하기")
        let sw = app.switches.firstMatch
        XCTAssertTrue(sw.waitForExistence(timeout: 5))
        for _ in 0..<3 where (sw.value as? String) != "1" {
            sw.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
            sleep(1)
        }
        tap("계속"); tap("샘플 사진 쓰기"); tap("다음")
        see("어떤 캐릭터를 원하세요?", timeout: 20)
    }

    /// 첫 카드는 접근성 요소로 잡히지 않아 좌표로 누른다.
    private func pickFirstCandidate() {
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.19, dy: 0.22)).tap()
        XCTAssertTrue(app.buttons["이 캐릭터로 정하기"].isEnabled, "카드 선택 안 됨")
    }

    /// 고정 칩 → 후보 → 다시 뽑기 → 선택 → 위젯 세트 → 할 일 편집 → 앱 재시작 후 복원.
    func test1_fullLap() {
        app.launch()
        toSurvey()
        tap("수채화")
        tap("캐릭터 만들기")
        see("보통 1분 안에 끝나요", timeout: 15)
        sleep(2); shot("1-waiting")
        see("마음에 드는 캐릭터를 골라 주세요")
        sleep(1); shot("2-candidates")
        reroll()
        see("보통 1분 안에 끝나요", timeout: 15)
        see("마음에 드는 캐릭터를 골라 주세요")
        XCTAssertTrue(app.staticTexts["다시 뽑기 4회 남음 (총 5회)"].waitForExistence(timeout: 5))
        shot("3-candidates-reroll")
        pickFirstCandidate()
        tap("이 캐릭터로 정하기")
        see("이 캐릭터로 정했어요!", timeout: 10)
        tap("위젯 세트로 넘어가기")
        see("내 위젯 세트", timeout: 20)
        let add = app.textFields["할 일 추가"]
        XCTAssertTrue(add.waitForExistence(timeout: 5))
        add.tap(); add.typeText("라이브 확인 할 일"); tap("추가")
        sleep(1); shot("4-home")
        app.terminate()
        app.launch()
        see("내 위젯 세트", timeout: 20)
        XCTAssertTrue(app.textFields["라이브 확인 할 일"].waitForExistence(timeout: 5), "재시작 뒤 할 일 복원")
        shot("5-restored")
    }

    /// [기타] 로 스타일·분위기 글을 보내 후보까지.
    func test2_customChips() {
        app.launch()
        // 앞 시험이 끝난 앱은 위젯 세트로 복원된다: 새로 시작한다.
        if app.staticTexts["내 위젯 세트"].waitForExistence(timeout: 15) {
            let b = app.buttons["새 캐릭터 만들기"]
            for _ in 0..<4 where !b.isHittable { app.swipeUp() }
            b.tap()
        }
        toSurvey()
        app.buttons.matching(identifier: "기타").element(boundBy: 0).tap()
        shot("6a-after-etc")
        let st = app.textFields["예: 크레파스 낙서"]
        XCTAssertTrue(st.waitForExistence(timeout: 5)); st.tap(); st.typeText("크레파스 낙서")
        app.buttons.matching(identifier: "기타").element(boundBy: 1).tap()
        let md = app.textFields["예: 비 오는 오후"]
        XCTAssertTrue(md.waitForExistence(timeout: 5)); md.tap(); md.typeText("비 오는 오후")
        shot("6-survey-custom")
        tap("캐릭터 만들기")
        see("마음에 드는 캐릭터를 골라 주세요")
    }

    // MARK: 오류 경로 — 서버 `error.message` 가 화면에 그대로 나오는지. 각 시험은 서버·앱 설정이 달라 따로 돌린다.

    /// 접근 코드가 틀리거나 없는 앱 빌드로: 설문 저장이 401.
    func test3_unauthorized() {
        app.launch()
        toSurvey()
        tap("캐릭터 만들기")
        see("접근 코드가 필요해요.", timeout: 15)
        shot("7-401")
    }

    /// `--app.limits.daily-image-calls=7` 서버로: 첫 라운드는 되고 다시 뽑기는 429.
    func test4_dailyLimit() {
        app.launch()
        toSurvey()
        tap("캐릭터 만들기")
        see("마음에 드는 캐릭터를 골라 주세요")
        reroll()
        see("오늘 만들 수 있는 양을 모두 썼어요. 내일 다시 시도해 주세요.", timeout: 15)
        shot("8-429")
    }

    /// 서버를 끈 채로: 사진 올리기에서 연결 실패.
    func test5_serverDown() {
        app.launch()
        tap("시작하기")
        let sw = app.switches.firstMatch
        XCTAssertTrue(sw.waitForExistence(timeout: 5))
        for _ in 0..<3 where (sw.value as? String) != "1" {
            sw.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
            sleep(1)
        }
        tap("계속"); tap("샘플 사진 쓰기"); tap("다음")
        see("서버에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.", timeout: 20)
        shot("9-down")
    }
}
