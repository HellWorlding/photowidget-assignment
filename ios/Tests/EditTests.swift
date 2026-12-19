import XCTest

final class EditDecodingTests: XCTestCase {
    private func decode<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        try JSONDecoder().decode(T.self, from: Data(json.utf8))
    }
    private let q = #"{"roundsUsed": 1, "roundsMax": 2, "roundsLeft": 1, "editsUsed": 1, "editsMax": 5, "editsLeft": 4}"#

    func testStarted() throws {
        let s = try decode(EditStarted.self, #"{"editId": "edt_01", "status": "PENDING", "quota": \#(q)}"#)
        XCTAssertEqual(s.editId, "edt_01"); XCTAssertEqual(s.status, .pending); XCTAssertEqual(s.quota.editsLeft, 4)
    }
    func testSucceeded() throws {
        let j = try decode(EditJob.self, """
        {"editId": "edt_01", "characterId": "chr_01", "status": "SUCCEEDED", "baseVersion": 1, "resultVersion": 2,
         "layoutOnly": false, "error": null, "quota": \(q)}
        """)
        XCTAssertEqual(j.resultVersion, 2); XCTAssertFalse(j.layoutOnly); XCTAssertNil(j.error)
    }
    func testFailed() throws {
        let j = try decode(EditJob.self, """
        {"editId": "edt_01", "characterId": "chr_01", "status": "FAILED", "baseVersion": 1, "resultVersion": null, "layoutOnly": false,
         "error": {"code": "UPSTREAM_FAILED", "message": "수정하지 못했어요. 횟수는 줄지 않았어요."}, "quota": \(q)}
        """)
        XCTAssertEqual(j.status, .failed); XCTAssertNil(j.resultVersion)
        XCTAssertEqual(j.error?.message, "수정하지 못했어요. 횟수는 줄지 않았어요.")
    }
    func testLayoutOnly() throws {
        let j = try decode(EditJob.self, """
        {"editId": "edt_02", "characterId": "chr_01", "status": "SUCCEEDED", "baseVersion": 2, "resultVersion": null,
         "layoutOnly": true, "error": null, "quota": \(q)}
        """)
        XCTAssertTrue(j.layoutOnly); XCTAssertNil(j.resultVersion)
    }
    func testSafetyRejectedError() {
        let body = Data(#"{"error": {"code": "SAFETY_REJECTED", "message": "이 요청으로는 만들 수 없어요. 횟수는 줄지 않았어요.", "detail": {"reason": "franchise_ip"}}}"#.utf8)
        let e = ApiError.from(status: 422, body: body)
        XCTAssertEqual(e.code, "SAFETY_REJECTED"); XCTAssertEqual(e.detailString("reason"), "franchise_ip")
    }
}

final class FakeEditTests: XCTestCase {
    /// 세션 → 캐릭터(v1) 까지 만든다. 수정은 0.05초 만에 끝난다.
    private func makeCharacter(editDelay: TimeInterval = 0.05) async throws -> (FakeApi, String) {
        let api = FakeApi(delays: [0.01, 0.01, 0.01], editDelay: editDelay)
        let s = try await api.createSession()
        let p = try await api.uploadPhoto(sessionId: s.sessionId, data: Data([1]), filename: "a.jpg", mimeType: "image/jpeg")
        _ = try await api.saveSurvey(sessionId: s.sessionId, survey: Survey(widgets: [.todo], style: .cute_3d, mood: "bright", comment: ""))
        let r = try await api.startRound(sessionId: s.sessionId, photoId: p.photoId, request: nil, idempotencyKey: "k-round")
        try await Task.sleep(nanoseconds: 100_000_000)
        let round = try await api.round(roundId: r.roundId)
        let c = try await api.select(sessionId: s.sessionId, candidateId: round.candidates[0].candidateId)
        return (api, c.characterId)
    }
    private func runEdit(_ api: FakeApi, _ cid: String, _ text: String, base: Int) async throws -> EditJob {
        let st = try await api.startEdit(characterId: cid, instruction: text, baseVersion: base, idempotencyKey: UUID().uuidString)
        try await Task.sleep(nanoseconds: 120_000_000)
        return try await api.edit(editId: st.editId)
    }

    func testEditAddsAdoptedVersionAndDeducts() async throws {
        let (api, cid) = try await makeCharacter()
        let j = try await runEdit(api, cid, "리본 달기", base: 1)
        XCTAssertEqual(j.status, .succeeded); XCTAssertEqual(j.resultVersion, 2)
        XCTAssertEqual(j.quota.editsUsed, 1); XCTAssertEqual(j.quota.editsLeft, 4)
        let c = try await api.character(characterId: cid)
        XCTAssertEqual(c.adoptedVersion, 2); XCTAssertEqual(c.versions.count, 2)
        XCTAssertNotEqual(c.versions[0].assetUrl, c.versions[1].assetUrl)
    }

    func testFiveEditLimitThen409() async throws {
        let (api, cid) = try await makeCharacter()
        for i in 0..<5 { _ = try await runEdit(api, cid, "수정 \(i)", base: 1 + i) }
        do {
            _ = try await api.startEdit(characterId: cid, instruction: "하나 더", baseVersion: 6, idempotencyKey: "x")
            XCTFail("상한 뒤에는 거절해야 한다")
        } catch let e as ApiError {
            XCTAssertEqual(e.status, 409); XCTAssertEqual(e.code, ApiError.quotaExceeded); XCTAssertEqual(e.detailString("kind"), "edit")
        }
    }

    func testRejectedDoesNotDeduct() async throws {
        let (api, cid) = try await makeCharacter()
        do {
            _ = try await api.startEdit(characterId: cid, instruction: "거부될 요청", baseVersion: 1, idempotencyKey: "r")
            XCTFail()
        } catch let e as ApiError { XCTAssertEqual(e.status, 422); XCTAssertEqual(e.code, "SAFETY_REJECTED") }
        let s = try await api.session(sessionId: try await api.character(characterId: cid).sessionId)
        XCTAssertEqual(s.quota.editsLeft, 5)
    }

    func testLayoutOnlyMakesNoImageAndNoDeduction() async throws {
        let (api, cid) = try await makeCharacter()
        let j = try await runEdit(api, cid, "조금 작게", base: 1)
        XCTAssertTrue(j.layoutOnly); XCTAssertNil(j.resultVersion); XCTAssertEqual(j.quota.editsLeft, 5)
        let c = try await api.character(characterId: cid)
        XCTAssertEqual(c.versions.count, 1)
    }

    func testJobInProgressAndIdempotency() async throws {
        let (api, cid) = try await makeCharacter(editDelay: 5)
        let a = try await api.startEdit(characterId: cid, instruction: "리본", baseVersion: 1, idempotencyKey: "same")
        let b = try await api.startEdit(characterId: cid, instruction: "리본", baseVersion: 1, idempotencyKey: "same")
        XCTAssertEqual(a.editId, b.editId)
        do { _ = try await api.startEdit(characterId: cid, instruction: "모자", baseVersion: 1, idempotencyKey: "other"); XCTFail() }
        catch let e as ApiError { XCTAssertEqual(e.code, ApiError.jobInProgress) }
    }

    func testSetAdoptedVersionAndMissing() async throws {
        let (api, cid) = try await makeCharacter()
        _ = try await runEdit(api, cid, "리본", base: 1)
        let back = try await api.setAdoptedVersion(characterId: cid, version: 1)
        XCTAssertEqual(back.adoptedVersion, 1)
        do { _ = try await api.setAdoptedVersion(characterId: cid, version: 9); XCTFail() }
        catch let e as ApiError { XCTAssertEqual(e.status, 404) }
    }
}

@MainActor
final class EditModelTests: XCTestCase {
    private func tempStore() -> SharedStore {
        let d = FileManager.default.temporaryDirectory.appendingPathComponent("edit-test-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return SharedStore(directory: d)
    }
    private func makeModel(api: FakeApi, store: SharedStore, reloads: Box) async throws -> EditModel {
        let s = try await api.createSession()
        let p = try await api.uploadPhoto(sessionId: s.sessionId, data: Data([1]), filename: "a.jpg", mimeType: "image/jpeg")
        _ = try await api.saveSurvey(sessionId: s.sessionId, survey: Survey(widgets: [.todo], style: .cute_3d, mood: "bright", comment: ""))
        let r = try await api.startRound(sessionId: s.sessionId, photoId: p.photoId, request: nil, idempotencyKey: "k")
        try await Task.sleep(nanoseconds: 100_000_000)
        let round = try await api.round(roundId: r.roundId)
        let c = try await api.select(sessionId: s.sessionId, candidateId: round.candidates[0].candidateId)
        let m = EditModel(api: api, characterId: c.characterId, store: store, pollInterval: 0.05, reload: { reloads.n += 1 })
        await m.load()
        return m
    }
    final class Box { var n = 0 }

    func testRevertReplacesStoredPNG() async throws {
        let store = tempStore(), box = Box()
        let m = try await makeModel(api: FakeApi(delays: [0.01, 0.01, 0.01], editDelay: 0.05), store: store, reloads: box)
        m.instruction = "리본 달기"
        await m.submit()
        for _ in 0..<60 where m.running { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertEqual(m.adopted, 2)
        XCTAssertEqual(store.readCharacter(), m.pngs[2])      // 새 버전 자동 채택
        XCTAssertEqual(m.instruction, "")
        XCTAssertEqual(m.quota?.editsLeft, 4)

        await m.adopt(1)
        XCTAssertEqual(m.adopted, 1)
        XCTAssertEqual(store.readCharacter(), m.pngs[1])
        XCTAssertNotEqual(m.pngs[1], m.pngs[2])
        XCTAssertEqual(box.n, 2)                              // 위젯 갱신: 자동 채택 1 + 되돌리기 1
    }

    func testRejectedKeepsInputAndShowsServerMessage() async throws {
        let store = tempStore()
        let m = try await makeModel(api: FakeApi(delays: [0.01, 0.01, 0.01], editDelay: 0.05), store: store, reloads: Box())
        m.instruction = "거부될 요청"
        await m.submit()
        XCTAssertEqual(m.message, "이 요청으로는 만들 수 없어요. 횟수는 줄지 않았어요.")
        XCTAssertEqual(m.instruction, "거부될 요청")
        XCTAssertFalse(m.running)
        XCTAssertNil(store.readCharacter())
    }

    func testLayoutOnlyShowsNotice() async throws {
        let m = try await makeModel(api: FakeApi(delays: [0.01, 0.01, 0.01], editDelay: 0.05), store: tempStore(), reloads: Box())
        m.instruction = "조금 작게"
        await m.submit()
        for _ in 0..<60 where m.running { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertEqual(m.notice, EditModel.layoutNotice)
        XCTAssertEqual(m.adopted, 1); XCTAssertEqual(m.quota?.editsLeft, 5)
    }

    func testChipsAndLengthLimit() async throws {
        let m = try await makeModel(api: FakeApi(delays: [0.01, 0.01, 0.01]), store: tempStore(), reloads: Box())
        m.addChip("리본 달기"); m.addChip("웃는 얼굴로")
        XCTAssertEqual(m.instruction, "리본 달기, 웃는 얼굴로")
        m.instruction = String(repeating: "가", count: 400); m.limitLength()
        XCTAssertEqual(m.instruction.count, 300)
    }
}
