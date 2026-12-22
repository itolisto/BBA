package com.bbacore.payroll.prl

import com.bbacore.payroll.api.HeldCasesToDecide
import com.bbacore.payroll.api.PayrollLotsToPay
import com.bbacore.payroll.api.PayrollPendingCount
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** [PayrollLotsToPay] over `payroll_lot`'s tenant, run and status index, and the runs built before lots (their tenant and status index). */
@Component
internal class PayrollLotsToPayImpl(
    private val jdbc: JdbcClient,
) : PayrollLotsToPay {
    override fun count(userId: UUID): PayrollPendingCount =
        jdbc
            .sql(
                "SELECT count(*) FILTER (WHERE $MINE), count(*), $OLDEST_OF_MINE FROM (" +
                    "SELECT r2.* FROM payroll_run r2 JOIN payroll_lot t ON t.tenant_id = r2.tenant_id AND t.run_id = r2.id " +
                    "WHERE r2.tenant_id = :tenant AND r2.status = 'APROBADA' AND t.status = 'POR_PAGAR' AND t.amount > 0 " +
                    "UNION ALL SELECT r3.* FROM payroll_run r3 WHERE r3.tenant_id = :tenant AND r3.net > 0 " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_lot t2 WHERE t2.tenant_id = r3.tenant_id AND t2.run_id = r3.id) " +
                    "AND (r3.status = 'CERRADA' OR (r3.status = 'APROBADA' AND r3.kind = 'ANTICIPO'))) r",
            ).param("tenant", TenantContext.require())
            .param("me", userId)
            .query { rs, _ -> PayrollPendingCount(rs.getLong(1), rs.getLong(2)).since(rs.getObject(3, LocalDate::class.java)) }
            .single()

    private companion object {
        /** The payer bar (BR-PRL-040): none of the run's people, nor a decider of one of its held cases. */
        const val MINE =
            "r.prepared_by IS DISTINCT FROM :me AND r.reviewed_by IS DISTINCT FROM :me " +
                "AND r.approved_by IS DISTINCT FROM :me AND r.closed_by IS DISTINCT FROM :me " +
                "AND NOT EXISTS (SELECT 1 FROM payroll_run_maker m WHERE m.tenant_id = r.tenant_id AND m.run_id = " +
                "r.id AND m.user_id = :me) " +
                "AND NOT EXISTS (SELECT 1 FROM payroll_held_case c WHERE c.tenant_id = r.tenant_id AND c.run_id = r.id " +
                "AND (c.answered_by = :me OR c.released_by = :me))"

        /** A lot waits since its run's approval (a run built before lots: its close, else its last change). */
        const val OLDEST_OF_MINE =
            "(min(coalesce(r.approved_at, r.closed_at, r.updated_at)) FILTER (WHERE $MINE) AT TIME ZONE 'America/Guatemala')::date"
    }
}

/** [HeldCasesToDecide] over `payroll_held_case_stage_idx (tenant_id, stage, marked_at DESC, id)`. */
@Component
internal class HeldCasesToDecideImpl(
    private val jdbc: JdbcClient,
) : HeldCasesToDecide {
    override fun count(
        userId: UUID,
        mayAnswer: Boolean,
        mayRelease: Boolean,
    ): PayrollPendingCount =
        jdbc
            .sql(
                "SELECT count(*) FILTER (WHERE mine), count(*), (min(since) FILTER (WHERE mine) AT TIME ZONE 'America/Guatemala')::date " +
                    "FROM (SELECT (CASE c.stage WHEN 'GERENCIA' THEN c.answered_at ELSE greatest(c.sent_at, c.asked_at) END) AS since, " +
                    "((c.stage = 'CONTABILIDAD' AND :answer AND c.sent_by IS DISTINCT FROM :me " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_run_maker m WHERE m.tenant_id = c.tenant_id AND m.run_id = " +
                    "c.run_id AND m.user_id = :me)) " +
                    "OR (c.stage = 'GERENCIA' AND :release AND c.marked_by <> :me AND c.answered_by IS DISTINCT FROM :me " +
                    "AND r.reviewed_by IS DISTINCT FROM :me " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_run_maker m WHERE m.tenant_id = c.tenant_id AND m.run_id = " +
                    "c.run_id AND m.user_id = :me))) AS mine " +
                    "FROM payroll_held_case c JOIN payroll_run r ON r.tenant_id = c.tenant_id AND r.id = c.run_id " +
                    "WHERE c.tenant_id = :tenant AND c.removed_by IS NULL AND c.stage IN ('CONTABILIDAD', 'GERENCIA')) x",
            ).param("tenant", TenantContext.require())
            .param("me", userId)
            .param("answer", mayAnswer)
            .param("release", mayRelease)
            .query { rs, _ -> PayrollPendingCount(rs.getLong(1), rs.getLong(2)).since(rs.getObject(3, LocalDate::class.java)) }
            .single()
}
