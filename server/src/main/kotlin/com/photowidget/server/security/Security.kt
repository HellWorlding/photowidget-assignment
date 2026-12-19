package com.photowidget.server.security

import com.photowidget.server.web.ApiException
import com.photowidget.server.web.ErrorBody
import com.photowidget.server.web.ErrorPayload
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.security.authentication.AuthenticationTrustResolverImpl
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.security.web.firewall.HttpStatusRequestRejectedHandler
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest

/** 권한 이름의 유일한 자리. 모든 접근 코드 보유자가 같은 권한(FREE_TIER)을 받는다. */
object Authorities {
    const val FREE_TIER = "FREE_TIER"

    /** `@PreAuthorize` 에 붙이는 식. */
    const val REQUIRES_FREE_TIER = "hasAuthority('$FREE_TIER')"
}

const val ACCESS_CODE_HEADER = "X-Demo-Access-Code"

/**
 * 헤더의 접근 코드가 설정값과 같으면 [Authorities.FREE_TIER] 를 가진 사전 인증 토큰을 넣는다(로그인 없음).
 * 틀리거나 없거나 설정값이 비어 있으면 아무것도 넣지 않는다(익명). 코드 값은 로그에 남기지 않는다.
 */
class AccessCodeFilter(configured: String) : OncePerRequestFilter() {
    private val expected: ByteArray? = configured.takeIf { it.isNotBlank() }?.let(::sha256)

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        // 방화벽은 헤더 값을 읽을 때 검사한다(비ASCII 등). 거부되면 코드가 없는 것으로 본다(익명 → 401).
        val given = try { request.getHeader(ACCESS_CODE_HEADER) } catch (_: org.springframework.security.web.firewall.RequestRejectedException) { null }
        // 둘 다 SHA-256 으로 길이를 맞춘 뒤 상수 시간으로 비교한다.
        if (expected != null && given != null && MessageDigest.isEqual(expected, sha256(given))) {
            val context = SecurityContextHolder.getContextHolderStrategy().createEmptyContext()
            context.authentication = PreAuthenticatedAuthenticationToken(
                "demo-access", null, listOf(SimpleGrantedAuthority(Authorities.FREE_TIER)),
            )
            SecurityContextHolder.getContextHolderStrategy().context = context
        }
        chain.doFilter(request, response)
    }

    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
}

/** 메서드 보안 거부([org.springframework.security.access.AccessDeniedException])를 계약 오류로. 익명이면 401, 아니면 403. */
fun denial(): ApiException {
    val auth = SecurityContextHolder.getContext().authentication
    return if (auth == null || AuthenticationTrustResolverImpl().isAnonymous(auth)) ApiException.unauthorized() else ApiException.forbidden()
}

private val errorJson = JsonMapper.builder().build()

private fun HttpServletResponse.writeError(e: ApiException) {
    status = e.status.value()
    contentType = MediaType.APPLICATION_JSON_VALUE
    characterEncoding = "UTF-8"
    writer.write(errorJson.writeValueAsString(ErrorBody(ErrorPayload(e.code, e.message, e.detail))))
}

@Configuration
@EnableMethodSecurity
class SecurityConfig(@org.springframework.beans.factory.annotation.Value("\${app.security.access-code:}") private val accessCode: String) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 경로 규칙으로는 막지 않는다(전부 permitAll). 막는 곳은 컨트롤러 메서드의 `@PreAuthorize` 다.
     * 무상태·CSRF 끔(쿠키 없는 API)·로그인 화면 없음.
     */
    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        if (accessCode.isBlank()) log.warn("접근 코드가 설정되지 않아 라운드·수정·설문 저장이 모두 거부된다.")
        return http
            .csrf { it.disable() }
            .formLogin { it.disable() }
            .httpBasic { it.disable() }
            .logout { it.disable() }
            .requestCache { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .exceptionHandling {
                it.authenticationEntryPoint(AuthenticationEntryPoint { _, res, _ -> res.writeError(ApiException.unauthorized()) })
                    .accessDeniedHandler(AccessDeniedHandler { _, res, _ -> res.writeError(ApiException.forbidden()) })
            }
            .addFilterBefore(AccessCodeFilter(accessCode), AnonymousAuthenticationFilter::class.java)
            .build()
    }

    /**
     * 보안 방화벽이 거부하는 주소(`..%2F` 처럼 정규화되지 않은 경로, `;`, `\` 등)는 기본이 400 이다.
     * 보안 도입 전에는 이런 주소가 경로 없음 404 였으므로, 응답을 바꾸지 않으려고 404 로 돌려준다(본문은 /error 가 JSON 으로).
     */
    @Bean
    fun requestRejectedHandler() = HttpStatusRequestRejectedHandler(404)

    /** 사용자가 없다. 이것이 있으면 Boot 가 임시 비밀번호의 기본 사용자를 만들지 않는다. */
    @Bean
    fun noUsers() = UserDetailsService { throw UsernameNotFoundException("no users") }
}
