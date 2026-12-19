package com.photowidget.server.web

import com.photowidget.server.session.Quota
import com.photowidget.server.session.STYLES
import com.photowidget.server.session.SessionService
import com.photowidget.server.session.SessionView
import com.photowidget.server.session.Survey
import com.photowidget.server.session.WIDGETS
import org.springframework.http.HttpStatus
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
data class PhotoCreated(val photoId: String, val analysis: Any? = null)
data class SurveyRequest(val widgets: List<String>?, val style: String?, val mood: String?, val comment: String?)

@RestController
class SessionController(private val service: SessionService) {
    @PostMapping("/api/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(): CreatedSession = service.create().let { CreatedSession(it.id, it.createdAt, Quota.fresh()) }

    @PostMapping("/api/sessions/{sessionId}/photos", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    fun upload(
        @PathVariable sessionId: String,
        @RequestParam(required = false) file: MultipartFile?,
        @RequestParam(required = false) consent: String?,
    ): PhotoCreated = PhotoCreated(service.addPhoto(sessionId, consent, file?.bytes))

    @PutMapping("/api/sessions/{sessionId}/survey")
    fun saveSurvey(@PathVariable sessionId: String, @RequestBody body: SurveyRequest): Survey =
        service.saveSurvey(sessionId, validate(body))

    @GetMapping("/api/sessions/{sessionId}")
    fun get(@PathVariable sessionId: String): SessionView = service.view(sessionId)

    private fun validate(b: SurveyRequest): Survey {
        val widgets = b.widgets
        if (widgets.isNullOrEmpty() || !WIDGETS.containsAll(widgets) || widgets.toSet().size != widgets.size) {
            throw ApiException.invalid("위젯 종류를 확인해 주세요.", "widgets")
        }
        val style = b.style
        if (style == null || style !in STYLES) throw ApiException.invalid("스타일 값을 확인해 주세요.", "style")
        val mood = b.mood
        if (mood.isNullOrBlank()) throw ApiException.invalid("분위기를 적어 주세요.", "mood")
        if (mood.length > 40) throw ApiException.invalid("분위기는 40자 이하로 적어 주세요.", "mood")
        val comment = b.comment ?: ""
        if (comment.length > 300) throw ApiException.invalid("코멘트는 300자 이하로 적어 주세요.", "comment")
        return Survey(widgets, style, mood, comment)
    }
}
