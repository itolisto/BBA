package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.sales.api.ReceivablesAt
import com.bbacore.sales.api.ReceivablesSource
import com.bbacore.sales.api.ReceivablesTotal
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-SAL-006: the receivables aged by customer at a date (increment 7b-2, BR-SAL-021). */
class ReceivablesApiTest : SaleTestBase() {
    @Autowired private lateinit var receivablesTotal: ReceivablesTotal

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    /**
     * The test's middle day: its sales are voided after the month of their issue only through a credit note (a-12), so the days from
     * [before] days earlier to [after] days later lie in one month that is over by today, this month's or the previous one's.
     */
    private fun middle(
        today: LocalDate,
        before: Long,
        after: Long,
    ): LocalDate {
        val start = today.withDayOfMonth(1).let { if (it.plusDays(before + after) <= today) it else it.minusMonths(1) }
        return start.plusDays(before)
    }

    /** Moves the clock to noon of [day] in Guatemala. */
    private fun at(day: LocalDate) = clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    /** A credit sale of [amount] (one service line) dated today by the clock, issued by a seller signed in now. */
    private fun sold(
        c: SalesCompany,
        amount: Long,
        customer: UUID = c.credit,
    ): String =
        c
            .issue(c.body(listOf(c.line(c.service, 1000, amount)), customer = customer, date = today(clock)), by = fresh(c))
            .andExpect(status().isCreated)
            .read("$.id")

    private fun fresh(c: SalesCompany): TestClient = signedIn(c.tenant, SALE_READ, SALE_CREATE, CASH_OPERATE)

    private fun saleVersion(
        c: SalesCompany,
        id: String,
    ): Long = c.query("SELECT version FROM sale WHERE id = ?::uuid", id).single()["version"].long()

    @Test
    fun `TC-SAL-006-02 buckets at their limits`() {
        val c = company(years = (today(clock).minusDays(155).year..today(clock).year).toList())
        val customer = c.customer(days = 30)
        val today = c.today()
        // Due on asOf and 1, 30, 31, 60, 61, 90, 91, 120, 121 days before it (each sold 30 days before its due date); one due after
        // asOf. T-AR (BR-SAL-021 as revised): six buckets, 91-120 and over 120.
        val days = listOf(0, 1, 30, 31, 60, 61, 90, 91, 120, 121)
        days.forEachIndexed { index, k ->
            at(today.minusDays(k + 30L))
            sold(c, 1_000L * (index + 1), customer)
        }
        clock.reset()
        sold(c, 11_000, customer)
        val row = desk(c).treasurer.get(RECEIVABLES, "asOf" to today.toString()).read<Map<String, Any?>>("$.items[0]")
        assertEquals(1_000L + 11_000, row["current"].long(), "due on asOf, and the one due after it")
        assertEquals(2_000L + 3_000, row["due1To30"].long())
        assertEquals(4_000L + 5_000, row["due31To60"].long())
        assertEquals(6_000L + 7_000, row["due61To90"].long())
        assertEquals(8_000L + 9_000, row["due91To120"].long())
        assertEquals(10_000L, row["dueOver120"].long())
        assertEquals(null, row["dueOver90"], "the bucket of five is gone")
        assertEquals((1..11).sumOf { it * 1_000L }, row["total"].long())
        assertEquals(11L, row["saleCount"].long())
    }

    @Test
    fun `TC-SAL-006-03 a past date (BR-SAL-021)`() {
        val c = company()
        val today = c.today()
        val d0 = middle(today, 10, 15)
        at(d0.minusDays(10))
        val s1 = sold(c, 100_000)
        at(d0.minusDays(5))
        val s3 = sold(c, 30_000)
        val s4 = sold(c, 40_000)
        at(d0.minusDays(2))
        var desk = desk(c)
        desk.record(desk.body(listOf(s1 to 40_000L), date = d0.minusDays(2))).andExpect(status().isCreated)
        at(d0.minusDays(1))
        desk = desk(c)
        c.void(s4, version = saleVersion(c, s4), by = desk.finance).andExpect(status().isOk)
        val second = desk.recorded(desk.body(listOf(s1 to 10_000L), date = d0.minusDays(1)))
        mode(SimulatedMode.REJECT)
        sold(c, 50_000) // S5, rejected: annulled by the system at once
        mode(SimulatedMode.UNREACHABLE)
        val s6 = sold(c, 60_000)
        mode(SimulatedMode.SUCCEED)
        at(d0.plusDays(1))
        desk = desk(c)
        desk.record(desk.body(listOf(s1 to 20_000L), date = d0.plusDays(1))).andExpect(status().isCreated)
        at(d0.plusDays(2))
        val s2 = sold(c, 80_000)
        c.issue(c.cash(listOf(c.line(c.service, 1000, 5_000)), customer = c.credit), by = fresh(c)).andExpect(status().isCreated)
        at(d0.plusDays(10))
        desk = desk(c)
        c.void(s3, version = saleVersion(c, s3), by = desk.finance).andExpect(status().isOk)
        at(d0.plusDays(15))
        desk = desk(c)
        desk.void(second).andExpect(status().isOk)
        clock.reset()
        val reader = desk(c).treasurer
        assertEquals("PENDIENTE", TestQuery.fel(c, s6))

        fun row(asOf: LocalDate) =
            reader.get(RECEIVABLES, "asOf" to asOf.toString()).andExpect(status().isOk).read<Map<String, Any?>>("$.items[0]")
        val atD = row(d0)
        assertEquals(50_000L + 30_000 + 60_000, atD["total"].long(), "S1 less two receipts, S3 whole, S6; not S2, S4, S5 nor the cash sale")
        assertEquals(3L, atD["saleCount"].long())
        val later = row(d0.plusDays(16))
        assertEquals(40_000L + 80_000 + 60_000, later["total"].long(), "S1 less the first and third receipts, S2, S6; not S3 or S4")
        assertEquals(3L, later["saleCount"].long())
        val now = row(today)
        assertEquals(later["total"], now["total"])
        assertEquals(c.balance(), now["total"].long(), "at today the aging is the stored balance")
        // Aged against asOf: S1 (due D + 20) is current at D, and so are the rest.
        assertEquals(atD["total"], atD["current"])
    }

    @Test
    fun `TC-SAL-006-04 order, sort and totals`() {
        val c = company()
        val d = desk(c)
        val first = c.customer()
        val second = c.customer()
        val small = c.customer()
        val collected = c.customer()
        val voided = c.customer()
        d.sale(500, customer = first)
        d.sale(500, customer = second)
        d.sale(300, customer = small)
        val paid = d.sale(700, customer = collected)
        d.recorded(d.body(listOf(paid to 700L), customer = collected))
        c.void(d.sale(900, customer = voided), by = d.finance).andExpect(status().isOk)

        fun ids(vararg q: Pair<String, String>) =
            d.treasurer
                .get(RECEIVABLES, *q)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].customer.id")
                .map { UUID.fromString(it) }
        assertEquals(listOf(first, second, small), ids())
        assertEquals(listOf(first, second, small), ids("sort" to "name"))
        assertEquals(listOf(small, second, first), ids("sort" to "-name"))
        d.treasurer.get(RECEIVABLES, "sort" to "nit").expectError(400, "SORT_FIELD_INVALID").also {
            assertEquals(listOf("name", "total"), it.read<List<String>>("$.params.allowed").sorted())
        }
        val one = d.treasurer.get(RECEIVABLES, "size" to "1")
        assertEquals(1, one.read<List<Any>>("$.items").size)
        assertTrue(one.read<Boolean>("$.page.hasNext"))
        assertEquals(3L, one.read<Any>("$.page.total").long())
        assertEquals(1_300L, one.read<Any>("$.totals.total").long())
        assertEquals(3L, one.read<Any>("$.totals.saleCount").long())
        assertFalse(ids("size" to "200").contains(collected))
        assertFalse(ids("size" to "200").contains(voided))
    }

    @Test
    fun `TC-SAL-006-05 invalid parameters`() {
        val c = company()
        val reader = desk(c).treasurer
        listOf(
            "asOf" to c.today().plusDays(1).toString(),
            "asOf" to "2025-12-31",
            "asOf" to "25/11/2026",
            "customerId" to "abc",
            "foo" to "1",
        ).forEach { (name, value) ->
            reader.get(RECEIVABLES, name to value).expectError(400, "QUERY_PARAM_INVALID").also {
                assertEquals(name, it.read<String>("$.params.param"))
            }
        }
        reader.get(RECEIVABLES, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-SAL-006-06 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        desk(a).sale(10_000)
        desk(b).sale(20_000)
        val reader = desk(b).treasurer
        val all = reader.get(RECEIVABLES).andExpect(status().isOk)
        assertEquals(listOf(b.credit.toString()), all.read<List<String>>("$.items[*].customer.id"))
        assertEquals(20_000L, all.read<Any>("$.totals.total").long())
        val none = reader.get(RECEIVABLES, "customerId" to a.credit.toString())
        assertEquals(0, none.read<List<Any>>("$.items").size)
        assertEquals(0L, none.read<Any>("$.totals.total").long())
        val outsider = signedIn(b.tenant, "supplier_invoice.read", "purchase_order.read")
        outsider.get(RECEIVABLES).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(SALE_READ, it.read<String>("$.params.permission"))
        }
        // The CSV as well, for sale.read alone (the seller): B's rows only; refused without sale.read.
        val csv =
            String(
                b.seller
                    .getWith(RECEIVABLES, mapOf("Accept" to "text/csv"))
                    .andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsByteArray,
            )
        assertEquals(1 + 1 + 1, csv.trimEnd().split("\r\n").size, "the header, B's customer and the totals")
        assertTrue(csv.contains(",200.00,"))
        outsider.getWith(RECEIVABLES, mapOf("Accept" to "text/csv")).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(SALE_READ, it.read<String>("$.params.permission"))
        }
    }

    @Test
    fun `TC-SAL-006-08 CSV`() {
        val c = company()
        val d = desk(c)
        val formula = c.customer(name = "=SUMA(A1)")
        d.sale(12_345, customer = formula)
        repeat(59) { d.sale(1_000L + it, customer = c.customer()) }
        val answer =
            d.treasurer
                .getWith(RECEIVABLES, mapOf("Accept" to "text/csv"), "size" to "10")
                .andExpect(status().isOk)
                .andExpect(
                    header().string("Content-Disposition", "attachment; filename=\"antiguedad-cuentas-por-cobrar-${c.today()}.csv\""),
                )
        val text = String(answer.andReturn().response.contentAsByteArray, StandardCharsets.UTF_8).removePrefix("")
        val lines = text.trimEnd().split("\r\n")
        assertEquals(1 + 60 + 1, lines.size, "the header, every row (not the page of 10) and the totals")
        assertTrue(lines.any { it.contains("\"'=SUMA(A1)\"") && it.contains(",123.45,") }, lines.joinToString("\n"))
        assertTrue(lines.last().contains("\"Totales\""))
        val event = auditEvents(c.tenant, "report.export").single()
        assertEquals("RECEIVABLES_AGING", JsonPath.read<String>(event.after, "$.report"))
        assertEquals(c.today().toString(), JsonPath.read<String>(event.after, "$.asOf"))
    }

    @Test
    fun `TC-SAL-006-09 the aging at today equals the stored balances (C-005)`() {
        val c = company()
        val d = desk(c)
        val customers = List(3) { c.customer() }
        val a = d.sale(100_000, customer = customers[0])
        d.sale(50_000, customer = customers[0])
        val b = d.sale(200_000, customer = customers[1])
        d.recorded(d.body(listOf(a to 30_000L), customer = customers[0]))
        val voided = d.recorded(d.body(listOf(b to 50_000L), customer = customers[1]))
        d.void(voided).andExpect(status().isOk)
        c.void(d.sale(10_000, customer = customers[2]), by = d.finance).andExpect(status().isOk)
        mode(SimulatedMode.UNREACHABLE)
        c.issued(c.body(listOf(c.line(c.service, 1000, 70_000)), customer = customers[2]))
        mode(SimulatedMode.SUCCEED)
        val page = d.treasurer.get(RECEIVABLES).andExpect(status().isOk)
        val rows = page.read<List<Map<String, Any?>>>("$.items")
        customers.forEach { customer ->
            assertEquals(c.balance(customer), rows.single { (it["customer"] as Map<*, *>)["id"] == customer.toString() }["total"].long())
        }
        assertEquals(customers.sumOf { c.balance(it) }, page.read<Any>("$.totals.total").long())
    }

    /**
     * `sales.api.ReceivablesTotal` (slice 11a-2, for UC-REP-003's "Cuentas por cobrar"): at today the stored balances (C-005), equal to
     * this use case's total at today; at an earlier date this use case's total at that date, to the cent.
     */
    @Test
    fun `ReceivablesTotal equals the aging's total at today and at an earlier date`() {
        val c = company()
        val other = company()
        val today = c.today()
        val d0 = middle(today, 5, 2)
        at(d0.minusDays(5))
        val s1 = sold(c, 100_000)
        sold(c, 30_000)
        val s4 = sold(c, 40_000)
        at(d0.minusDays(1))
        var desk = desk(c)
        desk.record(desk.body(listOf(s1 to 40_000L), date = d0.minusDays(1))).andExpect(status().isCreated)
        at(d0.plusDays(2))
        desk = desk(c)
        desk.record(desk.body(listOf(s1 to 20_000L), date = d0.plusDays(2))).andExpect(status().isCreated)
        c.void(s4, version = saleVersion(c, s4), by = desk.finance).andExpect(status().isOk)
        sold(c, 7_000)
        sold(other, 999_000)
        clock.reset()
        val reader = desk(c).treasurer

        fun aging(asOf: LocalDate): Long =
            reader
                .get(RECEIVABLES, "asOf" to asOf.toString())
                .andExpect(status().isOk)
                .read<Any>("$.totals.total")
                .long()

        fun total(asOf: LocalDate): ReceivablesAt = tenantTransaction.execute(c.tenant) { receivablesTotal.at(asOf, today) }

        val now = total(today)
        assertEquals(ReceivablesAt(aging(today), ReceivablesSource.STORED), now)
        assertEquals(c.balance(), now.amount)
        assertEquals(100_000L - 60_000 + 30_000 + 7_000, now.amount, "the voided S4 and the other company's sale left out")
        val earlier = total(d0)
        assertEquals(ReceivablesAt(aging(d0), ReceivablesSource.AGING), earlier)
        assertEquals(100_000L - 40_000 + 30_000 + 40_000, earlier.amount, "the later receipt not subtracted, S4 still live at D")
        assertThrows<IllegalArgumentException> { total(today.plusDays(1)) }
    }
}
