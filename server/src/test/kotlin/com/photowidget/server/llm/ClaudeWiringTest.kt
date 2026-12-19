package com.photowidget.server.llm

import com.jayway.jsonpath.JsonPath
import com.photowidget.server.TestImages
import com.photowidget.server.analysis.ClaudePhotoAnalyzer
import com.photowidget.server.analysis.NoPhotoAnalyzer
import com.photowidget.server.analysis.PhotoAnalyzer
import com.photowidget.server.port.AllowAllClassifier
import com.photowidget.server.port.BriefGenerator
import com.photowidget.server.port.CommentClassifier
import com.photowidget.server.port.FakeBriefGenerator
import com.photowidget.server.brief.ClaudeBriefGenerator
import com.photowidget.server.safety.ClaudeCommentClassifier
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

private const val PEPPER_ANALYSIS =
    """{"subject":"orange bell pepper","subjectType":"object","dominantColors":["#E8571E","#5E8C3A"],"suggested":{"style":"cute_3d","mood":"bright"},"containsPerson":false}"""
private const val PERSON_ANALYSIS =
    """{"subject":"a smiling woman","subjectType":"person","dominantColors":["#AA8866"],"suggested":{"style":"flat_minimal","mood":"calm"},"containsPerson":true}"""

/** 테스트마다 서버 하나·임시 폴더 하나. 진짜 Claude 구현이 HTTP 로 가짜 Anthropic 서버에 붙는다. */
abstract class ClaudeWiringBase(val mvc: MockMvc, val db: JdbcClient, val fake: FakeAnthropic, val tmp: Path) {
    val photo = TestImages.realJpeg(300, 200)

    @BeforeEach
    fun clean() = fake.reset()

    fun newSession(): String =
        JsonPath.read(mvc.perform(post("/api/sessions")).andReturn().response.contentAsString, "$.sessionId")

    fun upload(sid: String, bytes: ByteArray = photo, mime: String = "image/jpeg"): ResultActions =
        mvc.perform(multipart("/api/sessions/$sid/photos").file(MockMultipartFile("file", "a.jpg", mime, bytes)).param("consent", "true"))

    fun survey(sid: String, comment: String = ""): ResultActions =
        mvc.perform(
            put("/api/sessions/$sid/survey").contentType(MediaType.APPLICATION_JSON)
                .content("""{"widgets":["todo"],"style":"cute_3d","mood":"bright","comment":"$comment"}"""),
        )

    fun photoFiles(): Int = tmp.resolve("photos").toFile().list()?.count { !it.startsWith(".") } ?: 0
    fun photoRows(): Int = db.sql("SELECT COUNT(*) FROM photos").query(Int::class.java).single()

    fun waitRound(roundId: String): String {
        repeat(100) {
            val s: String = JsonPath.read(mvc.perform(get("/api/rounds/$roundId")).andReturn().response.contentAsString, "$.status")
            if (s != "PENDING" && s != "RUNNING") return s
            Thread.sleep(100)
        }
        error("round not finished")
    }

    fun startRound(sid: String, photoId: String): String =
        JsonPath.read(
            mvc.perform(post("/api/sessions/$sid/rounds").header("Idempotency-Key", "k-" + System.nanoTime()).contentType(MediaType.APPLICATION_JSON).content("""{"photoId":"$photoId"}"""))
                .andExpect(status().isAccepted).andReturn().response.contentAsString, "$.roundId",
        )
}

@SpringBootTest(
    properties = [
        "ANTHROPIC_API_KEY=sk-ant-wiring-KEY-987654", "app.providers.brief=auto", "app.providers.classifier=real",
        "app.providers.analysis=auto", "app.fake.image-delay-ms=0",
    ],
)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension::class)
class ClaudeWiringTest(
    @Autowired mvc: MockMvc, @Autowired db: JdbcClient,
    @Autowired val brief: BriefGenerator, @Autowired val classifier: CommentClassifier, @Autowired val analyzer: PhotoAnalyzer,
) : ClaudeWiringBase(mvc, db, fakeServer, tmpDir) {
    companion object {
        val fakeServer = FakeAnthropic()
        val tmpDir: Path = Files.createTempDirectory("pw-wiring")

        @JvmStatic
        @org.springframework.test.context.DynamicPropertySource
        fun props(r: org.springframework.test.context.DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmpDir.toString() }
            r.add("app.llm.base-url") { fakeServer.baseUrl }
        }

        @JvmStatic
        @AfterAll
        fun stop() = fakeServer.close()
    }

    @Test
    fun `키가 있으면 auto 는 진짜 구현`() {
        assertTrue(brief is ClaudeBriefGenerator)
        assertTrue(classifier is ClaudeCommentClassifier)
        assertTrue(analyzer is ClaudePhotoAnalyzer)
    }

    @Test
    fun `업로드는 분석을 돌려주고 사진 행에 저장한다`(out: CapturedOutput) {
        val sid = newSession()
        fake.ok(PEPPER_ANALYSIS, 120, 60)
        upload(sid).andExpect(status().isCreated)
            .andExpect(jsonPath("$.photoId").isNotEmpty)
            .andExpect(jsonPath("$.analysis.subject").value("orange bell pepper"))
            .andExpect(jsonPath("$.analysis.subjectType").value("object"))
            .andExpect(jsonPath("$.analysis.dominantColors[0]").value("#E8571E"))
            .andExpect(jsonPath("$.analysis.suggested.style").value("cute_3d"))
            .andExpect(jsonPath("$.analysis.suggested.mood").value("bright"))
            .andExpect(jsonPath("$.analysis.containsPerson").value(false))
        val stored = db.sql("SELECT analysis_json FROM photos WHERE session_id = ?").param(sid).query(String::class.java).single()
        assertTrue(stored.contains("orange bell pepper"))
        // 로그: 호출 요약은 있고 키·사진 base64 는 없다
        assertTrue(out.all.contains("llm purpose=analyze model=claude-haiku-5-5 status=ok"), "no llm log")
        assertTrue(out.all.contains("in=120 out=60"))
        assertFalse(out.all.contains("sk-ant-wiring-KEY-987654"))
        assertFalse(out.all.contains(Base64.getEncoder().encodeToString(photo).take(40)))
    }

    @Test
    fun `사람이 찍힌 사진은 422 PERSON_NOT_SUPPORTED 이고 파일도 행도 남지 않는다`() {
        val sid = newSession()
        val files = photoFiles()
        val rows = photoRows()
        fake.ok(PERSON_ANALYSIS)
        upload(sid).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.error.code").value("PERSON_NOT_SUPPORTED"))
            .andExpect(jsonPath("$.error.message").value("사람이 찍힌 사진은 아직 캐릭터로 만들 수 없어요. 사물·식물·반려동물 사진을 올려 주세요."))
        assertEquals(files, photoFiles())
        assertEquals(rows, photoRows())
    }

    @Test
    fun `분석이 실패해도 업로드는 201 analysis null`() {
        val sid = newSession()
        fake.reply(500, "{}")
        upload(sid).andExpect(status().isCreated).andExpect(jsonPath("$.analysis").value(null as Any?))
        fake.ok("{broken")
        upload(sid).andExpect(status().isCreated).andExpect(jsonPath("$.analysis").value(null as Any?))
        assertEquals(2, fake.count)
    }

    @Test
    fun `분석이 refusal 이면 422 SAFETY_REJECTED 이고 파일도 행도 남지 않는다`() {
        val sid = newSession()
        val files = photoFiles()
        val rows = photoRows()
        fake.refusal()
        upload(sid).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.error.code").value("SAFETY_REJECTED"))
            .andExpect(jsonPath("$.error.detail.reason").value("provider"))
            .andExpect(jsonPath("$.error.message").value("이 사진으로는 만들 수 없어요. 다른 사진을 올려 주세요."))
        assertEquals(files, photoFiles())
        assertEquals(rows, photoRows())
    }

    @Test
    fun `HEIC 는 분석을 부르지 않는다`() {
        val sid = newSession()
        upload(sid, TestImages.heic(100L to 80L), "image/heic").andExpect(status().isCreated).andExpect(jsonPath("$.analysis").value(null as Any?))
        assertEquals(0, fake.count)
    }

    @Test
    fun `설문 코멘트가 거부되면 422 이고 저장하지 않는다`() {
        val sid = newSession()
        fake.ok("""{"verdict":"reject","reason":"franchise_ip"}""")
        survey(sid, "피카츄로 만들어 줘").andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.error.code").value("SAFETY_REJECTED"))
            .andExpect(jsonPath("$.error.detail.reason").value("franchise_ip"))
            .andExpect(jsonPath("$.error.detail.field").value("comment"))
        mvc.perform(get("/api/sessions/$sid")).andExpect(jsonPath("$.survey").value(null as Any?))
    }

    @Test
    fun `기타 글도 같은 분류기를 탄다 - 코멘트 allow 뒤 styleText reject`() {
        val sid = newSession()
        fake.ok("""{"verdict":"allow","reason":"none"}""")
        fake.ok("""{"verdict":"reject","reason":"sexual"}""")
        mvc.perform(
            put("/api/sessions/$sid/survey").contentType(MediaType.APPLICATION_JSON)
                .content("""{"widgets":["todo"],"style":"custom","styleText":"야한 그림","mood":"bright","comment":"귀엽게"}"""),
        ).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.error.detail.reason").value("sexual"))
            .andExpect(jsonPath("$.error.detail.field").value("styleText"))
        assertEquals(2, fake.count)
        mvc.perform(get("/api/sessions/$sid")).andExpect(jsonPath("$.survey").value(null as Any?))
    }

    @Test
    fun `분류기가 실패하면 502 이고 저장하지 않는다`() {
        val sid = newSession()
        fake.reply(500, "{}")
        survey(sid, "귀엽게").andExpect(status().isBadGateway)
            .andExpect(jsonPath("$.error.code").value("UPSTREAM_FAILED"))
            .andExpect(jsonPath("$.error.message").value("잠시 후 다시 시도해 주세요."))
        mvc.perform(get("/api/sessions/$sid")).andExpect(jsonPath("$.survey").value(null as Any?))
    }

    @Test
    fun `빈 코멘트는 분류기를 부르지 않고 저장된다`() {
        val sid = newSession()
        survey(sid, "").andExpect(status().isOk)
        assertEquals(0, fake.count)
    }

    @Test
    fun `라운드는 진짜 Brief 를 쓰고 저장한다`() {
        val sid = newSession()
        fake.ok(PEPPER_ANALYSIS)
        val pid: String = JsonPath.read(upload(sid).andReturn().response.contentAsString, "$.photoId")
        fake.ok("""{"verdict":"allow","reason":"none"}""")
        survey(sid, "두 장을 겹쳐 하트 모양 캐릭터로").andExpect(status().isOk)
        fake.ok(GOOD_BRIEF)
        val rid = startRound(sid, pid)
        assertEquals("SUCCEEDED", waitRound(rid))
        val json = db.sql("SELECT brief_json FROM rounds WHERE id = ?").param(rid).query(String::class.java).single()
        assertNotNull(json)
        assertTrue(json.contains("\"source\":\"llm\""), json)
        assertEquals("claude-sonnet-5-5", fake.requests.last().json.path("model").asString(""))
    }
}

/** 하루 상한: 업로드 분석 1 + 설문 분류 1 = 2회가 한도. 그 뒤 사용자 경로는 429. */
@SpringBootTest(
    properties = [
        "ANTHROPIC_API_KEY=sk-ant-cap-KEY", "app.providers.brief=real", "app.providers.classifier=real",
        "app.providers.analysis=real", "app.limits.daily-llm-calls=2", "app.fake.image-delay-ms=0",
    ],
)
@AutoConfigureMockMvc
class DailyLlmLimitTest(@Autowired mvc: MockMvc, @Autowired db: JdbcClient) : ClaudeWiringBase(mvc, db, fakeServer, tmpDir) {
    companion object {
        val fakeServer = FakeAnthropic()
        val tmpDir: Path = Files.createTempDirectory("pw-cap")

        @JvmStatic
        @org.springframework.test.context.DynamicPropertySource
        fun props(r: org.springframework.test.context.DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmpDir.toString() }
            r.add("app.llm.base-url") { fakeServer.baseUrl }
        }

        @JvmStatic
        @AfterAll
        fun stop() = fakeServer.close()
    }

    @Test
    fun `상한이 차면 업로드·설문은 429 이고 호출은 나가지 않으며 라운드의 Brief 는 기본 Brief 로 대체`() {
        val sid = newSession()
        fake.ok(PEPPER_ANALYSIS)
        val pid: String = JsonPath.read(upload(sid).andExpect(status().isCreated).andReturn().response.contentAsString, "$.photoId")
        fake.ok("""{"verdict":"allow","reason":"none"}""")
        survey(sid, "귀엽게").andExpect(status().isOk)
        assertEquals(2, fake.count)

        val files = photoFiles()
        upload(sid).andExpect(status().isTooManyRequests).andExpect(jsonPath("$.error.code").value("DAILY_LIMIT_REACHED"))
            .andExpect(jsonPath("$.error.message").value("오늘 만들 수 있는 양을 모두 썼어요. 내일 다시 시도해 주세요."))
        survey(sid, "다른 코멘트").andExpect(status().isTooManyRequests).andExpect(jsonPath("$.error.code").value("DAILY_LIMIT_REACHED"))
        assertEquals(2, fake.count)
        assertEquals(files, photoFiles())

        // 라운드는 도중에 Brief 가 막혀도 실패로 끝나지 않는다(이미지는 가짜 공급자).
        val rid = startRound(sid, pid)
        assertEquals("SUCCEEDED", waitRound(rid))
        assertEquals(2, fake.count)
        val json = db.sql("SELECT brief_json FROM rounds WHERE id = ?").param(rid).query(String::class.java).single()
        assertTrue(json.contains("\"source\":\"default\""), json)
    }
}

/** 키가 없으면 auto 는 가짜 — 앱은 이전과 똑같이 동작한다. */
@SpringBootTest(properties = ["ANTHROPIC_API_KEY=", "app.providers.brief=auto", "app.providers.classifier=auto", "app.providers.analysis=auto"])
@AutoConfigureMockMvc
class NoKeyFakeTest(
    @Autowired val brief: BriefGenerator, @Autowired val classifier: CommentClassifier, @Autowired val analyzer: PhotoAnalyzer,
) {
    companion object {
        val tmp: Path = Files.createTempDirectory("pw-nokey")

        @JvmStatic
        @org.springframework.test.context.DynamicPropertySource
        fun props(r: org.springframework.test.context.DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmp.toString() }
        }
    }

    @Test
    fun `키가 없으면 auto 는 fake`() {
        assertTrue(brief is FakeBriefGenerator)
        assertTrue(classifier is AllowAllClassifier)
        assertTrue(analyzer is NoPhotoAnalyzer)
    }
}
