package com.bbacore.auth

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.SessionAuthenticator
import com.bbacore.platform.api.tenant.TenantTransaction
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** The pair of cookies a sign-in or a renewal hands out. */
internal data class IssuedTokens(
    val accessToken: String,
    val refreshToken: String,
    /** How long the refresh cookie is kept: until the idle limit of the token. */
    val refreshTtl: Duration,
)

/**
 * The life of a session after sign-in: the per-request probe, the current user, renewal and sign-out
 * (UC-AUTH-002, 003, 004; ADR-0006).
 */
@Service
internal class SessionService(
    private val tokens: TokenService,
    private val store: SessionStore,
    private val tenantTransaction: TenantTransaction,
    private val audit: AuditWriter,
    private val clock: Clock,
) : SessionAuthenticator {
    /**
     * Checks 1 and 2 of "Every authenticated request". The token only says who and where; whether the
     * session still holds, and what the user may do, is read from the database on every request, so a
     * sign-out, a deactivation or a permission change bites at once.
     */
    override fun authenticate(accessToken: String): CurrentSession? {
        val now = clock.instant()
        val claims = tokens.verifyAccess(accessToken, now) ?: return null
        return tenantTransaction.execute(claims.tenantId) {
            store.liveSession(claims.sessionId, claims.userId, now)?.let {
                CurrentSession(
                    tenantId = claims.tenantId,
                    userId = claims.userId,
                    sessionId = claims.sessionId,
                    permissions = store.effectivePermissions(claims.userId).toSet(),
                )
            }
        }
    }

    /** UC-AUTH-004. Runs in the request's own transaction, bound to the session's tenant. */
    @Transactional(readOnly = true)
    fun me(session: CurrentSession): MeResponse =
        describe(session.userId, session.sessionId, clock.instant())
            ?: throw ApiException(AccessErrorCode.AUTH_UNAUTHENTICATED)

    /** The `me` object of a user's live session, or null when the user or the session is no longer good. */
    fun describe(
        userId: UUID,
        sessionId: UUID,
        now: Instant,
    ): MeResponse? {
        val user = store.findActiveUser(userId) ?: return null
        val limits = store.liveSession(sessionId, userId, now) ?: return null
        return MeResponse(
            user = UserView(user.id, user.email, user.name),
            tenant = TenantView(user.tenantId, user.tenantName),
            profile = user.profile,
            permissions = store.effectivePermissions(userId),
            session = SessionView(limits.idleExpiresAt, limits.absoluteExpiresAt),
            companies = store.listCompanies(userId),
        )
    }

    /**
     * Starts a session for [userId] and writes its first refresh token. The caller holds the transaction,
     * bound to [tenantId].
     */
    fun start(
        tenantId: UUID,
        userId: UUID,
        now: Instant,
    ): Pair<UUID, IssuedTokens> {
        val sessionId = UuidV7.generate(now)
        val absoluteExpiresAt = now.plus(AuthPolicy.ABSOLUTE_LIMIT)
        store.createSession(sessionId, userId, now, absoluteExpiresAt)
        return sessionId to issue(AccessClaims(tenantId, userId, sessionId), now, absoluteExpiresAt)
    }

    /**
     * UC-AUTH-002. The presented token works once; the new one is good for the idle window, never past the
     * absolute limit. A token presented twice revokes the whole session.
     */
    fun renew(refreshToken: String?): IssuedTokens {
        val claims =
            refreshToken?.takeIf { it.isNotBlank() }?.let(tokens::verifyRefresh)
                ?: throw ApiException(AccessErrorCode.AUTH_UNAUTHENTICATED)
        val now = clock.instant()
        // The transaction commits before the refusal is thrown: a revocation and its audit event must stay.
        val renewed: IssuedTokens? =
            tenantTransaction.execute(claims.tenantId) {
                val row =
                    store.findRefreshToken(claims.tokenId)?.takeIf {
                        it.sessionId == claims.sessionId && MessageDigest.isEqual(it.tokenHash, sha256(refreshToken))
                    } ?: throw ApiException(AccessErrorCode.AUTH_UNAUTHENTICATED)
                when {
                    row.usedAt != null -> null.also { revokeForReuse(row.sessionId, now) }
                    row.revoked || !row.userActive -> null
                    !now.isBefore(row.idleExpiresAt) || !now.isBefore(row.absoluteExpiresAt) -> null
                    // Two requests with the same token at once: the one that loses the update is a reuse.
                    !store.markUsed(claims.tokenId, now) -> null.also { revokeForReuse(row.sessionId, now) }
                    else -> issue(AccessClaims(claims.tenantId, row.userId, row.sessionId), now, row.absoluteExpiresAt)
                }
            }
        return renewed ?: throw ApiException(AuthErrorCode.AUTH_SESSION_EXPIRED)
    }

    /**
     * UC-AUTH-003. Ends the session the access token names, if there is one to end. An expired token is
     * accepted: it may still end its own session and do nothing else.
     */
    fun signOut(accessToken: String?) {
        val now = clock.instant()
        val claims = accessToken?.takeIf { it.isNotBlank() }?.let { tokens.verifyAccess(it, now, allowExpired = true) } ?: return
        tenantTransaction.execute(claims.tenantId) {
            if (store.revoke(claims.sessionId, RevocationReason.SIGNED_OUT, now)) {
                audit.write(AuditEvent(AuditActor.User(claims.userId), "auth.sign_out", SESSION_ENTITY, claims.sessionId))
            }
        }
    }

    /** UC-AUTH-001, A3: the session the browser already had is revoked once the new one exists. */
    fun replace(
        previousAccessToken: String?,
        newSessionId: UUID,
    ) {
        val now = clock.instant()
        val previous =
            previousAccessToken?.takeIf { it.isNotBlank() }?.let { tokens.verifyAccess(it, now, allowExpired = true) } ?: return
        replaceSession(previous.tenantId, previous.userId, previous.sessionId, newSessionId)
    }

    /** The revocation of [replace], for a caller that already knows the session (UC-AUTH-020, step 8). */
    fun replaceSession(
        tenantId: UUID,
        userId: UUID,
        sessionId: UUID,
        newSessionId: UUID,
    ) {
        if (sessionId == newSessionId) return
        tenantTransaction.execute(tenantId) { replaced(userId, sessionId) }
    }

    /**
     * Revokes [sessionId] (reason `REPLACED`) and writes `auth.session_revoked`, in the transaction the caller holds, bound to the
     * session's company. False when the session was not live any more (revoked meanwhile): nothing was changed. The event holds the
     * reason and nothing of the session that replaces it, so the company left learns nothing of the one entered (BR-AUTH-014).
     */
    fun replaced(
        userId: UUID,
        sessionId: UUID,
    ): Boolean {
        if (!store.revoke(sessionId, RevocationReason.REPLACED, clock.instant())) return false
        audit.write(
            AuditEvent(
                AuditActor.User(userId),
                "auth.session_revoked",
                SESSION_ENTITY,
                sessionId,
                after = mapOf("reason" to RevocationReason.REPLACED.name),
            ),
        )
        return true
    }

    private fun revokeForReuse(
        sessionId: UUID,
        now: Instant,
    ) {
        if (store.revoke(sessionId, RevocationReason.REUSE_DETECTED, now)) {
            audit.write(
                AuditEvent(
                    AuditActor.System,
                    "auth.session_revoked",
                    SESSION_ENTITY,
                    sessionId,
                    after = mapOf("reason" to RevocationReason.REUSE_DETECTED.name),
                ),
            )
        }
    }

    private fun issue(
        claims: AccessClaims,
        now: Instant,
        absoluteExpiresAt: Instant,
    ): IssuedTokens {
        val idleExpiresAt = minOf(now.plus(AuthPolicy.IDLE_LIMIT), absoluteExpiresAt)
        val tokenId = UuidV7.generate(now)
        val refreshToken = tokens.issueRefresh(RefreshClaims(claims.tenantId, claims.sessionId, tokenId), now, idleExpiresAt)
        store.insertRefreshToken(tokenId, claims.sessionId, sha256(refreshToken), now, idleExpiresAt)
        return IssuedTokens(tokens.issueAccess(claims, now), refreshToken, Duration.between(now, idleExpiresAt))
    }

    companion object {
        const val SESSION_ENTITY = "auth_session"
    }
}
