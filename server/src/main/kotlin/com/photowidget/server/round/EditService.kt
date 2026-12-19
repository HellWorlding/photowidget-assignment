package com.photowidget.server.round

import com.photowidget.server.job.JobExecutor
import com.photowidget.server.job.JobStatus
import com.photowidget.server.port.BriefGenerator
import com.photowidget.server.port.Classification
import com.photowidget.server.port.CommentClassifier
import com.photowidget.server.port.ImageProvider
import com.photowidget.server.port.ImageResult
import com.photowidget.server.quota.DailyImageLimit
import com.photowidget.server.quota.QuotaPolicy
import com.photowidget.server.quota.QuotaStore
import com.photowidget.server.session.SessionRepository
import com.photowidget.server.storage.FileStore
import com.photowidget.server.web.ApiException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.temporal.ChronoUnit

const val MAX_INSTRUCTION_LENGTH = 300

/** 수정 한 번(계약 2.7·2.8). 차감은 [finish] 의 트랜잭션 안에서만 한다. */
@Service
class EditService(
    private val repo: RoundRepository,
    private val sessions: SessionRepository,
    private val quotas: QuotaStore,
    private val daily: DailyImageLimit,
    private val files: FileStore,
    private val briefs: BriefGenerator,
    private val images: ImageProvider,
    private val classifier: CommentClassifier,
    private val exec: JobExecutor,
    private val clock: Clock,
    txManager: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val tx = TransactionTemplate(txManager)
    private val lock = Any()

    private fun now() = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString()

    /** 검사 순서: 캐릭터 → 키 → 같은 키 → 본문 → 기준 버전 → 코멘트 분류 → 진행 중 → 횟수 → 하루 상한. */
    fun start(characterId: String, keyHeader: String?, body: StartEditRequest): EditStarted {
        val ch = repo.findCharacter(characterId) ?: throw ApiException.notFound("캐릭터를 찾을 수 없어요.")
        val key = requireKey(keyHeader)
        repo.findEditByKey(characterId, key)?.let { return EditStarted(it.id, JobStatus.PENDING, quotas.of(ch.sessionId)) }
        val instruction = body.instruction?.trim()?.takeIf { it.isNotEmpty() } ?: throw ApiException.invalid("어떻게 고칠지 적어 주세요.", "instruction")
        if (instruction.length > MAX_INSTRUCTION_LENGTH) throw ApiException.invalid("수정 내용은 300자 이하로 적어 주세요.", "instruction")
        val base = body.baseVersion ?: throw ApiException.invalid("기준 버전을 보내 주세요.", "baseVersion")
        repo.versionAsset(characterId, base) ?: throw ApiException.notFound("그 버전을 찾을 수 없어요.")
        (classifier.classify(instruction) as? Classification.Reject)?.let { throw ApiException.safetyRejected(it.reason) }

        val id = synchronized(lock) {
            repo.findEditByKey(characterId, key)?.let { return EditStarted(it.id, JobStatus.PENDING, quotas.of(ch.sessionId)) }
            repo.activeEditId(ch.sessionId)?.let { throw ApiException.jobInProgress(it) }
            if (!QuotaPolicy.editAllowed(quotas.of(ch.sessionId).editsUsed)) throw ApiException.quotaExceeded("edit")
            if (daily.remaining() < 1) throw ApiException.dailyLimitReached()
            val newId = sessions.newId("edt")
            tx.executeWithoutResult { repo.insertEdit(newId, characterId, ch.sessionId, base, instruction, key, now()) }
            newId
        }
        exec.submit({ run(id) }, { closeAsFailed(id) })
        return EditStarted(id, JobStatus.PENDING, quotas.of(ch.sessionId))
    }

    fun view(editId: String): EditView {
        val e = repo.findEdit(editId) ?: throw ApiException.notFound("작업을 찾을 수 없어요.")
        return EditView(
            e.id, e.characterId, e.status, e.baseVersion, e.resultVersion, e.layoutOnly,
            errorInfo(e.errorCode, true), quotas.of(e.sessionId),
        )
    }

    fun closeAsFailed(editId: String) {
        tx.executeWithoutResult { repo.failEdit(editId, "UPSTREAM_FAILED", now()) }
    }

    private fun run(editId: String) {
        try {
            runInner(editId)
        } catch (e: Throwable) {
            log.error("수정 실행 오류: {}", e.javaClass.name)
            closeAsFailed(editId)
        }
    }

    private fun runInner(editId: String) {
        val e = repo.findEdit(editId) ?: return
        if (!repo.markEditRunning(editId)) return
        val plan = briefs.planEdit(repo.briefJsonOf(e.characterId) ?: "", e.instruction)
        if (plan.rejected) return finish(e, JobStatus.REJECTED, "SAFETY_REJECTED", false, null)
        if (plan.layoutOnly) return finish(e, JobStatus.SUCCEEDED, null, layoutOnly = true, assetId = null)

        val basePng = repo.versionAsset(e.characterId, e.baseVersion)?.let(files::readAsset) ?: return closeAsFailed(editId)
        when (val r = images.edit(plan.prompt, basePng)) {
            is ImageResult.Success ->
                if (hasAlphaChannel(r.png)) {
                    val assetId = sessions.newId("ast")
                    files.putAsset(assetId, r.png)
                    finish(e, JobStatus.SUCCEEDED, null, layoutOnly = false, assetId = assetId)
                } else {
                    finish(e, JobStatus.FAILED, "UPSTREAM_FAILED", false, null)
                }
            is ImageResult.Rejected -> finish(e, JobStatus.REJECTED, "SAFETY_REJECTED", false, null)
            is ImageResult.Failed -> finish(e, JobStatus.FAILED, "UPSTREAM_FAILED", false, null)
        }
    }

    private fun finish(e: EditRow, status: String, error: String?, layoutOnly: Boolean, assetId: String?) {
        tx.executeWithoutResult {
            if (!repo.finishEdit(e.id, status, error, layoutOnly, now())) return@executeWithoutResult
            if (assetId != null) {
                val v = repo.addVersion(e.characterId, assetId, e.baseVersion, e.instruction, now())
                repo.setEditResult(e.id, v)
                repo.setAdopted(e.characterId, v)
                quotas.chargeEdit(e.sessionId)
            }
        }
    }
}
