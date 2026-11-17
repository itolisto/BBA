package com.bbacore.platform.web

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * `bba.http.*`. The defaults are the closed ones: no origin may send a non-GET, cookies are `Secure`, and no
 * proxy is trusted. A deployment opens exactly what it needs.
 */
@ConfigurationProperties("bba.http")
internal data class HttpProperties(
    /** Origins of the web application. A non-GET from any other origin is refused (ADR-0006, CSRF). */
    val allowedOrigins: List<String> = emptyList(),
    val secureCookies: Boolean = true,
    /**
     * Addresses or CIDR blocks of the proxies in front of the API. `X-Forwarded-For` counts only when the
     * connection comes from one of them; from anyone else it is ignored (BR-AUTH-003).
     */
    val trustedProxies: List<String> = emptyList(),
    /** Paths served by handlers outside `com.bbacore` (the OpenAPI document in development and tests). */
    val openPaths: List<String> = emptyList(),
)
