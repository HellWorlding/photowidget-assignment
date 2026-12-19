import XCTest

/// 실행 인자 없이 열면 진짜 서버(가짜 데이터 띠 없음), `-fakeApi` 면 띠가 뜬다.
/// 서버 주소(`API_BASE_URL`)가 들어간 빌드에서만 의미가 있다. 스크린샷은 xcresult 첨부로 남긴다.
final class LaunchModeUITests: XCTestCase {
    func testDefaultLaunchUsesLiveServer() {
        let app = XCUIApplication()
        app.launch()
        XCTAssertTrue(app.staticTexts["나만의 캐릭터 위젯 만들기"].waitForExistence(timeout: 10)
                      || app.buttons["새 캐릭터 만들기"].waitForExistence(timeout: 2), "첫 화면 없음")
        attach(app, "default-launch")
        XCTAssertFalse(app.otherElements["fakeApiBanner"].exists || app.staticTexts["가짜 데이터 모드 · 서버에 연결되지 않음"].exists,
                       "인자 없이 열었는데 가짜 데이터 띠가 떴다")
    }

    func testFakeFlagShowsBanner() {
        let app = XCUIApplication()
        app.launchArguments = ["-fakeApi"]
        app.launch()
        XCTAssertTrue(app.staticTexts["가짜 데이터 모드 · 서버에 연결되지 않음"].waitForExistence(timeout: 10), "가짜인데 띠가 없다")
        attach(app, "fake-launch")
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a)
    }
}
