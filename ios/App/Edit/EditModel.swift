import Foundation
import Observation
import UIKit
import WidgetKit

/// 수정 화면의 상태. 횟수·차감은 서버 `quota` 만 따른다(스스로 세지 않는다).
/// 채택 버전이 바뀌면(새 버전 자동 채택·되돌리기) 공유 저장소의 character.png 를 그 버전 PNG 로 바꾸고 위젯을 갱신한다.
@MainActor @Observable
final class EditModel {
    static let maxLength = 300
    static let chips = ["리본 달기", "웃는 얼굴로", "모자 씌우기", "색을 더 밝게"]
    static let layoutNotice = "크기·위치는 위젯 세트 화면의 조정에서 바꿀 수 있어요."

    private(set) var info: CharacterInfo?
    private(set) var quota: Quota?
    private(set) var pngs: [Int: Data] = [:]      // version → PNG
    private(set) var images: [Int: UIImage] = [:]
    private(set) var running = false
    var instruction = ""
    var message: String?
    private(set) var notice: String?
    var viewing: Int?                              // 크게 보는 버전(없으면 채택 버전)
    var comparing = false
    var compareLeft: Int?
    var compareRight: Int?

    private let api: CharacterApi
    let characterId: String
    private let store: SharedStore?
    private let reload: () -> Void
    private let pollNanos: UInt64
    private var pollTask: Task<Void, Never>?

    init(api: CharacterApi, characterId: String, store: SharedStore?,
         pollInterval: TimeInterval = 2, reload: @escaping () -> Void = { WidgetCenter.shared.reloadAllTimelines() }) {
        self.api = api
        self.characterId = characterId
        self.store = store
        self.pollNanos = UInt64(pollInterval * 1_000_000_000)
        self.reload = reload
    }

    var adopted: Int { info?.adoptedVersion ?? 1 }
    var versions: [CharacterVersion] { info?.versions ?? [] }
    var shownVersion: Int { viewing ?? adopted }
    var editsLeft: Int { quota?.editsLeft ?? 0 }
    var trimmed: String { instruction.trimmingCharacters(in: .whitespacesAndNewlines) }
    var canSubmit: Bool { !running && !trimmed.isEmpty && editsLeft > 0 && info != nil }

    // MARK: 불러오기

    func load() async {
        do {
            let c = try await api.character(characterId: characterId)
            info = c
            try await fetchImages(c)
            let s = try await api.session(sessionId: c.sessionId)
            quota = s.quota
            if let a = s.activeJob, a.kind == "edit", !running { running = true; startPolling(editId: a.id) }
        } catch { message = Self.text(error) }
    }

    private func fetchImages(_ c: CharacterInfo) async throws {
        for v in c.versions where pngs[v.version] == nil {
            let d = try await api.assetData(assetUrl: v.assetUrl)
            pngs[v.version] = d
            images[v.version] = UIImage(data: d)
        }
    }

    // MARK: 고치기

    func addChip(_ chip: String) {
        let next = trimmed.isEmpty ? chip : trimmed + ", " + chip
        instruction = String(next.prefix(Self.maxLength))
    }

    func limitLength() { if instruction.count > Self.maxLength { instruction = String(instruction.prefix(Self.maxLength)) } }

    func submit() async {
        guard canSubmit else { return }
        message = nil; notice = nil
        do {
            let started = try await api.startEdit(characterId: characterId, instruction: trimmed,
                                                  baseVersion: adopted, idempotencyKey: UUID().uuidString)
            quota = started.quota
            running = true
            startPolling(editId: started.editId)
        } catch { message = Self.text(error) }   // 입력은 그대로 둔다
    }

    private func startPolling(editId: String) {
        pollTask?.cancel()
        pollTask = Task { [weak self] in
            while let self, !Task.isCancelled {
                try? await Task.sleep(nanoseconds: self.pollNanos)
                if Task.isCancelled { return }
                if await self.pollOnce(editId) { return }
            }
        }
    }

    /// 한 번 조회. 끝났으면 true.
    func pollOnce(_ editId: String) async -> Bool {
        do {
            let job = try await api.edit(editId: editId)
            quota = job.quota
            switch job.status {
            case .pending, .running: return false
            case .succeeded:
                if job.layoutOnly {
                    notice = Self.layoutNotice
                    instruction = ""
                } else if job.resultVersion != nil {
                    let c = try await api.character(characterId: characterId)
                    info = c
                    try await fetchImages(c)
                    viewing = nil
                    try writeAdopted()
                    instruction = ""
                }
            default:
                message = job.error?.message ?? "수정하지 못했어요. 횟수는 줄지 않았어요."
            }
        } catch {
            message = Self.text(error)
        }
        running = false
        return true
    }

    func stopPolling() { pollTask?.cancel(); pollTask = nil }

    // MARK: 비교·되돌리기

    func startCompare() {
        let vs = versions.map(\.version)
        compareLeft = vs.count >= 2 ? vs[vs.count - 2] : vs.first
        compareRight = adopted
        comparing = true
    }

    /// 2.10 — 채택 버전을 바꾸고 위젯 저장소의 캐릭터를 그 버전 PNG 로 바꾼다.
    func adopt(_ version: Int) async {
        guard version != adopted, !running else { return }
        message = nil
        do {
            let c = try await api.setAdoptedVersion(characterId: characterId, version: version)
            info = c
            try await fetchImages(c)
            viewing = nil
            try writeAdopted()
        } catch { message = Self.text(error) }
    }

    private func writeAdopted() throws {
        guard let png = pngs[adopted] else { return }
        guard let store else { throw ApiError.transport("위젯과 데이터를 나누는 저장소를 열지 못했어요.") }
        do { try store.writeCharacter(png) }
        catch { throw ApiError.transport("저장하지 못했어요. 다시 시도해 주세요.") }
        reload()
    }

    static func text(_ error: Error) -> String { (error as? ApiError)?.message ?? "문제가 생겼어요. 잠시 뒤 다시 시도해 주세요." }
}
