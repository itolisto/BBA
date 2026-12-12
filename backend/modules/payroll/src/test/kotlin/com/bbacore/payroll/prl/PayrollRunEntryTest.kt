package com.bbacore.payroll.prl

import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `TC-PRL-022-05 the entry balances and a few projects stay under the cap`() {
        val groups = PayrollRunEntry.build(sums(5))
        assertEquals(groups.sumOf { it.debit }, groups.sumOf { it.credit })
        assertTrue(groups.size <= PayrollRunEntry.MAX_LINES)
    }

    @Test
    fun `TC-PRL-022-05 an entry over many projects passes the cap the service refuses`() {
        // One debit line per role and project: about 85 projects of a guard company reach 500 lines.
        val groups = PayrollRunEntry.build(sums(120))
        assertTrue(groups.size > PayrollRunEntry.MAX_LINES, "${groups.size} lines")
    }
}
