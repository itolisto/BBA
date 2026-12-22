package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-PAY-004: void a supplier invoice (BR-PAY-011, BR-INV-012, BR-PUR-004, BR-JRN-014); UC-SUP-008 E5 (BR-SUP-002). */
class SupplierInvoiceVoidApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private val transfers = "/api/v1/stock-transfers"

    private fun PayCompany.requester(): TestClient = signedIn(tenant, "stock_transfer.create", "stock_transfer.read", "stock.read")

    private fun PayCompany.approver(): TestClient = signedIn(tenant, "stock_transfer.approve", "stock_transfer.read", "stock.read")

    private fun PayCompany.transfer(
        product: UUID,
        quantity: Long,
        by: TestClient = requester(),
    ): String =
        by
            .post(
                transfers,
                """{"originBranchId":"$b1","destinationBranchId":"$b2","lines":[{"productId":"$product","quantity":$quantity}]}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    private fun approveTransfer(
        id: String,
        by: TestClient,
    ): ResultActions = by.post("$transfers/$id/approve", null, ifMatch(transferVersion(id, by)))

    /** No transfer page: the version is read from the list (UC-INV-008). */
    private fun transferVersion(
        id: String,
        by: TestClient,
    ): Int = by.get(transfers).read<List<Int>>("$.items[?(@.id == '$id')].version").single()

    @Test
    fun `TC-PAY-004-02 void reverses everything`() {
        val c = company()
        val order = c.approvedOrder(listOf(c.po.expense(10_000), c.po.inventory(c.p1, 2000, 11_200)))
        val first = c.recorded(c.body(listOf(c.expense(10_000, orderLine = 1)), order = order))
        val second = c.recorded(c.body(listOf(c.inventory(c.p1, 2000, 11_200, orderLine = 2)), order = order))
        assertEquals("FACTURADA", c.orderStatus(order))
        assertEquals(10_000L + 22_400, c.balance())
        val voided = c.void(second).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("ANULADA", voided.read<String>("$.status"))
        assertEquals("VOIDED", voided.read<String>("$.entry.status"))
        assertTrue(voided.read<String>("$.reversal.number").startsWith("RV-${c.today().year}-"))
        val entry = c.entryOf(second)
        val reversal = c.query("SELECT * FROM journal_entry WHERE id = ?", entry["reversed_by"]).single()
        assertEquals(entry["entry_date"], reversal["entry_date"])
        assertEquals(
            c.entryLines(entry["id"]).map { Triple(it["code"], it["credit"], it["debit"]) },
            c.entryLines(reversal["id"]).map { Triple(it["code"], it["debit"], it["credit"]) },
            "the reversal mirrors the entry",
        )
        val exit = c.movements(second).last()
        assertEquals("ANULACION_COMPRA", exit["kind"])
        assertEquals(c.today(), (exit["movement_date"] as java.sql.Date).toLocalDate())
        assertEquals(2000L, exit["quantity_out"])
        assertEquals(20_000L, exit["value_out"])
        val keeper = signedIn(c.tenant, "stock.read", "stock_cost.read")
        val kardex = keeper.get("/api/v1/products/${c.p1}/movements", "branchId" to c.b1.toString()).read<Map<String, Any?>>("$.items[0]")
        assertEquals("ANULACION_COMPRA", kardex["kind"])
        assertEquals(voided.read<String>("$.number"), kardex["documentNumber"])
        assertEquals(0L to 0L, c.stockOf(c.p1))
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
        assertEquals(10_000, c.balance())
        c.void(first).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("APROBADA", c.orderStatus(order))
        assertEquals(0, c.balance())
        val detail = c.po.admin.get("/api/v1/purchase-orders/$order")
        assertEquals(listOf(0L, 0L), detail.read<List<Any>>("$.lines[*].invoicedQuantity").map { it.long() })
        assertEquals(listOf("ANULADA", "ANULADA"), detail.read<List<String>>("$.invoices[*].status"))
    }

    @Test
    fun `TC-PAY-004-03 two lines of one product`() {
        val c = company()
        c.opening(c.p1, quantity = 10_000, value = 100_000)
        val id = c.recorded(c.body(listOf(c.inventory(c.p1, 2000, 1120), c.inventory(c.p1, 3000, 2240))))
        assertEquals(15_000L to 100_000L + 2000 + 6000, c.stockOf(c.p1))
        c.voided(id)
        val moves = c.movements(id)
        assertEquals(listOf("COMPRA", "COMPRA", "ANULACION_COMPRA", "ANULACION_COMPRA"), moves.map { it["kind"] })
        assertEquals(listOf(3000L, 2000L), moves.drop(2).map { it["quantity_out"] }, "the line entered last leaves first")
        assertEquals(listOf(6000L, 2000L), moves.drop(2).map { it["value_out"] }, "each at its own COMPRA's value")
        assertEquals(10_000L to 100_000L, c.stockOf(c.p1))
    }

    @Test
    fun `TC-PAY-004-04 its stock has moved since`() {
        val c = company()
        val q = c.product()
        c.opening(c.p1, quantity = 10_000, value = 100_000)
        val id = c.recorded(c.body(listOf(c.inventory(c.p1, 2000, 1120), c.inventory(q, 1000, 1120))))
        val entry = c.entryOf(id)
        approveTransfer(c.transfer(c.p1, 1000), c.approver()).andExpect(status().isOk)
        val refused = c.void(id).refused(409, "PAY_STOCK_MOVED")
        assertEquals(1, refused.read<Int>("$.params.line"))
        assertTrue(refused.read<String>("$.params.product").startsWith("P-"))
        assertEquals("POSTED", c.query("SELECT status FROM journal_entry WHERE id = ?", entry["id"]).single()["status"])
        assertEquals(2, c.movements(id).size, "no exit")
        assertEquals(3360, c.balance())
        assertNull(c.counter("RV"), "no reversal number taken")
        val ofQ = c.recorded(c.body(listOf(c.inventory(q, 500, 1120))))
        c.void(ofQ).andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-004-04 a stock adjustment since blocks it too`() {
        // Slice 17-adj: an adjustment's movement is not among the undone kinds of BR-INV-012.
        val c = company()
        c.role("INVENTORY_ADJUSTMENT", "612010158")
        val id = c.recorded(c.body(listOf(c.inventory(c.p1, 2000, 1120))))
        val adjustments = "/api/v1/stock-adjustments"
        val adjustment =
            signedIn(c.tenant, "stock_adjustment.create")
                .post(
                    adjustments,
                    """{"branchId":"${c.b1}","reason":"PRODUCTO_DANADO","lines":[{"productId":"${c.p1}","quantity":500}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        signedIn(c.tenant, "stock_adjustment.approve")
            .post("$adjustments/$adjustment/approve", null, ifMatch(1))
            .andExpect(status().isOk)
        c.void(id).refused(409, "PAY_STOCK_MOVED")
        assertEquals(listOf("COMPRA"), c.movements(id).map { it["kind"] }, "no exit")
    }

    @Test
    fun `TC-PAY-004-11 a later purchase undone first no longer blocks`() {
        // BR-INV-012 as revised by the user on 2026-11-23.
        val c = company()
        val a = c.recorded(c.body(listOf(c.inventory(c.p1, 1000, 1120))))
        val b = c.recorded(c.body(listOf(c.inventory(c.p1, 2000, 2240))))
        // B is live: it still blocks A.
        val refused = c.void(a).refused(409, "PAY_STOCK_MOVED")
        assertEquals(1, refused.read<Int>("$.params.line"))
        assertEquals(1, c.movements(a).size, "no exit")
        // B undone first, then A.
        c.voided(b)
        c.voided(a)
        assertEquals(0L to 0L, c.stockOf(c.p1))
        assertEquals(listOf("COMPRA", "ANULACION_COMPRA"), c.movements(a).map { it["kind"] })
        // An undone purchase in between, then a transfer out: the transfer blocks.
        val a2 = c.recorded(c.body(listOf(c.inventory(c.p1, 1000, 1120))))
        c.voided(c.recorded(c.body(listOf(c.inventory(c.p1, 2000, 2240)))))
        approveTransfer(c.transfer(c.p1, 500), c.approver()).andExpect(status().isOk)
        c.void(a2).refused(409, "PAY_STOCK_MOVED")
        assertEquals(1, c.movements(a2).size, "no exit")
        assertEquals("CONTABILIZADA", c.reader.get("$INVOICES/$a2").read<String>("$.status"))
        // An opening after the purchase still blocks, as a code and not a 500 (it has no document type).
        val q = c.product()
        val a3 = c.recorded(c.body(listOf(c.inventory(q, 1000, 1120))))
        c.opening(q, quantity = 1000, value = 1000, date = c.today())
        c.void(a3).refused(409, "PAY_STOCK_MOVED")
        assertEquals(1, c.movements(a3).size, "no exit")
    }

    @Test
    fun `TC-PAY-004-05 closed period, already voided, two at once`() {
        val c = company()
        val inClosed = c.recorded()
        c.closePeriod(c.today().year, c.today().monthValue)
        val closed = c.void(inClosed).refused(409, "JRN_PERIOD_CLOSED")
        assertEquals(c.today().monthValue, closed.read<Int>("$.params.month"))
        assertNull(c.counter("RV"), "no number taken")
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 WHERE " +
                "status = 'CLOSED'",
        )
        val done = c.recorded().also { c.voided(it) }
        assertEquals("ANULADA", c.void(done, version = 2).refused(409, "PAY_INVOICE_STATUS_INVALID").read<String>("$.params.status"))
        val raced = c.recorded(c.body(listOf(c.inventory(c.p1))))
        val other = signedIn(c.tenant, INV_READ, INV_VOID)
        c.finance.get("/api/v1/me")
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val results =
            try {
                listOf(c.finance, other)
                    .map { by ->
                        pool.submit<Int> {
                            start.await()
                            c
                                .void(raced, version = 1, by = by)
                                .andReturn()
                                .response.status
                        }
                    }.also { start.countDown() }
                    .map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }
        assertTrue(results.sorted() == listOf(200, 409) || results.sorted() == listOf(200, 412), "$results")
        assertEquals(
            1,
            c.query("SELECT id FROM journal_entry WHERE origin = 'REVERSAL' AND reference = ?", c.entryOf(raced)["number"]).size,
        )
        assertEquals(1, c.movements(raced).count { it["kind"] == "ANULACION_COMPRA" })
    }

    @Test
    fun `TC-PAY-004-06 body and versions`() {
        val c = company()
        val id = c.recorded()

        fun send(
            body: String,
            headers: Map<String, String> = ifMatch(1),
        ) = c.finance.post("$INVOICES/$id/void", body, headers)
        assertEquals(listOf("reason" to "REQUIRED"), send("{}").refused(400, "VALIDATION_FAILED").fieldErrors())
        assertEquals(listOf("reason" to "REQUIRED"), send("""{"reason":"   "}""").refused(400, "VALIDATION_FAILED").fieldErrors())
        assertEquals(
            listOf("reason" to "TOO_LONG"),
            send("""{"reason":"${"x".repeat(501)}"}""").refused(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertTrue("extra" to "UNKNOWN_FIELD" in send("""{"reason":"x","extra":1}""").refused(400, "VALIDATION_FAILED").fieldErrors())
        assertEquals(1, send("""{"reason":"x"}""", ifMatch(2)).refused(412, "VERSION_CONFLICT").read<Int>("$.params.current"))
        send("""{"reason":"x"}""", emptyMap()).refused(428, "VERSION_REQUIRED")
        assertEquals(1L, c.version(id))
        assertEquals("CONTABILIZADA", c.reader.get("$INVOICES/$id").read<String>("$.status"))
    }

    @Test
    fun `TC-PAY-004-07 audit event`() {
        val c = company()
        val order = c.approvedOrder(listOf(c.po.expense(10_000)))
        val id = c.recorded(c.body(listOf(c.expense(10_000, orderLine = 1)), order = order))
        val voided = c.void(id, reason = "Serie equivocada").andExpect(status().isOk)
        val event = auditEvents(c.tenant, "supplier_invoice.void").single()
        assertEquals("INFO", event.severity)
        assertEquals(UUID.fromString(id), event.entityId)
        assertTrue(event.before!!.contains("\"CONTABILIZADA\""), event.before)
        val after = event.after!!
        listOf("number", "reason", "reversal", "orderStatus").forEach { assertTrue(after.contains("\"$it\""), "$it in $after") }
        assertTrue(after.contains("\"Serie equivocada\"") && after.contains("\"APROBADA\"") && after.contains("\"ANULADA\""), after)
        val entry = c.entryOf(id)["id"] as UUID
        assertTrue(auditEvents(c.tenant, "journal_entry.void").any { it.entityId == entry })
        val reversal = UUID.fromString(voided.read<String>("$.reversal.id"))
        assertTrue(auditEvents(c.tenant, "journal_entry.post").any { it.entityId == reversal })
    }

    @Test
    fun `TC-PAY-004-08 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val id = a.recorded()
        a.void(id, version = 1, by = b.finance).refused(404, "RESOURCE_NOT_FOUND")
        val refused = a.void(id, version = 1, by = a.accountant).refused(403, "AUTH_FORBIDDEN")
        assertEquals(INV_VOID, refused.read<String>("$.params.permission"))
        assertEquals("CONTABILIZADA", a.reader.get("$INVOICES/$id").read<String>("$.status"))
    }

    @Test
    fun `TC-PAY-004-09 a void and a transfer of its product at once`() {
        val c = company()
        c.opening(c.p1, quantity = 10_000, value = 100_000)
        val id = c.recorded(c.body(listOf(c.inventory(c.p1, 2000, 1120))))
        val transfer = c.transfer(c.p1, 11_000)
        val approver = c.approver()
        val version = transferVersion(transfer, approver)
        c.finance.get("/api/v1/me")
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val (voidStatus, transferStatus) =
            try {
                val v =
                    pool.submit<Int> {
                        start.await()
                        c
                            .void(id, version = 1)
                            .andReturn()
                            .response.status
                    }
                val t =
                    pool.submit<Int> {
                        start.await()
                        approver
                            .post("$transfers/$transfer/approve", null, ifMatch(version))
                            .andReturn()
                            .response.status
                    }
                start.countDown()
                v.get(30, TimeUnit.SECONDS) to t.get(30, TimeUnit.SECONDS)
            } finally {
                pool.shutdownNow()
            }
        val moves =
            c.query(
                "SELECT kind, sequence FROM stock_movement WHERE product_id = ? AND branch_id = ? ORDER BY sequence",
                c.p1,
                c.b1,
            )
        if (voidStatus == 200) {
            // The void went first: the transfer then found the stock before the invoice (10 000), below its 11 000.
            assertEquals(422, transferStatus)
            assertEquals(listOf("APERTURA", "COMPRA", "ANULACION_COMPRA"), moves.map { it["kind"] })
        } else {
            assertEquals(409, voidStatus)
            assertEquals(200, transferStatus)
            assertEquals(listOf("APERTURA", "COMPRA", "TRASPASO_SALIDA"), moves.map { it["kind"] })
        }
    }

    @Test
    fun `TC-PAY-004-10 a voided DTE is recorded again, an expense invoice`() {
        val c = company()
        val number = dte()
        val first = c.record(c.body(listOf(c.expense(5000)), series = "F", number = number)).andExpect(status().isCreated)
        c.voided(first.read("$.id"))
        assertTrue(c.movements(first.read("$.id")).isEmpty(), "A2: no stock moved")
        val again = c.record(c.body(listOf(c.expense(5000)), series = "F", number = number)).andExpect(status().isCreated)
        assertNotEquals(first.read<String>("$.number"), again.read<String>("$.number"))
        assertEquals(first.read<String>("$.number"), c.reader.get("$INVOICES/${first.read<String>("$.id")}").read<String>("$.number"))
    }

    @Test
    fun `TC-PAY-003-25 a supplier with a balance cannot be stopped`() {
        val c = company()
        val supplierPath = "/api/v1/suppliers"
        val reader = signedIn(c.tenant, "supplier.read")

        fun stop(
            supplier: UUID,
            status: String,
        ): ResultActions {
            val version = reader.get("$supplierPath/$supplier").read<Int>("$.version")
            return c.logistics.post("$supplierPath/$supplier/deactivate", """{"status":"$status","reason":"Revisión"}""", ifMatch(version))
        }
        val s = c.supplier()
        val id = c.recorded(c.body(listOf(c.inventory(c.p1, 12_000, 44_800), c.expense(112_000)), supplier = s))
        listOf("INACTIVO", "BLOQUEADO").forEach {
            assertEquals(649_600, stop(s, it).refused(409, "SUP_HAS_BALANCE").read<Any>("$.params.balance").long())
        }
        assertTrue(auditEvents(c.tenant, "supplier.deactivate").isEmpty(), "no event for the refusals")
        c.voided(id)
        assertEquals("INACTIVO", stop(s, "INACTIVO").andExpect(status().isOk).read<String>("$.status"))
        // At once, for another supplier: the two lock its row and run one after the other.
        val other = c.supplier()
        c.accountant.get("/api/v1/me")
        val version = reader.get("$supplierPath/$other").read<Int>("$.version")
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val (invoice, deactivation) =
            try {
                val i =
                    pool.submit<ResultActions> {
                        start.await()
                        c.record(c.body(supplier = other))
                    }
                val d =
                    pool.submit<ResultActions> {
                        start.await()
                        c.logistics.post(
                            "$supplierPath/$other/deactivate",
                            """{"status":"INACTIVO","reason":"Sin uso"}""",
                            ifMatch(version),
                        )
                    }
                start.countDown()
                i.get(30, TimeUnit.SECONDS) to d.get(30, TimeUnit.SECONDS)
            } finally {
                pool.shutdownNow()
            }
        val statuses = invoice.andReturn().response.status to deactivation.andReturn().response.status
        assertTrue(statuses == (201 to 409) || statuses == (422 to 200), "$statuses")
        if (statuses.first == 201) {
            assertEquals("SUP_HAS_BALANCE", deactivation.read<String>("$.code"))
        } else {
            assertEquals("PAY_SUPPLIER_NOT_ACTIVE", invoice.read<String>("$.code"))
        }
    }

    // ---- BR-APR-007: whoever recorded the invoice cannot void it ---------------------------------------------------------

    @Test
    fun `TC-PAY-004-14 whoever recorded the invoice cannot void it, another person can`() {
        val c = company()
        // One person holding both supplier_invoice.post and supplier_invoice.void (as ADMIN does).
        val both = signedIn(c.tenant, INV_READ, INV_POST, INV_VOID)
        val id = c.record(by = both).andExpect(status().isCreated).read<String>("$.id")
        val balance = c.balance()
        c
            .void(id, by = both)
            .refused(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("SUPPLIER_INVOICE"))
        assertEquals(
            listOf("CONTABILIZADA" to 1L),
            c.query("SELECT status, version FROM supplier_invoice").map {
                it["status"] to
                    it["version"]
            },
        )
        assertEquals(balance, c.balance())
        assertEquals(0, c.query("SELECT 1 FROM journal_entry WHERE origin = 'REVERSAL'").size)
        assertTrue(auditEvents(c.tenant, "supplier_invoice.void").isEmpty())

        c.voided(id).andExpect(jsonPath("$.status").value("ANULADA"))
    }

    @Test
    fun `TC-PAY-004-15 the database refuses the void of an invoice by whoever recorded it`() {
        val c = company()
        val id = c.recorded()

        fun void(voider: String) =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = $voider, " +
                    "updated_at = now(), updated_by = $voider, version = version + 1 WHERE id = '$id'",
            )

        val refused = void("created_by")
        assertTrue(refused?.contains("whoever recorded an invoice cannot void it (BR-APR-007)") == true, refused)
        assertNull(void("gen_random_uuid()"), "another person's identical void passes the guard")
        assertEquals("CONTABILIZADA", c.query("SELECT status FROM supplier_invoice").single()["status"])
    }
}
