import SwiftUI
import WidgetKit

struct SampleEntry: TimelineEntry {
    let date: Date
    let png: Data?
    let data: WidgetData?
}

struct SampleProvider: TimelineProvider {
    private func load() -> SampleEntry {
        let store = SharedStore()
        return SampleEntry(date: .now, png: store?.readCharacter(), data: store?.readData())
    }
    func placeholder(in context: Context) -> SampleEntry { SampleEntry(date: .now, png: nil, data: nil) }
    func getSnapshot(in context: Context, completion: @escaping (SampleEntry) -> Void) { completion(load()) }
    func getTimeline(in context: Context, completion: @escaping (Timeline<SampleEntry>) -> Void) {
        completion(Timeline(entries: [load()], policy: .never))
    }
}

struct SampleWidgetView: View {
    let entry: SampleEntry
    var body: some View {
        if let data = entry.data, let png = entry.png, let img = UIImage(data: png) {
            let text = ColorContrast.readableText(text: data.palette.text, background: data.palette.background)
            HStack {
                Image(uiImage: img).resizable().scaledToFit()
                Text(data.todos.first?.title ?? "할 일 없음")
                    .font(.headline).foregroundStyle(Color(hex: text))
            }
        } else {
            Text("앱에서 캐릭터를 만들어 주세요").font(.footnote).multilineTextAlignment(.center)
        }
    }
}

struct SampleCharacterWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "SampleCharacterWidget", provider: SampleProvider()) { entry in
            SampleWidgetView(entry: entry)
                .containerBackground(for: .widget) {
                    Color(hex: entry.data?.palette.background ?? "#FFFFFF")
                }
        }
        .configurationDisplayName("캐릭터 위젯")
        .description("내 캐릭터와 첫 할 일")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
