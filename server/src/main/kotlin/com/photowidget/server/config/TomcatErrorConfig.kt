package com.photowidget.server.config

import org.apache.catalina.Host
import org.apache.catalina.connector.Request
import org.apache.catalina.connector.Response
import org.apache.catalina.valves.ErrorReportValve
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory
import org.springframework.boot.web.server.WebServerFactoryCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Tomcat 이 스프링에 닿기 전에 거부한 요청(잘못된 퍼센트 인코딩 등)의 오류 본문을 HTML 대신 계약 1.1 JSON 으로 쓴다.
 * 상태 코드는 Tomcat 이 정한 값을 그대로 둔다.
 */
class JsonErrorReportValve : ErrorReportValve() {
    override fun report(request: Request, response: Response, t: Throwable?) {
        val status = response.status
        if (status < 400 || response.isCommitted || response.contentWritten > 0) return
        val (code, message) = when {
            status == 404 -> "NOT_FOUND" to "찾을 수 없어요."
            status == 405 -> "METHOD_NOT_ALLOWED" to "지원하지 않는 요청이에요."
            status == 415 -> "UNSUPPORTED_MEDIA_TYPE" to "지원하지 않는 형식이에요."
            status >= 500 -> "INTERNAL_ERROR" to "서버에 문제가 생겼어요."
            else -> "INVALID_REQUEST" to "요청을 확인해 주세요."
        }
        val body = """{"error":{"code":"$code","message":"$message"}}""".toByteArray(Charsets.UTF_8)
        response.reset()
        response.status = status
        response.contentType = "application/json"
        response.characterEncoding = "UTF-8"
        response.setContentLength(body.size)
        response.outputStream.write(body)
    }
}

@Configuration
class TomcatErrorConfig {
    @Bean
    fun jsonErrorValve() = WebServerFactoryCustomizer<TomcatServletWebServerFactory> { factory ->
        factory.addContextCustomizers({ ctx ->
            (ctx.parent as? Host)?.let { (it as org.apache.catalina.core.StandardHost).errorReportValveClass = JsonErrorReportValve::class.java.name }
        })
    }
}
