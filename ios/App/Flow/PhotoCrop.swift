import UIKit

/// 사진 단계의 "위치·확대 조정": 정사각형 틀 안에서 사진을 끌고(위치) 두 손가락으로 키운다(확대).
/// 화면 상태(zoom·offset)를 원본 사진 좌표의 정사각형 영역으로 바꾸고, 그 영역만 JPEG 로 잘라 올린다.
/// 계산은 순수 함수라 단위 테스트로 확인한다.
struct PhotoCrop: Equatable {
    static let minZoom: CGFloat = 1
    static let maxZoom: CGFloat = 4
    static let outputSide: CGFloat = 1024

    /// 1 = 틀을 꽉 채운 상태(짧은 변이 틀에 맞음).
    var zoom: CGFloat = 1
    /// 틀 중심에서 사진 중심까지의 거리(화면 포인트).
    var offset: CGSize = .zero

    /// 틀 한 변(side)에 사진(imageSize)이 꽉 차게 그려지는 배율.
    static func fillScale(imageSize: CGSize, side: CGFloat) -> CGFloat {
        guard imageSize.width > 0, imageSize.height > 0 else { return 1 }
        return side / min(imageSize.width, imageSize.height)
    }

    /// 확대는 1~4 로, 위치는 사진이 틀 밖으로 비지 않게 묶는다.
    func clamped(imageSize: CGSize, side: CGFloat) -> PhotoCrop {
        let z = min(max(zoom, Self.minZoom), Self.maxZoom)
        let s = Self.fillScale(imageSize: imageSize, side: side) * z
        let maxX = max(0, (imageSize.width * s - side) / 2)
        let maxY = max(0, (imageSize.height * s - side) / 2)
        return PhotoCrop(zoom: z, offset: CGSize(width: min(max(offset.width, -maxX), maxX),
                                                 height: min(max(offset.height, -maxY), maxY)))
    }

    /// 틀에 보이는 영역 = 원본 사진 좌표의 정사각형.
    func cropRect(imageSize: CGSize, side: CGFloat) -> CGRect {
        let c = clamped(imageSize: imageSize, side: side)
        let s = Self.fillScale(imageSize: imageSize, side: side) * c.zoom
        let w = side / s
        let cx = imageSize.width / 2 - c.offset.width / s
        let cy = imageSize.height / 2 - c.offset.height / s
        return CGRect(x: cx - w / 2, y: cy - w / 2, width: w, height: w)
    }

    var isIdentity: Bool { zoom == 1 && offset == .zero }

    /// 원본에서 rect 만 잘라 한 변 최대 1024px JPEG 로.
    static func render(_ image: UIImage, rect: CGRect) -> Data? {
        guard rect.width > 0 else { return nil }
        let side = min(outputSide, rect.width.rounded())
        let k = side / rect.width
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: fmt)
            .jpegData(withCompressionQuality: 0.85) { _ in
                image.draw(in: CGRect(x: -rect.minX * k, y: -rect.minY * k,
                                      width: image.size.width * k, height: image.size.height * k))
            }
    }
}
