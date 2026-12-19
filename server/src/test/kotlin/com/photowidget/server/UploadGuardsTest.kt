package com.photowidget.server

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest
@AutoConfigureMockMvc
class UploadGuardsTest(@Autowired val mvc: MockMvc) {
    companion object {
        val tmp: Path = Files.createTempDirectory("pw-guard")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmp.toString() }
        }
    }

    private fun sid(): String {
        val body = mvc.perform(post("/api/sessions")).andReturn().response.contentAsString
        return Regex("\"sessionId\":\"([^\"]+)\"").find(body)!!.groupValues[1]
    }

    private fun upload(bytes: ByteArray): ResultActions = mvc.perform(
        multipart("/api/sessions/${sid()}/photos").file(MockMultipartFile("file", "a.img", "image/jpeg", bytes)).param("consent", "true"),
    )

    private fun ResultActions.tooLarge() = andExpect(status().isUnprocessableContent)
        .andExpect(jsonPath("$.error.code").value("IMAGE_TOO_LARGE"))
        .andExpect(jsonPath("$.error.detail.maxPixels").value(8000))

    private fun ResultActions.unsupported() = andExpect(status().isUnsupportedMediaType)
        .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"))

    @Test
    fun `PNG 8000x8000 통과, 한 변이 8001 이면 422`() {
        upload(TestImages.png(8000, 8000)).andExpect(status().isCreated)
        upload(TestImages.png(8001, 10)).tooLarge()
        upload(TestImages.png(10, 8001)).tooLarge()
    }

    @Test
    fun `JPEG 통과와 거절`() {
        upload(TestImages.jpeg(8000, 8000, sof = 0xC0)).andExpect(status().isCreated)
        upload(TestImages.jpeg(8000, 8000, sof = 0xC2)).andExpect(status().isCreated)
        upload(TestImages.jpeg(8001, 10, sof = 0xC0)).tooLarge()
        upload(TestImages.jpeg(10, 8001, sof = 0xC2, app = 3, fill = 2)).tooLarge()
    }

    @Test
    fun `JPEG 크기를 못 읽으면 415`() {
        upload(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDA.toByte(), 0, 2, 1)).unsupported()
        upload(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0xFF.toByte(), 0xFF.toByte())).unsupported()
        upload(TestImages.jpeg(0, 10)).unsupported() // 0 이하 크기
    }

    @Test
    fun `HEIC 통과와 거절`() {
        upload(TestImages.heic(8000L to 6000L)).andExpect(status().isCreated)
        upload(TestImages.heic(8001L to 100L)).tooLarge()
        upload(TestImages.heic(100L to 100L, 9000L to 100L)).tooLarge()
        upload(TestImages.heic(100L to 100L).let { it.copyOf(it.size - 3) }).unsupported()
    }

    @Test
    fun `실제 샘플 사진은 201`() {
        upload(java.io.File("../assets/samples/paprika.jpg").readBytes()).andExpect(status().isCreated)
    }
}
