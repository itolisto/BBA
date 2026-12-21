package com.bbacore.payroll.prl.control

import com.bbacore.payroll.prl.EntryPreviewLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/** UC-PRL-019, UC-PRL-093 (V3-C11): the four-dimension readout is a pure function of the preview's lines. */
class EntryDimensionBalanceTest {
    private val branch = UUID.fromString("00000000-0000-7000-8000-000000000001")
    private val centre = UUID.fromString("00000000-0000-7000-8000-000000000002")
    private val line = UUID.fromString("00000000-0000-7000-8000-000000000003")
    private val northProject = UUID.fromString("00000000-0000-7000-8000-000000000004")
    private val southProject = UUID.fromString("00000000-0000-7000-8000-000000000005")

    private fun debit(
        role: String,
        amount: Long,
        project: UUID? = null,
    ) = EntryPreviewLine(role, null, amount, 0, branch, centre, line, project)

    private fun credit(
        role: String,
        amount: Long,
    ) = EntryPreviewLine(role, null, 0, amount, branch, centre, line, null)

    @Test
    fun `TC-PRL-019-30 an entry with no project nets for the NOM and the PROV, the NOM first`() {
        val rows =
            EntryDimensionBalance.of(
                listOf(
                    debit("PAYROLL_SALARIES", 400_228),
                    debit("PAYROLL_EMPLOYER_CONTRIBUTIONS", 50_708),
                    debit("PAYROLL_SEVERANCE", 38_911),
                    credit("SALARIES_PAYABLE", 380_897),
                    credit("IGSS_EMPLOYEE_PAYABLE", 19_331),
                    credit("IGSS_EMPLOYER_PAYABLE", 50_708),
                    credit("PROVISION_SEVERANCE", 38_911),
                ),
            )
        assertEquals(listOf(EntryDocument.NOM, EntryDocument.PROV), rows.map { it.document })
        assertEquals(listOf(451_589L, 38_911L), rows.map { it.debit })
        assertEquals(listOf(451_589L, 38_911L), rows.map { it.credit })
        assertTrue(rows.all { it.balanced && it.net == 0L && it.projectId == null })
        assertTrue(EntryDimensionBalance.balanced(rows))
    }

    @Test
    fun `a provision's role is the PROV on its own side only, a debit to a provision is the NOM`() {
        assertEquals(EntryDocument.PROV, EntryDimensionBalance.documentOf("PAYROLL_VACATION", credit = false))
        assertEquals(EntryDocument.PROV, EntryDimensionBalance.documentOf("PROVISION_BONO14", credit = true))
        // A vacation taken or a benefit paid debits the liability: the NOM.
        assertEquals(EntryDocument.NOM, EntryDimensionBalance.documentOf("PROVISION_VACATION", credit = false))
        assertEquals(EntryDocument.NOM, EntryDimensionBalance.documentOf("PROVISION_AGUINALDO", credit = false))
        assertEquals(EntryDocument.NOM, EntryDimensionBalance.documentOf("SALARIES_PAYABLE", credit = true))
        assertEquals(EntryDocument.NOM, EntryDimensionBalance.documentOf("PAYROLL_SALARIES", credit = false))
    }

    @Test
    fun `TC-PRL-019-31 a guard split by two projects shows its project tuples unbalanced while the pair nets`() {
        val rows =
            EntryDimensionBalance.of(
                listOf(
                    debit("PAYROLL_SALARIES", 300_000, project = northProject),
                    debit("PAYROLL_SALARIES", 100_000, project = southProject),
                    credit("SALARIES_PAYABLE", 380_000),
                    credit("IGSS_EMPLOYEE_PAYABLE", 20_000),
                ),
            )
        // The debit carries the project, the credits do not: three tuples, none of the two project ones nets.
        assertEquals(3, rows.size)
        assertEquals(listOf(northProject, southProject, null), rows.map { it.projectId })
        assertEquals(listOf(300_000L, 100_000L, -400_000L), rows.map { it.net })
        assertEquals(listOf(false, false, false), rows.map { it.balanced })
        assertFalse(EntryDimensionBalance.balanced(rows))
        // The pair as a whole nets (BR-PRL-041): the readout adds up to 0.
        assertEquals(0L, rows.sumOf { it.net })
    }

    @Test
    fun `an empty preview is balanced and rows sort by branch, cost centre, business line, project with a missing one last`() {
        assertTrue(EntryDimensionBalance.balanced(EntryDimensionBalance.of(emptyList())))
        val other = UUID.fromString("00000000-0000-7000-8000-000000000009")
        val rows =
            EntryDimensionBalance.of(
                listOf(
                    EntryPreviewLine("PAYROLL_SALARIES", null, 10, 0, other, centre, line, null),
                    EntryPreviewLine("PAYROLL_SALARIES", null, 10, 0, branch, centre, line, null),
                    EntryPreviewLine("PAYROLL_SALARIES", null, 10, 0, branch, centre, line, northProject),
                ),
            )
        assertEquals(listOf(branch to northProject, branch to null, other to null), rows.map { it.branchId to it.projectId })
    }
}
