package com.photowidget.server.web

import jakarta.servlet.RequestDispatcher
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.webmvc.error.ErrorController
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.json.JsonMapper

/**
 * 컨트롤러 밖(서블릿 컨테이너)에서 sendError 로 들어온 오류와 `/error` 직접 호출을 계약 1.1 모양으로 돌려준다.
 * 상태 코드는 컨테이너가 알려 준 값을 유지한다.
 */
@RestController
class ErrorEndpoint : ErrorController {
    private val json = JsonMapper.builder().build()

    @RequestMapping("/error")
    fun error(request: HttpServletRequest): ResponseEntity<String> {
        val raw = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) as? Int
        val status = raw?.let { HttpStatus.resolve(it) }?.takeIf { it.isError }
        val (st, code, msg) = when (status) {
            null -> Triple(HttpStatus.NOT_FOUND, "NOT_FOUND", "찾을 수 없어요.")
            HttpStatus.NOT_FOUND -> Triple(status, "NOT_FOUND", "찾을 수 없어요.")
            HttpStatus.METHOD_NOT_ALLOWED -> Triple(status, "METHOD_NOT_ALLOWED", "지원하지 않는 요청이에요.")
            else -> if (status.is5xxServerError) {
                Triple(status, "INTERNAL_ERROR", "서버에 문제가 생겼어요.")
            } else {
                Triple(HttpStatus.BAD_REQUEST.takeIf { status != HttpStatus.UNSUPPORTED_MEDIA_TYPE } ?: status,
                    if (status == HttpStatus.UNSUPPORTED_MEDIA_TYPE) "UNSUPPORTED_MEDIA_TYPE" else "INVALID_REQUEST",
                    if (status == HttpStatus.UNSUPPORTED_MEDIA_TYPE) "지원하지 않는 형식이에요." else "요청을 확인해 주세요.")
            }
        }
        return ResponseEntity.status(st).contentType(MediaType.APPLICATION_JSON)
            .body(json.writeValueAsString(ErrorBody(ErrorPayload(code, msg))))
    }
}
