package com.bbacore.payroll.prl

import com.bbacore.payroll.api.HeldCasesToDecide
import com.bbacore.payroll.api.PayrollLotsToPay
import com.bbacore.payroll.api.PayrollPendingCount
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/** [PayrollLotsToPay] over `payroll_lot`'s tenant, run and status index, and the runs built before lots (their tenant and status index). */
@Component
internal class PayrollLotsToPayImpl(
    private val jdbc: JdbcClient,
) : PayrollLotsToPay {
    override fun count(userId: UUID): PayrollPendingCount =
        jdbc
            .sql(
                "SELECT count(*) FILTER (WHERE r.prepared_by IS DISTINCT FROM :me AND r.reviewed_by IS DISTINCT FROM :me " +
                    "AND r.approved_by IS DISTINCT FROM :me AND r.closed_by IS DISTINCT FROM :me " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_run_maker m WHERE m.tenant_id = r.tenant_id AND m.run_id = " +
                    "r.id AND m.user_id = :me) " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_held_case c WHERE c.tenant_id = r.tenant_id AND c.run_id = r.id " +
                    "AND (c.answered_by = :me OR c.released_by = :me))), count(*) FROM (" +
                    "SELECT r2.* FROM payroll_run r2 JOIN payroll_lot t ON t.tenant_id = r2.tenant_id AND t.run_id = r2.id " +
                    "WHERE r2.tenant_id = :tenant AND r2.status = 'APROBADA' AND t.status = 'POR_PAGAR' AND t.amount > 0 " +
                    "UNION ALL SELECT r3.* FROM payroll_run r3 WHERE r3.tenant_id = :tenant AND r3.net > 0 " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_lot t2 WHERE t2.tenant_id = r3.tenant_id AND t2.run_id = r3.id) " +
                    "AND (r3.status = 'CERRADA' OR (r3.status = 'APROBADA' AND r3.kind = 'ANTICIPO'))) r",
            ).param("tenant", TenantContext.require())
            .param("me", userId)
            .query { rs, _ -> PayrollPendingCount(rs.getLong(1), rs.getLong(2)) }
            .single()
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
                "SELECT count(*) FILTER (WHERE (c.stage = 'CONTABILIDAD' AND :answer AND c.sent_by IS DISTINCT FROM :me " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_run_maker m WHERE m.tenant_id = c.tenant_id AND m.run_id = " +
                    "c.run_id AND m.user_id = :me)) " +
                    "OR (c.stage = 'GERENCIA' AND :release AND c.marked_by <> :me AND c.answered_by IS DISTINCT FROM :me " +
                    "AND r.reviewed_by IS DISTINCT FROM :me " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_run_maker m WHERE m.tenant_id = c.tenant_id AND m.run_id = " +
                    "c.run_id AND m.user_id = :me))), " +
                    "count(*) FROM payroll_held_case c JOIN payroll_run r ON r.tenant_id = c.tenant_id AND r.id = c.run_id " +
                    "WHERE c.tenant_id = :tenant AND c.removed_by IS NULL AND c.stage IN ('CONTABILIDAD', 'GERENCIA')",
            ).param("tenant", TenantContext.require())
            .param("me", userId)
            .param("answer", mayAnswer)
            .param("release", mayRelease)
            .query { rs, _ -> PayrollPendingCount(rs.getLong(1), rs.getLong(2)) }
            .single()
}
