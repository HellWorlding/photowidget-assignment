package com.photowidget.server.port

import com.photowidget.server.session.Survey

/**
 * 조각이 만나는 경계(design.md 3.1). 라운드·수정 로직은 이 인터페이스만 알고,
 * brief/ 와 image/ 는 이 인터페이스를 구현만 한다. 서로의 폴더를 import 하지 않는다.
 * 어떤 구현을 쓸지는 설정 `app.providers.<brief|image|classifier>=fake|real`.
 */

/** 위젯 배경·글자색의 출발값(계약 2.9 palette). 전부 `#RRGGBB`. */
data class Palette(val primary: String, val accent: String, val background: String, val text: String)

/** 라운드 한 번에 쓸 설계 결과. [prompts] 는 후보 수만큼(3개), 코드 템플릿이 조립한 최종 프롬프트다. */
data class GeneratedBrief(
    /** 디버깅·수정 때 다시 쓰려고 라운드에 붙여 저장하는 Brief JSON 원문. */
    val briefJson: String,
    val palette: Palette,
    val prompts: List<String>,
)

/** [rerollRequest]: 다시 뽑기 때 사용자가 적은 요청(정규화·안전 검사를 마친 글). 없으면 null. */
data class BriefInput(val survey: Survey, val photo: ByteArray, val photoMime: String, val rerollRequest: String? = null)

/** 수정 지시를 편집 프롬프트로 바꾼 결과. [layoutOnly] 면 이미지를 만들지 않는다(계약 2.8). [rejected] 면 LLM 이 지시를 거부한 것이라 수정 작업을 SAFETY_REJECTED 로 끝낸다. */
data class EditPlan(val prompt: String, val layoutOnly: Boolean = false, val rejected: Boolean = false)

interface BriefGenerator {
    /** 예외를 던지지 않는다. LLM 이 실패하면 구현이 설문 기반 기본 Brief 로 대신한다. */
    fun generate(input: BriefInput): GeneratedBrief

    fun planEdit(briefJson: String, instruction: String): EditPlan
}

sealed interface ImageResult {
    /** 투명 배경 PNG 바이트. 알파 채널이 있는지는 호출한 쪽이 다시 검사한다. */
    data class Success(val png: ByteArray) : ImageResult

    /** 공급자의 안전 거부. 차감하지 않는다. */
    data class Rejected(val reason: String = "provider") : ImageResult

    /** 그 밖의 실패(시간 초과·5xx·속도 제한). [message] 는 로그용이고 사용자에게 보이지 않는다. */
    data class Failed(val message: String) : ImageResult
}

interface ImageProvider {
    /** 한 번 부르면 한 장. 재시도·동시 실행은 호출한 쪽(작업 실행기)이 한다. 예외 대신 [ImageResult] 로 돌려준다. */
    fun generate(prompt: String, referencePhoto: ByteArray, referenceMime: String): ImageResult

    fun edit(prompt: String, basePng: ByteArray): ImageResult
}

sealed interface Classification {
    data object Allow : Classification

    /** [reason] 은 계약 1.1 의 값: sexual | violent | hate | real_person | franchise_ip */
    data class Reject(val reason: String) : Classification
}

interface CommentClassifier {
    fun classify(comment: String): Classification
}
