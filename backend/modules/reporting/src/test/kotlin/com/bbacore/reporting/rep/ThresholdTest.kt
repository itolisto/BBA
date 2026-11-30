package com.bbacore.reporting.rep

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * BR-REP-006 and BR-REP-007 without the database: the basis points in integers rounded half away from zero, and each level at each
 * threshold's edge, decided on the rounded value (the API tests of the figures are TC-REP-003-04).
 */
class ThresholdTest {
    @Test
    fun `basis points round half away from zero on either sign, and a denominator of 0 or below is empty`() {
        assertEquals(6_667L, Threshold.basisPoints(2, 3))
        assertEquals(1L, Threshold.basisPoints(1, 20_000), "0.5 rounds up")
        assertEquals(-1L, Threshold.basisPoints(-1, 20_000), "-0.5 rounds away from zero")
        assertEquals(3L, Threshold.basisPoints(5, 20_000), "2.5 rounds up")
        assertEquals(-6_667L, Threshold.basisPoints(-2, 3))
        assertEquals(10_000L, Threshold.basisPoints(4_000_000_000_000_000L, 4_000_000_000_000_000L), "x 10 000 past a Long, exact")
        assertNull(Threshold.basisPoints(5, 0))
        assertNull(Threshold.basisPoints(5, -1))
    }

    @Test
    fun `each level at each threshold's edge`() {
        val edges =
            mapOf(
                Threshold.CURRENT_RATIO to (12_000L to 9_000L),
                Threshold.QUICK_RATIO to (8_500L to 6_500L),
                Threshold.GROSS_MARGIN to (2_000L to 1_200L),
                Threshold.NET_MARGIN to (1_000L to 500L),
            )
        edges.forEach { (threshold, pair) ->
            val (good, warning) = pair
            assertEquals(FigureLevel.GOOD, threshold.figure(good, 10_000).level, "$threshold at its first threshold")
            assertEquals(FigureLevel.WARNING, threshold.figure(good - 1, 10_000).level, "$threshold just below it")
            assertEquals(FigureLevel.WARNING, threshold.figure(warning, 10_000).level, "$threshold at its second threshold")
            assertEquals(FigureLevel.BAD, threshold.figure(warning - 1, 10_000).level, "$threshold just below it")
            assertEquals(Figure(null, null), threshold.figure(good, 0))
        }
        // 1.19995 rounds to 12 000 basis points, so the level is GOOD: decided on the rounded value the screen shows.
        assertEquals(Figure(12_000, FigureLevel.GOOD), Threshold.CURRENT_RATIO.figure(119_995, 100_000))
        assertEquals(Figure(11_999, FigureLevel.WARNING), Threshold.CURRENT_RATIO.figure(119_994, 100_000))
        assertEquals(Figure(-100, FigureLevel.BAD), Threshold.NET_MARGIN.figure(-1, 100))
    }
}
