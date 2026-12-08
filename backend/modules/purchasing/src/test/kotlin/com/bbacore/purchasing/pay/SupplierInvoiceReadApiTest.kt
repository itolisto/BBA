package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.util.UUID

/** UC-PAY-001, UC-PAY-002, UC-PAY-005 and UC-PUR-010: the reads of supplier invoices, payables and open orders. */
class SupplierInvoiceReadApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun ids(
        c: PayCompany,
        vararg q: Pair<String, String>,
    ): List<String> =
        c.reader
            .get(INVOICES, *q)
            .andExpect(status().isOk)
            .read("$.items[*].id")

    // ---- UC-PAY-001 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-001-02 body and default order`() {
        val c = company()
        val yesterday = c.recorded(c.body(date = c.today().minusDays(1)))
        val second = c.recorded()
        val third = c.recorded(c.body(extra = """"costCenterId":"${c.cc}","notes":"Nota""""))
        val list = c.reader.get(INVOICES).andExpect(status().isOk)
        assertEquals(listOf(third, second, yesterday), list.read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(3, 2, 1).map { "CMP-${c.today().year}-00000$it" },
            list.read<List<String>>("$.items[*].number"),
        )
        assertFalse(list.read<Boolean>("$.page.hasNext"))
        assertNull(list.read<Map<String, Any?>>("$.page")["total"], "no total")
        val item = "$.items[0]"
        assertEquals("CONTABILIZADA", list.read<String>("$item.status"))
        assertEquals(c.supplier.toString(), list.read<String>("$item.supplier.id"))
        listOf("code", "legalName", "nit", "status").forEach { assertNotNull(list.read<Any>("$item.supplier.$it")) }
        assertEquals("A1", list.read<String>("$item.dteSeries"))
        assertNotNull(list.read<String>("$item.dteNumber"))
        assertNull(list.read<Any?>("$item.dteAuthorization"))
        assertEquals(c.today().toString(), list.read<String>("$item.invoiceDate"))
        assertEquals(c.today().plusDays(30).toString(), list.read<String>("$item.dueDate"))
        assertEquals(c.today().toString(), list.read<String>("$item.stockDate"))
        assertEquals("0101", list.read<String>("$item.branch.code"))
        assertEquals("11", list.read<String>("$item.costCenter.code"))
        assertNull(list.read<Any?>("$item.businessLine"))
        assertNull(list.read<Any?>("$item.project"))
        assertNull(list.read<Any?>("$item.purchaseOrder"))
        assertTrue(list.read<Boolean>("$item.vatCredit"))
        assertEquals(1200, list.read<Int>("$item.vatRate"))
        assertEquals("GTQ", list.read<String>("$item.currency"))
        assertEquals(112_000, list.read<Any>("$item.total").long())
        assertEquals(100_000, list.read<Any>("$item.base").long())
        assertEquals(12_000, list.read<Any>("$item.vat").long())
        assertEquals(list.read<Any>("$item.total").long(), list.read<Any>("$item.balance").long())
        assertEquals(1, list.read<Int>("$item.lineCount"))
        assertEquals("Nota", list.read<String>("$item.notes"))
        assertEquals("POSTED", list.read<String>("$item.entry.status"))
        assertTrue(list.read<String>("$item.entry.number").startsWith("CO-"))
        assertNull(list.read<Any?>("$item.reversal"))
        assertEquals(c.idOf(c.accountant).toString(), list.read<String>("$item.recordedBy.id"))
        assertNotNull(list.read<String>("$item.recordedBy.name"))
        assertNull(list.read<Any?>("$item.voidReason"))
        assertNull(list.read<Any?>("$item.voidedAt"))
        assertNull(list.read<Any?>("$item.voidedBy"))
        assertEquals(1, list.read<Int>("$item.version"))
        assertTrue(list.read<Map<String, Any?>>(item).keys.containsAll(listOf("createdAt", "createdBy", "updatedAt", "updatedBy")))
        assertNull(list.read<Any?>("$item.lines"), "the lines are the invoice page's (UC-PAY-002)")
    }

    @Test
    fun `TC-PAY-001-03 sort and invalid sort`() {
        val c = company()
        val long = c.supplier(creditDays = 60)
        val a = c.recorded(c.body(listOf(c.expense(30_000)), supplier = long))
        val b = c.recorded(c.body(listOf(c.expense(10_000))))
        val d = c.recorded(c.body(listOf(c.expense(20_000))))
        val e = c.recorded(c.body(listOf(c.expense(20_000)), supplier = c.supplier(creditDays = 0)))
        assertEquals(listOf(b) + listOf(d, e).sorted() + a, ids(c, "sort" to "total"))
        assertEquals(listOf(e, d, b, a), ids(c, "sort" to "-number"))
        assertEquals(e, ids(c, "sort" to "dueDate").first())
        assertEquals(a, ids(c, "sort" to "dueDate").last())
        val refused = c.reader.get(INVOICES, "sort" to "supplier").refused(400, "SORT_FIELD_INVALID")
        assertEquals(listOf("dueDate", "invoiceDate", "number", "total"), refused.read<List<String>>("$.params.allowed"))
    }

    @Test
    fun `TC-PAY-001-04 filters`() {
        val c = company()
        val other = c.supplier()
        val old = c.recorded(c.body(date = c.today().minusDays(10), number = "ABC-77123"))
        val voided = c.recorded(c.body(date = c.today().minusDays(5))).also { c.voided(it) }
        val order = c.approvedOrder(listOf(c.po.expense(10_000)))
        val billing = c.recorded(c.body(listOf(c.expense(10_000, orderLine = 1)), order = order))
        val ofOther = c.recorded(c.body(supplier = other))
        assertEquals(setOf(ofOther), ids(c, "supplierId" to other.toString()).toSet())
        assertEquals(listOf(voided), ids(c, "status" to "ANULADA"))
        assertEquals(setOf(old, voided, billing, ofOther), ids(c, "status" to "ANULADA", "status" to "CONTABILIZADA").toSet())
        assertEquals(listOf(voided), ids(c, "from" to c.today().minusDays(6).toString(), "to" to c.today().minusDays(4).toString()))
        assertEquals(listOf(billing), ids(c, "purchaseOrderId" to order))
        assertEquals(listOf(old), ids(c, "q" to "c-77"))
        val number = c.reader.get("$INVOICES/$voided").read<String>("$.number")
        assertEquals(listOf(voided), ids(c, "q" to number.takeLast(6)))
        assertEquals(setOf(old, billing, ofOther), ids(c, "open" to "true").toSet())
        assertEquals(listOf(voided), ids(c, "open" to "false"))
        val one = c.reader.get(INVOICES, "size" to "1")
        assertEquals(1, one.read<List<Any>>("$.items").size)
        assertTrue(one.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-PAY-001-05 invalid parameters`() {
        val c = company()
        listOf(
            "status" to "PAGADA",
            "supplierId" to "abc",
            "purchaseOrderId" to "abc",
            "from" to "2026-13-01",
            "open" to "maybe",
            "q" to "x".repeat(51),
            "foo" to "1",
        ).forEach { (name, value) ->
            assertEquals(
                name,
                c.reader
                    .get(INVOICES, name to value)
                    .refused(400, "QUERY_PARAM_INVALID")
                    .read<String>("$.params.param"),
            )
        }
        val reversed = c.reader.get(INVOICES, "from" to c.today().toString(), "to" to c.today().minusDays(1).toString())
        assertEquals("from", reversed.refused(400, "QUERY_PARAM_INVALID").read<String>("$.params.param"))
        c.reader.get(INVOICES, "size" to "201").refused(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-PAY-001-06 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val ofA = a.recorded()
        val ofB = b.recorded()
        assertEquals(listOf(ofB), ids(b))
        assertTrue(ids(b, "supplierId" to a.supplier.toString()).isEmpty())
        assertFalse(
            b.reader
                .get(INVOICES)
                .read<List<String>>("$.items[*].id")
                .contains(ofA),
        )
        val refused = b.treasurer.get(INVOICES).refused(403, "AUTH_FORBIDDEN")
        assertEquals(INV_READ, refused.read<String>("$.params.permission"))
        // RLS on its own (ADR-0004): bound to B, the application role sees none of A's rows, whatever the query names.
        listOf("supplier_invoice", "supplier_invoice_line", "supplier_balance").forEach {
            assertEquals(0, b.appCount("SELECT count(*) FROM $it WHERE tenant_id = '${a.tenant}'"), it)
            assertEquals(1, b.appCount("SELECT count(*) FROM $it"), it)
        }
    }

    // ---- UC-PAY-002 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-002-02 body with lines and entry`() {
        val c = company()
        val id = c.recorded(c.body(listOf(c.inventory(c.p1, 12_000, 44_800), c.expense(112_000, description = "Fumigación"))))
        val page =
            c.reader
                .get("$INVOICES/$id")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals(listOf(1, 2), page.read<List<Int>>("$.lines[*].lineNo"))
        assertEquals(listOf("INVENTARIO", "GASTO"), page.read<List<String>>("$.lines[*].kind"))
        assertEquals(c.p1.toString(), page.read<String>("$.lines[0].product.id"))
        assertNull(page.read<Any?>("$.lines[0].orderLineNo"))
        assertEquals(Codes.INVENTORY, page.read<String>("$.lines[0].account.code"), "the INVENTORY role's account")
        assertEquals(Codes.EXPENSE, page.read<String>("$.lines[1].account.code"))
        assertNull(page.read<Any?>("$.lines[1].product"))
        assertEquals("Fumigación", page.read<String>("$.lines[1].description"))
        assertEquals(listOf(12_000L, 1000L), page.read<List<Any>>("$.lines[*].quantity").map { it.long() })
        assertEquals(listOf(44_800L, 112_000L), page.read<List<Any>>("$.lines[*].unitPrice").map { it.long() })
        assertEquals(listOf(537_600L, 112_000L), page.read<List<Any>>("$.lines[*].amount").map { it.long() })
        assertEquals(listOf(480_000L, 100_000L), page.read<List<Any>>("$.lines[*].base").map { it.long() })
        assertEquals(listOf(57_600L, 12_000L), page.read<List<Any>>("$.lines[*].vat").map { it.long() })
        assertEquals("POSTED", page.read<String>("$.entry.status"))
        assertNull(page.read<Any?>("$.reversal"))
        assertEquals(c.idOf(c.accountant).toString(), page.read<String>("$.recordedBy.id"))
        assertNotNull(page.read<String>("$.recordedBy.name"))
    }

    @Test
    fun `TC-PAY-002-03 a voided invoice`() {
        val c = company()
        val id = c.recorded()
        c.void(id, reason = "Serie equivocada").andExpect(status().isOk)
        val page = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals("ANULADA", page.read<String>("$.status"))
        assertEquals(0, page.read<Any>("$.balance").long())
        assertEquals("VOIDED", page.read<String>("$.entry.status"))
        assertTrue(page.read<String>("$.reversal.number").startsWith("RV-"))
        assertEquals("Serie equivocada", page.read<String>("$.voidReason"))
        assertNotNull(page.read<String>("$.voidedAt"))
        assertEquals(c.idOf(c.finance).toString(), page.read<String>("$.voidedBy.id"))
        assertNotNull(page.read<String>("$.voidedBy.name"))
    }

    @Test
    fun `TC-PAY-002-04 not found, tenant isolation, no permission`() {
        val a = company()
        val b = company()
        val id = a.recorded()
        b.reader.get("$INVOICES/$id").refused(404, "RESOURCE_NOT_FOUND")
        b.reader.get("$INVOICES/${UUID.randomUUID()}").refused(404, "RESOURCE_NOT_FOUND")
        b.reader.get("$INVOICES/abc").refused(404, "RESOURCE_NOT_FOUND")
        val refused = a.treasurer.get("$INVOICES/$id").refused(403, "AUTH_FORBIDDEN")
        assertEquals(INV_READ, refused.read<String>("$.params.permission"))
    }

    // ---- UC-PAY-005 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-005-02 buckets at their limits`() {
        val c = company()
        val s = c.supplier(creditDays = 0)
        val asOf = c.today()
        // T-AR (BR-PAY-007 as revised): six buckets, 91-120 and over 120.
        val days = listOf(0L, 1, 30, 31, 60, 61, 90, 91, 120, 121)
        days.forEach { c.recorded(c.body(listOf(c.expense(1000 + it)), supplier = s, date = asOf.minusDays(it))) }
        val zero = c.supplier(creditDays = 0)
        c.recorded(c.body(listOf(c.expense(5000)), supplier = zero))
        val answer = c.treasurer.get(PAYABLES, "asOf" to asOf.toString()).andExpect(status().isOk)
        assertEquals(asOf.toString(), answer.read<String>("$.asOf"))
        val row = answer.read<List<Map<String, Any?>>>("$.items").single { it["supplier"].toString().contains(s.toString()) }
        assertEquals(1000L, row["current"].long())
        assertEquals(1001L + 1030, row["due1To30"].long())
        assertEquals(1031L + 1060, row["due31To60"].long())
        assertEquals(1061L + 1090, row["due61To90"].long())
        assertEquals(1091L + 1120, row["due91To120"].long())
        assertEquals(1121L, row["dueOver120"].long())
        assertEquals(null, row["dueOver90"], "the bucket of five is gone")
        assertEquals(days.sumOf { 1000 + it }, row["total"].long())
        assertEquals(10L, row["invoiceCount"].long())
        val other = answer.read<List<Map<String, Any?>>>("$.items").single { it["supplier"].toString().contains(zero.toString()) }
        assertEquals(5000L, other["current"].long())
    }

    @Test
    fun `TC-PAY-005-03 a past date`() {
        val now = clock.instant()
        clock.setTo(now.minus(Duration.ofDays(10)))
        val c = company()
        val s = c.supplier(creditDays = 0)
        val early = c.recorded(c.body(supplier = s, date = c.today().minusDays(1)))
        c.voided(early)
        clock.reset()
        val accountant = signedIn(c.tenant, INV_READ, INV_POST)
        val finance = signedIn(c.tenant, INV_READ, INV_VOID)
        val treasurer = signedIn(c.tenant, PAY_READ)
        val today = c.today()
        val d = today.minusDays(5)
        // Each recorded on its date.
        c.recordedOn(today.minusDays(7), c.body(listOf(c.expense(7000)), supplier = s, date = today.minusDays(7)))
        c.recordedOn(today.minusDays(2), c.body(listOf(c.expense(2000)), supplier = s, date = today.minusDays(2)))
        val late = c.recordedOn(today.minusDays(8), c.body(listOf(c.expense(8000)), supplier = s, date = today.minusDays(8)))
        c.void(late, by = finance, version = 1).andExpect(status().isOk)
        // Dated before D but recorded today, after D: posted now, so it counts at D from its invoice date (BR-PAY-007; user, 2026-12-07).
        c.record(c.body(listOf(c.expense(500)), supplier = s, date = today.minusDays(6)), by = accountant).andExpect(status().isCreated)
        val row = treasurer.get(PAYABLES, "asOf" to d.toString()).read<List<Map<String, Any?>>>("$.items").single()
        assertEquals(
            15_500L,
            row["total"].long(),
            "dated on or before D and posted now; the one voided after D counts, the one voided before does not",
        )
        assertEquals(3L, row["invoiceCount"].long())
        assertEquals(15_500L, row["due1To30"].long(), "aged against D")
        assertTrue(treasurer.get(PAYABLES).read<List<Any>>("$.items").isNotEmpty())
        assertEquals(9_500L, treasurer.get(PAYABLES).read<Any>("$.totals.total").long(), "today: the live ones only")
    }

    @Test
    fun `TC-PAY-005-04 order, sort and totals`() {
        val c = company()
        val first = c.supplier()
        val second = c.supplier()
        val small = c.supplier()
        val voidedOnly = c.supplier()
        c.recorded(c.body(listOf(c.expense(500)), supplier = second))
        c.recorded(c.body(listOf(c.expense(500)), supplier = first))
        c.recorded(c.body(listOf(c.expense(300)), supplier = small))
        c.voided(c.recorded(c.body(listOf(c.expense(900)), supplier = voidedOnly)))

        fun suppliers(vararg q: Pair<String, String>) =
            c.treasurer
                .get(PAYABLES, *q)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].supplier.id")
                .map { UUID.fromString(it) }
        assertEquals(listOf(first, second, small), suppliers())
        assertEquals(listOf(first, second, small), suppliers("sort" to "name"))
        assertEquals(listOf(small, second, first), suppliers("sort" to "-name"))
        val refused = c.treasurer.get(PAYABLES, "sort" to "nit").refused(400, "SORT_FIELD_INVALID")
        assertEquals(listOf("name", "total"), refused.read<List<String>>("$.params.allowed"))
        val one = c.treasurer.get(PAYABLES, "size" to "1")
        assertEquals(1, one.read<List<Any>>("$.items").size)
        assertTrue(one.read<Boolean>("$.page.hasNext"))
        assertEquals(3, one.read<Any>("$.page.total").long())
        assertEquals(1300, one.read<Any>("$.totals.total").long())
        assertEquals(3, one.read<Any>("$.totals.invoiceCount").long())
        assertFalse(suppliers("size" to "200").contains(voidedOnly))
    }

    @Test
    fun `TC-PAY-005-05 invalid parameters`() {
        val c = company()
        listOf(
            "asOf" to c.today().plusDays(1).toString(),
            "asOf" to "23/11/2026",
            "supplierId" to "abc",
            "foo" to "1",
        ).forEach { (name, value) ->
            assertEquals(
                name,
                c.treasurer
                    .get(PAYABLES, name to value)
                    .refused(400, "QUERY_PARAM_INVALID")
                    .read<String>("$.params.param"),
            )
        }
        c.treasurer.get(PAYABLES, "size" to "201").refused(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-PAY-005-06 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        a.recorded()
        b.recorded(b.body(listOf(b.expense(5000))))
        val answer = b.treasurer.get(PAYABLES).andExpect(status().isOk)
        assertEquals(listOf(b.supplier.toString()), answer.read<List<String>>("$.items[*].supplier.id"))
        assertEquals(5000, answer.read<Any>("$.totals.total").long())
        assertTrue(
            b.treasurer
                .get(PAYABLES, "supplierId" to a.supplier.toString())
                .read<List<Any>>("$.items")
                .isEmpty(),
        )
        val refused = b.reader.get(PAYABLES).refused(403, "AUTH_FORBIDDEN")
        assertEquals(PAY_READ, refused.read<String>("$.params.permission"))
    }

    // ---- UC-PUR-010 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-010-01 open orders and their pending`() {
        val c = company()
        val approved = c.approvedOrder(listOf(c.po.expense(10_000)))
        val partial = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 4000), c.po.expense(10_000)))
        c.recorded(c.body(listOf(c.inventory(c.p1, 6000, 4000, orderLine = 1), c.expense(10_000, orderLine = 2)), order = partial))
        c.voided(c.recorded(c.body(listOf(c.inventory(c.p1, 1000, 4000, orderLine = 1)), order = partial)))
        val full =
            c
                .approvedOrder(
                    listOf(c.po.expense(10_000)),
                ).also { c.recorded(c.body(listOf(c.expense(10_000, orderLine = 1)), order = it)) }
        c.po.pending()
        c.po.approved().also { c.po.cancel(it) }
        c.approvedOrder(listOf(c.po.expense(10_000)), supplier = c.supplier())
        assertEquals("FACTURADA", c.orderStatus(full))
        val answer = c.accountant.get(OPEN_ORDERS, "supplierId" to c.supplier.toString()).andExpect(status().isOk)
        assertEquals(listOf(approved, partial), answer.read<List<String>>("$.items[*].id"))
        val order = "$.items[1]"
        assertEquals("FACTURADA_PARCIAL", answer.read<String>("$order.status"))
        assertEquals(listOf(1), answer.read<List<Int>>("$order.lines[*].lineNo"), "a fully billed line is left out")
        assertEquals(12_000, answer.read<Any>("$order.lines[0].quantity").long())
        assertEquals(6000, answer.read<Any>("$order.lines[0].invoicedQuantity").long(), "the voided invoice does not count")
        assertEquals(6000, answer.read<Any>("$order.lines[0].pendingQuantity").long())
        assertEquals(24_000, answer.read<Any>("$order.lines[0].pendingAmount").long())
        assertEquals(24_000, answer.read<Any>("$order.pendingAmount").long())
        assertEquals("0101", answer.read<String>("$order.branch.code"))
        assertEquals(10_000, answer.read<Any>("$.items[0].pendingAmount").long())
    }

    @Test
    fun `TC-PUR-010-02 fixed order and no sort`() {
        val c = company()
        val older = c.approvedOrder(listOf(c.po.expense(10_000)), orderDate = c.today().minusDays(3))
        val a = c.approvedOrder(listOf(c.po.expense(10_000)))
        val b = c.approvedOrder(listOf(c.po.expense(10_000)))
        val oldest = c.approvedOrder(listOf(c.po.expense(10_000)), orderDate = c.today().minusDays(5))
        val answer = c.accountant.get(OPEN_ORDERS, "supplierId" to c.supplier.toString())
        assertEquals(listOf(oldest, older, a, b), answer.read<List<String>>("$.items[*].id"))
        listOf("sort" to "number", "page" to "2").forEach { (name, value) ->
            val refused = c.accountant.get(OPEN_ORDERS, "supplierId" to c.supplier.toString(), name to value)
            assertEquals(name, refused.refused(400, "QUERY_PARAM_INVALID").read<String>("$.params.param"))
        }
    }

    @Test
    fun `TC-PUR-010-03 invalid parameters`() {
        val c = company()
        assertEquals(
            "supplierId",
            c.accountant
                .get(OPEN_ORDERS)
                .refused(400, "QUERY_PARAM_INVALID")
                .read<String>("$.params.param"),
        )
        assertEquals(
            "supplierId",
            c.accountant
                .get(OPEN_ORDERS, "supplierId" to "abc")
                .refused(400, "QUERY_PARAM_INVALID")
                .read<String>("$.params.param"),
        )
        assertEquals(
            "foo",
            c.accountant
                .get(OPEN_ORDERS, "supplierId" to c.supplier.toString(), "foo" to "1")
                .refused(400, "QUERY_PARAM_INVALID")
                .read<String>("$.params.param"),
        )
    }

    @Test
    fun `TC-PUR-010-04 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        a.approvedOrder(listOf(a.po.expense(10_000)))
        assertTrue(
            b.accountant
                .get(OPEN_ORDERS, "supplierId" to a.supplier.toString())
                .read<List<Any>>("$.items")
                .isEmpty(),
        )
        val refused =
            a.po.reviewer
                .get(OPEN_ORDERS, "supplierId" to a.supplier.toString())
                .refused(403, "AUTH_FORBIDDEN")
        assertEquals(INV_POST, refused.read<String>("$.params.permission"))
    }
}
