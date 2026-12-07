package com.bbacore.reporting.fin

import com.bbacore.platform.api.tenant.TenantTransaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate

/** UC-FIN-001 on any dates of one fiscal year (slice 18a, BR-FIN-003 as revised): the cut months come from the lines. */
class TrialBalanceDatesApiTest : ReportApiTest() {
    @Autowired private lateinit var data: FinData

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun cash(body: String): Map<String, Any?> = row(body, "rows", CASH)

    private fun Map<String, Any?>.long(key: String): Long = (getValue(key) as Number).toLong()

    @Test
    fun `TC-FIN-001-11 a range cut in two months`() {
        val w = World()
        w.post("2026-03-05", CASH, SALES, 1_000)
        w.post("2026-03-20", CASH, SALES, 2_000)
        w.post("2026-04-10", CASH, SALES, 4_000)
        w.post("2026-04-25", CASH, SALES, 8_000)

        val body = w.json("trial-balance", "from" to "2026-03-10", "to" to "2026-04-15", "level" to "6")

        // 5 March is the opening; 20 March and 10 April the movements; 25 April is after the range.
        assertEquals(1_000, cash(body).long("openingDebit"))
        assertEquals(6_000, cash(body).long("debit"))
        assertEquals(7_000, cash(body).long("closingDebit"))
        assertEquals(1_000, row(body, "rows", SALES).long("openingCredit"))
        assertEquals(6_000, row(body, "rows", SALES).long("credit"))
        assertEquals(listOf(true, true, true), listOf("opening", "period", "closing").map { read<Boolean>(body, "$.balanced.$it") })
        assertEquals("2026-03-10", read<String>(body, "$.from"))
        assertEquals("2026-04-15", read<String>(body, "$.to"))

        // From a first day to a last day nothing is read from the lines: the same figures as the stored balances alone.
        val (between, stored) =
            tenantTransaction.execute(w.tenant) {
                data.balancesBetween(LocalDate.parse("2026-03-01"), LocalDate.parse("2026-04-30")) to data.balances(2026, 3, 4)
            }
        assertEquals(
            stored.map { listOf(it.account.code, it.priorYears, it.yearBefore, it.range) },
            between.map { listOf(it.account.code, it.priorYears, it.yearBefore, it.range) },
        )
        val whole = w.json("trial-balance", "from" to "2026-03-01", "to" to "2026-04-30", "level" to "6")
        assertEquals(15_000, cash(whole).long("debit"))
        assertEquals(0, cash(whole).long("openingDebit"))
    }

    @Test
    fun `TC-FIN-001-12 one day`() {
        val w = World()
        w.post("2026-03-09", CASH, SALES, 1_000)
        w.post("2026-03-10", CASH, SALES, 2_000)
        w.post("2026-03-11", CASH, SALES, 4_000)

        val body = w.json("trial-balance", "from" to "2026-03-10", "to" to "2026-03-10", "level" to "6")

        assertEquals(1_000, cash(body).long("openingDebit"))
        assertEquals(2_000, cash(body).long("debit"))
        assertEquals(3_000, cash(body).long("closingDebit"))
        assertEquals(amount(body, "$.totals.closingDebit"), amount(body, "$.totals.closingCredit"))
    }

    @Test
    fun `TC-FIN-001-13 from the 2nd of January`() {
        val w = World()
        w.post("2025-06-10", CASH, SALES, 10_000)
        w.post("2026-01-01", CASH, SALES, 1_000)
        w.post("2026-01-02", CASH, SALES, 2_000)

        val body = w.json("trial-balance", "from" to "2026-01-02", "to" to "2026-01-31", "level" to "6")

        // The sales account opens with 1 January only (the year reset); 2025's sale is the prior years' result.
        val sales = row(body, "rows", SALES)
        assertEquals(1_000, sales.long("openingCredit"))
        assertEquals(2_000, sales.long("credit"))
        assertEquals(3_000, sales.long("closingCredit"))
        assertEquals(11_000, cash(body).long("openingDebit"))
        assertEquals(10_000, amount(body, "$.priorYearsResult.openingCredit"))
        assertTrue(read<Boolean>(body, "$.balanced.opening") && read<Boolean>(body, "$.balanced.closing"))
    }
}
