package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * Slice 11a-1's change to UC-INT-004 and UC-INT-005 (UseCase-PAY.md, "What slice 11a-1 adds"; BR-INT-005): the invoice a row records
 * carries the row's DTE type and its supplier's NIT and name as copied at recording. The test cases are UC-REP-001's, which causes them.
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
