package com.bbacore.audit

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.Cursor
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.PermissionCatalog
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Registry: PERMISSIONS.md, "AUD". */
internal enum class AuditPermission(
    override val code: String,
) : PermissionCode {
    AUDIT_READ(AuditPermissions.AUDIT_READ),
    AUDIT_EXPORT(AuditPermissions.AUDIT_EXPORT),
}

internal object AuditPermissions {
    const val AUDIT_READ = "audit.read"
    const val AUDIT_EXPORT = "audit.export"
}

/** Registry: ERROR_CODES.md, "AUD". */
internal enum class AuditErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-AUD-004: more events match than one file holds; `params.max` is the bound. */
    AUD_EXPORT_TOO_LARGE(422),
    ;

    override val code: String get() = name
}

@Component
internal class AuditPermissionCatalog : PermissionCatalog {
    override val permissions = AuditPermission.entries
}

internal enum class ActorType { USER, SYSTEM, PLATFORM_STAFF }

internal data class ActorView(
    val type: ActorType,
    val id: UUID?,
    /** The user's name in this company; null for the system. */
    val name: String?,
)

/** One event of the log (UC-AUD-001); the detail (UC-AUD-002) adds what it changed and where it came from. */
internal data class AuditEventResponse(
    val id: UUID,
    val occurredAt: Instant,
    val severity: AuditSeverity,
    val action: String,
    val entityType: String,
    val entityId: UUID?,
    val actor: ActorView,
    /** The keys of the event's `after` (or `before`) that name the record: `code`, `number`, `name`, `year`, `month`, `email`. */
    val summary: Map<String, Any?>,
)

internal data class AuditEventDetailResponse(
    val id: UUID,
    val occurredAt: Instant,
    val severity: AuditSeverity,
    val action: String,
    val entityType: String,
    val entityId: UUID?,
    val actor: ActorView,
    val summary: Map<String, Any?>,
    val before: JsonNode?,
    val after: JsonNode?,
    val ip: String?,
    val userAgent: String?,
    val traceId: String?,
)

/** One event of UC-AUD-003's file: the list's fields with the detail's, and the actor's name. */
internal class ExportRow(
    val occurredAt: Instant,
    val severity: AuditSeverity,
    val actor: ActorView,
    val action: String,
    val entityType: String,
    val entityId: UUID?,
    val before: String?,
    val after: String?,
    val ip: String?,
    val userAgent: String?,
    val traceId: String?,
)

internal data class AuditPage(
    val items: List<AuditEventResponse>,
    val page: PageInfo,
)

/** The filters of UC-AUD-001, already checked by the controller. */
internal data class AuditFilter(
    val severities: Set<AuditSeverity>,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val actorId: UUID?,
    val actions: Set<String>,
    val entityType: String?,
    val entityId: UUID?,
    /** T-PRL P4 (`audit.api.AuditEvents`): the events of any of these entity types, a module's own; empty filters nothing. */
    val entityTypes: Set<String> = emptySet(),
) {
    /** What a cursor is bound to: the same filters, in a fixed spelling (API_CONVENTIONS.md, section 5). */
    fun scope(descending: Boolean): String =
        listOf(
            if (descending) "desc" else "asc",
            severities.map { it.name }.sorted().joinToString(","),
            dateFrom?.toString() ?: "",
            dateTo?.toString() ?: "",
            actorId?.toString() ?: "",
            actions.sorted().joinToString(","),
            entityType ?: "",
            entityId?.toString() ?: "",
            entityTypes.sorted().joinToString(","),
        ).joinToString("|", prefix = "audit-events|")
}

private class EventRow(
    val id: UUID,
    val occurredAt: Instant,
    val severity: AuditSeverity,
    val actorType: ActorType,
    val actorId: UUID?,
    val action: String,
    val entityType: String,
    val entityId: UUID?,
    val before: String?,
    val after: String?,
    val ip: String?,
    val userAgent: String?,
    val traceId: String?,
)

/** UC-AUD-001 and UC-AUD-002: the read side of the audit log. Nothing here writes, and reading the log is not logged. */
@Service
internal class AuditLogService(
    private val jdbc: JdbcClient,
    private val actors: ActorDirectory,
    private val json: JsonMapper,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(
        filter: AuditFilter,
        descending: Boolean,
        cursor: String?,
        size: Int,
    ): AuditPage {
        val scope = filter.scope(descending)
        val after = cursor?.let { Cursor.decode(it, scope, 2) }?.let { (at, id) -> parseInstant(at) to parseUuid(id) }
        val (conditions, params) = where(filter)
        params["limit"] = size + 1
        val direction = if (descending) "DESC" else "ASC"
        after?.let { (at, id) ->
            conditions += if (descending) "(e.occurred_at, e.id) < (:afterAt, :afterId)" else "(e.occurred_at, e.id) > (:afterAt, :afterId)"
            params["afterAt"] = at.toSqlTimestamp()
            params["afterId"] = id
        }
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM audit_event e WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY e.occurred_at $direction, e.id $direction LIMIT :limit",
                ).params(params)
                .query { row, _ -> mapRow(row) }
                .list()
        val page = rows.take(size)
        val names = names(page)
        val hasNext = rows.size > size
        val next = if (hasNext) page.last().let { Cursor.encode(scope, it.occurredAt.toString(), it.id.toString()) } else null
        return AuditPage(page.map { item(it, names) }, PageInfo(size, hasNext, next))
    }

    /**
     * UC-AUD-003: every event the [filter] matches in the order asked, read with [list]'s conditions, at most [max]; null when more
     * match (read as [max] + 1, so the cost is bounded). The caller's transaction holds the snapshot and writes the export's event.
     */
    fun matching(
        filter: AuditFilter,
        descending: Boolean,
        max: Int,
    ): List<ExportRow>? {
        val (conditions, params) = where(filter)
        params["limit"] = max + 1
        val direction = if (descending) "DESC" else "ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM audit_event e WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY e.occurred_at $direction, e.id $direction LIMIT :limit",
                ).params(params)
                .query { row, _ -> mapRow(row) }
                .list()
        if (rows.size > max) return null
        val names = names(rows)
        return rows.map {
            ExportRow(
                occurredAt = it.occurredAt,
                severity = it.severity,
                actor = ActorView(it.actorType, it.actorId, it.actorId?.let(names::get)),
                action = it.action,
                entityType = it.entityType,
                entityId = it.entityId,
                before = it.before,
                after = it.after,
                ip = it.ip,
                userAgent = it.userAgent,
                traceId = it.traceId,
            )
        }
    }

    /** The conditions of UC-AUD-001's filters, the tenant first, spelled so each filter's index serves it (see the use case). */
    private fun where(filter: AuditFilter): Pair<MutableList<String>, MutableMap<String, Any?>> {
        val conditions = mutableListOf("e.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.severities.isNotEmpty()) {
            // Spelled as the partial index's predicate when the filter leaves INFO out, so the planner can use it.
            if (AuditSeverity.INFO !in filter.severities) conditions += "e.severity <> 'INFO'"
            conditions += "e.severity IN (:severities)"
            params["severities"] = filter.severities.map { it.name }
        }
        filter.dateFrom?.let {
            conditions += "e.occurred_at >= :from"
            params["from"] = it.atStartOfDay(GUATEMALA).toInstant().toSqlTimestamp()
        }
        filter.dateTo?.let {
            conditions += "e.occurred_at < :to"
            params["to"] =
                it
                    .plusDays(1)
                    .atStartOfDay(GUATEMALA)
                    .toInstant()
                    .toSqlTimestamp()
        }
        filter.actorId?.let {
            conditions += "e.actor_id = :actor"
            params["actor"] = it
        }
        if (filter.actions.isNotEmpty()) {
            conditions += "e.action IN (:actions)"
            params["actions"] = filter.actions.toList()
        }
        filter.entityType?.let {
            conditions += "e.entity_type = :entityType"
            params["entityType"] = it
        }
        if (filter.entityTypes.isNotEmpty()) {
            conditions += "e.entity_type IN (:entityTypes)"
            params["entityTypes"] = filter.entityTypes.sorted()
        }
        filter.entityId?.let {
            conditions += "e.entity_id = :entityId"
            params["entityId"] = it
        }
        return conditions to params
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): AuditEventDetailResponse {
        val row =
            jdbc
                .sql("SELECT $COLUMNS FROM audit_event e WHERE e.tenant_id = :tenant AND e.id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { r, _ -> mapRow(r) }
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        val item = item(row, names(listOf(row)))
        return AuditEventDetailResponse(
            id = item.id,
            occurredAt = item.occurredAt,
            severity = item.severity,
            action = item.action,
            entityType = item.entityType,
            entityId = item.entityId,
            actor = item.actor,
            summary = item.summary,
            before = row.before?.let(json::readTree),
            after = row.after?.let(json::readTree),
            ip = row.ip,
            userAgent = row.userAgent,
            traceId = row.traceId,
        )
    }

    private fun names(rows: List<EventRow>): Map<UUID, String> =
        rows.filter { it.actorType == ActorType.USER }.mapNotNull { it.actorId }.toSet().let { ids ->
            if (ids.isEmpty()) emptyMap() else actors.namesOf(ids)
        }

    private fun item(
        row: EventRow,
        names: Map<UUID, String>,
    ) = AuditEventResponse(
        id = row.id,
        occurredAt = row.occurredAt,
        severity = row.severity,
        action = row.action,
        entityType = row.entityType,
        entityId = row.entityId,
        actor = ActorView(row.actorType, row.actorId, row.actorId?.let(names::get)),
        summary = summary(row.after ?: row.before),
    )

    /** UC-AUD-001: the named keys of the change, so the web can name the record without the whole change. */
    private fun summary(text: String?): Map<String, Any?> {
        val node = text?.let(json::readTree)?.takeIf { it.isObject } ?: return emptyMap()
        return SUMMARY_KEYS.filter { node.has(it) && !node.get(it).isObject && !node.get(it).isArray }.associateWith { key ->
            val value = node.get(key)
            when {
                value.isNull -> null
                value.isIntegralNumber -> value.longValue()
                value.isNumber -> value.decimalValue()
                value.isBoolean -> value.booleanValue()
                else -> value.asString()
            }
        }
    }

    private fun mapRow(row: java.sql.ResultSet) =
        EventRow(
            id = row.getObject("id", UUID::class.java),
            occurredAt = row.instant("occurred_at"),
            severity = AuditSeverity.valueOf(row.getString("severity")),
            actorType = ActorType.valueOf(row.getString("actor_type")),
            actorId = row.getObject("actor_id", UUID::class.java),
            action = row.getString("action"),
            entityType = row.getString("entity_type"),
            entityId = row.getObject("entity_id", UUID::class.java),
            before = row.getString("before"),
            after = row.getString("after"),
            ip = row.getString("ip"),
            userAgent = row.getString("user_agent"),
            traceId = row.getString("trace_id"),
        )

    private fun parseInstant(text: String): Instant = runCatching { Instant.parse(text) }.getOrElse { throw Cursor.invalid() }

    private fun parseUuid(text: String): UUID = runCatching { UUID.fromString(text) }.getOrElse { throw Cursor.invalid() }

    internal companion object {
        val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")
        val SUMMARY_KEYS = listOf("code", "number", "name", "year", "month", "email", "role")
        const val COLUMNS =
            "e.id, e.occurred_at, e.severity, e.actor_type, e.actor_id, e.action, e.entity_type, e.entity_id, " +
                "e.before::text AS before, e.after::text AS after, host(e.ip) AS ip, e.user_agent, e.trace_id"
    }
}
