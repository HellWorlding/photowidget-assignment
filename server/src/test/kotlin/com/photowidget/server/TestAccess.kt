package com.photowidget.server

import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get

const val TEST_ACCESS_CODE = "test-code"

/**
 * 모든 MockMvc 요청에 접근 코드 헤더를 기본으로 붙인다(기존 테스트가 새 인증 때문에 깨지지 않게).
 * 헤더 없는 요청을 보려는 테스트는 `test.auto-access-code=false` 로 끈다.
 */
@Configuration
@ConditionalOnProperty(name = ["test.auto-access-code"], havingValue = "true", matchIfMissing = true)
class TestAccessConfig {
    @Bean
    fun accessCodeHeader() = MockMvcBuilderCustomizer { b ->
        b.defaultRequest(get("/").header("X-Demo-Access-Code", TEST_ACCESS_CODE))
    }
}
