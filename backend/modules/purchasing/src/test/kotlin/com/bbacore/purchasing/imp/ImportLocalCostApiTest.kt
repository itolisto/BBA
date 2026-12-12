package com.bbacore.purchasing.imp

import com.bbacore.purchasing.pay.Codes
import com.bbacore.purchasing.pay.INVOICES
import com.bbacore.purchasing.pay.PayCompany
import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

/**
 * Slice 16f-b: a local supplier's cost documents in quetzales on an import file (UC-PAY-003 revision 16f-b, BR-PUR-025; migration
 * `pur_import_local_cost`): counted in the file's control, spread over its lines at the close with the dollar documents' costs,
 * and the database's clauses behind it, each broken as the owner.
 */
class ImportLocalCostApiTest : AbstractApiTest() {
    private val files = "/api/v1/import-files"
    private val http = HttpClient.newHttpClient()
    private val pdfType = "application/pdf"
    private val pdf = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII) + ByteArray(200) { it.toByte() }

    private class Desk(
        val c: PayCompany,
        val exporter: UUID,
        val buyer: TestClient,
        val reader: TestClient,
        val poster: TestClient,
    )

    private fun desk(): Desk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val c = PayCompany(clock, signer)
        c.role("SUPPLIERS_FOREIGN", Codes.OTHER_PAYABLES)
        c.role("ADVANCES", Codes.OTHER_VAT)
        c.role("DUCA_PAYABLE", Codes.SUPPLIERS_SIBLING)
        c.role("COST_OF_SALES", "511010101")
        return Desk(
            c,
            c.supplier(origin = "EXTERIOR"),
            signedIn(c.tenant, "import_file.read", "import_file.create"),
            signedIn(c.tenant, "import_file.read", "supplier_invoice.read"),
            signedIn(c.tenant, "import_file.read", "supplier_invoice.post"),
        )
    }

    private fun Desk.support(): String {
        val declared = """{"file":{"contentType":"$pdfType","size":${pdf.size}}}"""
        val asked = c.accountant.post("/api/v1/suppliers/$exporter/invoice-supports/uploads", declared).andExpect(status().isCreated)
        val sent =
            http
                .send(
                    HttpRequest
                        .newBuilder(URI.create(asked.read("$.file.url")))
                        .header("Content-Type", pdfType)
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(pdf))
                        .build(),
                    HttpResponse.BodyHandlers.discarding(),
                ).statusCode()
        assertEquals(200, sent)
        return c.accountant
            .put("/api/v1/invoice-supports/${asked.read<String>("$.uploadId")}/confirm", "")
            .andExpect(status().isOk)
            .read("$.id")
    }

    private fun Desk.ready(): String {
        c.owner(
            "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source) " +
                "VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'USD', '${c.today()}', 7.65, 'BANGUAT')",
        )
        val file =
            buyer
                .post(
                    files,
                    """{"supplierId":"$exporter","branchId":"${c.b1}","fileDate":"${c.today()}","shipmentRef":"BL-1",""" +
                        """"lines":[{"productId":"${c.p1}","quantity":10000,"amountUsd":100000}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        poster
            .post(
                "$files/$file/ducas",
                """{"ducaNumber":"DUCA-${System.nanoTime()}","ducaDate":"${c.today()}","dai":50000,"iva":120000}""",
                key(),
            ).andExpect(status().isCreated)
        return file
    }

    /** The reviewer confirms the NOFEL document's support (control check 3). */
    private fun Desk.review(invoice: String) =
        signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.post")
            .post("/api/v1/supplier-invoices/$invoice/support/review", "", ifMatch(c.version(invoice)))
            .andExpect(status().isOk)

    private fun Desk.version(file: String): Long = reader.get("$files/$file").read<Number>("$.version").toLong()

    /** The exporter's merchandise document in dollars: 10 units at USD 100.00, 765000 in quetzales. */
    private fun Desk.merchandise(file: String): ResultActions {
        val line =
            """{"kind":"IMPORTACION","rubro":"MERCADERIA","productId":"${c.p1}","description":"Mercadería","quantity":10000,"unitPrice":10000}"""
        return c.accountant.post(
            INVOICES,
            """{"supplierId":"$exporter","dteType":"NOFEL","dteSeries":"A1","dteNumber":"${System.nanoTime()}",""" +
                """"invoiceDate":"${c.today()}","branchId":"${c.b1}","vatCredit":false,"currency":"USD","importFileId":"$file",""" +
                """"supportFileId":"${support()}","lines":[$line]}""",
            key(),
        )
    }

    /** A local supplier's customs-agent document in quetzales: Q1,120.00 with IVA, so base 100000 and IVA 12000. */
    private fun Desk.agent(
        file: String?,
        rubro: String = "AGENTE_ADUANERO",
        extra: String = "",
        withProduct: Boolean = false,
    ): ResultActions {
        val line =
            """{"kind":"IMPORTACION","rubro":"$rubro",""" + (if (withProduct) """"productId":"${c.p1}",""" else "") +
                """"description":"Agente aduanero","quantity":1000,"unitPrice":112000}"""
        val header =
            (file?.let { """"importFileId":"$it"""" } ?: "") + (if (extra.isEmpty()) "" else (if (file != null) "," else "") + extra)
        return c.record(c.body(listOf(line), extra = header))
    }

    private fun entryLines(
        c: PayCompany,
        invoice: String,
    ): List<Triple<Any?, Long, Long>> =
        c
            .entryLines(
                c.entryOf(invoice)["id"],
            ).map { Triple(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) }

    @Test
    fun `TC-PAY-003-104 a local supplier's quetzal cost on a file is counted, spread at the close and nets the cost account`() {
        val d = desk()
        val c = d.c
        val file = d.ready()
        d.review(d.merchandise(file).andExpect(status().isCreated).read<String>("$.id"))
        val agent = d.agent(file).andExpect(status().isCreated)
        val agentId = agent.read<String>("$.id")
        // Dr the import cost account the base, Dr the IVA credit, Cr the supplier's payables the whole.
        assertEquals(
            listOf(Triple(Codes.OTHER_VAT, 100_000L, 0L), Triple(Codes.VAT_CREDIT, 12_000L, 0L), Triple(Codes.SUPPLIERS, 0L, 112_000L)),
            entryLines(c, agentId),
        )
        // The page: the rubro bills the base, the control's costs are base plus the DAI (a quetzal document is dollar-less).
        val page = d.reader.get("$files/$file")
        assertEquals(listOf(100_000L), page.read<List<Number>>("$.rubros[?(@.rubro == 'AGENTE_ADUANERO')].amountGtq").map { it.toLong() })
        assertEquals(150_000L, page.read<Number>("$.control.costsGtq").toLong())

        val tick = """{"rubrosReviewed":["FLETE_INTERNACIONAL","SEGURO","TRANSPORTE_LOCAL","IMPUESTOS_NO_RECUPERABLES","OTROS_COSTOS"]}"""
        d.buyer.patch("$files/$file", tick, "\"${d.version(file)}\"").andExpect(status().isOk)
        signedIn(c.tenant, "import_file.read", "import_file.close")
            .post("$files/$file/close", "", ifMatch(d.version(file)))
            .andExpect(status().isOk)
        signedIn(c.tenant, "import_file.read", "import_file.approve")
            .post("$files/$file/close/approve", "", ifMatch(d.version(file)))
            .andExpect(status().isOk)
        // The file's one line carries the merchandise and every cost: 765000 + 100000 + 50000 of DAI.
        assertEquals(
            915_000L,
            c
                .query(
                    "SELECT landed_total AS n FROM import_file_line WHERE file_id = ?::uuid",
                    file,
                ).single()["n"]
                .let { (it as Number).toLong() },
        )
        val account = c.query("SELECT close_account_id AS id FROM import_file WHERE id = ?::uuid", file).single()["id"]
        val net =
            c
                .query(
                    "SELECT coalesce(sum(l.debit - l.credit), 0) AS n FROM journal_entry_line l JOIN journal_entry e " +
                        "ON e.tenant_id = l.tenant_id AND e.id = l.entry_id WHERE l.account_id = ?::uuid AND e.status = 'POSTED'",
                    account.toString(),
                ).single()["n"] as Number
        assertEquals(0L, net.toLong())
        assertTrue(c.drift().isEmpty(), c.drift().toString())
        // A closed file takes no quetzal document: a local supplier's cost after the close is not built.
        d.agent(file).expectError(409, "PUR_IMPORT_STATUS_INVALID")
    }

    @Test
    fun `TC-PAY-003-105 a quetzal document of a file is a local supplier's cost only`() {
        val d = desk()
        val c = d.c
        val file = d.ready()
        // No file: an import line has no place in an ordinary quetzal invoice.
        d.agent(null).expectError(400, "VALIDATION_FAILED")
        // Merchandise in quetzales is refused: the allocation's base is dollars exact.
        d.agent(file, rubro = "MERCADERIA", withProduct = true).expectError(400, "VALIDATION_FAILED")
        // A quetzal document applies no advance, even one named by a file (BR-PAY-032).
        d.agent(file, extra = """"advanceId":"${UUID.randomUUID()}"""").expectError(422, "PAY_ADVANCE_NOT_ALLOWED")
        // The file's own supplier bills in dollars: its quetzal document is the E21 of any document of a supplier from abroad.
        c
            .record(
                c.body(
                    listOf("""{"kind":"IMPORTACION","rubro":"SEGURO","description":"S","quantity":1000,"unitPrice":10000}"""),
                    supplier = d.exporter,
                    extra = """"importFileId":"$file"""",
                ),
            ).expectError(422, "PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE")
        assertEquals(0L, c.query("SELECT count(*) AS n FROM supplier_invoice WHERE import_file_id = ?::uuid", file).single()["n"] as Long)
        // A credit note cites an inventory or an expense line only: an import cost line is never lowered behind the close's back.
        c.role("SUPPLIER_DEBIT_BALANCES", "112040110")
        val cost = d.agent(file).andExpect(status().isCreated).read<String>("$.id")
        c.accountant
            .post(
                "/api/v1/supplier-credit-notes",
                """{"invoiceId":"$cost","dteSeries":"NC","dteNumber":"${System.nanoTime()}",""" +
                    """"noteDate":"${c.today()}","reason":"Descuento",""" +
                    """"lines":[{"kind":"IMPORTE","invoiceLineNo":1,"amount":1000,"description":"Descuento"}]}""",
                key(),
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("lines[0].invoiceLineNo"))
    }

    @Test
    fun `TC-PAY-003-106 the database keeps a quetzal document of a file a local supplier's cost`() {
        val d = desk()
        val c = d.c
        val t = c.tenant
        val file = d.ready()
        val id = d.agent(file).andExpect(status().isCreated).read<String>("$.id")

        // AFTER UPDATE twin of the insert's deferred trigger, so the owner can make the function look at a changed row.
        fun broken(
            fragment: String,
            vararg sql: String,
        ) {
            val message =
                c.ownerError(
                    "ALTER TABLE supplier_invoice DISABLE TRIGGER USER",
                    "ALTER TABLE supplier_invoice_line DISABLE TRIGGER USER",
                    "ALTER TABLE import_file DISABLE TRIGGER USER",
                    "CREATE CONSTRAINT TRIGGER supplier_invoice_import_probe AFTER UPDATE ON supplier_invoice " +
                        "DEFERRABLE INITIALLY DEFERRED " +
                        "FOR EACH ROW WHEN (NEW.import_file_id IS NOT NULL) EXECUTE FUNCTION supplier_invoice_import_agrees()",
                    *sql,
                    "SET CONSTRAINTS ALL IMMEDIATE",
                )
            assertTrue(message?.contains(fragment) == true, "expected '$fragment' for: ${sql.toList()}, got: $message")
        }
        // supplier_invoice_import_file_ck: a late cost stays in US dollars.
        broken("supplier_invoice_import_file_ck", "UPDATE supplier_invoice SET late_cost = true WHERE id = '$id'")
        // A quetzal document of a file applies no advance: the third conjunct of supplier_invoice_foreign_ck (or the advance check first).
        val advance =
            signedIn(t, "advance.read", "advance.create")
                .post(
                    "/api/v1/advances",
                    """{"kind":"IMPORTACION","supplierId":"${d.exporter}","branchId":"${c.b1}",""" +
                        """"advanceDate":"${c.today()}","amount":500000,""" +
                        """"purpose":"Anticipo de importación"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        broken("supplier_invoice_foreign_ck", "UPDATE supplier_invoice SET advance_id = '$advance', advance_applied = 1 WHERE id = '$id'")
        // supplier_invoice_import_agrees: the file is another supplier's, open and the document no late cost.
        broken(
            "or open for a local supplier's cost in quetzales",
            "UPDATE supplier_invoice SET supplier_id = '${d.exporter}' WHERE id = '$id'",
        )
        // ... and bills import costs only.
        broken(
            "bills import costs only",
            "UPDATE supplier_invoice_line SET rubro = 'MERCADERIA', product_id = '${c.p1}' WHERE invoice_id = '$id'",
            "UPDATE supplier_invoice SET version = version WHERE id = '$id'",
        )
        // import_file_close_agrees: the costs the close spreads are the lines' base.
        d.buyer
            .patch(
                "$files/$file",
                """{"rubrosReviewed":["FLETE_INTERNACIONAL","SEGURO","TRANSPORTE_LOCAL","IMPUESTOS_NO_RECUPERABLES","OTROS_COSTOS"]}""",
                "\"${d.version(file)}\"",
            ).andExpect(status().isOk)
        d.review(d.merchandise(file).andExpect(status().isCreated).read<String>("$.id"))
        signedIn(
            t,
            "import_file.read",
            "import_file.close",
        ).post("$files/$file/close", "", ifMatch(d.version(file))).andExpect(status().isOk)
        signedIn(
            t,
            "import_file.read",
            "import_file.approve",
        ).post("$files/$file/close/approve", "", ifMatch(d.version(file))).andExpect(status().isOk)
        val message =
            c.ownerError(
                "ALTER TABLE supplier_invoice_line DISABLE TRIGGER USER",
                "UPDATE supplier_invoice_line SET base = base + 1, vat = vat - 1 WHERE invoice_id = '$id'",
                "SELECT import_file_close_agrees('$t', '$file')",
            )
        assertTrue(message?.contains("the costs, the DAI included, are all spread over the lines") == true, "got: $message")
        assertTrue(c.drift().isEmpty())
    }
}
