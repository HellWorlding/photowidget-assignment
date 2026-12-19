package com.photowidget.server.quota

import com.photowidget.server.port.ImageProvider
import com.photowidget.server.port.ImageResult
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * 하루(Asia/Seoul) 이미지 공급자 호출 수의 상한. 수는 DB 에 있다. 서버 1대 전제라 JVM 락으로 직렬화한다.
 * 시작 검사([remaining])는 예약이 아니다 — 상한을 지키는 것은 호출마다의 [tryConsume] 다.
 */
@Component
class DailyImageLimit(
    private val db: JdbcClient,
    private val clock: Clock,
    @Value("\${app.limits.daily-image-calls:60}") val limit: Int,
) {
    private val lock = Any()

    private fun today(): LocalDate = LocalDate.ofInstant(clock.instant(), KST)

    private fun used(day: LocalDate): Int =
        db.sql("SELECT image_calls FROM daily_usage WHERE usage_date = ?").param(day).query(Int::class.java).optional().orElse(0)

    fun remaining(): Int = synchronized(lock) { maxOf(0, limit - used(today())) }

    /** 호출 하나를 센다. 상한이면 세지 않고 false. */
    fun tryConsume(): Boolean = synchronized(lock) {
        val day = today()
        val n = used(day)
        if (n >= limit) return false
        val updated = db.sql("UPDATE daily_usage SET image_calls = ? WHERE usage_date = ?").params(n + 1, day).update()
        if (updated == 0) db.sql("INSERT INTO daily_usage (usage_date, image_calls) VALUES (?, ?)").params(day, n + 1).update()
        true
    }

    companion object {
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

/** 공급자 호출(생성·편집, 재시도·실패 포함)을 센다. 상한이면 공급자에 나가지 않고 실패로 돌려준다. */
class LimitedImageProvider(val delegate: ImageProvider, private val limit: () -> DailyImageLimit) : ImageProvider {
    override fun generate(prompt: String, referencePhoto: ByteArray, referenceMime: String): ImageResult =
        if (limit().tryConsume()) delegate.generate(prompt, referencePhoto, referenceMime) else CAPPED

    override fun edit(prompt: String, basePng: ByteArray): ImageResult =
        if (limit().tryConsume()) delegate.edit(prompt, basePng) else CAPPED

    private companion object {
        val CAPPED = ImageResult.Failed("daily limit")
    }
}

/** 어느 구현(가짜·진짜)의 [ImageProvider] 빈이든 [LimitedImageProvider] 로 감싼다. */
@Component
class ImageLimitPostProcessor(private val limit: ObjectProvider<DailyImageLimit>) : BeanPostProcessor {
    override fun postProcessAfterInitialization(bean: Any, beanName: String): Any =
        if (bean is ImageProvider && bean !is LimitedImageProvider) LimitedImageProvider(bean) { limit.getObject() } else bean
}
