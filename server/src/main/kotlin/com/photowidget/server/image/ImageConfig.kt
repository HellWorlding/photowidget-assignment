package com.photowidget.server.image

import com.photowidget.server.config.ProviderKeys
import com.photowidget.server.port.ImageProvider
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Condition
import org.springframework.context.annotation.ConditionContext
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration
import org.springframework.core.type.AnnotatedTypeMetadata

/** `app.providers.image` = real | fake | auto(없으면 auto). auto 는 `OPENAI_API_KEY` 가 있으면 real. */
private fun useReal(c: ConditionContext): Boolean {
    val mode = c.environment.getProperty("app.providers.image", "auto").trim().lowercase()
    val hasKey = !c.environment.getProperty("OPENAI_API_KEY", "").isNullOrBlank()
    return mode == "real" || (mode == "auto" && hasKey)
}

class RealImageCondition : Condition {
    override fun matches(context: ConditionContext, metadata: AnnotatedTypeMetadata) = useReal(context)
}

class FakeImageCondition : Condition {
    override fun matches(context: ConditionContext, metadata: AnnotatedTypeMetadata) = !useReal(context)
}

@Configuration
class ImageConfig {
    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    @Conditional(RealImageCondition::class)
    fun openAiImageProvider(
        keys: ProviderKeys,
        @Value("\${app.image.base-url:https://api.openai.com}") baseUrl: String,
        @Value("\${app.image.model:gpt-image-2.5-sunburst}") model: String,
        @Value("\${app.image.size:1024x1024}") size: String,
        @Value("\${app.image.quality:medium}") quality: String,
        @Value("\${app.image.response-timeout-sec:80}") responseTimeoutSec: Long,
    ): ImageProvider {
        require(keys.openAiApiKey.isNotBlank()) { "app.providers.image=real 인데 OPENAI_API_KEY 가 없다" }
        log.info("image provider: real (model={}, size={}, quality={})", model, size, quality)
        return OpenAiImageProvider(
            OpenAiImageSettings(keys.openAiApiKey, baseUrl, model, size, quality, responseTimeoutSec = responseTimeoutSec),
        )
    }

    @Bean
    fun imageProviderModeLog(@Value("\${app.providers.image:auto}") mode: String, keys: ProviderKeys): ImageModeLogger {
        if (!(mode.trim().equals("real", true) || (mode.trim().equals("auto", true) && keys.openAiApiKey.isNotBlank()))) {
            log.info("image provider: fake")
        }
        return ImageModeLogger
    }

    object ImageModeLogger
}
