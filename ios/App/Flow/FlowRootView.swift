import SwiftUI

/// 흐름의 뿌리 화면. 단계에 따라 화면을 고르고, 서버 `error.message` 를 그대로 띄운다.
struct FlowRootView: View {
    @State private var model: FlowModel
    private let demo: String?

    init(api: CharacterApi = FlowEnvironment.makeApi(), demo: String? = FlowEnvironment.demoScreen) {
        _model = State(initialValue: FlowModel(api: api, defaults: demo == nil ? .standard : FlowEnvironment.scratchDefaults()))
        self.demo = demo
    }

    var body: some View {
        VStack(spacing: 0) {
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
        }
    }
}

/// 실행 인자·설정으로 구현 선택. 기본은 가짜(서버 없이 돈다).
enum FlowEnvironment {
    private static var args: [String] { ProcessInfo.processInfo.arguments }

    static var demoScreen: String? {
        guard let i = args.firstIndex(of: "-demoScreen"), i + 1 < args.count else { return nil }
        return args[i + 1]
    }

    /// `-liveApi` 이고 `API_BASE_URL` 이 있을 때만 진짜. 그 밖에는 가짜.
    static func makeApi() -> CharacterApi {
        if args.contains("-liveApi"), let url = AppConfig.apiBaseURL, !url.absoluteString.isEmpty {
            let code = Bundle.main.object(forInfoDictionaryKey: "DemoAccessCode") as? String
            return LiveApi(baseURL: url, accessCode: code)
        }
        // 데모 화면 중 후보·횟수 0 은 빨리 끝나게.
        let fast = ["candidates", "exhausted", "selected"].contains(demoScreen ?? "")
        let api = FakeApi(delays: fast ? [0.2, 0.3, 0.4] : [2, 3.5, 5])
        if args.contains("-fakeFail") { Task { await api.setFailAll(true) } }
        return api
    }

    /// 데모 화면은 실제 저장 값(세션 id)을 건드리지 않는다.
    static func scratchDefaults() -> UserDefaults {
        let d = UserDefaults(suiteName: "flow.demo") ?? .standard
        d.removeObject(forKey: "flow.sessionId")
        return d
    }
}
