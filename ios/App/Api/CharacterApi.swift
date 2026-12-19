import Foundation

/// 서버 계약(docs/api-contract.md 2.1~2.6, 2.9, 2.11, 2.12) 중 "사진 → 후보 → 선택" 흐름이 쓰는 부분.
/// 구현: `LiveApi`(URLSession), `FakeApi`(메모리). 오류는 모두 `ApiError` 로 던진다.
protocol CharacterApi: Sendable {
    /// 2.1
    func createSession() async throws -> SessionCreated
    /// 2.2 (`consent=true` 를 함께 보낸다)
    func uploadPhoto(sessionId: String, data: Data, filename: String, mimeType: String) async throws -> PhotoUploaded
    /// 2.3
    func saveSurvey(sessionId: String, survey: Survey) async throws -> Survey
    /// 2.4 — `idempotencyKey` 는 호출마다 새 UUID. 같은 시도를 다시 보낼 때만 재사용한다.
    /// `request`: 다시 뽑기 요청 글(첫 생성은 nil, 다시 뽑기는 필수 1~300자).
    func startRound(sessionId: String, photoId: String, request: String?, idempotencyKey: String) async throws -> RoundStarted
    /// 2.5
    func round(roundId: String) async throws -> Round
    /// 2.6
    func select(sessionId: String, candidateId: String) async throws -> CharacterInfo
    /// 2.9
    func character(characterId: String) async throws -> CharacterInfo
    /// 2.7 — `idempotencyKey` 는 호출마다 새 UUID. 같은 시도를 다시 보낼 때만 재사용한다.
    func startEdit(characterId: String, instruction: String, baseVersion: Int, idempotencyKey: String) async throws -> EditStarted
    /// 2.8
    func edit(editId: String) async throws -> EditJob
    /// 2.10 — 이미지 호출도 차감도 없다.
    func setAdoptedVersion(characterId: String, version: Int) async throws -> CharacterInfo
    /// 2.11
    func session(sessionId: String) async throws -> SessionInfo
    /// 2.12 — `assetUrl` 은 기본 주소 뒤에 붙는 경로.
    func assetData(assetUrl: String) async throws -> Data
}
