package com.photowidget.server.session

import com.fasterxml.jackson.annotation.JsonIgnore
import com.photowidget.server.quota.QuotaPolicy

/** 계약 1.2. 수치의 원본은 quota/QuotaPolicy, 사용량은 세션 행(QuotaStore)이다. */
data class Quota(
    val roundsUsed: Int, val roundsMax: Int, val roundsLeft: Int,
    val editsUsed: Int, val editsMax: Int, val editsLeft: Int,
) {
    companion object {
        const val ROUNDS_MAX = QuotaPolicy.ROUNDS_MAX
        const val EDITS_MAX = QuotaPolicy.EDITS_MAX
        fun of(roundsUsed: Int, editsUsed: Int) =
            Quota(roundsUsed, ROUNDS_MAX, maxOf(ROUNDS_MAX - roundsUsed, 0), editsUsed, EDITS_MAX, maxOf(EDITS_MAX - editsUsed, 0))
        fun fresh() = of(0, 0)
    }
}

data class Survey(
    val widgets: List<String>, val style: String, val mood: String, val comment: String,
    val styleText: String? = null, val moodText: String? = null,
) {
    /** Brief 에 들어갈 스타일. `custom` 이면 사용자 글(공백 제거·30자 자르기·따옴표), 아니면 고정 칩 값. */
    @get:JsonIgnore
    val effectiveStyle: String get() = if (style == CUSTOM) quoteUserText(styleText) else style

    @get:JsonIgnore
    val effectiveMood: String get() = if (mood == CUSTOM) quoteUserText(moodText) else mood
}

const val CUSTOM = "custom"
const val CUSTOM_TEXT_MAX = 30

/** 따옴표 역할을 하는 문자(ASCII·둥근·전각·각괄호 따옴표 등). 사용자 글 안에서는 지운다. */
private val QUOTE_LIKE = Regex("[\"'`\u00AB\u00BB\u2018-\u201F\u2039\u203A\u300C-\u300F\uFF02\uFF07]")

/** 사용자 글을 프롬프트에 넣을 모양으로: 따옴표류를 지우고 코드 포인트 30개로 자른 뒤 큰따옴표로 감싼다. */
fun quoteUserText(t: String?, max: Int = CUSTOM_TEXT_MAX): String {
    val clean = QUOTE_LIKE.replace(normalizeUserText(t ?: ""), "")
    val cut = clean.codePoints().limit(max.toLong()).toArray().let { String(it, 0, it.size) }
    return "\"" + cut.trim() + "\""
}

/** NFKC 정규화 + 앞뒤 공백 제거. 검증·분류·프롬프트가 모두 같은 글을 보게 한다. */
fun normalizeUserText(t: String): String = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFKC).trim()

/** 줄·문단 구분자, 서식 문자(방향 뒤집기·폭 없는 공백 등), 제어 문자가 있으면 true. */
fun hasForbiddenChars(t: String): Boolean = t.codePoints().anyMatch {
    val type = Character.getType(it).toByte()
    Character.isISOControl(it) || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR ||
        type == Character.FORMAT || type == Character.CONTROL
}

fun codePointLength(t: String): Int = t.codePointCount(0, t.length)

data class SessionRecord(val id: String, val createdAt: String)

/** 설문 허용값(계약 2.3). */
val STYLES = setOf("cute_3d", "watercolor", "flat_minimal", "pixel", CUSTOM)

/** 분위기 허용값(계약 2.3). 자유 문자열은 `custom` + `moodText` 로만 받는다(안전 검사를 피하는 길을 막는다). */
val MOODS = setOf("bright", "calm", "lively", "cozy", CUSTOM)
val WIDGETS = setOf("todo", "dday", "calendar")
