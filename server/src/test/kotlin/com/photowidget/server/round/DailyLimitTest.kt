package com.photowidget.server.round

import com.jayway.jsonpath.JsonPath
import com.photowidget.server.TestImages
import com.photowidget.server.port.ImageProvider
import com.photowidget.server.port.ImageResult
import com.photowidget.server.quota.DailyImageLimit
import com.photowidget.server.quota.LimitedImageProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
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
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 하루 이미지 호출 상한(한도 7: 라운드 한 번 3장 + 수정 4번). 시험마다 다른 날짜를 써서 서로의 수가 섞이지 않는다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(RoundsTestConfig::class)
class DailyLimitTest(
    @Autowired val mvc: MockMvc,
    @Autowired imageProvider: ImageProvider,
    @Autowired val clock: MutableClock,
    @Autowired val daily: DailyImageLimit,
    @Autowired val db: JdbcClient,
) {
    companion object {
        val tmp: Path = Files.createTempDirectory("pw-daily-test")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmp.toString() }
            r.add("app.limits.daily-image-calls") { "7" }
        }

        /** 테스트 인스턴스는 메서드마다 새로 만들어지므로 날짜 번호는 companion 에 둔다. */
        val dayCounter = java.util.concurrent.atomic.AtomicInteger()

        const val SURVEY = """{"widgets":["todo"],"style":"cute_3d","mood":"bright","comment":""}"""
    }

    val provider = (imageProvider as LimitedImageProvider).delegate as ScriptedImageProvider

    @BeforeEach
    fun reset() {
        provider.reset()
        clock.now = Instant.parse("2026-10-%02dT03:00:00Z".format(dayCounter.incrementAndGet())) // KST 정오 무렵
    }

    private fun read(body: String, path: String): Any? = JsonPath.read<Any?>(body, path)
    private fun ResultActions.text() = andReturn().response.contentAsString
    private fun key() = UUID.randomUUID().toString()
    private fun used() = db.sql("SELECT COALESCE(SUM(image_calls),0) FROM daily_usage WHERE usage_date = ?")
        .param(java.time.LocalDate.ofInstant(clock.instant(), DailyImageLimit.KST)).query(Int::class.java).single()

    private fun ready(): Pair<String, String> {
        val sid = read(mvc.perform(post("/api/sessions")).andExpect(status().isCreated).text(), "$.sessionId") as String
        val pid = read(
            mvc.perform(multipart("/api/sessions/$sid/photos").file(MockMultipartFile("file", "a.jpg", "image/jpeg", TestImages.realJpeg(100, 80))).param("consent", "true"))
                .andExpect(status().isCreated).text(), "$.photoId") as String
        mvc.perform(put("/api/sessions/$sid/survey").contentType(MediaType.APPLICATION_JSON).content(SURVEY)).andExpect(status().isOk)
        return sid to pid
    }

    private fun startRound(sid: String, pid: String) = mvc.perform(
        post("/api/sessions/$sid/rounds").header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content("""{"photoId":"$pid"}"""))

    private fun startEdit(chr: String) = mvc.perform(
        post("/api/characters/$chr/edits").header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
            .content("""{"instruction":"리본","baseVersion":1}"""))

    private fun waitDone(fetch: () -> String): String {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (true) {
            val body = fetch()
            val st = read(body, "$.status") as String
            if (st != "PENDING" && st != "RUNNING") return body
            check(System.nanoTime() < end) { "작업이 끝나지 않았다" }
            Thread.sleep(25)
        }
    }

    private fun runRound(sid: String, pid: String): String {
        val rid = read(startRound(sid, pid).andExpect(status().isAccepted).text(), "$.roundId") as String
        return waitDone { mvc.perform(get("/api/rounds/$rid")).andReturn().response.contentAsString }
    }

    private fun quota(sid: String) = read(mvc.perform(get("/api/sessions/$sid")).andReturn().response.contentAsString, "$.quota") as Map<*, *>

    private val limitMsg = "오늘 만들 수 있는 양을 모두 썼어요. 내일 다시 시도해 주세요."

    @Test
    fun `라운드 후 남은 수가 6 미만이면 라운드 시작은 429 이고 차감도 호출도 없다`() {
        val (sid, pid) = ready()
        val body = runRound(sid, pid)
        assertEquals("SUCCEEDED", read(body, "$.status"))
        assertEquals(3, used())
        startRound(sid, pid).andExpect(status().`is`(429)).andExpect(jsonPath("$.error.code").value("DAILY_LIMIT_REACHED"))
            .andExpect(jsonPath("$.error.message").value(limitMsg))
        assertEquals(1, quota(sid)["roundsUsed"]); assertEquals(3, provider.calls.get()); assertEquals(3, used())
    }

    @Test
    fun `수정 시작은 남은 수가 1 미만일 때만 429 이고 차감이 없다`() {
        val (sid, pid) = ready()
        val round = runRound(sid, pid)
        val cid = (read(round, "$.candidates[*].candidateId") as List<*>).first() as String
        val chr = read(mvc.perform(post("/api/sessions/$sid/selection").contentType(MediaType.APPLICATION_JSON).content("""{"candidateId":"$cid"}"""))
            .andExpect(status().isCreated).text(), "$.characterId") as String
        repeat(4) {
            val eid = read(startEdit(chr).andExpect(status().isAccepted).text(), "$.editId") as String
            assertEquals("SUCCEEDED", read(waitDone { mvc.perform(get("/api/edits/$eid")).andReturn().response.contentAsString }, "$.status"))
        }
        assertEquals(7, used())
        startEdit(chr).andExpect(status().`is`(429)).andExpect(jsonPath("$.error.code").value("DAILY_LIMIT_REACHED"))
        assertEquals(4, quota(sid)["editsUsed"]); assertEquals(7, provider.calls.get())
    }

    @Test
    fun `실패와 재시도도 호출로 센다`() {
        provider.onGenerate = { ImageResult.Failed("x") }
        val (sid, pid) = ready()
        val body = runRound(sid, pid)
        assertEquals("FAILED", read(body, "$.status"))
        assertEquals(6, provider.calls.get()); assertEquals(6, used()); assertEquals(1, daily.remaining())
        startRound(sid, pid).andExpect(status().`is`(429)).andExpect(jsonPath("$.error.code").value("DAILY_LIMIT_REACHED"))
        assertEquals(0, quota(sid)["roundsUsed"])
    }

    @Test
    fun `작업 도중 상한에 닿으면 공급자에 나가지 않고 실패로 돌아온다`() {
        repeat(7) { assertTrue(daily.tryConsume()) }
        assertFalse(daily.tryConsume())
        val r = (provider.let { LimitedImageProvider(it) { daily } }).generate("p", ByteArray(1), "image/jpeg")
        assertTrue(r is ImageResult.Failed)
        assertEquals(0, provider.calls.get()); assertEquals(7, used())
    }

    @Test
    fun `기존 검사(404 400 409)가 하루 상한 429 보다 먼저다`() {
        repeat(7) { daily.tryConsume() }
        val sid = read(mvc.perform(post("/api/sessions")).andExpect(status().isCreated).text(), "$.sessionId") as String
        mvc.perform(post("/api/sessions/ses_none/rounds").header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content("""{"photoId":"p"}"""))
            .andExpect(status().isNotFound)
        mvc.perform(post("/api/sessions/$sid/rounds").contentType(MediaType.APPLICATION_JSON).content("""{"photoId":"p"}""")).andExpect(status().isBadRequest)
        startRound(sid, "pho_x").andExpect(status().isConflict).andExpect(jsonPath("$.error.code").value("INVALID_STATE"))
        startEdit("chr_none").andExpect(status().isNotFound)
    }

    @Test
    fun `날짜가 바뀌면(서울 자정) 다시 쓸 수 있다`() {
        clock.now = Instant.parse("2026-12-19T14:59:59Z") // 서울 12-19 23:59:59
        repeat(7) { daily.tryConsume() }
        assertEquals(0, daily.remaining())
        clock.now = Instant.parse("2026-12-19T15:00:00Z") // 서울 12-20 00:00:00
        assertEquals(7, daily.remaining())
        clock.now = Instant.parse("2026-12-19T14:59:59Z")
        assertEquals(0, daily.remaining())
    }

    @Test
    fun `수는 DB 에 있어서 새 인스턴스(재시작)도 같은 수를 본다`() {
        repeat(5) { daily.tryConsume() }
        val restarted = DailyImageLimit(db, clock, 7)
        assertEquals(2, restarted.remaining())
        assertTrue(restarted.tryConsume()); assertTrue(restarted.tryConsume()); assertFalse(restarted.tryConsume())
        assertEquals(0, daily.remaining())
    }

    @Test
    fun `동시에 불러도 상한을 넘지 않는다`() {
        val pool = Executors.newFixedThreadPool(16)
        val results = (1..40).map { pool.submit<Boolean> { daily.tryConsume() } }.map { it.get() }
        pool.shutdown()
        assertEquals(7, results.count { it }); assertEquals(7, used())
    }
}
