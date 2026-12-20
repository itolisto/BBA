package com.bbacore.payroll.prl

import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.partners.api.Employees
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** One employee's advance in a month (UC-PRL-084): what the month's paid advance gave, what its settlement took, and the balance carried. */
internal data class AdvanceLedgerEmployee(
    val employeeId: UUID,
    val employeeCode: String,
    val name: String?,
    @field:Schema(description = "The balance carried into the month: the advances paid before, less what their settlements took (cents)")
    val carriedIn: Long,
    @field:Schema(description = "The advance paid for the month (cents)")
    val advanced: Long,
    @field:Schema(description = "What the month's settlement took, paid (cents)")
    val applied: Long,
    @field:Schema(description = "The balance carried out of the month: carriedIn + advanced - applied (cents)")
    val carriedOut: Long,
)

/** One asset account of the advances (UC-PRL-084, BR-PRL-056): payroll's figures and the books', up to the month's end. */
internal data class AdvanceLedgerAccount(
    val accountId: UUID,
    val accountCode: String?,
    val accountName: String?,
    @field:Schema(description = "The advances paid on the account up to the month (cents)")
    val advanced: Long,
    @field:Schema(description = "What the settlements paid up to the month took from it (cents)")
    val applied: Long,
    @field:Schema(description = "advanced - applied (cents)")
    val balance: Long,
    @field:Schema(description = "What the entries of those payments hold on the account, debit less credit (cents)")
    val books: Long,
    @field:Schema(description = "balance equals books")
    val reconciled: Boolean,
)

internal data class AdvanceLedgerResponse(
    @field:Schema(description = "`YYYY-MM`")
    val month: String,
    val employees: List<AdvanceLedgerEmployee>,
    val accounts: List<AdvanceLedgerAccount>,
)

/**
 * UC-PRL-084, BR-PRL-056 (T-PRL-RUN RUN-2): the advance ledger, a read of what the paid advances and their paid settlements hold (the view
 * `payroll_posted_line`), and the check of those figures against the entries of the same payments. T-TRE's extraordinary salary advances debit
 * the same account but are not documents of a run and are never read here.
 */
@Component
internal class PayrollAdvanceLedger(
    private val jdbc: JdbcClient,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val accounts: Accounts,
    private val employees: Employees,
) {
    private class Figures(
        val accountId: UUID,
        val advanced: Long,
        val applied: Long,
        val books: Long,
    )

    @Transactional(readOnly = true)
    fun ledger(month: YearMonth): AdvanceLedgerResponse {
        val first = month.atDay(1)
        val rows =
            jdbc
                .sql(
                    "SELECT f.id AS file, f.employee_id, f.employee_code, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'ANTICIPO' AND p.period_month < :first), 0) AS paid_before, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'ANTICIPO_APLICADO' AND p.period_month < :first), 0) AS " +
                        "taken_before, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'ANTICIPO' AND p.period_month = :first), 0) AS advanced, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'ANTICIPO_APLICADO' AND p.period_month = :first), 0) AS " +
                        "applied " +
                        "FROM payroll_posted_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = :tenant AND l.concept IN ('ANTICIPO', 'ANTICIPO_APLICADO') AND p.period_month <= :first " +
                        "GROUP BY f.id, f.employee_id, f.employee_code ORDER BY f.employee_code, f.id",
                ).param("tenant", TenantContext.require())
                .param("first", first)
                .query { rs, _ ->
                    val carriedIn = maxOf(0L, rs.getLong("paid_before") - rs.getLong("taken_before"))
                    val advanced = rs.getLong("advanced")
                    val applied = rs.getLong("applied")
                    Triple(
                        rs.getObject("employee_id", UUID::class.java),
                        AdvanceLedgerEmployee(
                            employeeId = rs.getObject("file", UUID::class.java),
                            employeeCode = rs.getString("employee_code"),
                            name = null,
                            carriedIn = carriedIn,
                            advanced = advanced,
                            applied = applied,
                            carriedOut = carriedIn + advanced - applied,
                        ),
                        Unit,
                    )
                }.list()
                .filter { it.second.carriedIn != 0L || it.second.advanced != 0L || it.second.applied != 0L }
        val names = employees.byIds(rows.map { it.first }.toSet())
        val figures = figures(first, null, null)
        val found = accounts.find(figures.map { it.accountId })
        return AdvanceLedgerResponse(
            month = month.toString(),
            employees = rows.map { (partner, line, _) -> line.copy(name = names[partner]?.name) },
            accounts =
                figures.map {
                    AdvanceLedgerAccount(
                        accountId = it.accountId,
                        accountCode = found[it.accountId]?.code,
                        accountName = found[it.accountId]?.name,
                        advanced = it.advanced,
                        applied = it.applied,
                        balance = it.advanced - it.applied,
                        books = it.books,
                        reconciled = it.books == it.advanced - it.applied,
                    )
                },
        )
    }

    /**
     * BR-PRL-056: before a settlement's lot posts, the account its advance debited agrees with the books: what the other runs' paid advances
     * and paid settlements hold equals what their entries hold on it. A difference refuses the payment (`PRL_ADVANCE_UNRECONCILED`).
     */
    fun requireReconciled(settlement: PayrollRunService.Run) {
        // Only a run that nets an advance moves the account; a settlement may name no advance and still net a carried balance (BR-PRL-056).
        val nets =
            jdbc
                .sql(
                    "SELECT EXISTS (SELECT 1 FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run " +
                        "AND concept = 'ANTICIPO_APLICADO' AND amount > 0)",
                ).param("tenant", TenantContext.require())
                .param("run", settlement.id)
                .query(Boolean::class.java)
                .single()
        if (!nets) return
        val account =
            (
                settlement.advanceRunId?.let { advance ->
                    jdbc
                        .sql("SELECT advance_account_id FROM payroll_run WHERE tenant_id = :tenant AND id = :id")
                        .param("tenant", TenantContext.require())
                        .param("id", advance)
                        .query { rs, _ -> rs.getObject("advance_account_id", UUID::class.java) }
                        .optional()
                        .orElse(null)
                } ?: systemAccounts.accountFor(PAYROLL_ADVANCES)
            ) ?: return
        val bad = figures(settlement.periodMonth.atDay(1), settlement.id, account).firstOrNull { it.books != it.advanced - it.applied }
        if (bad != null) throw ApiException(PrlErrorCode.PRL_ADVANCE_UNRECONCILED, mapOf("account" to bad.accountId.toString()))
    }

    /** Per asset account of the advances, up to the month starting [first]: payroll's posted figures and the books' (the run [exclude] left out). */
    private fun figures(
        first: LocalDate,
        exclude: UUID?,
        only: UUID?,
    ): List<Figures> {
        val role = systemAccounts.accountFor(PAYROLL_ADVANCES)
        val own =
            jdbc
                .sql(
                    "SELECT coalesce(a.advance_account_id, CAST(:role AS uuid)) AS account, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'ANTICIPO'), 0) AS advanced, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'ANTICIPO_APLICADO'), 0) AS applied " +
                        "FROM payroll_posted_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "LEFT JOIN payroll_run a ON a.tenant_id = r.tenant_id AND a.id = CASE WHEN r.kind = 'ANTICIPO' THEN r.id ELSE " +
                        "r.advance_run_id END " +
                        "WHERE l.tenant_id = :tenant AND l.concept IN ('ANTICIPO', 'ANTICIPO_APLICADO') AND p.period_month <= :first " +
                        "AND (CAST(:exclude AS uuid) IS NULL OR r.id <> CAST(:exclude AS uuid)) GROUP BY 1 ORDER BY 1",
                ).param("tenant", TenantContext.require())
                .param("role", role)
                .param("first", first)
                .param("exclude", exclude)
                .query { rs, _ ->
                    Triple(rs.getObject("account", UUID::class.java), rs.getLong("advanced"), rs.getLong("applied"))
                }.list()
                .filter { it.first != null && (only == null || it.first == only) }
        if (own.isEmpty()) return emptyList()
        // The entries that hold those figures, each with the account its advance used: the payments (the advance's, the settlements' lots), the
        // entry of a zero-net or legacy closed run, and the one entry of a zero lot (BR-PRL-031), none of them voided.
        val entries =
            jdbc
                .sql(
                    "SELECT account, entry_id FROM (" +
                        "SELECT coalesce(a.advance_account_id, CAST(:role AS uuid)) AS account, pm.entry_id AS entry_id, r.id AS run, " +
                        "p.period_month AS month " +
                        "FROM payroll_payment pm JOIN payroll_run r ON r.tenant_id = pm.tenant_id AND r.id = pm.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "LEFT JOIN payroll_run a ON a.tenant_id = r.tenant_id AND a.id = CASE WHEN r.kind = 'ANTICIPO' THEN r.id ELSE " +
                        "r.advance_run_id END " +
                        "WHERE pm.tenant_id = :tenant AND pm.status = 'PAGADO' AND pm.entry_id IS NOT NULL " +
                        "AND (r.kind = 'ANTICIPO' OR EXISTS (SELECT 1 FROM payroll_run_line l WHERE l.tenant_id = r.tenant_id AND " +
                        "l.run_id = r.id " +
                        "AND l.concept = 'ANTICIPO_APLICADO')) " +
                        "UNION ALL " +
                        "SELECT coalesce(a.advance_account_id, CAST(:role AS uuid)), r.entry_id, r.id, p.period_month " +
                        "FROM payroll_run r JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "LEFT JOIN payroll_run a ON a.tenant_id = r.tenant_id AND a.id = r.advance_run_id " +
                        "WHERE r.tenant_id = :tenant AND r.kind <> 'ANTICIPO' AND r.status IN ('CERRADA', 'PAGADA') AND r.entry_id IS " +
                        "NOT NULL " +
                        "AND EXISTS (SELECT 1 FROM payroll_run_line l WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id " +
                        "AND l.concept = 'ANTICIPO_APLICADO') " +
                        "UNION ALL " +
                        "SELECT coalesce(a.advance_account_id, CAST(:role AS uuid)), je.id, r.id, p.period_month " +
                        "FROM payroll_lot t JOIN payroll_run r ON r.tenant_id = t.tenant_id AND r.id = t.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "LEFT JOIN payroll_run a ON a.tenant_id = r.tenant_id AND a.id = r.advance_run_id " +
                        "JOIN journal_entry je ON je.tenant_id = t.tenant_id AND je.document_type = 'PAYROLL_LOT' AND je.document_id = " +
                        "t.id " +
                        "AND je.status = 'POSTED' " +
                        "WHERE t.tenant_id = :tenant AND t.status = 'PAGADO' AND t.amount = 0 AND r.kind <> 'ANTICIPO') x " +
                        "WHERE month <= :first AND (CAST(:exclude AS uuid) IS NULL OR run <> CAST(:exclude AS uuid)) GROUP BY account, entry_id ORDER BY account, entry_id",
                ).param("tenant", TenantContext.require())
                .param("role", role)
                .param("first", first)
                .param("exclude", exclude)
                .query { rs, _ -> rs.getObject("account", UUID::class.java) to rs.getObject("entry_id", UUID::class.java) }
                .list()
        // BR-PRL-059: an entry may also credit a salary advance's stored account (`ANTICIPO_EXTRAORDINARIO`, T-TRE's advances recovered whole): those
        // credits are not payroll's `ANTICIPO` or `ANTICIPO_APLICADO` figures, so they are added back to the books of the account they credit.
        val recovered =
            if (entries.isEmpty()) {
                emptyMap()
            } else {
                recoveredIn(entries.map { it.second }.distinct())
            }
        return own.map { (account, advanced, applied) ->
            val books =
                entries
                    .filter { it.first == account }
                    .sumOf { (_, entry) ->
                        postings.lines(entry).filter { it.accountId == account }.sumOf { it.debit - it.credit } +
                            (recovered[entry to account] ?: 0L)
                    }
            Figures(checkNotNull(account), advanced, applied, books)
        }
    }

    /**
     * What each of [entries] credits to the accounts of the salary advances it recovered (BR-PRL-059): the posted lines `ANTICIPO_EXTRAORDINARIO` of
     * the lot or run the entry belongs to (a lot's payment, a zero-net run's entry, a zero lot's entry), by entry and stored account.
     */
    private fun recoveredIn(entries: List<UUID>): Map<Pair<UUID, UUID>, Long> =
        jdbc
            .sql(
                "SELECT entry_id, account, sum(amount) AS amount FROM (" +
                    "SELECT pm.entry_id AS entry_id, x.salary_advance_account_id AS account, x.amount AS amount FROM payroll_payment pm " +
                    "JOIN payroll_posted_line x ON x.tenant_id = pm.tenant_id AND x.run_id = pm.run_id " +
                    "AND x.lot_id IS NOT DISTINCT FROM pm.lot_id " +
                    "WHERE pm.tenant_id = :tenant AND pm.entry_id = ANY(:entries) AND x.concept = 'ANTICIPO_EXTRAORDINARIO' " +
                    "UNION ALL " +
                    "SELECT r.entry_id, x.salary_advance_account_id, x.amount FROM payroll_run r " +
                    "JOIN payroll_posted_line x ON x.tenant_id = r.tenant_id AND x.run_id = r.id AND x.lot_id IS NULL " +
                    "WHERE r.tenant_id = :tenant AND r.entry_id = ANY(:entries) AND x.concept = 'ANTICIPO_EXTRAORDINARIO' " +
                    "UNION ALL " +
                    "SELECT je.id, x.salary_advance_account_id, x.amount FROM journal_entry je " +
                    "JOIN payroll_posted_line x ON x.tenant_id = je.tenant_id AND x.lot_id = je.document_id " +
                    "WHERE je.tenant_id = :tenant AND je.id = ANY(:entries) AND je.document_type = 'PAYROLL_LOT' " +
                    "AND x.concept = 'ANTICIPO_EXTRAORDINARIO') u GROUP BY entry_id, account",
            ).param("tenant", TenantContext.require())
            .param("entries", SqlArrayValue("uuid", *entries.toTypedArray()))
            .query { rs, _ ->
                (rs.getObject("entry_id", UUID::class.java) to rs.getObject("account", UUID::class.java)) to rs.getLong("amount")
            }.list()
            .toMap()

    private companion object {
        const val PAYROLL_ADVANCES = "PAYROLL_ADVANCES"
    }
}
