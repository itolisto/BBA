package com.bbacore.platform.api.http

import org.springframework.http.ResponseCookie
import java.time.Duration

/**
 * How this deployment writes cookies (ADR-0006): always `SameSite=Lax`, and `Secure` everywhere except local
 * development over plain HTTP. One bean, so the session cookies of `auth` and the XSRF cookie agree.
 */
class CookiePolicy(
    private val secure: Boolean,
) {
    fun cookie(
        name: String,
        value: String,
        path: String,
        maxAge: Duration,
        httpOnly: Boolean,
    ): ResponseCookie =
        ResponseCookie
            .from(name, value)
            .path(path)
            .maxAge(maxAge)
            .httpOnly(httpOnly)
            .secure(secure)
            .sameSite("Lax")
            .build()

    /** Tells the browser to drop a cookie. The path must be the one it was set with. */
    fun expired(
        name: String,
        path: String,
        httpOnly: Boolean,
    ): ResponseCookie = cookie(name, "", path, Duration.ZERO, httpOnly)
}
