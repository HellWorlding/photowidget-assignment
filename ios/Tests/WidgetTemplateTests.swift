import XCTest
import SwiftUI

final class WidgetLogicTests: XCTestCase {
    private var cal: Calendar { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "Asia/Seoul")!; return c }
    private func date(_ s: String) -> Date {
        let f = DateFormatter(); f.calendar = cal; f.timeZone = cal.timeZone; f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f.date(from: s)!
    }

    func testBefore() { XCTAssertEqual(WidgetLogic.daysUntil("2026-12-24", now: date("2026-12-19 10:00:00"), calendar: cal), 5) }
    func testSameDayLateNight() { XCTAssertEqual(WidgetLogic.daysUntil("2026-12-24", now: date("2026-12-24 23:59:59"), calendar: cal), 0) }
    func testAfterMidnight() { XCTAssertEqual(WidgetLogic.daysUntil("2026-12-24", now: date("2026-12-25 00:00:01"), calendar: cal), -1) }
    func testJustBeforeMidnight() { XCTAssertEqual(WidgetLogic.daysUntil("2026-12-25", now: date("2026-12-24 23:59:59"), calendar: cal), 1) }
    func testInvalid() { XCTAssertNil(WidgetLogic.daysUntil("내일", now: .now, calendar: cal)) }
    func testLabels() {
        XCTAssertEqual(WidgetLogic.ddayLabel(days: 5), "D-5")
        XCTAssertEqual(WidgetLogic.ddayLabel(days: 0), "D-DAY")
        XCTAssertEqual(WidgetLogic.ddayLabel(days: -3), "D+3")
    }
    func testNextMidnight() {
        XCTAssertEqual(WidgetLogic.nextMidnight(after: date("2026-12-24 23:59:59"), calendar: cal), date("2026-12-25 00:00:00"))
        XCTAssertEqual(WidgetLogic.nextMidnight(after: date("2026-12-25 00:00:00"), calendar: cal), date("2026-12-26 00:00:00"))
    }
    func testRemaining() {
        let t = [WidgetData.Todo(id: "1", title: "a", done: true), .init(id: "2", title: "b", done: false), .init(id: "3", title: "c", done: false)]
        XCTAssertEqual(WidgetLogic.remainingCount(t), 2)
        XCTAssertEqual(WidgetLogic.remainingCount([]), 0)
    }
    func testMockCalendar() {
        let e = MockCalendarProvider().events(on: .now)
        XCTAssertTrue((2...3).contains(e.count))
    }
}

/// 렌더 결과 PNG 를 만든다(눈으로 확인용). 출력 폴더는 환경변수 WIDGET_RENDER_DIR, 없으면 건너뜀.
@MainActor
final class WidgetRenderTests: XCTestCase {
    private func character() -> Data {
        let r = UIGraphicsImageRenderer(size: CGSize(width: 300, height: 400))
        return r.pngData { _ in
            UIColor(red: 0.45, green: 0.7, blue: 0.3, alpha: 1).setFill()
            UIBezierPath(ovalIn: CGRect(x: 40, y: 120, width: 220, height: 270)).fill()
            UIColor(red: 0.3, green: 0.55, blue: 0.2, alpha: 1).setFill()
            UIBezierPath(ovalIn: CGRect(x: 120, y: 10, width: 60, height: 130)).fill()
            UIColor.white.setFill()
            UIBezierPath(ovalIn: CGRect(x: 90, y: 200, width: 40, height: 40)).fill()
            UIBezierPath(ovalIn: CGRect(x: 170, y: 200, width: 40, height: 40)).fill()
            UIColor.black.setFill()
            UIBezierPath(ovalIn: CGRect(x: 105, y: 215, width: 14, height: 14)).fill()
            UIBezierPath(ovalIn: CGRect(x: 185, y: 215, width: 14, height: 14)).fill()
        }
    }

    private func render(_ name: String, _ kind: TemplateRoot.Kind, _ input: TemplateInput, size: CGSize, dir: URL) throws {
        let bg = Color(hex: input.data?.palette.background ?? "#FFFFFF")
        let view = TemplateRoot(input: input, kind: kind)
            .padding(16).frame(width: size.width, height: size.height).background(bg)
            .clipShape(RoundedRectangle(cornerRadius: 22))
        let r = ImageRenderer(content: view); r.scale = 3
        let png = try XCTUnwrap(r.uiImage?.pngData())
        try png.write(to: dir.appendingPathComponent("\(name).png"))
    }

    func testRenderAll() throws {
        guard let path = ProcessInfo.processInfo.environment["WIDGET_RENDER_DIR"] else { throw XCTSkip("WIDGET_RENDER_DIR 없음") }
        let dir = URL(fileURLWithPath: path)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let png = character()
        let now = ISO8601DateFormatter().date(from: "2026-12-19T09:00:00+09:00")!
        let small = CGSize(width: 158, height: 158), medium = CGSize(width: 338, height: 158)

        var base = WidgetData.sample
        base.todos = [.init(id: "1", title: "물 마시기", done: true), .init(id: "2", title: "보고서 초안 쓰기", done: false),
                      .init(id: "3", title: "장 보기", done: false), .init(id: "4", title: "운동 30분", done: false), .init(id: "5", title: "다섯째", done: false)]
        let basic = TemplateInput(data: base, png: png, now: now)

        var dark = base
        dark.palette = .init(background: "#1B1B2F", text: "#2A2A40", accent: "#222244")  // 대비 교정이 일어난다
        let darkIn = TemplateInput(data: dark, png: png, now: now)

        var edge = base
        edge.todos = []
        edge.dday = .init(title: "아주아주 긴 제목의 시험 날짜 기다리기", date: "2026-12-16")
        let edgeIn = TemplateInput(data: edge, png: png, now: now)
        var long = edge
        long.todos = [.init(id: "1", title: "아주아주아주 긴 제목의 할 일을 한 줄에 다 적어 보기", done: false)]

        let empty = TemplateInput(data: nil, png: nil, now: now)

        for (tag, input) in [("1-basic", basic), ("2-dark", darkIn), ("3-edge", edgeIn), ("4-empty", empty)] {
            try render("\(tag)-todo", .todo, input, size: medium, dir: dir)
            try render("\(tag)-dday", .dday, input, size: small, dir: dir)
            try render("\(tag)-calendar", .calendar, input, size: medium, dir: dir)
        }
        try render("3-edge-todo-longtitle", .todo, TemplateInput(data: long, png: png, now: now), size: medium, dir: dir)
        XCTAssertTrue(ColorContrast.ratio(ColorContrast.readableText(text: dark.palette.text, background: dark.palette.background), dark.palette.background)! >= 4.5)
    }
}
