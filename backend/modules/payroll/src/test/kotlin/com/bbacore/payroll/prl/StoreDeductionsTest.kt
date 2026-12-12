package com.bbacore.payroll.prl

import com.bbacore.payroll.api.StoreInstalment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/** BR-PRL-034 (slice 20f): what an employee's pay leaves for the store instalments, with no Spring and no database. */
class StoreDeductionsTest {
    private fun due(vararg amounts: Long) = amounts.map { StoreInstalment(UUID.randomUUID(), "E-1", it) }

    @Test
    fun `TC-PRL-022-20F every instalment fits in a large pay`() {
        val got = StoreDeductions.allocate(100_000, due(20_000, 30_000))
        assertEquals(listOf(20_000L, 30_000L), got.map { it.amount })
    }

    @Test
    fun `TC-PRL-022-20F the instalment that does not fit is shortened and the rest wait`() {
        val a = due(20_000, 30_000, 10_000)
        val got = StoreDeductions.allocate(35_000, a)
        assertEquals(listOf(20_000L, 15_000L), got.map { it.amount })
        assertEquals(a.take(2).map { it.saleId }, got.map { it.saleId }, "the sales' order is kept")
    }

    @Test
    fun `TC-PRL-022-20F no pay left, no deduction and net never below zero`() {
        assertTrue(StoreDeductions.allocate(0, due(10_000)).isEmpty())
        assertTrue(StoreDeductions.allocate(-500, due(10_000)).isEmpty())
        assertTrue(StoreDeductions.allocate(10_000, emptyList()).isEmpty())
    }
}
