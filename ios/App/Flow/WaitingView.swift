import SwiftUI

/// 생성 대기: 올린 사진을 블러로 깐 카드 3장. 블러는 서서히 줄고, 후보가 끝나면 그 카드만 선명한 결과로 바뀐다.
struct WaitingView: View {
    let model: FlowModel
    private let tips = ["색을 고르는 중…", "윤곽을 잡는 중…", "표정을 다듬는 중…"]

    var body: some View {
        VStack(spacing: 22) {
            Spacer()
            VStack(spacing: 22) {
                ProgressView().controlSize(.large)
                TimelineView(.periodic(from: model.waitStart, by: 1)) { ctx in
                    let i = Int(max(0, ctx.date.timeIntervalSince(model.waitStart)) / 3) % tips.count
                    Text(tips[i]).font(.headline).id(i).transition(.opacity)
                        .animation(.easeInOut(duration: 0.5), value: i)
                }
                Text("보통 1분 안에 끝나요").font(.footnote).foregroundStyle(.secondary)
            }
            .opacity(hasFailed ? 0 : 1)   // 자리는 유지해 카드가 움직이지 않게 한다
            HStack(spacing: 10) {
                ForEach(0..<3, id: \.self) { i in WaitingCard(model: model, index: i) }
            }
            Spacer()
            if hasFailed {
                failedActions
            }
        }
        .padding(20)
    }

    private var hasFailed: Bool {
        guard let s = model.round?.status else { return false }
        return s == .failed || s == .rejected
    }

    private var failedActions: some View {
        VStack(spacing: 10) {
            Button { Task { await model.rerollSamePhoto() } } label: { Text("다시 시도").frame(maxWidth: .infinity) }
                .buttonStyle(.borderedProminent).controlSize(.large)
                .disabled(model.roundsLeft == 0 || model.busy)
            Button { model.backToSurvey() } label: { Text("설문으로 돌아가기").frame(maxWidth: .infinity) }
                .buttonStyle(.bordered).controlSize(.large)
        }
    }
}

private struct WaitingCard: View {
    let model: FlowModel
    let index: Int

    private var candidate: Candidate? {
        guard let c = model.round?.candidates, index < c.count else { return nil }
        return c[index]
    }

    var body: some View {
        let image = candidate.flatMap { model.images[$0.candidateId] }
        TimelineView(.animation) { ctx in
            let e = ctx.date.timeIntervalSince(model.waitStart)
            ZStack {
                RoundedRectangle(cornerRadius: 16).fill(Color(.secondarySystemBackground))
                if let image {
                    Image(uiImage: image).resizable().scaledToFit().padding(8)
                        .transition(.scale(scale: 0.9).combined(with: .opacity))
                } else if candidate?.status == .failed || candidate?.status == .rejected {
                    Text("만들지 못했어요").font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center).padding(6)
                } else {
                    blurred(elapsed: e)
                }
            }
            .aspectRatio(3.0 / 4.0, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .animation(.easeInOut(duration: 0.7), value: image != nil)
        }
    }

    /// 사진을 깐 뒤 블러 반경을 시간에 따라 줄이고, 은은한 펄스를 얹는다.
    private func blurred(elapsed e: Double) -> some View {
        let radius = max(5, 26 * exp(-e / 14))
        let pulse = 0.10 + 0.14 * (0.5 + 0.5 * sin(e * 2.4 + Double(index) * 1.3))
        return ZStack {
            if let photo = model.photoImage {
                Color.clear.overlay(Image(uiImage: photo).resizable().scaledToFill()).clipped()
                    .blur(radius: radius).scaleEffect(1.2).clipped()
            } else {
                LinearGradient(colors: [.orange.opacity(0.5), .pink.opacity(0.4)], startPoint: .topLeading, endPoint: .bottomTrailing)
                    .blur(radius: radius)
            }
            Color.white.opacity(pulse)
        }
    }
}
