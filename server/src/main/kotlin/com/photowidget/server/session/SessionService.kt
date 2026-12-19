package com.photowidget.server.session

import com.photowidget.server.analysis.PhotoAnalysis
import com.photowidget.server.analysis.PhotoAnalyzer
import com.photowidget.server.port.Classification
import com.photowidget.server.port.CommentClassifier
import com.photowidget.server.quota.QuotaStore
import com.photowidget.server.round.RoundRepository
import com.photowidget.server.storage.FileStore
import com.photowidget.server.storage.ImageDimensions
import com.photowidget.server.storage.ImageSniffer
import com.photowidget.server.web.ApiException
import com.photowidget.server.web.MAX_PHOTO_BYTES
import com.photowidget.server.web.MAX_PHOTO_PIXELS
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper
import java.time.temporal.ChronoUnit

data class PhotoUploaded(val photoId: String, val analysis: PhotoAnalysis?)

data class SessionView(
    val sessionId: String,
    val createdAt: String,
    val photos: List<Map<String, String>>,
    val survey: Survey?,
    val rounds: List<Map<String, String>>,
    val activeJob: Map<String, String>?,
    val characterId: String?,
    val quota: Quota,
)

@Service
class SessionService(
    private val repo: SessionRepository,
    private val files: FileStore,
    private val quotas: QuotaStore,
    private val rounds: RoundRepository,
    private val classifier: CommentClassifier,
    private val analyzer: PhotoAnalyzer,
    private val clock: java.time.Clock,
) {
    private val json = JsonMapper.builder().build()

    private fun now() = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString()

    fun create(): SessionRecord =
        SessionRecord(repo.newId("ses"), now()).also(repo::insertSession)

    private fun require(sessionId: String): SessionRecord =
        repo.findSession(sessionId) ?: throw ApiException.notFound("세션을 찾을 수 없어요.")

    fun addPhoto(sessionId: String, consent: String?, bytes: ByteArray?): PhotoUploaded {
        require(sessionId)
        if (consent != "true") throw ApiException.invalid("사진 사용에 동의해 주세요.", "consent")
        if (bytes == null) throw ApiException.invalid("사진 파일을 보내 주세요.", "file")
        if (bytes.size > MAX_PHOTO_BYTES) throw ApiException.fileTooLarge()
        val format = ImageSniffer.sniff(bytes.copyOf(minOf(bytes.size, 16))) ?: throw ApiException.unsupportedMedia()
        val dim = ImageDimensions.read(bytes, format)
        if (dim == null || dim.width <= 0 || dim.height <= 0) throw ApiException.unsupportedMedia()
        if (dim.width > MAX_PHOTO_PIXELS || dim.height > MAX_PHOTO_PIXELS) throw ApiException.imageTooLarge()
        // 사진을 저장하기 전에 분석한다: 사람이 찍힌 사진은 파일도 행도 남기지 않는다.
        val analysis = analyzer.analyze(bytes, format)
        if (analysis?.containsPerson == true) throw ApiException.personNotSupported()
        val photoId = repo.newId("pho")
        files.savePhoto(photoId, format, bytes)
        repo.insertPhoto(photoId, sessionId, now(), analysis?.let(json::writeValueAsString))
        return PhotoUploaded(photoId, analysis)
    }

    fun saveSurvey(sessionId: String, s: Survey): Survey {
        require(sessionId)
        // 사용자가 직접 적은 글은 수정 지시와 같은 분류기를 탄다. 순서: comment → styleText → moodText, 첫 거부에서 멈춘다.
        for ((field, text) in listOf("comment" to s.comment, "styleText" to s.styleText, "moodText" to s.moodText)) {
            if (text.isNullOrEmpty()) continue
            (classifier.classify(text) as? Classification.Reject)?.let { throw ApiException.safetyRejected(it.reason, field) }
        }
        repo.upsertSurvey(sessionId, s)
        return s
    }

    fun view(sessionId: String): SessionView {
        val s = require(sessionId)
        return SessionView(
            s.id, s.createdAt, repo.photoIds(s.id).map { mapOf("photoId" to it) },
            repo.findSurvey(s.id), rounds.roundSummaries(s.id), rounds.activeJob(s.id),
            rounds.currentCharacterId(s.id), quotas.of(s.id),
        )
    }
}
