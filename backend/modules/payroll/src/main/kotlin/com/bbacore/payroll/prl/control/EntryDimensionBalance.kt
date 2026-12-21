package com.bbacore.payroll.prl.control

import com.bbacore.payroll.prl.EntryPreviewLine
import io.swagger.v3.oas.annotations.media.Schema
import java.util.UUID

/** UC-PRL-019, UC-PRL-093: the entry a run's readout counts a line in: `PROV` for the provisions, `NOM` for every other line. */
internal enum class EntryDocument { NOM, PROV }

/** UC-PRL-019 (V3-C11): the net of one branch x cost centre x business line x project tuple of the NOM or the PROV, in cents. */
internal data class EntryDimensionRow(
    val document: EntryDocument,
    val branchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val debit: Long,
    val credit: Long,
    @field:Schema(description = "`debit` less `credit`")
    val net: Long,
    @field:Schema(description = "`net` is 0")
    val balanced: Boolean,
)

/**
 * UC-PRL-019, UC-PRL-093 (T-PRL-RUN RUN-5, V3-C11): the four-dimension readout of the entry a run would post. It is a pure function of the
 * lines of the preview, adds no posting code and refuses nothing: BR-PRL-041 stays per business line x cost centre pair. A tuple that
 * does not net is flagged: until the proportional split of a guard's lines by project is built (RUN-5 stage 3), a guard whose salary is
 * split by project shows a debit-only tuple and a credit-heavy tuple with no project, while its pair nets.
 */
internal object EntryDimensionBalance {
    /** The provisions' expense: the debit side of these roles is the PROV; every other debit is the NOM. */
    private val PROVISION_EXPENSE = setOf("PAYROLL_AGUINALDO", "PAYROLL_BONO14", "PAYROLL_SEVERANCE", "PAYROLL_VACATION")

    /** The provisions' liability: the credit side of these roles is the PROV; a debit to one is a vacation taken or a benefit paid (NOM). */
    private val PROVISION_LIABILITY = setOf("PROVISION_AGUINALDO", "PROVISION_BONO14", "PROVISION_SEVERANCE", "PROVISION_VACATION")

    /** The document a line of [role] on one side belongs to. */
    fun documentOf(
        role: String,
        credit: Boolean,
    ): EntryDocument =
        if ((!credit && role in PROVISION_EXPENSE) || (credit && role in PROVISION_LIABILITY)) EntryDocument.PROV else EntryDocument.NOM

    private data class Key(
        val document: EntryDocument,
        val branchId: UUID?,
        val costCentreId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
    )

    /** The rows of [lines], the NOM first, then by branch, cost centre, business line and project (a missing one last). */
    fun of(lines: List<EntryPreviewLine>): List<EntryDimensionRow> {
        val debits = LinkedHashMap<Key, Long>()
        val credits = LinkedHashMap<Key, Long>()
        for (line in lines) {
            if (line.debit != 0L) {
                debits.merge(key(line, credit = false), line.debit, Long::plus)
            }
            if (line.credit != 0L) {
                credits.merge(key(line, credit = true), line.credit, Long::plus)
            }
        }
        return (debits.keys + credits.keys)
            .distinct()
            .sortedWith(
                compareBy<Key> { it.document }
                    .thenBy(nullsLast()) { it.branchId?.toString() }
                    .thenBy(nullsLast()) { it.costCentreId?.toString() }
                    .thenBy(nullsLast()) { it.businessLineId?.toString() }
                    .thenBy(nullsLast()) { it.projectId?.toString() },
            ).map { key ->
                val debit = debits[key] ?: 0L
                val credit = credits[key] ?: 0L
                EntryDimensionRow(
                    document = key.document,
                    branchId = key.branchId,
                    costCenterId = key.costCentreId,
                    businessLineId = key.businessLineId,
                    projectId = key.projectId,
                    debit = debit,
                    credit = credit,
                    net = debit - credit,
                    balanced = debit == credit,
                )
            }
    }

    private fun key(
        line: EntryPreviewLine,
        credit: Boolean,
    ) = Key(documentOf(line.role, credit), line.branchId, line.costCenterId, line.businessLineId, line.projectId)

    /** True when every row nets (an empty readout does). */
    fun balanced(rows: List<EntryDimensionRow>): Boolean = rows.all { it.balanced }
}
