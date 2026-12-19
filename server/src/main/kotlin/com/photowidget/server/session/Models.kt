package com.photowidget.server.session

/** 계약 1.2. 이 조각은 차감을 하지 않으므로 항상 0 사용이다. 차감은 뒤 조각에서 서버가 계산한다. */
data class Quota(
    val roundsUsed: Int, val roundsMax: Int, val roundsLeft: Int,
    val editsUsed: Int, val editsMax: Int, val editsLeft: Int,
) {
    companion object {
        const val ROUNDS_MAX = 2
        const val EDITS_MAX = 5
        fun fresh() = Quota(0, ROUNDS_MAX, ROUNDS_MAX, 0, EDITS_MAX, EDITS_MAX)
    }
}

data class Survey(val widgets: List<String>, val style: String, val mood: String, val comment: String)

data class SessionRecord(val id: String, val createdAt: String)

/** 설문 허용값(계약 2.3). */
val STYLES = setOf("cute_3d", "watercolor", "flat_minimal", "pixel")
val WIDGETS = setOf("todo", "dday", "calendar")
