package com.photowidget.server

import com.photowidget.server.storage.FileStore
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension::class)
class ApiTest(@Autowired val mvc: MockMvc, @Autowired val files: FileStore) {
    companion object {
        // 실제 server/data 가 아니라 임시 폴더를 쓴다.
        val tmp: Path = Files.createTempDirectory("pw-test")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmp.toString() }
        }

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0)
        val heic = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte())
        const val SURVEY = """{"widgets":["todo","dday"],"style":"cute_3d","mood":"bright","comment":"하트"}"""
    }

    private fun newSession(): String {
        val body = mvc.perform(post("/api/sessions")).andExpect(status().isCreated).andReturn().response.contentAsString
        return Regex("\"sessionId\":\"([^\"]+)\"").find(body)!!.groupValues[1]
    }

    private fun upload(sid: String, name: String, bytes: ByteArray, consent: String? = "true"): ResultActions {
        val req = multipart("/api/sessions/$sid/photos").file(MockMultipartFile("file", name, "image/jpeg", bytes))
        if (consent != null) req.param("consent", consent)
        return mvc.perform(req)
    }

    private fun putSurvey(sid: String, json: String) =
        mvc.perform(put("/api/sessions/$sid/survey").contentType(MediaType.APPLICATION_JSON).content(json))

    @Test
    fun `세션 생성은 201 과 0 사용 quota`() {
        mvc.perform(post("/api/sessions")).andExpect(status().isCreated)
            .andExpect(jsonPath("$.sessionId").isString)
            .andExpect(jsonPath("$.createdAt").value(org.hamcrest.Matchers.matchesPattern("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ")))
            .andExpect(jsonPath("$.quota.roundsUsed").value(0)).andExpect(jsonPath("$.quota.roundsMax").value(2))
            .andExpect(jsonPath("$.quota.roundsLeft").value(2)).andExpect(jsonPath("$.quota.editsUsed").value(0))
            .andExpect(jsonPath("$.quota.editsMax").value(5)).andExpect(jsonPath("$.quota.editsLeft").value(5))
    }

    @Test
    fun `JPG PNG HEIC 업로드는 201 이고 analysis 는 null`() {
        val sid = newSession()
        for ((name, b) in listOf("a.jpg" to jpeg, "b.png" to png, "c.heic" to heic)) {
            upload(sid, name, b).andExpect(status().isCreated)
                .andExpect(jsonPath("$.photoId").isString).andExpect(jsonPath("$.analysis").value(null as Any?))
        }
    }

    @Test
    fun `consent 없음 또는 false 는 400`() {
        val sid = newSession()
        upload(sid, "a.jpg", jpeg, null).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
            .andExpect(jsonPath("$.error.detail.field").value("consent"))
        upload(sid, "a.jpg", jpeg, "false").andExpect(status().isBadRequest)
    }

    @Test
    fun `11MB 는 413`() {
        val sid = newSession()
        val big = ByteArray(11 * 1024 * 1024).also { jpeg.copyInto(it) }
        upload(sid, "big.jpg", big).andExpect(status().isContentTooLarge)
            .andExpect(jsonPath("$.error.code").value("FILE_TOO_LARGE"))
            .andExpect(jsonPath("$.error.detail.maxBytes").value(10485760))
    }

    @Test
    fun `텍스트 파일을 jpg 이름으로 올리면 415`() {
        val sid = newSession()
        upload(sid, "fake.jpg", "hello text".toByteArray()).andExpect(status().isUnsupportedMediaType)
            .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"))
    }

    @Test
    fun `없는 세션은 404`() {
        upload("ses_none", "a.jpg", jpeg).andExpect(status().isNotFound).andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
        mvc.perform(get("/api/sessions/ses_none")).andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.message").value("세션을 찾을 수 없어요."))
        putSurvey("ses_none", SURVEY).andExpect(status().isNotFound)
    }

    @Test
    fun `설문 저장과 덮어쓰기는 200`() {
        val sid = newSession()
        putSurvey(sid, SURVEY).andExpect(status().isOk).andExpect(jsonPath("$.style").value("cute_3d"))
            .andExpect(jsonPath("$.widgets[1]").value("dday"))
        putSurvey(sid, """{"widgets":["calendar"],"style":"pixel","mood":"calm"}""").andExpect(status().isOk)
            .andExpect(jsonPath("$.comment").value(""))
        mvc.perform(get("/api/sessions/$sid")).andExpect(jsonPath("$.survey.style").value("pixel"))
            .andExpect(jsonPath("$.survey.widgets.length()").value(1))
    }

    @Test
    fun `잘못된 설문은 400 과 detail field`() {
        val sid = newSession()
        putSurvey(sid, SURVEY.replace("cute_3d", "oil")).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
            .andExpect(jsonPath("$.error.detail.field").value("style"))
        putSurvey(sid, SURVEY.replace("\"todo\",\"dday\"", "")).andExpect(status().isBadRequest)
        putSurvey(sid, SURVEY.replace("\"todo\"", "\"x\"")).andExpect(jsonPath("$.error.detail.field").value("widgets"))
        putSurvey(sid, SURVEY.replace("bright", "a".repeat(41))).andExpect(jsonPath("$.error.detail.field").value("mood"))
        putSurvey(sid, SURVEY.replace("하트", "a".repeat(301))).andExpect(jsonPath("$.error.detail.field").value("comment"))
    }

    @Test
    fun `세션 조회는 계약 2_11 모양`() {
        val sid = newSession()
        mvc.perform(get("/api/sessions/$sid")).andExpect(status().isOk)
            .andExpect(jsonPath("$.sessionId").value(sid)).andExpect(jsonPath("$.photos.length()").value(0))
            .andExpect(jsonPath("$.survey").value(null as Any?)).andExpect(jsonPath("$.rounds.length()").value(0))
            .andExpect(jsonPath("$.activeJob").value(null as Any?)).andExpect(jsonPath("$.characterId").value(null as Any?))
            .andExpect(jsonPath("$.quota.editsLeft").value(5))
        upload(sid, "a.jpg", jpeg)
        putSurvey(sid, SURVEY)
        mvc.perform(get("/api/sessions/$sid")).andExpect(jsonPath("$.photos[0].photoId").isString)
            .andExpect(jsonPath("$.survey.mood").value("bright"))
    }

    @Test
    fun `자산 PNG 는 200 image png 이고 없으면 JSON 404`() {
        files.putAsset("ast_t1", png)
        mvc.perform(get("/api/assets/ast_t1.png")).andExpect(status().isOk)
            .andExpect(content().contentType("image/png")).andExpect(content().bytes(png))
        mvc.perform(get("/api/assets/ast_missing.png")).andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
        mvc.perform(get("/api/assets/..%2F..%2Fapp.png")).andExpect(status().isNotFound)
    }

    @Test
    fun `오류 응답과 로그에 서버 경로가 없다`(out: CapturedOutput) {
        val sid = newSession()
        val bodies = listOf(
            upload(sid, "secret-name.jpg", "text".toByteArray()), upload("ses_none", "a.jpg", jpeg),
            mvc.perform(get("/api/assets/ast_nope.png")), putSurvey(sid, "{"),
        ).map { it.andReturn().response.contentAsString }
        for (s in bodies + out.all) {
            assertFalse(s.contains(tmp.toString()), "경로 노출")
            assertFalse(s.contains("server/data"), "경로 노출")
        }
        assertFalse(bodies.any { it.contains("secret-name") }, "원래 파일 이름 노출")
    }

    private fun assertBadRequestNoDetail(r: ResultActions) {
        r.andExpect(status().isBadRequest).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
            .andExpect(jsonPath("$.error.message").isString).andExpect(jsonPath("$.error.detail").doesNotExist())
    }

    @Test
    fun `깨진 JSON 은 400 INVALID_REQUEST 이고 detail 이 없다`() {
        assertBadRequestNoDetail(putSurvey(newSession(), "{"))
    }

    @Test
    fun `본문 없음은 400 INVALID_REQUEST`() {
        val sid = newSession()
        assertBadRequestNoDetail(mvc.perform(put("/api/sessions/$sid/survey").contentType(MediaType.APPLICATION_JSON)))
    }

    @Test
    fun `null 본문은 400 INVALID_REQUEST`() {
        assertBadRequestNoDetail(putSurvey(newSession(), "null"))
    }

    @Test
    fun `타입이 틀린 JSON 은 400 INVALID_REQUEST`() {
        val sid = newSession()
        assertBadRequestNoDetail(putSurvey(sid, SURVEY.replace("[\"todo\",\"dday\"]", "\"todo\"")))
        assertBadRequestNoDetail(putSurvey(sid, SURVEY.replace("[\"todo\",\"dday\"]", "[null]")))
        assertBadRequestNoDetail(putSurvey(sid, SURVEY.replace("\"bright\"", "5")))
    }

    @Test
    fun `Accept 가 image 또는 text html 이어도 404 는 JSON 오류 모양`() {
        for (accept in listOf("image/*", "text/html", "image/png")) {
            mvc.perform(get("/api/assets/ast_missing.png").header("Accept", accept)).andExpect(status().isNotFound)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            mvc.perform(get("/api/sessions/ses_none").header("Accept", accept)).andExpect(status().isNotFound)
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
        }
    }

    @Test
    fun `Accept 가 image 여도 200 자산은 그대로 나간다`() {
        files.putAsset("ast_t2", png)
        mvc.perform(get("/api/assets/ast_t2.png").header("Accept", "image/*")).andExpect(status().isOk)
            .andExpect(content().bytes(png))
    }

    @Test
    fun `widgets 중복은 400 detail field widgets`() {
        val sid = newSession()
        putSurvey(sid, SURVEY.replace("[\"todo\",\"dday\"]", "[\"todo\",\"todo\"]")).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
            .andExpect(jsonPath("$.error.detail.field").value("widgets"))
        val many = (1..10).joinToString(",") { "\"calendar\"" } + ",\"todo\""
        putSurvey(sid, SURVEY.replace("\"todo\",\"dday\"", many)).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.detail.field").value("widgets"))
    }

    @Test
    fun `없는 메서드는 405 METHOD_NOT_ALLOWED`() {
        mvc.perform(get("/api/sessions")).andExpect(status().isMethodNotAllowed)
            .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"))
    }

    @Test
    fun `공백뿐인 mood 는 공백 문구로 400`() {
        putSurvey(newSession(), SURVEY.replace("bright", "   ")).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.detail.field").value("mood"))
            .andExpect(jsonPath("$.error.message").value("분위기를 적어 주세요."))
    }

    @Test
    fun `error 경로를 직접 불러도 계약 모양`() {
        mvc.perform(get("/error")).andExpect(jsonPath("$.error.code").isString)
            .andExpect(jsonPath("$.error.message").isString).andExpect(jsonPath("$.timestamp").doesNotExist())
    }

    @Test
    fun `H2 파일 trace 는 꺼져 있다`(@Autowired env: org.springframework.core.env.Environment) {
        assertTrue(env.getProperty("spring.datasource.url")!!.contains("TRACE_LEVEL_FILE=0"))
    }

    @Test
    fun `올린 사진 id 로 자산 조회는 404`() {
        val sid = newSession()
        val body = upload(sid, "a.png", png).andReturn().response.contentAsString
        val pid = Regex("\"photoId\":\"([^\"]+)\"").find(body)!!.groupValues[1]
        mvc.perform(get("/api/assets/$pid.png")).andExpect(status().isNotFound)
    }
}
