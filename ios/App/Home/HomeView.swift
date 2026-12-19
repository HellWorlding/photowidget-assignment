import SwiftUI

/// 위젯 세트 화면: 위젯과 같은 뷰로 미리보기, 아래에서 할 일·디데이를 고친다.
struct HomeView: View {
    @Bindable var model: HomeModel
    let onNewCharacter: () -> Void
    @Environment(\.scenePhase) private var scenePhase
    @FocusState private var focused: Bool

    private static let medium = CGSize(width: 338, height: 158)   // iPhone 16 위젯 크기(pt)
    private static let small = CGSize(width: 158, height: 158)

    var body: some View {
        GeometryReader { geo in
            let scale = (geo.size.width - 32) / Self.medium.width
            ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    previews(scale: scale)
                    todoSection.id("todo")
                    ddaySection.id("dday")
                    HomeAdjustView(model: model, scale: scale)
                    Button { model.showGuide = true } label: {
                        Label("홈 화면에 추가하는 법", systemImage: "plus.square.on.square").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent).controlSize(.large)
                    EditEntryButton(onClose: { model.reloadFromStore() })
                    Button("새 캐릭터 만들기", action: onNewCharacter)
                        .buttonStyle(.bordered).frame(maxWidth: .infinity)
                    if let e = model.saveError { Text(e).font(.footnote).foregroundStyle(.red) }
                }
                .padding(16)
            }
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: model.scrollTarget) { _, t in if let t { proxy.scrollTo(t, anchor: .top) } }
            }
        }
        .sheet(isPresented: $model.showGuide) { GuideSheet() }
        .onChange(of: scenePhase) { _, p in if p != .active { model.flush() } }
        .onDisappear { model.flush() }
    }

    // MARK: 미리보기

    private func previews(scale: CGFloat) -> some View {
        let input = TemplateInput(data: model.previewData, png: model.png)
        return VStack(alignment: .leading, spacing: 14) {
            Text("내 위젯 세트").font(.title2.bold())
            labeled("할 일") { WidgetPreview(input: input, kind: .todo, size: Self.medium, scale: scale) }
            HStack(alignment: .top, spacing: 12) {
                labeled("디데이") { WidgetPreview(input: input, kind: .dday, size: Self.small, scale: scale) }
                Text("위젯은 할 일을 4줄까지 보여 줘요.").font(.footnote).foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            labeled("캘린더") { WidgetPreview(input: input, kind: .calendar, size: Self.medium, scale: scale) }
        }
    }

    private func labeled<C: View>(_ title: String, @ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.subheadline).foregroundStyle(.secondary)
            content()
        }
    }

    // MARK: 편집

    private var todoSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("할 일").font(.headline)
                Spacer()
                Text("\(model.data?.todos.count ?? 0)/\(HomeLogic.maxTodos)").font(.footnote).foregroundStyle(.secondary)
            }
            ForEach(model.data?.todos ?? []) { t in
                HStack(spacing: 10) {
                    Button { model.toggleTodo(t.id) } label: {
                        Image(systemName: t.done ? "checkmark.circle.fill" : "circle").font(.title3)
                    }
                    .buttonStyle(.plain).accessibilityLabel(t.done ? "완료 취소" : "완료")
                    TextField("할 일", text: Binding(get: { t.title }, set: { model.renameTodo(t.id, $0) }))
                        .focused($focused).textFieldStyle(.card)
                    Button(role: .destructive) { model.removeTodo(t.id) } label: { Image(systemName: "trash") }
                        .buttonStyle(.plain).foregroundStyle(.red).accessibilityLabel("삭제")
                }
            }
            if model.canAddTodo {
                HStack(spacing: 10) {
                    TextField("할 일 추가", text: $model.newTodo)
                        .focused($focused).textFieldStyle(.card).submitLabel(.done)
                        .onSubmit { model.addTodo() }
                    Button("추가") { model.addTodo() }.buttonStyle(.bordered).controlSize(.large)
                        .disabled(model.newTodo.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            } else {
                Text("할 일은 최대 \(HomeLogic.maxTodos)개까지 적을 수 있어요.").font(.footnote).foregroundStyle(.secondary)
            }
        }
    }

    private var ddaySection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("디데이").font(.headline)
            CardField("디데이 이름") {
                TextField("디데이 이름", text: Binding(get: { model.data?.dday.title ?? "" }, set: { model.setDDayTitle($0) }))
                    .focused($focused)
            }
            CardField {
                DatePicker("날짜", selection: Binding(
                    get: { HomeLogic.date(from: model.data?.dday.date ?? "") ?? .now },
                    set: { model.setDDayDate($0) }), displayedComponents: .date)
                    .environment(\.locale, Locale(identifier: "ko_KR"))
            }
        }
    }
}

/// 위젯과 같은 뷰·같은 크기(pt)로 그린 뒤 화면 폭에 맞춰 줄인다.
struct WidgetPreview: View {
    let input: TemplateInput
    let kind: TemplateRoot.Kind
    let size: CGSize
    let scale: CGFloat
    var body: some View {
        TemplateRoot(input: input, kind: kind)
            .padding(16)
            .frame(width: size.width, height: size.height)
            .background(Color(hex: input.data?.palette.background ?? "#FFFFFF"))
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .scaleEffect(scale, anchor: .topLeading)
            .frame(width: size.width * scale, height: size.height * scale, alignment: .topLeading)
            .shadow(color: .black.opacity(0.12), radius: 4, y: 2)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("위젯 미리보기")
    }
}

/// 홈 화면에 위젯을 올리는 3단계 안내.
struct GuideSheet: View {
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text("홈 화면에 추가하기").font(.title2.bold())
            step(1, "hand.tap", "홈 화면의 빈 곳을 길게 눌러요.")
            step(2, "plus.circle", "왼쪽 위의 + 를 눌러요.")
            step(3, "square.grid.2x2", "'캐릭터 위젯' 에서 할 일·디데이·캘린더 중 원하는 위젯을 골라 추가해요.")
            Spacer()
            Button { dismiss() } label: { Text("알겠어요").frame(maxWidth: .infinity) }
                .buttonStyle(.borderedProminent).controlSize(.large)
        }
        .padding(24)
        .presentationDetents([.medium])
    }
    private func step(_ n: Int, _ icon: String, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 14) {
            Text("\(n)").font(.headline).frame(width: 30, height: 30)
                .background(Color.accentColor, in: Circle()).foregroundStyle(.white)
            Text(text).fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            Image(systemName: icon).font(.title3).foregroundStyle(.secondary)
        }
    }
}
