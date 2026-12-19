import SwiftUI
import UIKit
import WidgetKit

struct RootView: View {
    @State private var status = "아직 저장된 값 없음"
    @State private var image: UIImage?

    var body: some View {
        Group {
            if ProcessInfo.processInfo.arguments.contains("-seedSample") { seedScreen }
            else if let d = FlowEnvironment.demoScreen, d.hasPrefix("edit") { EditDemoRoot(name: d) }
            else { FlowRootView() }
        }
    }

    // 뼈대 시절 "샘플 넣기" 화면: 위젯 확인용으로 -seedSample 에서만 남겨 둔다.
    private var seedScreen: some View {
        VStack(spacing: 16) {
            Button("샘플 넣기", action: seed).buttonStyle(.borderedProminent)
            if let image { Image(uiImage: image).resizable().scaledToFit().frame(height: 120) }
            Text(status).multilineTextAlignment(.center).padding()
        }
        .padding()
        .onAppear { seed() }
    }

    private func seed() {
        guard let store = SharedStore() else { status = "App Group 컨테이너를 얻지 못했습니다"; return }
        do {
            try store.writeCharacter(Self.placeholderPNG())
            try store.writeData(.sample)
            WidgetCenter.shared.reloadAllTimelines()
        } catch { status = "쓰기 실패: \(error)"; return }
        reload()
    }

    private func reload() {
        guard let store = SharedStore() else { status = "App Group 컨테이너를 얻지 못했습니다"; return }
        image = store.readCharacter().flatMap(UIImage.init(data:))
        if let d = store.readData() {
            status = "읽음: 첫 할 일 \"\(d.todos.first?.title ?? "-")\" · 디데이 \(d.dday.title) \(d.dday.date) · 배경 \(d.palette.background)"
        } else { status = "아직 저장된 값 없음" }
    }

    /// 코드로 그린 임시 캐릭터(투명 배경 색 원).
    static func placeholderPNG() -> Data {
        let size = CGSize(width: 256, height: 256)
        let fmt = UIGraphicsImageRendererFormat(); fmt.opaque = false; fmt.scale = 1
        return UIGraphicsImageRenderer(size: size, format: fmt).pngData { _ in
            UIColor(red: 0.37, green: 0.55, blue: 0.23, alpha: 1).setFill()
            UIBezierPath(ovalIn: CGRect(x: 16, y: 16, width: 224, height: 224)).fill()
        }
    }
}
