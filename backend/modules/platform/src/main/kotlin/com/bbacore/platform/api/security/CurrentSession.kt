package com.bbacore.platform.api.security

import com.bbacore.platform.web.SessionFilter
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import java.util.UUID

/**
 * The session of the current request, after the probe (UseCase-AUTH.md, "Every authenticated request",
 * checks 1 and 2). A controller method takes it as a parameter.
 *
 * [userId] is the user of the session's company, never the person. [permissions] are the effective codes at
 * the moment of this request.
 */
data class CurrentSession(
    val tenantId: UUID,
    val userId: UUID,
    val sessionId: UUID,
    val permissions: Set<String>,
)

/**
 * Turns the access cookie into a session, or null when there is none worth trusting. Declared here and
 * implemented by `auth`, which owns the tokens and the session tables.
 */
interface SessionAuthenticator {
    fun authenticate(accessToken: String): CurrentSession?
}

/** Names of the cookies the session lives in (ADR-0006). */
object SessionCookies {
    const val ACCESS = "bba_access"
    const val REFRESH = "bba_refresh"
    const val XSRF = "XSRF-TOKEN"
    const val XSRF_HEADER = "X-XSRF-TOKEN"
}

/**
 * The session of the HTTP request the current thread serves, for code a controller does not call with its [CurrentSession]
 * (first: treasury's void hold, which names a bank statement only to a holder of `bank.read`); null outside a request (a job, the
 * certification worker) or before the session filter ran. A decision on it treats null as no permission at all.
 */
object RequestSessions {
    fun current(): CurrentSession? =
        (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request?.let { SessionFilter.sessionOf(it) }
}
