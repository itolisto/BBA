package com.bbacore.payroll.prl

import com.bbacore.payroll.api.SalaryAdvanceChoice
import com.bbacore.payroll.api.SalaryAdvanceDecision
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.UUID

/**
 * UC-PRL-021 E12 to E14, UC-PRL-022 E15 and E16, UC-PRL-017 (T-PRL-RUN RUN-4; BR-PRL-058 to BR-PRL-061): what the run's own steps do with the
 * settlement's deductions, ISR entries and salary advances: the checks that the figures are not stale, that every operator-set file has its
 * entry and that every salary advance due has a decision, and the write of the rule's ISR beside the typed one. It depends on no run service,
 * so [PayrollRunService] can use it.
 */
@Service
internal class RunDeductionChecks(
    private val jdbc: JdbcClient,
    private val clock: Clock,
    private val salaryAdvances: ObjectProvider<SalaryAdvances>,
) {
    /** A deduction or an ISR entry belongs to the ordinary run that closes the month: a `Q2` or a `MES` period. */
    private fun settlement(run: PayrollRunService.Run): Boolean = run.kind == RunKind.ORDINARIA && run.periodKind != PayrollPeriodKind.Q1

    /**
     * UC-PRL-021 E12, UC-PRL-022 E13: a deduction or an ISR entry saved after the run was computed (its `saved_at` is later than the run's
     * `computed_at`; a tombstone keeps its mark, so a change back to the defaults counts too) leaves the figures stale: `PRL_DEDUCTION_CHANGED`.
     * UC-PRL-021 E13, UC-PRL-022 E16: a file whose ISR method is `OPERADOR` with no entry of the operator in the run: `PRL_ISR_ENTRY_MISSING`.
     * BR-PRL-059: the run's lines of salary advances are the decisions T-TRE holds now (an advance changed or released after the computation is a
     * change of its own: `PRL_DEDUCTION_CHANGED`), checked before the ISR's.
     */
    fun requireCurrent(run: PayrollRunService.Run) {
        if (!settlement(run)) return
        val changed =
            jdbc
                .sql(
                    "SELECT f.employee_code FROM payroll_employee f WHERE f.tenant_id = :tenant AND (" +
                        "EXISTS (SELECT 1 FROM payroll_run_deduction d WHERE d.tenant_id = f.tenant_id AND d.run_id = :run " +
                        "AND d.payroll_employee_id = f.id AND d.saved_at > :computedAt) OR " +
                        "EXISTS (SELECT 1 FROM payroll_run_isr_entry e WHERE e.tenant_id = f.tenant_id AND e.run_id = :run " +
                        "AND e.payroll_employee_id = f.id AND e.saved_at > :computedAt)) ORDER BY f.employee_code LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .param("computedAt", run.computedAt.toSqlTimestamp())
                .param("limit", MAX_LISTED)
                .query(String::class.java)
                .list()
        if (changed.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_DEDUCTION_CHANGED, mapOf("employees" to changed))
        val moved = advancesMoved(run)
        if (moved.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_DEDUCTION_CHANGED, mapOf("employees" to moved))
        val missing =
            jdbc
                .sql(
                    "SELECT f.employee_code FROM payroll_employee f WHERE f.tenant_id = :tenant AND f.isr_method = 'OPERADOR' " +
                        "AND EXISTS (SELECT 1 FROM payroll_run_line l WHERE l.tenant_id = f.tenant_id AND l.run_id = :run " +
                        "AND l.payroll_employee_id = f.id) AND NOT EXISTS (SELECT 1 FROM payroll_run_isr_entry e WHERE " +
                        "e.tenant_id = f.tenant_id AND e.run_id = :run AND e.payroll_employee_id = f.id AND e.mode = 'OPERADOR') " +
                        "ORDER BY f.employee_code LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .param("limit", MAX_LISTED)
                .query(String::class.java)
                .list()
        if (missing.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_ISR_ENTRY_MISSING, mapOf("employees" to missing))
    }

    /**
     * UC-PRL-021 E14 (BR-PRL-059), at the submission only: an employee with a salary advance confirmed, due by the month's end and counted by no
     * other live run, and no decision on it: `PRL_SALARY_ADVANCE_UNDECIDED`, `params.employees` (their codes).
     */
    fun requireDecided(run: PayrollRunService.Run) {
        if (!settlement(run)) return
        val seam = salaryAdvances.getIfAvailable() ?: return
        val monthEnd = run.periodMonth.atEndOfMonth()
        val people = peopleOf(run)
        val undecided =
            seam
                .open(people.keys, run.id)
                .filter { it.decision == null && it.confirmed && !it.discountDate.isAfter(monthEnd) && it.claimedByRunNumber == null }
                .mapNotNull { people[it.employeeId] }
                .distinct()
                .sorted()
                .take(MAX_LISTED)
        if (undecided.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_SALARY_ADVANCE_UNDECIDED, mapOf("employees" to undecided))
    }

    /** The run's people: the `partners` employee's id and the labour file's code, of every file with a line in it. */
    internal fun peopleOf(run: PayrollRunService.Run): Map<UUID, String> =
        jdbc
            .sql(
                "SELECT DISTINCT f.employee_id, f.employee_code FROM payroll_run_line l JOIN payroll_employee f ON " +
                    "f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id WHERE l.tenant_id = :tenant AND l.run_id = :run " +
                    "ORDER BY f.employee_code",
            ).param("tenant", TenantContext.require())
            .param("run", run.id)
            .query { rs, _ -> rs.getObject("employee_id", UUID::class.java) to rs.getString("employee_code") }
            .list()
            .toMap()

    /**
     * BR-PRL-059 (RUN-4): after a recomputation, an employee the run no longer pays (a roster that changed since a return to the draft) keeps no
     * decision on a salary advance: the run's set is decided again without that employee's, which releases them. [before] is the run's people
     * before the lines were replaced. Nothing is called when nobody left, or no `SalaryAdvances` is wired.
     */
    fun pruneDecisions(
        run: PayrollRunService.Run,
        before: Set<UUID>,
        session: CurrentSession,
    ) {
        val seam = salaryAdvances.getIfAvailable() ?: return
        val after = peopleOf(run).keys
        val gone = before - after
        if (gone.isEmpty()) return
        val held = seam.open(before + after, run.id).filter { it.decision != null }
        if (held.none { it.employeeId in gone }) return
        val kept = held.filter { it.employeeId !in gone }.map { SalaryAdvanceChoice(it.advanceId, checkNotNull(it.decision), it.reason) }
        val refusals = seam.decide(run.id, run.number, run.periodMonth.atEndOfMonth(), kept, session.userId)
        if (refusals.isNotEmpty()) {
            throw ApiException(
                PrlErrorCode.PRL_SALARY_ADVANCE_REFUSED,
                mapOf("advances" to refusals.map { it.advanceId }, "reason" to refusals.first().reason.name),
            )
        }
    }

    /** The codes of the employees whose lines `ANTICIPO_EXTRAORDINARIO` are not exactly the `DESCONTAR` decisions T-TRE holds in the run now. */
    private fun advancesMoved(run: PayrollRunService.Run): List<String> {
        val people = peopleOf(run)
        val decided =
            salaryAdvances
                .getIfAvailable()
                ?.open(people.keys, run.id)
                ?.filter { it.decision == SalaryAdvanceDecision.DESCONTAR }
                ?.groupBy({ it.employeeId }, { it.advanceId to it.amount })
                ?.mapValues { it.value.toSet() }
                .orEmpty()
        val lines =
            jdbc
                .sql(
                    "SELECT f.employee_id, l.salary_advance_id, l.amount FROM payroll_run_line l JOIN payroll_employee f ON " +
                        "f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id WHERE l.tenant_id = :tenant AND l.run_id = :run " +
                        "AND l.concept = 'ANTICIPO_EXTRAORDINARIO'",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .query { rs, _ ->
                    rs.getObject("employee_id", UUID::class.java) to
                        (rs.getObject("salary_advance_id", UUID::class.java) to rs.getLong("amount"))
                }.list()
                .groupBy({ it.first }, { it.second })
                .mapValues { it.value.toSet() }
        return (decided.keys + lines.keys)
            .filter { decided[it].orEmpty() != lines[it].orEmpty() }
            .mapNotNull { people[it] }
            .sorted()
            .take(MAX_LISTED)
    }

    /**
     * BR-PRL-061: after a recomputation, each operator entry keeps the rule's figure of that computation as its `estimated`. It moves nothing
     * else (not `saved_at`, so the run stays current).
     */
    fun writeEstimates(
        runId: UUID,
        estimates: Map<UUID, Long>,
        session: CurrentSession,
    ) {
        val now = clock.instant().toSqlTimestamp()
        for ((fileId, estimated) in estimates.toSortedMap()) {
            jdbc
                .sql(
                    "UPDATE payroll_run_isr_entry SET estimated = :estimated, updated_at" +
                        " = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND run_id = :run AND payroll_employee_id = :file AND mode = 'OPERADOR' " +
                        "AND estimated IS DISTINCT FROM :estimated",
                ).param("estimated", estimated)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("run", runId)
                .param("file", fileId)
                .update()
        }
    }

    private companion object {
        const val MAX_LISTED = 100
    }
}
