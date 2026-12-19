import SwiftUI

/// 수정 화면: 채택 버전 크게 → 버전 줄 → 비교 → 코멘트·칩 → 고치기.
struct EditView: View {
    @Bindable var model: EditModel
    @FocusState private var focused: Bool
    var scrollTarget: String?   // 스크린샷용: 이 id 위치로 스크롤

    var body: some View {
        ScrollViewReader { proxy in
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                hero
                versionStrip
                if model.comparing { compareSection }
                commentSection.id("comment")
                if let m = model.message { Text(m).font(.callout).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true) }
                if let n = model.notice {
                    Label(n, systemImage: "info.circle").font(.callout).foregroundStyle(.blue)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(16)
        }
        .scrollDismissesKeyboard(.interactively)
        .task {
            await model.load()
            if let t = scrollTarget { try? await Task.sleep(nanoseconds: 500_000_000); proxy.scrollTo(t, anchor: .top) }
        }
        .onDisappear { model.stopPolling() }
        }
    }

    // MARK: 크게 보기

    private var hero: some View {
        VStack(spacing: 8) {
            ZStack {
                RoundedRectangle(cornerRadius: 20).fill(Color(.secondarySystemBackground))
                if let img = model.images[model.shownVersion] {
                    Image(uiImage: img).resizable().scaledToFit().padding(14)
                        .blur(radius: model.running ? 12 : 0)
                        .accessibilityLabel("캐릭터 \(model.shownVersion)번째 버전")
                } else {
                    ProgressView()
                }
                if model.running {
                    VStack(spacing: 10) {
                        ProgressView().controlSize(.large)
                        Text("고치는 중…").font(.headline)
                        Text("보통 30초 안에 끝나요").font(.footnote).foregroundStyle(.secondary)
                    }
                }
            }
            .frame(height: 300)
            .animation(.easeInOut(duration: 0.3), value: model.running)
            HStack {
                Text("v\(model.shownVersion)").font(.headline)
                if model.shownVersion == model.adopted {
                    Label("쓰는 중", systemImage: "checkmark.circle.fill").font(.footnote).foregroundStyle(.green)
                } else {
                    Button("이 버전으로") { Task { await model.adopt(model.shownVersion) } }
                        .buttonStyle(.borderedProminent).controlSize(.small).disabled(model.running)
                }
                Spacer()
            }
        }
    }

    // MARK: 버전 줄

    private var versionStrip: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("버전").font(.headline)
                Spacer()
                if model.versions.count >= 2 {
                    Button(model.comparing ? "비교 닫기" : "나란히 비교") {
                        if model.comparing { model.comparing = false } else { model.startCompare() }
                    }.font(.subheadline)
                }
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(model.versions, id: \.version) { v in
                        Button { model.viewing = v.version } label: { thumb(v) }
                            .buttonStyle(.plain)
                    }
                }
                .padding(.vertical, 2)
            }
        }
    }

    private func thumb(_ v: CharacterVersion) -> some View {
        let selected = v.version == model.shownVersion
        return VStack(spacing: 4) {
            ZStack(alignment: .topTrailing) {
                Group {
                    if let img = model.images[v.version] { Image(uiImage: img).resizable().scaledToFit().padding(4) }
                    else { Color.clear }
                }
                .frame(width: 64, height: 64)
                .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 12))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(selected ? Color.accentColor : .clear, lineWidth: 2))
                if v.version == model.adopted {
                    Image(systemName: "checkmark.circle.fill").font(.footnote).foregroundStyle(.green)
                        .background(Circle().fill(.white)).offset(x: 4, y: -4)
                }
            }
            Text("v\(v.version)").font(.caption)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("버전 \(v.version)\(v.version == model.adopted ? ", 쓰는 중" : "")")
    }

    // MARK: 비교

    private var compareSection: some View {
        HStack(alignment: .top, spacing: 10) {
            compareColumn(selection: $model.compareLeft)
            compareColumn(selection: $model.compareRight)
        }
    }

    private func compareColumn(selection: Binding<Int?>) -> some View {
        let v = selection.wrappedValue ?? model.adopted
        return VStack(spacing: 8) {
            Picker("버전", selection: Binding(get: { v }, set: { selection.wrappedValue = $0 })) {
                ForEach(model.versions, id: \.version) { Text("v\($0.version)").tag($0.version) }
            }
            .pickerStyle(.menu)
            ZStack {
                RoundedRectangle(cornerRadius: 16).fill(Color(.secondarySystemBackground))
                if let img = model.images[v] { Image(uiImage: img).resizable().scaledToFit().padding(8) }
            }
            .aspectRatio(1, contentMode: .fit)
            if let ins = model.versions.first(where: { $0.version == v })?.instruction {
                Text(ins).font(.caption).foregroundStyle(.secondary).lineLimit(3)
                    .frame(maxWidth: .infinity, alignment: .leading).fixedSize(horizontal: false, vertical: true)
            }
            if v == model.adopted {
                Label("쓰는 중", systemImage: "checkmark.circle.fill").font(.footnote).foregroundStyle(.green)
            } else {
                Button("이 버전으로") { Task { await model.adopt(v) } }
                    .buttonStyle(.bordered).controlSize(.small).disabled(model.running)
            }
        }
        .frame(maxWidth: .infinity)
    }

    // MARK: 코멘트

    private var commentSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("어떻게 고칠까요?").font(.headline)
            CardField("요청", trailing: "\(model.instruction.count)/\(EditModel.maxLength)") {
                TextField("예: 꼭지에 빨간 리본을 달아 줘", text: $model.instruction, axis: .vertical)
                    .lineLimit(2...5).focused($focused)
                    .onChange(of: model.instruction) { _, _ in model.limitLength() }
                    .disabled(model.running)
            }
            WrapLayout(spacing: 8) {
                ForEach(EditModel.chips, id: \.self) { chip in
                    CardChip(title: chip) { model.addChip(chip) }.disabled(model.running)
                }
            }
            Button { focused = false; Task { await model.submit() } } label: {
                Text(model.editsLeft == 0 && model.quota != nil ? "수정 횟수를 모두 썼어요" : "고치기 (남은 수정 \(model.editsLeft)회)")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent).controlSize(.large).disabled(!model.canSubmit)
        }
    }
}
