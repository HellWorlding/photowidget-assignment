import XCTest

// 테스트 타깃은 Tests·Shared 만 컴파일한다. App/Api 는 Tests/Api 심볼릭 링크로 함께 컴파일한다.

final class ApiDecodingTests: XCTestCase {
    private func decode<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        try JSONDecoder().decode(T.self, from: Data(json.utf8))
    }
    private let q0 = #"{"roundsUsed": 0, "roundsMax": 2, "roundsLeft": 2, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}"#

    func testSession() throws {
        let s = try decode(SessionInfo.self, """
        {"sessionId": "ses_01", "createdAt": "2026-12-19T13:41:00Z",
         "photos": [{"photoId": "pho_01"}],
         "survey": {"widgets": ["todo", "dday", "calendar"], "style": "cute_3d", "mood": "bright", "comment": ""},
         "rounds": [{"roundId": "rnd_01", "status": "SUCCEEDED"}],
         "activeJob": {"kind": "round", "id": "rnd_02"}, "characterId": null,
         "quota": {"roundsUsed": 1, "roundsMax": 2, "roundsLeft": 1, "editsUsed": 1, "editsMax": 5, "editsLeft": 4}}
        """)
        XCTAssertEqual(s.survey?.style, .cute_3d)
        XCTAssertEqual(s.activeJob?.id, "rnd_02")
        XCTAssertNil(s.characterId)
        XCTAssertEqual(s.quota.roundsLeft, 1)
    }

    func testRoundRunning() throws {
        let r = try decode(Round.self, """
        {"roundId": "rnd_01", "sessionId": "ses_01", "photoId": "pho_01", "status": "RUNNING",
         "candidates": [{"candidateId": "can_01", "status": "SUCCEEDED", "assetUrl": "/api/assets/ast_01.png"},
                        {"candidateId": "can_02", "status": "RUNNING", "assetUrl": null}],
         "error": null, "quota": \(q0)}
        """)
        XCTAssertTrue(r.status.isActive)
        XCTAssertEqual(r.candidates[0].assetUrl, "/api/assets/ast_01.png")
        XCTAssertNil(r.candidates[1].assetUrl)
    }

    func testRoundSucceededWithFailedCandidate() throws {
        let r = try decode(Round.self, """
        {"roundId": "rnd_01", "sessionId": "ses_01", "photoId": "pho_01", "status": "SUCCEEDED",
         "candidates": [{"candidateId": "can_03", "status": "FAILED", "assetUrl": null}],
         "error": null, "quota": {"roundsUsed": 1, "roundsMax": 2, "roundsLeft": 1, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}}
        """)
        XCTAssertEqual(r.status, .succeeded)
        XCTAssertEqual(r.candidates[0].status, .failed)
    }

    func testRoundAllFailed() throws {
        let r = try decode(Round.self, """
        {"roundId": "rnd_01", "sessionId": "ses_01", "photoId": "pho_01", "status": "FAILED", "candidates": [],
         "error": {"code": "UPSTREAM_FAILED", "message": "캐릭터를 만들지 못했어요. 횟수는 줄지 않았어요."}, "quota": \(q0)}
        """)
        XCTAssertEqual(r.status, .failed)
        XCTAssertEqual(r.error?.message, "캐릭터를 만들지 못했어요. 횟수는 줄지 않았어요.")
        XCTAssertEqual(r.quota.roundsUsed, 0)
    }

    func testUnknownStatusDoesNotThrow() throws {
        let r = try decode(RoundStarted.self, #"{"roundId": "r", "status": "SOMETHING_NEW", "quota": \#(q0)}"#)
        XCTAssertEqual(r.status, .unknown)
    }

    func testErrorBody409() {
        let body = #"{"error": {"code": "QUOTA_EXCEEDED", "message": "다시 뽑기 횟수를 모두 썼어요.", "detail": {"kind": "round"}}}"#
        let e = ApiError.from(status: 409, body: Data(body.utf8))
        XCTAssertEqual(e.status, 409)
        XCTAssertEqual(e.code, ApiError.quotaExceeded)
        XCTAssertEqual(e.message, "다시 뽑기 횟수를 모두 썼어요.")
        XCTAssertEqual(e.detailString("kind"), "round")
    }

    func testErrorBodyWithoutDetailAndWithNumberDetail() {
        let e1 = ApiError.from(status: 404, body: Data(#"{"error": {"code": "NOT_FOUND", "message": "세션을 찾을 수 없어요."}}"#.utf8))
        XCTAssertNil(e1.detail)
        let e2 = ApiError.from(status: 413, body: Data(#"{"error": {"code": "FILE_TOO_LARGE", "message": "m", "detail": {"maxBytes": 10485760}}}"#.utf8))
        XCTAssertEqual(e2.detail?["maxBytes"], .number(10485760))
    }

    func testErrorBodyNotContractShape() {
        let e = ApiError.from(status: 502, body: Data("<html>bad gateway</html>".utf8))
        XCTAssertEqual(e.status, 502)
        XCTAssertFalse(e.message.isEmpty)
    }
}

final class CustomSurveyTests: XCTestCase {
    func testEncodesCustomKeys() throws {
        let s = Survey(widgets: [.todo], style: .custom, styleText: " 크레파스 낙서 ", mood: "custom", moodText: "비 오는 오후", comment: "").forUpload
        let o = try JSONSerialization.jsonObject(with: JSONEncoder().encode(s)) as! [String: Any]
        XCTAssertEqual(o["style"] as? String, "custom")
        XCTAssertEqual(o["styleText"] as? String, "크레파스 낙서")
        XCTAssertEqual(o["mood"] as? String, "custom")
        XCTAssertEqual(o["moodText"] as? String, "비 오는 오후")
    }

    func testFixedChipOmitsText() throws {
        let s = Survey(widgets: [.todo], style: .pixel, styleText: "남은 글", mood: "calm", moodText: "남은 글", comment: "").forUpload
        let o = try JSONSerialization.jsonObject(with: JSONEncoder().encode(s)) as! [String: Any]
        XCTAssertNil(o["styleText"]); XCTAssertNil(o["moodText"])
    }

    func testEmptyCustomNotReady() {
        XCTAssertFalse(Survey(widgets: [.todo], style: .custom, styleText: "  ", mood: "bright", comment: "").customTextsReady)
        XCTAssertTrue(Survey(widgets: [.todo], style: .custom, styleText: "a", mood: "bright", comment: "").customTextsReady)
    }

    func testDecodesNullText() throws {
        let s = try JSONDecoder().decode(Survey.self, from: Data(#"{"widgets": ["todo"], "style": "cute_3d", "styleText": null, "mood": "bright", "moodText": null, "comment": ""}"#.utf8))
        XCTAssertNil(s.styleText); XCTAssertNil(s.moodText)
    }

    func testRejectedDetailField() {
        let body = #"{"error": {"code": "SAFETY_REJECTED", "message": "이 내용으로는 만들 수 없어요.", "detail": {"reason": "franchise_ip", "field": "styleText"}}}"#
        let e = ApiError.from(status: 422, body: Data(body.utf8))
        XCTAssertEqual(e.code, "SAFETY_REJECTED")
        XCTAssertEqual(e.detailString("field"), "styleText")
    }

    func testFakeRoundTripAndRejection() async throws {
        let api = FakeApi(delays: [0, 0, 0])
        let sid = try await api.createSession().sessionId
        let ok = Survey(widgets: [.todo], style: .custom, styleText: "크레파스 낙서", mood: "custom", moodText: "비 오는 오후", comment: "")
        _ = try await api.saveSurvey(sessionId: sid, survey: ok)
        let back = try await api.session(sessionId: sid).survey
        XCTAssertEqual(back?.styleText, "크레파스 낙서")
        XCTAssertEqual(back?.moodText, "비 오는 오후")
        var bad = ok; bad.moodText = "거부할 글"
        do { _ = try await api.saveSurvey(sessionId: sid, survey: bad); XCTFail() }
        catch let e as ApiError {
            XCTAssertEqual(e.status, 422); XCTAssertEqual(e.detailString("field"), "moodText")
        }
        // 저장된 값은 거부된 요청으로 바뀌지 않는다.
        let still = try await api.session(sessionId: sid).survey
        XCTAssertEqual(still?.moodText, "비 오는 오후")
    }
}

final class FakeApiTests: XCTestCase {
    /// 라운드 하나를 끝까지(시계를 0 지연으로) 돌린 뒤 세션 id·사진 id 를 돌려준다.
    private func ready(_ api: FakeApi) async throws -> (String, String) {
        let s = try await api.createSession().sessionId
        let p = try await api.uploadPhoto(sessionId: s, data: Data([1, 2, 3]), filename: "a.jpg", mimeType: "image/jpeg").photoId
        _ = try await api.saveSurvey(sessionId: s, survey: Survey(widgets: [.todo], style: .pixel, mood: "calm", comment: ""))
        return (s, p)
    }

    func testSixthRoundIs409() async throws {
        let api = FakeApi(delays: [0, 0, 0])
        let (s, p) = try await ready(api)
        let r1 = try await api.startRound(sessionId: s, photoId: p, request: nil, idempotencyKey: "k1")
        for i in 2...5 { _ = try await api.startRound(sessionId: s, photoId: p, request: "더 귀엽게", idempotencyKey: "k\(i)") }
        do {
            _ = try await api.startRound(sessionId: s, photoId: p, request: "더 귀엽게", idempotencyKey: "k6")
            XCTFail("여섯 번째 라운드는 거부돼야 한다")
        } catch let e as ApiError {
            XCTAssertEqual(e.status, 409)
            XCTAssertEqual(e.code, ApiError.quotaExceeded)
            XCTAssertEqual(e.detailString("kind"), "round")
        }
        let done = try await api.round(roundId: r1.roundId)
        XCTAssertEqual(done.status, .succeeded)
        XCTAssertEqual(done.quota.roundsMax, 5)
        XCTAssertEqual(done.quota.roundsLeft, 0)
    }

    func testFailureDoesNotCharge() async throws {
        let api = FakeApi(delays: [0, 0, 0])
        await api.setFailAll(true)
        let (s, p) = try await ready(api)
        let r = try await api.startRound(sessionId: s, photoId: p, request: nil, idempotencyKey: "k1")
        let got = try await api.round(roundId: r.roundId)
        XCTAssertEqual(got.status, .failed)
        XCTAssertNotNil(got.error)
        XCTAssertEqual(got.quota.roundsLeft, 5)
        let info = try await api.session(sessionId: s)
        XCTAssertEqual(info.quota.roundsUsed, 0)
    }

    func testIdempotencyKeyReturnsSameRound() async throws {
        let api = FakeApi(delays: [0, 0, 0])
        let (s, p) = try await ready(api)
        let a = try await api.startRound(sessionId: s, photoId: p, request: nil, idempotencyKey: "same")
        let b = try await api.startRound(sessionId: s, photoId: p, request: nil, idempotencyKey: "same")
        XCTAssertEqual(a.roundId, b.roundId)
    }

    func testCandidatesFinishAtDifferentTimes() async throws {
        let clock = Clock0()
        let api = FakeApi(delays: [2, 3.5, 5], now: { clock.now })
        let (s, p) = try await ready(api)
        let r = try await api.startRound(sessionId: s, photoId: p, request: nil, idempotencyKey: "k")
        clock.advance(2.5)
        let mid = try await api.round(roundId: r.roundId)
        XCTAssertEqual(mid.candidates.map(\.status), [.succeeded, .running, .running])
        XCTAssertTrue(mid.status.isActive)
        XCTAssertEqual(mid.quota.roundsUsed, 0)
        clock.advance(3)
        let end = try await api.round(roundId: r.roundId)
        XCTAssertEqual(end.status, .succeeded)
        XCTAssertEqual(end.quota.roundsUsed, 1)
    }

    func testSelectAndAsset() async throws {
        let api = FakeApi(delays: [0, 0, 0])
        let (s, p) = try await ready(api)
        let r = try await api.startRound(sessionId: s, photoId: p, request: nil, idempotencyKey: "k")
        let round = try await api.round(roundId: r.roundId)
        let c = try await api.select(sessionId: s, candidateId: round.candidates[1].candidateId)
        XCTAssertEqual(c.adoptedVersion, 1)
        let png = try await api.assetData(assetUrl: c.adoptedAssetUrl!)
        XCTAssertEqual(Array(png.prefix(4)), [0x89, 0x50, 0x4E, 0x47])
        let info = try await api.session(sessionId: s)
        XCTAssertEqual(info.characterId, c.characterId)
    }

    func testSurveyRequired() async throws {
        let api = FakeApi(delays: [0, 0, 0])
        let s = try await api.createSession().sessionId
        let p = try await api.uploadPhoto(sessionId: s, data: Data([1]), filename: "a.jpg", mimeType: "image/jpeg").photoId
        do { _ = try await api.startRound(sessionId: s, photoId: p, request: nil, idempotencyKey: "k"); XCTFail() }
        catch let e as ApiError { XCTAssertEqual(e.code, ApiError.invalidState) }
    }
}

final class Clock0: @unchecked Sendable {
    private let lock = NSLock()
    private var t = Date(timeIntervalSince1970: 1_000_000)
    var now: Date { lock.lock(); defer { lock.unlock() }; return t }
    func advance(_ s: TimeInterval) { lock.lock(); t = t.addingTimeInterval(s); lock.unlock() }
}
