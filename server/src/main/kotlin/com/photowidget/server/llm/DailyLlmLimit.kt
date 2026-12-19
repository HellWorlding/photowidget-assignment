package com.photowidget.server.llm

import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * 하루(Asia/Seoul) Claude 호출 수의 상한. 모든 호출(재시도 포함)이 [tryConsume] 을 거친다.
 * 서버 1대 전제라 JVM 락으로 직렬화한다(이미지 상한과 같은 방식).
 */
@Component
class DailyLlmLimit(
    private val db: JdbcClient,
    private val clock: Clock,
    @Value("\${app.limits.daily-llm-calls:300}") val limit: Int,
) {
    private val lock = Any()
    private val kst = ZoneId.of("Asia/Seoul")

    private fun today(): LocalDate = LocalDate.ofInstant(clock.instant(), kst)

    private fun used(day: LocalDate): Int =
        db.sql("SELECT calls FROM daily_llm_usage WHERE usage_date = ?").param(day).query(Int::class.java).optional().orElse(0)

    fun used(): Int = synchronized(lock) { used(today()) }

    /** 호출 하나를 센다. 상한이면 세지 않고 false. */
    fun tryConsume(): Boolean = synchronized(lock) {
        val day = today()
        val n = used(day)
        if (n >= limit) return false
        val updated = db.sql("UPDATE daily_llm_usage SET calls = ? WHERE usage_date = ?").params(n + 1, day).update()
        if (updated == 0) db.sql("INSERT INTO daily_llm_usage (usage_date, calls) VALUES (?, ?)").params(day, n + 1).update()
        true
    }
}
