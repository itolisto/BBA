package com.bbacore.payroll.prl.operator

import java.security.MessageDigest
import java.util.UUID

/** One line of a run as the stamps read it (`payroll_run_line`): the figures and the dimensions a check covers. */
internal class StampLine(
    val employeeId: UUID,
    val lineNo: Int,
    val concept: String,
    val quantity: Long?,
    val amount: Long,
    val branchId: UUID,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val adjustReason: String?,
    val salaryChanged: Boolean,
)

/**
 * The employee's live monthly entry of the run's period (UC-PRL-095): its id and [savedAtMicros], the microseconds since the epoch of its
 * `saved_at`, which only a save or a discard moves (its `version` also moves with the freeze, the integration and the thaw of a run).
 */
internal class StampEntry(
    val id: UUID,
    val savedAtMicros: Long,
)

/** One `payroll_run_deduction` row (RUN-4, UC-PRL-088) as the stamps read it: the typed figures and the instant they were saved. */
internal class StampDeduction(
    val employeeId: UUID,
    val judicialAmount: Long,
    val courtOrder: String?,
    val loanAmount: Long?,
    val loanReference: String?,
    val feeMode: String?,
    val feeAmount: Long?,
    val feeReference: String?,
    val savedAtMicros: Long,
)

/** One `payroll_run_isr_entry` row (RUN-4, UC-PRL-089): the operator's ISR or the choice of the rule's own, and when it was saved. */
internal class StampIsr(
    val employeeId: UUID,
    val mode: String,
    val amount: Long?,
    val reference: String?,
    val savedAtMicros: Long,
)

/** One decision of the run on a salary advance (RUN-4, UC-PRL-090), as the seam `SalaryAdvances` holds it now. */
internal class StampAdvance(
    val employeeId: UUID,
    val advanceId: UUID,
    val decision: String,
    val amount: Long,
    val reason: String?,
)

/**
 * UC-PRL-091 and UC-PRL-092, "The stamp (exact)": the canonical lines of a card's and of an operator report's stamp, and their SHA-256 (the
 * lowercase hexadecimal of the UTF-8 text, lines joined by `\n`, no trailing newline). A null value is `-`, a boolean `T` or `F`, and in a
 * text `\` is written `\\` and `|` `\|` (the conventions of UC-PRL-126's fingerprint). Pure functions of their arguments: what goes into them is
 * decided by [OperatorComposition].
 */
internal object OperatorStamps {
    private const val NONE = "-"

    private fun field(value: Any?): String =
        when (value) {
            null -> NONE
            is Boolean -> if (value) "T" else "F"
            else -> value.toString().replace("\\", "\\\\").replace("|", "\\|")
        }

    private fun line(vararg values: Any?): String = values.joinToString("|") { field(it) }

    fun sha256(lines: List<String>): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(lines.joinToString("\n").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** A line's text; [employee] only in the report's, [position] is the number the line carries. */
    private fun lineOf(
        l: StampLine,
        employee: UUID?,
        position: Int,
    ): String =
        line(
            *(
                listOf<Any?>("L") + listOfNotNull(employee) +
                    listOf(
                        position,
                        l.concept,
                        l.quantity,
                        l.amount,
                        l.branchId,
                        l.costCentreId,
                        l.businessLineId,
                        l.projectId,
                        l.adjustReason,
                        l.salaryChanged,
                    )
            ).toTypedArray(),
        )

    /**
     * The settlement's input lines of one employee, in the order a stamp holds them: their deduction row (`D`), their ISR entry (`I`), then
     * their decisions on salary advances (`S`) by advance id. `saved_at` is in the first two so that a save which changes nothing visible, or a
     * change back to the defaults, still moves the stamp (the run's own check, `PRL_DEDUCTION_CHANGED`, reads it the same way).
     */
    fun inputLines(
        deduction: StampDeduction?,
        isr: StampIsr?,
        advances: List<StampAdvance>,
    ): List<String> =
        listOfNotNull(
            deduction?.let {
                line(
                    "D",
                    it.employeeId,
                    it.judicialAmount,
                    it.courtOrder,
                    it.loanAmount,
                    it.loanReference,
                    it.feeMode,
                    it.feeAmount,
                    it.feeReference,
                    it.savedAtMicros,
                )
            },
            isr?.let { line("I", it.employeeId, it.mode, it.amount, it.reference, it.savedAtMicros) },
        ) +
            advances.sortedBy { it.advanceId.toString() }.map { line("S", it.employeeId, it.advanceId, it.decision, it.amount, it.reason) }

    /**
     * The card's lines: the employee's [lines] by line number, each numbered by its position among the employee's lines (1, 2, ...), never by
     * the run's `line_no`, which moves when another employee's lines change; then its [entry] (or `E|-|-`).
     */
    fun cardLines(
        runId: UUID,
        employeeId: UUID,
        lines: List<StampLine>,
        inputs: List<String>,
        entry: StampEntry?,
    ): List<String> =
        listOf(line("CARD1", runId, employeeId)) +
            lines.sortedBy { it.lineNo }.mapIndexed { i, l -> lineOf(l, null, i + 1) } +
            inputs +
            line("E", entry?.id, entry?.savedAtMicros)

    /** The report's lines: every line of the run by employee id (the id's text order, which is the database's) then line number, the excluded files by employee id, the employees' [inputLines] in the same id order, the annex's fingerprint. */
    fun reportLines(
        runId: UUID,
        runKind: String,
        lines: List<StampLine>,
        inputs: List<String>,
        excluded: List<Pair<UUID, String>>,
        annexFingerprint: String,
    ): List<String> =
        listOf(line("REPORT1", runId, runKind)) +
            lines.sortedWith(compareBy({ it.employeeId.toString() }, { it.lineNo })).map { lineOf(it, it.employeeId, it.lineNo) } +
            excluded.sortedBy { it.first.toString() }.map { line("X", it.first, it.second) } +
            inputs +
            line("A", annexFingerprint)
}
