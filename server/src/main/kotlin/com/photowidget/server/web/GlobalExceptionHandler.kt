package com.photowidget.server.web

import com.photowidget.server.security.denial
import org.slf4j.LoggerFactory
import org.springframework.security.access.AccessDeniedException
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import tools.jackson.databind.json.JsonMapper
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.multipart.MaxUploadSizeExceededException

/** 모든 4xx·5xx 를 계약 1.1 모양으로 바꾸는 유일한 곳. 로그에는 예외 클래스 이름만 남긴다(경로가 섞일 수 있다). */
@RestControllerAdvice
class GlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)
    private val json = JsonMapper.builder().build()

    @ExceptionHandler(ApiException::class)
    fun api(e: ApiException) = respond(e.status, e.code, e.message, e.detail)

    /** `@PreAuthorize` 거부. 안 잡으면 아래 Exception 처리기에서 500 이 된다. */
    @ExceptionHandler(AccessDeniedException::class)
    fun denied(e: AccessDeniedException) = api(denial())

    /** 보안 방화벽이 헤더 값(비ASCII 등)을 거부한 경우. 컨트롤러 안에서 헤더를 읽을 때 던져진다. 400. */
    @ExceptionHandler(org.springframework.security.web.firewall.RequestRejectedException::class)
    fun rejected(e: org.springframework.security.web.firewall.RequestRejectedException) =
        respond(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "요청을 확인해 주세요.")

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun tooLarge(e: MaxUploadSizeExceededException) = api(ApiException.fileTooLarge())

    /** 깨진 JSON·본문 없음·null·타입 오류. 필드를 짚을 수 없으니 detail 없이 400. */
    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(e: HttpMessageNotReadableException) = respond(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "요청을 확인해 주세요.")

    private fun framework(e: ErrorResponse): ResponseEntity<String> {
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
    fun internal(e: Exception): ResponseEntity<String> =
        if (e is ErrorResponse) framework(e) else unexpected(e.javaClass.name)

    private fun unexpected(type: String): ResponseEntity<String> {
        log.error("처리하지 못한 오류: {}", type)
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "서버에 문제가 생겼어요.")
    }

    /** 요청의 Accept 와 상관없이 JSON 문자열로 직접 쓴다(Accept 협상 실패로 오류가 오류를 낳지 않게). */
    private fun respond(status: HttpStatus, code: String, message: String, detail: Map<String, Any>? = null) =
        ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
            .body(json.writeValueAsString(ErrorBody(ErrorPayload(code, message, detail))))
}
