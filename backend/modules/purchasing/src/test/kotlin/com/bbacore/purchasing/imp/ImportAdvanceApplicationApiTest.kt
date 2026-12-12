package com.bbacore.purchasing.imp

import com.bbacore.purchasing.pay.Codes
import com.bbacore.purchasing.pay.INVOICES
import com.bbacore.purchasing.pay.PayCompany
import com.bbacore.purchasing.pay.PaymentDesk
import com.bbacore.purchasing.pay.reference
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
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 16f-a: an import advance applied on an import file's foreign invoice (UC-PAY-003 as revised, UC-PUR-021 as revised;
 * BR-PAY-032, BR-PUR-021; migration `pay_import_advance_application`), and the database's clauses behind it, each broken as the owner.
 */
class ImportAdvanceApplicationApiTest : AbstractApiTest() {
    private val files = "/api/v1/import-files"
    private val advancesUrl = "/api/v1/advances"
    private val http = HttpClient.newHttpClient()
    private val pdfType = "application/pdf"
    private val pdf = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII) + ByteArray(200) { it.toByte() }

    private class Desk(
        val c: PayCompany,
        val exporter: UUID,
        val buyer: TestClient,
        val reader: TestClient,
        val poster: TestClient,
        val payments: PaymentDesk,
    )

    private fun desk(): Desk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val c = PayCompany(clock, signer)
        c.role("SUPPLIERS_FOREIGN", Codes.OTHER_PAYABLES)
        c.role("ADVANCES", Codes.OTHER_VAT)
        c.role("DUCA_PAYABLE", Codes.SUPPLIERS_SIBLING)
        c.role("COST_OF_SALES", "511010101")
        val exporter = c.supplier(origin = "EXTERIOR")
        return Desk(
            c,
            exporter,
            signedIn(c.tenant, "import_file.read", "import_file.create"),
            signedIn(c.tenant, "import_file.read", "supplier_invoice.read", "advance.read"),
            signedIn(c.tenant, "import_file.read", "supplier_invoice.post"),
            PaymentDesk(c, signer),
        )
    }

    private fun Desk.support(supplier: UUID): String {
        val declared = """{"file":{"contentType":"$pdfType","size":${pdf.size}}}"""
        val asked = c.accountant.post("/api/v1/suppliers/$supplier/invoice-supports/uploads", declared).andExpect(status().isCreated)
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

    private fun Desk.rate(date: LocalDate = c.today()) =
        c.owner(
            "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source) " +
                "VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'USD', '$date', 7.65, 'BANGUAT')",
        )

    private fun Desk.open(): String =
        buyer
            .post(
                files,
                """{"supplierId":"$exporter","branchId":"${c.b1}","fileDate":"${c.today()}","shipmentRef":"BL-1",""" +
                    """"lines":[{"productId":"${c.p1}","quantity":10000,"amountUsd":100000}]}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    private fun Desk.version(id: String): Long = reader.get("$files/$id").read<Number>("$.version").toLong()

    private fun Desk.duca(file: String) =
        poster
            .post(
                "$files/$file/ducas",
                """{"ducaNumber":"DUCA-${System.nanoTime()}","ducaDate":"${c.today()}","dai":50000,"iva":120000}""",
                key(),
            ).andExpect(status().isCreated)

    /** An import advance of [amount] for the exporter, recorded and paid. */
    private fun Desk.paidAdvance(
        amount: Long = 500_000,
        kind: String = "IMPORTACION",
    ): String {
        val id =
            signedIn(c.tenant, "advance.read", "advance.create")
                .post(
                    advancesUrl,
                    """{"kind":"$kind","supplierId":"$exporter","branchId":"${c.b1}","advanceDate":"${c.today()}","amount":$amount,""" +
                        """"purpose":"Anticipo de importación"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        payments.posted(
            """{"supplierId":"$exporter","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                """"paymentDate":"${c.today()}","lines":[{"kind":"ANTICIPO","advanceId":"$id","amount":$amount}]}""",
        )
        return id
    }

    private fun Desk.attach(
        file: String,
        advance: String,
    ) = buyer.post("$files/$file/advances", """{"advanceId":"$advance"}""", key()).andExpect(status().isOk)

    private fun Desk.balance(advance: String): Long = reader.get("$advancesUrl/$advance").read<Number>("$.balance").toLong()

    private fun Desk.invoice(
        file: String?,
        rubro: String,
        advance: String? = null,
        quantity: Long = 10_000,
    ): ResultActions {
        val line =
            if (rubro == "MERCADERIA") {
                """{"kind":"IMPORTACION","rubro":"MERCADERIA","productId":"${c.p1}","description":"Mercadería",""" +
                    """"quantity":$quantity,"unitPrice":10000}"""
            } else {
                """{"kind":"IMPORTACION","rubro":"$rubro","description":"Costo","quantity":1000,"unitPrice":2500}"""
            }
        val body =
            """{"supplierId":"$exporter","dteType":"NOFEL","dteSeries":"A1","dteNumber":"${System.nanoTime()}",""" +
                """"invoiceDate":"${c.today()}","branchId":"${c.b1}","vatCredit":false,"currency":"USD",""" +
                (advance?.let { """"advanceId":"$it",""" } ?: "") + (file?.let { """"importFileId":"$it",""" } ?: "") +
                """"supportFileId":"${support(exporter)}","lines":[$line]}"""
        return c.accountant.post(INVOICES, body, key())
    }

    private fun Desk.review(id: String) =
        signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.post")
            .post("/api/v1/supplier-invoices/$id/support/review", "", ifMatch(c.version(id)))
            .andExpect(status().isOk)

    private fun Desk.ready(): String {
        rate()
        val file = open()
        duca(file)
        return file
    }

    private fun ResultActions.refusedAs(reason: String): ResultActions =
        expectError(422, "PAY_ADVANCE_NOT_ALLOWED").andExpect(jsonPath("$.params.reason").value(reason))

    private fun lines(
        c: PayCompany,
        invoice: String,
    ): List<Triple<Any?, Long, Long>> =
        c
            .entryLines(
                c.entryOf(invoice)["id"],
            ).map { Triple(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) }

    @Test
    fun `TC-PAY-003-100 an import advance is applied by the invoices of its file and the file closes with the account netting to zero`() {
        val d = desk()
        val c = d.c
        val file = d.ready()
        val advance = d.paidAdvance(500_000)
        d.attach(file, advance)

        // Freight: 25.00 USD at 7.65 is 19125; the advance pays it whole, the entry nets its own account and owes nothing.
        val freight = d.invoice(file, "FLETE_INTERNACIONAL", advance).andExpect(status().isCreated)
        assertEquals(19_125L, freight.read<Number>("$.advance.applied").toLong())
        assertEquals(0L, freight.read<Number>("$.payable").toLong())
        val freightId = freight.read<String>("$.id")
        assertEquals(listOf(Triple(Codes.OTHER_VAT, 19_125L, 0L), Triple(Codes.OTHER_VAT, 0L, 19_125L)), lines(c, freightId))
        assertEquals(480_875L, d.balance(advance))
        d.review(freightId)

        // Merchandise: 765000, the advance holds 480875, the rest is payable to the exporter, its first credit.
        val goods = d.invoice(file, "MERCADERIA", advance).andExpect(status().isCreated)
        assertEquals(480_875L, goods.read<Number>("$.advance.applied").toLong())
        assertEquals(284_125L, goods.read<Number>("$.payable").toLong())
        val goodsId = goods.read<String>("$.id")
        assertEquals(
            listOf(
                Triple(Codes.OTHER_VAT, 765_000L, 0L),
                Triple(Codes.OTHER_PAYABLES, 0L, 284_125L),
                Triple(Codes.OTHER_VAT, 0L, 480_875L),
            ),
            lines(c, goodsId),
        )
        assertEquals(0L, d.balance(advance))
        d.review(goodsId)
        assertTrue(c.drift().isEmpty(), c.drift().toString())

        // The page: the application beside the advance and the documents; the control counts it and passes without a detach.
        val page = d.reader.get("$files/$file")
        assertEquals(500_000L, page.read<Number>("$.advances[0].applied").toLong())
        assertEquals(500_000L, page.read<Number>("$.control.advancesApplied").toLong())
        assertEquals(setOf(19_125L, 480_875L), page.read<List<Number>>("$.documents[*].advanceApplied").map { it.toLong() }.toSet())
        assertEquals(listOf(true), page.read<List<Boolean>>("$.control.checks[?(@.code == 'ADVANCES_OPEN')].passed"))

        // The close: requested, approved by another person; the import cost account nets to zero (advance 500000 paid in, the
        // invoices' bases and the DAI in, the applications and the close out).
        val tick =
            """{"rubrosReviewed":["SEGURO","AGENTE_ADUANERO","TRANSPORTE_LOCAL","IMPUESTOS_NO_RECUPERABLES","OTROS_COSTOS"]}"""
        d.buyer.patch("$files/$file", tick, "\"${d.version(file)}\"").andExpect(status().isOk)
        val requester = signedIn(c.tenant, "import_file.read", "import_file.close")
        val approver = signedIn(c.tenant, "import_file.read", "import_file.approve")
        requester.post("$files/$file/close", "", ifMatch(d.version(file))).andExpect(status().isOk)
        approver.post("$files/$file/close/approve", "", ifMatch(d.version(file))).andExpect(status().isOk)
        val account = c.query("SELECT close_account_id AS id FROM import_file WHERE id = ?::uuid", file).single()["id"]
        val net =
            c
                .query(
                    "SELECT coalesce(sum(l.debit - l.credit), 0) AS n FROM journal_entry_line l JOIN journal_entry e " +
                        "ON e.tenant_id = l.tenant_id AND e.id = l.entry_id WHERE l.account_id = ?::uuid AND e.status = 'POSTED'",
                    account.toString(),
                ).single()["n"] as Number
        assertEquals(0L, net.toLong())
        assertTrue(c.drift().isEmpty())
        // A cost after the close (BR-PUR-024) applies no advance: the file is no longer open.
        d.invoice(file, "SEGURO", advance).refusedAs("IMPORT")
    }

    @Test
    fun `TC-PAY-003-101 an advance not attached, not an import's or on a closed file is not applied`() {
        val d = desk()
        val c = d.c
        val file = d.ready()
        val advance = d.paidAdvance()
        // Not attached to the file.
        d.invoice(file, "FLETE_INTERNACIONAL", advance).refusedAs("IMPORT")
        // A supplier's advance (PROVEEDOR) never goes on a file's document.
        val supplierAdvance = d.paidAdvance(kind = "PROVEEDOR")
        d.invoice(file, "FLETE_INTERNACIONAL", supplierAdvance).refusedAs("IMPORT")
        // An import advance never goes on an invoice that belongs to no file.
        d.attach(file, advance)
        c.record(c.body(listOf(c.expense(10_000)), extra = """"advanceId":"$advance"""")).refusedAs("KIND")
        // Detached, it is not applied either.
        d.buyer
            .post("$files/$file/advances/$advance/detach", """{"reason":"Sobrante"}""", ifMatch(d.version(file)))
            .andExpect(status().isOk)
        d.invoice(file, "FLETE_INTERNACIONAL", advance).refusedAs("IMPORT")
        assertEquals(500_000L, d.balance(advance))
    }

    @Test
    fun `TC-PAY-003-102 a role pointed elsewhere since the advance was paid refuses the application with a code`() {
        val d = desk()
        val c = d.c
        val file = d.ready()
        val advance = d.paidAdvance()
        d.attach(file, advance)
        c.role("ADVANCES", Codes.OTHER_EXPENSE)
        d.invoice(file, "FLETE_INTERNACIONAL", advance).refusedAs("ACCOUNT")
        assertEquals(500_000L, d.balance(advance))
    }

    @Test
    fun `TC-PAY-004-92 the void of an invoice that applied an advance gives it back, though the leftover was detached`() {
        val d = desk()
        val c = d.c
        val file = d.ready()
        val advance = d.paidAdvance(500_000)
        d.attach(file, advance)
        val freight = d.invoice(file, "FLETE_INTERNACIONAL", advance).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(480_875L, d.balance(advance))
        // The leftover leaves the file; the application stays (advance_agrees reads any attachment, live or not).
        d.buyer
            .post("$files/$file/advances/$advance/detach", """{"reason":"Sobrante"}""", ifMatch(d.version(file)))
            .andExpect(status().isOk)
        val voider = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.void")
        voider
            .post("/api/v1/supplier-invoices/$freight/void", """{"reason":"Error de captura"}""", ifMatch(c.version(freight)))
            .andExpect(status().isOk)
        assertEquals(500_000L, d.balance(advance))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-003-103 the database keeps the application of an import advance`() {
        val d = desk()
        val c = d.c
        val t = c.tenant
        val file = d.ready()
        val advance = d.paidAdvance(500_000)
        d.attach(file, advance)
        val id = d.invoice(file, "FLETE_INTERNACIONAL", advance).andExpect(status().isCreated).read<String>("$.id")
        val other = d.invoice(file, "SEGURO").andExpect(status().isCreated).read<String>("$.id")

        fun unguarded(vararg sql: String): String? =
            c.ownerError(
                "ALTER TABLE supplier_invoice DISABLE TRIGGER USER",
                "ALTER TABLE supplier_invoice_line DISABLE TRIGGER USER",
                "ALTER TABLE advance DISABLE TRIGGER USER",
                "ALTER TABLE import_file_advance DISABLE TRIGGER USER",
                *sql,
                "SET CONSTRAINTS ALL IMMEDIATE",
            )

        fun broken(
            fragment: String,
            vararg sql: String,
        ) {
            val message = unguarded(*sql)
            assertTrue(message?.contains(fragment) == true, "expected '$fragment' for: ${sql.toList()}, got: $message")
        }
        // supplier_invoice_foreign_ck: a USD invoice names an advance only as a file's, never a late cost's, and a GTQ file invoice none.
        broken("supplier_invoice_foreign_ck", "UPDATE supplier_invoice SET import_file_id = NULL WHERE id = '$id'")
        broken("supplier_invoice_foreign_ck", "UPDATE supplier_invoice SET late_cost = true WHERE id = '$id'")
        // advance_agrees: an import advance is named by an invoice of a file it was attached to, and nobody else's advance by one of a file.
        broken(
            "an import advance goes on an invoice of the file it was attached to",
            "DELETE FROM import_file_advance WHERE advance_id = '$advance'",
            "SELECT advance_agrees('$t', '$advance')",
        )
        broken(
            "an import advance goes on an invoice of the file it was attached to",
            "UPDATE advance SET kind = 'PROVEEDOR' WHERE id = '$advance'",
            "SELECT advance_agrees('$t', '$advance')",
        )
        // supplier_invoice_entry_agrees: the debits to the advance's account are the import lines' base.
        broken(
            "debits it with the ISR withheld and its import lines",
            "ALTER TABLE journal_entry_line DISABLE TRIGGER USER",
            "UPDATE journal_entry_line SET debit = debit + 1 WHERE tenant_id = '$t' AND debit > 0 AND " +
                "entry_id = (SELECT entry_id FROM supplier_invoice WHERE id = '$id')",
            "SELECT supplier_invoice_entry_agrees('$t', '$id')",
        )
        // supplier_invoice_posting_agrees: the one credit to the role's account is the application; the advance is attached live.
        broken(
            "only the advance it applies is credited to it",
            "UPDATE supplier_invoice SET advance_applied = advance_applied - 1 WHERE id = '$id'",
            "SELECT supplier_invoice_posting_agrees('$t', '$id')",
        )
        broken(
            "only the advance it applies is credited to it",
            "ALTER TABLE journal_entry_line DISABLE TRIGGER USER",
            "UPDATE journal_entry_line SET account_id = (SELECT d.account_id FROM journal_entry_line d " +
                "WHERE d.entry_id = journal_entry_line.entry_id AND d.debit > 0 LIMIT 1) WHERE tenant_id = '$t' AND credit > 0 AND " +
                "entry_id = (SELECT entry_id FROM supplier_invoice WHERE id = '$other')",
            "SELECT supplier_invoice_posting_agrees('$t', '$other')",
        )
        broken(
            "is attached, live, to its import file",
            "UPDATE import_file_advance SET detached_at = now(), detached_by = '${UUID.randomUUID()}', detached_reason = 'x' " +
                "WHERE advance_id = '$advance'",
            "SELECT supplier_invoice_posting_agrees('$t', '$id')",
        )
        assertTrue(c.drift().isEmpty())
    }
}
