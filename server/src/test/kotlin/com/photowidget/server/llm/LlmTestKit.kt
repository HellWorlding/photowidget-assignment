package com.photowidget.server.llm

import com.photowidget.server.config.ProviderKeys
import com.sun.net.httpserver.HttpServer
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Clock
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

const val TEST_KEY = "sk-ant-test-KEY-123456"

class RecordedRequest(val path: String, val headers: Map<String, String>, val body: String) {
    val json: JsonNode by lazy { JsonMapper.builder().build().readTree(body) }
}

/** 테스트 안에서 Anthropic Messages API 를 흉내 내는 서버. 큐에 넣은 응답을 차례로 준다(없으면 500). */
class FakeAnthropic : AutoCloseable {
    class Reply(val status: Int, val body: String, val delayMs: Long = 0)

    private val replies = ConcurrentLinkedQueue<Reply>()
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val body = ex.requestBody.readAllBytes().toString(Charsets.UTF_8)
            requests += RecordedRequest(ex.requestURI.path, ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }, body)
            val r = replies.poll() ?: Reply(500, "{}")
            if (r.delayMs > 0) Thread.sleep(r.delayMs)
            val bytes = r.body.toByteArray()
            try {
                ex.responseHeaders.add("content-type", "application/json")
                ex.sendResponseHeaders(r.status, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            } catch (_: java.io.IOException) {
                // 클라이언트가 시간 초과로 끊었다
            }
        }
        executor = java.util.concurrent.Executors.newCachedThreadPool()
        start()
    }
    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"
    val count: Int get() = requests.size

    fun reset() { replies.clear(); requests.clear() }

    fun reply(status: Int, body: String, delayMs: Long = 0) { replies += Reply(status, body, delayMs) }

    /** 구조화 출력 성공 응답: content[0] 이 text 블록, 안에 [json] 문자열. */
    fun ok(json: String, input: Int = 11, output: Int = 7) {
        val text = JsonMapper.builder().build().writeValueAsString(json)
        reply(200, """{"id":"msg_1","type":"message","role":"assistant","stop_reason":"end_turn","content":[{"type":"text","text":$text}],"usage":{"input_tokens":$input,"output_tokens":$output}}""")
    }

    fun refusal() = reply(200, """{"type":"message","stop_reason":"refusal","content":[],"usage":{"input_tokens":3,"output_tokens":0}}""")

    override fun close() = server.stop(0)
}

object LlmKit {
    private val seq = AtomicInteger()

    fun limit(max: Int, clock: Clock = Clock.systemUTC()): DailyLlmLimit {
        val ds = DriverManagerDataSource("jdbc:h2:mem:llm${seq.incrementAndGet()};DB_CLOSE_DELAY=-1", "sa", "")
        JdbcTemplate(ds).execute("CREATE TABLE daily_llm_usage (usage_date DATE PRIMARY KEY, calls INT NOT NULL)")
        return DailyLlmLimit(JdbcClient.create(ds), clock, max)
    }

    fun settings(base: String, responseTimeoutSec: Long = 5, briefTimeoutSec: Long = 5, classifierTimeoutSec: Long = 5) = LlmSettings(
        base, "2026-10-21", "claude-sonnet-5-5", "claude-haiku-5-5", 2, responseTimeoutSec, briefTimeoutSec, classifierTimeoutSec,
    )

    fun client(fake: FakeAnthropic, max: Int = 300, key: String = TEST_KEY, responseTimeoutSec: Long = 5, briefTimeoutSec: Long = 5): Triple<LlmClient, LlmSettings, DailyLlmLimit> {
        val s = settings(fake.baseUrl, responseTimeoutSec, briefTimeoutSec)
        val l = limit(max)
        return Triple(LlmClient(s, ProviderKeys(key, ""), l), s, l)
    }
}
