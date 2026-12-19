import Foundation

/// 할 일·디데이 편집과 캐릭터 → 위젯 데이터 변환. 뷰와 떼어 낸 순수 함수(테스트 대상).
/// 이 파일은 테스트 타깃에도 같은 이름의 링크(Tests/HomeLogic.swift)로 컴파일된다.
enum HomeLogic {
    /// 위젯은 4줄만 보여 주지만 앱에서는 10개까지 적을 수 있다.
    static let maxTodos = 10
    static let widgetVisibleTodos = 4

    // MARK: 할 일

    /// 빈 제목이거나 상한이면 그대로 돌려준다.
    static func adding(_ title: String, to todos: [WidgetData.Todo], id: String = UUID().uuidString) -> [WidgetData.Todo] {
        let t = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty, todos.count < maxTodos else { return todos }
        return todos + [.init(id: id, title: t, done: false)]
    }

    static func removing(id: String, from todos: [WidgetData.Todo]) -> [WidgetData.Todo] {
        todos.filter { $0.id != id }
    }

    static func toggling(id: String, in todos: [WidgetData.Todo]) -> [WidgetData.Todo] {
        todos.map { $0.id == id ? .init(id: $0.id, title: $0.title, done: !$0.done) : $0 }
    }

    /// 제목 수정. 글자를 지우는 중일 수 있으므로 빈 값도 받는다(저장 때 걸러낸다).
    static func renaming(id: String, to title: String, in todos: [WidgetData.Todo]) -> [WidgetData.Todo] {
        todos.map { $0.id == id ? .init(id: $0.id, title: title, done: $0.done) : $0 }
    }

    /// 저장 직전 정리: 제목이 빈 항목은 뺀다.
    static func cleaned(_ todos: [WidgetData.Todo]) -> [WidgetData.Todo] {
        todos.filter { !$0.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }

    // MARK: 디데이

    static func dateString(_ date: Date, calendar: Calendar = .current) -> String {
        let c = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", c.year ?? 1970, c.month ?? 1, c.day ?? 1)
    }

    static func date(from string: String, calendar: Calendar = .current) -> Date? {
        let p = string.split(separator: "-").compactMap { Int($0) }
        guard p.count == 3 else { return nil }
        return calendar.date(from: DateComponents(year: p[0], month: p[1], day: p[2]))
    }

    // MARK: 캐릭터 → 위젯 데이터

    static func widgetPalette(_ p: Palette) -> WidgetData.Palette {
        .init(background: p.background, text: p.text, accent: p.accent)
    }

    /// 캐릭터를 채택할 때의 위젯 데이터. 할 일·디데이·배치는 기존 값을 유지하고, 없으면 빈 상태.
    static func adopting(palette: Palette, existing: WidgetData?, now: Date = .now, calendar: Calendar = .current) -> WidgetData {
        let week = calendar.date(byAdding: .day, value: 7, to: now) ?? now
        return WidgetData(
            palette: widgetPalette(palette),
            todos: existing?.todos ?? [],
            dday: existing?.dday ?? .init(title: "디데이", date: dateString(week, calendar: calendar)),
            // 새 캐릭터는 모양이 달라 이전 크기·위치 조정이 맞지 않으므로 초기화한다(팀장 결정). 할 일·디데이는 유지.
            characterLayout: .init(scale: 1.0, offsetX: 0, offsetY: 0))
    }

    /// 채택한 캐릭터를 공유 저장소에 쓴다. 쓴 데이터를 돌려준다.
    @discardableResult
    static func store(character png: Data, palette: Palette, in store: SharedStore, now: Date = .now) throws -> WidgetData {
        let data = adopting(palette: palette, existing: store.readData(), now: now)
        try store.writeCharacter(png)
        try store.writeData(data)
        AdjustLogic.writeOriginalBackground(data.palette.background, in: store)
        return data
    }
}
