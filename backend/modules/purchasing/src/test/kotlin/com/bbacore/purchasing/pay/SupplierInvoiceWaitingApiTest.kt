package com.bbacore.purchasing.pay

import com.bbacore.purchasing.StubFixedAssetIntake
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.Date
import java.util.UUID

/**
 * Slice 12c stage 3: the supplier invoice that differs from its order waits (UC-PAY-003 A5, UC-PAY-012, UC-PAY-013, UC-PAY-015;
 * BR-PUR-009, BR-PAY-021..023, BR-INV-011 as revised, BR-PER-005 widened by D4, BR-PUR-002 as revised).
 */
class SupplierInvoiceWaitingApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun PayCompany.approver(): TestClient = signedIn(tenant, INV_READ, INV_APPROVE)

    /** An approved order of line 1, 12 units of p1 at Q10.00, and line 2, a GASTO of Q150.00. */
    private fun PayCompany.order(): String = approvedOrder(listOf(po.inventory(p1, 12_000, 1000), po.expense(15_000)))

    /** An invoice billing [quantity] thousandths of the order's line 1 at [price] cents a unit. */
    private fun PayCompany.billing(
        order: String,
        quantity: Long,
        price: Long,
        by: TestClient = accountant,
        number: String = dte(),
    ): ResultActions = record(body(listOf(inventory(p1, quantity, price, orderLine = 1)), order = order, number = number), by = by)

    private fun PayCompany.waiting(
        order: String,
        quantity: Long = 6000,
        price: Long = 1100,
        by: TestClient = accountant,
    ): String =
        billing(order, quantity, price, by)
            .andExpect(status().isCreated)
            .also {
                assertEquals("PENDIENTE_AUTORIZACION", it.read<String>("$.status"))
            }.read("$.id")

    private fun authorize(
        id: String,
        by: TestClient,
        version: Long = 1,
    ): ResultActions = by.post("$INVOICES/$id/authorize", null, ifMatch(version))

    private fun reject(
        id: String,
        by: TestClient,
        reason: String = "El precio no es el de la orden",
        version: Long = 1,
    ): ResultActions = by.post("$INVOICES/$id/reject-difference", """{"reason":"$reason"}""", ifMatch(version))

    private fun discard(
        id: String,
        by: TestClient,
        reason: String = "Se registrará de nuevo",
        version: Long = 1,
    ): ResultActions = by.post("$INVOICES/$id/discard", """{"reason":"$reason"}""", ifMatch(version))

    private fun PayCompany.row(id: String): Map<String, Any?> = query("SELECT * FROM supplier_invoice WHERE id = ?::uuid", id).single()

    private fun PayCompany.round(id: String): Map<String, Any?> =
        query("SELECT id, status, step_count FROM approval_round WHERE subject_id = ?::uuid ORDER BY opened_at DESC", id).first()

    @Test
    fun `TC-PAY-003-40 an invoice that differs from its order waits`() {
        val c = company()
        val order = c.order()
        val orderVersion = c.orderVersion(order)
        val created = c.billing(order, 6000, 1100).andExpect(status().isCreated)
        val id = created.read<String>("$.id")
        assertEquals("CMP-${c.today().year}-000001", created.read<String>("$.number"), "it takes its number")
        assertEquals("PENDIENTE_AUTORIZACION", created.read<String>("$.status"))
        assertNull(created.read<Any?>("$.entry"))
        assertNull(created.read<Any?>("$.stockDate"))
        assertNull(created.read<Any?>("$.postedAt"))
        assertEquals(listOf("PRICE"), created.read<List<String>>("$.differences[*].kind"))
        assertEquals(1000, created.read<Int>("$.differences[0].orderedUnitPrice"))
        assertEquals(1100, created.read<Int>("$.differences[0].invoicedUnitPrice"))
        assertEquals(listOf("OPEN"), created.read<List<String>>("$.rounds[*].status"))
        assertEquals(listOf("SUBMIT"), created.read<List<String>>("$.rounds[0].steps[*].kind"))
        // Nothing posted: no entry, no stock, no payable, the order's status and version as they were.
        assertTrue(c.query("SELECT id FROM journal_entry WHERE document_id = ?::uuid", id).isEmpty())
        assertTrue(c.movements(id).isEmpty())
        assertEquals(0L, c.balance())
        assertTrue(c.drift().isEmpty())
        assertEquals("APROBADA", c.orderStatus(order))
        assertEquals(orderVersion, c.orderVersion(order))
        assertEquals(1, c.round(id)["step_count"].long()?.toInt(), "a SUPPLIER_INVOICE round of one step")
        // It holds its quantity: the order page and the open orders show it, the aging and the payments do not.
        val page = c.po.admin.get("/api/v1/purchase-orders/$order")
        assertEquals(6000, page.read<Int>("$.lines[0].heldQuantity"))
        assertEquals(0, page.read<Int>("$.lines[0].invoicedQuantity"))
        assertEquals(listOf("PENDIENTE_AUTORIZACION"), page.read<List<String>>("$.invoices[*].status"))
        assertEquals(
            0,
            c.treasurer
                .get(PAYABLES)
                .read<Any>("$.totals.total")
                .long()
                ?.toInt(),
        )
        // A second invoice of the rest at the order's price posts at once and leaves the order partly invoiced.
        c.billing(order, 6000, 1000).andExpect(status().isCreated).also { assertEquals("CONTABILIZADA", it.read<String>("$.status")) }
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
        // The list's filter by several statuses.
        val list = c.reader.get(INVOICES, "status" to "PENDIENTE_AUTORIZACION", "status" to "DIFERENCIA_RECHAZADA")
        assertEquals(listOf(id), list.read<List<String>>("$.items[*].id"))
        // The audit event names the status and how many differences.
        val event =
            c.query("SELECT after FROM audit_event WHERE entity_id = ?::uuid AND action = 'supplier_invoice.record'", id).single()
        assertTrue(event["after"].toString().contains("PENDIENTE_AUTORIZACION"), event.toString())
    }

    @Test
    fun `TC-PAY-012-01 the authorisation posts the invoice that day`() {
        val c = company()
        val order = c.order()
        val date = c.today().minusDays(1)
        val id =
            c
                .record(c.body(listOf(c.inventory(c.p1, 6000, 1100, orderLine = 1)), order = order, date = date))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val approver = c.approver()
        val posted = authorize(id, approver).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", posted.read<String>("$.status"))
        assertEquals(2, posted.read<Int>("$.version"))
        assertEquals(c.today().toString(), posted.read<String>("$.stockDate"), "the stock enters the day it posts (BR-INV-011)")
        assertEquals(c.idOf(approver).toString(), posted.read<String>("$.postedBy.id"))
        assertNotNull(posted.read<String>("$.entry.number"))
        assertEquals(listOf("APPROVED"), posted.read<List<String>>("$.rounds[*].status"))
        assertNull(posted.read<Any?>("$.differences"), "a posted invoice shows no differences")
        val entry = c.entryOf(id)
        assertEquals(date, (entry["entry_date"] as Date).toLocalDate(), "the entry keeps the invoice date")
        assertEquals(listOf(c.today()), c.movements(id).map { (it["movement_date"] as Date).toLocalDate() })
        val total = posted.read<Any>("$.total").long()!!
        assertEquals(total, c.balance(), "the supplier owes it now")
        assertTrue(c.drift().isEmpty())
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
        assertEquals(
            1,
            c
                .query(
                    "SELECT id FROM audit_event WHERE entity_id = ?::uuid AND action = 'supplier_invoice.authorize' AND severity = 'INFO'",
                    id,
                ).size,
        )
        // It is voided as any posted invoice.
        c.void(id, version = 2).andExpect(status().isOk)
        assertEquals("APROBADA", c.orderStatus(order))
    }

    @Test
    fun `TC-PAY-012-11 a waiting invoice whose month closed since posts today and keeps its date`() {
        // Slice 13b: a person's close waits for it (BR-PAY-021), so its month closes only by force (UC-PER-003 A3), written here as the
        // owner; the authorisation then posts it in the current month (BR-JRN-018), its entry dated today, its document its date.
        val c = company()
        val date = c.today().withDayOfMonth(1).minusDays(1)
        val id =
            c
                .record(c.body(listOf(c.inventory(c.p1, 6000, 1100, orderLine = 1)), order = c.order(), date = date))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        c.closePeriod(date.year, date.monthValue)
        authorize(id, c.approver()).andExpect(status().isOk).also { assertEquals("CONTABILIZADA", it.read<String>("$.status")) }
        val entry = c.entryOf(id)
        assertEquals(c.today(), (entry["entry_date"] as Date).toLocalDate())
        assertEquals(date, (entry["document_date"] as Date).toLocalDate())
        assertEquals(date.toString(), c.row(id)["invoice_date"].toString())
    }

    @Test
    fun `TC-PAY-012-09 a waiting invoice's assets are created when it posts, never while it waits`() {
        val c = company()
        c.assetClass()
        val order = c.approvedOrder(listOf(c.po.asset(units = 2, cents = 100_000)))
        val id =
            c
                .record(
                    c.body(listOf(c.expense(110_000, FIXED_ASSET, quantity = 2000, kind = "ACTIVO_FIJO", orderLine = 1)), order = order),
                ).andExpect(status().isCreated)
                .also { assertEquals("PENDIENTE_AUTORIZACION", it.read<String>("$.status")) }
                .read<String>("$.id")
        assertNull(StubFixedAssetIntake.CREATED[UUID.fromString(id)], "a waiting invoice has no assets (BR-AST-005)")
        authorize(id, c.approver()).andExpect(status().isOk)
        // UC-PAY-012 (and UC-PAY-014, through the same posting of a waiting invoice): its asset line, once, with its units.
        val asked = StubFixedAssetIntake.CREATED.getValue(UUID.fromString(id))
        assertEquals(1, asked.size)
        assertEquals(listOf(1 to 2), asked.single().lines.map { it.lineNo to it.units })
    }

    @Test
    fun `TC-PAY-012-02 an authorised excess bills above the order line`() {
        val c = company()
        val order = c.order()
        val created = c.billing(order, 13_000, 1000).andExpect(status().isCreated)
        assertEquals(listOf("QUANTITY"), created.read<List<String>>("$.differences[*].kind"))
        assertEquals(12_000, created.read<Int>("$.differences[0].pending"))
        val id = created.read<String>("$.id")
        val posted = authorize(id, c.approver()).andExpect(status().isOk)
        assertEquals(1000, posted.read<Int>("$.lines[0].authorizedExcess"))
        val page = c.po.admin.get("/api/v1/purchase-orders/$order")
        assertEquals(13_000, page.read<Int>("$.lines[0].invoicedQuantity"))
        assertEquals(1000, page.read<Int>("$.lines[0].authorizedExcess"))
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order), "line 2 is still pending")
        // Line 2 billed at its price: the order is complete.
        c
            .record(c.body(listOf(c.expense(15_000, orderLine = 2)), order = order))
            .andExpect(status().isCreated)
            .also { assertEquals("CONTABILIZADA", it.read<String>("$.status")) }
        assertEquals("FACTURADA", c.orderStatus(order))
        // Its void gives the order line its 13 back: what the other posted invoice bills decides the status.
        c.void(id, version = 2).andExpect(status().isOk)
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
    }

    @Test
    fun `TC-PAY-012-02 two waiting invoices on one line, the second authorised first`() {
        val c = company()
        val approver = c.approver()
        // A single-line order of 12 units at Q10.00.
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000)))
        // A holds 6 at a price above the order's; B bills 13 against the 6 A leaves pending.
        val a = c.waiting(order, quantity = 6000, price = 1100)
        val b = c.billing(order, 13_000, 1000).andExpect(status().isCreated)
        assertEquals(listOf("QUANTITY"), b.read<List<String>>("$.differences[*].kind"))
        assertEquals(6000, b.read<Int>("$.differences[0].pending"))
        val posted = authorize(b.read("$.id"), approver).andExpect(status().isOk)
        assertEquals(7000, posted.read<Int>("$.lines[0].authorizedExcess"), "13 against the 6 left pending while A held 6")
        assertEquals("FACTURADA", c.orderStatus(order))
        // A's pending is 12 + 7 - 13 = 6, as when its round opened: its one difference (the price) stands and it is authorised.
        assertEquals(listOf("PRICE"), c.reader.get("$INVOICES/$a").read<List<String>>("$.differences[*].kind"))
        authorize(a, approver).andExpect(status().isOk).also { assertEquals("CONTABILIZADA", it.read<String>("$.status")) }
        assertEquals("FACTURADA", c.orderStatus(order), "19 posted against 12 + an excess of 7")
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-012-02 the excess counted against a held quantity frees it when the holder is discarded`() {
        val c = company()
        val approver = c.approver()
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000), c.po.expense(15_000)))
        val a = c.waiting(order, quantity = 6000, price = 1100)
        val b = c.billing(order, 13_000, 1000).andExpect(status().isCreated).read<String>("$.id")
        authorize(b, approver).andExpect(status().isOk)
        discard(a, c.accountant).andExpect(status().isOk)
        // BR-PUR-004 as drafted: pending = 12 + 7 - 13 - 0 held = 6; the excess B's authoriser accepted covered A's 6.
        val open = c.accountant.get(OPEN_ORDERS, "supplierId" to c.supplier.toString()).andExpect(status().isOk)
        assertEquals(
            listOf(6000),
            open.read<List<Int>>("$.items[?(@.id == '$order')].lines[?(@.lineNo == 1)].pendingQuantity"),
        )
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-012-03 the recorder never decides and the permission is approve`() {
        val c = company()
        val order = c.order()
        val both = signedIn(c.tenant, INV_READ, INV_POST, INV_APPROVE)
        val id = c.waiting(order, by = both)
        authorize(id, both).refused(422, "APR_SEGREGATION_OF_DUTIES").also {
            assertEquals("APPROVE", it.read<String>("$.params.step"))
            assertEquals("SUBMITTER", it.read<String>("$.params.role"))
        }
        authorize(id, c.accountant).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals(INV_APPROVE, it.read<String>("$.params.permission"))
        }
        assertEquals("PENDIENTE_AUTORIZACION", c.row(id)["status"])
        assertEquals("OPEN", c.round(id)["status"])
        // Someone else with the code authorises it.
        authorize(id, c.approver()).andExpect(status().isOk)
    }

    /** BR-APR-008: the list and the page mark a waiting invoice its recorder may not decide, and the server still refuses it. */
    @Test
    fun `TC-PAY-001-08 barred marks the waiting invoice the session recorded and still refuses it`() {
        val c = company()
        val order = c.order()
        val both = signedIn(c.tenant, INV_READ, INV_POST, INV_APPROVE)
        val id = c.waiting(order, by = both)
        val role = { by: TestClient -> by.get(INVOICES).read<List<String?>>("$.items[?(@.id == '$id')].barred.role").singleOrNull() }

        assertEquals("SUBMITTER", role(both), "the recorder holds the approving code and is barred (BR-PAY-022)")
        assertNull(role(c.approver()), "another holder of the code may decide it")
        assertNull(role(c.accountant), "no approving code: the permission's reason, not this field's")
        assertEquals("SUBMITTER", both.get("$INVOICES/$id").read<String>("$.barred.role"))
        authorize(id, both).refused(422, "APR_SEGREGATION_OF_DUTIES")
        reject(id, both).refused(422, "APR_SEGREGATION_OF_DUTIES")
        authorize(id, c.approver()).andExpect(status().isOk)
        assertNull(role(both), "a posted invoice waits for nothing")
    }

    @Test
    fun `TC-PAY-012-04 the differences changed since the round opened`() {
        val c = company()
        val order = c.order()
        val approver = c.approver()
        val early = c.billing(order, 2000, 1000).andExpect(status().isCreated).read<String>("$.id")
        // 11 units against a pending of 10: it waits on that quantity.
        val id = c.waiting(order, quantity = 11_000, price = 1000)
        assertEquals(10_000, c.reader.get("$INVOICES/$id").read<Int>("$.differences[0].pending"))
        // The early invoice's void gives the line its 2 back: the 11 fit now, so the differences are not those the round opened on.
        c.void(early, version = 1).andExpect(status().isOk)
        assertTrue(
            c.reader
                .get("$INVOICES/$id")
                .read<List<Any>>("$.differences")
                .isEmpty(),
        )
        authorize(id, approver).refused(409, "PAY_DIFFERENCES_CHANGED")
        reject(id, approver).refused(409, "PAY_DIFFERENCES_CHANGED")
        assertEquals("PENDIENTE_AUTORIZACION", c.row(id)["status"], "nothing saved")
        assertEquals("OPEN", c.round(id)["status"])
        // Discard is its way out (until stage 4's comparison); its DTE is free again.
        discard(id, c.accountant).andExpect(status().isOk)
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-012-05 every check of the recording runs again at the authorisation`() {
        val c = company()
        val limited = c.supplier(creditLimit = 5_000)
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000)), supplier = limited)
        val id =
            c
                .record(c.body(listOf(c.inventory(c.p1, 6000, 1100, orderLine = 1)), order = order, supplier = limited))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val approver = c.approver()
        authorize(id, approver).refused(422, "PAY_CREDIT_LIMIT_EXCEEDED").also {
            assertEquals(5_000, it.read<Any>("$.params.limit").long()?.toInt())
        }
        assertEquals("PENDIENTE_AUTORIZACION", c.row(id)["status"], "nothing saved")
        assertEquals("OPEN", c.round(id)["status"])
        // The month of its date closed since its recording: the ledger refuses the posting.
        val other = c.waiting(c.order())
        c.closePeriod(c.today().year, c.today().monthValue)
        authorize(other, approver).refused(409, "JRN_PERIOD_CLOSED")
        assertEquals("PENDIENTE_AUTORIZACION", c.row(other)["status"])
        assertEquals("OPEN", c.round(other)["status"])
    }

    @Test
    fun `TC-PAY-012-06 status, version and tenant`() {
        val c = company()
        val order = c.order()
        val approver = c.approver()
        val posted = c.billing(order, 1000, 1000).andExpect(status().isCreated).read<String>("$.id")
        authorize(posted, approver).refused(409, "PAY_INVOICE_STATUS_INVALID").also {
            assertEquals("CONTABILIZADA", it.read<String>("$.params.status"))
        }
        val id = c.waiting(order)
        authorize(id, approver, version = 0).refused(412, "VERSION_CONFLICT")
        approver.post("$INVOICES/$id/authorize", null).refused(428, "VERSION_REQUIRED")
        authorize(UUID.randomUUID().toString(), approver).refused(404, "RESOURCE_NOT_FOUND")
        val other = company()
        authorize(id, other.approver()).refused(404, "RESOURCE_NOT_FOUND")
        // A void of a waiting invoice is refused: it is discarded instead (BR-PAY-011 as revised).
        c.void(id, version = 1).refused(409, "PAY_INVOICE_STATUS_INVALID")
    }

    @Test
    fun `TC-PAY-013-01 a rejected difference waits for the order's revision`() {
        val c = company()
        val order = c.order()
        val approver = c.approver()
        val id = c.waiting(order)
        val rejected = reject(id, approver).andExpect(status().isOk)
        assertEquals("DIFERENCIA_RECHAZADA", rejected.read<String>("$.status"))
        assertEquals(listOf("REJECTED"), rejected.read<List<String>>("$.rounds[*].status"))
        assertEquals(
            "El precio no es el de la orden",
            rejected.read<List<String?>>("$.rounds[0].steps[?(@.kind == 'REJECT')].reason").single(),
        )
        assertEquals(listOf("PRICE"), rejected.read<List<String>>("$.differences[*].kind"), "still shown as they stand")
        // It still holds its quantity and still waits; it cannot be authorised now.
        assertEquals(
            6000,
            c.po.admin
                .get("/api/v1/purchase-orders/$order")
                .read<Int>("$.lines[0].heldQuantity"),
        )
        authorize(id, approver, version = 2).refused(409, "PAY_INVOICE_STATUS_INVALID")
        assertEquals(
            1,
            c
                .query(
                    "SELECT id FROM audit_event WHERE entity_id = ?::uuid AND action = 'supplier_invoice.reject_difference' AND severity = 'WARNING'",
                    id,
                ).size,
        )
    }

    @Test
    fun `TC-PAY-013-02 the recorder never rejects, and a reason is required`() {
        val c = company()
        val order = c.order()
        val both = signedIn(c.tenant, INV_READ, INV_POST, INV_APPROVE)
        val id = c.waiting(order, by = both)
        reject(id, both).refused(422, "APR_SEGREGATION_OF_DUTIES").also {
            assertEquals("REJECT", it.read<String>("$.params.step"))
            assertEquals("SUBMITTER", it.read<String>("$.params.role"))
        }
        reject(id, c.accountant).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals(INV_APPROVE, it.read<String>("$.params.permission"))
        }
        val approver = c.approver()
        reject(id, approver, reason = "  ").refused(400, "VALIDATION_FAILED")
        approver.post("$INVOICES/$id/reject-difference", "{}", ifMatch(1)).refused(400, "VALIDATION_FAILED")
        reject(id, approver, reason = "x".repeat(501)).refused(400, "VALIDATION_FAILED")
        approver
            .post("$INVOICES/$id/reject-difference", """{"reason":"Precio","status":"x"}""", ifMatch(1))
            .refused(400, "VALIDATION_FAILED")
        assertEquals("PENDIENTE_AUTORIZACION", c.row(id)["status"])
        assertEquals("OPEN", c.round(id)["status"])
    }

    @Test
    fun `TC-PAY-013-03 status, version, tenant and the differences changed`() {
        val c = company()
        val order = c.order()
        val approver = c.approver()
        val posted = c.billing(order, 1000, 1000).andExpect(status().isCreated).read<String>("$.id")
        reject(posted, approver).refused(409, "PAY_INVOICE_STATUS_INVALID")
        val id = c.waiting(order, quantity = 12_000, price = 1000)
        reject(id, approver, version = 0).refused(412, "VERSION_CONFLICT")
        approver.post("$INVOICES/$id/reject-difference", """{"reason":"x"}""").refused(428, "VERSION_REQUIRED")
        reject(id, company().approver()).refused(404, "RESOURCE_NOT_FOUND")
        // The posted invoice's void gives the line its unit back: the 12 fit now.
        c.void(posted, version = 1).andExpect(status().isOk)
        reject(id, approver).refused(409, "PAY_DIFFERENCES_CHANGED")
        assertEquals("PENDIENTE_AUTORIZACION", c.row(id)["status"])
    }

    @Test
    fun `TC-PAY-015-01 a waiting invoice is discarded with a reason and frees its DTE`() {
        val c = company()
        val order = c.order()
        val number = dte()
        val id = c.billing(order, 6000, 1100, number = number).andExpect(status().isCreated).read<String>("$.id")
        // A live waiting invoice keeps its DTE (BR-PAY-002).
        c.billing(order, 1000, 1000, number = number).refused(409, "PAY_DUPLICATE_INVOICE")
        val discarded = discard(id, c.accountant).andExpect(status().isOk)
        assertEquals("DESCARTADA", discarded.read<String>("$.status"))
        assertEquals("Se registrará de nuevo", discarded.read<String>("$.discardReason"))
        assertEquals(c.idOf(c.accountant).toString(), discarded.read<String>("$.discardedBy.id"))
        assertEquals("CMP-${c.today().year}-000001", discarded.read<String>("$.number"), "it keeps its number")
        // Its round ends with it, withdrawn by the discarder (W5 of stage 3; ADR-0017, amendment 5).
        assertEquals("WITHDRAWN", c.round(id)["status"])
        assertEquals("WITHDRAWN", discarded.read<String>("$.rounds[0].status"))
        assertEquals(
            listOf("SUBMIT", "WITHDRAW"),
            c
                .query(
                    "SELECT s.kind FROM approval_step s JOIN approval_round r ON r.id = s.round_id WHERE r.subject_id = ?::uuid " +
                        "ORDER BY s.occurred_at, s.id",
                    id,
                ).map { it["kind"] },
        )
        // It holds nothing now, and its DTE is recorded again at the order's price.
        assertEquals(
            0,
            c.po.admin
                .get("/api/v1/purchase-orders/$order")
                .read<Int>("$.lines[0].heldQuantity"),
        )
        c.billing(order, 6000, 1000, number = number).andExpect(status().isCreated).also {
            assertEquals("CONTABILIZADA", it.read<String>("$.status"))
        }
        // A discarded invoice is final.
        discard(id, c.accountant, version = 2).refused(409, "PAY_INVOICE_STATUS_INVALID")
        authorize(id, c.approver(), version = 2).refused(409, "PAY_INVOICE_STATUS_INVALID")
        assertEquals(
            1,
            c
                .query(
                    "SELECT id FROM audit_event WHERE entity_id = ?::uuid AND action = 'supplier_invoice.discard' AND severity = 'WARNING'",
                    id,
                ).size,
        )
    }

    @Test
    fun `TC-PAY-015-02 a rejected invoice is discarded too`() {
        val c = company()
        val order = c.order()
        val id = c.waiting(order)
        reject(id, c.approver()).andExpect(status().isOk)
        discard(id, c.accountant, version = 2).andExpect(status().isOk).also {
            assertEquals("DESCARTADA", it.read<String>("$.status"))
        }
        assertEquals("REJECTED", c.round(id)["status"], "a rejected invoice's round is already closed")
        assertEquals("APROBADA", c.orderStatus(order))
        // The order with no waiting invoice left can be cancelled again.
        c.po.cancel(order).andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-015-03 what cannot be discarded`() {
        val c = company()
        val order = c.order()
        val posted = c.billing(order, 1000, 1000).andExpect(status().isCreated).read<String>("$.id")
        discard(posted, c.accountant).refused(409, "PAY_INVOICE_STATUS_INVALID").also {
            assertEquals("CONTABILIZADA", it.read<String>("$.params.status"))
        }
        c.void(posted, version = 1).andExpect(status().isOk)
        discard(posted, c.accountant, version = 2).refused(409, "PAY_INVOICE_STATUS_INVALID")
        val id = c.waiting(order)
        discard(id, c.accountant, reason = "").refused(400, "VALIDATION_FAILED")
        discard(id, c.accountant, reason = "x".repeat(501)).refused(400, "VALIDATION_FAILED")
        discard(id, c.reader).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals(INV_POST, it.read<String>("$.params.permission"))
        }
        discard(id, c.accountant, version = 0).refused(412, "VERSION_CONFLICT")
        c.accountant.post("$INVOICES/$id/discard", """{"reason":"x"}""").refused(428, "VERSION_REQUIRED")
        discard(UUID.randomUUID().toString(), c.accountant).refused(404, "RESOURCE_NOT_FOUND")
        assertEquals("PENDIENTE_AUTORIZACION", c.row(id)["status"])
    }

    @Test
    fun `TC-PAY-015-04 a discard frees the month's close`() {
        val c = company()
        val id = c.waiting(c.order())
        val today = c.today()
        val period = c.periods.getValue(today.year).getValue(today.monthValue)
        val closer = signedIn(c.tenant, "period.read", "period.close")

        fun version() =
            closer
                .get("/api/v1/periods", "year" to today.year.toString())
                .read<List<Number>>("$.items[?(@.id == '$period')].version")
                .single()
        closer.post("/api/v1/periods/$period/close", null, ifMatch(version())).refused(409, "PER_DOCUMENTS_PENDING")
        discard(id, c.accountant).andExpect(status().isOk)
        closer.post("/api/v1/periods/$period/close", null, ifMatch(version())).andExpect(status().isOk)
    }

    @Test
    fun `TC-PUR-009-07 an order is not cancelled while an invoice waits on it`() {
        val c = company()
        val order = c.order()
        val id = c.waiting(order)
        c.po.cancel(order).refused(409, "PUR_ORDER_HAS_WAITING_INVOICE").also {
            assertEquals(c.row(id)["number"], it.read<String>("$.params.invoice"))
        }
        // The database refuses it too, as the owner role.
        val error =
            c.ownerError(
                "UPDATE purchase_order SET status = 'CANCELADA', cancel_reason = 'x', cancelled_at = now(), " +
                    "cancelled_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$order'",
            )
        assertNotNull(error)
        assertEquals("APROBADA", c.orderStatus(order))
    }

    @Test
    fun `TC-PAY-003-42 a month does not close while an invoice dated in it waits, TC-PER-006-03 its line of the checks`() {
        val c = company()
        val order = c.order()
        c.waiting(order)
        val today = c.today()
        val period = c.periods.getValue(today.year).getValue(today.monthValue)
        val closer = signedIn(c.tenant, "period.read", "period.close")
        val version =
            closer
                .get("/api/v1/periods", "year" to today.year.toString())
                .read<List<Number>>("$.items[?(@.id == '$period')].version")
                .single()
        closer
            .post("/api/v1/periods/$period/close", null, ifMatch(version))
            .refused(409, "PER_DOCUMENTS_PENDING")
            .also {
                assertEquals("SUPPLIER_INVOICE", it.read<String>("$.params.holder"))
                assertEquals("PUR_INVOICES_WAITING", it.read<String>("$.params.check"))
                assertEquals(1, it.read<Int>("$.params.count"))
            }
        // UC-PER-006: the line with its count for a reader of the invoices.
        val line =
            signedIn(c.tenant, "period.read", "supplier_invoice.read")
                .get("/api/v1/periods/$period/checks")
                .read<List<Map<String, Any?>>>("$.items[?(@.code == 'PUR_INVOICES_WAITING')]")
                .single()
        assertEquals(
            listOf(false, 1, "SUPPLIER_INVOICE", "supplier_invoice.read"),
            listOf(line["passed"], line["count"], line["holder"], line["readCode"]),
        )
    }

    @Test
    fun `TC-PAY-003-43 the database keeps a waiting invoice from posting alone`() {
        val c = company()
        val order = c.order()
        val tenant = c.tenant
        val posted = c.billing(order, 1000, 1000).andExpect(status().isCreated).read<String>("$.id")
        // The posting's proof passes for an invoice that matches its order.
        c.owner("SELECT supplier_invoice_posting_agrees('$tenant', '$posted')")
        val price = c.waiting(order)
        val quantity = c.waiting(order, quantity = 13_000, price = 1000)

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val error = c.ownerError(*sql)
            assertNotNull(error, sql.joinToString())
            assertTrue(error!!.contains(expect), "$expect in $error")
        }
        // Posting with its round still open (neither approved nor withdrawn by the poster): the guard.
        refused(
            "posts by the person who closed its round",
            "UPDATE supplier_invoice SET status = 'CONTABILIZADA', " +
                "entry_id = (SELECT entry_id FROM supplier_invoice WHERE id = '$posted'), stock_date = current_date, posted_at = now(), posted_by = updated_by, version = version + 1 WHERE id = '$price'",
        )
        // Any other change of a waiting invoice, and one out of a terminal status.
        // (Since V20261207235500 a waiting invoice may wait again on a new round, so the guard names the columns it may change.)
        refused("changes only its own columns", "UPDATE supplier_invoice SET notes = 'x', version = version + 1 WHERE id = '$price'")
        refused(
            "is not a change",
            "UPDATE supplier_invoice SET status = 'PENDIENTE_AUTORIZACION', version = version + 1 WHERE id = '$posted'",
        )
        // Inserted waiting with no round, or posted by someone else than its recorder.
        refused(
            "names its own open round",
            "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date, " +
                "branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, created_by, dte_type, supplier_nit, " +
                "supplier_name, status, current_round_id, differences_fingerprint) SELECT '${UUID.randomUUID()}', tenant_id, " +
                "'CMP-2026-999990', supplier_id, 'W', 'W1', invoice_date, due_date, branch_id, vat_credit, vat_rate_bp, total, " +
                "base_total, vat_total, line_count, created_by, dte_type, supplier_nit, supplier_name, 'PENDIENTE_AUTORIZACION', " +
                "current_round_id, differences_fingerprint FROM supplier_invoice WHERE id = '$price'",
        )
        refused(
            "posted by its recorder",
            "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date, " +
                "stock_date, branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, entry_id, created_by, " +
                "dte_type, supplier_nit, supplier_name, posted_at, posted_by) SELECT '${UUID.randomUUID()}', tenant_id, " +
                "'CMP-2026-999991', supplier_id, 'W', 'W2', invoice_date, due_date, stock_date, branch_id, vat_credit, vat_rate_bp, " +
                "total, base_total, vat_total, line_count, entry_id, created_by, dte_type, supplier_nit, supplier_name, posted_at, " +
                "'${UUID.randomUUID()}' FROM supplier_invoice WHERE id = '$posted'",
        )
        // A line's excess is written only while its invoice waits; a posted line never changes.
        refused(
            "but for its authorised excess",
            "UPDATE supplier_invoice_line SET authorized_excess = 1 WHERE invoice_id = '$posted'",
        )
        // W4: an excess written while the invoice still waits never commits; W5: a waiting invoice is not discarded with its
        // round still open.
        refused(
            "only by the authorisation that posts",
            "UPDATE supplier_invoice_line SET authorized_excess = 1000 WHERE invoice_id = '$quantity'",
        )
        refused(
            "with its round withdrawn",
            "UPDATE supplier_invoice SET status = 'DESCARTADA', discard_reason = 'x', discarded_at = now(), discarded_by = updated_by, " +
                "version = version + 1 WHERE id = '$price'",
        )
        // Stage 4's W1: nor is its round withdrawn by a step alone, the invoice left waiting with no open round.
        refused(
            "withdrawn only by its discard",
            "INSERT INTO approval_step (id, tenant_id, round_id, kind, actor_id, occurred_at) SELECT '${UUID.randomUUID()}', " +
                "tenant_id, current_round_id, 'WITHDRAW', created_by, now() FROM supplier_invoice WHERE id = '$price'",
        )
        // The posting's proof: without an approved round, a price or a quantity that differs refuses it.
        refused("price per unit differs", "SELECT supplier_invoice_posting_agrees('$tenant', '$price')")
        refused("bills above its order line's pending", "SELECT supplier_invoice_posting_agrees('$tenant', '$quantity')")
        assertTrue(c.drift().isEmpty(), "the stored balance counts the posted invoice only")
    }

    private companion object {
        const val INV_APPROVE = "supplier_invoice.approve"
        const val PAYABLES = "/api/v1/payables"
    }
}
