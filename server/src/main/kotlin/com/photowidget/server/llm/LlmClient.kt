package com.photowidget.server.llm

import com.photowidget.server.config.ProviderKeys
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration

/** 설정값. 기본값은 여기에 둔다(application.properties 에는 켜고 끄는 줄만). */
@Component
class LlmSettings(
    @Value("\${app.llm.base-url:https://api.anthropic.com}") val baseUrl: String,
    @Value("\${app.llm.api-version:2026-10-21}") val apiVersion: String,
    @Value("\${app.llm.brief-model:claude-sonnet-5-5}") val briefModel: String,
    @Value("\${app.llm.fast-model:claude-haiku-5-5}") val fastModel: String,
    @Value("\${app.llm.connect-timeout-sec:10}") val connectTimeoutSec: Long,
    @Value("\${app.llm.response-timeout-sec:60}") val responseTimeoutSec: Long,
    /** Brief 는 라운드 작업(90초) 안에서 돈다. 이 시간을 넘으면 기본 Brief 로 대체해야 이미지에 시간이 남는다. */
    @Value("\${app.llm.brief-timeout-sec:40}") val briefTimeoutSec: Long,
    /** 분류기는 설문 저장 한 번에 최대 3번 직렬로 돈다. 앱 요청 시간 초과(60초) 안에 끝나도록 짧게 둔다. 넘으면 fail-closed(502). */
    @Value("\${app.llm.classifier-timeout-sec:15}") val classifierTimeoutSec: Long,
)

data class LlmUsage(val inputTokens: Int, val outputTokens: Int)

/** 한 번의 Messages API 요청. [content] 는 user 메시지의 content 배열(text·image 블록). */
class LlmRequest(
    val purpose: String,
    val model: String,
    val system: String,
    val content: List<Map<String, Any?>>,
    val schema: Map<String, Any?>,
    val maxTokens: Int,
    val timeoutSec: Long? = null,
)

sealed interface LlmResult {
    /** [text] 는 구조화 출력의 JSON 문자열. */
    data class Ok(val text: String, val usage: LlmUsage) : LlmResult

    /** `stop_reason == refusal`. */
    data object Refused : LlmResult

    /** 하루 호출 상한. HTTP 요청은 나가지 않았다. */
    data object Capped : LlmResult

    /** HTTP 오류·시간 초과·키 없음·깨진 응답. [retryable] 은 한 번 더 불러 볼 만한 실패(5xx·429 등). 시간 초과는 아니다. */
    data class Failed(val message: String, val retryable: Boolean = false) : LlmResult
}

/**
 * Anthropic Messages API 를 부르는 작은 클라이언트(JDK HttpClient). 모든 호출 앞에서 하루 상한을 센다.
 * 로그에는 목적·모델·지연·상태·토큰 수만 남긴다(키, 요청 본문, 이미지, 응답 본문은 남기지 않는다).
 */
@Component
class LlmClient(
    private val settings: LlmSettings,
    private val keys: ProviderKeys,
    private val limit: DailyLlmLimit,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper: JsonMapper = JsonMapper.builder().build()
    private val http: HttpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(settings.connectTimeoutSec))
        .build()

    fun call(r: LlmRequest): LlmResult {
        val key = keys.anthropicApiKey
        if (key.isBlank()) return LlmResult.Failed("no api key")
        if (!limit.tryConsume()) {
            log.warn("llm purpose={} status=capped", r.purpose)
            return LlmResult.Capped
        }
        val body = mapper.writeValueAsString(
            linkedMapOf(
                "model" to r.model,
                "max_tokens" to r.maxTokens,
                "system" to r.system,
                "messages" to listOf(mapOf("role" to "user", "content" to r.content)),
                "output_config" to mapOf("format" to mapOf("type" to "json_schema", "schema" to r.schema)),
            ),
        )
        val request = HttpRequest.newBuilder(URI.create(settings.baseUrl.trimEnd('/') + "/v1/messages"))
            .timeout(Duration.ofSeconds(r.timeoutSec ?: settings.responseTimeoutSec))
            .header("x-api-key", key)
            .header("anthropic-version", settings.apiVersion)
            .header("content-type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val started = System.nanoTime()
        val result = try {
            parse(http.send(request, HttpResponse.BodyHandlers.ofString()))
        } catch (e: HttpTimeoutException) {
            LlmResult.Failed("timeout")
        } catch (e: IOException) {
            LlmResult.Failed("io " + e.javaClass.simpleName, retryable = true)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            LlmResult.Failed("interrupted")
        } catch (e: Exception) {
            LlmResult.Failed("error " + e.javaClass.simpleName)
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        val (status, tokens) = when (result) {
            is LlmResult.Ok -> "ok" to "in=${result.usage.inputTokens} out=${result.usage.outputTokens}"
            is LlmResult.Refused -> "refused" to ""
            is LlmResult.Capped -> "capped" to ""
            is LlmResult.Failed -> "failed(${result.message})" to ""
        }
        log.info("llm purpose={} model={} status={} ms={} {}", r.purpose, r.model, status, ms, tokens)
        return result
    }

    private fun parse(res: HttpResponse<String>): LlmResult {
        val code = res.statusCode()
        if (code != 200) return LlmResult.Failed("http $code ${errorSummary(res.body())}".trim(), retryable = code == 429 || code >= 500)
        val root: JsonNode = try { mapper.readTree(res.body()) } catch (e: Exception) { return LlmResult.Failed("bad json") }
        if (root.path("stop_reason").asString("") == "refusal") return LlmResult.Refused
        val text = root.path("content").values().asSequence()
            .firstOrNull { it.path("type").asString("") == "text" }?.path("text")?.asString("")
        if (text.isNullOrBlank()) return LlmResult.Failed("no text")
        val usage = LlmUsage(root.path("usage").path("input_tokens").asInt(0), root.path("usage").path("output_tokens").asInt(0))
        return LlmResult.Ok(text, usage)
    }

    /** API 오류 본문의 종류와 짧은 설명만(요청 형식을 고치는 데 필요). 요청 본문·이미지는 오류 본문에 없다. */
    private fun errorSummary(body: String): String = try {
        val e = mapper.readTree(body).path("error")
        (e.path("type").asString("") + " " + e.path("message").asString("")).replace(Regex("\\s+"), " ").trim().take(300)
    } catch (e: Exception) {
        ""
    }

    companion object {
        fun text(t: String): Map<String, Any?> = mapOf("type" to "text", "text" to t)

        fun image(base64: String, mediaType: String): Map<String, Any?> =
            mapOf("type" to "image", "source" to mapOf("type" to "base64", "media_type" to mediaType, "data" to base64))
    }
}
