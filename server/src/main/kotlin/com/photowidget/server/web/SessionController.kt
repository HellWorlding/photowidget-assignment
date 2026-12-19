package com.photowidget.server.web

import com.photowidget.server.analysis.PhotoAnalysis
import com.photowidget.server.session.CUSTOM
import com.photowidget.server.session.CUSTOM_TEXT_MAX
import com.photowidget.server.session.Quota
import com.photowidget.server.session.STYLES
import com.photowidget.server.session.SessionService
import com.photowidget.server.session.SessionView
import com.photowidget.server.session.Survey
import com.photowidget.server.session.MOODS
import com.photowidget.server.session.codePointLength
import com.photowidget.server.session.hasForbiddenChars
import com.photowidget.server.session.normalizeUserText
import com.photowidget.server.session.WIDGETS
import com.photowidget.server.security.Authorities
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

data class CreatedSession(val sessionId: String, val createdAt: String, val quota: Quota)
data class PhotoCreated(val photoId: String, val analysis: PhotoAnalysis? = null)
data class SurveyRequest(
    val widgets: List<String>?, val style: String?, val mood: String?, val comment: String?,
    val styleText: String? = null, val moodText: String? = null,
)

@RestController
class SessionController(private val service: SessionService) {
    @PostMapping("/api/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(): CreatedSession = service.create().let { CreatedSession(it.id, it.createdAt, Quota.fresh()) }

    @PostMapping("/api/sessions/{sessionId}/photos", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Authorities.REQUIRES_FREE_TIER)
    fun upload(
        @PathVariable sessionId: String,
        @RequestParam(required = false) file: MultipartFile?,
        @RequestParam(required = false) consent: String?,
    ): PhotoCreated = service.addPhoto(sessionId, consent, file?.bytes).let { PhotoCreated(it.photoId, it.analysis) }

    @PutMapping("/api/sessions/{sessionId}/survey")
    @PreAuthorize(Authorities.REQUIRES_FREE_TIER)
    fun saveSurvey(@PathVariable sessionId: String, @RequestBody body: SurveyRequest): Survey =
        service.saveSurvey(sessionId, validate(body))

    @GetMapping("/api/sessions/{sessionId}")
    fun get(@PathVariable sessionId: String): SessionView = service.view(sessionId)

    /** `custom` 일 때만 글을 받는다: 앞뒤 공백 제거 후 1~30자, 제어 문자(줄바꿈 포함) 없음. 아니면 무시(null). */
    private fun customText(value: String, raw: String?, field: String, label: String): String? {
        if (value != CUSTOM) return null
        val t = raw?.let { normalizeUserText(it) }
        if (t.isNullOrEmpty() || codePointLength(t) > CUSTOM_TEXT_MAX || hasForbiddenChars(t)) {
            throw ApiException.invalid("$label 글은 1~30자, 한 줄로 적어 주세요.", field)
        }
        return t
    }

    private fun validate(b: SurveyRequest): Survey {
        val widgets = b.widgets
        if (widgets.isNullOrEmpty() || !WIDGETS.containsAll(widgets) || widgets.toSet().size != widgets.size) {
            throw ApiException.invalid("위젯 종류를 확인해 주세요.", "widgets")
        }
        val style = b.style
        if (style == null || style !in STYLES) throw ApiException.invalid("스타일 값을 확인해 주세요.", "style")
        val mood = b.mood
        if (mood.isNullOrBlank()) throw ApiException.invalid("분위기를 적어 주세요.", "mood")
        if (mood !in MOODS) throw ApiException.invalid("분위기 값을 확인해 주세요.", "mood")
        val comment = b.comment ?: ""
        if (comment.length > 300) throw ApiException.invalid("코멘트는 300자 이하로 적어 주세요.", "comment")
        val styleText = customText(style, b.styleText, "styleText", "스타일")
        val moodText = customText(mood, b.moodText, "moodText", "분위기")
        return Survey(widgets, style, mood, comment, styleText, moodText)
    }
}
