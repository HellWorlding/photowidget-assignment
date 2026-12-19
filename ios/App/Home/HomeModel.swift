import Foundation
import Observation
import WidgetKit

/// 위젯 세트 화면의 상태. 바뀔 때마다 공유 저장소에 쓰고 위젯 타임라인을 다시 불러온다.
/// 글자 입력은 0.6초 쉬었다가(또는 화면을 떠날 때) 저장하고, 나머지 조작은 바로 저장한다.
@MainActor @Observable
final class HomeModel {
    private(set) var data: WidgetData?
    private(set) var png: Data?
    var newTodo = ""
    var showGuide = false
    var scrollTarget: String?   // 스크린샷용: 이 id 위치로 스크롤
    private(set) var saveError: String?
    private(set) var savedCount = 0   // 지금까지 저장한 횟수(확인용)

    private let store: SharedStore?
    private let reload: () -> Void
    private var pending: Task<Void, Never>?

    init(store: SharedStore?, reload: @escaping () -> Void = { WidgetCenter.shared.reloadAllTimelines() }) {
        self.store = store
        self.reload = reload
        data = store?.readData()
        png = store?.readCharacter()
    }

    /// 다른 화면(수정 화면)이 저장소의 캐릭터를 바꾼 뒤 미리보기를 다시 읽는다.
    func reloadFromStore() {
        png = store?.readCharacter()
        if let d = store?.readData() { data = d }
    }

    var hasCharacter: Bool { data != nil && png != nil }
    var canAddTodo: Bool { (data?.todos.count ?? 0) < HomeLogic.maxTodos }

    /// 미리보기가 쓰는 값: 저장될 모양(빈 제목 제외) 그대로.
    var previewData: WidgetData? {
        guard var d = data else { return nil }
        d.todos = HomeLogic.cleaned(d.todos)
        return d
    }

    // MARK: 할 일

    func addTodo() {
        guard data != nil else { return }
        data!.todos = HomeLogic.adding(newTodo, to: data!.todos)
        newTodo = ""
        commit()
    }
    func removeTodo(_ id: String) { mutate { $0.todos = HomeLogic.removing(id: id, from: $0.todos) } }
    func toggleTodo(_ id: String) { mutate { $0.todos = HomeLogic.toggling(id: id, in: $0.todos) } }
    func renameTodo(_ id: String, _ title: String) {
        mutate(delayed: true) { $0.todos = HomeLogic.renaming(id: id, to: title, in: $0.todos) }
    }

    // MARK: 디데이

    func setDDayTitle(_ title: String) { mutate(delayed: true) { $0.dday.title = title } }
    func setDDayDate(_ date: Date) { mutate { $0.dday.date = HomeLogic.dateString(date) } }

    // MARK: 조정(크기·위치·색조)

    /// 값을 바꿔 미리보기에 바로 반영한다. `save` 가 거짓이면 저장은 나중에(슬라이더에서 손을 뗄 때 `flush`).
    func adjust(save: Bool, _ change: (inout WidgetData) -> Void) {
        guard var d = data else { return }
        change(&d)
        data = d
        if save { flush() }
    }

    /// 캐릭터를 채택했을 때의 배경색(조정 "원래대로" 용). 기록이 없으면 지금 배경.
    var originalBackground: String {
        store.flatMap { AdjustLogic.readOriginalBackground(in: $0) } ?? data?.palette.background ?? "#FFFFFF"
    }

    // MARK: 저장

    private func mutate(delayed: Bool = false, _ change: (inout WidgetData) -> Void) {
        guard var d = data else { return }
        change(&d)
        data = d
        commit(delayed: delayed)
    }

    private func commit(delayed: Bool = false) {
        pending?.cancel()
        guard delayed else { flush(); return }
        pending = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 600_000_000)
            if !Task.isCancelled { self?.flush() }
        }
    }

    /// 지금 바로 저장하고 위젯을 갱신한다(화면을 떠날 때도 부른다).
    func flush() {
        pending?.cancel(); pending = nil
        guard let store, var d = data else { return }
        d.todos = HomeLogic.cleaned(d.todos)
        do {
            try store.writeData(d)
            saveError = nil
            savedCount += 1
            reload()
        } catch {
            saveError = "저장하지 못했어요. 다시 시도해 주세요."
        }
    }

    // MARK: 데모(스크린샷용)

    /// 크기·위치·색조를 바꾼 모습. `-demoScreen home-adjust`.
    func demoAdjust() {
        adjust(save: false) {
            AdjustLogic.setScale(1.3, in: &$0); AdjustLogic.setOffset(x: 0.1, y: -0.1, in: &$0)
            AdjustLogic.setBackground(base: "#CFE6FA", level: 0.4, in: &$0)
        }
        flush()
        Task { try? await Task.sleep(nanoseconds: 800_000_000); scrollTarget = "adjust" }
    }

    /// 할 일을 몇 개 고친 모습. `-demoScreen home-edit`.
    func demoEdit() {
        newTodo = "포트폴리오 정리"; addTodo()
        newTodo = "운동 가기"; addTodo()
        if let first = data?.todos.first { toggleTodo(first.id) }
        setDDayTitle("면접")
        flush()
        Task { try? await Task.sleep(nanoseconds: 800_000_000); scrollTarget = "todo" }
    }

    /// 디데이 입력 영역으로 스크롤. `-demoScreen home-dday`.
    func demoDDay() {
        Task { try? await Task.sleep(nanoseconds: 800_000_000); scrollTarget = "dday" }
    }
}
