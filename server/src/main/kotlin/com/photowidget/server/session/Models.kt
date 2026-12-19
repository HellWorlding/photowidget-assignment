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

private fun quoteUserText(t: String?): String = "\"" + (t ?: "").trim().take(CUSTOM_TEXT_MAX).replace("\"", "'") + "\""

data class SessionRecord(val id: String, val createdAt: String)

/** 설문 허용값(계약 2.3). */
val STYLES = setOf("cute_3d", "watercolor", "flat_minimal", "pixel", CUSTOM)
val WIDGETS = setOf("todo", "dday", "calendar")
