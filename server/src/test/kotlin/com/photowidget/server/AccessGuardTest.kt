package com.photowidget.server

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.file.Files
import java.nio.file.Path

const val GUARD_CODE = "guard-secret-value"

abstract class AccessGuardBase(val mvc: MockMvc) {
    val survey = """{"widgets":["todo"],"style":"cute_3d","mood":"bright","comment":""}"""

    fun newSession(): String =
        JsonPath.read(mvc.perform(post("/api/sessions")).andExpect(status().isCreated).andReturn().response.contentAsString, "$.sessionId")

    fun surveyReq(sid: String) = put("/api/sessions/$sid/survey").contentType(MediaType.APPLICATION_JSON).content(survey)
    fun roundReq(sid: String, pid: String = "pho_x") = post("/api/sessions/$sid/rounds").header("Idempotency-Key", "k1")
        .contentType(MediaType.APPLICATION_JSON).content("""{"photoId":"$pid"}""")
    fun uploadReq(sid: String, bytes: ByteArray = TestImages.jpeg(10, 10)) = multipart("/api/sessions/$sid/photos")
        .file(MockMultipartFile("file", "a.jpg", "image/jpeg", bytes)).param("consent", "true")
    fun editReq(chr: String = "chr_x") = post("/api/characters/$chr/edits").header("Idempotency-Key", "k1")
        .contentType(MediaType.APPLICATION_JSON).content("""{"instruction":"리본","baseVersion":1}""")

    /** 계약 1.1 모양: JSON, error.code, error.message. */
    fun org.springframework.test.web.servlet.ResultActions.isError(http: Int, code: String, message: String) =
        andExpect(status().`is`(http)).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.error.code").value(code)).andExpect(jsonPath("$.error.message").value(message))
}

@SpringBootTest(properties = ["test.auto-access-code=false", "app.security.access-code=$GUARD_CODE"])
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension::class)
class AccessGuardTest(@Autowired mvc: MockMvc) : AccessGuardBase(mvc) {
    companion object {
        val tmp: Path = Files.createTempDirectory("pw-guard")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmp.toString() }
        }
    }

    private val guarded: List<(String) -> MockHttpServletRequestBuilder> =
        listOf({ sid -> surveyReq(sid) }, { sid -> roundReq(sid) }, { _ -> editReq() })

    @Test
    fun `코드 없이 설문 저장·라운드 시작·수정 시작은 401 UNAUTHORIZED`() {
        val sid = newSession()
        for (req in guarded) mvc.perform(req(sid)).isError(401, "UNAUTHORIZED", "접근 코드가 필요해요.")
    }

    @Test
    fun `사진 업로드도 코드가 필요하다 - 없거나 틀리면 401, 권한이 다르면 403, 맞으면 201`() {
        val sid = newSession()
        mvc.perform(uploadReq(sid)).isError(401, "UNAUTHORIZED", "접근 코드가 필요해요.")
        mvc.perform(uploadReq(sid).header("X-Demo-Access-Code", "wrong")).isError(401, "UNAUTHORIZED", "접근 코드가 필요해요.")
        mvc.perform(uploadReq(sid).with(user("someone").authorities(SimpleGrantedAuthority("OTHER"))))
            .isError(403, "FORBIDDEN", "이 기능을 쓸 권한이 없어요.")
        mvc.perform(uploadReq(sid).header("X-Demo-Access-Code", GUARD_CODE)).andExpect(status().isCreated)
    }

    @Test
    fun `비ASCII 접근 코드는 401`() {
        val sid = newSession()
        mvc.perform(surveyReq(sid).header("X-Demo-Access-Code", "한글")).isError(401, "UNAUTHORIZED", "접근 코드가 필요해요.")
        mvc.perform(surveyReq(sid).header("X-Demo-Access-Code", GUARD_CODE)).andExpect(status().isOk)
        // 비ASCII 멱등 키 → 400 은 MockMvc 가 방화벽 헤더 검사를 타지 않아 실제 서버 curl 로 확인했다(검토 보고서 2026-12-20-server-access-guard).
    }

    @Test
    fun `틀린 코드와 빈 코드는 401`() {
        val sid = newSession()
        for (bad in listOf("wrong", GUARD_CODE + "x", GUARD_CODE.dropLast(1), "")) {
            for (req in guarded) mvc.perform(req(sid).header("X-Demo-Access-Code", bad)).isError(401, "UNAUTHORIZED", "접근 코드가 필요해요.")
        }
    }

    @Test
    fun `맞는 코드면 기존 응답 그대로 - 설문 200 라운드 202 수정은 기존 검사(404)`() {
        val sid = newSession()
        mvc.perform(surveyReq(sid).header("X-Demo-Access-Code", GUARD_CODE)).andExpect(status().isOk)
        val photo = TestImages.jpeg(100, 80)
        val pid: String = JsonPath.read(
            mvc.perform(uploadReq(sid, photo).header("X-Demo-Access-Code", GUARD_CODE))
                .andExpect(status().isCreated).andReturn().response.contentAsString, "$.photoId")
        mvc.perform(roundReq(sid, pid).header("X-Demo-Access-Code", GUARD_CODE)).andExpect(status().isAccepted)
            .andExpect(jsonPath("$.status").value("PENDING"))
        mvc.perform(editReq().header("X-Demo-Access-Code", GUARD_CODE)).andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
    }

    @Test
    fun `조회·세션 생성·자산은 코드 없이 그대로`() {
        val sid = newSession()
        mvc.perform(get("/api/sessions/$sid")).andExpect(status().isOk)
        mvc.perform(get("/api/rounds/rnd_none")).andExpect(status().isNotFound).andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
        mvc.perform(get("/api/assets/ast_none.png")).andExpect(status().isNotFound).andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
    }

    @Test
    fun `인증은 있으나 FREE_TIER 가 없으면 403 FORBIDDEN`() {
        val sid = newSession()
        for (req in guarded) {
            mvc.perform(req(sid).with(user("someone").authorities(SimpleGrantedAuthority("OTHER"))))
                .isError(403, "FORBIDDEN", "이 기능을 쓸 권한이 없어요.")
        }
    }

    @Test
    fun `접근 코드 값은 로그에 남지 않는다`(out: CapturedOutput) {
        val sid = newSession()
        mvc.perform(surveyReq(sid).header("X-Demo-Access-Code", GUARD_CODE)).andExpect(status().isOk)
        mvc.perform(surveyReq(sid).header("X-Demo-Access-Code", "wrong-attempt-value")).andExpect(status().isUnauthorized)
        assertFalse(out.all.contains(GUARD_CODE)); assertFalse(out.all.contains("wrong-attempt-value"))
    }
}

/** 설정값이 비면 아무도 FREE_TIER 를 받지 못한다(fail-closed). */
@SpringBootTest(properties = ["test.auto-access-code=false", "app.security.access-code="])
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension::class)
class AccessGuardUnsetTest(@Autowired mvc: MockMvc) : AccessGuardBase(mvc) {
    companion object {
        val tmp: Path = Files.createTempDirectory("pw-guard-unset")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmp.toString() }
        }
    }

    @Test
    fun `설정값이 비면 비슷해 보이는 헤더도 401 이고 시작 로그에 경고가 한 줄 있다`(out: CapturedOutput) {
        val sid = newSession()
        for (h in listOf("", " ", "null", "test-code")) {
            mvc.perform(surveyReq(sid).header("X-Demo-Access-Code", h)).isError(401, "UNAUTHORIZED", "접근 코드가 필요해요.")
        }
        mvc.perform(surveyReq(sid)).andExpect(status().isUnauthorized)
        assert(out.all.contains("접근 코드가 설정되지 않아 라운드·수정·설문 저장이 모두 거부된다."))
    }
}
