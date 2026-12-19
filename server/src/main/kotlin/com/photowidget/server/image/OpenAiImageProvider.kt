package com.photowidget.server.image

import com.photowidget.server.port.ImageProvider
import com.photowidget.server.port.ImageResult
import org.slf4j.LoggerFactory
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** OpenAI Images API 설정. 값은 전부 설정으로 바꿀 수 있고 기본값은 공식 문서(2026-12-20 확인) 기준이다. */
data class OpenAiImageSettings(
    val apiKey: String,
    val baseUrl: String = "https://api.openai.com",
    val model: String = "gpt-image-2.5-sunburst",
    val size: String = "1024x1024",
    val quality: String = "medium",
    val connectTimeoutSec: Long = 10,
    val responseTimeoutSec: Long = 80,
    /** 100만 토큰당 달러: 이미지 입력 / 텍스트 입력 / 이미지 출력. */
    val priceImageInput: Double = 8.0,
    val priceTextInput: Double = 5.0,
    val priceImageOutput: Double = 30.0,
) {
    override fun toString() = "OpenAiImageSettings(model=$model, size=$size, quality=$quality)"
}

/**
 * OpenAI 이미지 편집 엔드포인트(`POST /v1/images/edits`, 멀티파트)로 후보·수정을 만든다.
 * 예외를 던지지 않는다. 로그에는 모델·지연·상태·토큰만 남기고 키·프롬프트·이미지는 남기지 않는다.
 */
class OpenAiImageProvider(private val s: OpenAiImageSettings) : ImageProvider {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = JsonMapper.builder().build()
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(s.connectTimeoutSec))
        .build()

    override fun generate(prompt: String, referencePhoto: ByteArray, referenceMime: String): ImageResult {
        val ext = SUPPORTED_INPUT[referenceMime.lowercase()]
            ?: return ImageResult.Failed("unsupported input").also { log.warn("image provider: 지원하지 않는 입력 형식 {}", referenceMime) }
        return call("generate", prompt, referencePhoto, referenceMime, "reference.$ext")
    }

    override fun edit(prompt: String, basePng: ByteArray): ImageResult =
        call("edit", prompt, basePng, "image/png", "base.png")

    private fun call(kind: String, prompt: String, image: ByteArray, mime: String, filename: String): ImageResult {
        val started = System.nanoTime()
        fun ms() = (System.nanoTime() - started) / 1_000_000
        val result: ImageResult = try {
            val boundary = "pw" + UUID.randomUUID().toString().replace("-", "")
            val req = HttpRequest.newBuilder(URI.create(s.baseUrl.trimEnd('/') + "/v1/images/edits"))
                .header("Authorization", "Bearer ${s.apiKey}")
                .header("Content-Type", "multipart/form-data; boundary=$boundary")
                .timeout(Duration.ofSeconds(s.responseTimeoutSec))
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipart(boundary, prompt, image, mime, filename)))
                .build()
            val future = http.sendAsync(req, HttpResponse.BodyHandlers.ofByteArray())
            val res = try {
                // HttpRequest.timeout 은 응답 헤더까지만 막는다. 본문까지 포함한 전체 시간을 여기서 자른다.
                future.get(s.responseTimeoutSec, TimeUnit.SECONDS)
            } catch (e: TimeoutException) {
                future.cancel(true)
                throw e
            }
            map(kind, res.statusCode(), res.body(), ms())
        } catch (e: TimeoutException) {
            ImageResult.Failed("timeout")
        } catch (e: ExecutionException) {
            ImageResult.Failed("network: ${(e.cause ?: e).javaClass.simpleName}")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            ImageResult.Failed("interrupted")
        } catch (e: Exception) {
            ImageResult.Failed("error: ${e.javaClass.simpleName}")
        }
        val status = when (result) {
            is ImageResult.Success -> "success"
            is ImageResult.Rejected -> "rejected"
            is ImageResult.Failed -> "failed(${result.message})"
        }
        log.info("image call kind={} model={} latencyMs={} status={}", kind, s.model, ms(), status)
        return result
    }

    private fun map(kind: String, code: Int, body: ByteArray, latency: Long): ImageResult {
        val json: JsonNode? = try { mapper.readTree(body) } catch (e: Exception) { null }
        if (code == 200) {
            val b64 = json?.path("data")?.path(0)?.path("b64_json")?.asString("") ?: ""
            if (b64.isEmpty()) return ImageResult.Failed("no image in response")
            val png = try { Base64.getDecoder().decode(b64) } catch (e: IllegalArgumentException) { return ImageResult.Failed("bad base64") }
            logUsage(json, latency)
            return ImageResult.Success(png)
        }
        val errCode = json?.path("error")?.path("code")?.asString("") ?: ""
        val errType = json?.path("error")?.path("type")?.asString("") ?: ""
        if (code == 400 && errCode == "moderation_blocked") return ImageResult.Rejected("provider")
        return ImageResult.Failed("http $code${if (errCode.isNotEmpty()) " $errCode" else if (errType.isNotEmpty()) " $errType" else ""}")
    }

    private fun logUsage(json: JsonNode?, latency: Long) {
        val u = json?.path("usage") ?: return
        if (u.isMissingNode || u.isNull) return
        val imgIn = u.path("input_tokens_details").path("image_tokens").asLong(0)
        val txtIn = u.path("input_tokens_details").path("text_tokens").asLong(0)
        val out = u.path("output_tokens").asLong(0)
        val usd = (imgIn * s.priceImageInput + txtIn * s.priceTextInput + out * s.priceImageOutput) / 1_000_000.0
        log.info("image usage imageIn={} textIn={} out={} estUsd={}", imgIn, txtIn, out, "%.4f".format(usd))
    }

    private fun multipart(boundary: String, prompt: String, image: ByteArray, mime: String, filename: String): ByteArray {
        val out = ByteArrayOutputStream(image.size + 2048)
        fun text(name: String, value: String) {
            out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
            out.write(value.toByteArray(Charsets.UTF_8))
            out.write("\r\n".toByteArray())
        }
        text("model", s.model)
        text("prompt", prompt)
        text("background", "transparent")
        text("output_format", "png")
        text("size", s.size)
        text("quality", s.quality)
        text("n", "1")
        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"image[]\"; filename=\"$filename\"\r\nContent-Type: $mime\r\n\r\n".toByteArray())
        out.write(image)
        out.write("\r\n--$boundary--\r\n".toByteArray())
        return out.toByteArray()
    }

    companion object {
        /** 공식 문서가 편집 입력으로 밝힌 형식: PNG·JPEG·WebP. HEIC 는 언급 없음 → 호출하지 않는다. */
        val SUPPORTED_INPUT = mapOf("image/png" to "png", "image/jpeg" to "jpg", "image/webp" to "webp")
    }
}
