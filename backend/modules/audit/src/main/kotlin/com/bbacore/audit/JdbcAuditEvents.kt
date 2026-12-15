package com.bbacore.audit

import com.bbacore.audit.api.AuditEventItem
import com.bbacore.audit.api.AuditEventPage
import com.bbacore.audit.api.AuditEventQuery
import com.bbacore.audit.api.AuditEvents
import org.springframework.stereotype.Component

/** [AuditEvents] over UC-AUD-001's read: the same conditions, ordering and cursor, with a set of entity types instead of one. */
@Component
internal class JdbcAuditEvents(
    private val log: AuditLogService,
) : AuditEvents {
    override fun page(query: AuditEventQuery): AuditEventPage {
        require(query.entityTypes.isNotEmpty()) { "a read of the log names the entity types it reaches" }
        val filter =
            AuditFilter(
                severities = query.severities,
                dateFrom = query.dateFrom,
                dateTo = query.dateTo,
                actorId = query.actorId,
                actions = query.actions,
                entityType = null,
                entityId = query.entityId,
                entityTypes = query.entityTypes,
            )
        val read = log.list(filter, query.descending, query.cursor, query.size)
        return AuditEventPage(
            items =
                read.items.map {
                    AuditEventItem(
                        id = it.id,
                        occurredAt = it.occurredAt,
                        severity = it.severity,
                        action = it.action,
                        entityType = it.entityType,
                        entityId = it.entityId,
                        actorType = it.actor.type.name,
                        actorId = it.actor.id,
                        actorName = it.actor.name,
                        summary = it.summary,
                    )
                },
            hasNext = read.page.hasNext,
            nextCursor = read.page.nextCursor,
        )
    }
}
