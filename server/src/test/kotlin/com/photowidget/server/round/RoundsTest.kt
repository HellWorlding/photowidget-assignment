package com.photowidget.server.round

import com.jayway.jsonpath.JsonPath
import com.photowidget.server.port.BriefGenerator
import com.photowidget.server.port.BriefInput
import com.photowidget.server.port.Classification
import com.photowidget.server.port.CommentClassifier
import com.photowidget.server.port.EditPlan
import com.photowidget.server.port.FakeBriefGenerator
import com.photowidget.server.port.FakeImageProvider
import com.photowidget.server.port.GeneratedBrief
import com.photowidget.server.port.ImageProvider
import com.photowidget.server.port.ImageResult
import com.photowidget.server.quota.LimitedImageProvider
import com.photowidget.server.quota.QuotaPolicy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

/** 호출 수를 세고, 프롬프트별 결과·지연(문)을 조절할 수 있는 이미지 공급자. */
class ScriptedImageProvider : ImageProvider {
    private val ok = FakeImageProvider()
    val calls = AtomicInteger()
    val inFlight = AtomicInteger()
    @Volatile var gate: CountDownLatch? = null
    @Volatile var onGenerate: (String) -> ImageResult? = { null }
    @Volatile var onEdit: () -> ImageResult? = { null }
    private val seenPrompts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun reset() {
        calls.set(0); gate = null; onGenerate = { null }; onEdit = { null }; seenPrompts.clear()
    }

    /** 프롬프트마다 첫 호출만 실패하는 흉내(FakeImageProvider 의 first 는 호출 순서 기준이라 동시 실행에서 흔들린다). */
    fun failFirstPerPrompt() {
        onGenerate = { p -> if (seenPrompts.add(p)) ImageResult.Failed("first") else null }
    }

    private fun run(script: ImageResult?, real: () -> ImageResult): ImageResult {
        calls.incrementAndGet(); inFlight.incrementAndGet()
        try {
            gate?.await(30, TimeUnit.SECONDS)
            return script ?: real()
        } finally { inFlight.decrementAndGet() }
    }

    override fun generate(prompt: String, referencePhoto: ByteArray, referenceMime: String) =
        run(onGenerate(prompt)) { ok.generate(prompt, referencePhoto, referenceMime) }

    override fun edit(prompt: String, basePng: ByteArray) = run(onEdit()) { ok.edit(prompt, basePng) }
}

class MutableClock(@Volatile var now: Instant) : Clock() {
    override fun getZone() = ZoneOffset.UTC
    override fun withZone(zone: java.time.ZoneId) = this
    override fun instant(): Instant = now
}

class ScriptedBrief : BriefGenerator {
    private val base = FakeBriefGenerator()
    @Volatile var layoutOnly = false
    @Volatile var rejected = false
    @Volatile var lastRequest: String? = null
    override fun generate(input: BriefInput): GeneratedBrief { lastRequest = input.rerollRequest; return base.generate(input) }
    override fun planEdit(briefJson: String, instruction: String) =
        if (rejected) EditPlan("", rejected = true) else if (layoutOnly) EditPlan(instruction, layoutOnly = true) else base.planEdit(briefJson, instruction)
}

class ScriptedClassifier : CommentClassifier {
    @Volatile var reject: String? = null
    @Volatile var fail = false
    val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
    override fun classify(comment: String): Classification {
        seen += comment
        if (fail) throw com.photowidget.server.web.ApiException.upstreamFailed()
        return reject?.let { Classification.Reject(it) } ?: Classification.Allow
    }
}

@TestConfiguration
class RoundsTestConfig {
    @Bean @Primary fun scriptedImage() = ScriptedImageProvider()
    @Bean @Primary fun scriptedBrief() = ScriptedBrief()
    @Bean @Primary fun scriptedClassifier() = ScriptedClassifier()
    @Bean @Primary fun testClock() = MutableClock(Instant.parse("2026-12-19T13:41:00Z"))
}

@SpringBootTest
@AutoConfigureMockMvc
@Import(RoundsTestConfig::class)
class RoundsTest(
    @Autowired val mvc: MockMvc,
    @Autowired imageProvider: ImageProvider,
    @Autowired val brief: ScriptedBrief,
    @Autowired val classifier: ScriptedClassifier,
    @Autowired val clock: MutableClock,
    @Autowired val repo: RoundRepository,
    @Autowired val sweeper: StartupSweeper,
) {
    /** 공급자 빈은 하루 상한 데코레이터로 감싸여 있다. 호출을 세는 진짜 대역을 꺼낸다. */
    val provider = (imageProvider as LimitedImageProvider).delegate as ScriptedImageProvider

    companion object {
        val tmp: Path = Files.createTempDirectory("pw-rounds-test")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) {
            r.add("app.data-dir") { tmp.toString() }
            r.add("app.job.timeout-ms") { "1500" }
        }

        val jpeg = com.photowidget.server.TestImages.jpeg(100, 80)
        const val SURVEY = """{"widgets":["todo","dday"],"style":"cute_3d","mood":"bright","comment":"하트"}"""
    }

    @BeforeEach
    fun reset() {
        provider.reset(); brief.layoutOnly = false; classifier.reject = null; classifier.fail = false; classifier.seen.clear(); brief.lastRequest = null
        clock.now = Instant.parse("2026-12-19T13:41:00Z")
    }

    // ---------- 도우미 ----------
    private fun read(body: String, path: String): Any? = JsonPath.read<Any?>(body, path)
    private fun ResultActions.text() = andReturn().response.contentAsString
    private fun key() = UUID.randomUUID().toString()

    private fun newSession(): String =
        read(mvc.perform(post("/api/sessions")).andExpect(status().isCreated).text(), "$.sessionId") as String

    private fun addPhoto(sid: String): String = read(
        mvc.perform(multipart("/api/sessions/$sid/photos").file(MockMultipartFile("file", "a.jpg", "image/jpeg", jpeg)).param("consent", "true"))
            .andExpect(status().isCreated).text(),
        "$.photoId",
    ) as String

    private fun saveSurvey(sid: String) {
        mvc.perform(put("/api/sessions/$sid/survey").contentType(MediaType.APPLICATION_JSON).content(SURVEY)).andExpect(status().isOk)
    }

    private fun ready(): Pair<String, String> {
        val sid = newSession(); val pid = addPhoto(sid); saveSurvey(sid); return sid to pid
    }

    private fun startRound(sid: String, pid: String, key: String? = key(), body: String = """{"photoId":"$pid"}"""): ResultActions {
        val req = post("/api/sessions/$sid/rounds").contentType(MediaType.APPLICATION_JSON).content(body)
        if (key != null) req.header("Idempotency-Key", key)
        return mvc.perform(req)
    }

    private fun roundJson(rid: String) = mvc.perform(get("/api/rounds/$rid")).andExpect(status().isOk).text()

    private fun waitDone(fetch: () -> String): String {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (true) {
            val body = fetch()
            val st = read(body, "$.status") as String
            if (st != "PENDING" && st != "RUNNING") return body
            check(System.nanoTime() < end) { "작업이 끝나지 않았다: $st" }
            Thread.sleep(25)
        }
    }

    /** 라운드를 시작해 끝날 때까지 기다리고 최종 조회 본문을 돌려준다. */
    private fun runRound(sid: String, pid: String): Pair<String, String> {
        val rid = read(startRound(sid, pid).andExpect(status().isAccepted).text(), "$.roundId") as String
        return rid to waitDone { roundJson(rid) }
    }

    private fun session(sid: String) = mvc.perform(get("/api/sessions/$sid")).andExpect(status().isOk).text()

    private fun candidateIds(roundBody: String): List<String> =
        (read(roundBody, "$.candidates[*].candidateId") as List<*>).map { it as String }

    private fun select(sid: String, cid: String) =
        mvc.perform(post("/api/sessions/$sid/selection").contentType(MediaType.APPLICATION_JSON).content("""{"candidateId":"$cid"}"""))

    private fun startEdit(chr: String, instruction: String = "리본을 달아 줘", base: Int = 1, key: String? = key()): ResultActions {
        val req = post("/api/characters/$chr/edits").contentType(MediaType.APPLICATION_JSON)
            .content("""{"instruction":"$instruction","baseVersion":$base}""")
        if (key != null) req.header("Idempotency-Key", key)
        return mvc.perform(req)
    }

    private fun runEdit(chr: String, base: Int = 1): String {
        val eid = read(startEdit(chr, base = base).andExpect(status().isAccepted).text(), "$.editId") as String
        return waitDone { mvc.perform(get("/api/edits/$eid")).andExpect(status().isOk).text() }
    }

    /** 라운드 성공 후 첫 후보를 골라 캐릭터 id 를 돌려준다. */
    private fun chosen(): Pair<String, String> {
        val (sid, pid) = ready()
        val (_, body) = runRound(sid, pid)
        val chr = read(select(sid, candidateIds(body).first()).andExpect(status().isCreated).text(), "$.characterId") as String
        return sid to chr
    }

    // ---------- 다시 뽑기 요청 글(계약 2.4) ----------
    private fun withRequest(pid: String, request: String) =
        """{"photoId":"$pid","request":${tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(request)}}"""

    @Test
    fun `요청 글은 정규화돼 저장되고 Brief 입력에 줄바꿈 없이 전달된다, 요청 없으면 null`() {
        val (sid, pid) = ready(); classifier.seen.clear()
        runRound(sid, pid)
        assertNull(brief.lastRequest); assertTrue(classifier.seen.isEmpty())
        val rid = read(startRound(sid, pid, body = withRequest(pid, "  더 둥글게\n눈은 크게  ")).andExpect(status().isAccepted).text(), "$.roundId") as String
        waitDone { roundJson(rid) }
        assertEquals("더 둥글게 눈은 크게", brief.lastRequest)
        assertEquals(listOf("더 둥글게 눈은 크게"), classifier.seen)
        assertEquals("더 둥글게 눈은 크게", repo.findRound(rid)!!.requestText)
    }

    @Test
    fun `빈 요청·공백만은 없는 것으로 보고 분류기를 부르지 않는다`() {
        val (sid, pid) = ready(); classifier.seen.clear()
        val rid = read(startRound(sid, pid, body = withRequest(pid, "   ")).andExpect(status().isAccepted).text(), "$.roundId") as String
        waitDone { roundJson(rid) }
        assertNull(repo.findRound(rid)!!.requestText); assertNull(brief.lastRequest); assertTrue(classifier.seen.isEmpty())
    }

    @Test
    fun `요청 글 301자와 제어 문자는 400 field=request 이고 분류기를 부르지 않는다`() {
        val (sid, pid) = ready(); classifier.seen.clear()
        startRound(sid, pid, body = withRequest(pid, "가".repeat(301))).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.detail.field").value("request"))
        startRound(sid, pid, body = withRequest(pid, "가\u0007나")).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.detail.field").value("request"))
        startRound(sid, pid, body = withRequest(pid, "가".repeat(300))).andExpect(status().isAccepted)
        assertEquals(1, classifier.seen.size)
    }

    @Test
    fun `요청 글 분류 거부는 422 field=request 이고 라운드·차감이 없다`() {
        val (sid, pid) = ready(); classifier.seen.clear()
        classifier.reject = "franchise_ip"
        startRound(sid, pid, body = withRequest(pid, "만화 주인공처럼")).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.error.code").value("SAFETY_REJECTED"))
            .andExpect(jsonPath("$.error.detail.field").value("request")).andExpect(jsonPath("$.error.detail.reason").value("franchise_ip"))
        val s = session(sid)
        assertEquals(emptyList<Any>(), read(s, "$.rounds")); assertNull(read(s, "$.activeJob")); assertEquals(0, read(s, "$.quota.roundsUsed"))
    }

    @Test
    fun `요청 글 분류 실패는 502 이고 라운드·차감이 없다`() {
        val (sid, pid) = ready(); classifier.seen.clear()
        classifier.fail = true
        startRound(sid, pid, body = withRequest(pid, "더 둥글게")).andExpect(status().isBadGateway)
        val s = session(sid)
        assertEquals(emptyList<Any>(), read(s, "$.rounds")); assertEquals(0, read(s, "$.quota.roundsUsed"))
    }

    @Test
    fun `같은 키 재요청은 분류기를 다시 부르지 않는다, 횟수가 찬 뒤에는 분류 전에 409`() {
        val (sid, pid) = ready(); classifier.seen.clear()
        val k = key()
        val rid = read(startRound(sid, pid, k, withRequest(pid, "더 둥글게")).andExpect(status().isAccepted).text(), "$.roundId") as String
        assertEquals(rid, read(startRound(sid, pid, k, withRequest(pid, "더 둥글게")).andExpect(status().isAccepted).text(), "$.roundId"))
        assertEquals(1, classifier.seen.size)
        waitDone { roundJson(rid) }
        repeat(QuotaPolicy.ROUNDS_MAX - 1) { runRound(sid, pid) }
        classifier.seen.clear()
        startRound(sid, pid, body = withRequest(pid, "또 해줘")).andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("QUOTA_EXCEEDED"))
        assertTrue(classifier.seen.isEmpty())
    }

    // ---------- 횟수·라운드 ----------
    @Test
    fun `총 횟수를 넘긴 라운드는 409 QUOTA_EXCEEDED 이고 roundsUsed 는 상한 그대로 (다른 사진 포함)`() {
        val max = QuotaPolicy.ROUNDS_MAX
        assertEquals(5, max)
        val (sid, pid) = ready()
        repeat(max - 1) { runRound(sid, pid) }
        runRound(sid, addPhoto(sid))
        startRound(sid, pid).andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("QUOTA_EXCEEDED")).andExpect(jsonPath("$.error.detail.kind").value("round"))
        val q = read(session(sid), "$.quota") as Map<*, *>
        assertEquals(max, q["roundsUsed"]); assertEquals(0, q["roundsLeft"])
    }

    @Test
    fun `3장 중 1장만 성공해도 차감 1`() {
        provider.onGenerate = { p -> if (p.contains("smiling")) null else ImageResult.Failed("x") }
        val (sid, pid) = ready()
        val (_, body) = runRound(sid, pid)
        assertEquals("SUCCEEDED", read(body, "$.status"))
        assertEquals(listOf("SUCCEEDED", "FAILED", "FAILED"), read(body, "$.candidates[*].status"))
        assertEquals(1, read(body, "$.quota.roundsUsed"))
        assertTrue((read(body, "$.candidates[0].assetUrl") as String).startsWith("/api/assets/ast_"))
    }

    @Test
    fun `전부 실패하면 차감 0 FAILED 이고 장당 1회 재시도로 호출 6번`() {
        provider.onGenerate = { ImageResult.Failed("x") }
        val (sid, pid) = ready()
        val (_, body) = runRound(sid, pid)
        assertEquals("FAILED", read(body, "$.status"))
        assertEquals("UPSTREAM_FAILED", read(body, "$.error.code"))
        assertEquals(emptyList<Any>(), read(body, "$.candidates"))
        assertEquals(0, read(body, "$.quota.roundsUsed"))
        assertEquals(6, provider.calls.get())
        assertEquals(0, read(session(sid), "$.quota.roundsUsed"))
    }

    @Test
    fun `시간 초과·지원 안 되는 입력은 재시도하지 않는다 (호출 3번)`() {
        for (msg in listOf("timeout", "unsupported input")) {
            provider.reset()
            provider.onGenerate = { ImageResult.Failed(msg) }
            val (sid, pid) = ready()
            val (_, body) = runRound(sid, pid)
            assertEquals("FAILED", read(body, "$.status"))
            assertEquals(3, provider.calls.get(), msg)
        }
    }

    @Test
    fun `HEIC 사진으로 라운드를 시작하면 409 이고 공급자 호출·차감 없음`() {
        val sid = newSession()
        val pid = read(mvc.perform(multipart("/api/sessions/$sid/photos")
            .file(MockMultipartFile("file", "a.heic", "image/heic", com.photowidget.server.TestImages.heic(400L to 300L)))
            .param("consent", "true")).andExpect(status().isCreated).text(), "$.photoId") as String
        saveSurvey(sid)
        startRound(sid, pid).andExpect(status().isConflict).andExpect(jsonPath("$.error.code").value("INVALID_STATE"))
        assertEquals(0, provider.calls.get())
    }

    @Test
    fun `전부 안전 거부면 차감 0 REJECTED 이고 재시도 없음`() {
        provider.onGenerate = { ImageResult.Rejected() }
        val (sid, pid) = ready()
        val (_, body) = runRound(sid, pid)
        assertEquals("REJECTED", read(body, "$.status"))
        assertEquals("SAFETY_REJECTED", read(body, "$.error.code"))
        assertEquals(0, read(body, "$.quota.roundsUsed"))
        assertEquals(3, provider.calls.get())
    }

    @Test
    fun `장당 첫 시도 실패는 1회 재시도로 3장 모두 성공 (공급자 호출 6번)`() {
        provider.failFirstPerPrompt()
        val (sid, pid) = ready()
        val (_, body) = runRound(sid, pid)
        assertEquals(listOf("SUCCEEDED", "SUCCEEDED", "SUCCEEDED"), read(body, "$.candidates[*].status"))
        assertEquals(6, provider.calls.get())
        assertEquals(1, read(body, "$.quota.roundsUsed"))
    }

    @Test
    fun `알파 채널 없는 PNG 는 그 후보만 FAILED`() {
        val rgb = BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(rgb, "png", it) }.toByteArray()
        provider.onGenerate = { p -> if (p.contains("smiling")) ImageResult.Success(bytes) else null }
        val (sid, pid) = ready()
        val (_, body) = runRound(sid, pid)
        assertEquals(listOf("FAILED", "SUCCEEDED", "SUCCEEDED"), read(body, "$.candidates[*].status"))
    }

    @Test
    fun `같은 Idempotency-Key 재요청은 같은 roundId 이고 공급자 호출이 늘지 않는다 - 키 없으면 400`() {
        val (sid, pid) = ready()
        val k = key()
        val first = read(startRound(sid, pid, k).andExpect(status().isAccepted).text(), "$.roundId") as String
        waitDone { roundJson(first) }
        val calls = provider.calls.get()
        val again = startRound(sid, pid, k).andExpect(status().isAccepted).text()
        assertEquals(first, read(again, "$.roundId"))
        assertEquals(calls, provider.calls.get())
        assertEquals(1, read(session(sid), "$.rounds.length()"))
        startRound(sid, pid, null).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST")).andExpect(jsonPath("$.error.detail.field").value("Idempotency-Key"))
    }

    @Test
    fun `진행 중에 새 라운드는 409 JOB_IN_PROGRESS 이고 세션 조회에 activeJob`() {
        provider.gate = CountDownLatch(1)
        val (sid, pid) = ready()
        val rid = read(startRound(sid, pid).andExpect(status().isAccepted).text(), "$.roundId") as String
        startRound(sid, pid).andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("JOB_IN_PROGRESS")).andExpect(jsonPath("$.error.detail.jobId").value(rid))
        val s = session(sid)
        assertEquals("round", read(s, "$.activeJob.kind")); assertEquals(rid, read(s, "$.activeJob.id"))
        provider.gate!!.countDown()
        waitDone { roundJson(rid) }
        assertNull(read(session(sid), "$.activeJob"))
    }

    @Test
    fun `한 장씩 끝나는 대로 후보 상태가 저장된다`() {
        val release = CountDownLatch(1)
        provider.onGenerate = { p -> if (p.contains("smiling")) null else { release.await(30, TimeUnit.SECONDS); null } }
        val (sid, pid) = ready()
        val rid = read(startRound(sid, pid).andExpect(status().isAccepted).text(), "$.roundId") as String
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var body = roundJson(rid)
        while (read(body, "$.candidates[0].status") != "SUCCEEDED") {
            check(System.nanoTime() < end); Thread.sleep(25); body = roundJson(rid)
        }
        assertEquals("RUNNING", read(body, "$.status"))
        assertEquals(listOf("SUCCEEDED", "RUNNING", "RUNNING"), read(body, "$.candidates[*].status"))
        assertNull(read(body, "$.candidates[1].assetUrl"))
        release.countDown()
        waitDone { roundJson(rid) }
    }

    @Test
    fun `시간 초과면 FAILED 이고 차감 0`() {
        val gate = CountDownLatch(1)
        provider.gate = gate
        val (sid, pid) = ready()
        val rid = read(startRound(sid, pid).andExpect(status().isAccepted).text(), "$.roundId") as String
        val body = waitDone { roundJson(rid) }
        assertEquals("FAILED", read(body, "$.status"))
        assertEquals(0, read(body, "$.quota.roundsUsed"))
        gate.countDown() // 늦게 끝난 결과는 버려진다
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (provider.inFlight.get() > 0 && System.nanoTime() < end) Thread.sleep(25)
        Thread.sleep(100)
        val after = roundJson(rid)
        assertEquals("FAILED", read(after, "$.status"))
        assertEquals(0, read(session(sid), "$.quota.roundsUsed"))
    }

    @Test
    fun `재시작 정리 - RUNNING 으로 남은 작업이 FAILED 가 된다`() {
        val (sid, pid) = ready()
        repo.insertRound("rnd_orphan_$pid", sid, pid, key(), "2026-12-19T13:41:00Z", listOf("can_orphan_$pid"))
        repo.markRoundRunning("rnd_orphan_$pid")
        assertEquals("RUNNING", repo.findRound("rnd_orphan_$pid")!!.status)
        sweeper.sweep()
        assertEquals("FAILED", repo.findRound("rnd_orphan_$pid")!!.status)
        assertEquals("FAILED", repo.candidates("rnd_orphan_$pid").single().status)
        assertEquals(0, read(session(sid), "$.quota.roundsUsed"))
    }

    // ---------- 선택·캐릭터 ----------
    @Test
    fun `성공하지 않은 후보 선택은 409 INVALID_STATE - 없는 후보는 404`() {
        provider.onGenerate = { p -> if (p.contains("smiling")) null else ImageResult.Failed("x") }
        val (sid, pid) = ready()
        val (rid, _) = runRound(sid, pid)
        val failed = repo.candidates(rid).first { it.status == "FAILED" }.id
        select(sid, failed).andExpect(status().isConflict).andExpect(jsonPath("$.error.code").value("INVALID_STATE"))
        select(sid, "can_none").andExpect(status().isNotFound)
        assertNull(read(session(sid), "$.characterId"))
    }

    @Test
    fun `후보를 고르면 캐릭터 v1 이고 자산 PNG 를 받을 수 있다`() {
        val (sid, pid) = ready()
        val (_, body) = runRound(sid, pid)
        val out = select(sid, candidateIds(body)[1]).andExpect(status().isCreated)
            .andExpect(jsonPath("$.adoptedVersion").value(1)).andExpect(jsonPath("$.versions.length()").value(1))
            .andExpect(jsonPath("$.versions[0].baseVersion").value(null as Any?))
            .andExpect(jsonPath("$.versions[0].createdAt").value("2026-12-19T13:41:00Z"))
            .andExpect(jsonPath("$.palette.primary").value("#E8571E")).text()
        val url = read(out, "$.versions[0].assetUrl") as String
        val png = mvc.perform(get(url)).andExpect(status().isOk).andReturn().response.contentAsByteArray
        assertTrue(ImageIO.read(png.inputStream()).colorModel.hasAlpha())
        assertEquals(read(out, "$.characterId"), read(session(sid), "$.characterId"))
    }

    @Test
    fun `다시 선택하면 새 캐릭터이고 수정 횟수는 되돌아오지 않는다`() {
        val (sid, chr) = chosen()
        val e = runEdit(chr)
        assertEquals("SUCCEEDED", read(e, "$.status"))
        val rid = (read(session(sid), "$.rounds[0].roundId")) as String
        val cands = candidateIds(roundJson(rid))
        val chr2 = read(select(sid, cands[2]).andExpect(status().isCreated).text(), "$.characterId") as String
        assertTrue(chr != chr2)
        val s = session(sid)
        assertEquals(chr2, read(s, "$.characterId")); assertEquals(1, read(s, "$.quota.editsUsed"))
        mvc.perform(get("/api/characters/$chr")).andExpect(status().isOk).andExpect(jsonPath("$.adoptedVersion").value(2))
    }

    // ---------- 수정 ----------
    @Test
    fun `수정 성공은 v2 자동 채택, 차감 1, 채택 버전을 1 로 바꿔도 버전은 남는다`() {
        val (sid, chr) = chosen()
        clock.now = Instant.parse("2026-12-19T13:47:10Z")
        val e = runEdit(chr)
        assertEquals("SUCCEEDED", read(e, "$.status")); assertEquals(2, read(e, "$.resultVersion")); assertEquals(1, read(e, "$.baseVersion"))
        assertEquals(false, read(e, "$.layoutOnly")); assertEquals(1, read(e, "$.quota.editsUsed")); assertEquals(4, read(e, "$.quota.editsLeft"))
        mvc.perform(get("/api/characters/$chr")).andExpect(status().isOk)
            .andExpect(jsonPath("$.adoptedVersion").value(2)).andExpect(jsonPath("$.versions.length()").value(2))
            .andExpect(jsonPath("$.versions[1].baseVersion").value(1)).andExpect(jsonPath("$.versions[1].instruction").value("리본을 달아 줘"))
            .andExpect(jsonPath("$.versions[1].createdAt").value("2026-12-19T13:47:10Z"))
        mvc.perform(put("/api/characters/$chr/adopted-version").contentType(MediaType.APPLICATION_JSON).content("""{"version":1}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.adoptedVersion").value(1)).andExpect(jsonPath("$.versions.length()").value(2))
        mvc.perform(get("/api/characters/$chr")).andExpect(jsonPath("$.adoptedVersion").value(1)).andExpect(jsonPath("$.versions.length()").value(2))
        assertEquals(1, read(session(sid), "$.quota.editsUsed")) // 채택 변경은 차감 없음
        mvc.perform(put("/api/characters/$chr/adopted-version").contentType(MediaType.APPLICATION_JSON).content("""{"version":9}"""))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.error.message").value("그 버전을 찾을 수 없어요."))
    }

    @Test
    fun `6번째 수정은 409 이고 editsUsed 는 5 그대로`() {
        val (sid, chr) = chosen()
        repeat(5) { assertEquals("SUCCEEDED", read(runEdit(chr, base = 1), "$.status")) }
        startEdit(chr).andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("QUOTA_EXCEEDED")).andExpect(jsonPath("$.error.detail.kind").value("edit"))
        val q = read(session(sid), "$.quota") as Map<*, *>
        assertEquals(5, q["editsUsed"]); assertEquals(0, q["editsLeft"])
    }

    @Test
    fun `실패하거나 거부된 수정은 차감 0 이고 새 버전이 없다`() {
        val (sid, chr) = chosen()
        provider.onEdit = { ImageResult.Failed("x") }
        val failed = runEdit(chr)
        assertEquals("FAILED", read(failed, "$.status")); assertNull(read(failed, "$.resultVersion"))
        assertEquals("UPSTREAM_FAILED", read(failed, "$.error.code"))
        provider.onEdit = { ImageResult.Rejected() }
        val rej = runEdit(chr)
        assertEquals("REJECTED", read(rej, "$.status")); assertEquals("SAFETY_REJECTED", read(rej, "$.error.code"))
        assertEquals(0, read(session(sid), "$.quota.editsUsed"))
        mvc.perform(get("/api/characters/$chr")).andExpect(jsonPath("$.versions.length()").value(1))
    }

    @Test
    fun `수정 지시를 LLM 이 거부하면 REJECTED 이고 이미지 호출·차감이 없다`() {
        val (sid, chr) = chosen()
        brief.rejected = true
        try {
            val rej = runEdit(chr)
            assertEquals("REJECTED", read(rej, "$.status")); assertEquals("SAFETY_REJECTED", read(rej, "$.error.code"))
            assertEquals(0, read(session(sid), "$.quota.editsUsed"))
        } finally {
            brief.rejected = false
        }
    }

    @Test
    fun `배치만 바꾸는 수정은 이미지 호출 없이 SUCCEEDED, resultVersion null, 차감 0`() {
        val (sid, chr) = chosen()
        brief.layoutOnly = true
        val before = provider.calls.get()
        val e = runEdit(chr)
        assertEquals("SUCCEEDED", read(e, "$.status")); assertEquals(true, read(e, "$.layoutOnly")); assertNull(read(e, "$.resultVersion"))
        assertEquals(before, provider.calls.get())
        assertEquals(0, read(session(sid), "$.quota.editsUsed"))
    }

    @Test
    fun `코멘트 분류가 거부하면 422 SAFETY_REJECTED 이고 차감과 작업이 없다`() {
        val (sid, chr) = chosen()
        classifier.reject = "franchise_ip"
        startEdit(chr).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.error.code").value("SAFETY_REJECTED")).andExpect(jsonPath("$.error.detail.reason").value("franchise_ip"))
        assertNull(read(session(sid), "$.activeJob")); assertEquals(0, read(session(sid), "$.quota.editsUsed"))
    }

    @Test
    fun `수정 멱등 키 - 같은 키는 같은 editId 이고 호출이 늘지 않는다, 키 없으면 400, 없는 버전은 404`() {
        val (_, chr) = chosen()
        val k = key()
        val e1 = read(startEdit(chr, key = k).andExpect(status().isAccepted).text(), "$.editId") as String
        waitDone { mvc.perform(get("/api/edits/$e1")).text() }
        val calls = provider.calls.get()
        assertEquals(e1, read(startEdit(chr, key = k).andExpect(status().isAccepted).text(), "$.editId"))
        assertEquals(calls, provider.calls.get())
        startEdit(chr, key = null).andExpect(status().isBadRequest)
        startEdit(chr, base = 7).andExpect(status().isNotFound)
        mvc.perform(post("/api/characters/chr_none/edits").header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
            .content("""{"instruction":"x","baseVersion":1}""")).andExpect(status().isNotFound)
    }

    // ---------- 세션 조회 ----------
    @Test
    fun `세션 조회가 계약 2_11 모양의 진짜 값을 준다`() {
        val (sid, pid) = ready()
        var s = session(sid)
        assertEquals(emptyList<Any>(), read(s, "$.rounds")); assertNull(read(s, "$.activeJob")); assertNull(read(s, "$.characterId"))
        val (rid, body) = runRound(sid, pid)
        val chr = read(select(sid, candidateIds(body).first()).text(), "$.characterId") as String
        runEdit(chr)
        s = session(sid)
        assertEquals(rid, read(s, "$.rounds[0].roundId")); assertEquals("SUCCEEDED", read(s, "$.rounds[0].status"))
        assertEquals(chr, read(s, "$.characterId")); assertNull(read(s, "$.activeJob"))
        assertEquals(listOf(pid), read(s, "$.photos[*].photoId"))
        assertEquals(
            mapOf("roundsUsed" to 1, "roundsMax" to QuotaPolicy.ROUNDS_MAX, "roundsLeft" to QuotaPolicy.ROUNDS_MAX - 1, "editsUsed" to 1, "editsMax" to 5, "editsLeft" to 4),
            read(s, "$.quota"),
        )
    }

    @Test
    fun `라운드 시작 검사 - 설문 없음 409, 남의 사진 404, 없는 세션 404, 없는 라운드 404`() {
        val sid = newSession(); val pid = addPhoto(sid)
        startRound(sid, pid).andExpect(status().isConflict).andExpect(jsonPath("$.error.code").value("INVALID_STATE"))
        saveSurvey(sid)
        val other = newSession(); val foreign = addPhoto(other)
        startRound(sid, foreign).andExpect(status().isNotFound)
        startRound("ses_none", pid).andExpect(status().isNotFound)
        mvc.perform(get("/api/rounds/rnd_none")).andExpect(status().isNotFound)
        mvc.perform(get("/api/edits/edt_none")).andExpect(status().isNotFound)
        mvc.perform(get("/api/characters/chr_none")).andExpect(status().isNotFound)
        assertEquals(0, provider.calls.get())
    }
}
