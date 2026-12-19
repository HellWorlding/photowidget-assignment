import XCTest

/// 사진 단계 위치·확대 조정. 가짜 API 로 돌아서 서버가 필요 없다.
/// 스크린샷은 `TEST_RUNNER_CROP_SHOTS` 폴더가 주어졌을 때만 쓴다.
final class PhotoCropUITests: XCTestCase {
    func testPinchAndDragThenContinue() throws {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-fakeApi"]
        app.launch()
        let start = app.buttons["시작하기"].firstMatch
        XCTAssertTrue(start.waitForExistence(timeout: 10)); start.tap()
        let sw = app.switches.firstMatch
        XCTAssertTrue(sw.waitForExistence(timeout: 5))
        for _ in 0..<3 where (sw.value as? String) != "1" {
            sw.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap(); sleep(1)
        }
        app.buttons["계속"].tap()
        app.buttons["샘플 사진 쓰기"].tap()

        let frame = app.otherElements["photoCropFrame"].firstMatch
        XCTAssertTrue(frame.waitForExistence(timeout: 5), "조정 틀 없음")
        let reset = app.buttons["원래대로"].firstMatch
        XCTAssertFalse(reset.isEnabled, "처음에는 원래대로가 꺼져 있어야 한다")
        shot(app, "crop-1-initial")

        frame.pinch(withScale: 2.2, velocity: 2)
        frame.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.1, thenDragTo: frame.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.75)))
        XCTAssertTrue(reset.isEnabled, "확대·끌기 뒤에는 원래대로가 켜져야 한다")
        shot(app, "crop-2-adjusted")

        app.buttons["다음"].tap()
        XCTAssertTrue(app.staticTexts["어떤 캐릭터를 원하세요?"].waitForExistence(timeout: 15))
    }

    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["CROP_SHOTS"] else { return }
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(name).png"))
    }
}
