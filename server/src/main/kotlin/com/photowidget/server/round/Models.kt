package com.photowidget.server.round

import com.photowidget.server.port.Palette
import com.photowidget.server.session.Quota

/** 계약 2.4~2.10 의 응답 모양. */
data class ErrorInfo(val code: String, val message: String)

data class CandidateView(val candidateId: String, val status: String, val assetUrl: String?)

data class RoundView(
    val roundId: String, val sessionId: String, val photoId: String, val status: String,
    val candidates: List<CandidateView>, val error: ErrorInfo?, val quota: Quota,
)

data class RoundStarted(val roundId: String, val status: String, val quota: Quota)

data class EditStarted(val editId: String, val status: String, val quota: Quota)

data class EditView(
    val editId: String, val characterId: String, val status: String, val baseVersion: Int, val resultVersion: Int?,
    val layoutOnly: Boolean, val error: ErrorInfo?, val quota: Quota,
)

data class VersionView(val version: Int, val assetUrl: String, val baseVersion: Int?, val instruction: String?, val createdAt: String)

data class CharacterView(
    val characterId: String, val sessionId: String, val adoptedVersion: Int, val versions: List<VersionView>, val palette: Palette,
)

data class StartRoundRequest(val photoId: String?, val request: String? = null)
data class SelectionRequest(val candidateId: String?)
data class StartEditRequest(val instruction: String?, val baseVersion: Int?)
data class AdoptRequest(val version: Int?)

// 저장소 행
data class RoundRow(
    val id: String, val sessionId: String, val photoId: String, val status: String, val errorCode: String?,
    val briefJson: String?, val palette: Palette?, val requestText: String? = null,
)

data class CandidateRow(val id: String, val roundId: String, val status: String, val assetId: String?)

data class CharacterRow(val id: String, val sessionId: String, val candidateId: String, val adoptedVersion: Int, val palette: Palette)

data class EditRow(
    val id: String, val characterId: String, val sessionId: String, val status: String, val baseVersion: Int,
    val resultVersion: Int?, val layoutOnly: Boolean, val instruction: String, val errorCode: String?,
)

fun assetUrl(assetId: String?) = assetId?.let { "/api/assets/$it.png" }

/** 실패·거부 때 화면에 그대로 보여 줄 문장(계약 2.5·2.8 예시). */
fun errorInfo(code: String?, forEdit: Boolean): ErrorInfo? = when (code) {
    null -> null
    "SAFETY_REJECTED" -> ErrorInfo(code, "이 요청으로는 만들 수 없어요. 횟수는 줄지 않았어요.")
    else -> ErrorInfo(code, if (forEdit) "수정하지 못했어요. 횟수는 줄지 않았어요." else "캐릭터를 만들지 못했어요. 횟수는 줄지 않았어요.")
}
