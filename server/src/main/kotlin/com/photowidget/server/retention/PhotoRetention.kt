package com.photowidget.server.retention

import com.photowidget.server.storage.FileStore
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.temporal.ChronoUnit

/** 업로드 원본 사진의 삭제 표시(photos.deleted_at). 생성된 캐릭터 이미지(자산)는 다루지 않는다. */
@Component
class PhotoRetentionRepository(private val db: JdbcClient) {
    /** [cutoff] 보다 먼저 올라왔고 아직 안 지운 사진 id. 시각은 같은 형식의 UTC 문자열이라 사전순이 시간순이다. */
    fun expiredBefore(cutoff: String): List<String> =
        db.sql("SELECT id FROM photos WHERE deleted_at IS NULL AND created_at < ?").param(cutoff)
            .query(String::class.java).list().filterNotNull()

    fun markDeleted(photoId: String, at: String) {
        db.sql("UPDATE photos SET deleted_at = ? WHERE id = ?").params(at, photoId).update()
    }

    fun isDeleted(photoId: String): Boolean =
        db.sql("SELECT COUNT(*) FROM photos WHERE id = ? AND deleted_at IS NOT NULL").param(photoId)
            .query(Long::class.java).single() > 0
}

@Component
class PhotoRetention(
    private val repo: PhotoRetentionRepository,
    private val files: FileStore,
    private val clock: Clock,
    @Value("\${app.retention.photo-hours:24}") private val photoHours: Long,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** [photoHours] 시간보다 오래된 원본 사진 파일을 지우고 표시한다. 지운 수를 돌려준다. */
    fun sweep(): Int {
        val now = clock.instant().truncatedTo(ChronoUnit.SECONDS)
        var count = 0
        for (id in repo.expiredBefore(now.minus(photoHours, ChronoUnit.HOURS).toString())) {
            try {
                files.deletePhoto(id)
                repo.markDeleted(id, now.toString())
                count++
            } catch (e: Exception) {
                log.warn("사진 삭제 실패: {}", e.javaClass.name)
            }
        }
        if (count > 0) log.info("만료된 업로드 사진 {}장을 지웠다", count)
        return count
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 3_600_000)
    fun scheduled() {
        try { sweep() } catch (e: Exception) { log.warn("사진 정리 실패: {}", e.javaClass.name) }
    }
}
