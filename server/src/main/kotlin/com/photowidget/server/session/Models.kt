package com.photowidget.server.session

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

data class Survey(val widgets: List<String>, val style: String, val mood: String, val comment: String)

data class SessionRecord(val id: String, val createdAt: String)

/** 설문 허용값(계약 2.3). */
val STYLES = setOf("cute_3d", "watercolor", "flat_minimal", "pixel")
val WIDGETS = setOf("todo", "dday", "calendar")
