package com.photowidget.server.config

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.cfg.CoercionAction
import tools.jackson.databind.cfg.CoercionInputShape
import tools.jackson.databind.type.LogicalType

@Configuration
class JsonConfig {
    /** 숫자·불리언을 문자열 필드에 몰래 변환해 받지 않는다. 타입이 틀린 JSON 은 400 이 된다. */
    @Bean
    fun strictTextual() = JsonMapperBuilderCustomizer { b ->
        b.withCoercionConfig(LogicalType.Textual) {
            it.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail)
        }
    }
}
