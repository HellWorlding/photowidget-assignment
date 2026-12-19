package com.photowidget.server.web

import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.http.HttpStatus

/** 계약 1.1 의 오류. 컨트롤러·서비스가 던지면 [GlobalExceptionHandler] 가 한 곳에서 응답으로 바꾼다. */
class ApiException(
    val status: HttpStatus,
    val code: String,
    override val message: String,
    val detail: Map<String, Any>? = null,
) : RuntimeException(message) {
    companion object {
        fun invalid(message: String, field: String) =
            ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message, mapOf("field" to field))

        fun notFound(message: String) = ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", message)

        fun fileTooLarge() = ApiException(
            HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "사진은 10MB 까지 올릴 수 있어요.",
            mapOf("maxBytes" to MAX_PHOTO_BYTES),
        )

        fun unsupportedMedia() = ApiException(
            HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "JPG, PNG, HEIC 사진만 올릴 수 있어요.",
        )
    }
}

const val MAX_PHOTO_BYTES = 10 * 1024 * 1024

data class ErrorBody(val error: ErrorPayload)

@JsonInclude(JsonInclude.Include.NON_NULL)
data class ErrorPayload(val code: String, val message: String, val detail: Map<String, Any>? = null)
