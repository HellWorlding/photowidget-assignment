import Foundation
import SwiftUI

/// WCAG 대비 계산(순수 함수).
public enum ColorContrast {
    /// "#RRGGBB" 또는 "RRGGBB" → 0...1 RGB. 형식이 틀리면 nil.
    public static func rgb(hex: String) -> (r: Double, g: Double, b: Double)? {
        var s = hex.trimmingCharacters(in: .whitespaces)
        if s.hasPrefix("#") { s.removeFirst() }
        guard s.count == 6, let v = UInt32(s, radix: 16) else { return nil }
        return (Double((v >> 16) & 0xFF) / 255, Double((v >> 8) & 0xFF) / 255, Double(v & 0xFF) / 255)
    }

    static func luminance(_ c: (r: Double, g: Double, b: Double)) -> Double {
        func lin(_ x: Double) -> Double { x <= 0.03928 ? x / 12.92 : pow((x + 0.055) / 1.055, 2.4) }
        return 0.2126 * lin(c.r) + 0.7152 * lin(c.g) + 0.0722 * lin(c.b)
    }

    /// 두 HEX 의 대비 비율(1...21). HEX 가 틀리면 nil.
    public static func ratio(_ hexA: String, _ hexB: String) -> Double? {
        guard let a = rgb(hex: hexA), let b = rgb(hex: hexB) else { return nil }
        let (la, lb) = (luminance(a), luminance(b))
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /// 배경 대비 4.5:1 미만이면 글자색을 검정/흰색 중 대비가 큰 쪽으로 바꾼다. 아니면 그대로.
    public static func readableText(text: String, background: String, minRatio: Double = 4.5) -> String {
        guard let r = ratio(text, background) else { return text }
        if r >= minRatio { return text }
        let black = ratio("#000000", background) ?? 0
        let white = ratio("#FFFFFF", background) ?? 0
        return black >= white ? "#000000" : "#FFFFFF"
    }
}

public extension Color {
    /// "#RRGGBB" → Color. 형식이 틀리면 .clear.
    init(hex: String) {
        if let c = ColorContrast.rgb(hex: hex) { self.init(red: c.r, green: c.g, blue: c.b) } else { self = .clear }
    }
}
