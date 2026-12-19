import XCTest


final class ColorContrastTests: XCTestCase {
    func testBlackWhite() { XCTAssertEqual(ColorContrast.ratio("#000000", "#FFFFFF")!, 21, accuracy: 0.01) }
    func testSame() { XCTAssertEqual(ColorContrast.ratio("#123456", "123456")!, 1, accuracy: 0.001) }
    func testInvalid() { XCTAssertNil(ColorContrast.ratio("zzz", "#FFFFFF")) }
    func testKnownGray() { XCTAssertEqual(ColorContrast.ratio("#777777", "#FFFFFF")!, 4.48, accuracy: 0.02) }
    func testKeepsReadable() {
        XCTAssertEqual(ColorContrast.readableText(text: "#3A2A20", background: "#FFF4E8"), "#3A2A20")
    }
    func testFixesLowContrastOnDark() {
        XCTAssertEqual(ColorContrast.readableText(text: "#222222", background: "#111111"), "#FFFFFF")
    }
    func testFixesLowContrastOnLight() {
        XCTAssertEqual(ColorContrast.readableText(text: "#EEEEEE", background: "#FFFFFF"), "#000000")
    }
}

final class WidgetDataTests: XCTestCase {
    func testRoundTrip() throws {
        let data = try JSONEncoder().encode(WidgetData.sample)
        XCTAssertEqual(try JSONDecoder().decode(WidgetData.self, from: data), WidgetData.sample)
    }
    func testDecodesDesignShape() throws {
        let json = ##"{"schemaVersion":1,"palette":{"background":"#FFF4E8","text":"#3A2A20","accent":"#5E8C3A"},"todos":[{"id":"1","title":"물 마시기","done":false}],"dday":{"title":"면접","date":"2026-12-24"},"characterLayout":{"scale":1.0,"offsetX":0,"offsetY":0}}"##
        XCTAssertEqual(try JSONDecoder().decode(WidgetData.self, from: Data(json.utf8)), WidgetData.sample)
    }
    func testStoreRoundTrip() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let store = SharedStore(directory: dir)
        XCTAssertNil(store.readData())
        try store.writeData(.sample); try store.writeCharacter(Data([1, 2, 3]))
        XCTAssertEqual(store.readData(), .sample)
        XCTAssertEqual(store.readCharacter(), Data([1, 2, 3]))
    }
}
