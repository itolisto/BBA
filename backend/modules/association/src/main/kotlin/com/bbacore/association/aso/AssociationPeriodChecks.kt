package com.bbacore.association.aso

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
 * BR-PER-008, BR-ASO-029 (T-ASOC S6): a month does not close while a live movement of the association dated in it is not posted to the
 * ledger (`ASO_MOVEMENTS_UNPOSTED`, BLOCKING, holder `ASSOCIATION_MOVEMENT`, read code `association_entry.read`): a savings record, a
 * manual payment, an applied lot, each counted once. **A lot's own payments (`LOTE`) are never counted singly** (the lot is the
 * movement, dated by its applied return), and a movement with nothing to post (a lot of zero, a record whose parts are all zero) is not
 * counted: the ledger refuses a zero entry. Only a company that is an association answers the check (BR-ASO-001): ASTRA's close lists none,
 * and another company's movements are never counted (the count is the company's own).
 *
 * Locks. With `lock` the close holds the month's period row `FOR NO KEY UPDATE`; a posting of a movement holds that row shared (`Postings`),
 * so one in flight is counted or waits. Nothing else is locked. Each count reads a partial index (`association_*_unposted_ix`).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class AssociationPeriodChecks(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
) : PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> {
        if (!gate.enabled()) return emptyList()
        val unposted =
            jdbc
                .sql(
                    "SELECT (SELECT count(*) FROM association_saving s WHERE s.tenant_id = :tenant AND s.status = 'REGISTRADO' " +
                        "AND s.entry_id IS NULL AND s.saving_date >= :start AND s.saving_date <= :end " +
                        "AND (s.ordinary <> 0 OR s.extraordinary <> 0 OR s.employer <> 0)) " +
                        "+ (SELECT count(*) FROM association_loan_payment p WHERE p.tenant_id = :tenant AND p.status = 'REGISTRADO' " +
                        "AND p.kind <> 'LOTE' AND p.entry_id IS NULL AND p.paid_on >= :start AND p.paid_on <= :end AND p.amount > 0) " +
                        "+ (SELECT count(*) FROM association_lot l JOIN association_lot_return r ON r.tenant_id = l.tenant_id " +
                        "AND r.id = l.applied_return_id WHERE l.tenant_id = :tenant AND l.status = 'APLICADO' AND l.entry_id IS NULL " +
                        "AND r.payroll_entry_date >= :start AND r.payroll_entry_date <= :end AND r.actual_total > 0)",
                ).param("tenant", TenantContext.require())
                .param("start", period.startsOn)
                .param("end", period.endsOn)
                .query(Long::class.java)
                .single()
        return listOf(
            CloseCheck("ASO_MOVEMENTS_UNPOSTED", CheckSeverity.BLOCKING, unposted, "ASSOCIATION_MOVEMENT", AsoPermissions.ENTRY_READ),
        )
    }
}
