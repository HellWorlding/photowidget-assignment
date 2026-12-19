package com.photowidget.server.round

import com.photowidget.server.job.JobStatus
import com.photowidget.server.quota.DailyImageLimit
import com.photowidget.server.quota.QuotaPolicy
import com.photowidget.server.quota.QuotaStore
import com.photowidget.server.retention.PhotoRetentionRepository
import com.photowidget.server.port.Classification
import com.photowidget.server.port.CommentClassifier
import com.photowidget.server.session.SessionRepository
import com.photowidget.server.session.codePointLength
import com.photowidget.server.session.hasForbiddenChars
import com.photowidget.server.session.normalizeUserText
import com.photowidget.server.storage.ImageFormat
import com.photowidget.server.web.ApiException
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.temporal.ChronoUnit

const val MAX_KEY_LENGTH = 100
const val MAX_REQUEST_LENGTH = 300

/** 다시 뽑기 요청 글 검사(계약 2.4). 비었으면 null, 줄바꿈은 공백으로, 300자 초과·제어 문자는 400. */
fun cleanRerollRequest(raw: String?): String? {
    val t = normalizeUserText(raw ?: "").takeIf { it.isNotEmpty() } ?: return null
    val oneLine = t.replace("\n", " ")
    if (codePointLength(oneLine) > MAX_REQUEST_LENGTH || hasForbiddenChars(oneLine)) {
        throw ApiException.invalid("요청은 300자 이하의 글로 적어 주세요.", "request")
    }
    return oneLine
}

/** Idempotency-Key 헤더 검사(계약 1.4). 없거나 비었거나 너무 길면 400. */
fun requireKey(key: String?): String {
    if (key.isNullOrBlank() || key.length > MAX_KEY_LENGTH) {
        throw ApiException.invalid("요청을 다시 보내 주세요.", "Idempotency-Key")
    }
    return key
}

@Service
class RoundService(
    private val repo: RoundRepository,
    private val sessions: SessionRepository,
    private val quotas: QuotaStore,
    private val daily: DailyImageLimit,
    private val runner: RoundRunner,
    private val files: com.photowidget.server.storage.FileStore,
    private val clock: Clock,
    private val retention: PhotoRetentionRepository,
    private val classifier: CommentClassifier,
    txManager: PlatformTransactionManager,
) {
    private val tx = TransactionTemplate(txManager)
    private val lock = Any()

    private fun now() = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString()

    /** 계약 2.4. 검사 순서: 세션 → 키 → 같은 키 → 본문 → 설문 → 사진 → HEIC → 진행 중 → 횟수 → 하루 상한 → 요청 글 분류. */
    fun start(sessionId: String, keyHeader: String?, body: StartRoundRequest): RoundStarted {
        sessions.findSession(sessionId) ?: throw ApiException.notFound("세션을 찾을 수 없어요.")
        val key = requireKey(keyHeader)
        val created = synchronized(lock) {
            repo.findRoundByKey(sessionId, key)?.let { return RoundStarted(it.id, JobStatus.PENDING, quotas.of(sessionId)) }
            val photoId = body.photoId?.takeIf { it.isNotBlank() } ?: throw ApiException.invalid("사진을 골라 주세요.", "photoId")
            val request = cleanRerollRequest(body.request)
            sessions.findSurvey(sessionId) ?: throw ApiException.invalidState("먼저 설문을 저장해 주세요.")
            if (photoId !in sessions.photoIds(sessionId)) throw ApiException.notFound("사진을 찾을 수 없어요.")
            if (retention.isDeleted(photoId)) throw ApiException.invalidState("사진이 만료됐어요. 다시 올려 주세요.")
            // 이미지 공급자는 HEIC 를 받지 않는다(OpenAI 문서: PNG·JPEG·WebP). 비용·하루 상한을 쓰기 전에 거절한다.
            if (files.readPhoto(photoId)?.format == ImageFormat.HEIC) {
                throw ApiException.invalidState("HEIC 사진은 아직 캐릭터로 만들 수 없어요. JPG 나 PNG 로 올려 주세요.")
            }
            repo.activeRoundId(sessionId)?.let { throw ApiException.jobInProgress(it) }
            if (!QuotaPolicy.roundAllowed(quotas.of(sessionId).roundsUsed)) throw ApiException.quotaExceeded("round")
            if (daily.remaining() < QuotaPolicy.IMAGE_CALLS_PER_ROUND_MAX) throw ApiException.dailyLimitReached()
            // 비용이 드는 분류는 다른 모든 검사 뒤에. 거부(422)·실패(502)면 라운드도 차감도 없다.
            request?.let { text ->
                (classifier.classify(text) as? Classification.Reject)?.let { throw ApiException.safetyRejected(it.reason, "request") }
            }
            val id = sessions.newId("rnd")
            tx.executeWithoutResult {
                repo.insertRound(id, sessionId, photoId, key, now(), List(QuotaPolicy.CANDIDATES_PER_ROUND) { sessions.newId("can") }, request)
            }
            id
        }
        runner.launch(created)
        return RoundStarted(created, JobStatus.PENDING, quotas.of(sessionId))
    }

    /** 계약 2.5. 후보가 하나도 못 나온 라운드(FAILED·REJECTED)는 candidates 를 비워 준다. */
    fun view(roundId: String): RoundView {
        val r = repo.findRound(roundId) ?: throw ApiException.notFound("작업을 찾을 수 없어요.")
        val candidates = if (r.status == JobStatus.FAILED || r.status == JobStatus.REJECTED) emptyList() else
            repo.candidates(roundId).map { CandidateView(it.id, it.status, assetUrl(it.assetId)) }
        return RoundView(r.id, r.sessionId, r.photoId, r.status, candidates, errorInfo(r.errorCode, false), quotas.of(r.sessionId))
    }

    /** 계약 2.6. 끝난(SUCCEEDED) 라운드의 성공한 후보만 고를 수 있다. 다시 고르면 새 캐릭터다. */
    fun select(sessionId: String, body: SelectionRequest): CharacterView {
        sessions.findSession(sessionId) ?: throw ApiException.notFound("세션을 찾을 수 없어요.")
        val candidateId = body.candidateId?.takeIf { it.isNotBlank() } ?: throw ApiException.invalid("후보를 골라 주세요.", "candidateId")
        val cand = repo.findCandidate(candidateId)
        val round = cand?.let { repo.findRound(it.roundId) }
        if (cand == null || round == null || round.sessionId != sessionId) throw ApiException.notFound("후보를 찾을 수 없어요.")
        val assetId = cand.assetId
        if (cand.status != JobStatus.SUCCEEDED || round.status != JobStatus.SUCCEEDED || assetId == null || round.palette == null) {
            throw ApiException.invalidState("아직 고를 수 없는 후보예요.")
        }
        val id = sessions.newId("chr")
        tx.executeWithoutResult { repo.insertCharacter(id, sessionId, candidateId, assetId, round.palette, now()) }
        return CharacterService.view(repo, repo.findCharacter(id)!!)
    }
}
