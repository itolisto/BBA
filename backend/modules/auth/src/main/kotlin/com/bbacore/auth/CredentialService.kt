package com.bbacore.auth

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.email.EmailMessage
import com.bbacore.platform.api.email.OutgoingEmail
import com.bbacore.platform.api.email.WebLinks
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.RequestMetadata
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** What the acceptance page must do next (UC-AUTH-010). */
internal enum class InvitationStatus { NEW_PASSWORD_REQUIRED, CURRENT_PASSWORD_REQUIRED, ACCEPTED }

internal data class InvitationResponse(
    val status: InvitationStatus,
    val email: String,
    val tenant: TenantView,
)

/**
 * The person's password: accepting an invitation (UC-AUTH-010), asking for a reset link and using it (UC-AUTH-011, 012), and
 * changing it while signed in (UC-AUTH-013). Only the person sets it, and only with a proof (BR-AUTH-006): the database
 * functions that set a hash also take the link or the hash just verified. A change that reaches several companies (the end of
 * every session, the event in each) is one transaction across them ([TenantTransaction.executeAcross]).
 */
@Service
internal class CredentialService(
    private val people: PersonDirectory,
    private val directory: IdentityDirectory,
    private val users: UserStore,
    private val sessions: SessionStore,
    private val passwords: PasswordHasher,
    private val tenantTransaction: TenantTransaction,
    private val outgoing: OutgoingEmail,
    private val links: WebLinks,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private val securityLog = LoggerFactory.getLogger("com.bbacore.security")

    /** UC-AUTH-010. At most one of [newPassword] and [currentPassword] (the controller refuses both). */
    fun acceptInvitation(
        token: String,
        newPassword: String?,
        currentPassword: String?,
    ): InvitationResponse {
        val now = clock.instant()
        val hash = LinkToken.hashOf(token)
        val link = people.findLink(hash, LinkKind.INVITE, now) ?: throw linkInvalid() // E1
        val tenantId = checkNotNull(link.tenantId)
        val userId = checkNotNull(link.userId)
        // E1: a withdrawn or already accepted invitation ends its link, so this is a second line.
        if (!tenantTransaction.execute(tenantId) { users.isPending(userId) }) throw linkInvalid()

        fun answer(status: InvitationStatus) = InvitationResponse(status, link.email, TenantView(tenantId, link.tenantName ?: ""))

        return if (!link.hasPassword) {
            // Step 4, and A2's reverse: a person with no password needs a new one.
            if (newPassword == null) return answer(InvitationStatus.NEW_PASSWORD_REQUIRED)
            val newHash = passwords.hash(newPassword) // step 8 (the length was checked by the controller)
            tenantTransaction.execute(tenantId) {
                when (people.useLink(hash, LinkKind.INVITE, now, newHash)) { // step 9
                    LinkUse.INVALID -> throw linkInvalid()
                    LinkUse.PASSWORD_EXISTS -> answer(InvitationStatus.CURRENT_PASSWORD_REQUIRED) // A2: nothing set or used
                    LinkUse.PASSWORD_REQUIRED -> answer(InvitationStatus.NEW_PASSWORD_REQUIRED)
                    LinkUse.USED -> accepted(userId).let { answer(InvitationStatus.ACCEPTED) }
                }
            }
        } else {
            // A1: a person with a password accepts with it; A2: a new password is never set over it.
            if (currentPassword == null) return answer(InvitationStatus.CURRENT_PASSWORD_REQUIRED)
            val current = people.passwordHashes(link.identityId).firstOrNull { it.current }?.hash
            verifyCurrent(currentPassword, current) {
                // Not in the inviting company's log: only a person who already had a password can fail here, so the event would tell
                // its administrator that the email was registered (BR-AUTH-004). The security log keeps the address only.
                securityLog.info("auth.password_check_failed invitation address={}", RequestMetadata.currentOrNull()?.clientAddress)
            }
            tenantTransaction.execute(tenantId) {
                when (people.useLink(hash, LinkKind.INVITE, now, null)) {
                    LinkUse.USED -> accepted(userId).let { answer(InvitationStatus.ACCEPTED) }
                    LinkUse.PASSWORD_REQUIRED -> answer(InvitationStatus.NEW_PASSWORD_REQUIRED)
                    LinkUse.INVALID, LinkUse.PASSWORD_EXISTS -> throw linkInvalid()
                }
            }
        }
    }

    /** `user.accept`, in the company's transaction; the database accepted the user with the link (auth_link_use). */
    private fun accepted(userId: UUID) {
        audit.write(
            AuditEvent(AuditActor.User(userId), "user.accept", UserService.USER_ENTITY, userId, after = mapOf("status" to "ACTIVE")),
        )
    }

    /** UC-AUTH-011. The same answer in every case (BR-AUTH-004); only the address's limit can refuse (BR-AUTH-008). */
    fun requestReset(email: String) {
        val now = clock.instant()
        val address = checkNotNull(RequestMetadata.currentOrNull()?.clientAddress) { "a reset request needs the address of the request" }
        val reservation = directory.reserveAttempt(ThrottleKey.of(AuthPolicy.RESET_REQUESTS, address), now, AuthPolicy.RESET_REQUESTS)
        if (!reservation.granted) throw rateLimited(reservation.lockedUntil ?: now, now) // E1; every request counts

        val normalisedEmail = normaliseEmail(email)
        val identity = directory.findIdentity(normalisedEmail)
        val memberships = identity?.takeIf { it.passwordHash != null }?.let { directory.listMemberships(it.id) } ?: emptyList()
        if (identity == null || memberships.isEmpty()) {
            // A1: nobody to send to. The email is not logged, as for sign-in (UseCase-AUTH.md, "Open points").
            securityLog.info("auth.password_reset_requested nobody address={}", address)
            return
        }
        val token = LinkToken.generate()
        tenantTransaction.executeAcross { steps ->
            val issued =
                people.issueLink(
                    token,
                    LinkKind.RESET,
                    identity.id,
                    null,
                    null,
                    now,
                    now.plus(AuthPolicy.RESET_TTL),
                    AuthPolicy.RESETS_PER_PERSON_PER_HOUR,
                )
            if (!issued) return@executeAcross // A2: over the person's limit, nothing is sent
            outgoing.queue(
                EmailMessage(
                    recipient = normalisedEmail,
                    template = "auth/password-reset",
                    values =
                        mapOf(
                            "link" to links.withToken(RESET_PATH, token.value),
                            "minutes" to AuthPolicy.RESET_TTL.toMinutes().toString(),
                        ),
                ),
            )
            memberships.forEach { membership ->
                steps.within(membership.tenantId) {
                    audit.write(AuditEvent(AuditActor.System, "auth.password_reset_requested", UserService.USER_ENTITY, membership.userId))
                }
            }
        }
    }

    /** UC-AUTH-012. */
    fun confirmReset(
        token: String,
        newPassword: String,
    ) {
        val now = clock.instant()
        val hash = LinkToken.hashOf(token)
        val link = people.findLink(hash, LinkKind.RESET, now) ?: throw linkInvalid() // E1
        refuseReused(newPassword, link.identityId) // E2
        val newHash = passwords.hash(newPassword)
        val personUsers = people.personUsers(link.identityId)
        tenantTransaction.executeAcross { steps ->
            // Step 7: the link (once), the password, the other reset links, then every session in every company.
            if (people.useLink(hash, LinkKind.RESET, now, newHash) != LinkUse.USED) throw linkInvalid()
            endSessions(steps, personUsers, RevocationReason.PASSWORD_RESET, "auth.password_reset", now, keep = null)
        }
        if (personUsers.isEmpty()) securityLog.info("auth.password_reset without a company") // A1
    }

    /** UC-AUTH-013. */
    fun changePassword(
        session: CurrentSession,
        currentPassword: String,
        newPassword: String,
    ) {
        val now = clock.instant()
        val identityId =
            tenantTransaction.execute(session.tenantId) { users.identityOf(session.userId) }
                ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val current = people.passwordHashes(identityId).firstOrNull { it.current }?.hash
        verifyCurrent(currentPassword, current) { reason ->
            tenantTransaction.execute(session.tenantId) { checkFailed(AuditActor.User(session.userId), session.userId, reason) }
        } // E2
        refuseReused(newPassword, identityId) // E3
        val newHash = passwords.hash(newPassword)
        val personUsers = people.personUsers(identityId)
        tenantTransaction.executeAcross { steps ->
            // Step 5: only if the password is still the one verified (E4: a reset in between wins).
            if (!people.changePassword(
                    identityId,
                    checkNotNull(current),
                    newHash,
                    now,
                )
            ) {
                throw ApiException(AuthErrorCode.AUTH_PASSWORD_INCORRECT)
            }
            endSessions(steps, personUsers, RevocationReason.PASSWORD_CHANGED, "auth.password_change", now, keep = session.sessionId)
        }
    }

    /**
     * UC-AUTH-020, step 6: the session's person types the password again to switch company. The same check as a password change
     * (BR-AUTH-008); a wrong one is recorded in the company the session is in, like UC-AUTH-013's.
     */
    fun confirmOwnPassword(
        session: CurrentSession,
        identityId: UUID,
        password: String,
    ) {
        val current = people.passwordHashes(identityId).firstOrNull { it.current }?.hash
        verifyCurrent(password, current) { reason ->
            tenantTransaction.execute(session.tenantId) { checkFailed(AuditActor.User(session.userId), session.userId, reason, "SWITCH") }
        }
    }

    /**
     * Checks a password typed outside sign-in, under the address's own limit (BR-AUTH-008): an attempt is claimed first; a
     * right password gives it back; a wrong one stays counted, is recorded through [recordFailure], and answers
     * `AUTH_PASSWORD_INCORRECT`, or `RATE_LIMITED` when it was the one that reached the limit.
     */
    private fun verifyCurrent(
        password: String,
        currentHash: String?,
        recordFailure: (String) -> Unit,
    ) {
        val now = clock.instant()
        val address = checkNotNull(RequestMetadata.currentOrNull()?.clientAddress) { "a password check needs the address of the request" }
        val key = ThrottleKey.of(AuthPolicy.PASSWORD_CHECKS, address)
        val reservation = directory.reserveAttempt(key, now, AuthPolicy.PASSWORD_CHECKS)
        if (!reservation.granted) throw rateLimited(reservation.lockedUntil ?: now, now)
        val matches =
            try {
                passwords.matches(password, currentHash ?: passwords.dummyHash) && currentHash != null
            } catch (failure: RuntimeException) {
                directory.releaseAttempt(key, AuthPolicy.PASSWORD_CHECKS) // not the caller's fault
                throw failure
            }
        if (matches) {
            directory.releaseAttempt(key, AuthPolicy.PASSWORD_CHECKS)
            return
        }
        recordFailure(if (currentHash == null) "NO_PASSWORD" else "WRONG_PASSWORD")
        val lockedUntil = reservation.lockedUntil
        if (reservation.attempts >= AuthPolicy.PASSWORD_CHECKS.attempts && lockedUntil != null && lockedUntil.isAfter(now)) {
            throw rateLimited(lockedUntil, now)
        }
        throw ApiException(AuthErrorCode.AUTH_PASSWORD_INCORRECT)
    }

    private fun checkFailed(
        actor: AuditActor,
        userId: UUID,
        reason: String,
        kind: String = if (actor is AuditActor.System) "INVITATION" else "CHANGE",
    ) {
        audit.write(
            AuditEvent(
                actor,
                "auth.password_check_failed",
                UserService.USER_ENTITY,
                userId,
                after =
                    mapOf(
                        "reason" to kind,
                        "detail" to reason,
                    ),
            ),
        )
    }

    /** BR-AUTH-002: the new password differs from each of the last 5, the current one included. */
    private fun refuseReused(
        newPassword: String,
        identityId: UUID,
    ) {
        if (people.passwordHashes(identityId).any { passwords.matches(newPassword, it.hash) }) {
            throw ApiException(AuthErrorCode.AUTH_PASSWORD_REUSED, mapOf("history" to AuthPolicy.PASSWORD_HISTORY))
        }
    }

    /** In each company of the person, within the one transaction: revoke the sessions of its user (but [keep]) and write [action]. */
    private fun endSessions(
        steps: com.bbacore.platform.api.tenant.TenantSteps,
        personUsers: List<PersonUser>,
        reason: RevocationReason,
        action: String,
        now: Instant,
        keep: UUID?,
    ) {
        personUsers.forEach { user ->
            steps.within(user.tenantId) {
                val ended = sessions.revokeAllOf(user.userId, reason, now, keep)
                // Only a company whose invitation the person accepted (and who is still active there) hears of the person's
                // password: an event in a company where the user is still "Pendiente" would tell its administrator that the email
                // was already registered (BR-AUTH-004, UC-AUTH-007 A1). The sessions end everywhere regardless.
                if (!user.active) return@within
                audit.write(
                    AuditEvent(
                        AuditActor.User(user.userId),
                        action,
                        UserService.USER_ENTITY,
                        user.userId,
                        after =
                            mapOf(
                                "sessionsEnded" to ended,
                            ),
                    ),
                )
            }
        }
    }

    private fun linkInvalid() = ApiException(AuthErrorCode.AUTH_LINK_INVALID)

    private fun rateLimited(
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
            GenericErrorCode.RATE_LIMITED,
            params = mapOf("retryAfterSeconds" to seconds),
            headers = mapOf(HttpHeaders.RETRY_AFTER to seconds.toString()),
        )
    }

    private companion object {
        const val RESET_PATH = "/restablecer"
        const val MILLIS_TO_ROUND_UP = 999L
    }
}
