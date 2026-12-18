package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 12c stage 4: the revision of an approved order after a rejected difference (UC-PUR-011..015, BR-PUR-010; ADR-0017,
 * amendment 5) and the comparison again (UC-PAY-014, BR-PAY-023), with the database's guards broken as the owner role.
 */
class PurchaseOrderRevisionApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun PayCompany.approver(): TestClient = signedIn(tenant, "supplier_invoice.read", "supplier_invoice.approve")

    /** An approved level-1 order: line 1, 12 units of p1 at Q10.00; line 2, a GASTO of Q150.00. */
    private fun PayCompany.order(): String = approvedOrder(listOf(po.inventory(p1, 12_000, 1000), po.expense(15_000)))

    /** An invoice of [quantity] thousandths of line 1 at [price] a unit, its difference rejected by another person. */
    private fun PayCompany.rejected(
        order: String,
        quantity: Long = 6000,
        price: Long = 1100,
        supplier: UUID = this.supplier,
    ): String {
        val id =
            record(body(listOf(inventory(p1, quantity, price, orderLine = 1)), supplier = supplier, order = order, number = dte()))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        approver()
            .post("/api/v1/supplier-invoices/$id/reject-difference", """{"reason":"Precio distinto"}""", ifMatch(1))
            .andExpect(status().isOk)
        return id
    }

    private fun propose(
        by: TestClient,
        order: String,
        version: Long,
        body: String,
    ): ResultActions = by.post("$ORDERS/$order/revisions", body, ifMatch(version))

    private fun act(
        by: TestClient,
        order: String,
        n: Int,
        action: String,
        version: Long = 2,
        body: String? = null,
    ): ResultActions = by.post("$ORDERS/$order/revisions/$n/$action", body, ifMatch(version))

    private fun price(
        invoice: String,
        unitPrice: Long = 1100,
        extra: String = "",
    ) =
        """{"invoiceId":"$invoice","reason":"El proveedor subió el precio","lines":[{"lineNo":1,"quantity":12000,"unitPrice":$unitPrice}$extra]}"""

    private fun compare(
        c: PayCompany,
        id: String,
        version: Long = c.invoiceVersion(id),
    ): ResultActions = c.accountant.post("/api/v1/supplier-invoices/$id/compare", null, ifMatch(version))

    private fun PayCompany.invoiceVersion(id: String): Long =
        (query("SELECT version FROM supplier_invoice WHERE id = ?::uuid", id).single()["version"] as Number).toLong()

    /** UC-SUP-008: [supplier] made [status] by the logistics manager, at the version a reader sees. */
    private fun PayCompany.stop(
        supplier: UUID,
        status: String = "INACTIVO",
    ): ResultActions {
        val version = signedIn(tenant, "supplier.read").get("/api/v1/suppliers/$supplier").read<Int>("$.version")
        return logistics.post(
            "/api/v1/suppliers/$supplier/deactivate",
            """{"status":"$status","reason":"Revisión"}""",
            ifMatch(version),
        )
    }

    /** UC-SUP-008 E6: both stops of [supplier] refused with these counts. */
    private fun PayCompany.refusedStop(
        supplier: UUID,
        orders: Int,
        waitingInvoices: Int,
    ) = listOf("INACTIVO", "BLOQUEADO").forEach {
        val answer = stop(supplier, it).andExpect(status().isConflict)
        assertEquals("SUP_HAS_OPEN_ORDERS", answer.read<String>("$.code"), "$supplier $it")
        assertEquals(orders, answer.read<Int>("$.params.orders"), "$supplier $it")
        assertEquals(waitingInvoices, answer.read<Int>("$.params.waitingInvoices"), "$supplier $it")
    }

    /**
     * UC-SUP-008 E6 (BR-SUP-002, slice T-SUP), here because `purchasing` answers `partners.api.SupplierHolds.openOrders`: each
     * supplier has no balance, so only its orders and waiting invoices keep it from stopping.
     */
    @Test
    fun `TC-SUP-008-05 open orders keep a supplier from stopping`() {
        val c = company()

        fun stop(supplier: UUID) = c.stop(supplier)

        fun refused(
            supplier: UUID,
            orders: Int,
            waitingInvoices: Int,
        ) = c.refusedStop(supplier, orders, waitingInvoices)

        // A draft.
        val drafted = c.supplier()
        c.po.create(c.po.body(listOf(c.po.expense(1000)), supplier = drafted)).andExpect(status().isCreated)
        refused(drafted, 1, 0)
        // An approved order with nothing invoiced.
        val approved = c.supplier()
        c.approvedOrder(listOf(c.po.expense(1000)), supplier = approved)
        refused(approved, 1, 0)
        // An invoice of the whole order at another price, waiting for its authorisation: the order has nothing left to invoice.
        val waiting = c.supplier()
        val billed = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000)), supplier = waiting)
        c
            .record(c.body(listOf(c.inventory(c.p1, 12_000, 1100, orderLine = 1)), supplier = waiting, order = billed))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.status").value("PENDIENTE_AUTORIZACION"))
        refused(waiting, 0, 1)
        // The whole order billed by an invoice whose difference was rejected, and its revision pending: both hold (the rejected
        // invoice since the user's decision of 2026-12-08, TC-SUP-008-06).
        val revised = c.supplier()
        val full = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000)), supplier = revised)
        val invoice = c.rejected(full, quantity = 12_000, supplier = revised)
        propose(c.po.buyer2, full, c.orderVersion(full), price(invoice)).andExpect(status().isCreated)
        refused(revised, 1, 1)
        assertTrue(auditEvents(c.tenant, "supplier.deactivate").isEmpty(), "no event for the refusals")
        // An order rejected at its review holds nothing.
        val closed = c.supplier()
        val rejectedOrder =
            c.po
                .create(c.po.body(listOf(c.po.expense(1000)), supplier = closed))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        c.po.submit(rejectedOrder).andExpect(status().isOk)
        c.po.reject(rejectedOrder).andExpect(status().isOk)
        assertEquals("INACTIVO", stop(closed).andExpect(status().isOk).read<String>("$.status"))
    }

    /**
     * UC-SUP-008 E6 (BR-SUP-002 as revised by the user, 2026-12-08): an invoice whose differences were rejected, with no revision of
     * its order, posts nothing and owes nothing, yet keeps its supplier from stopping until it is compared again or discarded.
     */
    @Test
    fun `TC-SUP-008-06 a rejected invoice keeps its supplier from stopping until it is discarded`() {
        val c = company()
        val held = c.supplier()
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000)), supplier = held)
        // The whole order billed at another price, its difference rejected: the order has nothing left to invoice, no balance.
        val invoice = c.rejected(order, quantity = 12_000, supplier = held)
        assertEquals("DIFERENCIA_RECHAZADA", c.query("SELECT status FROM supplier_invoice WHERE id = ?::uuid", invoice).single()["status"])
        c.refusedStop(held, orders = 0, waitingInvoices = 1)
        assertTrue(auditEvents(c.tenant, "supplier.deactivate").isEmpty(), "no event for the refusals")
        // Discarded, it holds nothing; the order it billed is open again, so it holds until it is cancelled.
        c.accountant
            .post(
                "/api/v1/supplier-invoices/$invoice/discard",
                """{"reason":"Se rechaza la factura"}""",
                ifMatch(c.invoiceVersion(invoice)),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DESCARTADA"))
        c.refusedStop(held, orders = 1, waitingInvoices = 0)
        c.po.cancel(order).andExpect(status().isOk)
        assertEquals("INACTIVO", c.stop(held).andExpect(status().isOk).read<String>("$.status"))
    }

    @Test
    fun `TC-PUR-011-02 TC-PUR-012-01 TC-PAY-014-01 TC-PAY-003-44 TC-PUR-001-08 proposed, approved, applied, compared and posted`() {
        val c = company()
        val order = c.order()
        val other = c.approvedOrder(listOf(c.po.expense(1000)), supplier = c.po.supplier())
        val invoice = c.rejected(order)
        val version = c.orderVersion(order)
        val proposed =
            propose(
                c.po.buyer2,
                order,
                version,
                price(
                    invoice,
                    extra = """,{"kind":"GASTO","description":"Flete","accountId":"${c.account(
                        Codes.EXPENSE,
                    )}","quantity":1000,"unitPrice":2500}""",
                ),
            ).andExpect(status().isCreated)
        assertTrue(
            proposed
                .andReturn()
                .response
                .getHeader("Location")!!
                .endsWith("/revisions/1"),
        )
        assertEquals(1, proposed.read<Int>("$.pendingRevision"))
        assertEquals(version, c.orderVersion(order), "the order waits for the revision's approval")
        assertEquals("PENDIENTE_REVISION", proposed.read<String>("$.revisions[0].status"))
        assertEquals(2, proposed.read<Int>("$.revisions[0].version"))
        assertEquals(1, proposed.read<Int>("$.revisions[0].round.stepCount"))
        assertEquals(listOf(1, 2, 3), proposed.read<List<Int>>("$.revisions[0].lines[*].lineNo"))
        assertEquals(1000, proposed.read<Int>("$.revisions[0].lines[0].unitPriceBefore"))
        assertNull(proposed.read<Any?>("$.revisions[0].lines[2].unitPriceBefore"), "a new line has nothing before")
        // BR-PUR-026, BR-PUR-027 (B3): the kept GASTO line keeps its account, the new one names its own; the cells follow the posting.
        assertEquals(
            listOf(null, Codes.EXPENSE, Codes.EXPENSE),
            proposed.read<List<Map<String, Any?>?>>("$.revisions[0].lines[*].account").map { it?.get("code") },
        )
        assertEquals(
            listOf(Codes.INVENTORY, Codes.EXPENSE, Codes.EXPENSE),
            proposed.read<List<Map<String, Any?>?>>("$.revisions[0].lines[*].cell.account").map { it?.get("code") },
        )
        assertEquals(12 * 1100 + 15_000 + 2500L, proposed.read<Int>("$.revisions[0].total").toLong())
        // While it is pending: no new invoice, no comparison, no cancel, not open for invoicing, a second one refused.
        c
            .record(c.body(listOf(c.inventory(c.p1, 1000, 1000, orderLine = 1)), order = order, number = dte()))
            .andExpect(status().isConflict)
            .also { assertEquals("PAY_ORDER_UNDER_REVISION", it.read<String>("$.code")) }
        compare(c, invoice).andExpect(status().isConflict).also {
            assertEquals("PAY_ORDER_UNDER_REVISION", it.read<String>("$.code"))
            assertEquals(1, it.read<Int>("$.params.revision"))
        }
        propose(c.po.buyer, order, version, price(invoice)).andExpect(status().isConflict).also {
            assertEquals("PUR_REVISION_PENDING", it.read<String>("$.code"))
        }
        assertTrue(
            c.accountant
                .get("$ORDERS/open-for-invoice", "supplierId" to c.supplier.toString())
                .read<List<String>>("$.items[*].id")
                .isEmpty(),
        )
        assertEquals(
            listOf(order),
            c.po.reader
                .get(ORDERS, "revision" to "PENDIENTE")
                .read<List<String>>("$.items[*].id"),
        )
        assertTrue(
            other in
                c.po.reader
                    .get(ORDERS)
                    .read<List<String>>("$.items[*].id"),
            "the filter leaves out the other order",
        )
        // The proposer does not review it; the reviewer approves it (level 1, one step) and applies it.
        act(c.po.buyer2, order, 1, "review").andExpect(status().isForbidden)
        val applied = act(c.po.reviewer, order, 1, "review").andExpect(status().isOk)
        assertEquals("APROBADA", applied.read<String>("$.revisions[0].status"))
        assertEquals(1, applied.read<Int>("$.revisionNo"))
        assertNull(applied.read<Any?>("$.pendingRevision"))
        assertEquals("APROBADA", applied.read<String>("$.status"))
        assertEquals(listOf(1100, 15_000, 2500), applied.read<List<Int>>("$.lines[*].unitPrice"))
        assertEquals(
            listOf(null, Codes.EXPENSE, Codes.EXPENSE),
            applied.read<List<Map<String, Any?>?>>("$.lines[*].account").map {
                it?.get("code")
            },
        )
        assertEquals(12 * 1100 + 15_000 + 2500L, applied.read<Int>("$.total").toLong())
        assertEquals(version + 1, c.orderVersion(order))
        // The invoice compared again has no difference now: it posts, its round left rejected.
        val posted = compare(c, invoice).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", posted.read<String>("$.status"))
        assertEquals(listOf("REJECTED"), posted.read<List<String>>("$.rounds[*].status"))
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PUR-011-09 a line the revision adds names its account and the kept lines keep theirs`() {
        val c = company()
        c.assetClass()
        val order = c.order()
        val invoice = c.rejected(order)
        val version = c.orderVersion(order)

        fun add(extra: String) = propose(c.po.buyer2, order, version, price(invoice, extra = extra))

        fun gasto(account: String?) =
            """,{"kind":"GASTO","description":"Flete",""" + (account?.let { """"accountId":"${c.account(it)}",""" } ?: "") +
                """"quantity":1000,"unitPrice":2500}"""
        // E10: no account on an added GASTO line; the number it would take is 3.
        assertEquals(3, add(gasto(null)).expectError(422, "PUR_LINE_ACCOUNT_REQUIRED").read<Int>("$.params.lineNo"))
        // E11: an account on an INVENTARIO line; an account that is no asset account on an ACTIVO_FIJO line; an account the invoice
        // would refuse on a GASTO line.
        val inventory = """,{"kind":"INVENTARIO","productId":"${c.p2}","accountId":"${c.account(
            Codes.EXPENSE,
        )}","quantity":1000,"unitPrice":100}"""
        assertEquals("NOT_FOR_INVENTORY", add(inventory).expectError(422, "PUR_LINE_ACCOUNT_NOT_ALLOWED").read<String>("$.params.reason"))
        val asset = """,{"kind":"ACTIVO_FIJO","description":"Laptop","accountId":"${c.account(
            Codes.EXPENSE,
        )}","quantity":1000,"unitPrice":100}"""
        assertEquals("ASSET_ACCOUNT", add(asset).expectError(422, "PUR_LINE_ACCOUNT_NOT_ALLOWED").read<String>("$.params.reason"))
        assertEquals(
            "EXPENSE_ACCOUNT",
            add(gasto(Codes.GROUP)).expectError(422, "PUR_LINE_ACCOUNT_NOT_ALLOWED").read<String>("$.params.reason"),
        )
        // An existing line takes no account in the body: it keeps the order's.
        val existing =
            """{"invoiceId":"$invoice","reason":"El proveedor subió el precio","lines":[{"lineNo":1,"quantity":12000,"unitPrice":1100},""" +
                """{"lineNo":2,"quantity":1000,"unitPrice":15000,"accountId":"${c.account(Codes.OTHER_EXPENSE)}"}]}"""
        assertEquals(
            listOf("lines[1].accountId" to "NOT_ALLOWED_VALUE"),
            propose(c.po.buyer2, order, version, existing).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(version, c.orderVersion(order))
        assertEquals(emptyList<Any>(), c.query("SELECT 1 FROM purchase_order_revision WHERE order_id = ?::uuid", order))
        // Accepted: the account of the added line is the revision's, then the order's once approved, and the database agrees.
        add(gasto(Codes.OTHER_EXPENSE)).andExpect(status().isCreated)
        val applied = act(c.po.reviewer, order, 1, "review").andExpect(status().isOk)
        assertEquals(
            listOf(null, Codes.EXPENSE, Codes.OTHER_EXPENSE),
            applied.read<List<Map<String, Any?>?>>("$.lines[*].account").map {
                it?.get("code")
            },
        )
        assertEquals(
            listOf(Codes.OTHER_EXPENSE),
            c
                .query(
                    "SELECT a.code FROM purchase_order_line l JOIN account a ON a.id = l.account_id WHERE l.order_id = ?::uuid AND l.line_no = 3",
                    order,
                ).map { it["code"] },
        )
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PUR-011-11 a legacy order whose GASTO line has no account is still revised and applied`() {
        val c = company()
        val order = c.order()
        val invoice = c.rejected(order)
        // Orders approved before B3 carry no account on a GASTO line: the owner clears it, trigger and all.
        c.owner(
            "ALTER TABLE purchase_order_line DISABLE TRIGGER USER",
            "UPDATE purchase_order_line SET account_id = NULL WHERE order_id = '$order'::uuid AND line_no = 2",
            "ALTER TABLE purchase_order_line ENABLE TRIGGER USER",
        )
        val version = c.orderVersion(order)
        propose(c.po.buyer2, order, version, price(invoice)).andExpect(status().isCreated)
        val applied = act(c.po.reviewer, order, 1, "review").andExpect(status().isOk)
        assertEquals(
            listOf(null, null),
            applied.read<List<Map<String, Any?>?>>("$.lines[*].account").map { it?.get("code") },
        )
        assertEquals(1100L, applied.read<Number>("$.lines[0].unitPrice").toLong())
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PUR-015-01 TC-PUR-015-02 TC-PUR-014-01 withdrawn by its proposer only, then one rejected`() {
        val c = company()
        val order = c.order()
        val invoice = c.rejected(order)
        val version = c.orderVersion(order)
        propose(c.po.buyer2, order, version, price(invoice)).andExpect(status().isCreated)
        act(c.po.buyer, order, 1, "withdraw").andExpect(status().isForbidden).also {
            assertEquals("PUR_NOT_DRAFT_CREATOR", it.read<String>("$.code"))
        }
        val withdrawn = act(c.po.buyer2, order, 1, "withdraw").andExpect(status().isOk)
        assertEquals("RETIRADA", withdrawn.read<String>("$.revisions[0].status"))
        assertEquals(listOf("WITHDRAWN"), withdrawn.read<List<String>>("$.revisions[0].rounds[*].status"))
        assertEquals(listOf("SUBMIT", "WITHDRAW"), withdrawn.read<List<String>>("$.revisions[0].rounds[0].steps[*].kind"))
        assertEquals(version, c.orderVersion(order), "the order unchanged")
        act(c.po.buyer2, order, 1, "withdraw", version = 3).andExpect(status().isConflict).also {
            assertEquals("PUR_REVISION_STATUS_INVALID", it.read<String>("$.code"))
        }
        // A new revision may be proposed, numbered after it; rejected, the order stays as it was.
        propose(c.po.buyer2, order, version, price(invoice, 1050)).andExpect(status().isCreated)
        val rejected =
            act(c.po.reviewer, order, 2, "reject", body = """{"reason":"No corresponde"}""").andExpect(status().isOk)
        assertEquals(listOf("RECHAZADA", "RETIRADA"), rejected.read<List<String>>("$.revisions[*].status"))
        assertEquals(listOf(1000, 15_000), rejected.read<List<Int>>("$.lines[*].unitPrice"))
    }

    @Test
    fun `TC-PUR-011-04 TC-PUR-011-05 TC-PUR-011-06 TC-PAY-014-02 refusals, the floor, and a comparison that waits again`() {
        val c = company()
        val order = c.order()
        // No rejected invoice yet: not allowed.
        propose(c.po.buyer2, order, c.orderVersion(order), price(UUID.randomUUID().toString()))
            .andExpect(status().isUnprocessableEntity)
            .also { assertEquals("PUR_REVISION_NOT_ALLOWED", it.read<String>("$.code")) }
        // 6 units posted at the order's price, then a rejected invoice of 6 more at another price.
        c
            .record(c.body(listOf(c.inventory(c.p1, 6000, 1000, orderLine = 1)), order = order, number = dte()))
            .andExpect(status().isCreated)
        val invoice = c.rejected(order)
        val version = c.orderVersion(order)
        val body = """{"invoiceId":"$invoice","reason":"Menos unidades","lines":[{"lineNo":1,"quantity":5000,"unitPrice":1000}]}"""
        propose(c.po.buyer2, order, version, body).andExpect(status().isUnprocessableEntity).also {
            assertEquals("PUR_REVISION_BELOW_BILLED", it.read<String>("$.code"))
            assertEquals(1, it.read<Int>("$.params.line"))
            assertEquals(6000, it.read<Int>("$.params.posted"))
        }
        // A body that changes what a line buys, an unknown line, a line twice.
        propose(
            c.po.buyer2,
            order,
            version,
            """{"invoiceId":"$invoice","reason":"x","lines":[{"lineNo":1,"kind":"GASTO","quantity":1000,"unitPrice":1},""" +
                """{"lineNo":9,"quantity":1000,"unitPrice":1},{"lineNo":2,"quantity":1000,"unitPrice":1},{"lineNo":2,"quantity":1000,"unitPrice":1}]}""",
        ).andExpect(status().isBadRequest)
        propose(c.po.buyer2, order, version, """{"invoiceId":"$invoice","reason":"x","lines":[]}""").andExpect(status().isBadRequest)
        propose(
            c.po.buyer2,
            order,
            version,
            """{"invoiceId":"$invoice","reason":"x","quoteReference":null,"lines":[{"lineNo":1,"quantity":600000,"unitPrice":1000}]}""",
        ).refused(422, "PUR_QUOTE_REFERENCE_REQUIRED")
        // A draft is not revised.
        propose(c.po.buyer2, c.po.draft(), 1, price(invoice)).refused(409, "PUR_ORDER_STATUS_INVALID")
        // A revision that keeps line 1's price and lowers line 2 (nothing posted on it, line 1 kept above its floor): proposed; the
        // comparison then still finds the difference and waits in a new round.
        propose(c.po.buyer2, order, version, price(invoice, 1000, extra = """,{"lineNo":2,"quantity":500,"unitPrice":15000}"""))
            .andExpect(status().isCreated)
        act(c.po.reviewer, order, 1, "review").andExpect(status().isOk)
        val again = compare(c, invoice).andExpect(status().isOk)
        assertEquals("PENDIENTE_AUTORIZACION", again.read<String>("$.status"))
        assertEquals(listOf("OPEN", "REJECTED"), again.read<List<String>>("$.rounds[*].status"))
    }

    /** A waiting invoice of [quantity] thousandths of line 1 at [price] a unit, recorded by the accountant. */
    private fun PayCompany.waitingOn(
        order: String,
        quantity: Long,
        price: Long,
    ): String =
        record(body(listOf(inventory(p1, quantity, price, orderLine = 1)), order = order, number = dte()))
            .andExpect(status().isCreated)
            .also { assertEquals("PENDIENTE_AUTORIZACION", it.read<String>("$.status")) }
            .read<String>("$.id")

    @Test
    fun `TC-PAY-014-05 a waiting invoice whose differences an approved revision changed is compared again and posts`() {
        val c = company()
        val order = c.order()
        val invoice = c.rejected(order)
        // B waits on line 1 at Q11.00 too; its round is open when the revision to Q11.00 is approved.
        val b = c.waitingOn(order, 4000, 1100)
        propose(c.po.buyer2, order, c.orderVersion(order), price(invoice)).andExpect(status().isCreated)
        act(c.po.reviewer, order, 1, "review").andExpect(status().isOk)
        // User decision 2026-12-07 (b): its differences changed, so it is neither authorised nor rejected, but compared again.
        c.approver().post("/api/v1/supplier-invoices/$b/authorize", null, ifMatch(1)).refused(409, "PAY_DIFFERENCES_CHANGED")
        c
            .approver()
            .post("/api/v1/supplier-invoices/$b/reject-difference", """{"reason":"x"}""", ifMatch(1))
            .refused(409, "PAY_DIFFERENCES_CHANGED")
        val shown = c.accountant.get("/api/v1/supplier-invoices/$b").andExpect(status().isOk)
        assertEquals(true, shown.read<Boolean>("$.differencesChanged"))
        assertTrue(shown.read<List<Any>>("$.differences").isEmpty())
        compare(c, b, 0).andExpect(status().isPreconditionFailed)
        val posted = compare(c, b).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", posted.read<String>("$.status"))
        assertEquals(2, posted.read<Int>("$.version"))
        assertEquals(listOf("WITHDRAWN"), posted.read<List<String>>("$.rounds[*].status"))
        assertEquals(listOf("SUBMIT", "WITHDRAW"), posted.read<List<String>>("$.rounds[0].steps[*].kind"))
        assertEquals(0, posted.read<Int>("$.lines[0].authorizedExcess"))
        assertNull(posted.read<Any?>("$.differencesChanged"))
        assertEquals(
            1,
            c
                .query("SELECT count(*) AS n FROM audit_event WHERE action = 'supplier_invoice.compare' AND entity_id = ?::uuid", b)
                .single()["n"]
                .let { (it as Number).toInt() },
        )
        // The rejected invoice is compared and posts as before; the order billed 10 of 12.
        compare(c, invoice).andExpect(status().isOk)
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-014-06 a waiting invoice still different after the revision waits in a new round`() {
        val c = company()
        val order = c.order()
        val invoice = c.rejected(order)
        // B waits at Q12.00; the revision sets the order at Q11.00, so B still differs, by another price.
        val b = c.waitingOn(order, 4000, 1200)
        // Before the revision its differences are unchanged: it waits for its authorisation (E2).
        compare(c, b).refused(409, "PAY_INVOICE_STATUS_INVALID").also {
            assertEquals("PENDIENTE_AUTORIZACION", it.read<String>("$.params.status"))
        }
        propose(c.po.buyer2, order, c.orderVersion(order), price(invoice)).andExpect(status().isCreated)
        act(c.po.reviewer, order, 1, "review").andExpect(status().isOk)
        c.approver().post("/api/v1/supplier-invoices/$b/authorize", null, ifMatch(1)).refused(409, "PAY_DIFFERENCES_CHANGED")
        val again = compare(c, b).andExpect(status().isOk)
        assertEquals("PENDIENTE_AUTORIZACION", again.read<String>("$.status"))
        assertEquals(listOf("OPEN", "WITHDRAWN"), again.read<List<String>>("$.rounds[*].status"))
        assertEquals(false, again.read<Boolean>("$.differencesChanged"))
        assertEquals(1100, again.read<Int>("$.differences[0].orderedUnitPrice"))
        // Compared again at once, nothing changed: refused; the new round is authorised by the approver and posts.
        compare(c, b).refused(409, "PAY_INVOICE_STATUS_INVALID")
        val authorised = c.approver().post("/api/v1/supplier-invoices/$b/authorize", null, ifMatch(2)).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", authorised.read<String>("$.status"))
        assertEquals(listOf("APPROVED", "WITHDRAWN"), authorised.read<List<String>>("$.rounds[*].status"))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-014-07 the database keeps a waiting invoice's comparison`() {
        val c = company()
        val order = c.order()
        val b = c.waitingOn(order, 4000, 1100)
        val row =
            c
                .query("SELECT current_round_id::text AS round, created_by::text AS recorder FROM supplier_invoice WHERE id = ?::uuid", b)
                .single()
        val withdraw =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '${row["round"]}', " +
                "'WITHDRAW', '${row["recorder"]}', now())"

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val error = c.ownerError(*sql)
            assertNotNull(error, sql.joinToString())
            assertTrue(error!!.contains(expect), "$expect in $error")
        }
        // A withdrawn round with the invoice still on it, waiting.
        refused("withdrawn only by its discard or its comparison", withdraw)
        // Posted on the withdrawn round by another person than the withdrawer. (Posted by the withdrawer while it still differs is
        // refused at commit by supplier_invoice_posting_agrees, which proves any posting without an approved round: TC-PAY-003-43.)
        refused(
            "closed its round",
            withdraw,
            "UPDATE supplier_invoice SET status = 'CONTABILIZADA', posted_by = '${UUID.randomUUID()}', posted_at = now(), " +
                "updated_by = posted_by, version = version + 1 WHERE id = '$b'",
        )
        // Waiting again on the same round.
        refused(
            "new open round",
            withdraw,
            "UPDATE supplier_invoice SET differences_fingerprint = 'x', updated_by = created_by, version = version + 1 WHERE id = '$b'",
        )
        // Waiting again on a new round with the same differences (db-reviewer W4): the old round withdrawn, a new one submitted.
        refused(
            "only with other differences",
            withdraw,
            "INSERT INTO approval_round (tenant_id, subject_type, subject_id, number, opened_at) VALUES ('${c.tenant}', " +
                "'SUPPLIER_INVOICE', '$b', 2, now())",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) SELECT tenant_id, id, 'SUBMIT', " +
                "'${row["recorder"]}', now() FROM approval_round WHERE subject_id = '$b' AND number = 2",
            "UPDATE supplier_invoice SET current_round_id = (SELECT id FROM approval_round WHERE subject_id = '$b' AND number = 2), " +
                "updated_by = created_by, version = version + 1 WHERE id = '$b'",
        )
        // The posting's proof on a withdrawn round (db-reviewer W5): the price still differs from the order's, so nobody may post it.
        refused("price per unit differs", withdraw, "SELECT supplier_invoice_posting_agrees('${c.tenant}', '$b')")
        assertEquals("PENDIENTE_AUTORIZACION", c.query("SELECT status FROM supplier_invoice WHERE id = ?::uuid", b).single()["status"])
    }

    @Test
    fun `TC-PUR-011-03 TC-PUR-012-02 TC-PUR-013-03 TC-PUR-014-02 a level-3 revision validated then authorised reopens an invoiced order`() {
        val c = company()
        val order = c.order()
        // Line 1 posted whole; an invoice of 2 more units of it waits (above its pending) and is rejected; line 2 posted: FACTURADA.
        c
            .record(c.body(listOf(c.inventory(c.p1, 12_000, 1000, orderLine = 1)), order = order, number = dte()))
            .andExpect(status().isCreated)
        val invoice = c.rejected(order, quantity = 2000, price = 1000)
        c
            .record(c.body(listOf(c.expense(15_000, orderLine = 2)), order = order, number = dte()))
            .andExpect(status().isCreated)
        assertEquals("FACTURADA", c.orderStatus(order))
        val version = c.orderVersion(order)
        val big =
            """{"invoiceId":"$invoice","reason":"Se amplía la orden","quoteReference":"COT-77",""" +
                """"lines":[{"lineNo":1,"quantity":3000000,"unitPrice":1000}]}"""
        val proposed = propose(c.po.buyer2, order, version, big).andExpect(status().isCreated)
        assertEquals(3, proposed.read<Int>("$.revisions[0].approvalLevel"))
        assertEquals(2, proposed.read<Int>("$.revisions[0].round.stepCount"))
        val v = c.query("SELECT version, status FROM purchase_order_revision WHERE order_id = ?::uuid", order).single()
        assertEquals(2L, (v["version"] as Number).toLong(), v.toString())
        act(c.po.manager, order, 1, "approve").andExpect(status().isConflict)
        // The administrator validates it, so is barred from its authorisation and its rejection.
        act(c.po.admin, order, 1, "review").andExpect(status().isOk)
        act(c.po.admin, order, 1, "reject", version = 3, body = """{"reason":"No"}""").refused(422, "APR_SEGREGATION_OF_DUTIES")
        act(c.po.admin, order, 1, "approve", version = 3).refused(422, "APR_SEGREGATION_OF_DUTIES")
        act(c.po.reader, order, 1, "reject", version = 3, body = """{"reason":"No"}""").andExpect(status().isForbidden)
        act(c.po.director, order, 1, "reject", version = 2, body = """{"reason":"No"}""").andExpect(status().isPreconditionFailed)
        act(c.po.manager, order, 1, "approve", version = 3).andExpect(status().isForbidden)
        val applied = act(c.po.director, order, 1, "approve", version = 3).andExpect(status().isOk)
        assertEquals("FACTURADA_PARCIAL", applied.read<String>("$.status"), "a raised quantity reopens it")
        assertEquals(3_000_000, applied.read<Int>("$.lines[0].quantity"))
        assertEquals(1, applied.read<Int>("$.revisionNo"))
    }

    @Test
    fun `TC-PUR-013-02 a level-2 revision in one step reopens an invoiced order`() {
        val c = company()
        val order = c.order()
        c
            .record(c.body(listOf(c.inventory(c.p1, 12_000, 1000, orderLine = 1)), order = order, number = dte()))
            .andExpect(status().isCreated)
        val invoice = c.rejected(order, quantity = 2000, price = 1000)
        c.record(c.body(listOf(c.expense(15_000, orderLine = 2)), order = order, number = dte())).andExpect(status().isCreated)
        assertEquals("FACTURADA", c.orderStatus(order))
        val body =
            """{"invoiceId":"$invoice","reason":"Más unidades y flete","quoteReference":"COT-9",""" +
                """"lines":[{"lineNo":1,"quantity":600000,"unitPrice":1000},{"kind":"GASTO","description":"Flete","accountId":"${c.account(
                    Codes.EXPENSE,
                )}","quantity":1000,"unitPrice":2500}]}"""
        val proposed = propose(c.po.buyer2, order, c.orderVersion(order), body).andExpect(status().isCreated)
        assertEquals(2, proposed.read<Int>("$.revisions[0].approvalLevel"))
        assertEquals(1, proposed.read<Int>("$.revisions[0].round.stepCount"))
        val applied = act(c.po.manager, order, 1, "approve").andExpect(status().isOk)
        assertEquals("FACTURADA_PARCIAL", applied.read<String>("$.status"))
        assertEquals(listOf(600_000, 1000, 1000), applied.read<List<Int>>("$.lines[*].quantity"))
        assertEquals(600_000L + 15_000 + 2500, applied.read<Number>("$.total").toLong())
        assertEquals("DIFERENCIA_RECHAZADA", c.query("SELECT status FROM supplier_invoice WHERE id = ?::uuid", invoice).single()["status"])
        assertEquals(
            listOf(order),
            c.accountant
                .get("$ORDERS/open-for-invoice", "supplierId" to c.supplier.toString())
                .read<List<String>>("$.items[*].id"),
        )
    }

    @Test
    fun `TC-PUR-012-03 TC-PUR-013-04 TC-PAY-012-07 the step's permission, the proposer, and no authorisation while pending`() {
        val c = company()
        val order = c.order()
        val invoice = c.rejected(order)
        // An invoice of 4 units at another price waits; the revision lowers line 1 to 3 units.
        val waiting =
            c
                .record(c.body(listOf(c.inventory(c.p1, 4000, 1200, orderLine = 1)), order = order, number = dte()))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val lower = """{"invoiceId":"$invoice","reason":"Menos","lines":[{"lineNo":1,"quantity":3000,"unitPrice":1000}]}"""
        propose(c.po.admin, order, c.orderVersion(order), lower).andExpect(status().isCreated)
        act(c.po.admin, order, 1, "review").refused(422, "APR_SEGREGATION_OF_DUTIES")
        act(c.po.reviewer, order, 1, "review", version = 1).andExpect(status().isPreconditionFailed)
        // User decision 2026-12-07 (a): the order under revision is held, so the waiting invoice is not authorised meanwhile and
        // nothing posts above the revision's 3 units (UC-PAY-012 E9).
        c.approver().post("/api/v1/supplier-invoices/$waiting/authorize", null, ifMatch(1)).refused(409, "PAY_ORDER_UNDER_REVISION").also {
            assertEquals(1, it.read<Int>("$.params.revision"))
        }
        val shown = c.accountant.get("/api/v1/supplier-invoices/$waiting").andExpect(status().isOk)
        assertEquals(1, shown.read<Int>("$.orderPendingRevision"))
        assertEquals(false, shown.read<Boolean>("$.differencesChanged"))
        assertEquals(
            "PENDIENTE_AUTORIZACION",
            c.query("SELECT status FROM supplier_invoice WHERE id = ?::uuid", waiting).single()["status"],
        )
        assertEquals(
            "PENDIENTE_REVISION",
            c.query("SELECT status FROM purchase_order_revision WHERE order_id = ?::uuid", order).single()["status"],
        )
        // Once the revision is decided (withdrawn: the order as it was), the same invoice is authorised.
        act(c.po.admin, order, 1, "withdraw").andExpect(status().isOk)
        val authorised = c.approver().post("/api/v1/supplier-invoices/$waiting/authorize", null, ifMatch(1)).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", authorised.read<String>("$.status"))
        assertNull(authorised.read<Any?>("$.orderPendingRevision"))
        // A level-2 revision is not the reviewer's.
        val big =
            """{"invoiceId":"$invoice","reason":"Más","quoteReference":"COT-2",""" +
                """"lines":[{"lineNo":1,"quantity":600000,"unitPrice":1000}]}"""
        propose(c.po.buyer2, order, c.orderVersion(order), big).andExpect(status().isCreated)
        act(c.po.reviewer, order, 2, "review").andExpect(status().isForbidden).also {
            assertEquals("purchase_order.approve", it.read<String>("$.params.permission"))
        }
    }

    @Test
    fun `TC-PUR-011-07 TC-PAY-014-03 TC-PUR-009-08 version, tenant, permission, status, and no cancel while pending`() {
        val c = company()
        val other = company()
        val order = c.order()
        val invoice = c.rejected(order)
        val version = c.orderVersion(order)
        propose(c.po.buyer2, order, version - 1, price(invoice)).andExpect(status().isPreconditionFailed)
        c.po.buyer2
            .post("$ORDERS/$order/revisions", price(invoice))
            .andExpect(status().isPreconditionRequired)
        propose(other.po.buyer2, order, version, price(invoice)).andExpect(status().isNotFound)
        propose(c.po.reader, order, version, price(invoice)).andExpect(status().isForbidden)
        // The comparison: a waiting invoice, a stale version, the reader.
        val waiting =
            c
                .record(c.body(listOf(c.inventory(c.p1, 1000, 1200, orderLine = 1)), order = order, number = dte()))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        compare(c, waiting).refused(409, "PAY_INVOICE_STATUS_INVALID")
        compare(c, invoice, 0).andExpect(status().isPreconditionFailed)
        c.reader
            .post("/api/v1/supplier-invoices/$invoice/compare", null, ifMatch(c.invoiceVersion(invoice)))
            .andExpect(status().isForbidden)
        // No cancel while a revision is pending: the service and the guard. (The waiting invoice is discarded first.)
        c.accountant
            .post("/api/v1/supplier-invoices/$waiting/discard", """{"reason":"Otra vez"}""", ifMatch(1))
            .andExpect(status().isOk)
        propose(c.po.buyer2, order, version, price(invoice)).andExpect(status().isCreated)
        c.po
            .cancel(order)
            .refused(409, "PUR_REVISION_PENDING")
            .also { assertEquals(1, it.read<Int>("$.params.revision")) }
        assertNotNull(c.ownerError("UPDATE purchase_order SET status = 'CANCELADA', version = version + 1 WHERE id = '$order'"))
        assertEquals("APROBADA", c.orderStatus(order))
    }

    @Test
    fun `TC-PUR-011-08 TC-PUR-013-05 the database keeps the revision and the order`() {
        val c = company()
        val order = c.order()
        val invoice = c.rejected(order)
        // A new line of a product with no other purchase line.
        val p3 = c.po.product()
        val withNew = price(invoice, extra = """,{"kind":"INVENTARIO","productId":"$p3","quantity":1000,"unitPrice":500}""")
        propose(c.po.buyer2, order, c.orderVersion(order), withNew).andExpect(status().isCreated)
        val revision =
            c
                .query(
                    "SELECT id::text AS id, current_round_id::text AS round FROM purchase_order_revision WHERE order_id = ?::uuid",
                    order,
                ).single()

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val error = c.ownerError(*sql)
            assertNotNull(error, sql.joinToString())
            assertTrue(error!!.contains(expect), "$expect in $error")
        }
        // A second pending revision; a revision dropping a line; one changing a line's item.
        refused(
            "purchase_order_revision_pending_uq",
            "INSERT INTO purchase_order_revision (tenant_id, order_id, revision_no, invoice_id, " +
                "reason, total, line_count, created_by, updated_by) " +
                "SELECT tenant_id, order_id, 2, invoice_id, 'x', total, line_count, created_by, created_by FROM purchase_order_revision WHERE id = '${revision["id"]}'",
        )
        // The order's content without an approved revision; its lines; a delete.
        refused("content never changes", "UPDATE purchase_order SET total = total + 1, version = version + 1 WHERE id = '$order'")
        refused("approved revision", "UPDATE purchase_order SET revision_no = 1, version = version + 1 WHERE id = '$order'")
        refused(
            "changes only to its approved revision",
            "UPDATE purchase_order_line SET unit_price = 1100 WHERE order_id = '$order' AND line_no = 1",
        )
        refused("never change", "DELETE FROM purchase_order_line WHERE order_id = '$order' AND line_no = 2")
        // BR-PUR-026 (B3): an approved order's line account is part of what only a revision changes.
        refused(
            "changes only to its approved revision",
            "UPDATE purchase_order_line SET account_id = '${c.account(Codes.OTHER_EXPENSE)}' WHERE order_id = '$order' AND line_no = 2",
        )

        // The revision's own content; its lines; a WITHDRAW by another than its proposer; a WITHDRAW on an order's round.
        refused(
            "content never changes",
            "UPDATE purchase_order_revision SET total = 1, version = version + 1 WHERE id = '${revision["id"]}'",
        )
        refused("written once", "UPDATE purchase_order_revision_line SET unit_price = 1 WHERE revision_id = '${revision["id"]}'")
        refused(
            "withdrawn only by its proposer",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '${revision["round"]}', 'WITHDRAW', '${UUID.randomUUID()}', now())",
        )
        val pending = c.po.draft()
        c.po.submit(pending).andExpect(status().isOk)
        refused(
            "round is not withdrawn",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) SELECT " +
                "tenant_id, current_round_id, 'WITHDRAW', " +
                "created_by, now() FROM purchase_order WHERE id = '$pending'",
        )
        // A round opened twice for the revision; the cancel of the order while it is pending.
        refused(
            "opens once",
            "INSERT INTO approval_round (tenant_id, subject_type, subject_id, number, opened_at) VALUES ('${c.tenant}', " +
                "'PURCHASE_ORDER_REVISION', '${revision["id"]}', 2, now())",
        )
        // The round approved (its one step) with the revision left pending, at commit; the revision withdrawn with its round open.
        refused(
            "approved only with it",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '${revision["round"]}', " +
                "'APPROVE', '${UUID.randomUUID()}', now())",
        )
        refused(
            "purchase_order_revision",
            "UPDATE purchase_order_revision SET status = 'RETIRADA', version = version + 1 WHERE id = '${revision["id"]}'",
        )
        // The product of a pending revision's new line keeps its kind (BR-INV-010).
        refused("keeps its kind", "UPDATE product SET kind = 'SERVICIO', version = version + 1 WHERE id = '$p3'")
    }

    @Test
    fun `TC-PUR-011-08 TC-PUR-013-05 the commit-time checks of a revision and its order, as the owner`() {
        val c = company()
        val order = c.order()
        // 6 units of line 1 posted; a rejected invoice of 6 more at Q11.00.
        c
            .record(c.body(listOf(c.inventory(c.p1, 6000, 1000, orderLine = 1)), order = order, number = dte()))
            .andExpect(status().isCreated)
        val invoice = c.rejected(order)
        val proposer = UUID.randomUUID()
        val approver = UUID.randomUUID()
        val t = c.tenant

        /** A revision of [target] copying its lines, line 1 at [q1] and [p1], [product] its item, as the owner; with its round. */
        fun revision(
            rid: UUID,
            target: String = order,
            q1: Long = 12_000,
            p1: Long = 1000,
            only: String = "",
            product: String = "product_id",
            round: Boolean = true,
            line2Account: String = "account_id",
        ): Array<String> {
            val count = if (only.isEmpty()) 2 else 1
            val total = q1 * p1 / 1000 + (if (only.isEmpty()) 15_000 else 0)
            val roundId = UUID.randomUUID()
            val head =
                listOf(
                    "INSERT INTO purchase_order_revision (id, tenant_id, order_id, revision_no, invoice_id, reason, total, line_count, " +
                        "created_by, updated_by, quote_reference) SELECT '$rid', '$t', '$target', 1, '$invoice', 'Prueba', " +
                        "$total, $count, " +
                        "'$proposer', '$proposer', quote_reference FROM purchase_order WHERE id = '$target'",
                    "INSERT INTO purchase_order_revision_line (tenant_id, revision_id, line_no, kind, " +
                        "product_id, description, presentation, " +
                        "factor, quantity, unit_price, quantity_before, unit_price_before, account_id) " +
                        "SELECT tenant_id, '$rid', line_no, kind, " +
                        "CASE WHEN line_no = 1 THEN $product ELSE product_id END, description, presentation, factor, " +
                        "CASE WHEN line_no = 1 THEN $q1 ELSE quantity END, CASE WHEN line_no = 1 THEN $p1 ELSE unit_price END, " +
                        "quantity, unit_price, CASE WHEN line_no = 2 THEN $line2Account ELSE account_id END FROM purchase_order_line WHERE tenant_id = '$t' AND order_id = '$target' $only",
                )
            val named =
                listOf(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                        "VALUES ('$roundId', '$t', 'PURCHASE_ORDER_REVISION', '$rid', 1, now())",
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$t', '$roundId', 'SUBMIT', '$proposer', now())",
                    "UPDATE purchase_order_revision SET current_round_id = '$roundId', updated_by = '$proposer', version = version + 1 WHERE id = '$rid'",
                )
            return (if (round) head + named else head).toTypedArray()
        }

        /** The revision's one step approved and the revision APROBADA, as the owner. */
        fun approved(rid: UUID): Array<String> =
            arrayOf(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) SELECT " +
                    "tenant_id, current_round_id, 'APPROVE', " +
                    "'$approver', now() FROM purchase_order_revision WHERE id = '$rid'",
                "UPDATE purchase_order_revision SET status = 'APROBADA', updated_by = '$approver', version = version + 1 WHERE id = '$rid'",
            )

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val error = c.ownerError(*sql)
            assertNotNull(error, sql.joinToString())
            assertTrue(error!!.contains(expect), "$expect in $error")
        }
        // The baseline commits: a revision of the order's own lines with its round (then withdrawn by its proposer).
        val ok = UUID.randomUUID()
        c.owner(*revision(ok))
        c.owner(
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) SELECT " +
                "tenant_id, current_round_id, 'WITHDRAW', " +
                "'$proposer', now() FROM purchase_order_revision WHERE id = '$ok'",
            "UPDATE purchase_order_revision SET status = 'RETIRADA', updated_by = '$proposer', version = version + 1 WHERE id = '$ok'",
        )

        fun next() = UUID.randomUUID()

        // Each break, numbered 2 after the withdrawn one.
        fun numbered(sql: Array<String>) = sql.map { it.replace("'$order', 1, '$invoice'", "'$order', 2, '$invoice'") }.toTypedArray()
        refused("is not revised", *revision(next(), target = c.po.draft()))
        refused("a pending revision names its round", *numbered(revision(next(), round = false)))
        refused("keeps every line of the order", *numbered(revision(next(), only = "AND line_no = 1")))
        refused("keeps every line of the order", *numbered(revision(next(), product = "'${c.p2}'::uuid")))
        // BR-PUR-026 (B3): a revision keeps each line's account.
        refused(
            "keeps every line of the order",
            *numbered(revision(next(), line2Account = "'${c.account(Codes.OTHER_EXPENSE)}'::uuid")),
        )
        val a = next()
        refused("approved and applied to its order together", *numbered(revision(a, p1 = 1100)), *approved(a))
        val b = next()
        refused(
            "its content is not its approved revision",
            *numbered(revision(b, p1 = 1100)),
            *approved(b),
            "UPDATE purchase_order SET revision_no = 2, total = ${12 * 1100 + 15_000}, version = version + 1 WHERE id = '$order'",
        )
        val f = next()
        refused(
            "is below the",
            *numbered(revision(f, q1 = 3000)),
            *approved(f),
            "UPDATE purchase_order SET revision_no = 2, total = ${3 * 1000 + 15_000}, version = version + 1 WHERE id = '$order'",
            "UPDATE purchase_order_line SET quantity = 3000 WHERE order_id = '$order' AND line_no = 1",
        )
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
    }

    private companion object {
        const val ORDERS = "/api/v1/purchase-orders"
    }
}
