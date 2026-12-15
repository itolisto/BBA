package com.bbacore.audit.api

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * A filtered read of the audit log for the module that owns the entities (T-PRL P4, UC-PRL-066): `audit` stays the owner of the table
 * and of this read, the caller decides who may see its events (it checks its own permission, never `audit.read`) and can only reach the
 * entity types it names. Joins the caller's transaction, bound to its tenant. Cursor-paged and sorted by time, the event's id the last
 * key in the same direction, as UC-AUD-001.
 */
interface AuditEvents {
    /** The events [query] asks for. Throws `CURSOR_INVALID` for a cursor issued for another sort or other filters. */
    fun page(query: AuditEventQuery): AuditEventPage
}

/**
 * [entityTypes] is required (at least one): the entity types the caller reads. [dateFrom] and [dateTo] are days in `America/Guatemala`,
 * both included. An empty [actions] or [severities] filters nothing. [size] is the page's size, at most what the caller allows.
 */
data class AuditEventQuery(
    val entityTypes: Set<String>,
    val entityId: UUID?,
    val actions: Set<String>,
    val actorId: UUID?,
    val severities: Set<AuditSeverity>,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val descending: Boolean,
    val cursor: String?,
    val size: Int,
)

/**
 * One event as UC-AUD-001 shows it: no before or after, only [summary], the keys of the change that name the record (`code`, `number`,
 * `name`, `year`, `month`, `email`, `role`). [actorType] is `USER`, `SYSTEM` or `PLATFORM_STAFF`.
 */
data class AuditEventItem(
    val id: UUID,
    val occurredAt: Instant,
    val severity: AuditSeverity,
    val action: String,
    val entityType: String,
    val entityId: UUID?,
    val actorType: String,
    val actorId: UUID?,
    val actorName: String?,
    val summary: Map<String, Any?>,
)

data class AuditEventPage(
    val items: List<AuditEventItem>,
    val hasNext: Boolean,
    val nextCursor: String?,
)
