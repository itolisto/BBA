package com.bbacore.sales.bil

import com.bbacore.partners.api.ContractLineRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** BR-BIL-001, BR-BIL-003, BR-BIL-007, BR-BIL-008, BR-SAL-005: batch billing's arithmetic, with no Spring and no database. */
class BillingMathTest {
    private val november = YearMonth.of(2026, 11)

    private fun line(
        number: Int,
        kind: String = ContractLineRef.PUESTO,
        monthly: Long? = 360_000,
        quantity: Long? = null,
        from: LocalDate? = null,
        to: LocalDate? = null,
    ) = ContractLineRef(
        id = UUID.randomUUID(),
        contractId = UUID(0, 1),
        customerId = UUID(0, 2),
        customerCode = "CLI-1",
        customerSegment = ContractLineRef.INSTITUCIONAL,
        contractReference = "CT-1",
        number = number,
        kind = kind,
        productId = UUID(0, 3),
        description = "Puesto $number",
        schedule = "24x24",
        shiftHours = if (kind == ContractLineRef.PUESTO) 24_000 else null,
        monthlyHours = if (kind == ContractLineRef.PUESTO) monthly else null,
        quantity = quantity,
        validFrom = from,
        validTo = to,
        contractValidFrom = null,
        contractValidTo = null,
        projectId = null,
        frequency = Frequency.QUINCENAL,
        branchId = null,
    )

    @Test
    fun `the periods and their description (BR-BIL-003, BR-BIL-008)`() {
        val q1 = BillingPeriod.of(november, Half.Q1)
        val q2 = BillingPeriod.of(november, Half.Q2)
        val month = BillingPeriod.of(YearMonth.of(2027, 2), null)
        assertEquals(LocalDate.of(2026, 11, 1) to LocalDate.of(2026, 11, 15), q1.start to q1.end)
        assertEquals(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 11, 30), q2.start to q2.end)
        assertEquals(LocalDate.of(2027, 2, 1) to LocalDate.of(2027, 2, 28), month.start to month.end)
        assertEquals(Frequency.MENSUAL, month.frequency)
        assertEquals("Servicios de seguridad 01/11/2026 al 15/11/2026 · CT-1", q1.description("CT-1"))
        assertEquals(200, q1.description("R".repeat(300)).length)
        assertEquals(q2, BillingPeriod.stored(q2.start, q2.end))
        assertEquals(month, BillingPeriod.stored(month.start, month.end))
    }

    @Test
    fun `half up, contracted hours and amounts (BR-BIL-001, BR-BIL-008)`() {
        assertEquals(2L, BillingMath.halfUp(3, 2))
        assertEquals(1L, BillingMath.halfUp(5, 4))
        assertEquals(180_000L, BillingMath.contracted(360_000, BillingPeriod.of(november, Half.Q1)))
        // An odd number of thousandths halves up.
        assertEquals(180_001L, BillingMath.contracted(360_001, BillingPeriod.of(november, Half.Q2)))
        assertEquals(360_000L, BillingMath.contracted(360_000, BillingPeriod.of(november, null)))
        // 180 h at Q102.57 an hour is Q18 462.60; 0.5 cent rounds up.
        assertEquals(1_846_260L, BillingMath.amount(180_000, 10_257))
        assertEquals(1L, BillingMath.amount(500, 1))
        assertEquals(0L, BillingMath.amount(499, 1))
    }

    @Test
    fun `IVA backed out of the amount, or none when exempt (BR-SAL-005)`() {
        val (base, vat) = BillingMath.split(1_120_000, 1_200, exempt = false)
        assertEquals(1_000_000L to 120_000L, base to vat)
        val (b2, v2) = BillingMath.split(1_846_261, 1_200, exempt = false)
        assertEquals(1_846_261L, b2 + v2)
        assertEquals(1_648_447L, b2)
        assertEquals(1_846_261L to 0L, BillingMath.split(1_846_261, 1_200, exempt = true))
    }

    @Test
    fun `the extras' bound (BR-BIL-007)`() {
        assertEquals(10_000L, BillingMath.extrasBound(12_000, 190_000, 180_000))
        assertEquals(0L, BillingMath.extrasBound(8_000, 150_000, 180_000))
        assertEquals(8_000L, BillingMath.extrasBound(8_000, 200_000, 180_000))
    }

    @Test
    fun `a contract's lines - posts, a rental, then the extras (TC-BIL-004-02, TC-BIL-004-03)`() {
        val period = BillingPeriod.of(november, Half.Q1)
        val a = line(1)
        val b = line(2)
        val rental = line(3, kind = ContractLineRef.RENTA, quantity = 2_000)
        val rates = mapOf(a.id to 10_257L, b.id to 10_000L, rental.id to 45_000L)
        val lines =
            BillingMath.lines(
                period,
                listOf(rental, b, a),
                rates,
                mapOf(a.id to PostHours(190_000, 20_000), b.id to PostHours(150_000, 0)),
                mapOf(a.id to 12_000L, b.id to 8_000L),
                1_200,
                exempt = false,
            )
        assertEquals(listOf(1, 2, 3, 4), lines.map { it.lineNo })
        assertEquals(listOf(a.id, b.id, rental.id, a.id), lines.map { it.contractLineId })
        assertEquals(
            listOf(BillLineKind.PUESTO, BillLineKind.PUESTO, BillLineKind.RENTA, BillLineKind.ADICIONAL),
            lines.map { it.kind },
        )
        assertEquals(listOf(180_000L, 150_000L, 2_000L, 10_000L), lines.map { it.billableHours })
        assertEquals(listOf(180_000L, 180_000L, null, 180_000L), lines.map { it.contractedHours })
        assertEquals(20_000L, lines[0].reliefHours)
        assertNull(lines[2].verifiedHours)
        assertEquals(12_000L, lines[3].extraHours)
        assertEquals(listOf(1_846_260L, 1_500_000L, 90_000L, 102_570L), lines.map { it.amount })
        lines.forEach { assertEquals(it.amount, it.base + it.vat) }
        // A post with no hours bills nothing but keeps its line; with no extras beyond the contract no extras line is written.
        val none = BillingMath.lines(period, listOf(a), rates, emptyMap(), mapOf(a.id to 5_000L), 1_200, exempt = true)
        assertEquals(1, none.size)
        assertEquals(0L, none.single().billableHours)
        assertEquals(0L, none.single().vat)
    }

    @Test
    fun `in force over a period, and the coverage (UC-BIL-012)`() {
        val period = BillingPeriod.of(november, Half.Q2)
        assertTrue(BillingMath.inForceOver(line(1, to = LocalDate.of(2026, 11, 16)), period))
        assertFalse(BillingMath.inForceOver(line(1, to = LocalDate.of(2026, 11, 15)), period))
        assertFalse(BillingMath.inForceOver(line(1, from = LocalDate.of(2026, 12, 1)), period))
        assertEquals(180_000L, BillingMath.prorated(360_000, 15, 30))
        assertEquals(174_194L, BillingMath.prorated(360_000, 15, 31))
        assertEquals(10_556L, BillingMath.coverageBp(190_000, 180_000))
        assertNull(BillingMath.coverageBp(10_000, 0))
    }
}
