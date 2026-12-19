package com.photowidget.server.retention

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@SpringBootTest(properties = ["test.auto-access-code=false"])
@AutoConfigureMockMvc
class HealthTest(@Autowired val mvc: MockMvc) {
    companion object {
        val tmp = java.nio.file.Files.createTempDirectory("pw-health-test")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) { r.add("app.data-dir") { tmp.toString() } }
    }

    @Test
    fun `접근 코드 없이 200 과 ok 만`() {
        mvc.perform(get("/api/health")).andExpect(status().isOk).andExpect(content().json("""{"ok":true}""", true))
    }
}
