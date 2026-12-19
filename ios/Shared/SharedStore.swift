import Foundation

/// App Group 컨테이너의 character.png / widget-data.json 읽기·쓰기. 앱이 쓰고 위젯이 읽는다.
public struct SharedStore {
    public let directory: URL

    /// 앱 그룹 id 는 Info.plist 의 AppGroupId. 컨테이너를 못 얻으면 nil.
    public init?(groupId: String? = Bundle.main.object(forInfoDictionaryKey: "AppGroupId") as? String) {
        guard let groupId,
              let url = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: groupId)
        else { return nil }
        self.directory = url
    }

    /// 테스트용: 임의 폴더 사용.
    public init(directory: URL) { self.directory = directory }

    public var characterURL: URL { directory.appendingPathComponent("character.png") }
    public var dataURL: URL { directory.appendingPathComponent("widget-data.json") }

    public func writeCharacter(_ png: Data) throws { try png.write(to: characterURL, options: .atomic) }
    public func readCharacter() -> Data? { try? Data(contentsOf: characterURL) }

    public func writeData(_ data: WidgetData) throws {
        let enc = JSONEncoder()
        enc.outputFormatting = [.prettyPrinted, .sortedKeys]
        try enc.encode(data).write(to: dataURL, options: .atomic)
    }
    public func readData() -> WidgetData? {
        guard let d = try? Data(contentsOf: dataURL) else { return nil }
        return try? JSONDecoder().decode(WidgetData.self, from: d)
    }
}
