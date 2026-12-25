package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.platform.api.time.BusinessDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-SAL-001 and UC-SAL-002: the list of sales and a sale's page. */
class SaleReadApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-001-02 body and default order`() {
        val c = company()
        val yesterday = c.issued(c.body(date = c.today().minusDays(1)))
        val second = c.issued(c.body())
        val cash = c.issued(c.cash())
        val list = c.auditor.get(SALES).andExpect(status().isOk)
        // Today's two by number descending (000003, 000002), then yesterday's (000001): the date first, the number after.
        assertEquals(listOf(cash, second, yesterday), list.read<List<String>>("$.items[*].id"))
        assertEquals(false, list.read<Boolean>("$.page.hasNext"))
        assertFalse(list.read<Map<String, Any?>>("$.page").containsKey("total"))
        val item = "$.items[1]"
        listOf(
            "number",
            "status",
            "felStatus",
            "customer",
            "receiver",
            "saleDate",
            "dueDate",
            "stockDate",
            "branch",
            "condition",
            "vatRate",
            "currency",
            "subtotal",
            "discount",
            "total",
            "base",
            "vat",
            "goodsBase",
            "servicesBase",
            "balance",
            "lineCount",
            "fel",
            "entry",
            "costEntry",
            "issuedBy",
            "version",
            "createdAt",
            "createdBy",
            "updatedAt",
        ).forEach { assertNotNull(list.read<Any?>("$item.$it"), it) }
        assertTrue(list.read<String>("$item.entry.number").startsWith("VE-"))
        assertTrue(list.read<String>("$item.costEntry.number").startsWith("VE-"))
        assertEquals(list.read<Number>("$item.total").toLong(), list.read<Number>("$item.balance").toLong())
        assertEquals(0, list.read<Number>("$.items[0].balance").toInt())
        assertFalse(list.read<Map<String, Any?>>("$.items[0]").containsKey("lines"))
    }

    @Test
    fun `TC-SAL-001-03 sort and invalid sort`() {
        val c = company()
        val a = c.issued(c.body(listOf(c.line(c.service, 1_000, 300_000))))
        val b = c.issued(c.body(listOf(c.line(c.service, 1_000, 100_000))))
        val d = c.issued(c.body(listOf(c.line(c.service, 1_000, 100_000))))
        val e = c.issued(c.body(listOf(c.line(c.service, 1_000, 200_000)), customer = c.customer(days = 10)))
        assertEquals(listOf(b, d, e, a), c.auditor.get(SALES, "sort" to "total").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(e, d, b, a), c.auditor.get(SALES, "sort" to "-number").read<List<String>>("$.items[*].id"))
        assertEquals(
            e,
            c.auditor
                .get(SALES, "sort" to "dueDate")
                .read<List<String>>("$.items[*].id")
                .first(),
        )
        c.auditor.get(SALES, "sort" to "customer").expectError(400, "SORT_FIELD_INVALID").also {
            assertEquals(listOf("saleDate", "number", "total", "dueDate").sorted(), it.read<List<String>>("$.params.allowed").sorted())
        }
    }

    @Test
    fun `TC-SAL-001-04 filters`() {
        val c = company()
        val other = c.customer(name = "Hotelería del Lago, S.A.")
        val credit = c.issued(c.body(date = c.today().minusDays(2)))
        val cash = c.issued(c.cash())
        val atB2 = c.issued(c.body(listOf(c.line(c.service)), customer = other, branch = c.b2, date = c.today().minusDays(1)))
        mode(SimulatedMode.UNREACHABLE)
        val pending = c.issued(c.body(listOf(c.line(c.service))))
        mode(SimulatedMode.REJECT)
        val rejected = c.issued(c.body(listOf(c.line(c.service))))
        mode(SimulatedMode.SUCCEED)
        val voided = c.issued(c.body(listOf(c.line(c.service))))
        c.void(voided).andExpect(status().isOk)

        fun ids(vararg query: Pair<String, String>) =
            c.auditor
                .get(SALES, *query)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
                .toSet()
        assertEquals(setOf(atB2), ids("customerId" to other.toString()))
        assertEquals(setOf(rejected, voided), ids("status" to "ANULADA"))
        assertEquals(setOf(pending), ids("felStatus" to "PENDIENTE"))
        assertEquals(
            setOf(rejected, voided),
            c.auditor
                .get("$SALES?felStatus=RECHAZADO&felStatus=ANULADO")
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(setOf(cash), ids("condition" to "CONTADO"))
        assertEquals(setOf(atB2), ids("branchId" to c.b2.toString()))
        assertEquals(setOf(credit, atB2), ids("from" to c.today().minusDays(2).toString(), "to" to c.today().minusDays(1).toString()))
        assertEquals(setOf(atB2), ids("q" to "hoteleria del"))
        val dte = c.sale(credit).read<String>("$.fel.number")
        assertEquals(setOf(credit), ids("q" to dte))
        assertEquals(setOf(credit), ids("q" to c.sale(credit).read<String>("$.number")))
        val page = c.auditor.get(SALES, "size" to "1")
        assertEquals(1, page.read<List<Any>>("$.items").size)
        assertEquals(true, page.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-SAL-001-05 invalid parameters`() {
        val c = company()
        listOf(
            "status" to "PAGADA",
            "felStatus" to "DEMO",
            "condition" to "X",
            "customerId" to "abc",
            "from" to "2026-13-01",
            "q" to "x".repeat(51),
            "foo" to "1",
        ).forEach { (name, value) ->
            c.auditor.get(SALES, name to value).expectError(400, "QUERY_PARAM_INVALID").also {
                assertEquals(name, it.read<String>("$.params.param"))
            }
        }
        c.auditor.get(SALES, "from" to "2026-11-10", "to" to "2026-11-01").expectError(400, "QUERY_PARAM_INVALID")
        c.auditor.get(SALES, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-SAL-001-06 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val aSale = a.issued(a.body())
        val bSale = b.issued(b.body())
        assertEquals(listOf(bSale), b.auditor.get(SALES).read<List<String>>("$.items[*].id"))
        assertEquals(emptyList<String>(), b.auditor.get(SALES, "customerId" to a.credit.toString()).read<List<String>>("$.items[*].id"))
        assertFalse(
            b.auditor
                .get(SALES)
                .body()
                .contains(a.sale(aSale).read<String>("$.fel.uuid")),
        )
        // RLS alone, with no tenant in the query: the application role bound to B sees B's rows of every sales table, none of A's.
        listOf("sale", "sale_line", "customer_balance", "sale_fel_outbox").forEach { table ->
            val mine = b.query("SELECT count(*) AS n FROM $table").single()["n"] as Long
            assertEquals(mine, b.appCount("SELECT count(*) FROM $table"), table)
            assertEquals(0L, b.appCount("SELECT count(*) FROM $table WHERE tenant_id = '${a.tenant}'"), table)
        }
        signedIn(a.tenant, "customer.read").get(SALES).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals("sale.read", it.read<String>("$.params.permission"))
        }
    }

    @Test
    fun `TC-SAL-001-07 the DTE's series, series-number and authorisation, never another company's`() {
        val a = company()
        val id = a.issued(a.body())
        a.issued(a.body())
        val sale = a.sale(id)
        val series = sale.read<String>("$.fel.series")
        val serial = "$series-${sale.read<String>("$.fel.number")}"
        val authorisation = sale.read<String>("$.fel.uuid")

        fun SalesCompany.ids(q: String) = auditor.get(SALES, "q" to q).andExpect(status().isOk).read<List<String>>("$.items[*].id")
        assertTrue(id in a.ids(series.lowercase()))
        assertEquals(listOf(id), a.ids(serial))
        assertEquals(listOf(id), a.ids(serial.lowercase()))
        assertEquals(listOf(id), a.ids(authorisation))
        assertEquals(listOf(id), a.ids(authorisation.uppercase()))
        // Another company finds nothing with the same texts, and an authorisation of no sale finds nothing.
        val b = company()
        b.issued(b.body())
        assertEquals(emptyList<String>(), b.ids(serial))
        assertEquals(emptyList<String>(), b.ids(authorisation))
        assertEquals(emptyList<String>(), a.ids(UUID.randomUUID().toString()))
    }

    @Test
    fun `TC-SAL-002-02 body with lines and entries`() {
        val c = company()
        val id =
            c.issued(
                c.body(
                    listOf(c.line(c.goods, 120_000, 5_000), c.line(c.service, 1_000, 520_000, "Noviembre 2026, puesto 3")),
                    discount = 20_000,
                    discountProof = c.discountProof(1_120_000, 20_000),
                ),
            )
        val page = c.accountant.get("$SALES/$id").andExpect(status().isOk)
        assertEquals("\"${page.read<Number>("$.version")}\"", page.andReturn().response.getHeader("ETag"))
        assertEquals(listOf(1, 2), page.read<List<Int>>("$.lines[*].lineNo"))
        assertEquals(listOf(600_000, 520_000), page.read<List<Number>>("$.lines[*].amount").map { it.toInt() })
        assertEquals(listOf(526_148, 455_995), page.read<List<Number>>("$.lines[*].base").map { it.toInt() })
        assertEquals(listOf(63_138, 54_719), page.read<List<Number>>("$.lines[*].vat").map { it.toInt() })
        assertEquals(listOf(5_000, 520_000), page.read<List<Number>>("$.lines[*].listPrice").map { it.toInt() })
        assertEquals(312_000, page.read<Number>("$.lines[0].cost").toInt())
        assertNull(page.read<Any?>("$.lines[1].cost"))
        assertEquals("Noviembre 2026, puesto 3", page.read("$.lines[1].description"))
        assertEquals("POSTED", page.read("$.entry.status"))
        assertEquals("POSTED", page.read("$.costEntry.status"))
        // A named customer's sale: until the end of the following month (BR-SAL-001).
        assertEquals(
            java.time.YearMonth
                .from(c.today())
                .plusMonths(1)
                .atEndOfMonth()
                .toString(),
            page.read("$.voidableUntil"),
        )
        assertNotNull(page.read<String>("$.issuedBy.name"))
        // The seller holds no stock_cost.read: no cost.
        assertNull(c.seller.get("$SALES/$id").read<Any?>("$.lines[0].cost"))
    }

    @Test
    fun `TC-SAL-002-03 a rejected and a voided sale`() {
        // Midday: the worker runs 61 minutes ahead and dates the rejected sale's stock return then, so near midnight it would fall on
        // tomorrow and today's second sale of the product would be refused (INV_MOVEMENT_BEFORE_LAST).
        clock.setTo(today(clock).atTime(12, 0).atZone(BusinessDate.ZONE).toInstant())
        val c = company()
        // Rejected by the worker, so no person voided it (`voidedBy` null).
        mode(SimulatedMode.UNREACHABLE)
        val rejected = c.issued(c.body())
        mode(SimulatedMode.REJECT)
        runWorkerFor(c)
        mode(SimulatedMode.SUCCEED)
        val voided = c.issued(c.body())
        c.void(voided).andExpect(status().isOk)
        val r = c.sale(rejected)
        assertEquals("ANULADA" to "RECHAZADO", r.read<String>("$.status") to r.read<String>("$.felStatus"))
        assertNotNull(r.read<String>("$.fel.rejectCode"))
        assertEquals(0, r.read<Number>("$.balance").toInt())
        assertEquals("VOIDED" to "VOIDED", r.read<String>("$.entry.status") to r.read<String>("$.costEntry.status"))
        assertNotNull(r.read<String>("$.reversal.number"))
        assertNotNull(r.read<String>("$.costReversal.number"))
        assertNull(r.read<Any?>("$.voidableUntil"))
        assertNull(r.read<Any?>("$.voidedBy"))
        val v = c.sale(voided)
        assertEquals("ANULADA" to "ANULADO", v.read<String>("$.status") to v.read<String>("$.felStatus"))
        assertNotNull(v.read<String>("$.voidReason"))
        assertNotNull(v.read<String>("$.voidedBy.id"))
        assertNotNull(v.read<String>("$.fel.cancelledAt"))
        assertNull(v.read<Any?>("$.voidableUntil"))
    }

    @Test
    fun `TC-SAL-002-04 not found, tenant isolation, no permission`() {
        val a = company()
        val id = a.issued(a.body())
        val b = company()
        b.auditor.get("$SALES/$id").expectError(404, "RESOURCE_NOT_FOUND")
        b.auditor.get("$SALES/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        b.auditor.get("$SALES/abc").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(a.tenant, "customer.read").get("$SALES/$id").expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals("sale.read", it.read<String>("$.params.permission"))
        }
    }

    @Test
    fun `TC-SAL-002-05 the bank account of a cash sale only for bank-read (L3)`() {
        val c = company()
        val id = c.issued(c.cash(extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-15B"}"""))
        // The accountant holds bank.read: the account is named, on the page and in the list.
        val named = c.accountant.get("$SALES/$id").andExpect(status().isOk)
        assertEquals("BANK_ACCOUNT", named.read("$.receivedIn.kind"))
        assertEquals(c.bank.toString(), named.read("$.receivedIn.bankAccount.id"))
        assertEquals("BI Monetaria", named.read("$.receivedIn.bankAccount.name"))
        assertEquals(listOf(c.bank.toString()), c.accountant.get(SALES).read<List<String>>("$.items[*].receivedIn.bankAccount.id"))
        // The auditor holds sale.read only: the kind, without the account, in both.
        val page = c.auditor.get("$SALES/$id").andExpect(status().isOk)
        assertEquals("BANK_ACCOUNT", page.read("$.receivedIn.kind"))
        assertFalse(page.read<Map<String, Any?>>("$.receivedIn").containsKey("bankAccount"))
        val list = c.auditor.get(SALES).andExpect(status().isOk)
        assertEquals(listOf("BANK_ACCOUNT"), list.read<List<String>>("$.items[*].receivedIn.kind"))
        assertFalse(list.read<Map<String, Any?>>("$.items[0].receivedIn").containsKey("bankAccount"))
    }
}
