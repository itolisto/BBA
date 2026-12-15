package com.bbacore.sales.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.YearMonth

class StoreCreditDueCapTest {
    private fun due(
        no: Int,
        scheduled: Long,
        paid: Long = 0,
    ) = DueInstalment("SO", no, 4, YearMonth.of(2026, no), scheduled, paid)

    @Test
    fun `an invoice that owes more than is due keeps every instalment`() {
        val due = listOf(due(1, 10_000), due(2, 10_000))
        assertEquals(due, StoreCreditDue.cap(due, 30_000))
    }

    @Test
    fun `the instalments beyond the outstanding receivable are cut, the newest first`() {
        val cut = StoreCreditDue.cap(listOf(due(1, 10_000), due(2, 10_000), due(3, 10_000)), 14_000)
        assertEquals(listOf(10_000L, 4_000L), cut.map { it.left })
        assertEquals(listOf(1, 2), cut.map { it.no })
    }

    @Test
    fun `a paid invoice is cut to nothing`() {
        assertEquals(emptyList<DueInstalment>(), StoreCreditDue.cap(listOf(due(1, 10_000), due(2, 10_000, paid = 2_000)), 0))
    }
}
