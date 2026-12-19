package com.bbacore.auth

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantTransaction
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.UUID

/**
 * UC-AUTH-020: a signed-in person moves the session to another company where they are an active user, typing the password again
 * (BR-AUTH-014, V338:Q12). The company comes only from the person's own memberships; every later request's tenant only from the
 * new token (ADR-0004). The step numbers in the comments are the use case's.
 */
@Service
internal class SwitchService(
    private val directory: IdentityDirectory,
    private val users: UserStore,
    private val credentials: CredentialService,
    private val sessions: SessionService,
    private val tenantTransaction: TenantTransaction,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    fun switchCompany(
        session: CurrentSession,
        tenantId: UUID,
        password: String,
    ): SignInResult.SignedIn {
        val identityId =
            tenantTransaction.execute(session.tenantId) { users.identityOf(session.userId) }
                ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        // Steps 4 and 5, E1: one answer for an unknown company, another person's, an inactive user, and the current company.
        // It comes before the password is checked, so it costs no attempt.
        val target =
            directory.listMemberships(identityId).firstOrNull { it.tenantId == tenantId && it.tenantId != session.tenantId }
                ?: throw notFound()
        credentials.confirmOwnPassword(session, identityId, password) // step 6, E1b

        return enter(session, target, clock.instant())
    }

    /**
     * Steps 7 and 8, one transaction across both companies (each step with its own tenant bound): the old session is replaced
     * only if it is still live (the UPDATE counts its rows), and only then does the new one exist. Two switches at the same moment
     * from one session cannot both succeed (the second waits for the row and finds it revoked), and a session revoked meanwhile
     * (sign-out, a deactivation) never leaves a new one behind: the whole transaction rolls back, E2. Apart from the password
     * check, which is the caller's, this is the whole switch, so a test can call it with a session already revoked.
     */
    internal fun enter(
        session: CurrentSession,
        target: Membership,
        now: java.time.Instant,
    ): SignInResult.SignedIn =
        tenantTransaction.executeAcross { steps ->
            if (!steps.within(session.tenantId) { sessions.replaced(session.userId, session.sessionId) }) {
                throw ApiException(AccessErrorCode.AUTH_UNAUTHENTICATED)
            }
            steps.within(target.tenantId) {
                val (sessionId, tokens) = sessions.start(target.tenantId, target.userId, now)
                audit.write(
                    AuditEvent(
                        AuditActor.User(target.userId),
                        "auth.sign_in",
                        SessionService.SESSION_ENTITY,
                        sessionId,
                        after = mapOf("method" to "SWITCH"),
                    ),
                )
                // The user was active a moment ago; if that changed in between, nothing is kept (A1).
                val me = sessions.describe(target.userId, sessionId, now) ?: throw notFound()
                SignInResult.SignedIn(tokens, me)
            }
        }

    private fun notFound() =
        ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError("tenantId", FieldErrorCode.REFERENCE_NOT_FOUND)))
}
