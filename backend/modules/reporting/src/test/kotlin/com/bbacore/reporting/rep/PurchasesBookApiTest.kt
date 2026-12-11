package com.bbacore.reporting.rep

import com.bbacore.reporting.fin.ReportApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * UC-REP-001, the purchases book (BR-REP-002, BR-REP-004, BR-PAY-008), on invoices recorded and voided through purchasing's API, with
 * the clock at 2026-11-17 (ReportApiTest). The book's own halves of TC-REP-001-09 and TC-REP-001-11, whose invoice halves live in
 * purchasing (`SupplierInvoiceDteTypeApiTest`), are here.
 */
class PurchasesBookApiTest : ReportApiTest() {
    private val book = "/api/v1/reports/purchase-book"
    private val november = arrayOf("year" to "2026", "month" to "11")
    private val october = arrayOf("year" to "2026", "month" to "10")

    private fun company() = Purchases { tenant, permissions -> signedIn(tenant, *permissions) }

    private fun day(d: Int): LocalDate = LocalDate.of(2026, 11, d)

    private fun TestClient.book(vararg query: Pair<String, String>): ResultActions = get(book, *query).andExpect(status().isOk)

    private fun ResultActions.rows(): List<Map<String, Any?>> = read("$.items")

    private fun Map<String, Any?>.long(field: String): Long = (this[field] as Number).toLong()

    private fun ResultActions.summary(field: String): Long = read<Number>("$.summary.$field").toLong()

    private val amounts = listOf("goodsBase", "servicesBase", "fixedAssetsBase", "vat", "noCredit", "smallTaxpayer", "idp")

    @Test
    fun `TC-REP-001-02 which invoices and their columns`() {
        val c = company()
        val credit = c.record(listOf(c.goods(22_400), c.expense(11_200)), day(5))
        val noCredit = c.record(listOf(c.expense(56_000)), day(5), vatCredit = false)
        val small = c.record(listOf(c.expense(30_000)), day(10), vatCredit = false, dteType = "FPEQ")
        val fixed = c.record(listOf(c.expense(112_000, kind = "ACTIVO_FIJO")), day(12))
        val voided = c.record(listOf(c.expense(11_200)), day(12)).also { c.void(it) }
        // Dated last month and recorded today: its stock date is this month's (BR-INV-011), its book last month's.
        val lastMonth = c.record(listOf(c.goods(11_200)), LocalDate.of(2026, 10, 30))

        val answer = c.reader.book(*november)
        val rows = answer.rows()
        assertEquals(listOf(credit, noCredit, small, fixed), rows.map { it["invoiceId"] }, "date, then number (two on the 5th)")
        listOf(voided, lastMonth).forEach { id -> assertFalse(rows.any { it["invoiceId"] == id }) }

        fun row(id: String) = rows.single { it["invoiceId"] == id }

        val bases = c.bases(credit)
        assertEquals(bases.getValue("INVENTARIO"), row(credit).long("goodsBase"))
        assertEquals(bases.getValue("GASTO"), row(credit).long("servicesBase"))
        assertEquals(c.stored(credit)["vat_total"], row(credit).long("vat"))
        assertEquals(0L, row(credit).long("noCredit"))
        assertEquals(listOf(0L, 0L, 0L, 0L, 56_000L, 0L, 0L), amounts.map { row(noCredit).long(it) }, "no credit: its total, no base")
        assertEquals(listOf(0L, 0L, 0L, 0L, 0L, 30_000L, 0L), amounts.map { row(small).long(it) }, "an FPEQ: the small taxpayer's column")
        assertEquals("FPEQ", row(small)["dteType"])
        assertEquals(c.bases(fixed).getValue("ACTIVO_FIJO"), row(fixed).long("fixedAssetsBase"))
        assertEquals(0L, row(fixed).long("goodsBase"))
        rows.forEach { assertEquals(it.long("total"), amounts.sumOf { field -> it.long(field) }, "the columns add up to the total") }
        assertEquals(c.stored(credit)["number"], row(credit)["number"])
        assertEquals(4L, answer.summary("documentCount"))
        (amounts + "total").forEach { field -> assertEquals(rows.sumOf { it.long(field) }, answer.summary(field), field) }
        assertTrue(answer.read<Boolean>("$.preliminary"))
        assertEquals(2026, answer.read<Int>("$.year"))
        assertEquals(11, answer.read<Int>("$.month"))
        // Last month's book holds the invoice dated there.
        assertEquals(
            listOf(lastMonth),
            c.reader
                .book(*october)
                .rows()
                .map { it["invoiceId"] },
        )
    }

    @Test
    fun `TC-REP-001-02 every row's columns add up to its total and the summary to the rows`() {
        val c = company()
        // One invoice with every kind of line and IVA credit, one without credit (FACT), one FPEQ.
        c.record(listOf(c.goods(33_600), c.expense(22_400), c.expense(44_800, kind = "ACTIVO_FIJO")), day(3))
        c.record(listOf(c.goods(10_001), c.expense(7_777)), day(4), vatCredit = false)
        c.record(listOf(c.expense(12_345)), day(4), vatCredit = false, dteType = "FPEQ")
        val answer = c.reader.book(*november)
        val rows = answer.rows()
        assertEquals(3, rows.size)
        assertTrue(rows[0].long("goodsBase") > 0 && rows[0].long("servicesBase") > 0 && rows[0].long("fixedAssetsBase") > 0)
        rows.forEach { assertEquals(it.long("total"), amounts.sumOf { field -> it.long(field) }, it.toString()) }
        assertEquals(rows.size.toLong(), answer.summary("documentCount"))
        (amounts + "total").forEach { field -> assertEquals(rows.sumOf { it.long(field) }, answer.summary(field), field) }
        assertEquals(
            answer.summary("total"),
            amounts.sumOf { answer.summary(it) },
            "the summary's columns add up to its total",
        )
    }

    @Test
    fun `TC-REP-001-03 a later void leaves the month`() {
        val c = company()
        val kept = c.record(listOf(c.expense(11_200)), LocalDate.of(2026, 10, 20))
        val later = c.record(listOf(c.expense(22_400)), LocalDate.of(2026, 10, 21))
        val before = c.reader.book(*october)
        assertEquals(listOf(kept, later), before.rows().map { it["invoiceId"] })
        c.void(later) // October is still open
        val after = c.reader.book(*october)
        assertEquals(listOf(kept), after.rows().map { it["invoiceId"] })
        assertEquals(before.summary("total") - 22_400, after.summary("total"))
        assertEquals(before.summary("documentCount") - 1, after.summary("documentCount"))
        assertEquals(before.summary("vat") - (c.stored(later)["vat_total"] as Long), after.summary("vat"))
    }

    @Test
    fun `TC-REP-001-04 paging, CSV and parameters`() {
        val c = company()
        val formula = c.supplier(name = "=Proveedor fórmula, S.A.")
        c.record(listOf(c.expense(11_200)), day(1), supplier = formula)
        repeat(119) { c.record(listOf(c.expense(11_200)), day(1 + it % 17)) }
        val pages =
            (1..3).map { page -> c.reader.book(*november, "size" to "50", "page" to page.toString()) }
        assertEquals(listOf(50, 50, 20), pages.map { it.rows().size })
        assertEquals(setOf(120L), pages.map { it.summary("documentCount") }.toSet())
        assertEquals(setOf(1_344_000L), pages.map { it.summary("total") }.toSet())
        assertEquals(listOf(true, true, false), pages.map { it.read<Boolean>("$.page.hasNext") })
        assertEquals(120, pages.flatMap { it.rows().map { r -> r["invoiceId"] } }.toSet().size, "no row twice across the pages")
        assertTrue(auditEvents(c.tenant, "report.export").isEmpty(), "JSON writes no audit event")

        val csv =
            c.reader
                .getWith(book, mapOf("Accept" to "text/csv"), *november)
                .andExpect(status().isOk)
                .andReturn()
                .response
        assertTrue(csv.getHeader("Content-Disposition")!!.contains("libro-de-compras-2026-11.csv"))
        val bytes = csv.contentAsByteArray
        assertEquals(BOM.toList(), bytes.take(3))
        val lines = String(bytes, 3, bytes.size - 3, Charsets.UTF_8).trim().split("\r\n")
        assertEquals(1 + 1 + 120 + 1, lines.size, "PRELIMINAR, the header, the rows and the summary")
        assertEquals("\"PRELIMINAR\"", lines[0])
        assertTrue(lines[1].startsWith("\"Fecha\",\"Tipo Doc.\",\"Tipo inferido\""), lines[1])
        assertTrue(lines.any { it.contains("\"'=Proveedor fórmula, S.A.\"") }, "a formula is prefixed")
        assertTrue(lines[2].endsWith(",112.00"), lines[2])
        assertTrue(lines.last().startsWith("\"Totales\"") && lines.last().contains("120 documentos"), lines.last())
        assertTrue(lines.last().endsWith(",13440.00"), lines.last())
        val export = auditEvents(c.tenant, "report.export").single().after!!
        assertTrue(export.contains("purchase-book") && export.contains("\"month\": 11"), export)

        listOf(
            arrayOf("year" to "2026") to "month",
            arrayOf("year" to "2026", "month" to "13") to "month",
            arrayOf("year" to "2025", "month" to "12") to "year",
            arrayOf("year" to "2026", "month" to "12") to "month",
            arrayOf(*november, "sort" to "total") to "sort",
        ).forEach { (query, param) ->
            c.reader.get(book, *query).expectError(400, "QUERY_PARAM_INVALID").also {
                assertEquals(param, it.read<String>("$.params.param"))
            }
        }
        c.reader.get(book, *november, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-REP-001-06 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val theirs = a.record(listOf(a.expense(11_200)), day(2))
        val mine = b.record(listOf(b.expense(22_400)), day(2))
        val answer = b.reader.book(*november)
        assertEquals(listOf(mine), answer.rows().map { it["invoiceId"] })
        assertEquals(22_400L, answer.summary("total"))
        assertFalse(
            answer
                .andReturn()
                .response.contentAsString
                .contains(theirs),
        )
        b.purchaser.get(book, *november).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals("report.read", it.read<String>("$.params.permission"))
        }
        b.purchaser.getWith(book, mapOf("Accept" to "text/csv"), *november).andExpect(status().isForbidden)
        assertTrue(auditEvents(b.tenant, "report.export").isEmpty())
    }

    @Test
    fun `TC-REP-001-09 the book keeps the NIT and name the invoice copied`() {
        val c = company()
        val suppliers = signedIn(c.tenant, "supplier.read")
        val before = suppliers.get("/api/v1/suppliers/${c.supplier}").andExpect(status().isOk)
        val nit = before.read<String>("$.nit")
        val name = before.read<String>("$.legalName")
        val id = c.record(listOf(c.expense(11_200)), day(3))

        // UC-SUP-004, then its validation and approval, each by another person.
        val editor = signedIn(c.tenant, "supplier.read", "supplier.update")
        val reviewer = signedIn(c.tenant, "supplier.read", "supplier.review")
        val approver = signedIn(c.tenant, "supplier.read", "supplier.approve")
        val changed =
            editor
                .patch(
                    "/api/v1/suppliers/${c.supplier}",
                    """{"legalName":"Otra Razón, S.A.","nit":"${nit}7","fiscalVerified":true}""",
                    "\"${before.read<Number>("$.version")}\"",
                ).andExpect(status().isOk)
        val validated =
            reviewer
                .post("/api/v1/suppliers/${c.supplier}/validate", "", mapOf("If-Match" to "\"${changed.read<Number>("$.version")}\""))
                .andExpect(status().isOk)
        approver
            .post("/api/v1/suppliers/${c.supplier}/approve", "", mapOf("If-Match" to "\"${validated.read<Number>("$.version")}\""))
            .andExpect(status().isOk)
        assertEquals("${nit}7", suppliers.get("/api/v1/suppliers/${c.supplier}").read<String>("$.nit"))

        val row =
            c.reader
                .book(*november)
                .rows()
                .single { it["invoiceId"] == id }
        assertEquals(nit, row["supplierNit"], "the NIT the invoice copied at recording")
        assertEquals(name, row["supplierName"])
        assertTrue("supplierId" !in row, "no supplier id in the row (the fix round of slice 11a-1, security L3)")
    }

    @Test
    fun `TC-REP-001-11 the inferred mark is shown in the book and its CSV`() {
        val c = company()
        val id = c.record(listOf(c.expense(11_200)), day(4))
        val plain = c.record(listOf(c.expense(22_400)), day(5))
        // An invoice as the migration leaves one it typed without its DTE: its two triggers lifted for that one statement, as there.
        c.owner(
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg",
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_check_tg",
            "UPDATE supplier_invoice SET dte_type_inferred = true WHERE id = '$id'",
            "ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_check_tg",
            "ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_guard_tg",
        )
        val rows = c.reader.book(*november).rows()
        assertEquals(true, rows.single { it["invoiceId"] == id }["dteTypeInferred"])
        assertEquals(false, rows.single { it["invoiceId"] == plain }["dteTypeInferred"])
        val bytes =
            c.reader
                .getWith(book, mapOf("Accept" to "text/csv"), *november)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsByteArray
        val lines = String(bytes, 3, bytes.size - 3, Charsets.UTF_8).trim().split("\r\n")
        val number = c.stored(id)["number"] as String
        assertTrue(lines.single { it.contains(number) }.startsWith("\"2026-11-04\",\"FACT\",\"Sí\""))
        assertTrue(lines.single { it.contains(c.stored(plain)["number"] as String) }.startsWith("\"2026-11-05\",\"FACT\",\"No\""))
    }

    @Test
    fun `TC-REP-001-15 a closed month's book never changes, a late invoice and a void after the close`() {
        val c = company()
        val kept = c.record(listOf(c.expense(11_200)), LocalDate.of(2026, 10, 20))
        val voidedLater = c.record(listOf(c.goods(22_400)), LocalDate.of(2026, 10, 21))
        val voidedWithin = c.record(listOf(c.expense(5_600)), LocalDate.of(2026, 10, 22)).also { c.void(it) }
        val before = c.reader.book(*october)
        assertEquals(listOf(kept, voidedLater), before.rows().map { it["invoiceId"] }, "a void within the month leaves it out")
        val declared = before.andReturn().response.contentAsString
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2026 AND month = 10",
        )

        // After the close: an invoice dated in October posts on 17/11 (BR-JRN-018), and an October invoice is voided (BR-JRN-019).
        val late = c.record(listOf(c.expense(33_600)), LocalDate.of(2026, 10, 25))
        c.void(voidedLater)

        assertEquals(
            declared,
            c.reader
                .book(*october)
                .andReturn()
                .response.contentAsString,
            "October's book as declared",
        )
        val answer = c.reader.book(*november)
        val rows = answer.rows()
        assertEquals(listOf(voidedLater, late), rows.map { it["invoiceId"] }, "both booked on 17/11, by their own dates")
        assertEquals(listOf("2026-10-21", "2026-11-17", true), listOf(rows[0]["invoiceDate"], rows[0]["bookedOn"], rows[0]["reversal"]))
        assertEquals(-22_400L, rows[0].long("total"))
        assertEquals(-c.bases(voidedLater).getValue("INVENTARIO"), rows[0].long("goodsBase"))
        assertEquals(-(c.stored(voidedLater)["vat_total"] as Long), rows[0].long("vat"))
        assertEquals(listOf("2026-10-25", "2026-11-17", false), listOf(rows[1]["invoiceDate"], rows[1]["bookedOn"], rows[1]["reversal"]))
        assertEquals(33_600L, rows[1].long("total"))
        rows.forEach { assertEquals(it.long("total"), amounts.sumOf { field -> it.long(field) }, "the columns add up to the total") }
        assertEquals(1L, answer.summary("documentCount"))
        assertEquals(1L, answer.summary("reversalCount"))
        (amounts + "total").forEach { field -> assertEquals(rows.sumOf { it.long(field) }, answer.summary(field), field) }
        assertFalse(rows.any { it["invoiceId"] == voidedWithin })
        assertEquals(0L, c.reader.book(*october).summary("reversalCount"))

        // November closed, then October reopened and closed again (BR-PER-009): neither closed book changes.
        val declaredNovember = answer.andReturn().response.contentAsString
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2026 AND month = 11",
        )
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
                "WHERE year = 2026 AND month = 10",
        )
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2026 AND month = 10",
        )
        assertEquals(
            declaredNovember,
            c.reader
                .book(*november)
                .andReturn()
                .response.contentAsString,
        )
        assertEquals(
            declared,
            c.reader
                .book(*october)
                .andReturn()
                .response.contentAsString,
        )
    }

    /** Slice 14b stage 2 (BR-PAY-041, BR-REP-004 as revised, provisional): a non-FEL document is not a row of the book nor its CSV. */
    @Test
    fun `TC-REP-001-17 a non-FEL document is left out of the book`() {
        val c = company()
        val nofel = c.record(listOf(c.expense(35_000)), day(8), vatCredit = false, dteType = "NOFEL", supportFileId = c.support())
        val plain = c.record(listOf(c.expense(11_200)), day(8))
        val answer = c.reader.book(*november)
        val rows = answer.rows()
        assertTrue(rows.none { it["invoiceId"] == nofel }, "no row for the non-FEL document")
        assertTrue(rows.any { it["invoiceId"] == plain })
        assertEquals(rows.sumOf { it.long("total") }, answer.summary("total"), "the summary adds the rows alone")
        val csv =
            c.reader
                .getWith(book, mapOf("Accept" to "text/csv"), *november)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertTrue(!csv.contains(c.stored(nofel)["number"] as String), "nor a line of the CSV")
        assertTrue(csv.contains(c.stored(plain)["number"] as String))
    }

    /** Slice 17-rest stage 5 (BR-TAX-024, BR-TAX-030, provisional on a-66): the IDP in a column of its own, out of the others. */
    @Test
    fun `TC-REP-001-16 the IDP of a fuel purchase in its own column, in the summary, the CSV and a reversal row`() {
        val c = company()
        val credit = c.record(listOf(c.expense(40_300)), day(6), idp = 4_700)
        val noCredit = c.record(listOf(c.expense(10_000)), day(6), vatCredit = false, idp = 1_000)
        val small = c.record(listOf(c.expense(5_000)), day(7), vatCredit = false, dteType = "FPEQ", idp = 500)
        val plain = c.record(listOf(c.expense(11_200)), day(7))
        // Booked in October, voided in November after October closed: its reversal row negates its IDP too.
        val october = c.record(listOf(c.expense(22_400)), LocalDate.of(2026, 10, 20), idp = 2_000)
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2026 AND month = 10",
        )
        c.void(october)
        val answer = c.reader.book(*november)
        val rows = answer.rows()

        fun row(id: String) = rows.single { it["invoiceId"] == id && it["reversal"] == false }
        assertEquals(4_700L, row(credit).long("idp"))
        assertEquals(45_000L, row(credit).long("total"))
        assertEquals(c.stored(credit)["vat_total"], row(credit).long("vat"))
        assertEquals(
            listOf(0L, 0L, 0L, 0L, 10_000L, 0L, 1_000L),
            amounts.map { row(noCredit).long(it) },
            "no credit: the total less the IDP",
        )
        assertEquals(listOf(0L, 0L, 0L, 0L, 0L, 5_000L, 500L), amounts.map { row(small).long(it) }, "an FPEQ: the total less the IDP")
        assertEquals(0L, row(plain).long("idp"))
        val reversal = rows.single { it["reversal"] == true }
        assertEquals(october, reversal["invoiceId"])
        assertEquals(-2_000L, reversal.long("idp"))
        assertEquals(-24_400L, reversal.long("total"))
        rows.forEach { assertEquals(it.long("total"), amounts.sumOf { field -> it.long(field) }, "the columns add up to the total") }
        (amounts + "total").forEach { field -> assertEquals(rows.sumOf { it.long(field) }, answer.summary(field), field) }
        assertEquals(4_700L + 1_000L + 500L - 2_000L, answer.summary("idp"))

        val bytes =
            c.reader
                .getWith(book, mapOf("Accept" to "text/csv"), *november)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsByteArray
        val lines = String(bytes, 3, bytes.size - 3, Charsets.UTF_8).trim().split("\r\n")
        assertTrue(lines[1].endsWith("\"IVA\",\"IDP\",\"Total\""), lines[1])
        assertTrue(lines.single { it.contains(c.stored(credit)["number"] as String) }.endsWith(",47.00,450.00"))
        assertTrue(lines.last().endsWith(",42.00,${"%.2f".format(java.util.Locale.ROOT, answer.summary("total") / 100.0)}"), lines.last())
    }
}
