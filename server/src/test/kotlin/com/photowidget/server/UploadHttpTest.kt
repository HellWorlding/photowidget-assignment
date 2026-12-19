package com.photowidget.server

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

/** MockMvc 는 서블릿 멀티파트 한도를 타지 않으므로, 진짜 포트로 16MB 를 보내 413 JSON 이 닿는지 본다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UploadHttpTest {
    companion object {
        val tmp: Path = Files.createTempDirectory("pw-http")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmp.toString() }
        }
    }

    @LocalServerPort
    var port: Int = 0

    @Test
    fun `16MB 사진은 실제 HTTP 에서 413 FILE_TOO_LARGE JSON`() {
        val http = HttpClient.newHttpClient()
        val base = "http://localhost:$port"
        val created = http.send(HttpRequest.newBuilder(URI("$base/api/sessions")).POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString()).body()
        val sid = Regex("\"sessionId\":\"([^\"]+)\"").find(created)!!.groupValues[1]

        val b = "XBOUNDARY"
        val head = "--$b\r\nContent-Disposition: form-data; name=\"consent\"\r\n\r\ntrue\r\n" +
            "--$b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"big.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n"
        val file = ByteArray(16 * 1024 * 1024).also { TestImages.jpeg(100, 80).copyInto(it) }
        val body = head.toByteArray() + file + "\r\n--$b--\r\n".toByteArray()
        val res = http.send(
            HttpRequest.newBuilder(URI("$base/api/sessions/$sid/photos"))
                .header("Content-Type", "multipart/form-data; boundary=$b")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(413, res.statusCode())
        assertTrue(res.body().contains("\"FILE_TOO_LARGE\""), res.body())
        assertTrue(res.body().contains("15728640"), res.body())
    }
}
