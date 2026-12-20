package com.bbacore.payroll.prl

import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * BR-PER-008, BR-PRL-037 (slice 20d): a month does not close while a pay period of it that has labour files to pay is not `VALIDADO` or
 * has no closed ordinary run, `CERRADA` or `PAGADA` (`PRL_PERIODS_UNPAID`, BLOCKING; T-PRL P1: an approved run has no entry yet); a closed
 * run still unpaid, or an approved `ANTICIPO` not yet paid (T-PRL P2), is `PRL_RUNS_UNPAID` (WARNING). A month with no pay period holds nothing: BR-PRL-037's "for each frequency with active labour files" is read
 * over the periods that exist (a decision under the standing decision of 2026-12-11), or every month of a company that has not
 * started its payroll in the system would be held.
 *
 * Locks. With `lock` the close holds the month's period row `FOR NO KEY UPDATE`; a run's approval posts through `Postings`, which
 * holds that row shared, so an approval in flight is counted or waits. Nothing else is locked: the payroll periods are read in one
 * statement each.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PayrollPeriodChecks(
    private val jdbc: JdbcClient,
) : PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> {
        val tenant = TenantContext.require()
        val unpaid =
            jdbc
                .sql(
                    // A period counts when a frequency paid in it has an active labour file and the period is not `VALIDADO` or has no closed
                    // `ORDINARIA` run of that frequency: `QUINCENAL` in `Q1` and `Q2`, `MENSUAL` and `MENSUAL_ANTICIPO` (its settlement) in `MES`.
                    // A `Q1` with no `QUINCENAL` file active (only advanced files) is exempt, since an advance reads no novelty (BR-PRL-037).
                    "SELECT count(*) FROM payroll_period p WHERE p.tenant_id = :tenant AND p.period_month = :month " +
                        "AND EXISTS (SELECT 1 FROM unnest(CASE p.kind WHEN 'MES' THEN ARRAY['MENSUAL', 'MENSUAL_ANTICIPO'] " +
                        "ELSE ARRAY['QUINCENAL'] END) AS fr(frequency) WHERE EXISTS (SELECT 1 FROM payroll_employee f " +
                        "WHERE f.tenant_id = p.tenant_id AND f.frequency = fr.frequency AND f.status <> 'ALTA_RETIRADA' " +
                        "AND f.hire_date <= p.end_date AND (f.termination_date IS NULL OR f.termination_date >= p.start_date)) " +
                        "AND (p.novelty_status <> 'VALIDADO' OR NOT EXISTS (SELECT 1 FROM payroll_run r WHERE r.tenant_id = p.tenant_id " +
                        "AND r.period_id = p.id AND r.kind = 'ORDINARIA' AND r.frequency = fr.frequency " +
                        "AND (r.status IN ('CERRADA', 'PAGADA') OR EXISTS (SELECT 1 FROM payroll_lot t WHERE t.tenant_id = r.tenant_id " +
                        "AND t.run_id = r.id AND t.sequence = 0 AND t.status = 'PAGADO')))))",
                ).param("tenant", tenant)
                .param("month", period.startsOn)
                .query(Long::class.java)
                .single()
        val unpaidRuns =
            jdbc
                .sql(
                    "SELECT count(*) FROM payroll_run r WHERE r.tenant_id = :tenant " +
                        "AND ((r.status = 'CERRADA' AND r.net > 0) OR (r.status = 'APROBADA' AND (r.kind = 'ANTICIPO' " +
                        "OR EXISTS (SELECT 1 FROM payroll_lot t WHERE t.tenant_id = r.tenant_id AND t.run_id = r.id AND " +
                        "t.status = 'POR_PAGAR') " +
                        "OR EXISTS (SELECT 1 FROM payroll_held_case c WHERE c.tenant_id = r.tenant_id AND c.run_id = r.id " +
                        "AND c.removed_by IS NULL AND c.stage <> 'RESUELTA')))) " +
                        "AND r.period_end >= :start AND r.period_end <= :end",
                ).param("tenant", tenant)
                .param("start", period.startsOn)
                .param("end", period.endsOn)
                .query(Long::class.java)
                .single()
        return listOf(
            CloseCheck("PRL_PERIODS_UNPAID", CheckSeverity.BLOCKING, unpaid, "PAYROLL", PrlPermissions.READ),
            CloseCheck("PRL_RUNS_UNPAID", CheckSeverity.WARNING, unpaidRuns, "PAYROLL", PrlPermissions.READ),
        )
    }
}
