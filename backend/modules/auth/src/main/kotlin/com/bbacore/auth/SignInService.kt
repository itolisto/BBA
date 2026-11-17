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

        // Step 5, E3: claim one attempt of the address before anything is checked. Attempts sent at the same moment cannot all
        // be told "not locked" and get their password checked: only the claims the limit allows go on, the rest are refused
        // here (BR-AUTH-003). A locked address is refused before the person is looked up.
        val reservation = directory.reserveAttempt(throttleKey, now)
        if (!reservation.granted) throw locked(reservation.lockedUntil ?: now, now)

        // The claim is given back when the password is right, or when the request breaks before the password was judged. Once
        // the verdict is a failure the claim stays, whatever goes wrong afterwards (writing the audit event, say): that is the
        // failure count, and a broken write must not hand out free guesses.
        var releasable = true
        try {
            // Steps 6 and 7. An unknown email still costs one hash verification (E1, step 1).
            val identity = directory.findIdentity(normalisedEmail)
            val passwordMatches = passwords.matches(password, identity?.passwordHash ?: passwords.dummyHash)
            // Step 8.
            val memberships = identity?.let { directory.listMemberships(it.id) } ?: emptyList()

            val membership =
                when {
                    identity == null || !passwordMatches -> {
                        releasable = false
                        refuse(reservation, normalisedEmail, memberships, "WRONG_PASSWORD", now)
                    }
                    memberships.isEmpty() -> {
                        releasable = false
                        refuse(reservation, normalisedEmail, memberships, null, now)
                    }
                    tenantId != null ->
                        memberships.firstOrNull { it.tenantId == tenantId } ?: run {
                            releasable = false
                            refuse(reservation, normalisedEmail, memberships, "COMPANY_NOT_ALLOWED", now)
                        }
                    memberships.size == 1 -> memberships.single()
                    else -> {
                        // A1: the password was right; nothing else happens yet.
                        directory.releaseAttempt(throttleKey)
                        releasable = false
                        return SignInResult.TenantSelectionRequired(memberships.map { TenantView(it.tenantId, it.tenantName) })
                    }
                }

            // The password was right and the person may enter this company: not a failure, so the attempt goes back. It frees
            // its own slot and nothing else: a success cannot forget the failures that others left (BR-AUTH-003).
            directory.releaseAttempt(throttleKey)
            releasable = false

            // Step 9: one transaction, bound to the chosen company.
            val (sessionId, signedIn) =
                tenantTransaction.execute(membership.tenantId) {
                    val (sessionId, tokens) = sessions.start(membership.tenantId, membership.userId, now)
                    audit.write(AuditEvent(AuditActor.User(membership.userId), "auth.sign_in", SessionService.SESSION_ENTITY, sessionId))
                    // The user was active a moment ago; if that changed in between, nothing is kept.
                    val me =
                        sessions.describe(membership.userId, sessionId, now) ?: throw ApiException(AuthErrorCode.AUTH_INVALID_CREDENTIALS)
                    sessionId to SignInResult.SignedIn(tokens, me)
                }
            sessions.replace(previousAccessToken, sessionId) // A3
            return signedIn
        } catch (refusal: ApiException) {
            throw refusal
        } catch (failure: RuntimeException) {
            // Something broke before the password was judged (the database, say): it must not count against the address.
            if (releasable) directory.releaseAttempt(throttleKey)
            throw failure
        }
    }

    /**
     * E1 and E2: records the failure and refuses. The attempt claimed in step 5 stays counted. Every refusal has the same
     * answer (BR-AUTH-004), except that the one which reaches the limit says the address is now locked.
     */
    private fun refuse(
        reservation: Reservation,
        normalisedEmail: String,
        memberships: List<Membership>,
        reason: String?,
        now: Instant,
    ): Nothing {
        val lockedUntil = reservation.lockedUntil?.takeIf { reservation.attempts >= AuthPolicy.LOCK_AFTER_FAILURES && it.isAfter(now) }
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
