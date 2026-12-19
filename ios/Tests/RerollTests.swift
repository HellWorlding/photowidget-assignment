import XCTest

final class RerollTests: XCTestCase {
    private func json(_ b: RoundRequestBody) throws -> [String: Any] {
        try JSONSerialization.jsonObject(with: JSONEncoder().encode(b)) as! [String: Any]
    }

    func testBodyHasRequestKeyOnlyForReroll() throws {
        let first = try json(RoundRequestBody(photoId: "pho_1", request: nil))
        XCTAssertEqual(first["photoId"] as? String, "pho_1")
        XCTAssertNil(first["request"])
        XCTAssertFalse(first.keys.contains("request"))
        let again = try json(RoundRequestBody(photoId: "pho_1", request: "귀를 더 크게"))
        XCTAssertEqual(again["request"] as? String, "귀를 더 크게")
    }

    func testFakeFiveRoundsThenQuota() async throws {
        let api = FakeApi(delays: [0, 0, 0])
        let s = try await api.createSession()
        XCTAssertEqual(s.quota.roundsMax, 5)
        let p = try await api.uploadPhoto(sessionId: s.sessionId, data: Data([1]), filename: "a.jpg", mimeType: "image/jpeg").photoId
        _ = try await api.saveSurvey(sessionId: s.sessionId, survey: Survey(widgets: [.todo], style: .pixel, mood: "calm", comment: ""))
        var last: RoundStarted?
        for i in 1...5 { last = try await api.startRound(sessionId: s.sessionId, photoId: p, request: "더 귀엽게", idempotencyKey: "k\(i)") }
        XCTAssertNotNil(last)
        let q = try await api.session(sessionId: s.sessionId).quota
        XCTAssertEqual(q.roundsUsed, 5); XCTAssertEqual(q.roundsLeft, 0)
    }

    func testFakeRejectsRequestWithRefusalWord() async throws {
        let api = FakeApi(delays: [0, 0, 0])
        let s = try await api.createSession().sessionId
        let p = try await api.uploadPhoto(sessionId: s, data: Data([1]), filename: "a.jpg", mimeType: "image/jpeg").photoId
        _ = try await api.saveSurvey(sessionId: s, survey: Survey(widgets: [.todo], style: .pixel, mood: "calm", comment: ""))
        do { _ = try await api.startRound(sessionId: s, photoId: p, request: "거부될 요청", idempotencyKey: "k"); XCTFail() }
        catch let e as ApiError {
            XCTAssertEqual(e.status, 422); XCTAssertEqual(e.code, "SAFETY_REJECTED"); XCTAssertEqual(e.detailString("field"), "request")
        }
        // 차감 없음
        let after = try await api.session(sessionId: s).quota
        XCTAssertEqual(after.roundsUsed, 0)
        do { _ = try await api.startRound(sessionId: s, photoId: p, request: "   ", idempotencyKey: "k2"); XCTFail() }
        catch let e as ApiError { XCTAssertEqual(e.status, 400); XCTAssertEqual(e.detailString("field"), "request") }
    }

    func testSendButtonOffWhenEmpty() {
        XCTAssertFalse(RerollRequest.canSend("", roundsLeft: 3, busy: false))
        XCTAssertFalse(RerollRequest.canSend("  \n ", roundsLeft: 3, busy: false))
        XCTAssertTrue(RerollRequest.canSend("더 귀엽게", roundsLeft: 3, busy: false))
        XCTAssertFalse(RerollRequest.canSend("더 귀엽게", roundsLeft: 0, busy: false))
        XCTAssertFalse(RerollRequest.canSend("더 귀엽게", roundsLeft: 3, busy: true))
        XCTAssertFalse(RerollRequest.canSend(String(repeating: "가", count: 301), roundsLeft: 3, busy: false))
    }

    func testChipsAppendAndLimit() {
        XCTAssertEqual(RerollRequest.appending("더 귀엽게", to: ""), "더 귀엽게")
        XCTAssertEqual(RerollRequest.appending("색을 밝게", to: "더 귀엽게"), "더 귀엽게, 색을 밝게")
        XCTAssertEqual(RerollRequest.appending("더 귀엽게", to: "더 귀엽게"), "더 귀엽게")
        XCTAssertEqual(RerollRequest.limited(String(repeating: "가", count: 400)).count, 300)
    }
}
