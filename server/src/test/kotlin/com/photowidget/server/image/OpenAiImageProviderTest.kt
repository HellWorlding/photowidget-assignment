package com.photowidget.server.image

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.photowidget.server.port.ImageResult
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.net.InetSocketAddress
import java.util.Base64

class OpenAiImageProviderTest {
    private lateinit var server: HttpServer
    private var status = 200
    private var responseBody = ""
    private var delayMs = 0L
    private var lastPath = ""
    private var lastAuth: String? = null
    private var lastContentType: String? = null
    private var lastBody = ""
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
    private val secretKey = "sk-test-SECRET-123"
    private lateinit var appender: ListAppender<ILoggingEvent>

    @BeforeEach
    fun up() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            lastPath = ex.requestURI.path
            lastAuth = ex.requestHeaders.getFirst("Authorization")
            lastContentType = ex.requestHeaders.getFirst("Content-Type")
            lastBody = String(ex.requestBody.readAllBytes(), Charsets.ISO_8859_1)
            if (delayMs > 0) Thread.sleep(delayMs)
            val b = responseBody.toByteArray()
            try {
                ex.sendResponseHeaders(status, b.size.toLong())
                ex.responseBody.use { it.write(b) }
            } catch (_: Exception) {
            }
        }
        server.start()
        appender = ListAppender<ILoggingEvent>().also { it.start() }
        (LoggerFactory.getLogger(OpenAiImageProvider::class.java) as Logger).addAppender(appender)
    }

    @AfterEach
    fun down() {
        server.stop(0)
        (LoggerFactory.getLogger(OpenAiImageProvider::class.java) as Logger).detachAppender(appender)
    }

    private fun provider(timeoutSec: Long = 5) = OpenAiImageProvider(
        OpenAiImageSettings(secretKey, "http://127.0.0.1:${server.address.port}", responseTimeoutSec = timeoutSec),
    )

    private fun okBody() = """{"data":[{"b64_json":"${Base64.getEncoder().encodeToString(png)}"}],
        "usage":{"input_tokens":1500,"input_tokens_details":{"image_tokens":1400,"text_tokens":100},"output_tokens":1056,"total_tokens":2556}}"""

    @Test
    fun `생성 요청 모양과 성공 응답을 PNG 로 돌려준다`() {
        responseBody = okBody()
        val r = provider().generate("a cute character", byteArrayOf(1, 2, 3), "image/jpeg")
        assertTrue(r is ImageResult.Success)
        assertTrue((r as ImageResult.Success).png.contentEquals(png))
        assertEquals("/v1/images/edits", lastPath)
        assertEquals("Bearer $secretKey", lastAuth)
        assertTrue(lastContentType!!.startsWith("multipart/form-data; boundary="))
        for (frag in listOf(
            "name=\"model\"\r\n\r\ngpt-image-2.5-sunburst", "name=\"background\"\r\n\r\ntransparent",
            "name=\"output_format\"\r\n\r\npng", "name=\"prompt\"\r\n\r\na cute character", "name=\"n\"\r\n\r\n1",
            "name=\"size\"\r\n\r\n1024x1024", "name=\"image[]\"; filename=\"reference.jpg\"", "Content-Type: image/jpeg",
        )) assertTrue(lastBody.contains(frag), "누락: $frag")
    }

    @Test
    fun `수정 요청은 기준 PNG 를 image 필드로 보낸다`() {
        responseBody = okBody()
        assertTrue(provider().edit("add a ribbon", byteArrayOf(9, 9)) is ImageResult.Success)
        assertTrue(lastBody.contains("filename=\"base.png\""))
        assertTrue(lastBody.contains("Content-Type: image/png"))
    }

    @Test
    fun `안전 거부는 Rejected`() {
        status = 400
        responseBody = """{"error":{"code":"moderation_blocked","message":"blocked","type":"image_generation_user_error"}}"""
        assertTrue(provider().edit("x", byteArrayOf(1)) is ImageResult.Rejected)
    }

    @Test
    fun `429 500 400 형식 오류는 Failed`() {
        for (code in listOf(429, 500, 400)) {
            status = code
            responseBody = """{"error":{"code":"x","message":"m"}}"""
            val r = provider().edit("x", byteArrayOf(1))
            assertTrue(r is ImageResult.Failed, "$code")
        }
    }

    @Test
    fun `깨진 응답이나 이미지 없는 200 은 Failed`() {
        responseBody = "not json"
        assertTrue(provider().edit("x", byteArrayOf(1)) is ImageResult.Failed)
        responseBody = """{"data":[]}"""
        assertTrue(provider().edit("x", byteArrayOf(1)) is ImageResult.Failed)
    }

    @Test
    fun `시간 초과는 예외 없이 Failed 로 끝난다`() {
        delayMs = 3000
        responseBody = okBody()
        val t0 = System.currentTimeMillis()
        val r = provider(timeoutSec = 1).edit("x", byteArrayOf(1))
        assertTrue(r is ImageResult.Failed)
        assertTrue(System.currentTimeMillis() - t0 < 2800)
    }

    @Test
    fun `네트워크 오류는 Failed`() {
        val p = OpenAiImageProvider(OpenAiImageSettings(secretKey, "http://127.0.0.1:1", responseTimeoutSec = 2))
        assertTrue(p.edit("x", byteArrayOf(1)) is ImageResult.Failed)
    }

    @Test
    fun `HEIC 참조 사진은 호출하지 않고 Failed`() {
        responseBody = okBody()
        lastPath = ""
        val r = provider().generate("x", byteArrayOf(1), "image/heic")
        assertEquals(ImageResult.Failed("unsupported input"), r)
        assertEquals("", lastPath)
    }

    @Test
    fun `로그에 키와 b64 와 프롬프트 전문이 없다`() {
        responseBody = okBody()
        provider().generate("SECRET-PROMPT-TEXT", byteArrayOf(1), "image/jpeg")
        status = 500
        provider().edit("SECRET-PROMPT-TEXT", byteArrayOf(1))
        val all = appender.list.joinToString("\n") { it.formattedMessage }
        assertTrue(all.contains("image call"))
        assertTrue(all.contains("estUsd"))
        assertFalse(all.contains(secretKey))
        assertFalse(all.contains(Base64.getEncoder().encodeToString(png)))
        assertFalse(all.contains("SECRET-PROMPT-TEXT"))
    }
}
