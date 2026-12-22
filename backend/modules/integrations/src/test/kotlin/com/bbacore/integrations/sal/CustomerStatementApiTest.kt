package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-SAL-025: a customer's statement of account (slice 15a stage 2, BR-SAL-032). */
class CustomerStatementApiTest : SaleTestBase() {
    /** Moves the clock to noon of [day] in Guatemala. */
    private fun at(day: LocalDate) = clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    private fun fresh(c: SalesCompany): TestClient = signedIn(c.tenant, SALE_READ, SALE_CREATE, CASH_OPERATE)

    private fun reader(c: SalesCompany): TestClient = signedIn(c.tenant, SALE_READ, RECEIPT_READ)

    /** A certified credit sale of [amount] dated today by the clock, issued by a seller signed in now. */
    private fun sold(
        c: SalesCompany,
        amount: Long,
        customer: UUID = c.credit,
    ): String =
        c
            .issue(c.body(listOf(c.line(c.service, 1000, amount)), customer = customer, date = c.today()), by = fresh(c))
            .andExpect(status().isCreated)
            .read("$.id")

    private fun path(customer: UUID) = "/api/v1/customers/$customer/account-statement"

    private fun statement(
        c: SalesCompany,
        from: LocalDate,
        to: LocalDate,
        customer: UUID = c.credit,
        by: TestClient = reader(c),
    ): Map<String, Any?> =
        by
            .get(path(customer), "from" to from.toString(), "to" to to.toString())
            .andExpect(status().isOk)
            .read("$")

    private fun aging(
        c: SalesCompany,
        asOf: LocalDate,
    ): Long =
        reader(c)
            .get(RECEIVABLES, "asOf" to asOf.toString(), "customerId" to c.credit.toString())
            .read<List<Map<String, Any?>>>("$.items")
            .sumOf { it["total"].long() }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(name: String) = this[name] as List<Map<String, Any?>>

    /** Opening + charges - credits = closing; the running balance ends at the closing; the open documents add up to it. */
    private fun consistent(statement: Map<String, Any?>) {
        val movements = statement.list("movements")
        val totals = statement["totals"] as Map<*, *>
        assertEquals(movements.sumOf { it["charge"].long() }, totals["charges"].long())
        assertEquals(movements.sumOf { it["credit"].long() }, totals["credits"].long())
        val closing = statement["closingBalance"].long()
        assertEquals(statement["openingBalance"].long() + totals["charges"].long() - totals["credits"].long(), closing, "$statement")
        var balance = statement["openingBalance"].long()
        movements.forEach {
            balance += it["charge"].long() - it["credit"].long()
            assertEquals(balance, it["balance"].long())
        }
        assertEquals(closing, statement.list("openDocuments").sumOf { it["balance"].long() })
    }

    /**
     * A customer's history over a month: sales, a rejection, a cash sale, a sale's void, receipts, a receipt's void, a returned cheque
     * and the return's void, each on its own day. Answers the days, D0 in the middle.
     */
    private fun history(c: SalesCompany): Map<String, Any> {
        val today = c.today()
        // s3 is sold on D0-5 and voided on D0-1: both must fall in one month, the DTE's cancellation window (BR-SAL-001), whatever today is.
        val d0 = today.minusDays(20).let { if (it.minusDays(5).month != it.minusDays(1).month) it.minusDays(5) else it }
        at(d0.minusDays(10))
        val s1 = sold(c, 100_000)
        at(d0.minusDays(5))
        val s2 = sold(c, 30_000)
        val s3 = sold(c, 40_000)
        at(d0.minusDays(2))
        var r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val cheque = r.cheque(listOf(s1 to 40_000L))
        at(d0.minusDays(1))
        r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val version = c.query("SELECT version FROM sale WHERE id = ?::uuid", s3).single()["version"].long()
        c.void(s3, version = version, by = r.finance).andExpect(status().isOk)
        val transfer = r.desk.recorded(r.desk.body(listOf(s2 to 10_000L), form = "TRANSFERENCIA", bank = c.bank))
        mode(SimulatedMode.REJECT)
        val rejected = sold(c, 50_000)
        mode(SimulatedMode.SUCCEED)
        val cash =
            c
                .issue(c.cash(listOf(c.line(c.service, 1000, 5_000)), customer = c.credit), by = fresh(c))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        at(d0.plusDays(1))
        r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        r.returned(cheque)
        at(d0.plusDays(3))
        r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        r.voidReturn(cheque).andExpect(status().isOk)
        at(d0.plusDays(5))
        r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        r.desk.void(transfer, by = r.finance).andExpect(status().isOk)
        at(d0.plusDays(6))
        val s4 = sold(c, 80_000)
        clock.reset()
        return mapOf("d0" to d0, "s1" to s1, "s2" to s2, "s3" to s3, "s4" to s4, "rejected" to rejected, "cash" to cash, "cheque" to cheque)
    }

    @Test
    fun `TC-SAL-025-01 the balances are the aging's cuts, the movements join them and the closing today is C-005`() {
        val c = company(years = (today(clock).minusDays(40).year..today(clock).year).toList())
        val h = history(c)
        val d0 = h["d0"] as LocalDate
        val today = c.today()
        // Every movement since before the first sale.
        val whole = statement(c, d0.minusDays(15), today)
        consistent(whole)
        assertEquals(0L, whole["openingBalance"].long())
        assertEquals(c.balance(), whole["closingBalance"].long(), "the closing at today is the stored balance (C-005)")
        assertEquals(aging(c, today), whole["closingBalance"].long())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        val kinds = whole.list("movements").map { it["kind"] }
        assertEquals(
            listOf(
                "SALE",
                "SALE",
                "SALE",
                "RECEIPT",
                "SALE_VOID",
                "RECEIPT",
                "CHEQUE_RETURN",
                "CHEQUE_RETURN_VOID",
                "RECEIPT_VOID",
                "SALE",
            ),
            kinds,
            "by date, then the time of the event",
        )
        val ids = whole.list("movements").map { it["documentId"] }
        assertFalse(h["rejected"] in ids, "a rejected sale never appears")
        assertFalse(h["cash"] in ids, "a cash sale never appears")
        val returned = whole.list("movements").single { it["kind"] == "CHEQUE_RETURN" }
        assertEquals("RECEIPT", returned["documentType"])
        assertEquals(h["cheque"], returned["documentId"])
        assertEquals(40_000L, returned["charge"].long())
        assertEquals(d0.plusDays(1).toString(), returned["date"])
        // A range in the middle: the opening is the aging the day before, the closing the aging at its end.
        listOf(d0 to d0.plusDays(4), d0.minusDays(3) to d0.plusDays(1), d0.plusDays(2) to d0.plusDays(5)).forEach { (from, to) ->
            val part = statement(c, from, to)
            consistent(part)
            assertEquals(aging(c, from.minusDays(1)), part["openingBalance"].long(), "$from")
            assertEquals(aging(c, to), part["closingBalance"].long(), "$to")
            part.list("movements").forEach {
                val day = LocalDate.parse(it["date"] as String)
                assertTrue(!day.isBefore(from) && !day.isAfter(to), "$day in $from..$to")
            }
        }
        // The open documents at today: S1 less the cheque, returned and its return voided (60 000); S2 whole (its receipt voided);
        // S4; by due date.
        val open = whole.list("openDocuments")
        assertEquals(setOf(h["s1"], h["s2"], h["s4"]), open.map { it["id"] }.toSet())
        assertEquals(60_000L, open.single { it["id"] == h["s1"] }["balance"].long())
        assertEquals(open.sortedBy { it["dueDate"] as String }, open)
        assertTrue(open.all { it["daysPastDue"].long() >= 0 })
    }

    @Test
    fun `TC-SAL-025-06 a cheque returned again from a bank line dated before the first return's void moves the balance once`() {
        val c = company()

        fun day(n: Int) = LocalDate.of(2026, 11, n)
        at(day(20))
        var r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val cheque = r.cheque(listOf(r.sale(100_000, date = day(20)) to 100_000L), date = day(20))
        at(day(21))
        r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        r.returned(cheque) // dated the 21st
        at(day(24))
        r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        r.voidReturn(cheque).andExpect(status().isOk) // voided the 24th
        at(day(26))
        r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val line = r.lineId(r.statement(listOf(day(23) to -100_000L)), -100_000)
        r.returned(cheque, r.body(line = line, date = day(23))) // returned again, dated the 23rd: inside the first one's days
        assertEquals(2, r.returnsOf(cheque).size)
        // Each cut: the closing is the aging's, and opening + movements reach it; the receipt is returned from the 21st on, once.
        (20..26).forEach { n ->
            val statement = statement(c, day(1), day(n))
            consistent(statement)
            assertEquals(aging(c, day(n)), statement["closingBalance"].long(), "to the ${n}th")
        }
        val kinds = statement(c, day(1), day(26)).list("movements").map { it["kind"] to it["date"] }
        assertEquals(listOf("SALE" to "2026-11-20", "RECEIPT" to "2026-11-20", "CHEQUE_RETURN" to "2026-11-21"), kinds)
        val middle = statement(c, day(22), day(26))
        assertEquals(100_000L, middle["openingBalance"].long())
        assertEquals(emptyList<Any>(), middle["movements"], "the void of the 24th and the return of the 23rd change nothing")
    }

    @Test
    fun `TC-SAL-025-02 permissions, tenancy and an unknown customer`() {
        val c = company()
        sold(c, 10_000)
        val other = company()
        val path = path(c.credit)
        signedIn(c.tenant, SALE_READ).get(path).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(RECEIPT_READ, it.read<String>("$.params.permission"))
        }
        signedIn(c.tenant, SALE_READ).get(path(UUID.randomUUID())).expectError(403, "AUTH_FORBIDDEN")
        signedIn(c.tenant, RECEIPT_READ).get(path).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(SALE_READ, it.read<String>("$.params.permission"))
        }
        reader(c).get(path(UUID.randomUUID())).expectError(404, "RESOURCE_NOT_FOUND")
        reader(c).get("/api/v1/customers/not-an-id/account-statement").expectError(404, "RESOURCE_NOT_FOUND")
        reader(other).get(path).expectError(404, "RESOURCE_NOT_FOUND")
        reader(other).getWith(path, mapOf("Accept" to "text/csv")).expectError(404, "RESOURCE_NOT_FOUND")
        // A customer with no documents: zero balances, no movements.
        val quiet = reader(other).get(path(other.credit)).andExpect(status().isOk).read<Map<String, Any?>>("$")
        assertEquals(0L, quiet["closingBalance"].long())
        assertEquals(emptyList<Any>(), quiet["movements"])
        // The defaults: from the 1st of January of today's year to today.
        val defaults = reader(c).get(path).andExpect(status().isOk)
        assertEquals(LocalDate.of(c.today().year, 1, 1).toString(), defaults.read<String>("$.from"))
        assertEquals(c.today().toString(), defaults.read<String>("$.to"))
    }

    @Test
    fun `TC-SAL-025-03 the range`() {
        val c = company()
        at(LocalDate.of(2027, 3, 1)) // a year back from it is still after the first date of the documents
        val today = c.today()
        val reader = reader(c)
        val path = path(c.credit)

        fun refused(
            param: String,
            vararg query: Pair<String, String>,
        ) = reader.get(path, *query).expectError(400, "QUERY_PARAM_INVALID").also {
            assertEquals(param, it.read<String>("$.params.param"))
        }
        refused("to", "to" to today.plusDays(1).toString())
        refused("from", "from" to today.toString(), "to" to today.minusDays(1).toString())
        refused("to", "from" to today.minusDays(366).toString(), "to" to today.toString())
        refused("from", "from" to "2025-12-31", "to" to "2026-01-31")
        refused("from", "from" to "2026-02-30")
        refused("asOf", "asOf" to today.toString())
        reader.get(path, "from" to today.minusDays(365).toString(), "to" to today.toString()).andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-025-04 CSV`() {
        val c = company()
        val name = c.customer(name = "=SUMA(A1)")
        sold(c, 12_345, customer = name)
        val today = c.today()
        val answer =
            reader(c)
                .getWith(path(name), mapOf("Accept" to "text/csv"), "from" to today.toString(), "to" to today.toString())
                .andExpect(status().isOk)
                .andExpect(
                    header().string(
                        "Content-Disposition",
                        "attachment; filename=\"estado-de-cuenta-cliente-$today-$today.csv\"",
                    ),
                )
        val lines = String(answer.andReturn().response.contentAsByteArray, StandardCharsets.UTF_8).trimEnd().split("\r\n")
        assertTrue(lines[0].contains("\"'=SUMA(A1)\""), lines[0])
        assertTrue(lines.any { it.contains("\"Factura de venta\"") && it.contains(",123.45,") }, lines.joinToString("\n"))
        assertTrue(lines.any { it.contains("\"Totales\"") })
        assertTrue(lines.any { it.contains("\"Documentos abiertos\"") })
        val event = auditEvents(c.tenant, "report.export").single()
        assertEquals("CUSTOMER_ACCOUNT_STATEMENT", JsonPath.read<String>(event.after, "$.report"))
        assertEquals(name.toString(), JsonPath.read<String>(event.after, "$.customerId"))
        signedIn(c.tenant, SALE_READ).getWith(path(name), mapOf("Accept" to "text/csv")).expectError(403, "AUTH_FORBIDDEN")
    }
}
