package com.bbacore.auth

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.PermissionRegistry
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * The permissions that are only granted together (BR-AUTH-012): a profile that holds the key also holds each code it needs. It
 * is the table of PERMISSIONS.md's "assumed grants" that the system enforces; the rest of the registry has no such dependency.
 */
internal object NeededPermissions {
    val needs: Map<String, List<String>> =
        mapOf(
            "receipt.create" to listOf("receipt.read", "sale.read"),
            "receipt.void" to listOf("receipt.read", "sale.read"),
            "purchase_order.approve_unlimited" to listOf("purchase_order.approve"),
        )

    /**
     * The first violation of the table that this change causes, as (code, needed code), or null. A code the change adds must find
     * its needs in [after]; a code the change removes must not be needed by a code [after] still holds.
     */
    fun violation(
        before: Set<String>,
        after: Set<String>,
    ): Pair<String, String>? {
        val added = after - before
        val removed = before - after
        for ((code, needed) in needs.toSortedMap()) {
            if (code !in after) continue
            val missing = needed.sorted().firstOrNull { it !in after } ?: continue
            if (code in added || missing in removed) return code to missing
        }
        return null
    }
}

/** UC-AUTH-016..019: a company's own profiles. The step numbers in the comments are the use cases'. */
@Service
internal class ProfileService(
    private val profiles: ProfileStore,
    private val users: UserStore,
    private val registry: PermissionRegistry,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private fun response(row: ProfileRow): ProfileResponse =
        ProfileResponse(
            row.id,
            row.code,
            row.name,
            profiles.declaredCodes(row.id),
            profiles.userCount(row.id),
            row.origin,
            row.basedOnId,
            row.active,
            row.version,
        )

    /** UC-AUTH-016: a copy of [copyOf] under its own code, holding the codes it holds that the backend declares. */
    @Transactional
    fun copy(
        copyOf: UUID,
        code: String,
        name: String,
        session: CurrentSession,
    ): ProfileResponse {
        val now = clock.instant()
        users.lockUserChanges() // the company's user and profile changes wait here for each other
        val source = profiles.findShared(copyOf) ?: throw fieldError("copyOf", FieldErrorCode.REFERENCE_NOT_FOUND) // E2
        if (profiles.codeTaken(code)) throw ApiException(AuthErrorCode.AUTH_PROFILE_CODE_TAKEN, mapOf("code" to code)) // E3
        // A code the backend does not declare is dropped: it would become effective the day a module declares it (BR-AUTH-012).
        val codes = profiles.storedCodes(source.id).filter { registry.isDeclared(it) }.toSet()
        requireHeld(codes, session) // E4, read again now that the locks are taken (BR-AUTH-013)
        val id = UuidV7.generate(now)
        try {
            profiles.insert(id, code, name, source.id, now, session.userId)
        } catch (race: DuplicateKeyException) {
            throw ApiException(AuthErrorCode.AUTH_PROFILE_CODE_TAKEN, mapOf("code" to code))
        }
        profiles.addCodes(id, codes, now, session.userId)
        audit.write(
            AuditEvent(
                AuditActor.User(session.userId),
                "profile.create",
                PROFILE_ENTITY,
                id,
                after = mapOf("code" to code, "name" to name, "basedOn" to source.code, "permissions" to codes.sorted()),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return response(checkNotNull(profiles.find(id)))
    }

    /** UC-AUTH-017: the custom profile's name and the whole set of its codes. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        name: String,
        wanted: Set<String>,
        session: CurrentSession,
    ): ProfileResponse {
        val now = clock.instant()
        users.lockUserChanges()
        val profile = profiles.findForUpdate(id) ?: throw notFound() // E2
        if (profile.seeded) throw ApiException(AuthErrorCode.AUTH_PROFILE_SEEDED) // E3
        if (profile.version != expectedVersion) throw versionConflict(profile.version) // E1
        wanted.sorted().firstOrNull { !registry.isDeclared(it) }?.let {
            throw ApiException(AuthErrorCode.AUTH_PERMISSION_UNKNOWN, mapOf("code" to it)) // E5
        }
        val stored = profiles.storedCodes(id)
        val added = wanted - stored
        val removed = stored - wanted
        requireHeld(added, session) // E4: only what is added; a code kept stays whoever the editor is (BR-AUTH-013)
        NeededPermissions.violation(stored, wanted)?.let { (code, needs) ->
            throw ApiException(AuthErrorCode.AUTH_PERMISSION_NEEDS, mapOf("code" to code, "needs" to needs)) // E6
        }
        val nameChanged = name != profile.name
        if (!nameChanged && added.isEmpty() && removed.isEmpty()) return response(profile) // A1: nothing changed
        check(profiles.update(id, profile.version, name, profile.active, now, session.userId))
        profiles.removeCodes(id, removed)
        profiles.addCodes(id, added, now, session.userId)
        if (added.isNotEmpty() || removed.isNotEmpty()) {
            profiles.raisePermissionVersion(id)
            if (!users.hasUserAdministrator()) throw ApiException(AuthErrorCode.AUTH_LAST_USER_ADMIN) // E7, rolls the change back
        }
        val before = mutableMapOf<String, Any?>()
        val after = mutableMapOf<String, Any?>()
        if (nameChanged) before["name"] = profile.name.also { after["name"] = name }
        if (added.isNotEmpty()) after["added"] = added.sorted()
        if (removed.isNotEmpty()) before["removed"] = removed.sorted()
        audit.write(
            AuditEvent(
                AuditActor.User(session.userId),
                "profile.update",
                PROFILE_ENTITY,
                id,
                before = before,
                after = after,
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return response(checkNotNull(profiles.find(id)))
    }

    /** UC-AUTH-018 and UC-AUTH-019. */
    @Transactional
    fun setActive(
        id: UUID,
        expectedVersion: Long,
        active: Boolean,
        session: CurrentSession,
    ): ProfileResponse {
        val now = clock.instant()
        users.lockUserChanges()
        val profile = profiles.findForUpdate(id) ?: throw notFound()
        if (profile.seeded) throw ApiException(AuthErrorCode.AUTH_PROFILE_SEEDED)
        if (profile.version != expectedVersion) throw versionConflict(profile.version)
        if (profile.active == active) return response(profile) // A1: already so
        if (!active) {
            val held = profiles.userCount(id)
            if (held > 0) throw ApiException(AuthErrorCode.AUTH_PROFILE_IN_USE, mapOf("userCount" to held)) // E4
        }
        check(profiles.update(id, profile.version, profile.name, active, now, session.userId))
        audit.write(
            AuditEvent(
                AuditActor.User(session.userId),
                if (active) "profile.reactivate" else "profile.deactivate",
                PROFILE_ENTITY,
                id,
                before = mapOf("active" to profile.active),
                after = mapOf("active" to active),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return response(checkNotNull(profiles.find(id)))
    }

    /** BR-AUTH-013: the codes the editor holds now, read again inside the transaction after the locks. */
    private fun requireHeld(
        codes: Set<String>,
        session: CurrentSession,
    ) {
        if (codes.isEmpty()) return
        val held = users.effectivePermissions(session.userId)
        codes.sorted().firstOrNull { it !in held }?.let {
            throw ApiException(AuthErrorCode.AUTH_PERMISSION_NOT_HELD, mapOf("code" to it))
        }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    private fun fieldError(
        field: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, code.name)))

    internal companion object {
        const val PROFILE_ENTITY = "profile"
    }
}
