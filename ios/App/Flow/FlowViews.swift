import PhotosUI
import SwiftUI

// 화면들은 모델을 읽고 호출만 한다. 횟수 판단은 서버 quota(roundsLeft) 만 본다.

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
    @Bindable var model: FlowModel
    @State private var item: PhotosPickerItem?
    @State private var cropSide: CGFloat = 0
    var body: some View {
        VStack(spacing: 16) {
            Text("캐릭터로 만들 사진을 골라 주세요").font(.title2.bold()).multilineTextAlignment(.center)
            if let img = model.photoImage {
                PhotoCropFrame(image: img, crop: $model.crop, side: $cropSide)
                HStack {
                    Label("끌어서 위치, 두 손가락으로 확대", systemImage: "hand.draw")
                        .font(.footnote).foregroundStyle(.secondary)
                    Spacer(minLength: 0)
                    Button("원래대로") { withAnimation(.snappy) { model.crop = PhotoCrop() } }
                        .font(.footnote).disabled(model.crop.isIdentity)
                }
            } else {
                ZStack {
                    RoundedRectangle(cornerRadius: 20).fill(Color(.secondarySystemBackground))
                    Image(systemName: "photo").font(.system(size: 48)).foregroundStyle(.secondary)
                }
                .aspectRatio(1, contentMode: .fit).frame(maxHeight: 320)
            }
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
            Button { Task { await model.submitPhoto(cropSide: cropSide) } } label: {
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

/// 정사각형 틀: 틀에 보이는 영역이 그대로 서버에 올라간다(PhotoCrop).
struct PhotoCropFrame: View {
    let image: UIImage
    @Binding var crop: PhotoCrop
    @Binding var side: CGFloat
    @State private var dragStart: CGSize?   // 끌기 시작 시점의 위치
    @State private var zoomStart: CGFloat?  // 확대 시작 시점의 배율

    var body: some View {
        GeometryReader { geo in
            let s = geo.size.width
            let base = PhotoCrop.fillScale(imageSize: image.size, side: s)
            Image(uiImage: image).resizable()
                .frame(width: image.size.width * base, height: image.size.height * base)
                .scaleEffect(crop.zoom)
                .offset(crop.offset)
                .frame(width: s, height: s)
                .clipped()
                .overlay(grid.allowsHitTesting(false))
                .contentShape(Rectangle())
                .gesture(SimultaneousGesture(
                    DragGesture(minimumDistance: 0).onChanged { v in
                        let b = dragStart ?? crop.offset; if dragStart == nil { dragStart = b }
                        crop = PhotoCrop(zoom: crop.zoom, offset: CGSize(width: b.width + v.translation.width,
                                                                         height: b.height + v.translation.height))
                            .clamped(imageSize: image.size, side: s)
                    }.onEnded { _ in dragStart = nil },
                    MagnifyGesture().onChanged { v in
                        let b = zoomStart ?? crop.zoom; if zoomStart == nil { zoomStart = b }
                        crop = PhotoCrop(zoom: b * v.magnification, offset: crop.offset)
                            .clamped(imageSize: image.size, side: s)
                    }.onEnded { _ in zoomStart = nil }
                ))
                .onAppear { side = s }
                .onChange(of: s) { _, n in side = n }
        }
        .aspectRatio(1, contentMode: .fit)
        .frame(maxHeight: 320)
        .clipShape(RoundedRectangle(cornerRadius: 20))
        .overlay(RoundedRectangle(cornerRadius: 20).stroke(Color(.separator), lineWidth: 1))
        .accessibilityElement()
        .accessibilityLabel("고른 사진. 끌어서 위치, 두 손가락으로 확대")
        .accessibilityIdentifier("photoCropFrame")
    }

    /// 3등분 안내선
    private var grid: some View {
        GeometryReader { g in
            Path { p in
                for i in 1...2 {
                    let x = g.size.width * CGFloat(i) / 3, y = g.size.height * CGFloat(i) / 3
                    p.move(to: CGPoint(x: x, y: 0)); p.addLine(to: CGPoint(x: x, y: g.size.height))
                    p.move(to: CGPoint(x: 0, y: y)); p.addLine(to: CGPoint(x: g.size.width, y: y))
                }
            }
            .stroke(Color.white.opacity(0.45), lineWidth: 0.5)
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
                        CardChip(title: name, isOn: model.survey.widgets.contains(k)) { toggle(k) }
                    } }
                }
                Section_(title: "스타일") {
                    wrap { ForEach(styles, id: \.0) { s, name in
                        CardChip(title: name, isOn: model.survey.style == s) { model.survey.style = s }
                    }
                    CardChip(title: "기타", isOn: model.survey.style == .custom) { model.survey.style = .custom } }
                    if model.survey.style == .custom {
                        customField("예: 크레파스 낙서", text: $model.survey.styleText, field: "styleText")
                    }
                }
                Section_(title: "분위기") {
                    wrap { ForEach(moods, id: \.0) { m, name in
                        CardChip(title: name, isOn: model.survey.mood == m) { model.survey.mood = m }
                    }
                    CardChip(title: "기타", isOn: model.survey.mood == Survey.customMood) { model.survey.mood = Survey.customMood } }
                    if model.survey.mood == Survey.customMood {
                        customField("예: 비 오는 오후", text: $model.survey.moodText, field: "moodText")
                    }
                }
                CardField("하고 싶은 말 (선택)", trailing: "\(model.survey.comment.count)/300") {
                    TextField("예: 깻잎 두 장을 겹쳐 하트 모양 캐릭터로", text: $model.survey.comment, axis: .vertical)
                        .lineLimit(2...4)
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
                .textFieldStyle(.card).submitLabel(.done)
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
