package com.photowidget.server.llm

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode

class LlmClientTest {
    private val fake = FakeAnthropic()

    @AfterEach
    fun stop() = fake.close()

    private fun req(timeout: Long? = null) = LlmRequest(
        "test", "claude-haiku-5-5", "SYS", listOf(LlmClient.text("hi")),
        JsonSchemas.obj("a" to JsonSchemas.string, "b" to JsonSchemas.obj("c" to JsonSchemas.integer)), 100, timeout,
    )

    private fun objects(n: JsonNode, out: MutableList<JsonNode> = mutableListOf()): MutableList<JsonNode> {
        if (n.isObject) {
            if (n.path("type").asString("") == "object") out.add(n)
            n.values().forEach { objects(it, out) }
        } else if (n.isArray) n.values().forEach { objects(it, out) }
        return out
    }

    @Test
    fun `요청 헤더·모델·output_config 모양`() {
        fake.ok("""{"a":"x"}""", 21, 9)
        val (client, _, _) = LlmKit.client(fake)
        val r = client.call(req())
        assertEquals(LlmResult.Ok("""{"a":"x"}""", LlmUsage(21, 9)), r)
        val got = fake.requests.single()
        assertEquals("/v1/messages", got.path)
        assertEquals(TEST_KEY, got.headers["x-api-key"])
        assertEquals("2026-10-21", got.headers["anthropic-version"])
        assertTrue(got.headers["content-type"]!!.startsWith("application/json"))
        val j = got.json
        assertEquals("claude-haiku-5-5", j.path("model").asString(""))
        assertEquals("SYS", j.path("system").asString(""))
        assertEquals(100, j.path("max_tokens").asInt(0))
        assertEquals("user", j.path("messages").get(0).path("role").asString(""))
        assertEquals("json_schema", j.path("output_config").path("format").path("type").asString(""))
        val schema = j.path("output_config").path("format").path("schema")
        val objs = objects(schema)
        assertEquals(2, objs.size)
        for (o in objs) {
            assertFalse(o.path("additionalProperties").asBoolean(true))
            assertEquals(o.path("properties").propertyNames().toList(), o.path("required").values().map { it.asString("") })
        }
    }

    @Test
    fun `refusal 은 Refused, 5xx 는 재시도 가능한 Failed, 4xx 는 재시도 불가`() {
        val (client, _, _) = LlmKit.client(fake)
        fake.refusal()
        assertEquals(LlmResult.Refused, client.call(req()))
        fake.reply(503, "{}")
        assertEquals(LlmResult.Failed("http 503", true), client.call(req()))
        fake.reply(400, "{}")
        assertEquals(LlmResult.Failed("http 400", false), client.call(req()))
        fake.reply(200, "not json")
        assertTrue(client.call(req()) is LlmResult.Failed)
    }

    @Test
    fun `오류 본문의 종류와 설명만 실패 메시지에 담는다`() {
        val (client, _, _) = LlmKit.client(fake)
        fake.reply(400, """{"type":"error","error":{"type":"invalid_request_error","message":"credit balance is too low"}}""")
        assertEquals(LlmResult.Failed("http 400 invalid_request_error credit balance is too low", false), client.call(req()))
    }

    @Test
    fun `시간 초과는 재시도 불가 Failed`() {
        val (client, _, _) = LlmKit.client(fake, responseTimeoutSec = 1)
        fake.reply(200, "{}", delayMs = 2500)
        assertEquals(LlmResult.Failed("timeout", false), client.call(req()))
    }

    @Test
    fun `하루 상한이면 HTTP 요청이 나가지 않고 재시도도 센다`() {
        val (client, _, limit) = LlmKit.client(fake, max = 2)
        fake.ok("""{"a":"1"}"""); fake.ok("""{"a":"2"}"""); fake.ok("""{"a":"3"}""")
        assertTrue(client.call(req()) is LlmResult.Ok)
        assertTrue(client.call(req()) is LlmResult.Ok)
        assertEquals(LlmResult.Capped, client.call(req()))
        assertEquals(2, fake.count)
        assertEquals(2, limit.used())
    }

    @Test
    fun `키가 없으면 요청도 세지도 않는다`() {
        val (client, _, limit) = LlmKit.client(fake, key = "")
        assertEquals(LlmResult.Failed("no api key"), client.call(req()))
        assertEquals(0, fake.count)
        assertEquals(0, limit.used())
    }
}
