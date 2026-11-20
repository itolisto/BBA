package com.bbacore.audit

import com.bbacore.testsupport.TestTenants
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/** Audit events written as the owner, with the times and fields a test needs (the application only appends them). */
internal object AuditFixture {
    data class Event(
        val id: UUID = UUID.randomUUID(),
        val occurredAt: Instant = Instant.now(),
        val severity: String = "INFO",
        val actorId: UUID? = null,
        val action: String = "account.update",
        val entityType: String = "account",
        val entityId: UUID? = UUID.randomUUID(),
        val before: String? = null,
        val after: String? = null,
        val ip: String? = null,
        val userAgent: String? = null,
        val traceId: String? = null,
    )

    fun write(
        tenant: UUID,
        vararg events: Event,
    ): List<Event> {
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO audit_event (id, tenant_id, occurred_at, severity, actor_type, actor_id, action, entity_type, " +
                        "entity_id, before, after, ip, user_agent, trace_id) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), CAST(? AS inet), ?, ?)",
                ).use { statement ->
                    for (e in events) {
                        statement.setObject(1, e.id)
                        statement.setObject(2, tenant)
                        statement.setTimestamp(3, Timestamp.from(e.occurredAt))
                        statement.setString(4, e.severity)
                        statement.setString(5, if (e.actorId == null) "SYSTEM" else "USER")
                        statement.setObject(6, e.actorId)
                        statement.setString(7, e.action)
                        statement.setString(8, e.entityType)
                        statement.setObject(9, e.entityId)
                        statement.setString(10, e.before)
                        statement.setString(11, e.after)
                        statement.setString(12, e.ip)
                        statement.setString(13, e.userAgent)
                        statement.setString(14, e.traceId)
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
        }
        return events.toList()
    }
}
