import SwiftUI

struct CandidatesView: View {
    @Bindable var model: FlowModel

    var body: some View {
        VStack(spacing: 16) {
            Text("마음에 드는 캐릭터를 골라 주세요").font(.title3.bold()).multilineTextAlignment(.center)
            HStack(spacing: 10) {
                ForEach(0..<3, id: \.self) { i in card(i) }
            }
            if let q = model.quota {
                Text("다시 뽑기 \(q.roundsLeft)회 남음 (총 \(q.roundsMax)회)")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Button { Task { await model.chooseSelected() } } label: {
                Text(model.busy ? "고르는 중…" : "이 캐릭터로 정하기").frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent).controlSize(.large)
            .disabled(model.selectedCandidateId == nil || model.busy)
            HStack(spacing: 10) {
                Button { Task { await model.rerollSamePhoto() } } label: { Text("다시 뽑기").frame(maxWidth: .infinity).lineLimit(1) }
                Button { model.backToPhoto(forReroll: true) } label: { Text("다른 사진으로").frame(maxWidth: .infinity).lineLimit(1) }
            }
            .buttonStyle(.bordered).controlSize(.large)
            .disabled(model.roundsLeft == 0 || model.busy)
        }
        .padding(20)
    }

    @ViewBuilder private func card(_ i: Int) -> some View {
        let cands = model.round?.candidates ?? []
        let c: Candidate? = i < cands.count ? cands[i] : nil
        let img = c.flatMap { model.images[$0.candidateId] }
        let on = c != nil && model.selectedCandidateId == c?.candidateId
        ZStack {
            RoundedRectangle(cornerRadius: 16).fill(Color(.secondarySystemBackground))
            if let img {
                Image(uiImage: img).resizable().scaledToFit().padding(8)
            } else {
                Text("만들지 못했어요").font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center).padding(6)
            }
        }
        .aspectRatio(3.0 / 4.0, contentMode: .fit)
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(Color.accentColor, lineWidth: on ? 4 : 0))
        .overlay(alignment: .topTrailing) {
            if on { Image(systemName: "checkmark.circle.fill").foregroundStyle(.tint).padding(6) }
        }
        .contentShape(Rectangle())
        .onTapGesture { if img != nil { model.selectedCandidateId = c?.candidateId } }
        .accessibilityLabel("후보 \(i + 1)")
    }
}
