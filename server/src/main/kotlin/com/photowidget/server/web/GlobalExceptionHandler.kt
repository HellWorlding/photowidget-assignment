package com.photowidget.server.web

import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.multipart.MaxUploadSizeExceededException

/** 모든 4xx·5xx 를 계약 1.1 모양으로 바꾸는 유일한 곳. 로그에는 예외 클래스 이름만 남긴다(경로가 섞일 수 있다). */
@RestControllerAdvice
class GlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(ApiException::class)
    fun api(e: ApiException) = respond(e.status, e.code, e.message, e.detail)

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun tooLarge(e: MaxUploadSizeExceededException) = api(ApiException.fileTooLarge())

    private fun framework(e: ErrorResponse): ResponseEntity<ErrorBody> {
        val status = HttpStatus.valueOf(e.statusCode.value())
        return when (status) {
            HttpStatus.NOT_FOUND -> respond(status, "NOT_FOUND", "찾을 수 없어요.")
            HttpStatus.METHOD_NOT_ALLOWED -> respond(status, "METHOD_NOT_ALLOWED", "지원하지 않는 요청이에요.")
            HttpStatus.UNSUPPORTED_MEDIA_TYPE ->
                respond(status, "UNSUPPORTED_MEDIA_TYPE", "지원하지 않는 형식이에요.")
            else -> if (status.is4xxClientError) {
                respond(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "요청을 확인해 주세요.")
            } else {
                unexpected(e.javaClass.name)
            }
        }
    }

    @ExceptionHandler(Exception::class)
    fun internal(e: Exception): ResponseEntity<ErrorBody> =
        if (e is ErrorResponse) framework(e) else unexpected(e.javaClass.name)

    private fun unexpected(type: String): ResponseEntity<ErrorBody> {
        log.error("처리하지 못한 오류: {}", type)
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "서버에 문제가 생겼어요.")
    }

    private fun respond(status: HttpStatus, code: String, message: String, detail: Map<String, Any>? = null) =
        ResponseEntity.status(status).body(ErrorBody(ErrorPayload(code, message, detail)))
}
