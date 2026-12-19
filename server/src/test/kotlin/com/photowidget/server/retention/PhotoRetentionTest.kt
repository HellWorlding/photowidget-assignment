package com.photowidget.server.retention

import com.jayway.jsonpath.JsonPath
import com.photowidget.server.TestImages
import com.photowidget.server.round.MutableClock
import com.photowidget.server.round.RoundsTestConfig
import com.photowidget.server.storage.FileStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

@SpringBootTest
@AutoConfigureMockMvc
@Import(RoundsTestConfig::class)
class PhotoRetentionTest(
    @Autowired val mvc: MockMvc,
    @Autowired val clock: MutableClock,
    @Autowired val retention: PhotoRetention,
    @Autowired val files: FileStore,
) {
    companion object {
        val tmp: Path = Files.createTempDirectory("pw-retention-test")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmp.toString() }
        }
    }

    private val t0 = Instant.parse("2026-12-19T00:00:00Z")

    private fun upload(sid: String): String = JsonPath.read(
        mvc.perform(multipart("/api/sessions/$sid/photos").file(MockMultipartFile("file", "a.jpg", "image/jpeg", TestImages.jpeg(50, 40))).param("consent", "true"))
            .andExpect(status().isCreated).andReturn().response.contentAsString, "$.photoId",
    )

    private fun session(): String = JsonPath.read(mvc.perform(post("/api/sessions")).andReturn().response.contentAsString, "$.sessionId")

    @Test
    fun `25시간 지난 사진은 지우고 23시간은 남기며 지워진 사진으로 라운드는 409`() {
        clock.now = t0
        val sid = session()
        val old = upload(sid)
        clock.now = t0.plusSeconds(2 * 3600)
        val fresh = upload(sid)
        mvc.perform(put("/api/sessions/$sid/survey").contentType(MediaType.APPLICATION_JSON)
            .content("""{"widgets":["todo"],"style":"cute_3d","mood":"bright","comment":""}""")).andExpect(status().isOk)

        clock.now = t0.plusSeconds(23 * 3600)
        assertEquals(0, retention.sweep())
        assertNotNull(files.readPhoto(old))

        clock.now = t0.plusSeconds(25 * 3600)
        assertEquals(1, retention.sweep())
        assertNull(files.readPhoto(old))
        assertNotNull(files.readPhoto(fresh))
        assertEquals(0, retention.sweep())

        mvc.perform(post("/api/sessions/$sid/rounds").header("Idempotency-Key", "k1").contentType(MediaType.APPLICATION_JSON)
            .content("""{"photoId":"$old"}""")).andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("INVALID_STATE"))
            .andExpect(jsonPath("$.error.message").value("사진이 만료됐어요. 다시 올려 주세요."))
    }
}
