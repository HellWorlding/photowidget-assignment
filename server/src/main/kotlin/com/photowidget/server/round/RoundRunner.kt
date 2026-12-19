package com.photowidget.server.round

import com.photowidget.server.job.JobExecutor
import com.photowidget.server.job.JobStatus
import com.photowidget.server.port.BriefGenerator
import com.photowidget.server.port.BriefInput
import com.photowidget.server.port.ImageProvider
import com.photowidget.server.port.ImageResult
import com.photowidget.server.quota.QuotaStore
import com.photowidget.server.session.SessionRepository
import com.photowidget.server.storage.FileStore
import com.photowidget.server.storage.ImageFormat
import com.photowidget.server.storage.StoredPhoto
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.concurrent.CompletableFuture

private enum class Outcome { SUCCESS, FAILED, REJECTED }

fun mimeOf(f: ImageFormat) = when (f) {
    ImageFormat.JPEG -> "image/jpeg"
    ImageFormat.PNG -> "image/png"
    ImageFormat.HEIC -> "image/heic"
}

/** 라운드 한 번의 실행(설계 3.2). 차감은 [finish] 의 트랜잭션 안에서만 한다. */
@Component
class RoundRunner(
    private val repo: RoundRepository,
    private val sessions: SessionRepository,
    private val files: FileStore,
    private val briefs: BriefGenerator,
    private val images: ImageProvider,
    private val exec: JobExecutor,
    private val quota: QuotaStore,
    private val clock: Clock,
    txManager: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val tx = TransactionTemplate(txManager)

    private fun now() = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString()

    fun launch(roundId: String) {
        exec.submit({ run(roundId) }, { closeAsFailed(roundId) })
    }

    fun closeAsFailed(roundId: String) {
        tx.executeWithoutResult { repo.failRound(roundId, "UPSTREAM_FAILED", now()) }
    }

    private fun run(roundId: String) {
        try {
            runInner(roundId)
        } catch (e: Throwable) {
            log.error("라운드 실행 오류: {}", e.javaClass.name)
            closeAsFailed(roundId)
        }
    }

    private fun runInner(roundId: String) {
        val round = repo.findRound(roundId) ?: return
        if (!repo.markRoundRunning(roundId)) return
        val photo = files.readPhoto(round.photoId)
        val survey = sessions.findSurvey(round.sessionId)
        if (photo == null || survey == null) return closeAsFailed(roundId)

        val brief = briefs.generate(BriefInput(survey, photo.bytes, mimeOf(photo.format)))
        if (brief.prompts.isEmpty()) return closeAsFailed(roundId)
        repo.saveBrief(roundId, brief.briefJson, brief.palette)

        val outcomes = repo.candidates(roundId).mapIndexed { i, c ->
            CompletableFuture.supplyAsync({ runCandidate(c.id, brief.prompts[i % brief.prompts.size], photo) }, exec.workers)
        }.map { it.join() }
        finish(round, outcomes)
    }

    /** 장당 실패는 1회 재시도, 안전 거부는 재시도 없음. 끝나는 대로 후보 상태를 저장한다. */
    private fun runCandidate(candidateId: String, prompt: String, photo: StoredPhoto): Outcome {
        fun attempt(): ImageResult = try {
            images.generate(prompt, photo.bytes, mimeOf(photo.format))
        } catch (e: Exception) {
            ImageResult.Failed(e.javaClass.name)
        }
        var result = attempt()
        if (result is ImageResult.Failed) result = attempt()
        return when (result) {
            is ImageResult.Success ->
                if (hasAlphaChannel(result.png)) {
                    val assetId = sessions.newId("ast")
                    files.putAsset(assetId, result.png)
                    repo.finishCandidate(candidateId, JobStatus.SUCCEEDED, assetId)
                    Outcome.SUCCESS
                } else {
                    repo.finishCandidate(candidateId, JobStatus.FAILED, null)
                    Outcome.FAILED
                }
            is ImageResult.Rejected -> repo.finishCandidate(candidateId, JobStatus.REJECTED, null).let { Outcome.REJECTED }
            is ImageResult.Failed -> repo.finishCandidate(candidateId, JobStatus.FAILED, null).let { Outcome.FAILED }
        }
    }

    private fun finish(round: RoundRow, outcomes: List<Outcome>) {
        val ok = outcomes.any { it == Outcome.SUCCESS }
        val (status, error) = when {
            ok -> JobStatus.SUCCEEDED to null
            outcomes.all { it == Outcome.REJECTED } -> JobStatus.REJECTED to "SAFETY_REJECTED"
            else -> JobStatus.FAILED to "UPSTREAM_FAILED"
        }
        tx.executeWithoutResult {
            if (repo.finishRound(round.id, status, error, now()) && ok) quota.chargeRound(round.sessionId)
        }
    }
}
