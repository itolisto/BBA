package com.bbacore.audit

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.RequestMetadata
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@Component
internal class JdbcAuditWriter(
    private val jdbc: JdbcClient,
    private val json: JsonMapper,
    private val clock: Clock,
) : AuditWriter {
    // MANDATORY: an audit event outside the transaction of its change would survive a rollback of the change.
    @Transactional(propagation = Propagation.MANDATORY)
    override fun write(event: AuditEvent) {
        val request = RequestMetadata.currentOrNull()
        val actorId = (event.actor as? AuditActor.User)?.id
        jdbc
            .sql(
                """
                INSERT INTO audit_event
                  (tenant_id, occurred_at, actor_type, actor_id, action, entity_type, entity_id,
                   before, after, trace_id, ip, user_agent, severity)
                VALUES
                  (:tenantId, :occurredAt, :actorType, CAST(:actorId AS uuid), :action, :entityType, CAST(:entityId AS uuid),
                   CAST(:before AS jsonb), CAST(:after AS jsonb), :traceId, CAST(:ip AS inet), :userAgent, :severity)
                """.trimIndent(),
            ).param("tenantId", TenantContext.require())
            .param("occurredAt", clock.instant().toSqlTimestamp())
            .param("actorType", if (actorId == null) "SYSTEM" else "USER")
            .param("actorId", actorId?.toString())
            .param("action", event.action)
            .param("entityType", event.entityType)
            .param("entityId", event.entityId?.toString())
            .param("before", event.before?.let(json::writeValueAsString))
            .param("after", event.after?.let(json::writeValueAsString))
            // A client header must never make a write fail: the columns are bounded, so the values are cut
            // to fit, and the address is stored only when it is one.
            .param("traceId", request?.traceId?.take(MAX_TRACE_ID))
            .param("ip", request?.clientAddress?.takeIf { addressFormat.matches(it) })
            .param("userAgent", request?.userAgent?.take(MAX_USER_AGENT))
            .param("severity", event.severity.name)
            .update()
    }

    private companion object {
        const val MAX_TRACE_ID = 64
        const val MAX_USER_AGENT = 512
        val addressFormat = Regex("^[0-9a-fA-F:.]{2,45}$")
    }
}
