package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 12c stage 3: received DTEs and the waiting supplier invoice (UC-INT-004 A4, UC-INT-005 A3; BR-PAY-021, BR-PAY-023, BR-INT-005
 * as revised; the user's decision 1 of list 12c, 2026-12-07).
 */
class DteWaitingInvoiceApiTest : DteTestBase() {
    private fun DteCompany.approver() = signedIn(tenant, "supplier_invoice.read", "supplier_invoice.approve")

    private fun DteCompany.discardInvoice(
        id: String,
        version: Int = 1,
    ) = accountant
        .post("/api/v1/supplier-invoices/$id/discard", """{"reason":"Se registrará de nuevo"}""", ifMatch(version))
        .andExpect(status().isOk)

    @Test
    fun `TC-INT-004-19 a row recorded as a waiting invoice, and freed by its discard`() {
        val c = company()
        val s = c.supplier()
        val order = c.approvedOrder(s, 112_000)
        val series = unique("W")
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = series, number = "1", date = date, total = 123_200, vat = 13_200)))
        // The DTE bills the order's line at a price above the order's: the invoice waits, the row is recorded with it.
        val lines =
            """{"kind":"GASTO","orderLineNo":1,"description":"Servicio","accountId":"${c.account(DteCodes.EXPENSE)}",""" +
                """"quantity":1000,"unitPrice":123200}"""
        val answer =
            c
                .record(batch, rows[0], c.recordBody(s, series, "1", date, total = 123_200, order = order, lines = lines))
                .andExpect(status().isOk)
        assertEquals("REGISTRADA", answer.read<String>("$.status"))
        assertEquals("PENDIENTE_AUTORIZACION", answer.read<String>("$.invoice.status"))
        val invoice = answer.read<String>("$.invoice.id")
        assertEquals(0L, c.entryCount(), "nothing posted")
        assertTrue(c.drift().isEmpty())
        // The analysis counts it recorded: a waiting invoice is live, and the row cannot be discarded.
        c.analysed(batch, 1).also {
            assertEquals("REGISTRADA", it["status"])
            assertEquals("PENDIENTE_AUTORIZACION", (it["invoice"] as Map<*, *>)["status"])
        }
        c.discard(batch, rows[0]).expectError(409, "INT_ROW_STATUS_INVALID")
        // Its discard frees the row and its DTE: analysed as pending again, recorded again as an expense.
        c.discardInvoice(invoice)
        c.analysed(batch, 1).also {
            assertNotEquals("REGISTRADA", it["status"])
            assertEquals("DESCARTADA", (it["invoice"] as Map<*, *>)["status"])
        }
        val again =
            c.record(batch, rows[0], c.recordBody(s, series, "1", date, total = 123_200)).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", again.read<String>("$.invoice.status"))
        assertNotEquals(invoice, again.read<String>("$.invoice.id"))
        assertEquals(UUID.fromString(again.read<String>("$.invoice.id")), c.invoiceOf(rows[0]))
        assertEquals("APROBADA", c.query("SELECT status FROM purchase_order WHERE id = ?", UUID.fromString(order)).single()["status"])
    }

    @Test
    fun `TC-INT-005-16 a bulk row of a supplier with open orders is recorded as a waiting invoice`() {
        val c = company()
        val withOrders = c.supplier()
        c.approvedOrder(withOrders, 99_900)
        val plain = c.supplier()
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(withOrders)), c.row(c.nitOf(plain))))
        assertEquals(listOf(true, true), (1..2).map { c.analysed(batch, it)["bulkReady"] })
        val recorded = c.bulk(batch, rows).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.recorded")
        val ids = recorded.map { (it["invoice"] as Map<*, *>)["id"] as String }
        val waiting = c.invoiceJson(ids[0])
        assertEquals("PENDIENTE_AUTORIZACION", waiting.read<String>("$.status"))
        assertEquals(listOf("OPEN_ORDER_NOT_BILLED"), waiting.read<List<String>>("$.differences[*].kind"))
        assertEquals("CONTABILIZADA", c.invoiceJson(ids[1]).read<String>("$.status"), "a supplier with no open order posts at once")
        rows.forEach { assertEquals("REGISTRADA", c.storedStatus(it)) }
        assertEquals(1L, c.entryCount(), "the waiting invoice posts nothing")
        // Authorised by someone else than the recorder: it posts as an expense, the order untouched.
        val posted =
            c
                .approver()
                .post("/api/v1/supplier-invoices/${ids[0]}/authorize", null, ifMatch(1))
                .andExpect(status().isOk)
        assertEquals("CONTABILIZADA", posted.read<String>("$.status"))
        assertEquals(2L, c.entryCount())
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-014-04 a rejected invoice that bills no order is not compared, only discarded`() {
        val c = company()
        val withOrders = c.supplier()
        c.approvedOrder(withOrders, 99_900)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(withOrders))))
        val id =
            c
                .bulk(batch, rows)
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.recorded")
                .map { (it["invoice"] as Map<*, *>)["id"] as String }
                .single()
        c
            .approver()
            .post("/api/v1/supplier-invoices/$id/reject-difference", """{"reason":"No corresponde"}""", ifMatch(1))
            .andExpect(status().isOk)
        assertEquals("DIFERENCIA_RECHAZADA", c.invoiceJson(id).read<String>("$.status"))
        c.accountant
            .post("/api/v1/supplier-invoices/$id/compare", null, ifMatch(2))
            .expectError(422, "PAY_INVOICE_WITHOUT_ORDER")
        c.discardInvoice(id, version = 2)
        assertEquals(0L, c.entryCount(), "nothing posted")
    }
}
