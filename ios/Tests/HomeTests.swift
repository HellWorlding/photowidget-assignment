import XCTest

// HomeLogic 은 App/Home/HomeLogic.swift 를 Tests/HomeLogic.swift 링크로 함께 컴파일한다.

final class HomeLogicTests: XCTestCase {
    private func todos(_ n: Int) -> [WidgetData.Todo] {
        (0..<n).map { .init(id: "\($0)", title: "할 일 \($0)", done: false) }
    }

    func testAddTrimsAndAppends() {
        let r = HomeLogic.adding("  물 마시기 ", to: [], id: "a")
        XCTAssertEqual(r, [.init(id: "a", title: "물 마시기", done: false)])
    }
    func testAddIgnoresEmpty() { XCTAssertEqual(HomeLogic.adding("   ", to: todos(1)), todos(1)) }
    func testAddStopsAtTen() {
        XCTAssertEqual(HomeLogic.adding("열한 번째", to: todos(10)).count, 10)
        XCTAssertEqual(HomeLogic.adding("열 번째", to: todos(9)).count, 10)
    }
    func testRemove() { XCTAssertEqual(HomeLogic.removing(id: "1", from: todos(3)).map(\.id), ["0", "2"]) }
    func testToggleTwice() {
        let once = HomeLogic.toggling(id: "1", in: todos(3))
        XCTAssertEqual(once.map(\.done), [false, true, false])
        XCTAssertEqual(HomeLogic.toggling(id: "1", in: once), todos(3))
    }
    func testRenameKeepsDone() {
        let r = HomeLogic.renaming(id: "0", to: "새 제목", in: HomeLogic.toggling(id: "0", in: todos(1)))
        XCTAssertEqual(r, [.init(id: "0", title: "새 제목", done: true)])
    }
    func testCleanedDropsEmptyTitles() {
        let r = HomeLogic.cleaned(HomeLogic.renaming(id: "1", to: "  ", in: todos(3)))
        XCTAssertEqual(r.map(\.id), ["0", "2"])
    }

    func testDateRoundTrip() {
        let d = HomeLogic.date(from: "2026-12-24")!
        XCTAssertEqual(HomeLogic.dateString(d), "2026-12-24")
        XCTAssertNil(HomeLogic.date(from: "내일"))
    }

    private let palette = Palette(primary: "#E8571E", accent: "#5E8C3A", background: "#FFF4E8", text: "#3A2A20")

    func testPaletteConversion() {
        XCTAssertEqual(HomeLogic.widgetPalette(palette), .init(background: "#FFF4E8", text: "#3A2A20", accent: "#5E8C3A"))
    }
    func testAdoptingEmptyState() {
        let d = HomeLogic.adopting(palette: palette, existing: nil, now: HomeLogic.date(from: "2026-12-20")!)
        XCTAssertEqual(d.todos, [])
        XCTAssertEqual(d.dday.date, "2026-12-27")
        XCTAssertEqual(d.palette.accent, "#5E8C3A")
    }
    func testAdoptingKeepsExistingTodosAndDDayButTakesNewPalette() {
        var old = WidgetData.sample
        old.palette = .init(background: "#000000", text: "#FFFFFF", accent: "#FF0000")
        let d = HomeLogic.adopting(palette: palette, existing: old)
        XCTAssertEqual(d.todos, old.todos)
        XCTAssertEqual(d.dday, old.dday)
        XCTAssertEqual(d.palette.background, "#FFF4E8")
    }

    func testStoreRoundTripAndKeepsEdits() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let store = SharedStore(directory: dir)
        let png = Data([1, 2, 3])
        let first = try HomeLogic.store(character: png, palette: palette, in: store)
        XCTAssertEqual(store.readCharacter(), png)
        XCTAssertEqual(store.readData(), first)
        // 편집 → 저장 → 다른 캐릭터 채택: 할 일은 남고 팔레트만 바뀐다.
        var edited = first
        edited.todos = HomeLogic.adding("운동", to: edited.todos, id: "x")
        try store.writeData(edited)
        let other = Palette(primary: "#111111", accent: "#222222", background: "#EEEEEE", text: "#000000")
        let second = try HomeLogic.store(character: Data([9]), palette: other, in: store)
        XCTAssertEqual(second.todos.map(\.title), ["운동"])
        XCTAssertEqual(store.readData()?.palette.background, "#EEEEEE")
        XCTAssertEqual(store.readCharacter(), Data([9]))
    }
}

/// 저장 → 갱신 호출 → 위젯 익스텐션이 읽는 경로(SharedStore.readData)로 같은 값이 보이는지.
@MainActor
final class HomeModelSaveTests: XCTestCase {
    func testEditsAreWrittenAndReloaded() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let store = SharedStore(directory: dir)
        try store.writeCharacter(Data([1]))
        try store.writeData(.sample)
        var reloads = 0
        let m = HomeModel(store: store, reload: { reloads += 1 })
        XCTAssertTrue(m.hasCharacter)

        m.newTodo = "책 읽기"; m.addTodo()
        XCTAssertEqual(reloads, 1)
        XCTAssertEqual(SharedStore(directory: dir).readData()?.todos.map(\.title), ["물 마시기", "책 읽기"])

        m.toggleTodo("1")
        XCTAssertEqual(SharedStore(directory: dir).readData()?.todos.first?.done, true)
        m.removeTodo("1")
        m.setDDayDate(HomeLogic.date(from: "2027-01-02")!)
        XCTAssertEqual(SharedStore(directory: dir).readData()?.dday.date, "2027-01-02")
        XCTAssertEqual(reloads, 4)

        // 글자 입력은 flush 때 저장되고, 빈 제목은 저장본에서 빠진다(남은 1개를 비움).
        m.renameTodo(m.data!.todos[0].id, "  ")
        m.flush()
        XCTAssertEqual(SharedStore(directory: dir).readData()?.todos.count, 0)
        XCTAssertEqual(m.previewData?.todos.count, 0)
    }
}
