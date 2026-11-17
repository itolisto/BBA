package com.bbacore.auth

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.request.RequestMetadata
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.HexFormat
import java.util.UUID

internal sealed interface SignInResult {
    data class SignedIn(
        val tokens: IssuedTokens,
        val me: MeResponse,
    ) : SignInResult

    /** The person has several companies and named none (UC-AUTH-001, A1). */
    data class TenantSelectionRequired(
        val tenants: List<TenantView>,
    ) : SignInResult
}

/** UC-AUTH-001. The step numbers in the comments are the use case's. */
@Service
internal class SignInService(
    private val directory: IdentityDirectory,
    private val passwords: PasswordHasher,
    private val sessions: SessionService,
    private val tenantTransaction: TenantTransaction,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private val securityLog = LoggerFactory.getLogger("com.bbacore.security")

    fun signIn(
        email: String,
        password: String,
        tenantId: UUID?,
        previousAccessToken: String?,
    ): SignInResult {
        val now = clock.instant()
        val normalisedEmail = normaliseEmail(email) // step 4
        // The lock is per address (BR-AUTH-003). A request always has one; without it every caller would share one
        // bucket and five failures anywhere would lock everybody, so refuse to run rather than guess.
        val address = checkNotNull(RequestMetadata.currentOrNull()?.clientAddress) { "sign-in needs the address of the request" }
        val throttleKey = ThrottleKey.of(address)

        // Step 5 and E3: a locked address is refused before the person is looked up or the password checked.
        directory.lockedUntil(throttleKey, now)?.let { throw locked(it, now) }

        // Steps 6 and 7. An unknown email still costs one hash verification (E1, step 1).
        val identity = directory.findIdentity(normalisedEmail)
        val passwordMatches = passwords.matches(password, identity?.passwordHash ?: passwords.dummyHash)
        // Step 8.
        val memberships = identity?.let { directory.listMemberships(it.id) } ?: emptyList()

        val membership =
            when {
                identity == null || !passwordMatches -> refuse(throttleKey, normalisedEmail, memberships, "WRONG_PASSWORD", now)
                memberships.isEmpty() -> refuse(throttleKey, normalisedEmail, memberships, null, now)
                tenantId != null ->
                    memberships.firstOrNull { it.tenantId == tenantId }
                        ?: refuse(throttleKey, normalisedEmail, memberships, "COMPANY_NOT_ALLOWED", now)
                memberships.size == 1 -> memberships.single()
                // A1: the password was right; nothing else happens yet, and the failures of the address stay as they are.
                else -> return SignInResult.TenantSelectionRequired(memberships.map { TenantView(it.tenantId, it.tenantName) })
            }

        // Step 9: one transaction, bound to the chosen company.
        val (sessionId, signedIn) =
            tenantTransaction.execute(membership.tenantId) {
                val (sessionId, tokens) = sessions.start(membership.tenantId, membership.userId, now)
                audit.write(AuditEvent(AuditActor.User(membership.userId), "auth.sign_in", SessionService.SESSION_ENTITY, sessionId))
                // The user was active a moment ago; if that changed in between, nothing is kept.
                val me = sessions.describe(membership.userId, sessionId, now) ?: throw ApiException(AuthErrorCode.AUTH_INVALID_CREDENTIALS)
                sessionId to SignInResult.SignedIn(tokens, me)
            }
        sessions.replace(previousAccessToken, sessionId) // A3
        return signedIn
    }

    /**
     * E1 and E2: counts the failure against the address, records it, and refuses. Every refusal has the same
     * answer (BR-AUTH-004), except that the one which reaches the limit says the address is now locked.
     */
    private fun refuse(
        throttleKey: ByteArray,
        normalisedEmail: String,
        memberships: List<Membership>,
        reason: String?,
        now: Instant,
    ): Nothing {
        val state = directory.registerFailure(throttleKey, now)
        val lockedUntil = state.lockedUntil?.takeIf { it.isAfter(now) }
        // Another request locked the address between our check and this failure: E3, nothing to record.
        if (!state.counted && lockedUntil != null) throw locked(lockedUntil, now)
        val action = if (lockedUntil != null) "auth.sign_in_locked" else "auth.sign_in_failed"

        if (memberships.isEmpty()) {
            // No company to record it in (UseCase-AUTH.md, "Open points"): the security log, with a hash of the email.
            securityLog.warn(
                "{} emailHash={} address={}",
                action,
                HexFormat.of().formatHex(sha256(normalisedEmail)).take(EMAIL_HASH_LENGTH),
                RequestMetadata.currentOrNull()?.clientAddress,
            )
        }
        // One transaction per company: each event is written with its own tenant bound.
        memberships.forEach { membership ->
            tenantTransaction.execute(membership.tenantId) {
                audit.write(AuditEvent(AuditActor.System, action, "app_user", membership.userId, after = mapOf("reason" to reason)))
            }
        }
        throw if (lockedUntil != null) locked(lockedUntil, now) else ApiException(AuthErrorCode.AUTH_INVALID_CREDENTIALS)
    }

    private fun locked(
        until: Instant,
        now: Instant,
    ): ApiException {
        val seconds =
            Duration
                .between(now, until)
                .plusMillis(MILLIS_TO_ROUND_UP)
                .seconds
                .coerceAtLeast(1)
        return ApiException(
            AuthErrorCode.AUTH_ACCOUNT_LOCKED,
            params = mapOf("retryAfterSeconds" to seconds),
            headers = mapOf(HttpHeaders.RETRY_AFTER to seconds.toString()),
        )
    }

    private companion object {
        const val EMAIL_HASH_LENGTH = 16
        const val MILLIS_TO_ROUND_UP = 999L
    }
}
