package com.photowidget.server.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

/** 실행 중 생기는 모든 파일(DB, 사진, 자산)의 뿌리 폴더. 설정값 `app.data-dir` 하나로 정한다. */
@Component
class AppProperties(
    @Value("\${app.data-dir}") val dataDir: String,
)

/**
 * 공급자 API 키 자리. 값은 환경변수에서만 읽고, 없으면 빈 문자열이다(이 조각은 키 없이 뜬다).
 * toString 을 막아 로그에 키가 찍히지 않게 한다.
 */
@Component
class ProviderKeys(
    @Value("\${ANTHROPIC_API_KEY:}") val anthropicApiKey: String,
    @Value("\${OPENAI_API_KEY:}") val openAiApiKey: String,
) {
    override fun toString(): String = "ProviderKeys(***)"
}
