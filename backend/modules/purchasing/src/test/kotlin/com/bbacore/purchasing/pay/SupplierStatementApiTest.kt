package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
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

/** UC-PAY-030: a supplier's statement of account (slice 15a stage 2, BR-PAY-040). */
class SupplierStatementApiTest : AbstractApiTest() {
    private val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }

    private fun company(): PayCompany = PayCompany(clock, signer)

    /** The company's people, signed in now (after the clock moved). */
    private fun desk(c: PayCompany): PaymentDesk = PaymentDesk(c, signer)

    /** Moves the clock to noon of [day] in Guatemala. */
    private fun at(day: LocalDate) = clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    private fun reader(c: PayCompany): TestClient = signedIn(c.tenant, INV_READ, PAY_READ)

    private fun path(supplier: UUID) = "/api/v1/suppliers/$supplier/account-statement"

    /** An invoice of [cents] (one expense line, no IVA credit) dated today by the clock, recorded by an accountant signed in now. */
    private fun invoiced(
        c: PayCompany,
        cents: Long,
        supplier: UUID = c.supplier,
    ): String =
        c
            .record(
                c.body(listOf(c.expense(cents)), supplier = supplier, date = c.today(), vatCredit = false),
                by = signedIn(c.tenant, INV_READ, INV_POST),
            ).andExpect(status().isCreated)
            .read("$.id")

    private fun version(
        c: PayCompany,
        table: String,
        id: String,
    ): Long = c.query("SELECT version FROM $table WHERE id = ?::uuid", id).single()["version"].long()!!

    private fun statement(
        c: PayCompany,
        from: LocalDate,
        to: LocalDate,
    ): Map<String, Any?> =
        reader(c)
            .get(path(c.supplier), "from" to from.toString(), "to" to to.toString())
            .andExpect(status().isOk)
            .read("$")

    private fun aging(
        c: PayCompany,
        asOf: LocalDate,
    ): Long =
        reader(c)
            .get(PAYABLES, "asOf" to asOf.toString(), "supplierId" to c.supplier.toString())
            .read<List<Map<String, Any?>>>("$.items")
            .sumOf { it["total"].long()!! }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(name: String) = this[name] as List<Map<String, Any?>>

    /** Opening + charges - credits = closing; the running balance ends at the closing; the open documents add up to it. */
    private fun consistent(statement: Map<String, Any?>) {
        val movements = statement.list("movements")
        val totals = statement["totals"] as Map<*, *>
        assertEquals(movements.sumOf { it["charge"].long()!! }, totals["charges"].long())
        assertEquals(movements.sumOf { it["credit"].long()!! }, totals["credits"].long())
        val closing = statement["closingBalance"].long()!!
        assertEquals(statement["openingBalance"].long()!! + totals["charges"].long()!! - totals["credits"].long()!!, closing, "$statement")
        var balance = statement["openingBalance"].long()!!
        movements.forEach {
            balance += it["charge"].long()!! - it["credit"].long()!!
            assertEquals(balance, it["balance"].long())
        }
        assertEquals(closing, statement.list("openDocuments").sumOf { it["balance"].long()!! })
    }

    @Test
    fun `TC-PAY-030-01 the balances are the aging's cuts, the movements join them and the closing today is C-004`() {
        val c = company()
        val today = c.today()
        val d0 = today.minusDays(20)
        at(d0.minusDays(10))
        val i1 = invoiced(c, 100_000)
        val i2 = invoiced(c, 50_000)
        at(d0.minusDays(5))
        var d = desk(c)
        val p1 = d.posted(d.body(listOf(i1 to 60_000L), date = c.today()))
        at(d0.minusDays(3))
        d = desk(c)
        val p2 = d.prepared(d.body(listOf(i2 to 20_000L), date = c.today()))
        val p3 = d.prepared(d.body(listOf(i2 to 10_000L), date = c.today()))
        d.reject(p3).andExpect(status().isOk)
        at(d0.minusDays(2))
        val i3 = invoiced(c, 30_000)
        at(d0.plusDays(1))
        c.void(i3, version = version(c, "supplier_invoice", i3), by = signedIn(c.tenant, INV_READ, INV_VOID)).andExpect(status().isOk)
        at(d0.plusDays(2))
        d = desk(c)
        d.approved(p2) // posted now, on its payment date (d0 - 3)
        at(d0.plusDays(4))
        d = desk(c)
        d.void(p1).andExpect(status().isOk)
        at(d0.plusDays(6))
        val i4 = invoiced(c, 80_000)
        clock.reset()
        val whole = statement(c, d0.minusDays(15), today)
        consistent(whole)
        assertEquals(0L, whole["openingBalance"].long())
        assertEquals(c.balance(), whole["closingBalance"].long(), "the closing at today is the stored balance (C-004)")
        assertEquals(aging(c, today), whole["closingBalance"].long())
        assertTrue(c.drift().isEmpty(), c.drift().toString())
        assertEquals(
            listOf("INVOICE", "INVOICE", "PAYMENT", "PAYMENT", "INVOICE", "INVOICE_VOID", "PAYMENT_VOID", "INVOICE"),
            whole.list("movements").map { it["kind"] },
            "by date, then the time of the event",
        )
        val ids = whole.list("movements").map { it["documentId"] }
        assertFalse(p3 in ids, "a rejected payment never appears")
        assertEquals(c.today().minusDays(23).toString(), whole.list("movements").single { it["documentId"] == p2 }["date"])
        // A pending payment never appears.
        val pending = desk(c).prepared(desk(c).body(listOf(i4 to 5_000L)))
        assertFalse(pending in statement(c, d0, today).list("movements").map { it["documentId"] })
        listOf(d0 to d0.plusDays(3), d0.minusDays(6) to d0.minusDays(1), d0.plusDays(2) to d0.plusDays(6)).forEach { (from, to) ->
            val part = statement(c, from, to)
            consistent(part)
            assertEquals(aging(c, from.minusDays(1)), part["openingBalance"].long(), "$from")
            assertEquals(aging(c, to), part["closingBalance"].long(), "$to")
        }
        val open = whole.list("openDocuments")
        assertEquals(setOf(i1, i2, i4), open.map { it["id"] }.toSet())
        assertEquals(30_000L, open.single { it["id"] == i2 }["balance"].long())
        assertEquals(open.sortedBy { it["dueDate"] as String }, open)
    }

    /**
     * Since slice 12c an invoice may wait for the authorisation of its differences; it counts once posted, from its invoice date (the
     * date of its entry; BR-PAY-007, user 2026-12-07), and a discarded one never. An invoice recorded days after its date, and paid on
     * a date before its recording, is charged on its invoice date too, so every cut still joins the aging's (BR-PAY-040).
     */
    @Test
    fun `TC-PAY-030-04 a waiting invoice is charged on its date once authorised, a discarded one never, a late record on its date`() {
        val c = company()
        val today = c.today()
        val d0 = today.minusDays(10)
        at(d0)
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000)))
        val recorder = signedIn(c.tenant, INV_READ, INV_POST)

        fun waiting(): String =
            c
                .record(c.body(listOf(c.inventory(c.p1, 3000, 1100, orderLine = 1)), order = order, date = c.today()), by = recorder)
                .andExpect(status().isCreated)
                .also { assertEquals("PENDIENTE_AUTORIZACION", it.read<String>("$.status")) }
                .read("$.id")
        val authorised = waiting()
        val discarded = waiting()
        val plain = invoiced(c, 40_000)
        at(d0.plusDays(1))
        signedIn(c.tenant, INV_READ, "supplier_invoice.approve")
            .post("$INVOICES/$authorised/authorize", null, ifMatch(version(c, "supplier_invoice", authorised)))
            .andExpect(status().isOk)
        signedIn(c.tenant, INV_READ, INV_POST)
            .post(
                "$INVOICES/$discarded/discard",
                """{"reason":"Se registrará de nuevo"}""",
                ifMatch(version(c, "supplier_invoice", discarded)),
            ).andExpect(status().isOk)
        // Recorded at d0 + 3, dated d0 - 1, and paid at d0 + 3 with a payment dated d0 + 1 (both before its recording).
        at(d0.plusDays(3))
        val late =
            c
                .record(
                    c.body(listOf(c.expense(20_000)), date = d0.minusDays(1), vatCredit = false),
                    by = signedIn(c.tenant, INV_READ, INV_POST),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val d = desk(c)
        val paid = d.posted(d.body(listOf(late to 5_000L), date = d0.plusDays(1)))
        clock.reset()

        val whole = statement(c, d0.minusDays(1), today)
        consistent(whole)
        assertEquals(aging(c, today), whole["closingBalance"].long())
        val dated = whole.list("movements").associate { it["documentId"] to it["date"] }
        assertFalse(discarded in dated, "a discarded invoice never appears")
        assertEquals(d0.toString(), dated[plain], "an invoice posted when recorded: its invoice date")
        assertEquals(d0.toString(), dated[authorised], "a waiting invoice once authorised: its invoice date")
        assertEquals(d0.minusDays(1).toString(), dated[late], "recorded late: its invoice date")
        assertEquals(d0.plusDays(1).toString(), dated[paid], "its payment: the payment's date")
        listOf(
            d0 to d0,
            d0.plusDays(1) to d0.plusDays(1),
            d0 to d0.plusDays(1),
            d0.minusDays(1) to d0.plusDays(2),
        ).forEach { (from, to) ->
            val part = statement(c, from, to)
            consistent(part)
            assertEquals(aging(c, from.minusDays(1)), part["openingBalance"].long(), "$from")
            assertEquals(aging(c, to), part["closingBalance"].long(), "$to")
        }
    }

    @Test
    fun `TC-PAY-030-02 permissions, tenancy, the range and the CSV`() {
        val c = company()
        invoiced(c, 12_345)
        val other = company()
        val path = path(c.supplier)
        signedIn(c.tenant, INV_READ).get(path).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals(PAY_READ, it.read<String>("$.params.permission"))
        }
        signedIn(c.tenant, PAY_READ).get(path).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals(INV_READ, it.read<String>("$.params.permission"))
        }
        reader(c).get(path(UUID.randomUUID())).refused(404, "RESOURCE_NOT_FOUND")
        reader(other).get(path).refused(404, "RESOURCE_NOT_FOUND")
        val today = c.today()
        reader(c).get(path, "to" to today.plusDays(1).toString()).refused(400, "QUERY_PARAM_INVALID").also {
            assertEquals("to", it.read<String>("$.params.param"))
        }
        reader(c).get(path, "from" to today.toString(), "to" to today.minusDays(1).toString()).refused(400, "QUERY_PARAM_INVALID")
        val answer =
            reader(c)
                .getWith(path, mapOf("Accept" to "text/csv"), "from" to today.toString(), "to" to today.toString())
                .andExpect(status().isOk)
                .andExpect(
                    header().string("Content-Disposition", "attachment; filename=\"estado-de-cuenta-proveedor-$today-$today.csv\""),
                )
        val lines = String(answer.andReturn().response.contentAsByteArray, StandardCharsets.UTF_8).trimEnd().split("\r\n")
        assertTrue(lines.any { it.contains("\"Factura de proveedor\"") && it.contains(",123.45,") }, lines.joinToString("\n"))
        val event = auditEvents(c.tenant, "report.export").single()
        assertEquals("SUPPLIER_ACCOUNT_STATEMENT", JsonPath.read<String>(event.after, "$.report"))
        assertEquals(c.supplier.toString(), JsonPath.read<String>(event.after, "$.supplierId"))
    }
}
