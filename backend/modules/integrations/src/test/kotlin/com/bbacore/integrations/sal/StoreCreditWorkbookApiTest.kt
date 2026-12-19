package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-SAL-054 and UC-SAL-059 (V270 build, track T-AR slice A2; BR-SAL-048, BR-SAL-049): the two workbooks, opened and read back cell by
 * cell. Every associate is invented.
 */
class StoreCreditWorkbookApiTest : StoreCreditBatchFixture() {
    private val ledger = "/api/v1/store-credit/ledger"

    private fun ResultActions.workbook() = StoreCreditWorkbook(andReturn().response.contentAsByteArray)

    private fun ResultActions.disposition() = andReturn().response.getHeader("Content-Disposition")

    private fun SalesCompany.customerRow(id: UUID): Map<String, Any?> =
        query("SELECT code, employee_code, legal_name FROM customer WHERE id = ?::uuid", id.toString()).single()

    // ---- UC-SAL-054 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-054-01 the workbook's cells`() {
        val c = twoYears()
        var codeless: UUID? = null
        val f =
            Fixture(c) { fixture ->
                // An associate with no SAP code is listed with its customer code.
                codeless = c.customer(associate = true)
                c.sold(codeless!!, c.line(fixture.smallAb))
            }
        val batch = c.emit()
        val answer = c.preparer().get("$batches/$batch/file").andExpect(status().isOk)
        assertEquals("attachment; filename=\"planilla-descuentos-${c.month()}.xlsx\"", answer.disposition())
        val book = answer.workbook()
        assertEquals(
            listOf(
                "[Content_Types].xml",
                "_rels/.rels",
                "xl/workbook.xml",
                "xl/_rels/workbook.xml.rels",
                "xl/styles.xml",
                "xl/worksheets/sheet1.xml",
            ),
            book.entries,
        )
        assertEquals("PLANILLA", book.sheetName)
        assertNotNull(book.text("A1"))
        assertEquals("Planilla", book.text("B3"))
        assertEquals("Condensado para RR. HH.", book.text("C3"))
        assertEquals("Período", book.text("B5"))
        assertEquals(c.month(), book.text("D5"))
        assertEquals("Planilla", book.text("K7"))
        assertEquals(batch, book.text("L7"))
        val headings =
            mapOf(
                "A" to "No.",
                "B" to "Código SAP",
                "C" to "Asociado",
                "D" to "Código de cliente",
                "E" to "Facturas",
                "F" to "Atrasos",
                "H" to "Abarrotes",
                "I" to "Souvenirs",
                "J" to "Total",
            )
        headings.forEach { (column, text) -> assertEquals(text, book.text("${column}9"), "${column}9") }
        assertNull(book.cells["G9"])

        val one = c.customerRow(f.one)
        val two = c.customerRow(f.two)
        val none = c.customerRow(codeless!!)
        // From row 10, one row per associate in customer-code order; amounts are numbers in quetzales with two decimals.
        assertEquals("1", book.number("A10"))
        assertEquals("DEMO-T001", book.text("B10"))
        assertEquals(one["legal_name"], book.text("C10"))
        assertEquals(one["code"], book.text("D10"))
        assertEquals("1", book.number("E10"))
        assertEquals("0.00", book.number("F10"))
        assertEquals("1000.00", book.number("H10"))
        assertEquals("100.00", book.number("I10"))
        assertEquals("1100.00", book.number("J10"))
        assertEquals("1", book.cells["H10"]!!.style)
        assertEquals("2", book.number("A11"))
        assertEquals("DEMO-T002", book.text("B11"))
        assertEquals(two["legal_name"], book.text("C11"))
        assertEquals("200.00", book.number("H11"))
        assertEquals("0.00", book.number("I11"))
        assertEquals("200.00", book.number("J11"))
        assertEquals("3", book.number("A12"))
        assertEquals(none["code"], book.text("B12"))
        assertEquals(none["code"], book.text("D12"))
        assertEquals("200.00", book.number("J12"))
        // No total row: nothing under the associates.
        assertEquals(12, book.rows().last())
        assertFalse(book.hasFormula())
    }

    @Test
    fun `TC-SAL-054-03 text is never a formula`() {
        val c = twoYears()
        val f = Fixture(c)
        c.owner(
            "UPDATE customer SET legal_name = '=HYPERLINK(\"http://x\",\"<b>A&B</b>\")', employee_code = '+DEMO-T001', " +
                "version = version + 1 " +
                "WHERE id = '${f.one}'",
            "UPDATE customer SET legal_name = '@SUM(1+1)', employee_code = '-DEMO-T002', version = version + 1 WHERE id = '${f.two}'",
        )
        val batch = c.emit()
        val book =
            c
                .preparer()
                .get("$batches/$batch/file")
                .andExpect(status().isOk)
                .workbook()
        assertEquals("+DEMO-T001", book.text("B10"))
        assertEquals("=HYPERLINK(\"http://x\",\"<b>A&B</b>\")", book.text("C10"))
        assertEquals("-DEMO-T002", book.text("B11"))
        assertEquals("@SUM(1+1)", book.text("C11"))
        // Every text cell is an inline string; the special characters are escaped in the XML.
        assertEquals("inlineStr", Regex("""<c r="C10"[^>]* t="(\w+)"""").find(book.sheetXml)!!.groupValues[1])
        assertTrue(book.sheetXml.contains("&lt;b&gt;A&amp;B&lt;/b&gt;"))
        assertFalse(book.sheetXml.contains("<b>"))
        assertFalse(book.hasFormula())
        // The return reads the same codes back.
        c.load(batch, rows(Triple("+DEMO-T001", 100_000, 10_000), Triple("-DEMO-T002", 20_000, 0))).andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-054-04 not found, another company's batch and the permission`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        val other = twoYears()
        other.preparer().get("$batches/$batch/file").expectError(404, "RESOURCE_NOT_FOUND")
        c.preparer().get("$batches/${UUID.randomUUID()}/file").expectError(404, "RESOURCE_NOT_FOUND")
        c.preparer().get("$batches/not-a-uuid/file").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, "sale.read")
            .get("$batches/$batch/file")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("store_credit.read"))
        signedIn(c.tenant, "store_credit.prepare").get("$batches/$batch/file").expectError(403, "AUTH_FORBIDDEN")
        client().get("$batches/$batch/file").expectError(401, "AUTH_UNAUTHENTICATED")
        // The same file in both states (EMITIDA, APLICADA): the workbook does not depend on the batch's state (A1).
        val before =
            c
                .preparer()
                .get("$batches/$batch/file")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsByteArray
        c.settle(batch)
        val after =
            c
                .preparer()
                .get("$batches/$batch/file")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsByteArray
        assertTrue(before.contentEquals(after))
    }

    // ---- UC-SAL-059 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-059-02 text is never a formula in the ledger's workbook`() {
        val c = twoYears()
        val f = Fixture(c)
        c.owner(
            "UPDATE customer SET legal_name = '=1+1&\"<x>\"', employee_code = '=DEMO-T001', version = version + 1 WHERE id = '${f.one}'",
        )
        val answer =
            c.preparer().get("$ledger.xlsx", "month" to c.month(), "customerId" to f.one.toString()).andExpect(status().isOk)
        assertEquals("attachment; filename=\"cedula-=DEMO-T001-${c.month()}.xlsx\"", answer.disposition().let(::decoded))
        val book = answer.workbook()
        assertEquals("CEDULA", book.sheetName)
        assertEquals("=1+1&\"<x>\"", book.text("B2"))
        assertEquals("=DEMO-T001", book.text("B3"))
        assertEquals(c.month(), book.text("B4"))
        assertTrue(book.sheetXml.contains("=1+1&amp;&quot;&lt;x&gt;&quot;"))
        assertFalse(book.sheetXml.contains("<x>"))
        assertFalse(book.hasFormula())
        // The blocks: Abarrotes (1 line), Souvenirs (4 instalments, the purchase's label), then the payments applied (none yet).
        assertEquals("Abarrotes", book.text("A6"))
        assertEquals("Factura", book.text("A7"))
        assertEquals("1 de 1", book.text("D8"))
        assertEquals("1000.00", book.number("F8"))
        assertEquals("0.00", book.number("G8"))
        assertEquals("1000.00", book.number("H8"))
        assertNull(book.cells["C8"])
        assertEquals("Souvenirs", book.text("A10"))
        assertEquals("Primera", book.text("C12"))
        assertEquals("1 de 4", book.text("D12"))
        assertEquals("4 de 4", book.text("D15"))
        assertEquals("100.00", book.number("F12"))
        assertEquals("Pagos aplicados", book.text("A17"))
        assertEquals("Estado", book.text("G18"))
        assertEquals(18, book.rows().last())
    }

    @Test
    fun `TC-SAL-059-03 the workbook's parameters, customer, company and permission`() {
        val c = twoYears()
        val f = Fixture(c)
        val reader = c.preparer()
        val path = "$ledger.xlsx"
        val id = f.one.toString()
        reader.get(path).expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("customerId"))
        reader
            .get(
                path,
                "customerId" to "x",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("customerId"))
        reader
            .get(path, "customerId" to id, "customerId" to id)
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("customerId"))
        for (bad in listOf("2026-13", "2025-12", "abc")) {
            reader
                .get(path, "customerId" to id, "month" to bad)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value("month"))
        }
        reader
            .get(path, "customerId" to id, "month" to "2027-01", "month" to "2027-02")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("month"))
        // Another parameter is ignored; the month defaults to the current one.
        val ok = reader.get(path, "customerId" to id, "x" to "1").andExpect(status().isOk)
        assertEquals("cedula-DEMO-T001-${c.month()}.xlsx", filename(ok))
        // Unknown, another company's and a customer that is not a SOCIO.
        reader.get(path, "customerId" to UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
        reader.get(path, "customerId" to c.credit.toString()).expectError(404, "RESOURCE_NOT_FOUND")
        val other = twoYears()
        val foreign = other.associate("DEMO-T001")
        reader.get(path, "customerId" to foreign.toString()).expectError(404, "RESOURCE_NOT_FOUND")
        other.preparer().get(path, "customerId" to id).expectError(404, "RESOURCE_NOT_FOUND")
        // An associate with no SAP code: the file is named with the customer's code.
        val codeless = c.customer(associate = true)
        val named = reader.get(path, "customerId" to codeless.toString()).andExpect(status().isOk)
        assertEquals("cedula-${c.customerRow(codeless)["code"]}-${c.month()}.xlsx", filename(named))
        assertEquals(c.customerRow(codeless)["code"], named.workbook().text("B3"))
        signedIn(c.tenant, "sale.read")
            .get(path, "customerId" to id)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("store_credit.read"))
        client().get(path, "customerId" to id).expectError(401, "AUTH_UNAUTHENTICATED")
    }

    private fun decoded(header: String?): String = java.net.URLDecoder.decode(header.orEmpty(), Charsets.UTF_8)

    private fun filename(answer: ResultActions): String =
        Regex("""filename="?([^";]+)"?""").find(answer.disposition().orEmpty())!!.groupValues[1]
}
