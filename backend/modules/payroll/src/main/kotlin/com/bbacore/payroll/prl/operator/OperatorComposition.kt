package com.bbacore.payroll.prl.operator

import com.bbacore.payroll.prl.PayrollRunService
import com.bbacore.payroll.prl.hr.PersonnelAnnexBuilder
import com.bbacore.payroll.prl.hr.PersonnelControl
import com.bbacore.payroll.prl.hr.RosterExclusion
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * What goes into the stamps of UC-PRL-091 (a card) and UC-PRL-092 (the operator report), and the one place that decides it.
 *
 * **Only what is on main today is hashed.** A card: the employee's computed lines and the monthly entry the computation read. The report: every
 * line of the run, the files the personnel roster leaves out and the personnel annex's fingerprint as it is built now. **RUN-4's deductions, ISR
 * rows and salary advances (UC-PRL-088..090) join these compositions when RUN-4 merges**, as the `D|`, `I|` and `S|` lines the use cases name
 * (before `E` in a card, before `A` in the report): that change is made here, in [cardLines] and [reportLines], and nowhere else; a card or a
 * report saved before it is stale, which is what it must be.
 */
@Component
internal class OperatorComposition(
    private val store: OperatorStore,
    private val control: PersonnelControl,
    private val annexes: PersonnelAnnexBuilder,
) {
    /** The lines of a card's stamp text. RUN-4 adds `D|`, `I|` and `S|` here. */
    private fun cardLines(
        runId: UUID,
        employeeId: UUID,
        lines: List<StampLine>,
        entry: StampEntry?,
    ): List<String> = OperatorStamps.cardLines(runId, employeeId, lines, entry)

    /** The stamp of every employee the run pays now, by labour file id. */
    fun cardStamps(run: PayrollRunService.Run): Map<UUID, String> {
        val entries = store.entries(run.periodId)
        return store
            .lines(run.id)
            .groupBy { it.employeeId }
            .mapValues { (employee, lines) -> OperatorStamps.sha256(cardLines(run.id, employee, lines, entries[employee])) }
    }

    /** The files the roster leaves out of [run] (BR-PRL-075), by employee id. */
    fun exclusions(run: PayrollRunService.Run): List<RosterExclusion> =
        control.roster(run.periodId, run.frequency).excluded.sortedBy { it.payrollEmployeeId.toString() }

    /** The text's lines of the report's stamp. RUN-4 adds `D|`, `I|` and `S|` here. */
    private fun reportLines(
        run: PayrollRunService.Run,
        lines: List<StampLine>,
        excluded: List<RosterExclusion>,
        annexFingerprint: String,
    ): List<String> =
        OperatorStamps.reportLines(run.id, run.kind.name, lines, excluded.map { it.payrollEmployeeId to it.reason }, annexFingerprint)

    /** The stamp of the report of [run] now. */
    fun reportStamp(run: PayrollRunService.Run): String =
        OperatorStamps.sha256(reportLines(run, store.lines(run.id), exclusions(run), annexes.build(run.id).fingerprint))
}
