package com.bbacore.reporting.rep

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/**
 * TC-REP-045-02 to TC-REP-045-09 on the pure function (BR-REP-035): the manual's trial, the basis points and their rounding, the fixed
 * amount's split by the largest remainder, the group rates, the exceptions, the overrides, the even spread and the limits.
 */
class BudgetSimulatorTest {
    private val account = UUID(0, 1)
    private val other = UUID(0, 2)
    private val costCenterOne = UUID(0, 11)
    private val costCenterTwo = UUID(0, 12)
    private val one = BudgetCell(account, null, null)
    private val allMonths = (1..12).toSet()

    private fun cell(
        accountId: UUID,
        costCenter: UUID? = null,
    ) = BudgetCell(accountId, costCenter, null)

    private fun flat(amount: Long) = List(12) { amount }

    private fun percent(
        rate: Long,
        months: Set<Int> = allMonths,
    ) = SimAdjustment(SimAdjustmentKind.PERCENT, rate, months)

    private fun fixed(
        amount: Long,
        months: Set<Int> = allMonths,
    ) = SimAdjustment(SimAdjustmentKind.FIXED, amount, months)

    private fun input(
        rows: List<SimRow>,
        adjustment: SimAdjustment = percent(0),
        spread: SimSpread = SimSpread.MONTHLY,
        groups: List<SimGroup> = emptyList(),
        exceptions: List<SimException> = emptyList(),
        overrides: List<SimOverride> = emptyList(),
    ) = SimInput(rows, adjustment, spread, groups, exceptions, overrides)

    private fun run(input: SimInput): List<List<Long>> = BudgetSimulator.simulate(input).map { it.months }

    private fun refused(input: SimInput): SimulationRefused = assertThrows<SimulationRefused> { BudgetSimulator.simulate(input) }

    private fun override(
        cell: BudgetCell,
        month: Int,
        amount: Long,
    ) = SimOverride(cell, month, amount)

    private fun exception(
        accountId: UUID,
        kind: SimExceptionKind,
        value: Long? = null,
        months: Set<Int> = allMonths,
        cells: List<BudgetCell>? = null,
        price: Long? = null,
        units: Long? = null,
    ) = SimException(accountId, cells, kind, value, price, units, months)

    @Test
    fun `TC-REP-045-02 the manual's trial`() {
        val rows = listOf(SimRow(one, flat(100_000)))
        val plain = run(input(rows, percent(500)))
        assertEquals(listOf(flat(105_000)), plain)
        assertEquals(1_260_000L, plain[0].sum())

        val august = run(input(rows, percent(500), overrides = listOf(override(one, 8, 120_000))))
        assertEquals(120_000L, august[0][7])
        assertEquals(1_275_000L, august[0].sum())

        assertEquals(1_260_000L, run(input(rows, percent(500)))[0].sum())

        val zero = run(input(rows, percent(500), overrides = listOf(override(one, 8, 0))))
        assertEquals(1_155_000L, zero[0].sum())
    }

    @Test
    fun `TC-REP-045-03 basis points are rounded half away from zero`() {
        val rows = listOf(SimRow(one, listOf(1_001L, 1_010L, -1_001L, -1_010L) + List(8) { 0L }))
        assertEquals(listOf(1_051L, 1_061L, -1_051L, -1_061L), run(input(rows, percent(500)))[0].take(4))
        assertEquals(listOf(951L, 960L, -951L, -960L), run(input(rows, percent(-500)))[0].take(4))
        assertEquals(List(12) { 0L }, run(input(rows, percent(-10_000)))[0])
        assertEquals(11_011L, run(input(rows, percent(100_000)))[0][0])
        assertEquals("RATE_RANGE", refused(input(rows, percent(100_001))).reason)
        assertEquals("RATE_RANGE", refused(input(rows, percent(-10_001))).reason)
    }

    @Test
    fun `TC-REP-045-04 a fixed amount is split by the largest remainder`() {
        val first = cell(account, costCenterOne)
        val second = cell(account, costCenterTwo)
        // January 300 and 100; February weights 100 and 200; March zeros (equal weights). Account B has one cell of 50 in January.
        val rows =
            listOf(
                SimRow(first, listOf(300L, 100L) + List(10) { 0L }),
                SimRow(second, listOf(100L, 200L) + List(10) { 0L }),
                SimRow(cell(other), listOf(50L) + List(11) { 0L }),
            )
        val result = run(input(rows, fixed(10, setOf(1, 2, 3))))
        assertEquals(listOf(308L, 103L, 5L), result[0].take(3))
        assertEquals(listOf(102L, 207L, 5L), result[1].take(3))
        assertEquals(listOf(60L, 10L, 10L), result[2].take(3))

        // 5 over month 3 alone: weights all 0, so equal: 2.5 each, the cent to the first in the order.
        val third = run(input(rows, fixed(5, setOf(3))))
        assertEquals(3L, third[0][2])
        assertEquals(2L, third[1][2])

        // -10 over January: the shares of 10 are 8 and 2, subtracted.
        val negative = run(input(rows, fixed(-10, setOf(1))))
        assertEquals(292L, negative[0][0])
        assertEquals(98L, negative[1][0])

        // The order the rows are sent in does not change the result.
        val reversed = run(input(rows.reversed(), fixed(10, setOf(1, 2, 3))))
        assertEquals(listOf(308L, 103L, 5L), reversed[2].take(3))
        assertEquals(listOf(102L, 207L, 5L), reversed[1].take(3))
    }

    @Test
    fun `TC-REP-045-05 group rates compute from the base, one group per cell, at most their limits`() {
        val cells = (1..21).map { cell(UUID(1, it.toLong())) }
        val rows = cells.map { SimRow(it, flat(1_000)) }
        val general = percent(500, (1..6).toSet())
        val grouped = run(input(rows, general, groups = listOf(SimGroup(listOf(cells[0]), 1_000))))
        assertEquals(flat(1_100).take(6) + flat(1_000).take(6), grouped[0])
        assertEquals(flat(1_050).take(6) + flat(1_000).take(6), grouped[1])

        val twenty = (0 until 20).map { SimGroup(listOf(cells[it]), 1_000) }
        assertEquals(21, run(input(rows, general, groups = twenty)).size)

        val twice = refused(input(rows, general, groups = listOf(SimGroup(listOf(cells[0]), 100), SimGroup(listOf(cells[0]), 200))))
        assertEquals("GROUP_OVERLAP", twice.reason)
        assertEquals(1, twice.index)
        assertEquals(cells[0], twice.cell)

        val empty = refused(input(rows, general, groups = listOf(SimGroup(emptyList(), 100))))
        assertEquals("EMPTY", empty.reason)
        assertEquals(0, empty.index)
    }

    @Test
    fun `TC-REP-045-06 exceptions replace the general result of their cells and months, and never overlap`() {
        val first = cell(account, costCenterOne)
        val second = cell(account, costCenterTwo)
        val rows = listOf(SimRow(first, flat(300)), SimRow(second, flat(100)))
        val general = percent(500)

        val minus = run(input(rows, general, exceptions = listOf(exception(account, SimExceptionKind.PERCENT, -1_000, setOf(3, 4)))))
        assertEquals(listOf(315L, 315L, 270L, 270L, 315L), minus[0].take(5))
        assertEquals(listOf(105L, 105L, 90L, 90L, 105L), minus[1].take(5))

        val priced = exception(account, SimExceptionKind.PRICE, months = setOf(5), price = 333, units = 1_500)
        val price = run(input(rows, general, exceptions = listOf(priced)))
        assertEquals(375L, price[0][4])
        assertEquals(125L, price[1][4])
        assertEquals(315L, price[0][5])

        val fixedException = run(input(rows, general, exceptions = listOf(exception(account, SimExceptionKind.FIXED, 40, setOf(2)))))
        assertEquals(330L, fixedException[0][1])
        assertEquals(110L, fixedException[1][1])

        val onlyFirst =
            run(
                input(
                    rows,
                    general,
                    exceptions = listOf(exception(account, SimExceptionKind.PERCENT, 0, setOf(1), cells = listOf(first))),
                ),
            )
        assertEquals(300L, onlyFirst[0][0])
        assertEquals(105L, onlyFirst[1][0])

        val overlap =
            refused(
                input(
                    rows,
                    general,
                    exceptions =
                        listOf(
                            exception(account, SimExceptionKind.PERCENT, 0, setOf(3)),
                            exception(account, SimExceptionKind.PERCENT, 100, setOf(3, 4)),
                        ),
                ),
            )
        assertEquals("EXCEPTION_OVERLAP", overlap.reason)
        assertEquals(1, overlap.index)
        assertEquals(3, overlap.month)

        val partial =
            refused(
                input(
                    rows,
                    general,
                    exceptions =
                        listOf(
                            exception(account, SimExceptionKind.PERCENT, 0, setOf(3), cells = listOf(first)),
                            exception(account, SimExceptionKind.PERCENT, 100, setOf(3, 4)),
                        ),
                ),
            )
        assertEquals("EXCEPTION_OVERLAP", partial.reason)
        assertEquals(3, partial.month)

        val none = refused(input(rows, general, exceptions = listOf(exception(other, SimExceptionKind.PERCENT, 0))))
        assertEquals("EMPTY", none.reason)
        assertEquals(0, none.index)
    }

    @Test
    fun `TC-REP-045-07 the final overrides win, one per cell and month, within the limit`() {
        val rows = listOf(SimRow(one, flat(1_000)))
        val winner =
            run(
                input(
                    rows,
                    percent(500),
                    groups = listOf(SimGroup(listOf(one), 1_000)),
                    exceptions = listOf(exception(account, SimExceptionKind.PERCENT, -1_000, setOf(2))),
                    overrides = listOf(override(one, 2, 7)),
                ),
            )
        assertEquals(7L, winner[0][1])
        assertEquals(1_100L, winner[0][0])

        val twice = refused(input(rows, overrides = listOf(override(one, 2, 1), override(one, 2, 2))))
        assertEquals("OVERRIDE_DUPLICATE", twice.reason)
        assertEquals(1, twice.index)
        assertEquals(2, twice.month)

        assertEquals("AMOUNT_RANGE", refused(input(rows, overrides = listOf(override(one, 1, 30_000_000_001)))).reason)
        assertEquals(-30_000_000_000L, run(input(rows, overrides = listOf(override(one, 1, -30_000_000_000))))[0][0])
    }

    @Test
    fun `TC-REP-045-08 the even spread keeps the rest in December and needs the whole year`() {
        val positive = SimRow(one, List(11) { 90_909L } + 4L)
        val negative = SimRow(cell(other), List(11) { -90_909L } + -4L)
        val rows = listOf(positive, negative)
        val spread = run(input(rows, percent(0), SimSpread.EVEN))
        assertEquals(List(11) { 83_333L } + 83_340L, spread[0])
        assertEquals(List(11) { -83_333L } + -83_340L, spread[1])
        assertEquals(1_000_003L, spread[0].sum())

        val raised = run(input(rows, percent(500), SimSpread.EVEN))
        assertEquals(List(11) { 87_500L } + 87_503L, raised[0])
        assertEquals(1_050_003L, raised[0].sum())

        assertEquals("EVEN_NEEDS_YEAR", refused(input(rows, percent(0, (1..11).toSet()), SimSpread.EVEN)).reason)

        val withFixed = run(input(rows, fixed(120), SimSpread.EVEN))
        assertEquals(List(11) { 83_453L } + 83_460L, withFixed[0])
    }

    @Test
    fun `TC-REP-045-09 every month stays within the monthly limit`() {
        val rows = listOf(SimRow(one, List(11) { 0L } + 29_999_999_999L), SimRow(cell(other), flat(0)))
        val over = refused(input(rows, percent(1)))
        assertEquals("AMOUNT_RANGE", over.reason)
        assertEquals(12, over.month)
        assertEquals(one, over.cell)

        assertEquals(30_000_000_000L, run(input(listOf(SimRow(cell(other), flat(0))), fixed(30_000_000_000, setOf(1))))[0][0])
        val tooMuch = refused(input(listOf(SimRow(cell(other), flat(0))), fixed(30_000_000_001, setOf(1))))
        assertEquals("AMOUNT_RANGE", tooMuch.reason)
        assertNull(tooMuch.cell)
        assertEquals(-30_000_000_000L, run(input(listOf(SimRow(cell(other), flat(0))), fixed(-30_000_000_000, setOf(1))))[0][0])
    }

    @Test
    fun `TC-REP-045-10 nothing to simulate, and the first failure of the order wins`() {
        assertEquals("EMPTY", refused(input(emptyList())).reason)
        val rows = listOf(SimRow(one, flat(10)))
        // A rate out of range comes before an amount out of range, an amount before an overlap.
        val both =
            refused(
                input(
                    rows,
                    percent(200_000),
                    overrides = listOf(override(one, 1, 30_000_000_001), override(one, 1, 1)),
                ),
            )
        assertEquals("RATE_RANGE", both.reason)
        val amountFirst = refused(input(rows, overrides = listOf(override(one, 1, 30_000_000_001), override(one, 1, 1))))
        assertEquals("AMOUNT_RANGE", amountFirst.reason)
    }
}
