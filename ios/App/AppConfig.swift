import Foundation

/// Info.plist 를 거쳐 xcconfig 값을 읽는 통로. (이 조각에서는 호출 없음)
enum AppConfig {
    static var apiBaseURL: URL? {
        (Bundle.main.object(forInfoDictionaryKey: "ApiBaseUrl") as? String).flatMap(URL.init(string:))
    }
}
