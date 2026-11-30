package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 11a-1's change to UC-INT-004 and UC-INT-005 (UseCase-PAY.md, "What slice 11a-1 adds"; BR-INT-005): the invoice a row records
 * carries the row's DTE type and its supplier's NIT and name as copied at recording. The test cases are UC-REP-001's, which causes them.
 * Stage 2 adds the database's half (`V20261130100000__int_dte_row_invoice_type`): the row-invoice agreement check compares the type
 * and the NIT the invoice copied.
 */
class DteInvoiceTypeApiTest : DteTestBase() {
    @Test
    fun `TC-REP-001-12 a row's record carries the row's type`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = "C1", number = "9", date = date, type = "FCAM")))
        assertEquals("LISTA", c.analysed(batch, 1)["status"])
        val cmp = c.lastCmp(date.year)
        val before = c.invoiceCount()

        c.record(batch, rows[0], c.recordBody(s, "C1", "9", date, dteType = "FACT")).expectError(422, "INT_ROW_MISMATCH").also {
            assertEquals("dteType", it.read<String>("$.params.field"))
            assertEquals("FCAM", it.read<String>("$.params.expected"))
        }
        assertEquals(before, c.invoiceCount(), "nothing saved for the refusal")
        assertEquals(cmp, c.lastCmp(date.year))
        assertEquals(1L, c.rowVersion(rows[0]))

        val recorded = c.record(batch, rows[0], c.recordBody(s, "C1", "9", date, dteType = "FCAM")).andExpect(status().isOk)
        val invoice = c.invoiceJson(recorded.read<String>("$.invoice.id"))
        assertEquals("FCAM", invoice.read<String>("$.dteType"))
        assertFalse(invoice.read<Boolean>("$.dteTypeInferred"))
    }

    @Test
    fun `TC-REP-001-12 the database refuses a row recorded as an invoice of another type`() {
        // The row-invoice agreement check (V20261130100000): as the owner role, a link to an invoice that agrees with the row in
        // everything but its type is refused at commit; the same link to an invoice of the row's type commits.
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (_, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = "T12", number = "1", date = date, type = "FCAM")))
        val fact = c.invoice(s, "T12", "1", date = date, dteType = "FACT")
        val refused =
            c.ownerError(
                "UPDATE dte_import_row SET status = 'REGISTRADA', invoice_id = '$fact', recorded_at = now(), " +
                    "recorded_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '${rows[0]}'",
            )
        assertTrue(refused?.contains("a row names a live invoice of its own DTE") == true, refused)
        assertEquals("PENDIENTE", c.storedStatus(rows[0]))
        c.voidInvoice(fact)
        val fcam = c.invoice(s, "T12", "1", date = date, dteType = "FCAM")
        c.link(rows[0], fcam)
        assertEquals("REGISTRADA", c.storedStatus(rows[0]))
        assertEquals(UUID.fromString(fcam), c.invoiceOf(rows[0]))
    }

    @Test
    fun `TC-INT-004-17 the database compares the row's NIT with its supplier's and with the NIT its invoice copied`() {
        // V20261130100000: the agreement check compares the row's NIT with the supplier's NIT now and with the NIT the invoice
        // copied at recording (D3); each clause refuses on its own.
        // As the owner role, only the invoice's copy is forged (its guard and check lifted for that one statement, as the backfill
        // of V20261128140000 did); the supplier's NIT still matches the row, so only the copied-NIT clause can refuse the link.
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (_, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(s), series = "N17", number = "1", date = date),
                    c.row(c.nitOf(s), series = "N17", number = "2", date = date),
                ),
            )
        val forged = c.invoice(s, "N17", "1", date = date)
        val kept = c.invoice(s, "N17", "2", date = date)
        c.owner(
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg",
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_check_tg",
            "UPDATE supplier_invoice SET supplier_nit = '${uniqueNit()}' WHERE id = '$forged'",
            "ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_check_tg",
            "ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_guard_tg",
        )
        val refused =
            c.ownerError(
                "UPDATE dte_import_row SET status = 'REGISTRADA', invoice_id = '$forged', recorded_at = now(), " +
                    "recorded_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '${rows[0]}'",
            )
        assertTrue(refused?.contains("a row names a live invoice of its own DTE") == true, "the copy is not the row's NIT: $refused")
        assertEquals("PENDIENTE", c.storedStatus(rows[0]))
        c.link(rows[1], kept)
        assertEquals(UUID.fromString(kept), c.invoiceOf(rows[1]), "the invoice whose copy is the row's NIT links")

        // The other way round: the copy agrees with the row, the supplier's NIT changed since; the supplier's-NIT clause refuses.
        val moved = c.supplier()
        val (_, movedRows) = c.batchOf(listOf(c.row(c.nitOf(moved), series = "N17", number = "3", date = date)))
        val movedInvoice = c.invoice(moved, "N17", "3", date = date)
        c.owner("UPDATE supplier SET nit = '${uniqueNit()}', version = version + 1 WHERE id = '$moved'")
        val stale =
            c.ownerError(
                "UPDATE dte_import_row SET status = 'REGISTRADA', invoice_id = '$movedInvoice', recorded_at = now(), " +
                    "recorded_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '${movedRows[0]}'",
            )
        assertTrue(stale?.contains("a row names a live invoice of its own DTE") == true, "the supplier's NIT now is not the row's: $stale")
        assertEquals("PENDIENTE", c.storedStatus(movedRows[0]))
    }

    @Test
    fun `TC-REP-001-13 a bulk record sets each type from its row`() {
        val c = company()
        val general = c.supplier(name = "Servicios Generales, S.A.")
        val other = c.supplier(name = "Servicios Pequeños")
        val date = c.today().minusDays(2)
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(general), series = "D1", number = "1", date = date),
                    // A small taxpayer's DTE of a supplier on record as GENERAL_12: no IVA credit all the same (BR-TAX-016).
                    c.row(c.nitOf(other), series = "D1", number = "2", date = date, type = "FPEQ", total = 30_000, vat = 0),
                ),
            )
        val recorded = c.bulk(batch, rows).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.recorded")
        val invoices = recorded.map { c.invoiceJson((it["invoice"] as Map<*, *>)["id"]!!) }
        assertEquals(listOf("FACT", "FPEQ"), invoices.map { it.read<String>("$.dteType") })
        assertEquals(listOf(false, false), invoices.map { it.read<Boolean>("$.dteTypeInferred") })
        assertEquals(listOf(true, false), invoices.map { it.read<Boolean>("$.vatCredit") })
        assertEquals(0L, invoices[1].read<Number>("$.vat").toLong())
        assertEquals(listOf(c.nitOf(general), c.nitOf(other)), invoices.map { it.read<String>("$.supplierNit") })
        assertEquals(listOf("Servicios Generales, S.A.", "Servicios Pequeños"), invoices.map { it.read<String>("$.supplierName") })
    }
}
