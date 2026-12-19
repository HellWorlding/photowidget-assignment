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
                Button { model.openReroll() } label: { Text("다시 뽑기").frame(maxWidth: .infinity).lineLimit(1) }
                Button { model.backToPhoto(forReroll: true) } label: { Text("다른 사진으로").frame(maxWidth: .infinity).lineLimit(1) }
            }
            .buttonStyle(.bordered).controlSize(.large)
            .disabled(model.roundsLeft == 0 || model.busy)
        }
        .padding(20)
        .sheet(isPresented: $model.showReroll) { RerollSheet(model: model) }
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

/// 다시 뽑기 요청 입력창: 적은 요청을 반영해 다시 만든다.
struct RerollSheet: View {
    @Bindable var model: FlowModel
    @FocusState private var focused: Bool

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("어떻게 바꿔 볼까요?").font(.title2.bold())
                CardField("요청", trailing: "\(model.rerollText.count)/\(RerollRequest.maxLength)") {
                    TextField("예: 귀를 더 크게, 웃는 표정으로", text: Binding(get: { model.rerollText }, set: { model.editRerollText($0) }), axis: .vertical)
                        .lineLimit(3...6).focused($focused)
                        .disabled(model.busy)
                }
                if let e = model.rerollError {
                    Text(e).font(.footnote).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true)
                }
                WrapLayout(spacing: 8) {
                    ForEach(RerollRequest.chips, id: \.self) { chip in
                        CardChip(title: chip) { model.addRerollChip(chip) }
                    }
                }
                Text("다시 뽑기 \(model.roundsLeft)회 남음 (총 \(model.quota?.roundsMax ?? 5)회)")
                    .font(.subheadline).foregroundStyle(.secondary)
                Button { focused = false; Task { await model.submitReroll() } } label: {
                    Text(model.busy ? "보내는 중…" : "이 요청으로 다시 뽑기").frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent).controlSize(.large).disabled(!model.canSendReroll)
                Button { model.showReroll = false } label: { Text("취소").frame(maxWidth: .infinity) }
                    .buttonStyle(.bordered).controlSize(.large).disabled(model.busy)
            }
            .padding(20)
        }
        .scrollDismissesKeyboard(.interactively)
        .presentationDetents([.large])
    }
}
