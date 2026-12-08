package com.bbacore.treasury.rec

import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.tre.TrePermissions
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * BR-PER-008 check 2, `TRE_RECONCILIATIONS_OPEN` (slice 13a, the 13 list's Decision 5): the bank accounts that had book items in the
 * month on their ledger account (`account_book_lines`, the ledger's one way to read them) or have a live statement of the month,
 * and whose statement of the month is not `CERRADO`. An account with no statement loaded blocks while it had book items: the
 * treasurer loads the statement, or, for a month the bank shows no movement in, types one with no lines and closes it at the previous
 * balance (UC-TRE-009 A5, slice 13b). A reconciliation's close takes no period lock, so with `lock` too it is
 * read as committed (UseCase-PER.md, "The close checks"). A company has a handful of bank accounts: one statement, through
 * `bank_statement_month_uq` and the journal lines' account index.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ReconciliationPeriodChecks(
    private val jdbc: JdbcClient,
) : PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> {
        val count =
            jdbc
                .sql(COUNT_SQL)
                .param("tenant", TenantContext.require())
                .param("year", period.year)
                .param("month", period.month)
                .param("first", period.startsOn)
                .param("last", period.endsOn)
                .query(Long::class.java)
                .single()
        return listOf(CloseCheck("TRE_RECONCILIATIONS_OPEN", CheckSeverity.BLOCKING, count, "BANK_ACCOUNT", TrePermissions.BANK_READ))
    }

    private companion object {
        const val COUNT_SQL =
            "SELECT count(*) FROM bank_account a WHERE a.tenant_id = :tenant " +
                "AND NOT EXISTS (SELECT 1 FROM bank_statement s WHERE s.tenant_id = a.tenant_id AND s.bank_account_id = a.id " +
                "AND s.year = :year AND s.month = :month AND s.status = 'CERRADO') " +
                "AND (EXISTS (SELECT 1 FROM bank_statement s WHERE s.tenant_id = a.tenant_id AND s.bank_account_id = a.id " +
                "AND s.year = :year AND s.month = :month AND s.status <> 'DESCARTADO') " +
                "OR EXISTS (SELECT 1 FROM account_book_lines(a.ledger_account_id, :last) l WHERE l.entry_date >= :first))"
    }
}
