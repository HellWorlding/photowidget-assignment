package com.photowidget.server.port

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration
import com.photowidget.server.session.CUSTOM
import com.photowidget.server.session.quoteUserText
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

/** 프롬프트에 항상 들어가야 하는 금지 항목. 진짜 구현(brief/)도 이 목록을 쓴다. */
val BASE_NEGATIVES = listOf(
    "text", "letters", "watermark", "sexual", "violent", "real person likeness", "existing franchise character",
)

/** 다시 뽑기 요청을 프롬프트에 넣을 때의 최대 코드 포인트 수. */
const val REQUEST_PROMPT_MAX = 120

private fun jsonStr(t: String?) = if (t == null) "null" else "\"" + t.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/** 설문에서 바로 만든 기본 Brief. LLM 을 부르지 않는다. 진짜 구현이 실패했을 때의 대체로도 쓴다. */
class FakeBriefGenerator : BriefGenerator {
    override fun generate(input: BriefInput): GeneratedBrief {
        val s = input.survey
        // 고정 칩은 옛 문구 그대로, 사용자 글은 따옴표로 감싼 서술어로만 쓴다.
        val styleDesc = if (s.style == CUSTOM) "in the style of ${s.effectiveStyle}," else s.style
        val userRequest = input.rerollRequest?.takeIf { it.isNotBlank() }?.let { " User request: ${quoteUserText(it.replace('\n', ' '), REQUEST_PROMPT_MAX)}." } ?: ""
        val variations = listOf("smiling, front view", "waving one hand", "winking, slightly tilted")
        val prompts = variations.map {
            "A $styleDesc character illustration based on the reference photo. Mood: ${s.effectiveMood}. $it.$userRequest " +
                "Full body, centered, 10% margin. Transparent background. Sticker-like clean edges. No text. " +
                "Avoid: ${BASE_NEGATIVES.joinToString(", ")}."
        }
        val palette = Palette("#E8571E", "#5E8C3A", "#FFF4E8", "#3A2A20")
        val json = """{"briefVersion":1,"source":"default","style":"${s.style}","styleText":${jsonStr(s.styleText)},"moodText":${jsonStr(s.moodText)}}"""
        return GeneratedBrief(json, palette, prompts)
    }

    override fun planEdit(briefJson: String, instruction: String) =
        EditPlan("$instruction Keep everything else identical: face, proportions, style, colors, transparent background. " +
                "Avoid: ${BASE_NEGATIVES.joinToString(", ")}.")
}

/**
 * 색만 다른 투명 PNG 를 돌려준다. 지연과 실패를 흉내 낼 수 있다.
 * 지연은 프롬프트마다 다르게(기준 × 1.0 / 1.6 / 2.2) 줘서 후보가 한 장씩 끝나는 모습이 보이게 한다.
 * [failure]: none | all(전부 실패) | first(같은 프롬프트의 첫 호출만 실패 — 재시도하면 성공) | reject(전부 안전 거부)
 */
class FakeImageProvider(private val delayMs: Long = 0, private val failure: String = "none") : ImageProvider {
    private val calls = AtomicInteger()
    private val seenPrompts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val callCount: Int get() = calls.get()

    override fun generate(prompt: String, referencePhoto: ByteArray, referenceMime: String) = respond(prompt)

    override fun edit(prompt: String, basePng: ByteArray) = respond(prompt)

    private fun respond(prompt: String): ImageResult {
        val n = calls.incrementAndGet()
        if (delayMs > 0) Thread.sleep((delayMs * (1.0 + 0.6 * Math.floorMod(prompt.hashCode(), 3))).toLong())
        return when (failure) {
            "all" -> ImageResult.Failed("fake failure")
            "first" -> if (seenPrompts.add(prompt)) ImageResult.Failed("fake failure") else ImageResult.Success(png(n))
            "reject" -> ImageResult.Rejected()
            else -> ImageResult.Success(png(n))
        }
    }

    private fun png(n: Int): ByteArray {
        val img = BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color.getHSBColor((n * 0.23f) % 1f, 0.65f, 0.95f)
        g.fillOval(96, 136, 320, 320) // 몸
        g.fillOval(226, 76, 60, 90) // 꼭지
        g.color = Color(40, 30, 25)
        g.fillOval(196, 256, 28, 28)
        g.fillOval(288, 256, 28, 28)
        g.drawArc(216, 296, 80, 50, 200, 140)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }
}

class AllowAllClassifier : CommentClassifier {
    override fun classify(comment: String) = Classification.Allow
}

@Configuration
class PortConfig {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    @ConditionalOnProperty(name = ["app.providers.brief"], havingValue = "fake", matchIfMissing = true)
    fun fakeBriefGenerator(): BriefGenerator = FakeBriefGenerator()

    @Bean
    @Conditional(com.photowidget.server.image.FakeImageCondition::class)
    fun fakeImageProvider(
        @Value("\${app.fake.image-delay-ms:0}") delayMs: Long,
        @Value("\${app.fake.image-failure:none}") failure: String,
    ): ImageProvider = FakeImageProvider(delayMs, failure)

    @Bean
    @ConditionalOnProperty(name = ["app.providers.classifier"], havingValue = "fake", matchIfMissing = true)
    fun allowAllClassifier(): CommentClassifier = AllowAllClassifier()
}
