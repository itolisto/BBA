package com.bbacore.platform.web

import com.bbacore.platform.api.http.CookiePolicy
import com.bbacore.platform.api.request.RequestMetadata
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.SessionAuthenticator
import com.bbacore.platform.api.security.SessionCookies
import com.bbacore.platform.api.tenant.TenantContext
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.beans.factory.ObjectProvider
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64
import java.util.HexFormat

/**
 * First filter of every request: gives it a trace id and records where it comes from
 * (API_CONVENTIONS.md, section 12). A W3C `traceparent` header is accepted; otherwise an id is generated.
 * Every response carries `X-Trace-Id`.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
internal class RequestMetadataFilter(
    private val addresses: ClientAddressResolver,
) : OncePerRequestFilter() {
    private val random = SecureRandom()
    private val traceparent = Regex("^[0-9a-f]{2}-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$")

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val traceId =
            request
                .getHeader("traceparent")
                ?.let { traceparent.matchEntire(it.trim()) }
                ?.groupValues
                ?.get(1)
                ?.takeIf { id -> id.any { it != '0' } }
                ?: HexFormat.of().formatHex(ByteArray(16).also(random::nextBytes))
        val metadata = RequestMetadata(traceId, addresses.resolve(request), request.getHeader(HttpHeaders.USER_AGENT))

        response.setHeader(TRACE_HEADER, traceId)
        MDC.put("traceId", traceId)
        try {
            RequestMetadata.runWith(metadata) { chain.doFilter(request, response) }
        } finally {
            MDC.remove("traceId")
        }
    }

    companion object {
        const val TRACE_HEADER = "X-Trace-Id"
    }
}

/**
 * Gives the browser its `XSRF-TOKEN` cookie when it has none, on any response, a `401` included
 * (UseCase-AUTH.md, "Every authenticated request"). The web echoes the value in `X-XSRF-TOKEN` on every
 * non-GET; [AccessInterceptor] compares the two.
 */
@Component
@Order(XsrfCookieFilter.ORDER)
internal class XsrfCookieFilter(
    private val cookies: CookiePolicy,
) : OncePerRequestFilter() {
    private val random = SecureRandom()

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        if (request.cookies?.none { it.name == SessionCookies.XSRF } != false) {
            val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
            // Readable by the web's JavaScript on purpose: that is what the double-submit check relies on.
            val cookie = cookies.cookie(SessionCookies.XSRF, token, "/", Duration.ofDays(1), httpOnly = false)
            response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString())
        }
        chain.doFilter(request, response)
    }

    companion object {
        const val ORDER = 0
    }
}

/**
 * Checks 1, 2 and 4 of "Every authenticated request": turns the access cookie into a session through `auth`
 * (signature, expiry and the session probe), and sets the session's tenant for the rest of the request, so
 * every transaction of the request is bound to it (ADR-0004).
 *
 * This filter never refuses a request: without a valid session the request simply has none, and
 * [AccessInterceptor] answers `401` when the endpoint needs one.
 */
@Component
@Order(XsrfCookieFilter.ORDER + 10)
internal class SessionFilter(
    private val authenticator: ObjectProvider<SessionAuthenticator>,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val token = request.cookies?.firstOrNull { it.name == SessionCookies.ACCESS }?.value
        val session = token?.takeIf { it.isNotBlank() }?.let { authenticator.ifAvailable?.authenticate(it) }
        if (session == null) {
            chain.doFilter(request, response)
            return
        }
        request.setAttribute(SESSION_ATTRIBUTE, session)
        TenantContext.runAs(session.tenantId) { chain.doFilter(request, response) }
    }

    companion object {
        val SESSION_ATTRIBUTE: String = CurrentSession::class.java.name

        fun sessionOf(request: HttpServletRequest): CurrentSession? = request.getAttribute(SESSION_ATTRIBUTE) as? CurrentSession
    }
}
