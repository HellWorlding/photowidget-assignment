import Foundation

/// 수정 화면이 쓰는 API 와 캐릭터를 찾는 통로. 흐름(Flow)이 쓰는 API 를 `api` 에 넣어 두면 같은 서버·같은 가짜 클라이언트를 쓴다.
@MainActor
final class EditContext {
    static let shared = EditContext()

    /// 흐름이 쓰는 API. 안 넣으면 설정(서버 주소)·실행 인자(`-fakeApi`)로 고른 기본값.
    var api: CharacterApi?
    private lazy var fallback: CharacterApi = {
        let args = ProcessInfo.processInfo.arguments
        // 흐름과 같은 규칙: 서버 주소가 있으면 진짜, `-fakeApi`·`-demoScreen` 일 때만 가짜.
        if !args.contains("-fakeApi"), !args.contains("-demoScreen"),
           let s = Bundle.main.object(forInfoDictionaryKey: "ApiBaseUrl") as? String, let url = URL(string: s), !s.isEmpty {
            return LiveApi(baseURL: url, accessCode: Bundle.main.object(forInfoDictionaryKey: "DemoAccessCode") as? String)
        }
        return FakeApi()
    }()

    var resolvedApi: CharacterApi { api ?? fallback }

    /// 저장된 세션 id(흐름이 `flow.sessionId` 에 저장)에서 캐릭터 id 를 찾는다.
    func currentCharacterId() async throws -> String {
        guard let sid = UserDefaults.standard.string(forKey: "flow.sessionId") else { throw Self.missing }
        let s = try await resolvedApi.session(sessionId: sid)
        guard let cid = s.characterId else { throw Self.missing }
        return cid
    }

    private static let missing = ApiError(status: 404, code: ApiError.notFound, message: "고칠 캐릭터를 찾지 못했어요.", detail: nil)
}
