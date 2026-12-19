import Foundation

/// 업로드 응답의 `analysis` → 설문 기본 선택(PRD F2). 순수 함수(테스트 대상).
enum SurveyHint {
    static let moods = ["bright", "calm", "lively", "cozy"]

    /// 제안이 enum 안의 값일 때만 그 항목을 바꾼다. 둘 다 못 쓰면 nil(안내도 없음).
    /// 사용자가 이미 [기타] 를 고른 항목은 건드리지 않는다.
    static func apply(_ a: PhotoAnalysis?, to survey: Survey) -> (survey: Survey, note: String?)? {
        guard let a else { return nil }
        var s = survey
        var changed = false
        if s.style != .custom, let st = CharacterStyle(rawValue: a.suggested.style), st != .custom {
            s.style = st; changed = true
        }
        if s.mood != Survey.customMood, moods.contains(a.suggested.mood) {
            s.mood = a.suggested.mood; changed = true
        }
        guard changed else { return nil }
        let subject = a.subject.trimmingCharacters(in: .whitespacesAndNewlines)
        return (s, subject.isEmpty ? "사진을 보고 골라 봤어요" : "사진을 보고 골라 봤어요: \(subject)")
    }
}

/// 업로드 거절 중 사진 단계에서 다시 고르게 하는 것들.
enum PhotoRejection {
    static let codes: Set<String> = ["PERSON_NOT_SUPPORTED", "SAFETY_REJECTED"]
    /// 사진을 바꿔야 하는 거절이면 서버 메시지, 아니면 nil.
    static func notice(for error: Error) -> String? {
        guard let e = error as? ApiError, codes.contains(e.code) else { return nil }
        return e.message
    }
}
