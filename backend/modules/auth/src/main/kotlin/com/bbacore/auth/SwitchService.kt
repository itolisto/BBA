package com.bbacore.auth

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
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

        val now = clock.instant()
        // Step 7: the new session, in the target company's own transaction. Its limits start as a sign-in's: the password was typed.
        val (sessionId, signedIn) =
            tenantTransaction.execute(target.tenantId) {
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
                sessionId to SignInResult.SignedIn(tokens, me)
            }
        // Step 8: the old session ends (REPLACED, as UC-AUTH-001 A3 writes it), in its own company's log.
        sessions.replaceSession(session.tenantId, session.userId, session.sessionId, sessionId)
        return signedIn
    }

    private fun notFound() =
        ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError("tenantId", FieldErrorCode.REFERENCE_NOT_FOUND)))
}
