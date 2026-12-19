package com.photowidget.server.session

import com.photowidget.server.quota.QuotaStore
import com.photowidget.server.round.RoundRepository
import com.photowidget.server.storage.FileStore
import com.photowidget.server.storage.ImageSniffer
import com.photowidget.server.web.ApiException
import com.photowidget.server.web.MAX_PHOTO_BYTES
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.temporal.ChronoUnit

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
) {
    private fun now() = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()

    fun create(): SessionRecord =
        SessionRecord(repo.newId("ses"), now()).also(repo::insertSession)

    private fun require(sessionId: String): SessionRecord =
        repo.findSession(sessionId) ?: throw ApiException.notFound("세션을 찾을 수 없어요.")

    fun addPhoto(sessionId: String, consent: String?, bytes: ByteArray?): String {
        require(sessionId)
        if (consent != "true") throw ApiException.invalid("사진 사용에 동의해 주세요.", "consent")
        if (bytes == null) throw ApiException.invalid("사진 파일을 보내 주세요.", "file")
        if (bytes.size > MAX_PHOTO_BYTES) throw ApiException.fileTooLarge()
        val format = ImageSniffer.sniff(bytes.copyOf(minOf(bytes.size, 16))) ?: throw ApiException.unsupportedMedia()
        val photoId = repo.newId("pho")
        files.savePhoto(photoId, format, bytes)
        repo.insertPhoto(photoId, sessionId, now())
        return photoId
    }

    fun saveSurvey(sessionId: String, s: Survey): Survey {
        require(sessionId)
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
