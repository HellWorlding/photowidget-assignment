import UIKit

/// 시뮬레이터용 "샘플 사진": 코드로 그린 파프리카 느낌의 그림.
enum SamplePhoto {
    static func jpegData() -> Data {
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1
        let img = UIGraphicsImageRenderer(size: CGSize(width: 768, height: 768), format: fmt).image { _ in
            UIColor(red: 0.96, green: 0.92, blue: 0.84, alpha: 1).setFill()
            UIRectFill(CGRect(x: 0, y: 0, width: 768, height: 768))
            UIColor(red: 0.85, green: 0.78, blue: 0.66, alpha: 1).setFill()
            UIRectFill(CGRect(x: 0, y: 560, width: 768, height: 208))
            UIColor(red: 0.91, green: 0.34, blue: 0.12, alpha: 1).setFill()
            UIBezierPath(roundedRect: CGRect(x: 190, y: 190, width: 388, height: 420), cornerRadius: 170).fill()
            UIColor(red: 1, green: 1, blue: 1, alpha: 0.35).setFill()
            UIBezierPath(ovalIn: CGRect(x: 250, y: 260, width: 60, height: 110)).fill()
            UIColor(red: 0.37, green: 0.55, blue: 0.23, alpha: 1).setFill()
            UIBezierPath(roundedRect: CGRect(x: 350, y: 120, width: 60, height: 100), cornerRadius: 26).fill()
        }
        return img.jpegData(compressionQuality: 0.85)!
    }

    /// 사진 앱에서 고른 큰 이미지를 서버 상한(10MB) 안으로: 긴 변 1536px JPEG.
    static func prepared(_ data: Data) -> Data? {
        guard let src = UIImage(data: data) else { return nil }
        let longest = max(src.size.width, src.size.height)
        let scale = min(1, 1536 / longest)
        let size = CGSize(width: src.size.width * scale, height: src.size.height * scale)
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1
        return UIGraphicsImageRenderer(size: size, format: fmt).jpegData(withCompressionQuality: 0.85) { _ in
            src.draw(in: CGRect(origin: .zero, size: size))
        }
    }
}
