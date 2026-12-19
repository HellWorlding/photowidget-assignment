package com.photowidget.server.llm

import com.photowidget.server.analysis.ClaudePhotoAnalyzer
import com.photowidget.server.analysis.NoPhotoAnalyzer
import com.photowidget.server.analysis.PhotoAnalyzer
import com.photowidget.server.brief.ClaudeBriefGenerator
import com.photowidget.server.config.ProviderKeys
import com.photowidget.server.port.AllowAllClassifier
import com.photowidget.server.port.BriefGenerator
import com.photowidget.server.port.CommentClassifier
import com.photowidget.server.port.FakeBriefGenerator
import com.photowidget.server.port.ImageProvider
import com.photowidget.server.quota.LimitedImageProvider
import com.photowidget.server.safety.ClaudeCommentClassifier
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener

/**
 * `app.providers.<brief|classifier|analysis>` = `auto`(기본: 키가 있으면 진짜, 없으면 가짜) | `real` | `fake`.
 * `fake` 일 때는 port/PortConfig 가 가짜를 등록하므로 여기서는 등록하지 않는다(분석기만 여기서 가짜를 만든다).
 */
fun useReal(mode: String, key: String): Boolean = when (mode.trim().lowercase()) {
    "real" -> true
    "fake" -> false
    else -> key.isNotBlank()
}

@Configuration
class LlmProviderConfig(
    private val llm: LlmClient,
    private val settings: LlmSettings,
    private val keys: ProviderKeys,
    @Value("\${app.providers.brief:fake}") private val briefMode: String,
    @Value("\${app.providers.classifier:fake}") private val classifierMode: String,
    @Value("\${app.providers.analysis:auto}") private val analysisMode: String,
) {
    private val key get() = keys.anthropicApiKey

    @Bean
    @ConditionalOnExpression("'\${app.providers.brief:fake}' != 'fake'")
    fun claudeBriefGenerator(): BriefGenerator =
        if (useReal(briefMode, key)) ClaudeBriefGenerator(llm, settings) else FakeBriefGenerator()

    @Bean
    @ConditionalOnExpression("'\${app.providers.classifier:fake}' != 'fake'")
    fun claudeClassifier(): CommentClassifier =
        if (useReal(classifierMode, key)) ClaudeCommentClassifier(llm, settings) else AllowAllClassifier()

    @Bean
    fun photoAnalyzer(): PhotoAnalyzer = if (useReal(analysisMode, key)) ClaudePhotoAnalyzer(llm, settings) else NoPhotoAnalyzer()
}

/** 시작 로그에 포트마다 real/fake 한 줄. 키 값은 출력하지 않는다. */
@Configuration
class ProviderReport(
    private val brief: BriefGenerator,
    private val classifier: CommentClassifier,
    private val analyzer: PhotoAnalyzer,
    private val image: ImageProvider,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener(ApplicationReadyEvent::class)
    fun report() {
        val img = (image as? LimitedImageProvider)?.delegate ?: image
        fun label(o: Any) = if (o is FakeBriefGenerator || o is AllowAllClassifier || o is NoPhotoAnalyzer || o.javaClass.simpleName.startsWith("Fake")) "fake" else "real"
        log.info("providers: brief={} classifier={} analysis={} image={}", label(brief), label(classifier), label(analyzer), label(img))
    }
}
