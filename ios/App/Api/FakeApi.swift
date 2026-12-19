import Foundation
import UIKit

/// 서버 없이 계약대로 동작하는 메모리 구현. 라운드의 후보 3장은 각각 다른 시각에 끝난다.
actor FakeApi: CharacterApi {
    private struct FakeSession {
        var createdAt: String
        var photos: [String] = []
        var survey: Survey?
        var rounds: [String] = []
        var characterId: String?
        var editsUsed = 0
    }
    private struct FakeRound {
        var sessionId: String, photoId: String
        var start: Date
        var failAll: Bool
        var assetIds: [String]
    }

    private struct FakeEdit {
        var characterId: String, sessionId: String
        var start: Date
        var baseVersion: Int
        var instruction: String
        var layoutOnly: Bool
        var resultVersion: Int?
        var assetUrl: String
        var applied = false
    }

    private let delays: [TimeInterval]
    private let editDelay: TimeInterval
    private var edits: [String: FakeEdit] = [:]
    private var editKeys: [String: EditStarted] = [:]
    private let now: @Sendable () -> Date
    private var failAll = false
    private var person = false
    private var analysis = false
    private var counter = 0
    private var sessions: [String: FakeSession] = [:]
    private var rounds: [String: FakeRound] = [:]
    private var characters: [String: CharacterInfo] = [:]
    private var idempotent: [String: RoundStarted] = [:]
    private let roundsMax: Int, editsMax = 5

    /// - delays: 후보 3장이 각각 끝나는 데 걸리는 초.
    /// - editDelay: 수정 한 번이 끝나는 데 걸리는 초.
    init(delays: [TimeInterval] = [2, 3.5, 5], roundsMax: Int = 5, editDelay: TimeInterval = 2.5, now: @escaping @Sendable () -> Date = { Date() }) {
        self.delays = delays
        self.roundsMax = roundsMax
        self.editDelay = editDelay
        self.now = now
    }

    /// 실패 흉내 스위치: 켜면 이후 시작하는 라운드는 전부 실패(차감 없음).
    func setFailAll(_ on: Bool) { failAll = on }
    /// 사람 사진 흉내: 켜면 업로드가 `422 PERSON_NOT_SUPPORTED`.
    func setPerson(_ on: Bool) { person = on }
    /// 사진 분석 흉내: 켜면 업로드 응답에 `analysis` 를 채운다.
    func setAnalysis(_ on: Bool) { analysis = on }

    // MARK: CharacterApi

    func createSession() async throws -> SessionCreated {
        let id = nextId("ses")
        let created = iso(now())
        sessions[id] = FakeSession(createdAt: created)
        return SessionCreated(sessionId: id, createdAt: created, quota: quota(id))
    }

    func uploadPhoto(sessionId: String, data: Data, filename: String, mimeType: String) async throws -> PhotoUploaded {
        guard sessions[sessionId] != nil else { throw notFound("세션을 찾을 수 없어요.") }
        guard data.count <= 10 * 1024 * 1024 else {
            throw ApiError(status: 413, code: "FILE_TOO_LARGE", message: "사진은 10MB 까지 올릴 수 있어요.", detail: ["maxBytes": .number(10485760)])
        }
        if person {
            throw ApiError(status: 422, code: "PERSON_NOT_SUPPORTED",
                           message: "사람이 찍힌 사진은 아직 캐릭터로 만들 수 없어요. 사물·식물·반려동물 사진을 올려 주세요.", detail: nil)
        }
        let id = nextId("pho")
        sessions[sessionId]!.photos.append(id)
        let found = analysis ? PhotoAnalysis(subject: "주황 파프리카", subjectType: "object", dominantColors: ["#E8571E", "#5E8C3A"],
                                             suggested: .init(style: "watercolor", mood: "cozy"), containsPerson: false) : nil
        return PhotoUploaded(photoId: id, analysis: found)
    }

    func saveSurvey(sessionId: String, survey: Survey) async throws -> Survey {
        guard sessions[sessionId] != nil else { throw notFound("세션을 찾을 수 없어요.") }
        if survey.widgets.isEmpty { throw invalid("위젯을 하나 이상 골라 주세요.", "widgets") }
        if survey.mood.trimmingCharacters(in: .whitespaces).isEmpty || survey.mood.count > 40 { throw invalid("분위기 값을 확인해 주세요.", "mood") }
        if survey.comment.count > 300 { throw invalid("코멘트는 300자까지 쓸 수 있어요.", "comment") }
        if survey.style == .custom { try checkCustom(survey.styleText, "styleText") }
        if survey.mood == Survey.customMood { try checkCustom(survey.moodText, "moodText") }
        // 거부 흉내(화면 확인용): 글에 "거부" 가 있으면 해당 칸을 지목해 422.
        for (field, text) in [("styleText", survey.style == .custom ? survey.styleText : nil),
                              ("moodText", survey.mood == Survey.customMood ? survey.moodText : nil),
                              ("comment", survey.comment)] where text?.contains("거부") == true {
            throw ApiError(status: 422, code: "SAFETY_REJECTED", message: "이 내용으로는 만들 수 없어요.",
                           detail: ["reason": .string("franchise_ip"), "field": .string(field)])
        }
        var saved = survey
        if saved.style != .custom { saved.styleText = nil }
        if saved.mood != Survey.customMood { saved.moodText = nil }
        sessions[sessionId]!.survey = saved
        return saved
    }

    func startRound(sessionId: String, photoId: String, request: String?, idempotencyKey: String) async throws -> RoundStarted {
        guard let s = sessions[sessionId] else { throw notFound("세션을 찾을 수 없어요.") }
        if let prev = idempotent[idempotencyKey] { return prev }
        guard s.photos.contains(photoId) else { throw notFound("사진을 찾을 수 없어요.") }
        var shift = 0
        if let request {
            let c = RerollRequest.clean(request)
            if c.isEmpty || c.count > RerollRequest.maxLength {
                throw invalid("요청 글은 1~300자로 적어 주세요.", "request")
            }
            if c.contains("거부") {
                throw ApiError(status: 422, code: "SAFETY_REJECTED", message: "이 요청으로는 만들 수 없어요.",
                               detail: ["reason": .string("franchise_ip"), "field": .string("request")])
            }
            shift = c.count % 4 + 1   // 요청에 따라 다음 후보 색이 달라지는 흉내
        }
        guard s.survey != nil else {
            throw ApiError(status: 409, code: ApiError.invalidState, message: "먼저 설문을 저장해 주세요.", detail: nil)
        }
        if let active = s.rounds.first(where: { isActive($0) }) {
            throw ApiError(status: 409, code: ApiError.jobInProgress, message: "이미 캐릭터를 만드는 중이에요.", detail: ["jobId": .string(active)])
        }
        guard quota(sessionId).roundsLeft > 0 else {
            throw ApiError(status: 409, code: ApiError.quotaExceeded, message: "다시 뽑기 횟수를 모두 썼어요.", detail: ["kind": .string("round")])
        }
        counter += shift
        let id = nextId("rnd")
        let assets = (0..<3).map { _ in nextId("ast") }
        rounds[id] = FakeRound(sessionId: sessionId, photoId: photoId, start: now(), failAll: failAll, assetIds: assets)
        sessions[sessionId]!.rounds.append(id)
        let result = RoundStarted(roundId: id, status: .pending, quota: quota(sessionId))
        idempotent[idempotencyKey] = result
        return result
    }

    func round(roundId: String) async throws -> Round {
        guard let r = rounds[roundId] else { throw notFound("라운드를 찾을 수 없어요.") }
        let e = now().timeIntervalSince(r.start)
        let q = quota(r.sessionId)
        let last = delays.max() ?? 0
        if r.failAll {
            if e < last { return Round(roundId: roundId, sessionId: r.sessionId, photoId: r.photoId, status: .running, candidates: runningCandidates(r), error: nil, quota: q) }
            return Round(roundId: roundId, sessionId: r.sessionId, photoId: r.photoId, status: .failed, candidates: [],
                         error: JobError(code: "UPSTREAM_FAILED", message: "캐릭터를 만들지 못했어요. 횟수는 줄지 않았어요."), quota: q)
        }
        let cands = r.assetIds.enumerated().map { i, asset in
            e >= delays[i] ? Candidate(candidateId: "can_\(asset)", status: .succeeded, assetUrl: "/api/assets/\(asset).png")
                           : Candidate(candidateId: "can_\(asset)", status: .running, assetUrl: nil)
        }
        return Round(roundId: roundId, sessionId: r.sessionId, photoId: r.photoId,
                     status: e >= last ? .succeeded : .running, candidates: cands, error: nil, quota: q)
    }

    func select(sessionId: String, candidateId: String) async throws -> CharacterInfo {
        guard let s = sessions[sessionId] else { throw notFound("세션을 찾을 수 없어요.") }
        for rid in s.rounds {
            let round = try await self.round(roundId: rid)
            if let c = round.candidates.first(where: { $0.candidateId == candidateId }) {
                guard c.status == .succeeded, let url = c.assetUrl else { break }
                let id = s.characterId ?? nextId("chr")
                let info = CharacterInfo(
                    characterId: id, sessionId: sessionId, adoptedVersion: 1,
                    versions: [CharacterVersion(version: 1, assetUrl: url, baseVersion: nil, instruction: nil, createdAt: iso(now()))],
                    palette: Palette(primary: "#E8571E", accent: "#5E8C3A", background: "#FFF4E8", text: "#3A2A20"))
                characters[id] = info
                sessions[sessionId]!.characterId = id
                return info
            }
        }
        throw ApiError(status: 409, code: ApiError.invalidState, message: "아직 고를 수 없는 후보예요.", detail: nil)
    }

    func character(characterId: String) async throws -> CharacterInfo {
        guard let c = characters[characterId] else { throw notFound("캐릭터를 찾을 수 없어요.") }
        return c
    }

    /// 계약 2.13 검사 순서: 캐릭터 404 → 기준 버전 404 → 안전 422 → 진행 중 409 → 횟수 409.
    /// 문구에 "거부" 가 있으면 422, "작게" 가 있으면 배치 요청(`layoutOnly`: 이미지 없이 끝, 차감 없음).
    func startEdit(characterId: String, instruction: String, baseVersion: Int, idempotencyKey: String) async throws -> EditStarted {
        guard let c = characters[characterId] else { throw notFound("캐릭터를 찾을 수 없어요.") }
        if let prev = editKeys[idempotencyKey] { return prev }
        if instruction.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || instruction.count > 300 {
            throw invalid("수정 내용은 1~300자로 써 주세요.", "instruction")
        }
        guard let base = c.versions.first(where: { $0.version == baseVersion }) else { throw notFound("그 버전을 찾을 수 없어요.") }
        if instruction.contains("거부") {
            throw ApiError(status: 422, code: "SAFETY_REJECTED", message: "이 요청으로는 만들 수 없어요. 횟수는 줄지 않았어요.",
                           detail: ["reason": .string("franchise_ip")])
        }
        if let active = edits.first(where: { $0.value.characterId == characterId && isEditActive($0.value) }) {
            throw ApiError(status: 409, code: ApiError.jobInProgress, message: "이미 캐릭터를 고치는 중이에요.", detail: ["jobId": .string(active.key)])
        }
        let layoutOnly = instruction.contains("작게")
        if !layoutOnly, quota(c.sessionId).editsLeft == 0 {
            throw ApiError(status: 409, code: ApiError.quotaExceeded, message: "수정 횟수를 모두 썼어요.", detail: ["kind": .string("edit")])
        }
        _ = base
        let id = nextId("edt")
        let asset = nextId("ast")
        edits[id] = FakeEdit(characterId: characterId, sessionId: c.sessionId, start: now(), baseVersion: baseVersion,
                             instruction: instruction, layoutOnly: layoutOnly, resultVersion: nil, assetUrl: "/api/assets/\(asset).png")
        let result = EditStarted(editId: id, status: .pending, quota: quota(c.sessionId))
        editKeys[idempotencyKey] = result
        return result
    }

    func edit(editId: String) async throws -> EditJob {
        guard var e = edits[editId] else { throw notFound("수정 작업을 찾을 수 없어요.") }
        let done = !isEditActive(e)
        if done, !e.applied, !e.layoutOnly, var c = characters[e.characterId] {
            let v = (c.versions.map(\.version).max() ?? 0) + 1
            c.versions.append(CharacterVersion(version: v, assetUrl: e.assetUrl, baseVersion: e.baseVersion,
                                               instruction: e.instruction, createdAt: iso(now())))
            c.adoptedVersion = v   // 새 버전 자동 채택
            characters[e.characterId] = c
            e.resultVersion = v
            sessions[e.sessionId]?.editsUsed += 1
        }
        if done { e.applied = true; edits[editId] = e }
        return EditJob(editId: editId, characterId: e.characterId, status: done ? .succeeded : .running,
                       baseVersion: e.baseVersion, resultVersion: e.resultVersion, layoutOnly: e.layoutOnly,
                       error: nil, quota: quota(e.sessionId))
    }

    func setAdoptedVersion(characterId: String, version: Int) async throws -> CharacterInfo {
        guard var c = characters[characterId] else { throw notFound("캐릭터를 찾을 수 없어요.") }
        guard c.versions.contains(where: { $0.version == version }) else { throw notFound("그 버전을 찾을 수 없어요.") }
        c.adoptedVersion = version
        characters[characterId] = c
        return c
    }

    func session(sessionId: String) async throws -> SessionInfo {
        guard let s = sessions[sessionId] else { throw notFound("세션을 찾을 수 없어요.") }
        var refs: [RoundRef] = []
        for rid in s.rounds { refs.append(RoundRef(roundId: rid, status: try await round(roundId: rid).status)) }
        var active = s.rounds.first(where: { isActive($0) }).map { ActiveJob(kind: "round", id: $0) }
        if active == nil, let e = edits.first(where: { $0.value.sessionId == sessionId && isEditActive($0.value) }) {
            active = ActiveJob(kind: "edit", id: e.key)
        }
        return SessionInfo(sessionId: sessionId, createdAt: s.createdAt, photos: s.photos.map(PhotoRef.init),
                           survey: s.survey, rounds: refs, activeJob: active, characterId: s.characterId, quota: quota(sessionId))
    }

    func assetData(assetUrl: String) async throws -> Data {
        let digits = assetUrl.filter(\.isNumber)
        guard assetUrl.hasPrefix("/api/assets/"), let n = Int(digits) else { throw notFound("이미지를 찾을 수 없어요.") }
        return Self.drawCharacter(index: n)
    }

    // MARK: 내부

    private func nextId(_ prefix: String) -> String { counter += 1; return "\(prefix)_\(counter)" }
    private func iso(_ d: Date) -> String { ISO8601DateFormatter().string(from: d) }
    private func notFound(_ m: String) -> ApiError { ApiError(status: 404, code: ApiError.notFound, message: m, detail: nil) }
    private func invalid(_ m: String, _ field: String) -> ApiError {
        ApiError(status: 400, code: "INVALID_REQUEST", message: m, detail: ["field": .string(field)])
    }
    private func checkCustom(_ t: String?, _ field: String) throws {
        let c = Survey.clean(t)
        if c.isEmpty || c.count > Survey.customMax || (t ?? "").contains("\n") { throw invalid("글자 수를 확인해 주세요.", field) }
    }
    private func runningCandidates(_ r: FakeRound) -> [Candidate] {
        r.assetIds.map { Candidate(candidateId: "can_\($0)", status: .running, assetUrl: nil) }
    }

    private func isEditActive(_ e: FakeEdit) -> Bool { now().timeIntervalSince(e.start) < editDelay }

    /// 끝난 라운드 중 후보가 1장 이상 성공한 것만 차감(계약 1.2).
    private func isActive(_ roundId: String) -> Bool {
        guard let r = rounds[roundId] else { return false }
        return now().timeIntervalSince(r.start) < (delays.max() ?? 0)
    }
    private func quota(_ sessionId: String) -> Quota {
        let used = (sessions[sessionId]?.rounds ?? []).filter { id in
            guard let r = rounds[id] else { return false }
            return !r.failAll && !isActive(id)
        }.count
        let editsUsed = sessions[sessionId]?.editsUsed ?? 0
        return Quota(roundsUsed: used, roundsMax: roundsMax, roundsLeft: max(0, roundsMax - used),
                     editsUsed: editsUsed, editsMax: editsMax, editsLeft: max(0, editsMax - editsUsed))
    }

    /// 코드로 그린 투명 PNG(색만 다른 둥근 캐릭터).
    static func drawCharacter(index: Int) -> Data {
        let palette: [(UIColor, UIColor)] = [
            (UIColor(red: 0.91, green: 0.34, blue: 0.12, alpha: 1), UIColor(red: 0.37, green: 0.55, blue: 0.23, alpha: 1)),
            (UIColor(red: 0.36, green: 0.58, blue: 0.85, alpha: 1), UIColor(red: 0.98, green: 0.80, blue: 0.30, alpha: 1)),
            (UIColor(red: 0.86, green: 0.45, blue: 0.65, alpha: 1), UIColor(red: 0.45, green: 0.75, blue: 0.55, alpha: 1)),
            (UIColor(red: 0.55, green: 0.45, blue: 0.80, alpha: 1), UIColor(red: 0.98, green: 0.65, blue: 0.35, alpha: 1)),
        ]
        let (body, leaf) = palette[index % palette.count]
        let fmt = UIGraphicsImageRendererFormat(); fmt.opaque = false; fmt.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 512, height: 512), format: fmt).pngData { ctx in
            leaf.setFill()
            UIBezierPath(ovalIn: CGRect(x: 226, y: 36, width: 60, height: 90)).fill()
            body.setFill()
            UIBezierPath(roundedRect: CGRect(x: 76, y: 96, width: 360, height: 380), cornerRadius: 170).fill()
            UIColor.white.setFill()
            UIBezierPath(ovalIn: CGRect(x: 160, y: 230, width: 60, height: 70)).fill()
            UIBezierPath(ovalIn: CGRect(x: 292, y: 230, width: 60, height: 70)).fill()
            UIColor(white: 0.15, alpha: 1).setFill()
            UIBezierPath(ovalIn: CGRect(x: 180, y: 258, width: 24, height: 30)).fill()
            UIBezierPath(ovalIn: CGRect(x: 308, y: 258, width: 24, height: 30)).fill()
            let smile = UIBezierPath(arcCenter: CGPoint(x: 256, y: 330), radius: 40, startAngle: 0.15 * .pi, endAngle: 0.85 * .pi, clockwise: true)
            smile.lineWidth = 10; smile.lineCapStyle = .round
            UIColor(white: 0.15, alpha: 1).setStroke(); smile.stroke()
        }
    }
}
