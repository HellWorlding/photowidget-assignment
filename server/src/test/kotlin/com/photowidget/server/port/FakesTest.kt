package com.photowidget.server.port

import com.photowidget.server.session.Survey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

class FakesTest {
    private val survey = Survey(listOf("todo"), "cute_3d", "bright", "")

    @Test
    fun `가짜 Brief 는 프롬프트 3개이고 기본 금지 항목이 전부 들어 있다`() {
        val brief = FakeBriefGenerator().generate(BriefInput(survey, ByteArray(0), "image/jpeg"))
        assertEquals(3, brief.prompts.size)
        brief.prompts.forEach { p -> BASE_NEGATIVES.forEach { assertTrue(p.contains(it), "$it 누락") } }
        assertTrue(Regex("#[0-9A-F]{6}").matches(brief.palette.text))
    }

    @Test
    fun `가짜 이미지는 알파 채널이 있는 PNG 이고 바깥은 투명하다`() {
        val r = FakeImageProvider().generate("p", ByteArray(0), "image/jpeg") as ImageResult.Success
        val img = ImageIO.read(ByteArrayInputStream(r.png))
        assertTrue(img.colorModel.hasAlpha())
        assertEquals(0, img.getRGB(0, 0) ushr 24)
        assertTrue((img.getRGB(256, 300) ushr 24) > 0)
    }

    @Test
    fun `실패 흉내 - all 은 전부 실패, first 는 프롬프트별 첫 호출만 실패, reject 는 안전 거부`() {
        assertTrue(FakeImageProvider(failure = "all").edit("p", ByteArray(0)) is ImageResult.Failed)
        val first = FakeImageProvider(failure = "first")
        assertTrue(first.generate("p", ByteArray(0), "m") is ImageResult.Failed)
        assertTrue(first.generate("q", ByteArray(0), "m") is ImageResult.Failed)
        assertTrue(first.generate("p", ByteArray(0), "m") is ImageResult.Success)
        assertTrue(first.generate("q", ByteArray(0), "m") is ImageResult.Success)
        assertEquals(4, first.callCount)
        assertTrue(FakeImageProvider(failure = "reject").generate("p", ByteArray(0), "m") is ImageResult.Rejected)
    }

    @Test
    fun `가짜 수정 계획은 지시를 담고 배치 요청으로 보지 않는다`() {
        val plan = FakeBriefGenerator().planEdit("{}", "리본을 달아 줘")
        assertTrue(plan.prompt.startsWith("리본을 달아 줘"))
        assertEquals(false, plan.layoutOnly)
    }
}
