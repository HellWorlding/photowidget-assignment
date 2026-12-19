import SwiftUI

/// 앱 전용 공용 스타일: 입력 요소 하나(또는 관련 묶음 하나) = 카드 하나.
/// 카드 = 시스템 보조 배경 + 모서리 14 + 안쪽 여백 12 + 얇은 테두리(`separator`, 1pt). 라벨은 카드 안 위쪽 작은 제목.
/// 버튼은 두 종류만: 기본 `.bordered`, 강조 `.borderedProminent`.
enum CardMetrics {
    static let radius: CGFloat = 14
    static let padding: CGFloat = 12
    static let border: CGFloat = 1
}

extension View {
    /// 카드 겉모양(배경·모서리·테두리)만 입힌다. 여백은 호출한 쪽에서.
    func cardSurface() -> some View {
        background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: CardMetrics.radius, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: CardMetrics.radius, style: .continuous)
                .stroke(Color(.separator), lineWidth: CardMetrics.border))
    }
}

/// 라벨이 달린 입력 카드. 제목은 카드 안 위쪽, 작게.
struct CardField<Content: View>: View {
    var title: String?
    var trailing: String?
    @ViewBuilder var content: Content

    init(_ title: String? = nil, trailing: String? = nil, @ViewBuilder content: () -> Content) {
        self.title = title; self.trailing = trailing; self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if title != nil || trailing != nil {
                HStack {
                    if let title { Text(title).font(.footnote.weight(.semibold)).foregroundStyle(.secondary) }
                    Spacer(minLength: 0)
                    if let trailing { Text(trailing).font(.footnote.monospacedDigit()).foregroundStyle(.secondary) }
                }
            }
            content
        }
        .padding(CardMetrics.padding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .cardSurface()
    }
}

/// 라벨 없는 한 줄·여러 줄 입력 칸: 그 자체가 카드.
struct CardTextFieldStyle: TextFieldStyle {
    func _body(configuration: TextField<Self._Label>) -> some View {
        configuration
            .padding(CardMetrics.padding)
            .cardSurface()
    }
}

extension TextFieldStyle where Self == CardTextFieldStyle {
    static var card: CardTextFieldStyle { CardTextFieldStyle() }
}

/// 선택 칩(스타일·분위기·예시 문구 공용). 켜지면 강조색, 꺼지면 카드 배경 + 같은 테두리.
struct CardChip: View {
    let title: String
    var isOn = false
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(title).font(.subheadline).lineLimit(1).minimumScaleFactor(0.8)
                .padding(.horizontal, 14).padding(.vertical, 8)
                .background(isOn ? Color.accentColor : Color(.secondarySystemBackground), in: Capsule())
                .overlay(Capsule().stroke(isOn ? Color.accentColor : Color(.separator), lineWidth: CardMetrics.border))
                .foregroundStyle(isOn ? Color.white : Color.primary)
        }
        .buttonStyle(.plain)
    }
}

/// 입력 글자 수 표시 "12/300".
struct CountLabel: View {
    let count: Int, max: Int
    var body: some View {
        Text("\(count)/\(max)").font(.footnote.monospacedDigit()).foregroundStyle(.secondary)
    }
}

/// 자식을 왼쪽에서 오른쪽으로 놓다가 폭을 넘으면 줄을 바꾸는 레이아웃.
struct WrapLayout: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        arrange(in: proposal.width ?? .infinity, subviews).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let r = arrange(in: bounds.width, subviews)
        for (i, f) in r.frames.enumerated() {
            subviews[i].place(at: CGPoint(x: bounds.minX + f.minX, y: bounds.minY + f.minY), proposal: ProposedViewSize(f.size))
        }
    }

    private func arrange(in width: CGFloat, _ subviews: Subviews) -> (size: CGSize, frames: [CGRect]) {
        var x: CGFloat = 0, y: CGFloat = 0, rowH: CGFloat = 0, maxX: CGFloat = 0
        var frames: [CGRect] = []
        for v in subviews {
            let s = v.sizeThatFits(.unspecified)
            if x > 0, x + s.width > width { x = 0; y += rowH + spacing; rowH = 0 }
            frames.append(CGRect(x: x, y: y, width: s.width, height: s.height))
            x += s.width + spacing; rowH = max(rowH, s.height); maxX = max(maxX, x - spacing)
        }
        return (CGSize(width: maxX, height: y + rowH), frames)
    }
}
