package com.photowidget.server.analysis

import com.photowidget.server.storage.ImageFormat

/** 사진 분석 결과(계약 2.2 `analysis`). 사람이 찍힌 사진은 업로드가 거절되므로 응답에 나가는 값은 항상 containsPerson=false 다. */
data class PhotoAnalysis(
    val subject: String,
    val subjectType: String,
    val dominantColors: List<String>,
    val suggested: Suggested,
    val containsPerson: Boolean,
)

data class Suggested(val style: String, val mood: String)

interface PhotoAnalyzer {
    /**
     * 분석 결과. 분석을 못 했거나(실패·시간 초과·HEIC) 꺼져 있으면 null — 업로드는 계속된다.
     * 공급자가 사진을 거부(refusal)하면 `422 SAFETY_REJECTED`(provider), 하루 호출 상한이면 `429 DAILY_LIMIT_REACHED` 를 던진다.
     */
    fun analyze(photo: ByteArray, format: ImageFormat): PhotoAnalysis?
}

/** 분석을 하지 않는다(키 없음·꺼짐). */
class NoPhotoAnalyzer : PhotoAnalyzer {
    override fun analyze(photo: ByteArray, format: ImageFormat): PhotoAnalysis? = null
}
