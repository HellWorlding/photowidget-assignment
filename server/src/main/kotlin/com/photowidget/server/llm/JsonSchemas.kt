package com.photowidget.server.llm

/** 구조화 출력 스키마를 짧게 쓰는 도구. 모든 object 에 additionalProperties=false, 모든 필드 required. 길이·개수 제약은 서버 코드가 다시 검증한다. */
object JsonSchemas {
    val string: Map<String, Any?> = mapOf("type" to "string")
    val boolean: Map<String, Any?> = mapOf("type" to "boolean")
    val integer: Map<String, Any?> = mapOf("type" to "integer")

    fun enum(vararg values: String): Map<String, Any?> = mapOf("type" to "string", "enum" to values.toList())

    fun array(items: Map<String, Any?>): Map<String, Any?> = mapOf("type" to "array", "items" to items)

    fun obj(vararg fields: Pair<String, Map<String, Any?>>): Map<String, Any?> = mapOf(
        "type" to "object",
        "properties" to linkedMapOf(*fields),
        "required" to fields.map { it.first },
        "additionalProperties" to false,
    )
}
