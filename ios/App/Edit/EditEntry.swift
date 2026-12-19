import SwiftUI

/// 위젯 세트 화면에서 수정 화면을 여는 버튼.
struct EditEntryButton: View {
    var onClose: () -> Void = {}
    @State private var model: EditModel?
    @State private var errorText: String?
    @State private var opening = false

    var body: some View {
        VStack(spacing: 6) {
            Button { Task { await open() } } label: {
                Label("캐릭터 고치기", systemImage: "wand.and.stars").frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered).disabled(opening)
            if let errorText { Text(errorText).font(.footnote).foregroundStyle(.red) }
        }
        .sheet(item: Binding(get: { model.map { Box(model: $0) } }, set: { if $0 == nil { model = nil; onClose() } })) { box in
            NavigationStack {
                EditView(model: box.model)
                    .navigationTitle("캐릭터 고치기").navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("닫기") { model = nil; onClose() } } }
            }
        }
    }

    private struct Box: Identifiable { let model: EditModel; var id: String { model.characterId } }

    private func open() async {
        opening = true; defer { opening = false }
        errorText = nil
        do {
            let cid = try await EditContext.shared.currentCharacterId()
            model = EditModel(api: EditContext.shared.resolvedApi, characterId: cid, store: SharedStore())
        } catch { errorText = EditModel.text(error) }
    }
}
