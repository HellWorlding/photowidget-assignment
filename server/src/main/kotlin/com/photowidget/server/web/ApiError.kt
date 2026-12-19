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

        fun invalidState(message: String) = ApiException(HttpStatus.CONFLICT, "INVALID_STATE", message)

        fun quotaExceeded(kind: String) = ApiException(
            HttpStatus.CONFLICT, "QUOTA_EXCEEDED",
            if (kind == "round") "다시 뽑기 횟수를 모두 썼어요." else "수정 횟수를 모두 썼어요.",
            mapOf("kind" to kind),
        )

        fun jobInProgress(jobId: String) = ApiException(
            HttpStatus.CONFLICT, "JOB_IN_PROGRESS", "아직 만들고 있어요. 끝나면 다시 시도해 주세요.", mapOf("jobId" to jobId),
        )

        /** [field] 가 있으면 설문 저장의 거부(계약 2.3): 메시지·detail 이 다르다. 없으면 수정 경로의 기존 모양. */
        fun safetyRejected(reason: String, field: String) = ApiException(
            HttpStatus.UNPROCESSABLE_CONTENT, "SAFETY_REJECTED", "이 내용으로는 만들 수 없어요.",
            mapOf("reason" to reason, "field" to field),
        )

        fun safetyRejected(reason: String) = ApiException(
            HttpStatus.UNPROCESSABLE_CONTENT, "SAFETY_REJECTED", "이 요청으로는 만들 수 없어요. 횟수는 줄지 않았어요.",
            mapOf("reason" to reason),
        )

        /** 사진 분석 모델이 사진을 거부했다(계약 2.2). 사진은 저장하지 않는다. */
        fun photoRefused() = ApiException(
            HttpStatus.UNPROCESSABLE_CONTENT, "SAFETY_REJECTED", "이 사진으로는 만들 수 없어요. 다른 사진을 올려 주세요.",
            mapOf("reason" to "provider"),
        )

        fun unauthorized() = ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "접근 코드가 필요해요.")

        fun forbidden() = ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "이 기능을 쓸 권한이 없어요.")

        fun dailyLimitReached() = ApiException(
            HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT_REACHED", "오늘 만들 수 있는 양을 모두 썼어요. 내일 다시 시도해 주세요.",
        )

        fun fileTooLarge() = ApiException(
            HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "사진은 15MB 까지 올릴 수 있어요.",
            mapOf("maxBytes" to MAX_PHOTO_BYTES),
        )

        fun imageTooLarge() = ApiException(
            HttpStatus.UNPROCESSABLE_CONTENT, "IMAGE_TOO_LARGE", "사진의 가로·세로는 8000픽셀까지 올릴 수 있어요.",
            mapOf("maxPixels" to MAX_PHOTO_PIXELS),
        )

        /** 분류기·분석기 같은 외부 호출이 실패했을 때. 아무것도 저장하지 않았다는 뜻으로 쓴다. */
        fun upstreamFailed() = ApiException(
            HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED", "잠시 후 다시 시도해 주세요.",
        )

        fun personNotSupported() = ApiException(
            HttpStatus.UNPROCESSABLE_CONTENT, "PERSON_NOT_SUPPORTED",
            "사람이 찍힌 사진은 아직 캐릭터로 만들 수 없어요. 사물·식물·반려동물 사진을 올려 주세요.",
        )

        fun unsupportedMedia() = ApiException(
            HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "JPG, PNG, HEIC 사진만 올릴 수 있어요.",
        )
    }
}

const val MAX_PHOTO_BYTES = 15 * 1024 * 1024
const val MAX_PHOTO_PIXELS = 8000

data class ErrorBody(val error: ErrorPayload)

@JsonInclude(JsonInclude.Include.NON_NULL)
data class ErrorPayload(val code: String, val message: String, val detail: Map<String, Any>? = null)
