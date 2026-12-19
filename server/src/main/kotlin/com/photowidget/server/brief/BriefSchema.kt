package com.photowidget.server.brief

import com.photowidget.server.llm.JsonSchemas
import com.photowidget.server.llm.JsonSchemas.array
import com.photowidget.server.llm.JsonSchemas.enum
import com.photowidget.server.llm.JsonSchemas.obj
import com.photowidget.server.llm.JsonSchemas.string
import com.photowidget.server.port.BASE_NEGATIVES
import com.photowidget.server.port.Palette
import com.photowidget.server.session.CUSTOM
import com.photowidget.server.session.Survey
import tools.jackson.databind.JsonNode

val PRESETS = listOf("cute_3d", "watercolor", "flat_minimal", "pixel")
val LINE_WEIGHTS = listOf("none", "thin", "bold")
private val HEX = Regex("^#[0-9A-Fa-f]{6}$")
const val FRAMING = "full body, centered, 10% margin"
private const val MAX_FIELD = 200

/** LLM 이 채우는 부분만. output·widgets·negative 는 코드가 채운다(LLM 이 금지 항목을 빼지 못하게). */
val BRIEF_SCHEMA: Map<String, Any?> = obj(
    "briefVersion" to JsonSchemas.integer,
    "character" to obj(
        "base" to string, "transformation" to string, "userIntent" to string, "pose" to string, "expression" to string,
    ),
    "style" to obj("preset" to enum(*PRESETS.toTypedArray(), CUSTOM), "lineWeight" to enum(*LINE_WEIGHTS.toTypedArray())),
    "palette" to obj("primary" to string, "accent" to string, "background" to string, "text" to string),
    "variations" to array(string),
)

/** 검증을 통과한 Brief. [json] 은 라운드에 저장할 원문(코드가 채운 부분 포함). */
class ValidBrief(val json: Map<String, Any?>, val palette: Palette, val prompts: List<String>)

private fun clean(s: String?): String? =
    s?.replace(Regex("\\s+"), " ")?.trim()?.take(MAX_FIELD)?.takeIf { it.isNotEmpty() }

private fun JsonNode.text(name: String): String? = path(name).takeIf { it.isString }?.asString("")

private fun styleWords(preset: String) = when (preset) {
    "cute_3d" -> "cute 3D"
    "flat_minimal" -> "flat minimal"
    "pixel" -> "pixel art"
    else -> preset
}

/** 스키마를 통과한 JSON 을 다시 검증하고 코드 템플릿(AI 설계 S3)으로 프롬프트 3개를 조립한다. 틀리면 null. */
fun validateBrief(root: JsonNode, survey: Survey): ValidBrief? {
    val ch = root.path("character")
    val base = clean(ch.text("base")) ?: return null
    val transformation = clean(ch.text("transformation")) ?: return null
    val pose = clean(ch.text("pose")) ?: return null
    val expression = clean(ch.text("expression")) ?: return null
    val intent = clean(ch.text("userIntent")) ?: ""

    val rawPreset = root.path("style").text("preset") ?: return null
    if (rawPreset != CUSTOM && rawPreset !in PRESETS) return null
    val lineWeight = root.path("style").text("lineWeight")?.takeIf { it in LINE_WEIGHTS } ?: return null
    // 사용자가 고른 스타일이 우선이다(고정 칩이면 그 값, [기타] 면 custom + 사용자 글).
    val preset = if (survey.style == CUSTOM) CUSTOM else survey.style

    val pal = root.path("palette")
    val colors = listOf("primary", "accent", "background", "text").map { n ->
        pal.text(n)?.takeIf { HEX.matches(it) }?.uppercase() ?: return null
    }
    val palette = Palette(colors[0], colors[1], colors[2], colors[3])

    val vNode = root.path("variations")
    if (!vNode.isArray || vNode.size() != 3) return null
    val variations = vNode.values().map { v -> clean(v.takeIf { it.isString }?.asString("")) ?: return null }

    val styleDesc = if (preset == CUSTOM) "in the style of ${survey.effectiveStyle}," else styleWords(preset)
    val mood = survey.effectiveMood
    val outline = when (lineWeight) { "none" -> "no outlines"; "thin" -> "thin outlines"; else -> "bold outlines" }
    val prompts = variations.map { v ->
        "A $styleDesc character illustration of $base, $transformation. Pose: $pose. Expression: $expression. " +
            "Mood: $mood. Color palette: ${palette.primary}, ${palette.accent}. $FRAMING. Variation: $v. $outline. " +
            "Transparent background. Sticker-like clean edges. No text. Avoid: ${BASE_NEGATIVES.joinToString(", ")}."
    }
    val json = linkedMapOf<String, Any?>(
        "briefVersion" to 1,
        "source" to "llm",
        "character" to linkedMapOf("base" to base, "transformation" to transformation, "userIntent" to intent, "pose" to pose, "expression" to expression),
        "style" to linkedMapOf("preset" to preset, "lineWeight" to lineWeight),
        "palette" to linkedMapOf("primary" to palette.primary, "accent" to palette.accent, "background" to palette.background, "text" to palette.text),
        "output" to linkedMapOf("background" to "transparent", "framing" to FRAMING),
        "widgets" to survey.widgets,
        "negative" to BASE_NEGATIVES,
        "variations" to variations,
        "survey" to linkedMapOf("style" to survey.style, "styleText" to survey.styleText, "mood" to survey.mood, "moodText" to survey.moodText),
    )
    return ValidBrief(json, palette, prompts)
}

val EDIT_SCHEMA: Map<String, Any?> = obj(
    "editInstruction" to string, "keep" to array(string), "isLayoutOnly" to JsonSchemas.boolean,
)

private val DEFAULT_KEEP = listOf("face", "proportions", "style", "colors", "transparent background")

/** 수정 지시 구조 → 편집 프롬프트(AI 설계 S4). 지시가 비었으면 null. */
fun validateEdit(root: JsonNode): com.photowidget.server.port.EditPlan? {
    val instruction = clean(root.text("editInstruction")) ?: return null
    val layoutOnly = root.path("isLayoutOnly").takeIf { it.isBoolean }?.asBoolean(false) ?: return null
    val keepNode = root.path("keep")
    if (!keepNode.isArray) return null
    val keep = keepNode.values().mapNotNull { k -> clean(k.takeIf { it.isString }?.asString("")) }.take(8).ifEmpty { DEFAULT_KEEP }
    return com.photowidget.server.port.EditPlan(
        "$instruction Keep everything else identical: ${keep.joinToString(", ")}. Avoid: ${BASE_NEGATIVES.joinToString(", ")}.", layoutOnly,
    )
}
