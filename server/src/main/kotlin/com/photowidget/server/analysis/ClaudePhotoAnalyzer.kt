package com.photowidget.server.analysis

import com.photowidget.server.llm.JsonSchemas
import com.photowidget.server.llm.JsonSchemas.array
import com.photowidget.server.llm.JsonSchemas.enum
import com.photowidget.server.llm.JsonSchemas.obj
import com.photowidget.server.llm.JsonSchemas.string
import com.photowidget.server.llm.LlmClient
import com.photowidget.server.llm.LlmRequest
import com.photowidget.server.llm.LlmResult
import com.photowidget.server.llm.LlmSettings
import com.photowidget.server.llm.VisionPhoto
import com.photowidget.server.session.MOODS
import com.photowidget.server.session.STYLES
import com.photowidget.server.session.CUSTOM
import com.photowidget.server.storage.ImageFormat
import com.photowidget.server.web.ApiException
import org.slf4j.LoggerFactory
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

private val SUBJECT_TYPES = listOf("object", "pet", "person", "plant", "other")
private val FIXED_STYLES = STYLES.filter { it != CUSTOM }
private val FIXED_MOODS = MOODS.filter { it != CUSTOM }
private val HEX = Regex("^#[0-9A-Fa-f]{6}$")

private val SYSTEM = """
You analyze one photo that a user uploads to turn its main subject into a cute mascot character.
Return only JSON matching the schema.
- subject: the main subject in a few plain Korean words, shown to the user (for example "주황 파프리카").
- subjectType: object, pet, person, plant or other. Use person if the main subject is a human.
- dominantColors: up to 4 dominant colors of the subject as #RRGGBB.
- suggested.style: one of ${FIXED_STYLES.joinToString(", ")}. suggested.mood: one of ${FIXED_MOODS.joinToString(", ")}.
- containsPerson: true if any real person's face or body is clearly visible anywhere in the photo, otherwise false.
Describe only what is visible. Never identify anyone.
""".trim()

private val SCHEMA = obj(
    "subject" to string,
    "subjectType" to enum(*SUBJECT_TYPES.toTypedArray()),
    "dominantColors" to array(string),
    "suggested" to obj("style" to enum(*FIXED_STYLES.toTypedArray()), "mood" to enum(*FIXED_MOODS.toTypedArray())),
    "containsPerson" to JsonSchemas.boolean,
)

/** 사진 분석(Haiku 비전, AI 설계 S1). 실패하면 null 로 돌려 업로드를 막지 않는다. 사진 바이트는 로그에 남기지 않는다. */
class ClaudePhotoAnalyzer(private val llm: LlmClient, private val settings: LlmSettings) : PhotoAnalyzer {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = JsonMapper.builder().build()

    override fun analyze(photo: ByteArray, format: ImageFormat): PhotoAnalysis? {
        val image = VisionPhoto.prepare(photo, format) ?: return null
        val req = LlmRequest(
            "analyze", settings.fastModel, SYSTEM,
            listOf(LlmClient.image(image.base64, image.mediaType), LlmClient.text("Analyze this photo.")), SCHEMA, 400,
        )
        return when (val r = llm.call(req)) {
            is LlmResult.Capped -> throw ApiException.dailyLimitReached()
            is LlmResult.Refused -> throw ApiException.photoRefused()
            is LlmResult.Failed -> null
            is LlmResult.Ok -> try { validate(mapper.readTree(r.text)) } catch (e: Exception) {
                log.warn("analysis 검증 실패")
                null
            }
        }
    }

    private fun validate(n: JsonNode): PhotoAnalysis? {
        val subject = n.path("subject").asString("").replace(Regex("\\s+"), " ").trim().take(80).takeIf { it.isNotEmpty() } ?: return null
        val person = n.path("containsPerson").takeIf { it.isBoolean }?.asBoolean(false) ?: return null
        val type = n.path("subjectType").asString("").takeIf { it in SUBJECT_TYPES } ?: "other"
        val colors = n.path("dominantColors").values().mapNotNull { it.asString("").takeIf { c -> HEX.matches(c) }?.uppercase() }.take(4)
        val s = n.path("suggested")
        return PhotoAnalysis(
            subject, type, colors,
            Suggested(s.path("style").asString("").takeIf { it in FIXED_STYLES } ?: "cute_3d", s.path("mood").asString("").takeIf { it in FIXED_MOODS } ?: "bright"),
            containsPerson = person || type == "person",
        )
    }
}
