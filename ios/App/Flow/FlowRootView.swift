import SwiftUI

/// 흐름의 뿌리 화면. 단계에 따라 화면을 고르고, 서버 `error.message` 를 그대로 띄운다.
struct FlowRootView: View {
    @State private var model: FlowModel
    private let demo: String?

    init(api: CharacterApi = FlowEnvironment.makeApi(), demo: String? = FlowEnvironment.demoScreen) {
        _model = State(initialValue: FlowModel(
            api: api, defaults: demo == nil ? .standard : FlowEnvironment.scratchDefaults(),
            store: demo == nil ? SharedStore() : FlowEnvironment.scratchStore()))
        self.demo = demo
    }

    var body: some View {
        VStack(spacing: 0) {
            if demo == nil && model.isFakeApi {
                // 가짜 API 로 도는 것을 숨기지 않는다(실기기에서 조용히 가짜로 돈 버그의 재발 방지).
                Label("가짜 데이터 모드 · 서버에 연결되지 않음", systemImage: "exclamationmark.triangle.fill")
                    .font(.caption.weight(.semibold)).foregroundStyle(.orange)
                    .frame(maxWidth: .infinity).padding(6).background(Color.orange.opacity(0.12))
                    .accessibilityIdentifier("fakeApiBanner")
            }
            if let m = model.message {
                Text(m).font(.callout).foregroundStyle(.red).multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity).padding(10).background(Color.red.opacity(0.08))
            }
            content.frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .animation(.easeInOut(duration: 0.25), value: model.step)
        .task {
            if let demo { await model.runDemo(demo) } else { await model.restore() }
        }
    }

    @ViewBuilder private var content: some View {
        switch model.step {
        case .restoring: ProgressView()
        case .entry: EntryView(model: model)
        case .consent: ConsentView(model: model)
        case .photo: PhotoStepView(model: model)
        case .survey: SurveyView(model: model)
        case .waiting: WaitingView(model: model)
        case .candidates: CandidatesView(model: model)
        case .selected: SelectedView(model: model)
        case .home: if let h = model.home { HomeView(model: h, onNewCharacter: model.restart) }
        }
    }
}

/// 실행 인자·설정으로 구현 선택. 서버 주소가 있으면 진짜가 기본, 없으면 가짜(서버 없이 돈다).
enum FlowEnvironment {
    private static var args: [String] { ProcessInfo.processInfo.arguments }

    static var demoScreen: String? {
        guard let i = args.firstIndex(of: "-demoScreen"), i + 1 < args.count else { return nil }
        return args[i + 1]
    }

    /// `API_BASE_URL` 이 있으면 진짜 서버가 기본이다. 가짜는 `-fakeApi` 나 `-demoScreen` 으로 실행했을 때만.
    /// (예전에는 `-liveApi` 가 있어야 진짜였는데, xcodegen 이 스킴을 다시 만들면 인자가 사라져
    ///  실기기에서 조용히 가짜 API 로 돌았다 — 2026-12-20 캡틴 재현 "후보 3장이 매번 똑같다".)
    static var usesLiveApi: Bool {
        !args.contains("-fakeApi") && demoScreen == nil && !(AppConfig.apiBaseURL?.absoluteString ?? "").isEmpty
    }

    static func makeApi() -> CharacterApi {
        if usesLiveApi, let url = AppConfig.apiBaseURL {
            let code = Bundle.main.object(forInfoDictionaryKey: "DemoAccessCode") as? String
            let live = LiveApi(baseURL: url, accessCode: code)
            Task { @MainActor in EditContext.shared.api = live }
            return live
        }
        // 데모 화면 중 후보·횟수 0 은 빨리 끝나게.
        let fast = ["candidates", "exhausted", "selected", "reroll", "reroll-error"].contains(demoScreen ?? "") || (demoScreen ?? "").hasPrefix("home")
        let api = FakeApi(delays: fast ? [0.2, 0.3, 0.4] : [2, 3.5, 5])
        if args.contains("-fakeFail") { Task { await api.setFailAll(true) } }
        if args.contains("-fakePerson") || demoScreen == "photo-person" { Task { await api.setPerson(true) } }
        if args.contains("-fakeAnalysis") || demoScreen == "survey-auto" { Task { await api.setAnalysis(true) } }
        Task { @MainActor in EditContext.shared.api = api }   // 수정 화면이 같은 API(같은 가짜 상태)를 쓰게
        return api
    }

    /// 데모 화면은 실제 위젯 저장소도 건드리지 않는다(임시 폴더).
    static func scratchStore() -> SharedStore {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("home-demo-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return SharedStore(directory: dir)
    }

    /// 데모 화면은 실제 저장 값(세션 id)을 건드리지 않는다.
    static func scratchDefaults() -> UserDefaults {
        let d = UserDefaults(suiteName: "flow.demo") ?? .standard
        d.removeObject(forKey: "flow.sessionId")
        return d
    }
}
