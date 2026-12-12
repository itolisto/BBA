package com.bbacore.auth

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.email.EmailMessage
import com.bbacore.platform.api.email.OutgoingEmail
import com.bbacore.platform.api.email.WebLinks
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/** One user as the API returns it (UC-AUTH-005, UC-AUTH-006). */
internal data class UserResponse(
    val id: UUID,
    val name: String,
    val email: String,
    /** Null for a user without a profile, who has no permissions (BR-APR-006). */
    val profile: ProfileView?,
    val status: UserStatus,
    /** Set only while [status] is `PENDING`: when the last invitation's link stops working, possibly already past (BR-AUTH-007). */
    val invitationExpiresAt: Instant?,
    val acceptedAt: Instant?,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val version: Long,
) {
    companion object {
        fun of(user: UserRecord) =
            UserResponse(
                id = user.id,
                name = user.name,
                email = user.email,
                profile = user.profile,
                status = user.status,
                invitationExpiresAt = user.invitedAt?.plus(AuthPolicy.INVITATION_TTL)?.takeIf { user.status == UserStatus.PENDING },
                acceptedAt = user.acceptedAt,
                createdAt = user.createdAt,
                createdBy = user.createdBy,
                updatedAt = user.updatedAt,
                updatedBy = user.updatedBy,
                version = user.version,
            )
    }
}

/** One profile as the API returns it (UC-AUTH-014). */
internal data class ProfileResponse(
    val id: UUID,
    val code: String,
    val name: String,
    /** The codes the profile grants that the backend declares, sorted (UC-AUTH-004, A2). */
    val permissions: List<String>,
    /** Users of the profile that are not inactive (active or pending). */
    val userCount: Long,
    /** `SEEDED` (the system's, never changes) or `CUSTOM` (a company's copy, UC-AUTH-016). */
    val origin: String,
    /** The profile a custom one was copied from; null for a seeded one. */
    val basedOnId: UUID?,
    /** An inactive profile is assigned to nobody (BR-AUTH-012). */
    val active: Boolean,
    val version: Long,
)

internal data class InviteCommand(
    val name: String,
    val email: String,
    val profileId: UUID,
)

/** A merge patch of UC-AUTH-008: null means "leave it". */
internal data class UserPatch(
    val name: String?,
    val profileId: UUID?,
    val active: Boolean?,
)

/** UC-AUTH-005..009 and UC-AUTH-014. The step numbers in the comments are the use cases'. */
@Service
internal class UserService(
    private val users: UserStore,
    private val people: PersonDirectory,
    private val sessions: SessionStore,
    private val outgoing: OutgoingEmail,
    private val links: WebLinks,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: UserFilter,
    ): ListResponse<UserResponse> {
        val fetched = users.list(filter, request.sort, request.size, request.offset)
        val page = ListResponse.ofFetched(fetched.map(UserResponse::of), request.size)
        return page.copy(page = page.page.copy(total = users.count(filter)))
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): UserResponse = UserResponse.of(users.find(id) ?: throw notFound())

    @Transactional(readOnly = true)
    fun profiles(): ListResponse<ProfileResponse> =
        ListResponse.ofAll(
            users.profiles().map {
                ProfileResponse(it.id, it.code, it.name, it.permissions, it.userCount, it.origin, it.basedOnId, it.active, it.version)
            },
        )

    /** UC-AUTH-007. The answer is the same whether or not a person already had the email (A1, BR-AUTH-004). */
    @Transactional
    fun invite(
        command: InviteCommand,
        session: CurrentSession,
    ): UserResponse {
        val now = clock.instant()
        val email = normaliseEmail(command.email)
        if (users.emailInUse(email)) throw fieldError("email", FieldErrorCode.NOT_UNIQUE) // E1
        when (users.profileActiveShared(command.profileId)) { // E2
            null -> throw fieldError("profileId", FieldErrorCode.REFERENCE_NOT_FOUND)
            false -> throw ApiException(AuthErrorCode.AUTH_PROFILE_INACTIVE, mapOf("profileId" to command.profileId)) // E6, BR-AUTH-012
            true -> Unit
        }
        val (identityId, hasPassword) = people.ensureIdentity(email) // step 6
        val userId = UuidV7.generate(now)
        try {
            users.insert(userId, identityId, command.name, email, command.profileId, now, session.userId)
        } catch (race: DuplicateKeyException) {
            // The same email invited twice at the same moment: the second finds it in use (E1).
            throw fieldError("email", FieldErrorCode.NOT_UNIQUE)
        }
        sendInvitation(userId, identityId, hasPassword, command.name, email, now, session)
        audit.write(
            AuditEvent(
                AuditActor.User(session.userId),
                "user.invite",
                USER_ENTITY,
                userId,
                after = mapOf("name" to command.name, "email" to email, "profileId" to command.profileId),
            ),
        )
        return UserResponse.of(checkNotNull(users.find(userId)))
    }

    /** UC-AUTH-008. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        patch: UserPatch,
        session: CurrentSession,
    ): UserResponse {
        val now = clock.instant()
        // Step 6 first: every change of the company's users waits here for the one before it (BR-AUTH-009, E5).
        users.lockUserChanges()
        val user = users.findForUpdate(id) ?: throw notFound() // E2
        if (user.version != expectedVersion) throw versionConflict(user.version) // E1
        if (patch.profileId != null) {
            when (users.profileActiveShared(patch.profileId)) {
                null -> throw fieldError("profileId", FieldErrorCode.REFERENCE_NOT_FOUND)
                false -> throw ApiException(AuthErrorCode.AUTH_PROFILE_INACTIVE, mapOf("profileId" to patch.profileId)) // BR-AUTH-012
                true -> Unit
            }
        }
        // A user reactivated onto the profile it kept: that profile must still be active (BR-AUTH-012).
        val keptProfile = user.profile?.id
        if (patch.active == true &&
            !user.active &&
            patch.profileId == null &&
            keptProfile != null &&
            users.profileActiveShared(keptProfile) == false
        ) {
            throw ApiException(AuthErrorCode.AUTH_PROFILE_INACTIVE, mapOf("profileId" to keptProfile))
        }
        val profileChanged = patch.profileId != null && patch.profileId != user.profile?.id
        val deactivated = patch.active == false && user.active
        val activeChanged = patch.active != null && patch.active != user.active
        if (id == session.userId) { // E4
            if (profileChanged) throw ownUserChange("profileId")
            if (activeChanged) throw ownUserChange("active")
        }
        val name = patch.name ?: user.name
        val nameChanged = name != user.name
        if (!nameChanged && !profileChanged && !activeChanged) return UserResponse.of(user) // A3

        val active = patch.active ?: user.active
        val profileId = if (profileChanged) patch.profileId else user.profile?.id
        check(users.update(id, user.version, name, profileId, active, profileChanged, now, session.userId))
        if (!users.hasUserAdministrator()) throw ApiException(AuthErrorCode.AUTH_LAST_USER_ADMIN) // E5, rolls the change back
        if (deactivated) {
            // A1: the user's sessions here end now, and a pending invitation's link stops working.
            sessions.revokeAllOf(id, RevocationReason.DEACTIVATED, now)
            people.endInvitations(TenantContext.require(), id, now)
        }
        val before = mutableMapOf<String, Any?>()
        val after = mutableMapOf<String, Any?>()
        if (nameChanged) before["name"] = user.name.also { after["name"] = name }
        if (profileChanged) {
            // The profiles' names too, so the audit log can show what changed without looking the ids up.
            before["profileId"] = user.profile?.id
            before["profile"] = user.profile?.name
            after["profileId"] = profileId
            after["profile"] = users.profileName(checkNotNull(profileId))
        }
        if (activeChanged) before["active"] = user.active.also { after["active"] = active }
        audit.write(AuditEvent(AuditActor.User(session.userId), "user.update", USER_ENTITY, id, before = before, after = after))
        return UserResponse.of(checkNotNull(users.find(id)))
    }

    /** UC-AUTH-009. */
    @Transactional
    fun resendInvitation(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): UserResponse {
        val now = clock.instant()
        val user = users.findForUpdate(id) ?: throw notFound()
        if (user.version != expectedVersion) throw versionConflict(user.version)
        if (user.status != UserStatus.PENDING) {
            throw ApiException(AuthErrorCode.AUTH_USER_NOT_PENDING, mapOf("status" to user.status.name)) // E1
        }
        check(users.touchInvitation(id, user.version, now, session.userId))
        sendInvitation(id, user.identityId, people.hasPassword(user.identityId), user.name, user.email, now, session) // A1
        audit.write(AuditEvent(AuditActor.User(session.userId), "user.invitation_resend", USER_ENTITY, id))
        return UserResponse.of(checkNotNull(users.find(id)))
    }

    /** A new invitation link for the user, replacing the live one, and its email (BR-AUTH-007, ADR-0014). */
    private fun sendInvitation(
        userId: UUID,
        identityId: UUID,
        hasPassword: Boolean,
        name: String,
        email: String,
        now: Instant,
        session: CurrentSession,
    ) {
        val token = LinkToken.generate()
        val expiresAt = now.plus(AuthPolicy.INVITATION_TTL)
        people.issueLink(token, LinkKind.INVITE, identityId, TenantContext.require(), userId, now, expiresAt, maxPerHour = null)
        val inviter = users.find(session.userId)?.name ?: ""
        outgoing.queue(
            EmailMessage(
                recipient = email,
                // The text differs: create a password, or accept with the one the person has (UC-AUTH-007 A1).
                template = if (hasPassword) "auth/invitation-existing" else "auth/invitation-new",
                values =
                    mapOf(
                        "name" to name,
                        "company" to users.tenantName(),
                        "inviter" to inviter,
                        "link" to links.withToken(INVITATION_PATH, token.value),
                        "expires" to EMAIL_TIME.format(expiresAt),
                    ),
                tenantId = TenantContext.require(),
            ),
        )
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    private fun ownUserChange(field: String) = ApiException(AuthErrorCode.AUTH_OWN_USER_CHANGE, mapOf("field" to field))

    private fun fieldError(
        field: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, code.name)))

    internal companion object {
        const val USER_ENTITY = "app_user"
        const val INVITATION_PATH = "/invitacion"

        /** How a time reads in an email: Guatemala's clock, `DD/MM/YYYY HH:mm` (root CLAUDE.md, dates). */
        val EMAIL_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.of("America/Guatemala"))
    }
}
