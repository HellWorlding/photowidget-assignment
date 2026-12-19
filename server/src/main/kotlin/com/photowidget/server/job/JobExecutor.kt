package com.photowidget.server.job

import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** 계약 1.3. 앱에는 PENDING|RUNNING|SUCCEEDED|FAILED|REJECTED 만 나간다(CANCELLED 는 예약). */
object JobStatus {
    const val PENDING = "PENDING"
    const val RUNNING = "RUNNING"
    const val SUCCEEDED = "SUCCEEDED"
    const val FAILED = "FAILED"
    const val REJECTED = "REJECTED"
    val ACTIVE = listOf(PENDING, RUNNING)
}

/** 작업 시간 초과(계약 1.3 의 90초 [제안]). 설정 `app.job.timeout-ms` 로 바꾼다. */
@Component
class JobSettings(@Value("\${app.job.timeout-ms:90000}") val timeoutMs: Long)

/**
 * 프로세스 안 실행기. 작업은 가상 스레드에서 돌고, 시간 초과는 별도 감시 스레드가 [onTimeout] 을 부른다.
 * 시간이 지난 뒤 늦게 끝난 작업의 결과는 호출한 쪽이 조건부 UPDATE 로 버린다.
 */
@Component
class JobExecutor(private val settings: JobSettings) {
    private val log = LoggerFactory.getLogger(javaClass)
    val workers: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()
    private val watchdog: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "job-watchdog").apply { isDaemon = true } }

    fun submit(work: Runnable, onTimeout: Runnable) {
        val timer = watchdog.schedule({
            try { onTimeout.run() } catch (e: Exception) { log.error("시간 초과 처리 실패: {}", e.javaClass.name) }
        }, settings.timeoutMs, TimeUnit.MILLISECONDS)
        workers.submit {
            try { work.run() } finally { timer.cancel(false) }
        }
    }

    @PreDestroy
    fun shutdown() {
        watchdog.shutdownNow()
        workers.shutdownNow()
    }
}
