package com.bbacore.payroll.prl.operator

import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.payroll.prl.PayrollPeriodKind
import com.bbacore.payroll.prl.PayrollRunService
import com.bbacore.payroll.prl.RunKind
import com.bbacore.payroll.prl.hr.PersonnelAnnexBuilder
import com.bbacore.payroll.prl.hr.PersonnelControl
import com.bbacore.payroll.prl.hr.RosterExclusion
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * What goes into the stamps of UC-PRL-091 (a card) and UC-PRL-092 (the operator report), and the one place that decides it.
 *
 * A card: the employee's computed lines, their settlement inputs (RUN-4: the deduction row `D`, the ISR entry `I` and the decisions on salary
 * advances `S`, only for the ordinary run that closes the month, as `RunDeductionChecks`) and the monthly entry the computation read. The
 * report: every line of the run, every employee's inputs, the files the personnel roster leaves out and the personnel annex's fingerprint as it
 * is built now.
 */
@Component
internal class OperatorComposition(
    private val store: OperatorStore,
    private val control: PersonnelControl,
    private val annexes: PersonnelAnnexBuilder,
    private val salaryAdvances: ObjectProvider<SalaryAdvances>,
) {
    /** A deduction, an ISR entry and a decision on a salary advance belong to the ordinary run that closes the month (`RunDeductionChecks`). */
    private fun settlement(run: PayrollRunService.Run): Boolean = run.kind == RunKind.ORDINARIA && run.periodKind != PayrollPeriodKind.Q1

    /**
     * The settlement's input lines (`D`, `I`, `S`) of each employee of [run] that has any, by labour file id; none for a run that is not a
     * settlement. The decisions are the seam's now (UC-PRL-090), asked for the employees' partners and mapped back to their files.
     */
    private fun inputs(
        run: PayrollRunService.Run,
        files: Collection<UUID>,
    ): Map<UUID, List<String>> {
        if (!settlement(run)) return emptyMap()
        val deductions = store.deductions(run.id).associateBy { it.employeeId }
        val isr = store.isrEntries(run.id).associateBy { it.employeeId }
        val partners = store.files(files).values.associate { it.partnerId to it.id }
        val advances =
            salaryAdvances
                .getIfAvailable()
                ?.open(partners.keys, run.id)
                ?.filter { it.decision != null && it.employeeId in partners }
                ?.map { StampAdvance(partners.getValue(it.employeeId), it.advanceId, checkNotNull(it.decision).name, it.amount, it.reason) }
                ?.groupBy { it.employeeId }
                .orEmpty()
        return files
            .associateWith {
                OperatorStamps.inputLines(
                    deductions[it],
                    isr[it],
                    advances[it].orEmpty(),
                )
            }.filterValues { it.isNotEmpty() }
    }

    /** The stamp of one employee's card now, or null when the run pays them nothing: what a save computes, without the whole run's. */
    fun cardStamp(
        run: PayrollRunService.Run,
        employee: UUID,
    ): String? {
        val own = store.lines(run.id, employee)
        if (own.isEmpty()) return null
        val entry = store.entries(run.periodId)[employee]
        return OperatorStamps.sha256(
            OperatorStamps.cardLines(run.id, employee, own, inputs(run, listOf(employee))[employee].orEmpty(), entry),
        )
    }

    /** The stamp of every employee the run pays now, by labour file id. */
    fun cardStamps(run: PayrollRunService.Run): Map<UUID, String> {
        val entries = store.entries(run.periodId)
        val lines = store.lines(run.id).groupBy { it.employeeId }
        val inputs = inputs(run, lines.keys)
        return lines.mapValues { (employee, own) ->
            OperatorStamps.sha256(OperatorStamps.cardLines(run.id, employee, own, inputs[employee].orEmpty(), entries[employee]))
        }
    }

    /** The files the roster leaves out of [run] (BR-PRL-075), by employee id. */
    fun exclusions(run: PayrollRunService.Run): List<RosterExclusion> =
        control.roster(run.periodId, run.frequency).excluded.sortedBy { it.payrollEmployeeId.toString() }

    /** The stamp of the report of [run] now. */
    fun reportStamp(run: PayrollRunService.Run): String {
        val lines = store.lines(run.id)
        val inputs = inputs(run, lines.map { it.employeeId }.toSet())
        val ordered = inputs.entries.sortedBy { it.key.toString() }.flatMap { it.value }
        val excluded = exclusions(run).map { it.payrollEmployeeId to it.reason }
        return OperatorStamps.sha256(
            OperatorStamps.reportLines(run.id, run.kind.name, lines, ordered, excluded, annexes.build(run.id).fingerprint),
        )
    }
}
