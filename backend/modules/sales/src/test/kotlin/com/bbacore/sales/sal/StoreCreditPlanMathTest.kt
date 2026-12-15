package com.bbacore.sales.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.YearMonth

/** BR-SAL-046 (V270 build, track T-AR slice A1): the schedule of a plan, with no Spring and no database. */
class StoreCreditPlanMathTest {
    private val january = YearMonth.of(2027, 1)

    @Test
    fun `TC-SAL-049-01 Abarrotes fall due whole in the first month and Souvenirs in instalments with the remainder in the first ones`() {
        val lines = StoreCreditPlanMath.schedule(150_000, 100_001, 3, january)
        assertEquals(StoreCreditPlanMath.AB, lines.first().group)
        assertEquals(150_000, lines.first().amount)
        assertEquals(january, lines.first().month)
        val souvenirs = lines.filter { it.group == StoreCreditPlanMath.SO }
        assertEquals(listOf(33_334L, 33_334L, 33_333L), souvenirs.map { it.amount })
        assertEquals(listOf(january, january.plusMonths(1), january.plusMonths(2)), souvenirs.map { it.month })
        assertEquals(listOf(1, 2, 3), souvenirs.map { it.no })
        assertTrue(souvenirs.all { it.of == 3 })
        assertEquals(250_001L, lines.sumOf { it.amount })
    }

    @Test
    fun `TC-SAL-049-02 pending Souvenirs have no lines yet, and a zero line is left out`() {
        assertEquals(emptyList<ScheduledLine>(), StoreCreditPlanMath.schedule(0, 40_000, null, january))
        assertEquals(1, StoreCreditPlanMath.schedule(30_000, 40_000, null, january).size)
        assertEquals(
            listOf(1L, 1L),
            StoreCreditPlanMath.schedule(0, 2, 5, january).map { it.amount },
            "a cent split over 5 leaves two cents",
        )
        assertEquals(emptyList<ScheduledLine>(), StoreCreditPlanMath.schedule(0, 0, 4, january))
    }

    @Test
    fun `TC-SAL-049-01 the instalments always add up to the Souvenirs`() {
        for (amount in listOf(1L, 7L, 99_999L, 100_001L, 2_000_000L)) {
            for (n in listOf(1, 2, 3, 4, 6, 12, 120)) {
                assertEquals(amount, StoreCreditPlanMath.schedule(0, amount, n, january).sumOf { it.amount }, "$amount over $n")
            }
        }
    }
}
