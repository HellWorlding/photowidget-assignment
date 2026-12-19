import PhotosUI
import SwiftUI

// 화면들은 모델을 읽고 호출만 한다. 횟수 판단은 서버 quota(roundsLeft) 만 본다.

struct ChipButton: View {
    let title: String
    let isOn: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(title).font(.subheadline).lineLimit(1).minimumScaleFactor(0.8)
                .padding(.horizontal, 14).padding(.vertical, 8)
                .background(isOn ? Color.accentColor : Color(.secondarySystemBackground), in: Capsule())
                .foregroundStyle(isOn ? Color.white : Color.primary)
        }
        .buttonStyle(.plain)
    }
}

private struct Section_<Content: View>: View {
    let title: String
    @ViewBuilder var content: Content
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.headline)
            content
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct EntryView: View {
    let model: FlowModel
    var body: some View {
        VStack(spacing: 20) {
            Spacer()
            Image(systemName: "sparkles").font(.system(size: 56)).foregroundStyle(.tint)
            Text("나만의 캐릭터 위젯 만들기").font(.title.bold()).multilineTextAlignment(.center)
            Text("사진으로 캐릭터를 만들어 보세요!").font(.title3).foregroundStyle(.secondary).multilineTextAlignment(.center)
            Spacer()
            Button { model.goConsent() } label: { Text("시작하기").frame(maxWidth: .infinity) }
                .buttonStyle(.borderedProminent).controlSize(.large)
            if model.hasStoredCharacter {
                Button("내 위젯 세트로 돌아가기") { model.returnHome() }.buttonStyle(.bordered)
            }
        }
        .padding(24)
    }
}

struct ConsentView: View {
    let model: FlowModel
    @State private var agreed = false
    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("시작하기 전에 알려드려요").font(.title2.bold())
            note("photo.on.rectangle", "고른 사진은 캐릭터를 만들기 위해 외부 AI 서비스로 전송돼요.")
            note("trash", "사진과 결과는 데모가 끝난 뒤 삭제돼요.")
            note("person.crop.circle.badge.xmark", "사람이 찍힌 사진은 받지 않아요. 사물·식물·동물 사진을 골라 주세요.")
            Spacer()
            Toggle("위 내용을 확인했고 동의해요", isOn: $agreed)
            Button { model.agree() } label: { Text("계속").frame(maxWidth: .infinity) }
                .buttonStyle(.borderedProminent).controlSize(.large).disabled(!agreed)
        }
        .padding(24)
    }
    private func note(_ icon: String, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: icon).frame(width: 28).foregroundStyle(.tint)
            Text(text).fixedSize(horizontal: false, vertical: true)
        }
    }
}

struct PhotoStepView: View {
    let model: FlowModel
    @State private var item: PhotosPickerItem?
    var body: some View {
        VStack(spacing: 16) {
            Text("캐릭터로 만들 사진을 골라 주세요").font(.title2.bold()).multilineTextAlignment(.center)
            ZStack {
                RoundedRectangle(cornerRadius: 20).fill(Color(.secondarySystemBackground))
                if let img = model.photoImage {
                    Image(uiImage: img).resizable().scaledToFit().clipShape(RoundedRectangle(cornerRadius: 20))
                } else {
                    Image(systemName: "photo").font(.system(size: 48)).foregroundStyle(.secondary)
                }
            }
            .frame(maxHeight: 320)
            if let n = model.photoNotice {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "person.crop.circle.badge.xmark").foregroundStyle(.red)
                    Text("\(n)\n다른 사진을 골라 주세요.").font(.callout).fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 0)
                }
                .padding(12).background(Color.red.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))
                .accessibilityElement(children: .combine)
            }
            PhotosPicker(selection: $item, matching: .images) {
                Label("사진 앱에서 고르기", systemImage: "photo.on.rectangle").frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered).controlSize(.large)
            Button { model.setPhoto(data: SamplePhoto.jpegData()) } label: { Text("샘플 사진 쓰기").frame(maxWidth: .infinity) }
                .buttonStyle(.bordered).controlSize(.large)
            Spacer(minLength: 0)
            Button { Task { await model.submitPhoto() } } label: {
                Text(model.busy ? "올리는 중…" : "다음").frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent).controlSize(.large).disabled(model.photoImage == nil || model.busy)
        }
        .padding(24)
        .onChange(of: item) { _, new in
            guard let new else { return }
            Task {
                if let data = try? await new.loadTransferable(type: Data.self), let jpeg = SamplePhoto.prepared(data) {
                    model.setPhoto(data: jpeg)
                } else {
                    model.message = "사진을 읽지 못했어요. 다른 사진을 골라 주세요."
                }
            }
        }
    }
}

struct SurveyView: View {
    @Bindable var model: FlowModel
    private let styles: [(CharacterStyle, String)] = [(.cute_3d, "귀여운 3D"), (.watercolor, "수채화"), (.flat_minimal, "플랫 미니멀"), (.pixel, "픽셀")]
    private let moods: [(String, String)] = [("bright", "밝은"), ("calm", "차분한"), ("lively", "활기찬"), ("cozy", "포근한")]
    private let widgetNames: [(WidgetKind, String)] = [(.todo, "할 일"), (.dday, "디데이"), (.calendar, "캘린더")]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                Text("어떤 캐릭터를 원하세요?").font(.title2.bold())
                if let hint = model.surveyHint {
                    Label(hint, systemImage: "wand.and.stars").font(.callout).foregroundStyle(.tint)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Section_(title: "만들 위젯") {
                    HStack { ForEach(widgetNames, id: \.0) { k, name in
                        ChipButton(title: name, isOn: model.survey.widgets.contains(k)) { toggle(k) }
                    } }
                }
                Section_(title: "스타일") {
                    wrap { ForEach(styles, id: \.0) { s, name in
                        ChipButton(title: name, isOn: model.survey.style == s) { model.survey.style = s }
                    }
                    ChipButton(title: "기타", isOn: model.survey.style == .custom) { model.survey.style = .custom } }
                    if model.survey.style == .custom {
                        customField("예: 크레파스 낙서", text: $model.survey.styleText, field: "styleText")
                    }
                }
                Section_(title: "분위기") {
                    wrap { ForEach(moods, id: \.0) { m, name in
                        ChipButton(title: name, isOn: model.survey.mood == m) { model.survey.mood = m }
                    }
                    ChipButton(title: "기타", isOn: model.survey.mood == Survey.customMood) { model.survey.mood = Survey.customMood } }
                    if model.survey.mood == Survey.customMood {
                        customField("예: 비 오는 오후", text: $model.survey.moodText, field: "moodText")
                    }
                }
                Section_(title: "하고 싶은 말 (선택)") {
                    TextField("예: 깻잎 두 장을 겹쳐 하트 모양 캐릭터로", text: $model.survey.comment, axis: .vertical)
                        .lineLimit(2...4).textFieldStyle(.roundedBorder)
                        .onChange(of: model.survey.comment) { _, _ in model.fieldErrors["comment"] = nil }
                    errorLine("comment")
                }
                Button { Task { await model.submitSurvey() } } label: {
                    Text(model.busy ? "준비 중…" : "캐릭터 만들기").frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent).controlSize(.large)
                .disabled(model.survey.widgets.isEmpty || !model.survey.customTextsReady || model.busy)
            }
            .padding(24)
        }
    }
    /// [기타] 를 눌렀을 때 칩 줄 아래에 열리는 한 줄 입력 칸. 30자까지, 줄바꿈 없음.
    private func customField(_ placeholder: String, text: Binding<String?>, field: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            TextField(placeholder, text: Binding(
                get: { text.wrappedValue ?? "" },
                set: { new in
                    let one = new.replacingOccurrences(of: "\n", with: "")
                    text.wrappedValue = String(one.prefix(Survey.customMax))
                    model.fieldErrors[field] = nil
                }))
                .textFieldStyle(.roundedBorder).submitLabel(.done)
            errorLine(field)
        }
    }
    @ViewBuilder private func errorLine(_ field: String) -> some View {
        if let m = model.fieldErrors[field] {
            Text(m).font(.footnote).foregroundStyle(.red)
        }
    }
    private func toggle(_ k: WidgetKind) {
        if let i = model.survey.widgets.firstIndex(of: k) { model.survey.widgets.remove(at: i) } else { model.survey.widgets.append(k) }
    }
    /// 칩이 한 줄에 다 안 들어가면 다음 줄로 넘긴다(가로 스크롤은 끝의 [기타] 를 가려서 쓰지 않는다).
    private func wrap<C: View>(@ViewBuilder _ c: () -> C) -> some View {
        WrapLayout(spacing: 8) { c() }
    }
}

struct SelectedView: View {
    let model: FlowModel
    var body: some View {
        VStack(spacing: 20) {
            Spacer()
            Text("이 캐릭터로 정했어요!").font(.title2.bold())
            if let img = model.chosenImage {
                Image(uiImage: img).resizable().scaledToFit().frame(maxHeight: 280)
            }
            Spacer()
            Button { Task { await model.goHome() } } label: { Text("위젯 세트로 넘어가기").frame(maxWidth: .infinity) }
                .buttonStyle(.borderedProminent).controlSize(.large).disabled(model.busy)
            Button("처음부터 다시") { model.restart() }.buttonStyle(.bordered)
        }
        .padding(24)
    }
}

/// 자식을 왼쪽에서 오른쪽으로 놓다가 폭을 넘으면 줄을 바꾸는 레이아웃.
struct WrapLayout: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        arrange(in: proposal.width ?? .infinity, subviews).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let r = arrange(in: bounds.width, subviews)
        for (i, f) in r.frames.enumerated() {
            subviews[i].place(at: CGPoint(x: bounds.minX + f.minX, y: bounds.minY + f.minY), proposal: ProposedViewSize(f.size))
        }
    }

    private func arrange(in width: CGFloat, _ subviews: Subviews) -> (size: CGSize, frames: [CGRect]) {
        var x: CGFloat = 0, y: CGFloat = 0, rowH: CGFloat = 0, maxX: CGFloat = 0
        var frames: [CGRect] = []
        for v in subviews {
            let s = v.sizeThatFits(.unspecified)
            if x > 0, x + s.width > width { x = 0; y += rowH + spacing; rowH = 0 }
            frames.append(CGRect(x: x, y: y, width: s.width, height: s.height))
            x += s.width + spacing; rowH = max(rowH, s.height); maxX = max(maxX, x - spacing)
        }
        return (CGSize(width: maxX, height: y + rowH), frames)
    }
}
