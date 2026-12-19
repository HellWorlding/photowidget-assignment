import Foundation

/// 위젯 템플릿이 쓰는 순수 함수들(테스트 대상).
enum WidgetLogic {
    /// "yyyy-MM-dd" → 오늘(now)로부터 남은 일수. 지난 날짜는 음수. 형식이 틀리면 nil.
    static func daysUntil(_ dateString: String, now: Date, calendar: Calendar = .current) -> Int? {
        let parts = dateString.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return nil }
        var comps = DateComponents()
        comps.year = parts[0]; comps.month = parts[1]; comps.day = parts[2]
        guard let target = calendar.date(from: comps) else { return nil }
        return calendar.dateComponents([.day],
                                       from: calendar.startOfDay(for: now),
                                       to: calendar.startOfDay(for: target)).day
    }

    /// 3 → "D-3", 0 → "D-DAY", -3 → "D+3"
    static func ddayLabel(days: Int) -> String {
        days > 0 ? "D-\(days)" : (days == 0 ? "D-DAY" : "D+\(-days)")
    }

    /// "12월 19일 (토)" 형식(ko 고정, 로캘·설정과 무관).
    static func dateLabel(_ date: Date, calendar: Calendar = .current) -> String {
        let c = calendar.dateComponents([.month, .day, .weekday], from: date)
        let names = ["일", "월", "화", "수", "목", "금", "토"]
        let w = names[((c.weekday ?? 1) - 1 + 7) % 7]
        return "\(c.month ?? 1)월 \(c.day ?? 1)일 (\(w))"
    }

    static func remainingCount(_ todos: [WidgetData.Todo]) -> Int { todos.filter { !$0.done }.count }

    /// 다음 자정(디데이·캘린더 갱신 시점).
    static func nextMidnight(after now: Date, calendar: Calendar = .current) -> Date {
        calendar.nextDate(after: now, matching: DateComponents(hour: 0, minute: 0, second: 0),
                          matchingPolicy: .nextTime) ?? now.addingTimeInterval(3600)
    }
}

struct CalendarEvent: Equatable, Identifiable {
    var id: String { time + title }
    let time: String   // "14:00"
    let title: String
}

/// 일정 공급자. 이 과제에서는 Mock 만 쓴다(실제 캘린더 연동 금지).
protocol CalendarProvider {
    func events(on date: Date) -> [CalendarEvent]
}

struct MockCalendarProvider: CalendarProvider {
    func events(on date: Date) -> [CalendarEvent] {
        [CalendarEvent(time: "10:00", title: "팀 회의"),
         CalendarEvent(time: "14:00", title: "디자인 리뷰"),
         CalendarEvent(time: "19:30", title: "저녁 운동")]
    }
}
