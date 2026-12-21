package com.bbacore.association.aso

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath

/**
 * UC-ASO-086 (the HR deduction summary of a month) (T-ASOC S6 stage 2; BR-ASO-026). Lots are made through their own endpoints, as the
 * applying tests do. Every person and member is invented ("Asociado demo N", `example.test`).
 */
internal class AssociationDeductionSummaryApiTest : AssociationLotApiBase() {
    private fun Org.summary(
        query: String,
        by: Person = lotReader,
    ): ResultActions = by.client.get("$lots/summary$query")

    private fun Org.loans(count: Int) = List(count) { live(daysAgo = 40) }

    @Test
    fun `TC-ASO-086-01 an applied lot`() {
        val org = Org()
        val loans = org.loans(3)
        val short = loans[1]
        val zero = loans[2]
        val month = monthOf(loans[0])
        val id = org.sent(month)
        val what =
            mapOf(
                short.number to Deducted(short.plan[0].payment - 20_000, "Descuento parcial en planilla"),
                zero.number to Deducted(0, "Sin descuento en la planilla"),
            )
        val (_, total) = org.returned(id, what)
        org.apply(id, total).ok()
        val answer = org.summary("?month=$month").ok()
        assertEquals(month, answer.read<String>("$.month"))
        val lot = answer.read<List<Map<String, Any>>>("$.lots").single()
        assertEquals("APLICADO", lot["status"])
        assertEquals("APPLIED", lot["source"])
        assertEquals(id, lot["id"])
        val rows = lot["rows"] as List<Map<String, Any>>
        // Ordered by the member's code, then the loan's number.
        assertEquals(listOf("E-1", "E-2", "E-3"), rows.map { it["memberCode"] })
        val payments =
            org.query(
                "SELECT loan_id::text AS loan, amount, requested, reason FROM association_loan_payment WHERE lot_id = ?::uuid",
                id,
            )
        for (row in rows) {
            val payment = payments.single { it["loan"] == row["loanId"] }
            assertEquals(payment["amount"], (row["deducted"] as Number).toLong())
            assertEquals(payment["requested"], (row["expected"] as Number).toLong())
            assertEquals(
                (row["deducted"] as Number).toLong() - (row["expected"] as Number).toLong(),
                (row["difference"] as Number).toLong(),
            )
            assertEquals(payment["reason"], row["reason"])
        }
        val full = rows[0]
        assertEquals(0L, (full["difference"] as Number).toLong())
        assertNull(full["reason"])
        assertEquals(-20_000L, (rows[1]["difference"] as Number).toLong())
        assertEquals("Descuento parcial en planilla", rows[1]["reason"])
        assertEquals(0L, (rows[2]["deducted"] as Number).toLong())
        assertEquals("Sin descuento en la planilla", rows[2]["reason"])
        assertEquals(total, answer.read<Number>("$.totals.deducted").toLong())
        assertEquals(payments.sumOf { it["requested"] as Long }, answer.read<Number>("$.totals.expected").toLong())
        assertEquals(total - answer.read<Number>("$.totals.expected").toLong(), answer.read<Number>("$.totals.difference").toLong())
        assertEquals(2, answer.read<Int>("$.totals.rowsWithDifference"))
        assertEquals(total, (lot["deductedTotal"] as Number).toLong())
    }

    @Test
    fun `TC-ASO-086-02 a lot with a return, not applied`() {
        val org = Org()
        val loans = org.loans(2)
        val month = monthOf(loans[0])
        val id = org.sent(month)
        org.returned(id, mapOf(loans[1].number to Deducted(loans[1].plan[0].payment - 5_000, "Pago parcial de planilla")))
        val answer = org.summary("?month=$month").ok()
        val lot = answer.read<List<Map<String, Any>>>("$.lots").single()
        assertEquals("ENVIADO", lot["status"])
        assertEquals("RETURN", lot["source"])
        val rows = lot["rows"] as List<Map<String, Any>>
        val partial = rows.single { it["loanNumber"] == loans[1].number }
        assertEquals(-5_000L, (partial["difference"] as Number).toLong())
        assertEquals("Pago parcial de planilla", partial["reason"])
        assertEquals(0L, answer.read<Number>("$.totals.deducted").toLong())
        assertEquals(0, answer.read<Int>("$.totals.rowsWithDifference"))
    }

    @Test
    fun `TC-ASO-086-03 an issued lot and a cancelled one`() {
        val org = Org()
        val loan = org.live(daysAgo = 40)
        val month = monthOf(loan)
        val id = org.issued(month)
        org.writeLot(month, "ANULADO", "RH-${month.take(4)}-9000${month.takeLast(2)}")
        val lots = org.summary("?month=$month").ok().read<List<Map<String, Any>>>("$.lots")
        assertEquals(listOf(id), lots.map { it["id"] })
        val lot = lots.single()
        assertEquals("EMITIDO", lot["status"])
        assertEquals("NONE", lot["source"])
        assertNull(lot["deductedTotal"])
        val row = (lot["rows"] as List<Map<String, Any>>).single()
        assertNull(row["deducted"])
        assertNull(row["difference"])
        assertEquals(loan.plan[0].payment, (row["expected"] as Number).toLong())
        // A month with no lot.
        val empty = org.summary("?month=2021-03").ok()
        assertEquals(emptyList<Any>(), empty.read<List<Any>>("$.lots"))
        assertEquals(0L, empty.read<Number>("$.totals.expected").toLong())
    }

    @Test
    fun `TC-ASO-086-04 ordering`() {
        val org = Org()
        val loans = org.loans(3)
        val month = monthOf(loans[0])
        val id = org.issued(month)
        val rows = org.summary("?month=$month").ok().read<List<Map<String, Any>>>("$.lots")
        assertEquals(listOf(id), rows.map { it["id"] })
        @Suppress("UNCHECKED_CAST")
        val keys = (rows.single()["rows"] as List<Map<String, Any>>).map { "${it["memberCode"]}/${it["loanNumber"]}" }
        assertEquals(3, keys.size)
        assertEquals(keys.sorted(), keys, "by member code, then loan number")
    }

    @Test
    fun `TC-ASO-086-05 bad month`() {
        val org = Org()
        fieldCode(org.summary(""), "month", "REQUIRED")
        fieldCode(org.summary("?month=2026-13"), "month", "INVALID_FORMAT")
        fieldCode(org.summary("?month=1999-01"), "month", "OUT_OF_RANGE")
        org.summary("?month=2026-01&foo=1").code(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("foo"))
    }

    @Test
    fun `TC-ASO-086-06 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live(daysAgo = 40)
        val month = monthOf(loan)
        org.issued(month)
        forbidden(org.summary("?month=$month", org.person(AsoPermissions.MEMBER_READ)), AsoPermissions.LOT_READ)
        val other = Org()
        assertEquals(emptyList<Any>(), other.summary("?month=$month").ok().read<List<Any>>("$.lots"))
        assertEquals(
            1,
            org
                .summary("?month=$month")
                .ok()
                .read<List<Any>>("$.lots")
                .size,
        )
        val plain = Org(enabled = false)
        plain.summary("?month=$month", plain.person(AsoPermissions.LOT_READ)).code(409, "ASO_NOT_ENABLED")
        client().get("$lots/summary?month=$month").code(401, "AUTH_UNAUTHENTICATED")
        // The literal path does not read the lot's `{id}`.
        org.summary("?month=$month").ok()
    }
}
