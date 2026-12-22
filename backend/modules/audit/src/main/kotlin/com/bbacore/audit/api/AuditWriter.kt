package com.bbacore.audit.api

import io.swagger.v3.oas.annotations.media.Schema
import java.util.UUID

/**
 * Writes the audit log (ADR-0010). Call it inside the transaction of the change it records: there is no
 * other way to call it, and if the insert fails the change fails with it.
 *
 * The tenant is the one bound to the transaction; the trace id, the network address and the user agent come
 * from the request being served. Never put a password, a token or a whole sensitive document in
 * [AuditEvent.before] or [AuditEvent.after]: they hold the changed fields only.
 */
interface AuditWriter {
    fun write(event: AuditEvent)
}

data class AuditEvent(
    val actor: AuditActor,
    /** `<resource>.<verb>`, for example `account.update`. Listed at the end of each use case file. */
    val action: String,
    /** The table of the entity, for example `account`. */
    val entityType: String,
    val entityId: UUID?,
    val before: Map<String, Any?>? = null,
    val after: Map<String, Any?>? = null,
    /** BR-AUD-002 names the events that are not INFO (ADR-0010, amended 2026-11-18). */
    val severity: AuditSeverity = AuditSeverity.INFO,
)

/** How much an event matters to whoever reads the log: the prototype's CRITICO is CRITICAL, its ALERTA is WARNING. */
enum class AuditSeverity { INFO, WARNING, CRITICAL }

/** Who did it. A user is always the user of the session's company, never the person (UseCase-AUTH.md). */
sealed interface AuditActor {
    data class User(
        val id: UUID,
    ) : AuditActor

    /** The system itself, for what no session did: a refused sign-in, a session revoked by a reused token. */
    data object System : AuditActor
}

/**
 * The names of the users who appear as actors in the log (UC-AUD-001). `audit` cannot depend on `auth`, which owns the users,
 * so it declares what it needs here and `auth` implements it (`backend/CLAUDE.md`, "Needing something from above"). Called in a
 * transaction bound to the company; it answers only that company's users.
 */
interface ActorDirectory {
    fun namesOf(userIds: Collection<UUID>): Map<UUID, String>

    /**
     * The company's users whose name contains [text], ignoring case and the Spanish accents, at most [limit], by name then id
     * (the register's search by recorder, BR-JRN-024).
     */
    fun idsNamed(
        text: String,
        limit: Int,
    ): Set<UUID>
}

/**
 * A person in a response, named (BR-AUD-005): the id and the name as the company's user directory holds it, so no screen has to look
 * a person up (a profile without `user.read` could not). [name] is null only when the user is no longer in the company.
 */
@Schema(description = "A person: the user's id and the name the company's user directory holds")
data class NamedPerson(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company")
    val name: String?,
)

/** [id] named from [names] (read with [ActorDirectory.namesOf]). */
fun namedPerson(
    id: UUID,
    names: Map<UUID, String>,
): NamedPerson = NamedPerson(id, names[id])

/** [id] named from [names], or null when there is no person. */
fun namedPersonOrNull(
    id: UUID?,
    names: Map<UUID, String>,
): NamedPerson? = id?.let { NamedPerson(it, names[it]) }
