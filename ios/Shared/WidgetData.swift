import Foundation

/// widget-data.json 의 모양(design.md 4.4).
public struct WidgetData: Codable, Equatable {
    public struct Palette: Codable, Equatable {
        public var background: String
        public var text: String
        public var accent: String
        public init(background: String, text: String, accent: String) {
            self.background = background; self.text = text; self.accent = accent
        }
    }
    public struct Todo: Codable, Equatable, Identifiable {
        public var id: String
        public var title: String
        public var done: Bool
        public init(id: String, title: String, done: Bool) {
            self.id = id; self.title = title; self.done = done
        }
    }
    public struct DDay: Codable, Equatable {
        public var title: String
        public var date: String  // yyyy-MM-dd
        public init(title: String, date: String) { self.title = title; self.date = date }
    }
    public struct CharacterLayout: Codable, Equatable {
        public var scale: Double
        public var offsetX: Double
        public var offsetY: Double
        public init(scale: Double, offsetX: Double, offsetY: Double) {
            self.scale = scale; self.offsetX = offsetX; self.offsetY = offsetY
        }
    }

    public var schemaVersion: Int
    public var palette: Palette
    public var todos: [Todo]
    public var dday: DDay
    public var characterLayout: CharacterLayout

    public init(schemaVersion: Int = 1, palette: Palette, todos: [Todo], dday: DDay, characterLayout: CharacterLayout) {
        self.schemaVersion = schemaVersion; self.palette = palette; self.todos = todos
        self.dday = dday; self.characterLayout = characterLayout
    }

    public static let sample = WidgetData(
        palette: .init(background: "#FFF4E8", text: "#3A2A20", accent: "#5E8C3A"),
        todos: [.init(id: "1", title: "물 마시기", done: false)],
        dday: .init(title: "면접", date: "2026-12-24"),
        characterLayout: .init(scale: 1.0, offsetX: 0, offsetY: 0))
}
