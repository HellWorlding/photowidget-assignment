import Foundation

/// 진짜 서버용 클라이언트. 주소·접근 코드는 호출하는 쪽이 넘긴다(소스에 값을 쓰지 않는다).
struct LiveApi: CharacterApi {
    let baseURL: URL
    /// `X-Demo-Access-Code` 값. nil 이거나 비면 헤더를 생략한다.
    let accessCode: String?
    var session: URLSession = .shared

    init(baseURL: URL, accessCode: String? = nil, session: URLSession = .shared) {
        self.baseURL = baseURL
        self.accessCode = accessCode
        self.session = session
    }

    // MARK: CharacterApi

    func createSession() async throws -> SessionCreated {
        try await send("POST", "/api/sessions")
    }

    func uploadPhoto(sessionId: String, data: Data, filename: String, mimeType: String) async throws -> PhotoUploaded {
        let boundary = "Boundary-\(UUID().uuidString)"
        var body = Data()
        func add(_ s: String) { body.append(Data(s.utf8)) }
        add("--\(boundary)\r\nContent-Disposition: form-data; name=\"consent\"\r\n\r\ntrue\r\n")
        add("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"\(filename)\"\r\nContent-Type: \(mimeType)\r\n\r\n")
        body.append(data)
        add("\r\n--\(boundary)--\r\n")
        return try await send("POST", "/api/sessions/\(sessionId)/photos", body: body,
                              contentType: "multipart/form-data; boundary=\(boundary)")
    }

    func saveSurvey(sessionId: String, survey: Survey) async throws -> Survey {
        try await send("PUT", "/api/sessions/\(sessionId)/survey", body: try JSONEncoder().encode(survey))
    }

    func startRound(sessionId: String, photoId: String, request: String?, idempotencyKey: String) async throws -> RoundStarted {
        try await send("POST", "/api/sessions/\(sessionId)/rounds",
                       body: try JSONEncoder().encode(RoundRequestBody(photoId: photoId, request: request)),
                       headers: ["Idempotency-Key": idempotencyKey])
    }

    func round(roundId: String) async throws -> Round {
        try await send("GET", "/api/rounds/\(roundId)")
    }

    func select(sessionId: String, candidateId: String) async throws -> CharacterInfo {
        try await send("POST", "/api/sessions/\(sessionId)/selection",
                       body: try JSONEncoder().encode(["candidateId": candidateId]))
    }

    func character(characterId: String) async throws -> CharacterInfo {
        try await send("GET", "/api/characters/\(characterId)")
    }

    func startEdit(characterId: String, instruction: String, baseVersion: Int, idempotencyKey: String) async throws -> EditStarted {
        struct Body: Encodable { var instruction: String; var baseVersion: Int }
        return try await send("POST", "/api/characters/\(characterId)/edits",
                              body: try JSONEncoder().encode(Body(instruction: instruction, baseVersion: baseVersion)),
                              headers: ["Idempotency-Key": idempotencyKey])
    }

    func edit(editId: String) async throws -> EditJob {
        try await send("GET", "/api/edits/\(editId)")
    }

    func setAdoptedVersion(characterId: String, version: Int) async throws -> CharacterInfo {
        try await send("PUT", "/api/characters/\(characterId)/adopted-version",
                       body: try JSONEncoder().encode(["version": version]))
    }

    func session(sessionId: String) async throws -> SessionInfo {
        try await send("GET", "/api/sessions/\(sessionId)")
    }

    func assetData(assetUrl: String) async throws -> Data {
        try await raw("GET", assetUrl, body: nil, contentType: nil, headers: [:])
    }

    // MARK: 내부

    private func send<T: Decodable>(_ method: String, _ path: String, body: Data? = nil,
                                    contentType: String? = nil, headers: [String: String] = [:]) async throws -> T {
        let data = try await raw(method, path, body: body, contentType: contentType ?? (body == nil ? nil : "application/json"), headers: headers)
        do { return try JSONDecoder().decode(T.self, from: data) }
        catch { throw ApiError.transport("서버 응답을 읽지 못했어요. 앱과 서버 버전을 확인해 주세요.") }
    }

    private func raw(_ method: String, _ path: String, body: Data?, contentType: String?, headers: [String: String]) async throws -> Data {
        guard let url = URL(string: baseURL.absoluteString.trimmingSuffix("/") + path) else { throw ApiError.transport() }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.httpBody = body
        if let contentType { req.setValue(contentType, forHTTPHeaderField: "Content-Type") }
        if let accessCode, !accessCode.isEmpty { req.setValue(accessCode, forHTTPHeaderField: "X-Demo-Access-Code") }
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        let data: Data, resp: URLResponse
        do { (data, resp) = try await session.data(for: req) }
        catch { throw ApiError.transport() }
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else { throw ApiError.from(status: status, body: data) }
        return data
    }
}

private extension String {
    func trimmingSuffix(_ s: String) -> String { hasSuffix(s) ? String(dropLast(s.count)) : self }
}
