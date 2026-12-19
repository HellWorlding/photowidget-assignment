import SwiftUI

/// `-demoScreen edit | edit-running | edit-compare | edit-exhausted | edit-layout` — 가짜 클라이언트로 캐릭터를 만든 뒤 수정 화면을 바로 띄운다.
/// 위젯 저장소는 임시 폴더를 쓴다.
struct EditDemoRoot: View {
    let name: String
    @State private var model: EditModel?

    var body: some View {
        NavigationStack {
            Group {
                if let model { EditView(model: model, scrollTarget: name == "edit-layout" ? "comment" : nil) } else { ProgressView() }
            }
            .navigationTitle("캐릭터 고치기").navigationBarTitleDisplayMode(.inline)
        }
        .task { model = await Self.prepare(name) }
    }

    @MainActor static func prepare(_ name: String) async -> EditModel {
        let api = FakeApi(delays: [0.05, 0.05, 0.05], editDelay: name == "edit-running" ? 600 : 0.3)
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("edit-demo-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let m: EditModel
        do {
            let s = try await api.createSession()
            let p = try await api.uploadPhoto(sessionId: s.sessionId, data: Data([1]), filename: "a.jpg", mimeType: "image/jpeg")
            _ = try await api.saveSurvey(sessionId: s.sessionId, survey: Survey(widgets: WidgetKind.allCases, style: .cute_3d, mood: "bright", comment: ""))
            let r = try await api.startRound(sessionId: s.sessionId, photoId: p.photoId, request: nil, idempotencyKey: UUID().uuidString)
            try? await Task.sleep(nanoseconds: 300_000_000)
            let round = try await api.round(roundId: r.roundId)
            let info = try await api.select(sessionId: s.sessionId, candidateId: round.candidates[0].candidateId)
            m = EditModel(api: api, characterId: info.characterId, store: SharedStore(directory: dir), pollInterval: 0.5, reload: {})
            let edits = name == "edit-exhausted" ? 5 : (name == "edit-compare" ? 2 : 0)
            for i in 0..<edits {
                let st = try await api.startEdit(characterId: info.characterId, instruction: ["꼭지에 리본 달기", "웃는 얼굴로", "모자 씌우기", "색을 더 밝게", "볼터치 넣기"][i],
                                                 baseVersion: 1 + i, idempotencyKey: UUID().uuidString)
                try? await Task.sleep(nanoseconds: 400_000_000)
                _ = try await api.edit(editId: st.editId)
            }
            await m.load()
            if name == "edit-running" { m.instruction = "꼭지에 빨간 리본을 달아 줘"; await m.submit() }
            if name == "edit-layout" { m.instruction = "조금 작게 해 줘" }
            if name == "edit-compare" { m.startCompare() }
        } catch {
            return EditModel(api: api, characterId: "none", store: nil)
        }
        return m
    }
}
