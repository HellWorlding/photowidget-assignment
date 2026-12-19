import SwiftUI

/// 템플릿 뷰에 넘기는 입력. 위젯과 렌더 테스트가 같은 뷰를 쓴다.
struct TemplateInput {
    var data: WidgetData?
    var png: Data?
    var now: Date = .now
    var events: [CalendarEvent] = MockCalendarProvider().events(on: .now)
}

struct TemplateColors {
    let bg: Color, text: Color, sub: Color, accent: Color
    init(_ p: WidgetData.Palette) {
        let t = ColorContrast.readableText(text: p.text, background: p.background)
        bg = Color(hex: p.background); text = Color(hex: t)
        sub = Color(hex: t).opacity(0.7)
        accent = Color(hex: ColorContrast.readableText(text: p.accent, background: p.background, minRatio: 3))
    }
}

/// 캐릭터 슬롯: 슬롯 경계 안에 aspect fit, 그 위에 scale·offset(슬롯 크기 대비 비율).
struct CharacterSlot: View {
    let png: Data?
    let layout: WidgetData.CharacterLayout
    var alignment: Alignment = .center
    var body: some View {
        GeometryReader { geo in
            if let png, let img = UIImage(data: png) {
                Image(uiImage: img).resizable().scaledToFit()
                    .scaleEffect(layout.scale)
                    .offset(x: layout.offsetX * geo.size.width, y: layout.offsetY * geo.size.height)
                    .frame(width: geo.size.width, height: geo.size.height, alignment: alignment)
            }
        }
        .clipped()
    }
}

struct PlaceholderView: View {
    var body: some View {
        VStack(spacing: 6) {
            Image(systemName: "sparkles").font(.title2)
            Text("앱에서 캐릭터를 만들어 주세요").font(.footnote).multilineTextAlignment(.center)
        }
        .foregroundStyle(.secondary)
        .padding()
    }
}

/// 배경은 위젯에서는 containerBackground 가 맡고, 렌더 테스트에서는 이 뷰가 깐다.
struct TemplateRoot: View {
    let input: TemplateInput
    let kind: Kind
    enum Kind { case todo, dday, calendar }
    var body: some View {
        if let d = input.data, input.png != nil {
            let c = TemplateColors(d.palette)
            Group {
                switch kind {
                case .todo: TodoTemplate(input: input, data: d, c: c)
                case .dday: DDayTemplate(input: input, data: d, c: c)
                case .calendar: CalendarTemplate(input: input, data: d, c: c)
                }
            }
        } else {
            PlaceholderView()
        }
    }
}

struct TodoTemplate: View {
    let input: TemplateInput, data: WidgetData, c: TemplateColors
    var body: some View {
        let shown = Array(data.todos.prefix(4))
        ThirdsRow(characterFirst: true) {
            CharacterSlot(png: input.png, layout: data.characterLayout, alignment: .bottom)
        } info: {
            VStack(alignment: .leading, spacing: 5) {
                Text("남은 할 일 \(WidgetLogic.remainingCount(data.todos))개")
                    .font(.caption.bold()).foregroundStyle(c.accent)
                if shown.isEmpty {
                    Text("할 일이 없어요").font(.subheadline).foregroundStyle(c.sub)
                }
                ForEach(shown) { t in
                    HStack(spacing: 6) {
                        Image(systemName: t.done ? "checkmark.circle.fill" : "circle")
                            .foregroundStyle(t.done ? c.accent : c.sub)
                        Text(t.title).lineLimit(1).strikethrough(t.done)
                            .foregroundStyle(t.done ? c.sub : c.text)
                    }
                    .font(.subheadline)
                }
                Spacer(minLength: 0)
            }
        }
    }
}

struct DDayTemplate: View {
    let input: TemplateInput, data: WidgetData, c: TemplateColors
    var body: some View {
        let days = WidgetLogic.daysUntil(data.dday.date, now: input.now)
        VStack(spacing: 2) {
            CharacterSlot(png: input.png, layout: data.characterLayout)
                .frame(maxHeight: .infinity)
            Text(data.dday.title).font(.footnote).lineLimit(1).foregroundStyle(c.text)
            Text(days.map(WidgetLogic.ddayLabel) ?? "--")
                .font(.title2.bold()).foregroundStyle(c.accent)
                .minimumScaleFactor(0.7).lineLimit(1)
        }
    }
}

struct CalendarTemplate: View {
    let input: TemplateInput, data: WidgetData, c: TemplateColors
    private var weekday: String {
        let f = DateFormatter(); f.locale = Locale(identifier: "ko_KR"); f.dateFormat = "EEEE"
        return f.string(from: input.now)
    }
    var body: some View {
        let day = Calendar.current.component(.day, from: input.now)
        ThirdsRow(characterFirst: false) {
            CharacterSlot(png: input.png, layout: data.characterLayout, alignment: .bottom)
        } info: {
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text("\(day)").font(.system(size: 34, weight: .bold)).foregroundStyle(c.accent)
                    Text(weekday).font(.subheadline.bold()).foregroundStyle(c.text)
                }
                ForEach(input.events.prefix(3)) { e in
                    HStack(spacing: 6) {
                        Text(e.time).font(.caption.monospacedDigit()).foregroundStyle(c.sub)
                        Text(e.title).font(.caption).lineLimit(1).foregroundStyle(c.text)
                    }
                }
                Spacer(minLength: 0)
            }
        }
    }
}

/// 캐릭터 1/3 + 정보 2/3 가로 배치.
struct ThirdsRow<Slot: View, Info: View>: View {
    let characterFirst: Bool
    @ViewBuilder let slot: Slot
    @ViewBuilder let info: Info
    init(characterFirst: Bool, @ViewBuilder slot: () -> Slot, @ViewBuilder info: () -> Info) {
        self.characterFirst = characterFirst; self.slot = slot(); self.info = info()
    }
    var body: some View {
        GeometryReader { geo in
            let gap: CGFloat = 8
            let w = geo.size.width - gap
            HStack(spacing: gap) {
                if characterFirst { slot.frame(width: w / 3) }
                info.frame(width: w * 2 / 3, alignment: .leading)
                if !characterFirst { slot.frame(width: w / 3) }
            }
            .frame(height: geo.size.height)
        }
    }
}
