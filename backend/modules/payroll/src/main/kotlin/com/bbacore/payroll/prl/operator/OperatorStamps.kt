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
     * The card's lines: the employee's [lines] by line number, each numbered by its position among the employee's lines (1, 2, ...), never by
     * the run's `line_no`, which moves when another employee's lines change; then its [entry] (or `E|-|-`).
     */
    fun cardLines(
        runId: UUID,
        employeeId: UUID,
        lines: List<StampLine>,
        entry: StampEntry?,
    ): List<String> =
        listOf(line("CARD1", runId, employeeId)) +
            lines.sortedBy { it.lineNo }.mapIndexed { i, l -> lineOf(l, null, i + 1) } +
            line("E", entry?.id, entry?.savedAtMicros)

    /** The report's lines: every line of the run by employee id (the id's text order, which is the database's) then line number, the excluded files by employee id, the annex's fingerprint. */
    fun reportLines(
        runId: UUID,
        runKind: String,
        lines: List<StampLine>,
        excluded: List<Pair<UUID, String>>,
        annexFingerprint: String,
    ): List<String> =
        listOf(line("REPORT1", runId, runKind)) +
            lines.sortedWith(compareBy({ it.employeeId.toString() }, { it.lineNo })).map { lineOf(it, it.employeeId, it.lineNo) } +
            excluded.sortedBy { it.first.toString() }.map { line("X", it.first, it.second) } +
            line("A", annexFingerprint)
}
