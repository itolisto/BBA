package com.bbacore.audit

import com.bbacore.audit.api.AuditCounts
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

@Component
internal class JdbcAuditCounts(
    private val jdbc: JdbcClient,
) : AuditCounts {
    // MANDATORY: a count is part of its caller's snapshot (one board, one REPEATABLE READ transaction).
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    override fun critical(
        from: LocalDate,
        to: LocalDate,
    ): Long {
        require(!from.isAfter(to)) { "dates in order" }
        return jdbc
            .sql(CRITICAL_SQL)
            .param("tenant", TenantContext.require())
            .param("from", from.atStartOfDay(AuditLogService.GUATEMALA).toInstant().toSqlTimestamp())
            .param(
                "to",
                to
                    .plusDays(1)
                    .atStartOfDay(AuditLogService.GUATEMALA)
                    .toInstant()
                    .toSqlTimestamp(),
            ).query(Long::class.java)
            .single()
    }

    internal companion object {
        /**
         * `audit_event_tenant_notable_idx (tenant_id, occurred_at DESC, id DESC) WHERE severity <> 'INFO'`: the literal condition
         * repeats the index's predicate so the planner may use it; the critical events are a few among the notable ones.
         */
        const val CRITICAL_SQL =
            "SELECT count(*) FROM audit_event WHERE tenant_id = :tenant AND severity <> 'INFO' AND severity = 'CRITICAL' " +
                "AND occurred_at >= :from AND occurred_at < :to"
    }
}
