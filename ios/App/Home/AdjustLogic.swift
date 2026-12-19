import Foundation

/// 크기·위치·색조 조정의 순수 함수(PRD F10, AI 없이 무제한). 테스트 대상.
enum AdjustLogic {
    static let scaleRange: ClosedRange<Double> = 0.6...1.4
    static let offsetRange: ClosedRange<Double> = -0.3...0.3
    static let defaultLayout = WidgetData.CharacterLayout(scale: 1.0, offsetX: 0, offsetY: 0)

    /// 배경 색 칩(이름, HEX). 파스텔 위주 — 글자색은 템플릿이 대비 4.5:1 로 맞춘다.
    static let chips: [(name: String, hex: String)] = [
        ("크림", "#FFF4E8"), ("복숭아", "#FFD9C9"), ("레몬", "#FFF3B0"),
        ("민트", "#CFEFD9"), ("하늘", "#CFE6FA"), ("라벤더", "#E0D6F5"), ("분홍", "#FAD4E4"),
    ]

    static func clamp(_ v: Double, _ r: ClosedRange<Double>) -> Double { min(max(v, r.lowerBound), r.upperBound) }

    static func clamped(_ l: WidgetData.CharacterLayout) -> WidgetData.CharacterLayout {
        .init(scale: clamp(l.scale, scaleRange), offsetX: clamp(l.offsetX, offsetRange), offsetY: clamp(l.offsetY, offsetRange))
    }

    /// 범위 밖 값은 고정해서 반영한다.
    static func setScale(_ v: Double, in d: inout WidgetData) { d.characterLayout.scale = clamp(v, scaleRange) }
    static func setOffset(x: Double? = nil, y: Double? = nil, in d: inout WidgetData) {
        if let x { d.characterLayout.offsetX = clamp(x, offsetRange) }
        if let y { d.characterLayout.offsetY = clamp(y, offsetRange) }
    }

    /// 칩 색 + 밝기(0...1, 0.5 = 칩 색 그대로, 아래는 어둡게, 위는 밝게). 형식이 틀리면 칩 색을 그대로.
    static func background(base: String, level: Double) -> String {
        guard let c = ColorContrast.rgb(hex: base) else { return base }
        let l = clamp(level, 0...1)
        func mix(_ x: Double) -> Double { l < 0.5 ? x * (l / 0.5) : x + (1 - x) * ((l - 0.5) / 0.5) }
        func hex(_ x: Double) -> String { String(format: "%02X", Int((clamp(mix(x), 0...1) * 255).rounded())) }
        return "#" + hex(c.r) + hex(c.g) + hex(c.b)
    }

    static func setBackground(base: String, level: Double, in d: inout WidgetData) {
        d.palette.background = background(base: base, level: level)
    }

    /// 크기·위치·색을 처음 상태로.
    static func reset(_ d: inout WidgetData, background: String) {
        d.characterLayout = defaultLayout
        d.palette.background = background
    }

    // MARK: 원래 배경색 기록(채택 시점의 팔레트)

    private static let originalFile = "palette-original.txt"
    static func writeOriginalBackground(_ hex: String, in store: SharedStore) {
        try? Data(hex.utf8).write(to: store.directory.appendingPathComponent(originalFile), options: .atomic)
    }
    static func readOriginalBackground(in store: SharedStore) -> String? {
        guard let d = try? Data(contentsOf: store.directory.appendingPathComponent(originalFile)),
              let s = String(data: d, encoding: .utf8), ColorContrast.rgb(hex: s) != nil else { return nil }
        return s
    }
}
