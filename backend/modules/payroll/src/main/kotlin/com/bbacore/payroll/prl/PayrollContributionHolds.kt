package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * BR-PRL-035: while a live payment of a month's IGSS or IRTRA covers a run's month, a run of that month whose lines hold the kind's
 * concepts is neither approved nor voided: the payment's amount rests on what the month's approved runs carry. The service answers
 * `PRL_RUN_CONTRIBUTIONS_PAID` first, in the run's transaction with its period locked; the database's `payroll_run_contribution_tg`
 * refuses the same for every writer.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PayrollContributionHolds(
    private val jdbc: JdbcClient,
) {
    /** T-PRL-RUN RUN-1: the same refusal for a lot's lines (a lot's payment, and the void of it, wait for the month's contribution payment). */
    fun refuseLot(lotId: UUID) {
        val held =
            jdbc
                .sql(
                    "SELECT c.number, c.kind FROM payroll_lot t " +
                        "JOIN payroll_run r ON r.tenant_id = t.tenant_id AND r.id = t.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_contribution_payment c ON c.tenant_id = r.tenant_id AND c.period_month = p.period_month " +
                        "AND c.status = 'PAGADO' " +
                        "WHERE t.tenant_id = :tenant AND t.id = :lot AND EXISTS (SELECT 1 FROM payroll_lot_lines(t.tenant_id, t.id) l " +
                        "WHERE (c.kind = 'IGSS' AND l.concept IN ('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP')) " +
                        "OR (c.kind = 'IRTRA' AND l.concept = 'IRTRA')) ORDER BY c.kind LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("lot", lotId)
                .query { rs, _ -> rs.getString("number") to rs.getString("kind") }
                .optional()
        if (held.isPresent) {
            throw ApiException(PrlErrorCode.PRL_RUN_CONTRIBUTIONS_PAID, mapOf("payment" to held.get().first, "kind" to held.get().second))
        }
    }

    fun refuse(runId: UUID) {
        val held =
            jdbc
                .sql(
                    "SELECT c.number, c.kind FROM payroll_run r " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_contribution_payment c ON c.tenant_id = r.tenant_id AND c.period_month = p.period_month " +
                        "AND c.status = 'PAGADO' " +
                        "WHERE r.tenant_id = :tenant AND r.id = :run AND EXISTS (SELECT 1 FROM payroll_run_line l " +
                        "WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND ((c.kind = 'IGSS' AND l.concept IN " +
                        "('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP')) OR (c.kind = 'IRTRA' AND l.concept = 'IRTRA'))) " +
                        "ORDER BY c.kind LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .query { rs, _ -> rs.getString("number") to rs.getString("kind") }
                .optional()
        if (held.isPresent) {
            throw ApiException(PrlErrorCode.PRL_RUN_CONTRIBUTIONS_PAID, mapOf("payment" to held.get().first, "kind" to held.get().second))
        }
    }
}
