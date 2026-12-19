import SwiftUI

/// 위젯 세트 화면의 "조정" 영역: 캐릭터 크기·위치, 배경 색조. AI 없이 횟수 제한 없음.
/// 값은 미리보기에 바로 반영하고, 슬라이더는 손을 뗄 때 저장한다.
struct HomeAdjustView: View {
    @Bindable var model: HomeModel
    let scale: CGFloat
    @State private var baseHex: String?
    @State private var level = 0.5

    private static let medium = CGSize(width: 338, height: 158)

    var body: some View {
        if let d = model.data {
            VStack(alignment: .leading, spacing: 12) {
                Text("조정").font(.headline)
                Text("크기·위치·배경색은 몇 번이든 바꿀 수 있어요.").font(.footnote).foregroundStyle(.secondary)
                WidgetPreview(input: TemplateInput(data: model.previewData, png: model.png), kind: .todo, size: Self.medium, scale: scale)
                slider("크기", value: d.characterLayout.scale, range: AdjustLogic.scaleRange, shown: String(format: "%.0f%%", d.characterLayout.scale * 100)) { v in
                    model.adjust(save: false) { AdjustLogic.setScale(v, in: &$0) }
                }
                slider("가로 위치", value: d.characterLayout.offsetX, range: AdjustLogic.offsetRange, shown: String(format: "%+.0f%%", d.characterLayout.offsetX * 100)) { v in
                    model.adjust(save: false) { AdjustLogic.setOffset(x: v, in: &$0) }
                }
                slider("세로 위치", value: d.characterLayout.offsetY, range: AdjustLogic.offsetRange, shown: String(format: "%+.0f%%", d.characterLayout.offsetY * 100)) { v in
                    model.adjust(save: false) { AdjustLogic.setOffset(y: v, in: &$0) }
                }
                Text("배경색").font(.subheadline).foregroundStyle(.secondary)
                chips
                slider("밝기", value: level, range: 0...1, shown: "") { v in
                    level = v
                    model.adjust(save: false) { AdjustLogic.setBackground(base: base, level: v, in: &$0) }
                }
                Button("원래대로") { reset() }.buttonStyle(.bordered).frame(maxWidth: .infinity)
            }
            .id("adjust")
        }
    }

    private var base: String { baseHex ?? model.data?.palette.background ?? "#FFFFFF" }

    private var chips: some View {
        let orig = model.originalBackground
        let all = [(name: "원래", hex: orig)] + AdjustLogic.chips.filter { $0.hex != orig }
        return LazyVGrid(columns: [GridItem(.adaptive(minimum: 40), spacing: 10)], alignment: .leading, spacing: 10) {
            ForEach(all, id: \.hex) { c in
                Button {
                    baseHex = c.hex; level = 0.5
                    model.adjust(save: true) { AdjustLogic.setBackground(base: c.hex, level: 0.5, in: &$0) }
                } label: {
                    Circle().fill(Color(hex: c.hex)).frame(width: 36, height: 36)
                        .overlay(Circle().stroke(base == c.hex ? Color.accentColor : Color.secondary.opacity(0.4), lineWidth: base == c.hex ? 3 : 1))
                }
                .buttonStyle(.plain).accessibilityLabel("\(c.name) 배경").accessibilityAddTraits(base == c.hex ? .isSelected : [])
            }
        }
    }

    private func slider(_ title: String, value: Double, range: ClosedRange<Double>, shown: String, set: @escaping (Double) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack { Text(title).font(.subheadline); Spacer(); Text(shown).font(.footnote.monospacedDigit()).foregroundStyle(.secondary) }
            Slider(value: Binding(get: { value }, set: set), in: range) { editing in
                if !editing { model.flush() }
            }
            .accessibilityLabel(title)
        }
    }

    private func reset() {
        baseHex = nil; level = 0.5
        let bg = model.originalBackground
        model.adjust(save: true) { AdjustLogic.reset(&$0, background: bg) }
    }
}
