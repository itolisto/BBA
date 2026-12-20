package com.bbacore.payroll.prl

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.partners.api.Employees
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.util.UUID

/**
 * BR-PRL-054, BR-PRL-055 (T-PRL-RUN RUN-2): what an `ANTICIPO` run's cut holds and what must be true of it before it is sent and before it is
 * approved. Reads only; [PayrollRunService] calls it (submit, approve, the response, the preparation) and [PayrollAdvanceService] writes the
 * cut through the run's own lock.
 */
@Component
internal class PayrollAdvanceCut(
    private val jdbc: JdbcClient,
    private val computation: PayrollRunComputation,
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    private val bankAccounts: BankAccounts,
    private val employees: Employees,
    private val actors: ActorDirectory,
) {
    /** The run's cut: its general rate and the rules of the files that depart from it. */
    fun cutOf(
        runId: UUID,
        generalRateBp: Int,
    ): AdvanceCut =
        AdvanceCut(
            generalRateBp,
            jdbc
                .sql(
                    "SELECT payroll_employee_id, mode, rate_bp, amount, note FROM payroll_advance_rule " +
                        "WHERE tenant_id = :tenant AND run_id = :run ORDER BY payroll_employee_id",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .query { rs, _ ->
                    rs.getObject("payroll_employee_id", UUID::class.java) to
                        AdvanceRule(
                            AdvanceMode.valueOf(rs.getString("mode")),
                            rs.getInt("rate_bp").takeUnless { rs.wasNull() },
                            rs.getLong("amount").takeUnless { rs.wasNull() },
                            rs.getString("note"),
                        )
                }.list()
                .toMap(),
        )

    /** The account the role `PAYROLL_ADVANCES` names: the default of a new cut (BR-PRL-055); null while the role names none. */
    fun defaultAccount(): UUID? = systemAccounts.accountFor(PAYROLL_ADVANCES)

    fun lines(
        run: PayrollRunService.Run,
        period: PayrollPeriodService.Stored,
    ): List<AdvanceLine> = computation.advanceLines(period, run.id, cutOf(run.id, run.generalRateBp))

    /**
     * The seal of the load (BR-PRL-054): a hash of the cut's rate, each file's rule, salary, dimensions and ceilings. A change of any of them
     * after the preparer confirmed the load is another stamp, and the submission and the approval refuse it.
     */
    fun stamp(
        run: PayrollRunService.Run,
        lines: List<AdvanceLine>,
    ): String {
        val text =
            StringBuilder("v1|${run.generalRateBp}")
        lines.sortedBy { it.fileId }.forEach {
            text
                .append('|')
                .append(
                    listOf(
                        it.fileId,
                        it.salary,
                        it.rule.mode,
                        it.rule.rateBp,
                        it.rule.amount,
                        it.rule.note,
                        it.amount,
                        it.earnedTo15,
                        it.ceiling,
                    ),
                ).append(listOf(it.branchId, it.costCentreId, it.businessLineId, it.projectId))
        }
        return MessageDigest
            .getInstance("SHA-256")
            .digest(text.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * The cut is ready to be sent ([submitter] is who sends it) or to be approved (null): its load confirmed by the submitter and still
     * current, no amount over what is earned to the month's end, the excess over the 15th confirmed, the month confirmed and, when the cut
     * pays, its account and bank valid or, when it pays nothing, that confirmed (BR-PRL-054, BR-PRL-055). Nothing is written.
     */
    fun requireReady(
        run: PayrollRunService.Run,
        period: PayrollPeriodService.Stored,
        submitter: UUID?,
    ) {
        val lines = lines(run, period)
        if (run.loadConfirmedBy == null || run.loadStamp != stamp(run, lines) || (submitter != null && run.loadConfirmedBy != submitter)) {
            throw ApiException(PrlErrorCode.PRL_ADVANCE_LOAD_UNCONFIRMED)
        }
        lines.filter { it.overCeiling }.map { it.code }.takeIf { it.isNotEmpty() }?.let {
            throw ApiException(PrlErrorCode.PRL_ADVANCE_OVER_CEILING, mapOf("employees" to it.take(MAX_LISTED)))
        }
        if (!run.excessConfirmed) {
            lines.filter { it.amount > 0 && it.excess }.map { it.code }.takeIf { it.isNotEmpty() }?.let {
                throw ApiException(PrlErrorCode.PRL_ADVANCE_EXCESS_UNCONFIRMED, mapOf("employees" to it.take(MAX_LISTED)))
            }
        }
        if (!run.monthConfirmed) throw ApiException(PrlErrorCode.PRL_ADVANCE_MONTH_UNCONFIRMED)
        if (run.net == 0L) {
            if (!run.zeroConfirmed) throw ApiException(PrlErrorCode.PRL_ADVANCE_ZERO_UNCONFIRMED)
        } else {
            checkAdvanceAccount(run.advanceAccountId)
            checkBank(run.bankAccountId, run.advanceAccountId)
        }
    }

    /** BR-PRL-055: the asset account is an active posting asset account under 11204 that no role claims but `PAYROLL_ADVANCES` and `ADVANCES`. */
    fun checkAdvanceAccount(advanceAccountId: UUID?) {
        val account = advanceAccountId?.let { accounts.find(listOf(it))[it] }
        if (account == null ||
            !account.usable ||
            account.family != "ASSET" ||
            !account.code.startsWith(RECEIVABLES_GROUP) ||
            !ALLOWED_ROLES.containsAll(account.systemRoles)
        ) {
            throw ApiException(PrlErrorCode.PRL_ADVANCE_ACCOUNT_INVALID, mapOf("field" to "advanceAccountId"))
        }
    }

    /** BR-PRL-055: the bank is an active GTQ account of the company whose ledger account is not the cut's asset account. */
    fun checkBank(
        bankAccountId: UUID?,
        advanceAccountId: UUID?,
    ) {
        val bank = bankAccountId?.let { bankAccounts.find(listOf(it))[it] }
        if (bank == null || !bank.active || bank.currency != GTQ || bank.ledgerAccountId == advanceAccountId) {
            throw ApiException(PrlErrorCode.PRL_ADVANCE_ACCOUNT_INVALID, mapOf("field" to "bankAccountId"))
        }
    }

    /** The lines the run holds are the ones the cut computes now (a salary or a document moved since the draft was prepared: false). */
    fun isCurrent(
        run: PayrollRunService.Run,
        lines: List<AdvanceLine>,
    ): Boolean {
        val stored =
            jdbc
                .sql(
                    "SELECT payroll_employee_id, amount FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run " +
                        "AND concept = 'ANTICIPO'",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("amount") }
                .list()
                .toMap()
        return stored == lines.filter { it.amount > 0 }.associate { it.fileId to it.amount }
    }

    /** The cut as the page shows it (UC-PRL-019), whatever the run's status. */
    fun response(
        run: PayrollRunService.Run,
        period: PayrollPeriodService.Stored,
    ): AdvanceCutResponse {
        val cut = cutOf(run.id, run.generalRateBp)
        val lines = computation.advanceLines(period, run.id, cut)
        val partners =
            jdbc
                .sql("SELECT id, employee_id FROM payroll_employee WHERE tenant_id = :tenant AND id = ANY(:ids)")
                .param("tenant", TenantContext.require())
                .param(
                    "ids",
                    org.springframework.jdbc.support
                        .SqlArrayValue("uuid", *lines.map { it.fileId }.toTypedArray()),
                ).query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("employee_id", UUID::class.java) }
                .list()
                .toMap()
        val names = employees.byIds(partners.values.toSet())
        val account = run.advanceAccountId?.let { accounts.find(listOf(it))[it] }
        val bank = run.bankAccountId?.let { bankAccounts.find(listOf(it))[it] }
        val confirmer = run.loadConfirmedBy?.let { actors.namesOf(setOf(it))[it] }
        val revisions =
            jdbc
                .sql("SELECT count(*) FROM payroll_run_revision WHERE tenant_id = :tenant AND run_id = :run")
                .param("tenant", TenantContext.require())
                .param("run", run.id)
                .query(Long::class.java)
                .single()
        return AdvanceCutResponse(
            generalRateBp = run.generalRateBp,
            advanceAccountId = run.advanceAccountId,
            advanceAccountCode = account?.code,
            advanceAccountName = account?.name,
            bankAccountId = run.bankAccountId,
            bankAccountName = bank?.let { "${it.name} · ${it.bankName}" },
            excessConfirmed = run.excessConfirmed,
            zeroConfirmed = run.zeroConfirmed,
            monthConfirmed = run.monthConfirmed,
            loadConfirmedBy = run.loadConfirmedBy,
            loadConfirmedByName = confirmer,
            loadConfirmedAt = run.loadConfirmedAt,
            loadCurrent = run.loadStamp != null && run.loadStamp == stamp(run, lines),
            revisions = revisions.toInt(),
            employees =
                lines.map {
                    AdvanceLineResponse(
                        employeeId = it.fileId,
                        employeeCode = it.code,
                        name = partners[it.fileId]?.let { partner -> names[partner]?.name },
                        salary = it.salary,
                        mode = it.rule.mode,
                        rateBp = it.rule.rateBp,
                        amountSet = it.rule.amount,
                        note = it.rule.note,
                        amount = it.amount,
                        earnedTo15 = it.earnedTo15,
                        ceiling = it.ceiling,
                    )
                },
        )
    }

    internal companion object {
        const val PAYROLL_ADVANCES = "PAYROLL_ADVANCES"
        const val RECEIVABLES_GROUP = "11204"
        const val GTQ = "GTQ"
        const val MAX_LISTED = 100
        val ALLOWED_ROLES = setOf("PAYROLL_ADVANCES", "ADVANCES")
    }
}
