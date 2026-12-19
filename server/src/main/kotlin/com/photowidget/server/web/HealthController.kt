package com.photowidget.server.web

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class HealthController {
    /** 계약 2.14. 인증·비용·정보 노출 없음. */
    @GetMapping("/api/health")
    fun health(): Map<String, Boolean> = mapOf("ok" to true)
}
