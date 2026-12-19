import SwiftUI
import WidgetKit

struct TemplateEntry: TimelineEntry {
    let date: Date
    let input: TemplateInput
}

enum TemplateKind {
    case todo, dday, calendar
    var root: TemplateRoot.Kind {
        switch self { case .todo: .todo; case .dday: .dday; case .calendar: .calendar }
    }
}

struct TemplateProvider: TimelineProvider {
    let kind: TemplateKind
    private func entry(_ now: Date) -> TemplateEntry {
        let store = SharedStore()
        return TemplateEntry(date: now, input: TemplateInput(
            data: store?.readData(), png: store?.readCharacter(), now: now,
            events: MockCalendarProvider().events(on: now)))
    }
    func placeholder(in context: Context) -> TemplateEntry {
        TemplateEntry(date: .now, input: TemplateInput(data: nil, png: nil))
    }
    func getSnapshot(in context: Context, completion: @escaping (TemplateEntry) -> Void) {
        completion(entry(.now))
    }
    func getTimeline(in context: Context, completion: @escaping (Timeline<TemplateEntry>) -> Void) {
        let now = Date.now
        // 할 일은 앱이 reloadAllTimelines 할 때만 갱신. 날짜가 나오는 위젯은 자정에 갱신.
        let policy: TimelineReloadPolicy = kind == .todo ? .never : .after(WidgetLogic.nextMidnight(after: now))
        completion(Timeline(entries: [entry(now)], policy: policy))
    }
}

struct TemplateWidgetView: View {
    let entry: TemplateEntry
    let kind: TemplateKind
    var body: some View {
        TemplateRoot(input: entry.input, kind: kind.root)
            .containerBackground(for: .widget) {
                Color(hex: entry.input.data?.palette.background ?? "#FFFFFF")
            }
    }
}

struct TodoWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "TodoWidget", provider: TemplateProvider(kind: .todo)) {
            TemplateWidgetView(entry: $0, kind: .todo)
        }
        .configurationDisplayName("할 일")
        .description("내 캐릭터와 오늘의 할 일 목록")
        .supportedFamilies([.systemMedium])
    }
}

struct DDayWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "DDayWidget", provider: TemplateProvider(kind: .dday)) {
            TemplateWidgetView(entry: $0, kind: .dday)
        }
        .configurationDisplayName("디데이")
        .description("내 캐릭터와 다가오는 날까지 남은 날수")
        .supportedFamilies([.systemSmall])
    }
}

struct CalendarWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "CalendarWidget", provider: TemplateProvider(kind: .calendar)) {
            TemplateWidgetView(entry: $0, kind: .calendar)
        }
        .configurationDisplayName("캘린더")
        .description("오늘 날짜와 일정, 그리고 내 캐릭터")
        .supportedFamilies([.systemMedium])
    }
}
