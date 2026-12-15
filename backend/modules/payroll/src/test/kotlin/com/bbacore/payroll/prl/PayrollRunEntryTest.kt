package com.bbacore.payroll.prl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/** BR-PRL-031: the entry PL's lines, one per role and dimensions, and the 500-line cap that `PRL_ENTRY_TOO_LARGE` answers. */
class PayrollRunEntryTest {
    private val branch = UUID.randomUUID()

    private fun sums(projects: Int): List<ConceptSum> =
        (1..projects).flatMap {
            val project = UUID.randomUUID()
            listOf("SALARIO", "IGSS_PATRONAL", "PROVISION_AGUINALDO", "PROVISION_BONO14", "PROVISION_SEVERANCE", "PROVISION_VACATION")
                .map { concept -> ConceptSum(concept, branch, null, null, project, 10_000) } +
                ConceptSum("IGSS_LABORAL", branch, null, null, project, 1_000)
        }

    @Test
    fun `TC-PRL-049-04 the entry balances and a few projects stay under the cap`() {
        val groups = PayrollRunEntry.build(sums(5))
        assertEquals(groups.sumOf { it.debit }, groups.sumOf { it.credit })
        assertTrue(groups.size <= PayrollRunEntry.MAX_LINES)
    }

    @Test
    fun `TC-PRL-049-04 an entry over many projects passes the cap the service refuses`() {
        // One debit line per role and project: about 85 projects of a guard company reach 500 lines.
        val groups = PayrollRunEntry.build(sums(120))
        assertTrue(groups.size > PayrollRunEntry.MAX_LINES, "${groups.size} lines")
    }

    private val costCentreA = UUID.randomUUID()
    private val lineA = UUID.randomUUID()
    private val costCentreB = UUID.randomUUID()
    private val lineB = UUID.randomUUID()

    private fun onPair(
        concept: String,
        amount: Long,
        costCentre: UUID,
        line: UUID,
    ) = ConceptSum(concept, branch, costCentre, line, null, amount)

    @Test
    fun `TC-PRL-049-12 every pair of business line and cost centre nets, a store deduction and an advance netted counted on the file's pair`() {
        val sums =
            listOf(
                // Pair A: a salary, its IGSS, an advance netted and a store deduction (the sale's receivable credit counts here).
                onPair("SALARIO", 500_000, costCentreA, lineA),
                onPair("IGSS_LABORAL", 24_150, costCentreA, lineA),
                onPair("ANTICIPO_APLICADO", 250_000, costCentreA, lineA),
                onPair("DESCUENTO_TIENDA", 30_000, costCentreA, lineA),
                onPair("IGSS_PATRONAL", 53_350, costCentreA, lineA),
                onPair("PROVISION_AGUINALDO", 41_667, costCentreA, lineA),
                // Pair B: a salary alone.
                onPair("SALARIO", 400_228, costCentreB, lineB),
                onPair("IGSS_LABORAL", 19_331, costCentreB, lineB),
            )
        val groups = PayrollRunEntry.build(sums)
        assertEquals(emptyMap<Any, Long>(), PayrollRunEntry.unbalancedPairs(sums, groups))
        PayrollRunEntry.checkPairs(sums, groups)
        // The advance netted clears PAYROLL_ADVANCES, the role of the advance's payment (BR-PRL-031).
        assertEquals(250_000, groups.filter { it.role == "PAYROLL_ADVANCES" }.sumOf { it.credit })
        assertEquals(groups.sumOf { it.debit }, groups.sumOf { it.credit })
    }

    @Test
    fun `TC-PRL-049-12 a pair that does not net is an internal error, never a refusal for the user`() {
        val sums = listOf(onPair("SALARIO", 100_000, costCentreA, lineA), onPair("SALARIO", 50_000, costCentreB, lineB))
        val groups = PayrollRunEntry.build(sums)
        // A credit moved to the other pair (a defect of the lines' dimensions, or of the entry's build).
        val skewed =
            groups.map {
                if (it.credit > 0 && it.costCentreId == costCentreA) {
                    EntryGroup(it.role, it.debit, it.credit, it.branchId, costCentreB, lineB, it.projectId, it.accountId)
                } else {
                    it
                }
            }
        assertEquals(setOf(costCentreA to lineA, costCentreB to lineB), PayrollRunEntry.unbalancedPairs(sums, skewed).keys.toSet())
        assertThrows(IllegalStateException::class.java) { PayrollRunEntry.checkPairs(sums, skewed) }
    }
}
