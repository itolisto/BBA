package com.bbacore.treasury.rec

import com.bbacore.ledger.api.EntryVoidHolds
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.security.RequestSessions
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankReconciliations
import com.bbacore.treasury.api.EntryReconciliation
import com.bbacore.treasury.tre.TreErrorCode
import com.bbacore.treasury.tre.TrePermissions
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * BR-TRE-013 (ADR-0016, amendment 2): the ledger asks this in every void, with the entries it has locked: an entry with a line in a
 * live match of a `CERRADO` statement is not voided until that month is reopened (UC-TRE-024). Read without a lock, by entry id on
 * `bank_match_item_line_uq`: the close holds the matched entries `FOR SHARE`, so a void that locked its entry after a close committed
 * reads the close here. The database refuses the same void (treasury's `journal_entry_reconciled_tg`). The refusal names the month
 * to every voider, and the bank account and the statement only to a holder of `bank.read` (the user's standing rule "bank detail
 * only with bank.read", the fix round of 10a): a void outside a request (the certification worker's) gets the month only.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ReconciliationVoidHolds(
    private val jdbc: JdbcClient,
) : EntryVoidHolds {
    override fun check(
        entryIds: Collection<UUID>,
        reversalDate: LocalDate?,
    ) {
        if (entryIds.isEmpty()) return
        // BR-TRE-013 as revised (user decision 2026-12-07, conflict #13): a closed month whose end is before the reversal's date keeps
        // the entry as it matched it, so only a closed month the reversal would fall in holds the void. With no date chosen the
        // reversal takes the entry's own date, which a month that matched the entry always contains.
        val held =
            jdbc
                .sql(
                    "SELECT s.id, s.bank_account_id, s.year, s.month FROM bank_match_item i " +
                        "JOIN bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id " +
                        "JOIN bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id " +
                        "WHERE i.tenant_id = :tenant AND i.entry_id = ANY(:ids) AND i.active AND s.status = 'CERRADO' " +
                        "AND coalesce(CAST(:reversal AS date), i.entry_date) <= " +
                        "(make_date(s.year, s.month, 1) + interval '1 month' - interval '1 day')::date " +
                        "ORDER BY s.year, s.month, s.id LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *entryIds.distinct().toTypedArray()))
                .param("reversal", reversalDate)
                .query { rs, _ ->
                    linkedMapOf<String, Any>(
                        "bankAccountId" to rs.getObject("bank_account_id", UUID::class.java).toString(),
                        "statementId" to rs.getObject("id", UUID::class.java).toString(),
                        "year" to rs.getInt("year"),
                        "month" to rs.getInt("month"),
                    )
                }.optional()
                .orElse(null) ?: return
        val bankReader = RequestSessions.current()?.permissions?.contains(TrePermissions.BANK_READ) == true
        throw ApiException(TreErrorCode.TRE_ENTRY_RECONCILED, if (bankReader) held else held.filterKeys { it in MONTH_ONLY })
    }

    private companion object {
        val MONTH_ONLY = setOf("year", "month")
    }
}

/** `treasury.api.BankReconciliations` over the live matches (BR-POS-002 as revised: a cash deposit's reconciliation state). */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcBankReconciliations(
    private val jdbc: JdbcClient,
) : BankReconciliations {
    override fun matches(entryIds: Collection<UUID>): Map<UUID, EntryReconciliation> {
        if (entryIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT DISTINCT ON (i.entry_id) i.entry_id, m.id AS match_id, s.id AS statement_id, s.year, s.month, s.status " +
                    "FROM bank_match_item i JOIN bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id " +
                    "JOIN bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id " +
                    "WHERE i.tenant_id = :tenant AND i.entry_id = ANY(:ids) AND i.active ORDER BY i.entry_id, i.line_no",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *entryIds.distinct().toTypedArray()))
            .query { rs, _ ->
                EntryReconciliation(
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    matchId = rs.getObject("match_id", UUID::class.java),
                    statementId = rs.getObject("statement_id", UUID::class.java),
                    year = rs.getInt("year"),
                    month = rs.getInt("month"),
                    statementStatus = rs.getString("status"),
                )
            }.list()
            .associateBy { it.entryId }
    }
}
