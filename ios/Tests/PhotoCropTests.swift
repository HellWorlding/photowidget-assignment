import XCTest
import UIKit

final class PhotoCropTests: XCTestCase {
    private let wide = CGSize(width: 2000, height: 1000)   // 가로 사진
    private let side: CGFloat = 300

    func testIdentityCropsCenteredSquareOfShortSide() {
        let r = PhotoCrop().cropRect(imageSize: wide, side: side)
        XCTAssertEqual(r.width, 1000, accuracy: 0.01)
        XCTAssertEqual(r.height, 1000, accuracy: 0.01)
        XCTAssertEqual(r.midX, 1000, accuracy: 0.01)
        XCTAssertEqual(r.midY, 500, accuracy: 0.01)
    }

    func testZoomShrinksRegionAroundCenter() {
        let r = PhotoCrop(zoom: 2, offset: .zero).cropRect(imageSize: wide, side: side)
        XCTAssertEqual(r.width, 500, accuracy: 0.01)
        XCTAssertEqual(r.midX, 1000, accuracy: 0.01)
        XCTAssertEqual(r.midY, 500, accuracy: 0.01)
    }

    func testDragRightShowsLeftPart() {
        // 사진을 오른쪽으로 끌면 틀에는 사진의 왼쪽이 보인다. 끝까지 끌면 왼쪽 끝에 붙는다.
        let r = PhotoCrop(zoom: 1, offset: CGSize(width: 10_000, height: 0)).cropRect(imageSize: wide, side: side)
        XCTAssertEqual(r.minX, 0, accuracy: 0.01)
        XCTAssertEqual(r.width, 1000, accuracy: 0.01)
    }

    func testClampKeepsRegionInsideImage() {
        for z: CGFloat in [1, 1.5, 3, 4] {
            for o in [CGSize(width: -9999, height: 9999), CGSize(width: 37, height: -12), CGSize(width: 9999, height: -9999)] {
                let r = PhotoCrop(zoom: z, offset: o).cropRect(imageSize: wide, side: side)
                XCTAssertGreaterThanOrEqual(r.minX, -0.01); XCTAssertGreaterThanOrEqual(r.minY, -0.01)
                XCTAssertLessThanOrEqual(r.maxX, wide.width + 0.01); XCTAssertLessThanOrEqual(r.maxY, wide.height + 0.01)
            }
        }
    }

    func testZoomIsLimitedToOneToFour() {
        XCTAssertEqual(PhotoCrop(zoom: 0.2, offset: .zero).clamped(imageSize: wide, side: side).zoom, 1)
        XCTAssertEqual(PhotoCrop(zoom: 9, offset: .zero).clamped(imageSize: wide, side: side).zoom, 4)
        // 1배에서 세로 사진은 위아래로만, 가로 사진은 좌우로만 움직인다.
        let c = PhotoCrop(zoom: 1, offset: CGSize(width: 50, height: 50)).clamped(imageSize: wide, side: side)
        XCTAssertEqual(c.offset.height, 0)
        XCTAssertEqual(c.offset.width, 50)
    }

    func testRenderProducesSquareJpegOfRegion() throws {
        // 왼쪽 반은 빨강, 오른쪽 반은 파랑. 오른쪽 끝으로 옮긴 영역을 자르면 파랑만 나온다.
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1
        let img = UIGraphicsImageRenderer(size: wide, format: fmt).image { ctx in
            UIColor.red.setFill(); ctx.fill(CGRect(x: 0, y: 0, width: 1000, height: 1000))
            UIColor.blue.setFill(); ctx.fill(CGRect(x: 1000, y: 0, width: 1000, height: 1000))
        }
        let rect = PhotoCrop(zoom: 1, offset: CGSize(width: -10_000, height: 0)).cropRect(imageSize: wide, side: side)
        let data = try XCTUnwrap(PhotoCrop.render(img, rect: rect))
        let out = try XCTUnwrap(UIImage(data: data))
        XCTAssertEqual(out.size.width, 1000); XCTAssertEqual(out.size.height, 1000)
        let (r, _, b) = try centerRGB(out)
        XCTAssertGreaterThan(b, 200); XCTAssertLessThan(r, 60)
    }

    /// 가운데 픽셀을 RGBA8 문맥에 다시 그려 읽는다(바이트 순서에 흔들리지 않게).
    private func centerRGB(_ img: UIImage) throws -> (UInt8, UInt8, UInt8) {
        let cg = try XCTUnwrap(img.cgImage)
        var px = [UInt8](repeating: 0, count: 4)
        let ok = px.withUnsafeMutableBytes { buf -> Bool in
            guard let ctx = CGContext(data: buf.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                      space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            ctx.draw(cg, in: CGRect(x: -CGFloat(cg.width) / 2, y: -CGFloat(cg.height) / 2,
                                    width: CGFloat(cg.width), height: CGFloat(cg.height)))
            return true
        }
        XCTAssertTrue(ok)
        return (px[0], px[1], px[2])
    }
}
