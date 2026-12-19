import Foundation

// 계약 문서(docs/api-contract.md)의 모양 그대로. 필드 이름은 camelCase.

struct Quota: Codable, Equatable {
    var roundsUsed: Int, roundsMax: Int, roundsLeft: Int
    var editsUsed: Int, editsMax: Int, editsLeft: Int
}

enum JobStatus: String, Codable {
    case pending = "PENDING", running = "RUNNING", succeeded = "SUCCEEDED"
    case failed = "FAILED", rejected = "REJECTED", cancelled = "CANCELLED", unknown

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = JobStatus(rawValue: raw) ?? .unknown
    }
    var isActive: Bool { self == .pending || self == .running }
}

enum CandidateStatus: String, Codable {
    case running = "RUNNING", succeeded = "SUCCEEDED", failed = "FAILED", rejected = "REJECTED", unknown

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = CandidateStatus(rawValue: raw) ?? .unknown
    }
}

struct SessionCreated: Codable, Equatable {
    var sessionId: String
    var createdAt: String
    var quota: Quota
}

struct PhotoUploaded: Codable, Equatable {
    var photoId: String
    var analysis: PhotoAnalysis? = nil   // 서버가 사진을 분석했을 때만(계약 2.2). 없으면 null.
}

/// 업로드 응답의 사진 분석(계약 2.2). 값이 enum 밖이어도 디코딩은 통과시키고, 쓰는 쪽(`SurveyHint`)이 걸러낸다.
struct PhotoAnalysis: Codable, Equatable {
    struct Suggested: Codable, Equatable { var style: String; var mood: String }
    var subject: String
    var subjectType: String
    var dominantColors: [String]
    var suggested: Suggested
    var containsPerson: Bool
}

enum WidgetKind: String, Codable, CaseIterable { case todo, dday, calendar }
enum CharacterStyle: String, Codable, CaseIterable { case cute_3d, watercolor, flat_minimal, pixel, custom }

struct Survey: Codable, Equatable {
    var widgets: [WidgetKind]
    var style: CharacterStyle
    var styleText: String?   // style == .custom 일 때만 보낸다(1~30자)
    var mood: String
    var moodText: String?    // mood == "custom" 일 때만 보낸다(1~30자)
    var comment: String

    static let customMax = 30
    static let customMood = "custom"

    /// [기타] 가 선택됐는데 글이 비어 있으면 false.
    var customTextsReady: Bool {
        (style != .custom || !Self.clean(styleText).isEmpty) && (mood != Self.customMood || !Self.clean(moodText).isEmpty)
    }

    /// 전송용: [기타] 가 아니면 글을 빼고, 맞으면 앞뒤 공백을 지운다.
    var forUpload: Survey {
        var s = self
        s.styleText = style == .custom ? Self.clean(styleText) : nil
        s.moodText = mood == Self.customMood ? Self.clean(moodText) : nil
        return s
    }

    static func clean(_ t: String?) -> String {
        (t ?? "").replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

struct RoundStarted: Codable, Equatable {
    var roundId: String
    var status: JobStatus
    var quota: Quota
}

struct Candidate: Codable, Equatable, Identifiable {
    var candidateId: String
    var status: CandidateStatus
    var assetUrl: String?
    var id: String { candidateId }
}

struct JobError: Codable, Equatable {
    var code: String
    var message: String
}

struct Round: Codable, Equatable {
    var roundId: String
    var sessionId: String
    var photoId: String
    var status: JobStatus
    var candidates: [Candidate]
    var error: JobError?
    var quota: Quota
}

struct CharacterVersion: Codable, Equatable {
    var version: Int
    var assetUrl: String
    var baseVersion: Int?
    var instruction: String?
    var createdAt: String
}

struct Palette: Codable, Equatable {
    var primary: String, accent: String, background: String, text: String
}

struct CharacterInfo: Codable, Equatable {
    var characterId: String
    var sessionId: String
    var adoptedVersion: Int
    var versions: [CharacterVersion]
    var palette: Palette
    var adoptedAssetUrl: String? { versions.first { $0.version == adoptedVersion }?.assetUrl }
}

/// 2.7 응답.
struct EditStarted: Codable, Equatable {
    var editId: String
    var status: JobStatus
    var quota: Quota
}

/// 2.8 응답. `layoutOnly` 면 이미지 없이 끝난 배치 요청(`resultVersion` 은 null, 차감 없음).
struct EditJob: Codable, Equatable {
    var editId: String
    var characterId: String
    var status: JobStatus
    var baseVersion: Int
    var resultVersion: Int?
    var layoutOnly: Bool
    var error: JobError?
    var quota: Quota
}

struct PhotoRef: Codable, Equatable { var photoId: String }
struct RoundRef: Codable, Equatable { var roundId: String; var status: JobStatus }
struct ActiveJob: Codable, Equatable { var kind: String; var id: String }

struct SessionInfo: Codable, Equatable {
    var sessionId: String
    var createdAt: String
    var photos: [PhotoRef]
    var survey: Survey?
    var rounds: [RoundRef]
    var activeJob: ActiveJob?
    var characterId: String?
    var quota: Quota
}

// MARK: - 오류 (계약 1.1)

/// 오류 `detail` 은 모양이 제각각이라 최소한만 해석한다.
enum JSONValue: Codable, Equatable {
    case string(String), number(Double), bool(Bool), null
    case array([JSONValue]), object([String: JSONValue])

    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() { self = .null }
        else if let v = try? c.decode(Bool.self) { self = .bool(v) }
        else if let v = try? c.decode(Double.self) { self = .number(v) }
        else if let v = try? c.decode(String.self) { self = .string(v) }
        else if let v = try? c.decode([JSONValue].self) { self = .array(v) }
        else { self = .object(try c.decode([String: JSONValue].self)) }
    }
    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .string(let v): try c.encode(v)
        case .number(let v): try c.encode(v)
        case .bool(let v): try c.encode(v)
        case .null: try c.encodeNil()
        case .array(let v): try c.encode(v)
        case .object(let v): try c.encode(v)
        }
    }
}

struct ApiError: Error, Equatable, LocalizedError {
    var status: Int
    var code: String
    var message: String
    var detail: [String: JSONValue]?

    var errorDescription: String? { message }

    func detailString(_ key: String) -> String? {
        if case .string(let s)? = detail?[key] { return s }
        return nil
    }

    static let notFound = "NOT_FOUND", quotaExceeded = "QUOTA_EXCEEDED"
    static let jobInProgress = "JOB_IN_PROGRESS", invalidState = "INVALID_STATE"
    static let network = "NETWORK"

    static func transport(_ message: String = "서버에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.") -> ApiError {
        ApiError(status: 0, code: network, message: message, detail: nil)
    }

    /// 오류 본문(`{"error": {...}}`)을 Swift 오류로. 본문이 계약 모양이 아니면 상태 코드만으로 만든다.
    static func from(status: Int, body: Data) -> ApiError {
        struct Body: Decodable {
            struct Inner: Decodable { var code: String; var message: String; var detail: [String: JSONValue]? }
            var error: Inner
        }
        if let b = try? JSONDecoder().decode(Body.self, from: body) {
            return ApiError(status: status, code: b.error.code, message: b.error.message, detail: b.error.detail)
        }
        return ApiError(status: status, code: "INTERNAL_ERROR", message: "문제가 생겼어요. 잠시 뒤 다시 시도해 주세요.", detail: nil)
    }
}

/// 2.4 본문. `request` 는 다시 뽑기에만 담는다(nil 이면 키 자체를 보내지 않는다).
struct RoundRequestBody: Encodable, Equatable {
    var photoId: String
    var request: String?
}

/// 다시 뽑기 요청 글: 1~300자, 앞뒤 공백 제거.
enum RerollRequest {
    static let maxLength = 300
    static let chips = ["더 귀엽게", "표정을 웃게", "색을 밝게", "팔다리를 짧게"]

    static func clean(_ t: String) -> String { t.trimmingCharacters(in: .whitespacesAndNewlines) }
    static func limited(_ t: String) -> String { String(t.prefix(maxLength)) }
    /// 예시 칩을 눌렀을 때 입력 뒤에 덧붙인다(이미 있으면 그대로, 300자 넘으면 덧붙이지 않는다).
    static func appending(_ chip: String, to t: String) -> String {
        let base = clean(t)
        if base.contains(chip) { return t }
        let next = base.isEmpty ? chip : base + ", " + chip
        return next.count > maxLength ? t : next
    }
    static func canSend(_ t: String, roundsLeft: Int, busy: Bool) -> Bool {
        !clean(t).isEmpty && clean(t).count <= maxLength && roundsLeft > 0 && !busy
    }
}
