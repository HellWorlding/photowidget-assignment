import Foundation
import Observation
import UIKit
import WidgetKit

/// 사진 → 설문 → 생성 대기 → 후보 → 선택 흐름의 상태. 횟수는 서버 `quota` 만 따른다.
@MainActor @Observable
final class FlowModel {
    enum Step { case restoring, entry, consent, photo, survey, waiting, candidates, selected, home }

    private(set) var step: Step = .entry
    private(set) var photoImage: UIImage?
    private(set) var round: Round?
    private(set) var images: [String: UIImage] = [:]   // candidateId → 선명한 결과
    private(set) var quota: Quota?
    private(set) var chosenImage: UIImage?
    private(set) var waitStart = Date()
    var survey = Survey(widgets: WidgetKind.allCases, style: .cute_3d, mood: "bright", comment: "")
    var selectedCandidateId: String?
    var message: String?
    var fieldErrors: [String: String] = [:]   // styleText / moodText / comment → 서버 메시지
    var busy = false
    private(set) var surveyHint: String?    // "사진을 보고 골라 봤어요: …" (analysis 가 있을 때만)
    private(set) var photoNotice: String?   // 사람 사진·안전 거절: 사진 단계에 서버 메시지를 보여 준다
    var crop = PhotoCrop()                   // 사진 단계의 위치·확대 조정(사진을 새로 고르면 처음으로)
    private(set) var home: HomeModel?
    // 다시 뽑기 요청 입력창(시트)
    var showReroll = false
    var rerollText = ""
    private(set) var rerollError: String?

    private let api: CharacterApi
    private let defaults: UserDefaults
    private let store: SharedStore?
    private let reloadWidgets: () -> Void
    private var sessionId: String?
    private var characterId: String?
    private var photoId: String?
    private var photoData: Data?
    private var rerollWithNewPhoto = false
    private var lastRequest: String?   // 직전 라운드의 요청 글(실패 뒤 "다시 시도" 에 그대로 쓴다)
    private var pollTask: Task<Void, Never>?
    private static let sessionKey = "flow.sessionId"
    private static let homeCharacterKey = "home.characterId"   // 위젯 저장소에 올라간 캐릭터

    init(api: CharacterApi, defaults: UserDefaults = .standard, store: SharedStore? = SharedStore(),
         reloadWidgets: @escaping () -> Void = { WidgetCenter.shared.reloadAllTimelines() }) {
        self.api = api
        self.defaults = defaults
        self.store = store
        self.reloadWidgets = reloadWidgets
        self.sessionId = defaults.string(forKey: Self.sessionKey)
    }

    var isFakeApi: Bool { api is FakeApi }
    var roundsLeft: Int { quota?.roundsLeft ?? 0 }
    var canSendReroll: Bool { RerollRequest.canSend(rerollText, roundsLeft: roundsLeft, busy: busy) }
    var hasPhoto: Bool { photoImage != nil || photoId != nil }

    // MARK: 화면 이동

    func goConsent() { message = nil; step = .consent }
    func agree() { message = nil; step = .photo }

    func setPhoto(data: Data) {
        photoData = data
        photoImage = UIImage(data: data)
        crop = PhotoCrop()
        message = nil
        photoNotice = nil
    }

    func backToPhoto(forReroll: Bool) {
        rerollWithNewPhoto = forReroll
        message = nil
        step = .photo
    }

    /// "다시 뽑기": 요청 입력창을 연다(같은 사진). 보내기 전에는 아무것도 부르지 않는다.
    func openReroll() { rerollText = ""; rerollError = nil; message = nil; showReroll = true }
    func addRerollChip(_ chip: String) { rerollText = RerollRequest.appending(chip, to: rerollText); rerollError = nil }
    func editRerollText(_ t: String) { rerollText = RerollRequest.limited(t); rerollError = nil }

    /// "이 요청으로 다시 뽑기". 거부(422 request)·502·429·409 는 입력창 안에 한 줄로 보이고 글은 남는다.
    func submitReroll() async {
        guard canSendReroll else { return }
        let request = RerollRequest.clean(rerollText)
        await run {
            do {
                self.rerollError = nil
                try await self.beginRound(request: request)
                self.showReroll = false
                self.rerollText = ""
            } catch let e as ApiError {
                self.rerollError = e.message
            }
        }
    }

    func backToSurvey() { stopPolling(); message = nil; step = .survey }

    // MARK: 동작

    /// 앱을 다시 열었을 때: 세션 조회 한 번으로 제자리를 찾는다.
    func restore() async {
        guard let id = sessionId else {
            if hasStoredCharacter { openHome() } else { step = .entry }
            return
        }
        step = .restoring
        do {
            let s = try await api.session(sessionId: id)
            quota = s.quota
            photoId = s.photos.last?.photoId
            if let sv = s.survey { survey = sv }
            if let job = s.activeJob, job.kind == "round" {
                waitStart = Date(); step = .waiting; startPolling(roundId: job.id); return
            }
            characterId = s.characterId
            // 이미 위젯에 올린 캐릭터를 그대로 쓰는 세션이면 곧바로 Home.
            if let cid = s.characterId, cid == defaults.string(forKey: Self.homeCharacterKey), hasStoredCharacter {
                openHome(); return
            }
            if let cid = s.characterId {
                let c = try await api.character(characterId: cid)
                if let url = c.adoptedAssetUrl, let d = try? await api.assetData(assetUrl: url) { chosenImage = UIImage(data: d) }
                step = .selected; return
            }
            if let last = s.rounds.last(where: { $0.status == .succeeded }) {
                let r = try await api.round(roundId: last.roundId)
                await loadImages(r)
                round = r; quota = r.quota; step = .candidates; return
            }
            step = (s.survey != nil && photoId != nil) ? .survey : .entry
        } catch let e as ApiError where e.code == ApiError.notFound {
            forgetSession(); step = .entry
        } catch {
            message = errorText(error); step = .entry
        }
    }

    /// 사진 올리기 → (다시 뽑기 중이면 바로 라운드, 아니면 설문)
    /// cropSide: 사진 단계 정사각형 틀의 한 변(포인트). 주면 틀에 보이는 영역만 잘라 올린다.
    func submitPhoto(cropSide: CGFloat? = nil) async {
        guard let original = photoData else { return }
        var cut: Data?
        if let side = cropSide, side > 0, let img = photoImage {
            cut = PhotoCrop.render(img, rect: crop.cropRect(imageSize: img.size, side: side))
        }
        let data = cut ?? original
        let shown = cut.flatMap(UIImage.init(data:)) ?? photoImage
        await run {
            let sid = try await self.ensureSession()
            let up: PhotoUploaded
            do {
                up = try await self.api.uploadPhoto(sessionId: sid, data: data, filename: "photo.jpg", mimeType: "image/jpeg")
            } catch {
                guard let notice = PhotoRejection.notice(for: error) else { throw error }
                self.photoNotice = notice          // 이 사진은 못 쓴다: 지우고 다른 사진을 고르게 한다
                self.photoData = nil; self.photoImage = nil
                return
            }
            self.photoNotice = nil
            self.photoId = up.photoId
            self.photoData = nil
            self.photoImage = shown          // 대기 화면 배경도 잘라 올린 사진으로
            if self.rerollWithNewPhoto {
                // 새 사진을 올렸으면 요청 입력창을 거친다(요청은 다시 뽑기에 필수).
                self.rerollWithNewPhoto = false
                self.openReroll()
                self.step = .candidates
            } else {
                if let r = SurveyHint.apply(up.analysis, to: self.survey) {
                    self.survey = r.survey; self.surveyHint = r.note
                } else { self.surveyHint = nil }
                self.step = .survey
            }
        }
    }

    func submitSurvey() async {
        await run {
            let sid = try await self.ensureSession()
            self.fieldErrors = [:]
            let saved = try await self.api.saveSurvey(sessionId: sid, survey: self.survey.forUpload)
            // 적던 글은 칩을 바꿔도 남겨 둔다.
            self.survey.styleText = self.survey.styleText ?? saved.styleText
            self.survey.moodText = self.survey.moodText ?? saved.moodText
            try await self.beginRound()
        }
    }

    /// 생성 실패 뒤 "다시 시도": 직전과 같은 요청으로 다시 건다.
    func rerollSamePhoto() async { await run { try await self.beginRound(request: self.lastRequest) } }

    func chooseSelected() async {
        guard let sid = sessionId, let cid = selectedCandidateId else { return }
        await run {
            let info = try await self.api.select(sessionId: sid, candidateId: cid)
            self.characterId = info.characterId
            self.chosenImage = self.images[cid]
            self.step = .selected
        }
    }

    /// 위젯 세트로: 채택한 캐릭터와 팔레트를 받아 공유 저장소에 쓰고 위젯을 갱신한다.
    func goHome() async {
        guard let cid = characterId else { return }
        await run {
            guard let store = self.store else {
                self.message = "위젯과 데이터를 나누는 저장소를 열지 못했어요."
                return
            }
            let info = try await self.api.character(characterId: cid)
            guard let url = info.adoptedAssetUrl else { throw ApiError(status: 404, code: ApiError.notFound, message: "캐릭터 이미지를 찾을 수 없어요.", detail: nil) }
            let png = try await self.api.assetData(assetUrl: url)
            try HomeLogic.store(character: png, palette: info.palette, in: store)
            self.defaults.set(cid, forKey: Self.homeCharacterKey)
            self.reloadWidgets()
            self.openHome()
        }
    }

    /// 저장소에 캐릭터가 있으면 Home 에서 다시 시작할 수 있다.
    var hasStoredCharacter: Bool { store?.readCharacter() != nil && store?.readData() != nil }
    func returnHome() { if hasStoredCharacter { openHome() } }

    private func openHome() {
        message = nil
        home = HomeModel(store: store, reload: reloadWidgets)
        step = .home
    }

    func restart() {
        stopPolling()
        forgetSession()
        photoImage = nil; photoData = nil; photoId = nil; round = nil; images = [:]
        quota = nil; chosenImage = nil; selectedCandidateId = nil; message = nil
        surveyHint = nil; photoNotice = nil
        step = .entry
    }

    // MARK: 내부

    private func run(_ work: @escaping () async throws -> Void) async {
        guard !busy else { return }
        busy = true; message = nil
        defer { busy = false }
        do { try await work() }
        catch {
            if let e = error as? ApiError, e.code == "SAFETY_REJECTED",
               let f = e.detailString("field"), ["styleText", "moodText", "comment", "request"].contains(f) {
                fieldErrors[f] = e.message   // 칸 아래에만 보여 준다. 설문 화면에 머문다.
            } else {
                message = errorText(error)
            }
        }
    }

    private func errorText(_ e: Error) -> String {
        (e as? ApiError)?.message ?? "문제가 생겼어요. 잠시 뒤 다시 시도해 주세요."
    }

    private func ensureSession() async throws -> String {
        if let id = sessionId { return id }
        let s = try await api.createSession()
        sessionId = s.sessionId
        quota = s.quota
        defaults.set(s.sessionId, forKey: Self.sessionKey)
        return s.sessionId
    }

    private func forgetSession() {
        sessionId = nil
        defaults.removeObject(forKey: Self.sessionKey)
    }

    private func beginRound(request: String? = nil) async throws {
        guard let sid = sessionId, let pid = photoId else { return }
        let started = try await api.startRound(sessionId: sid, photoId: pid, request: request, idempotencyKey: UUID().uuidString)
        lastRequest = request
        quota = started.quota
        round = nil; images = [:]; selectedCandidateId = nil
        waitStart = Date()
        step = .waiting
        startPolling(roundId: started.roundId)
    }

    private func stopPolling() { pollTask?.cancel(); pollTask = nil }

    private func startPolling(roundId: String) {
        stopPolling()
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                do {
                    let r = try await self.api.round(roundId: roundId)
                    if Task.isCancelled { return }
                    await self.loadImages(r)
                    self.round = r
                    self.quota = r.quota
                    if !r.status.isActive {
                        await self.finish(r)
                        return
                    }
                } catch {
                    if Task.isCancelled { return }
                    self.message = self.errorText(error)
                }
                try? await Task.sleep(nanoseconds: 2_000_000_000)
            }
        }
    }

    private func finish(_ r: Round) async {
        if r.status == .succeeded {
            try? await Task.sleep(nanoseconds: 1_200_000_000)   // 마지막 카드가 선명해지는 모습을 잠깐 보여 준다
            if Task.isCancelled { return }
            message = nil
            step = .candidates
        } else {
            message = r.error?.message ?? "캐릭터를 만들지 못했어요."
        }
    }

    private func loadImages(_ r: Round) async {
        for c in r.candidates where c.status == .succeeded && images[c.candidateId] == nil {
            if let url = c.assetUrl, let d = try? await api.assetData(assetUrl: url), let img = UIImage(data: d) {
                images[c.candidateId] = img
            }
        }
    }

    // MARK: 데모(스크린샷용)

    /// `-demoScreen <이름>` 으로 한 화면을 바로 띄운다. 가짜 클라이언트에서만 쓴다.
    func runDemo(_ name: String) async {
        let sample = SamplePhoto.jpegData()
        switch name {
        case "entry": step = .entry
        case "consent": step = .consent
        case "photo": setPhoto(data: sample); step = .photo
        case "survey": setPhoto(data: sample); survey.comment = ""; step = .survey
        case "survey-auto", "photo-person":
            setPhoto(data: sample)
            step = .photo
            await submitPhoto()   // 가짜 서버가 analysis 를 주거나 사람 사진으로 거절한다
        case "survey-custom":
            setPhoto(data: sample); step = .survey
            survey.style = .custom; survey.styleText = "크레파스 낙서"
        case "survey-rejected":
            setPhoto(data: sample); step = .survey
            survey.style = .custom; survey.styleText = "거부될 만화 캐릭터"
            await submitSurvey()
        case "reroll", "reroll-error":
            setPhoto(data: sample)
            await submitPhoto2(sample)
            await waitFor(.candidates)
            openReroll()
            if name == "reroll-error" {
                rerollText = "거부될 요청"
                await submitReroll()
            }
        case "waiting", "candidates", "exhausted", "selected", "home", "home-edit", "home-adjust", "home-guide", "home-dday":
            setPhoto(data: sample)
            await submitPhoto2(sample)
            if name == "waiting" { return }
            await waitFor(.candidates)
            if name == "exhausted" {
                for _ in 0..<4 {
                    rerollText = "더 귀엽게"
                    await submitReroll()
                    await waitFor(.waiting); await waitFor(.candidates)
                }
            }
            if name == "selected" || name.hasPrefix("home"), let first = round?.candidates.first(where: { $0.status == .succeeded }) {
                selectedCandidateId = first.candidateId
                await chooseSelected()
            }
            if name.hasPrefix("home") {
                await goHome()
                if name == "home-edit" { home?.demoEdit() }
                if name == "home-adjust" { home?.demoAdjust() }
                if name == "home-dday" { home?.demoDDay() }
                if name == "home-guide" { home?.showGuide = true }
            }
        default: step = .entry
        }
    }

    private func submitPhoto2(_ data: Data) async {
        await submitPhoto()
        await submitSurvey()
    }

    private func waitFor(_ s: Step) async {
        for _ in 0..<200 where step != s { try? await Task.sleep(nanoseconds: 100_000_000) }
    }
}
