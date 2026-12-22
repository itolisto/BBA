package com.bbacore.purchasing.imp

import com.bbacore.purchasing.pay.Codes
import com.bbacore.purchasing.pay.INVOICES
import com.bbacore.purchasing.pay.PayCompany
import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PUR-020..026 and UC-PAY-003 as revised by slice 16c (BR-PUR-015, BR-PUR-017, BR-PUR-021, BR-PUR-022): the import file, its
 * DUCA and the foreign invoices of the file; and the migration `pur_import_file`'s guards, each broken as the owner role.
 */
class ImportFileApiTest : AbstractApiTest() {
    private val files = "/api/v1/import-files"
    private val ducas = "/api/v1/import-ducas"
    private val rates = "/api/v1/exchange-rates"
    private val http = HttpClient.newHttpClient()
    private val pdfType = "application/pdf"
    private val pdf = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII) + ByteArray(200) { it.toByte() }

    /** A confirmed support (a pdf) of [supplier]: a NOFEL document cites one (BR-PAY-041). */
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

    private class Desk(
        val c: PayCompany,
        val exporter: UUID,
        val buyer: TestClient,
        val reader: TestClient,
        val poster: TestClient,
        val voider: TestClient,
    )

    private fun desk(): Desk {
        val c = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })
        c.role("SUPPLIERS_FOREIGN", Codes.OTHER_PAYABLES)
        c.role("ADVANCES", Codes.OTHER_VAT)
        c.role("DUCA_PAYABLE", Codes.SUPPLIERS_SIBLING)
        val exporter = c.supplier(origin = "EXTERIOR")
        return Desk(
            c,
            exporter,
            signedIn(c.tenant, "import_file.read", "import_file.create"),
            signedIn(c.tenant, "import_file.read", "supplier_invoice.read"),
            signedIn(c.tenant, "import_file.read", "supplier_invoice.post"),
            signedIn(c.tenant, "import_file.read", "supplier_invoice.void"),
        )
    }

    private fun Desk.rate(
        value: String = "7.65",
        date: LocalDate = c.today(),
    ) = c.owner(
        "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source) " +
            "VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'USD', '$date', $value, 'BANGUAT')",
    )

    private fun Desk.fileBody(
        supplier: UUID = exporter,
        products: List<UUID> = listOf(c.p1),
        extra: String = "",
    ) = """{"supplierId":"$supplier","branchId":"${c.b1}","fileDate":"${c.today()}",""" +
        """"shipmentRef":"BL-1",""" + (if (extra.isEmpty()) "" else "$extra,") +
        """"lines":[${products.joinToString(",") { """{"productId":"$it","quantity":10000,"amountUsd":100000}""" }}]}"""

    private fun Desk.open(body: String = fileBody()): String = buyer.post(files, body, key()).andExpect(status().isCreated).read("$.id")

    private fun Desk.version(id: String): Long = reader.get("$files/$id").read<Number>("$.version").toLong()

    private fun Desk.duca(
        id: String,
        number: String = "DUCA-${System.nanoTime()}",
        dai: Long = 50_000,
        iva: Long = 120_000,
        by: TestClient = poster,
    ): ResultActions = by.post("$files/$id/ducas", """{"ducaNumber":"$number","ducaDate":"${c.today()}","dai":$dai,"iva":$iva}""", key())

    private fun Desk.invoice(
        file: String?,
        rubro: String = "MERCADERIA",
        product: UUID = c.p1,
        quantity: Long = 1000,
        unitPrice: Long = 10_000,
        extra: String = "",
    ): ResultActions {
        val line =
            if (rubro == "MERCADERIA") {
                """{"kind":"IMPORTACION","rubro":"MERCADERIA","productId":"$product",""" +
                    """"description":"Mercadería","quantity":$quantity,"unitPrice":$unitPrice}"""
            } else {
                """{"kind":"IMPORTACION","rubro":"$rubro","description":"Costo","quantity":1000,"unitPrice":2500}"""
            }
        val body =
            """{"supplierId":"$exporter","dteType":"NOFEL","dteSeries":"A1","dteNumber":"${System.nanoTime()}",""" +
                """"invoiceDate":"${c.today()}",""" +
                """"branchId":"${c.b1}","vatCredit":false,"currency":"USD",""" + extra + (file?.let { """"importFileId":"$it",""" } ?: "") +
                """"supportFileId":"${support(exporter)}","lines":[$line]}"""
        return c.accountant.post(INVOICES, body, key())
    }

    @Test
    fun `TC-PUR-022-01 an import file opens as IMP of its year with its lines and no rate`() {
        val d = desk()
        val created = d.buyer.post(files, d.fileBody(), key()).andExpect(status().isCreated)
        assertTrue(created.read<String>("$.number").matches(Regex("^IMP-${d.c.today().year}-\\d{6}$")))
        assertEquals("ABIERTO", created.read<String>("$.status"))
        assertEquals("USD", created.read<String>("$.currency"))
        assertNull(created.read<Any?>("$.rate"))
        assertEquals(100_000L, created.read<Number>("$.totalUsd").toLong())
        assertEquals(1, created.read<Int>("$.lineCount"))
        assertEquals(1L, d.c.counter("IMP"))
        val rubros = created.read<List<String>>("$.rubros[*].rubro")
        assertTrue("MERCADERIA" in rubros && "FLETE_INTERNACIONAL" in rubros)
        d.reader.get(files).andExpect(status().isOk)
        assertEquals(
            1,
            d.reader
                .get(files)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-PUR-022-02 the supplier must be from abroad, the lines distinct and the permission held`() {
        val d = desk()
        d.buyer.post(files, d.fileBody(supplier = d.c.supplier), key()).andExpect(status().isBadRequest)
        d.buyer.post(files, d.fileBody(products = listOf(d.c.p1, d.c.p1)), key()).andExpect(status().isBadRequest)
        assertTrue(
            d.buyer
                .post(files, d.fileBody(extra = """"bogus":1"""), key())
                .fieldErrors()
                .any { it.second == "UNKNOWN_FIELD" },
        )
        d.reader.post(files, d.fileBody(), key()).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-PUR-020-01 the list shows the newest file first and refuses an unknown sort`() {
        val d = desk()
        val first = d.open()
        val second = d.open()
        val items =
            d.reader
                .get(files)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(listOf(second, first), items)
        d.reader.get("$files?sort=bogus").expectError(400, "SORT_FIELD_INVALID")
    }

    @Test
    fun `TC-PUR-021-01 the page of a file holds its lines, its eight rubros, its DUCA and its documents`() {
        val d = desk()
        d.rate()
        val file = d.open()
        d.duca(file).andExpect(status().isCreated)
        d.invoice(file, "FLETE_INTERNACIONAL").andExpect(status().isCreated)
        val page = d.reader.get("$files/$file").andExpect(status().isOk)
        assertEquals(1, page.read<List<Any>>("$.lines").size)
        assertEquals(8, page.read<List<Any>>("$.rubros").size)
        assertEquals("7.650000", page.read<String>("$.duca.rate"))
        assertEquals(1, page.read<List<Any>>("$.documents").size)
        assertEquals(listOf(1), page.read<List<Int>>("$.rubros[?(@.rubro=='FLETE_INTERNACIONAL')].documents"))
        val outsider = signedIn(d.c.tenant, "import_file.read")
        outsider.get("$files/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PUR-024-01 the DUCA posts DAI and IVA against its payable at the day's rate and fixes the file's rate`() {
        val d = desk()
        d.rate("7.65")
        val file = d.open()
        val recorded = d.duca(file).andExpect(status().isCreated)
        assertEquals("7.650000", recorded.read<String>("$.rate"))
        assertEquals("CONTABILIZADA", recorded.read<String>("$.status"))
        assertEquals("7.650000", d.reader.get("$files/$file").read<String>("$.rate"))
        assertEquals(
            listOf(
                Triple(Codes.OTHER_VAT, 50_000L, 0L),
                Triple(Codes.VAT_CREDIT, 120_000L, 0L),
                Triple(Codes.SUPPLIERS_SIBLING, 0L, 170_000L),
            ),
            d.c.entryLines(UUID.fromString(recorded.read<String>("$.entryId"))).map {
                Triple(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong())
            },
        )
        // A second live DUCA, or the same number twice, is refused.
        d.duca(file).expectError(409, "PUR_DUCA_EXISTS")
        assertTrue(d.c.drift().isEmpty())
    }

    @Test
    fun `TC-PUR-024-02 no stored rate refuses the DUCA, and a file of another state refuses it`() {
        val d = desk()
        val file = d.open()
        d.duca(file).expectError(422, "PUR_IMPORT_RATE_MISSING")
        d.rate()
        d.buyer.post("$files/$file/cancel", """{"reason":"Se canceló el embarque"}""", ifMatch(d.version(file))).andExpect(status().isOk)
        d.duca(file).expectError(409, "PUR_IMPORT_STATUS_INVALID")
    }

    @Test
    fun `TC-PUR-025-01 the DUCA is voided by another person, the file's rate cleared, its entry reversed`() {
        val d = desk()
        d.rate()
        val file = d.open()
        val duca = d.duca(file).andExpect(status().isCreated)
        val id = duca.read<String>("$.id")
        val entry = duca.read<String>("$.entryId")
        // BR-APR-007: the recorder does not void it, though he holds the void's permission.
        d.poster.post("$ducas/$id/void", """{"reason":"Cifra mal digitada"}""", ifMatch(1)).andExpect(status().isForbidden)
        d.voider.post("$ducas/$id/void", """{"reason":"Cifra mal digitada"}""", ifMatch(1)).andExpect(status().isOk)
        assertNull(d.reader.get("$files/$file").read<Any?>("$.rate"))
        assertEquals("ANULADA", d.reader.get("$files/$file").read<String>("$.ducas[0].status"))
        assertEquals(2, d.c.query("SELECT 1 FROM journal_entry WHERE id = ?::uuid OR reversal_of = ?::uuid", entry, entry).size)
        // A new one may follow.
        d.duca(file).andExpect(status().isCreated)
        // The author holding both codes is refused with the author's code.
        val both = signedIn(d.c.tenant, "supplier_invoice.post", "supplier_invoice.void", "import_file.read", "import_file.create")
        val second = d.open()
        val own = d.duca(second, by = both).andExpect(status().isCreated).read<String>("$.id")
        both.post("$ducas/$own/void", """{"reason":"Cifra mal digitada"}""", ifMatch(1)).expectError(422, "JRN_VOID_BY_AUTHOR")
    }

    @Test
    fun `TC-PUR-025-02 a stored rate a live DUCA cites is not voided`() {
        val d = desk()
        d.rate()
        val file = d.open()
        d.duca(file).andExpect(status().isCreated)
        val rate =
            d.c
                .query("SELECT id FROM exchange_rate WHERE tenant_id = ?::uuid", d.c.tenant.toString())
                .first()["id"]
                .toString()
        val voider = signedIn(d.c.tenant, "exchange_rate.create")
        voider.post("$rates/$rate/void", """{"reason":"Cifra mal digitada"}""", ifMatch(1)).expectError(409, "INT_RATE_IN_USE")
    }

    @Test
    fun `TC-PAY-003-90 a file's merchandise waits for its DUCA, a cost does not, and the products are the file's`() {
        val d = desk()
        d.rate()
        val file = d.open()
        d.invoice(file, "MERCADERIA").expectError(422, "PUR_IMPORT_RATE_MISSING")
        d.invoice(file, "FLETE_INTERNACIONAL").andExpect(status().isCreated).also {
            assertEquals(file, it.read<String>("$.importFileId"))
        }
        d.duca(file).andExpect(status().isCreated)
        d.invoice(file, "MERCADERIA").andExpect(status().isCreated)
        d.invoice(file, "MERCADERIA", product = d.c.p2).andExpect(status().isBadRequest)
        assertEquals(
            2,
            d.reader
                .get("$files/$file")
                .read<List<Any>>("$.documents")
                .size,
        )
        // The DUCA is not voided while a live invoice bills merchandise at its rate.
        val duca = d.reader.get("$files/$file").read<String>("$.duca.id")
        d.voider.post("$ducas/$duca/void", """{"reason":"Cifra mal digitada"}""", ifMatch(1)).expectError(409, "PUR_DUCA_IN_USE")
        // And the file is neither cancelled nor its lines changed.
        d.buyer
            .post(
                "$files/$file/cancel",
                """{"reason":"Se canceló el embarque"}""",
                ifMatch(d.version(file)),
            ).expectError(409, "PUR_IMPORT_NOT_EMPTY")
    }

    @Test
    fun `TC-PAY-003-91 a file of another supplier or a closed file refuses an invoice`() {
        val d = desk()
        d.rate()
        val other = d.c.supplier(origin = "EXTERIOR")
        val file = d.open(d.fileBody(supplier = other))
        val refused = d.invoice(file, "SEGURO")
        assertEquals(400, refused.andReturn().response.status, refused.andReturn().response.contentAsString)
        assertTrue(refused.fieldErrors().any { it.first == "importFileId" })
        val own = d.open()
        d.buyer.post("$files/$own/cancel", """{"reason":"Se canceló el embarque"}""", ifMatch(d.version(own))).andExpect(status().isOk)
        d.invoice(own, "SEGURO").expectError(409, "PUR_IMPORT_STATUS_INVALID")
    }

    @Test
    fun `TC-PUR-030-01 an empty file is cancelled with its reason and is never opened again`() {
        val d = desk()
        d.rate()
        val file = d.open()
        val cancelled = d.buyer.post("$files/$file/cancel", """{"reason":"Se canceló el embarque"}""", ifMatch(d.version(file)))
        cancelled.andExpect(status().isOk)
        assertEquals("CANCELADO", cancelled.read<String>("$.status"))
        assertEquals("Se canceló el embarque", cancelled.read<String>("$.cancelReason"))
        d.duca(file).expectError(409, "PUR_IMPORT_STATUS_INVALID")
        d.buyer
            .post(
                "$files/$file/cancel",
                """{"reason":"Otra vez"}""",
                ifMatch(d.version(file)),
            ).expectError(409, "PUR_IMPORT_STATUS_INVALID")
        d.reader.post("$files/$file/cancel", """{"reason":"Sin permiso"}""", ifMatch(d.version(file))).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-PUR-030-02 a file with a DUCA is not cancelled`() {
        val d = desk()
        d.rate()
        val file = d.open()
        d.duca(file).andExpect(status().isCreated)
        d.buyer
            .post(
                "$files/$file/cancel",
                """{"reason":"Se canceló el embarque"}""",
                ifMatch(d.version(file)),
            ).expectError(409, "PUR_IMPORT_NOT_EMPTY")
    }

    @Test
    fun `TC-SUP-008-70 a supplier with an open import file is not stopped`() {
        val d = desk()
        d.open()
        val version = signedIn(d.c.tenant, "supplier.read").get("/api/v1/suppliers/${d.exporter}").read<Int>("$.version")
        listOf("INACTIVO", "BLOQUEADO").forEach {
            val answer =
                d.c.logistics
                    .post(
                        "/api/v1/suppliers/${d.exporter}/deactivate",
                        """{"status":"$it","reason":"Revisión"}""",
                        ifMatch(version),
                    ).andExpect(status().isConflict)
            assertEquals("SUP_HAS_OPEN_IMPORTS", answer.read<String>("$.code"))
            assertEquals(1, answer.read<Int>("$.params.imports"))
        }
    }

    @Test
    fun `TC-PUR-021-03 the database refuses what the service would not`() {
        val d = desk()
        d.rate()
        val file = d.open()
        val c = d.c

        fun broken(
            fragment: String,
            sql: String,
        ) {
            val message = c.ownerError(sql)
            assertTrue(message?.contains(fragment) == true, "expected '$fragment' for: $sql, got: $message")
        }
        val anyRate = "(SELECT id FROM exchange_rate WHERE tenant_id = '${c.tenant}' LIMIT 1)"
        // The file's rate is the live DUCA's, and none without one (import_file_agrees).
        broken(
            "its rate is that of its live DUCA",
            "UPDATE import_file SET rate = 7.65, rate_id = $anyRate, version = version + 1 WHERE id = '$file'",
        )
        // A file's supplier is from abroad: the guard on insert.
        broken(
            "its supplier is one from abroad",
            "INSERT INTO import_file (id, tenant_id, number, supplier_id, branch_id, file_date, created_by, updated_by) VALUES " +
                "('${UUID.randomUUID()}', '${c.tenant}', 'IMP-${c.today().year}-900001', '${c.supplier}', '${c.b1}', '${c.today()}', " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        // A file is cancelled with a reason and nothing else changed; only the listed columns change.
        broken("only the dates, the shipment", "UPDATE import_file SET branch_id = '${c.b2}', version = version + 1 WHERE id = '$file'")
        broken("version goes up by one", "UPDATE import_file SET eta = '${c.today()}' WHERE id = '$file'")
        broken(
            "a rubro is ticked once",
            "UPDATE import_file SET rubros_reviewed = ARRAY['SEGURO', 'SEGURO'], version = version + 1 WHERE id = '$file'",
        )
        // Its lines never change once a DUCA exists (import_file_line_guard).
        d.duca(file).andExpect(status().isCreated)
        broken("its lines change only while it is open with no DUCA", "DELETE FROM import_file_line WHERE file_id = '$file'")
        broken(
            "is cancelled only while nothing is attached".replace("is cancelled", "cancelled"),
            "UPDATE import_file SET status = 'CANCELADO', cancel_reason = 'x', cancelled_at = now(), " +
                "cancelled_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$file'",
        )
        // A rate a live DUCA cites is not voided by SQL either (exchange_rate_import_duca_tg).
        broken(
            "a live DUCA converts at it",
            "UPDATE exchange_rate SET status = 'VOIDED', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "void_reason = 'Cifra mal', " +
                "version = version + 1, updated_by = voided_by WHERE tenant_id = '${c.tenant}'",
        )
        // A DUCA's figures never change, and it is annulled only by a void with its trace (import_duca_guard).
        broken("import_duca", "UPDATE import_duca SET dai = dai + 1 WHERE file_id = '$file'")
        broken("import_duca", "UPDATE import_duca SET status = 'ANULADA' WHERE file_id = '$file'")
        // A DUCA's entry is that DUCA's (journal_entry_import_duca_tg): its figures must agree with the entry.
        broken("import_duca", "UPDATE import_duca SET duca_date = duca_date - 1 WHERE file_id = '$file'")
    }

    private fun Desk.importAdvance(supplier: UUID = exporter): String =
        signedIn(c.tenant, "advance.read", "advance.create")
            .post(
                "/api/v1/advances",
                """{"kind":"IMPORTACION","supplierId":"$supplier","branchId":"${c.b1}","advanceDate":"${c.today()}","amount":500000,""" +
                    """"purpose":"Anticipo de importación"}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    @Test
    fun `TC-PUR-023-01 an open file changes its dates, its rubros and its lines, until a DUCA holds it`() {
        val d = desk()
        d.rate()
        val file = d.open()
        val p2 = d.c.p2
        val patched =
            d.buyer
                .patch(
                    "$files/$file",
                    """{"eta":"${d.c.today().plusDays(20)}","shipmentRef":"BL-2","rubrosReviewed":["SEGURO"],""" +
                        """"lines":[{"productId":"$p2","quantity":5000,"amountUsd":70000}]}""",
                    "\"${d.version(file)}\"",
                ).andExpect(status().isOk)
        assertEquals("BL-2", patched.read<String>("$.shipmentRef"))
        assertEquals(70_000L, patched.read<Number>("$.totalUsd").toLong())
        assertEquals(listOf(true), patched.read<List<Boolean>>("$.rubros[?(@.rubro=='SEGURO')].reviewed"))
        d.buyer.patch("$files/$file", """{"rubrosReviewed":["MERCADERIA"]}""", "\"${d.version(file)}\"").andExpect(status().isBadRequest)
        d.buyer.patch("$files/$file", """{"shipmentRef":"BL-3"}""", "\"99\"").expectError(412, "VERSION_CONFLICT")
        d.duca(file).andExpect(status().isCreated)
        d.buyer
            .patch(
                "$files/$file",
                """{"lines":[{"productId":"${d.c.p1}","quantity":1000,"amountUsd":1000}]}""",
                "\"${d.version(file)}\"",
            ).expectError(409, "PUR_IMPORT_NOT_EMPTY")
        d.buyer.patch("$files/$file", """{"shipmentRef":"BL-4"}""", "\"${d.version(file)}\"").andExpect(status().isOk)
    }

    @Test
    fun `TC-PUR-031-01 an import advance of the supplier attaches once and detaches with a reason`() {
        val d = desk()
        val file = d.open()
        val advance = d.importAdvance()
        val attached =
            d.buyer
                .post("$files/$file/advances", """{"advanceId":"$advance"}""", key())
                .andExpect(status().isOk)
        assertEquals(listOf(advance), attached.read<List<String>>("$.advances[*].advanceId"))
        d.buyer.post("$files/$file/advances", """{"advanceId":"$advance"}""", key()).expectError(409, "PUR_IMPORT_ADVANCE_ATTACHED")
        val other = d.open()
        d.buyer.post("$files/$other/advances", """{"advanceId":"$advance"}""", key()).expectError(409, "PUR_IMPORT_ADVANCE_ATTACHED")
        // Another supplier's advance, and a supplier advance (not an import one), are not allowed.
        val stranger = d.c.supplier(origin = "EXTERIOR")
        val foreign = d.importAdvance(stranger)
        d.buyer.post("$files/$file/advances", """{"advanceId":"$foreign"}""", key()).andExpect(status().isBadRequest)
        // A file holding an advance is not cancelled.
        d.buyer
            .post(
                "$files/$file/cancel",
                """{"reason":"Se canceló el embarque"}""",
                ifMatch(d.version(file)),
            ).expectError(409, "PUR_IMPORT_NOT_EMPTY")
        // The guard of the attachment, each clause broken as the owner role.
        val c = d.c

        fun broken(
            fragment: String,
            sql: String,
        ) {
            val message = c.ownerError(sql)
            assertTrue(message?.contains(fragment) == true, "expected '$fragment' for: $sql, got: $message")
        }
        val cancelled = d.open()
        d.buyer
            .post(
                "$files/$cancelled/cancel",
                """{"reason":"Se canceló el embarque"}""",
                ifMatch(d.version(cancelled)),
            ).andExpect(status().isOk)
        val insert =
            "INSERT INTO import_file_advance (id, tenant_id, file_id, advance_id, attached_by%s) " +
                "VALUES ('${UUID.randomUUID()}', '${c.tenant}', '%s', '%s', '${UUID.randomUUID()}'%s)"
        broken("change only while it is open", insert.format("", cancelled, foreign, ""))
        broken(
            "attached whole",
            insert.format(", detached_at, detached_by, detached_reason", other, foreign, ", now(), '${UUID.randomUUID()}', 'x'"),
        )
        broken("takes an import advance of its supplier", insert.format("", other, foreign, ""))
        broken("changes only by its one detach", "UPDATE import_file_advance SET advance_id = '$foreign' WHERE advance_id = '$advance'")
        // The detach: a reason, the file's version; it stays open for its partner and may be attached again.
        d.buyer
            .post(
                "$files/$file/advances/$advance/detach",
                """{"reason":"Sobrante"}""",
                ifMatch(d.version(file)),
            ).andExpect(status().isOk)
        d.buyer
            .post(
                "$files/$file/advances/$advance/detach",
                """{"reason":"Otra vez"}""",
                ifMatch(d.version(file)),
            ).andExpect(status().isNotFound)
        d.buyer.post("$files/$other/advances", """{"advanceId":"$advance"}""", key()).andExpect(status().isOk)
        broken(
            "changes only by its one detach",
            "UPDATE import_file_advance SET detached_reason = 'otra' WHERE advance_id = '$advance' AND detached_at IS NOT NULL",
        )
    }

    @Test
    fun `TC-PUR-024-03 the database proves the DUCA's rate and entry again`() {
        val d = desk()
        d.rate()
        val c = d.c
        val file = d.open()
        d.invoice(file, "SEGURO").andExpect(status().isCreated)
        val entry = c.query("SELECT entry_id FROM supplier_invoice WHERE import_file_id = ?::uuid", file).single()["entry_id"]
        val rate = c.query("SELECT id FROM exchange_rate WHERE tenant_id = ?::uuid", c.tenant.toString()).first()["id"]
        val other = d.open()

        fun duca(
            rateValue: String,
            entryId: Any?,
        ) = "INSERT INTO import_duca (id, tenant_id, file_id, duca_number, duca_date, rate, rate_id, rate_date, dai, iva, " +
            "dai_account_id, " +
            "iva_account_id, payable_account_id, entry_id, created_by) " +
            "VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$other', 'X-1', " +
            "'${c.today()}', $rateValue, '$rate', '${c.today()}', 100, 0, '${c.account(
                Codes.OTHER_VAT,
            )}', '${c.account(Codes.VAT_CREDIT)}', " +
            "'${c.account(Codes.SUPPLIERS_SIBLING)}', '$entryId', '${UUID.randomUUID()}')"

        fun broken(
            fragment: String,
            vararg sql: String,
        ) {
            val message = c.ownerError(*sql)
            assertTrue(message?.contains(fragment) == true, "expected '$fragment', got: $message")
        }
        broken("it cites a stored rate of US dollars", duca("9.99", entry))
        broken("its entry must be its own", duca("7.65", entry))
    }

    @Test
    fun `TC-PUR-025-03 the database refuses a DUCA's void by its recorder, with merchandise billed, or leaving the file with no rate`() {
        val d = desk()
        d.rate()
        val c = d.c
        val file = d.open()
        d.duca(file).andExpect(status().isCreated)

        fun broken(
            fragment: String,
            sql: String,
        ) {
            val message = c.ownerError(sql)
            assertTrue(message?.contains(fragment) == true, "expected '$fragment' for: $sql, got: $message")
        }
        val void = "status = 'ANULADA', void_reason = 'x', voided_at = now(), version = version + 1, updated_at = now()"
        broken(
            "its recorder does not void it",
            "UPDATE import_duca SET $void, voided_by = created_by, updated_by = created_by WHERE file_id = '$file'",
        )
        d.invoice(file, "MERCADERIA").andExpect(status().isCreated)
        val stranger = UUID.randomUUID()
        broken(
            "bills merchandise at its rate",
            "UPDATE import_duca SET $void, voided_by = '$stranger', updated_by = '$stranger' WHERE file_id = '$file'",
        )
    }

    // ---- slice 16d: the close ---------------------------------------------------------------------------------------------------

    private class Closable(
        val file: String,
        val requester: TestClient,
        val approver: TestClient,
    )

    /** A file with its merchandise, one cost, its DUCA, every other cost rubro ticked and every support reviewed: ready to request. */
    private fun Desk.closable(): Closable {
        rate("7.65")
        val file = open()
        duca(file, dai = 50_000, iva = 120_000).andExpect(status().isCreated)
        val reviewer = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.post")
        listOf(invoice(file, "MERCADERIA", quantity = 10_000), invoice(file, "FLETE_INTERNACIONAL")).forEach {
            val id = it.andExpect(status().isCreated).read<String>("$.id")
            reviewer.post("/api/v1/supplier-invoices/$id/support/review", "", ifMatch(c.version(id))).andExpect(status().isOk)
        }
        val tick =
            """{"rubrosReviewed":["SEGURO","AGENTE_ADUANERO","TRANSPORTE_LOCAL","IMPUESTOS_NO_RECUPERABLES","OTROS_COSTOS"]}"""
        buyer.patch("$files/$file", tick, "\"${version(file)}\"").andExpect(status().isOk)
        return Closable(
            file,
            signedIn(c.tenant, "import_file.read", "import_file.close"),
            signedIn(c.tenant, "import_file.read", "import_file.approve"),
        )
    }

    @Test
    fun `TC-PUR-027-02 the close is refused while a check fails, naming the checks`() {
        val d = desk()
        d.rate()
        val file = d.open()
        val requester = signedIn(d.c.tenant, "import_file.read", "import_file.close")
        val refused = requester.post("$files/$file/close", "", ifMatch(d.version(file)))
        refused.expectError(422, "PUR_IMPORT_CHECKS_FAILED")
        val failed = refused.read<List<String>>("$.params.failed")
        assertTrue("MERCHANDISE" in failed && "DUCA_MISSING" in failed && "RUBROS_UNREVIEWED" in failed && "COST_OR_DATE" in failed)
        // The panel on the file's page says the same.
        assertEquals(
            7,
            d.reader
                .get("$files/$file")
                .read<List<Boolean>>("$.control.checks[*].passed")
                .size,
        )
        assertEquals(false, d.reader.get("$files/$file").read<Boolean>("$.control.canClose"))
        d.reader.post("$files/$file/close", "", ifMatch(d.version(file))).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-PUR-027-01 TC-PUR-028-01 the close is requested, approved by another person, allocates the costs and enters the stock`() {
        val d = desk()
        val ready = d.closable()
        val page = d.reader.get("$files/${ready.file}")
        assertEquals(true, page.read<Boolean>("$.control.canClose"))
        // The preview: merchandise 765000 (1000.00 USD at 7.65), costs 19125 (25.00 USD) plus the DAI 50000.
        assertEquals(765_000L, page.read<Number>("$.control.merchandiseGtq").toLong())
        assertEquals(69_125L, page.read<Number>("$.control.costsGtq").toLong())
        val requested = ready.requester.post("$files/${ready.file}/close", "", ifMatch(d.version(ready.file))).andExpect(status().isOk)
        assertEquals("CIERRE_SOLICITADO", requested.read<String>("$.status"))
        // A holder of `import_file.close` alone may not decide (the permission gate; BR-APR-002 itself is TC-PUR-028-02).
        ready.requester.post("$files/${ready.file}/close/approve", "", ifMatch(d.version(ready.file))).andExpect(status().isForbidden)
        val approved =
            ready.approver
                .post(
                    "$files/${ready.file}/close/approve",
                    "",
                    ifMatch(d.version(ready.file)),
                ).andExpect(status().isOk)
        assertEquals("CERRADO", approved.read<String>("$.status"))
        assertEquals(d.c.today().toString(), approved.read<String>("$.closedOn"))
        assertEquals(765_000L, approved.read<Number>("$.lines[0].baseGtq").toLong())
        assertEquals(69_125L, approved.read<Number>("$.lines[0].allocated").toLong())
        assertEquals(834_125L, approved.read<Number>("$.lines[0].landedTotal").toLong())
        assertNull(approved.read<Any?>("$.control"))
        // The entry: the product's inventory account debited, the import cost account credited.
        val entry = approved.read<String>("$.closeEntryId")
        assertEquals(
            listOf(834_125L to 0L, 0L to 834_125L),
            d.c.entryLines(UUID.fromString(entry)).map { (it["debit"] as Number).toLong() to (it["credit"] as Number).toLong() },
        )
        assertEquals(Codes.OTHER_VAT, d.c.entryLines(UUID.fromString(entry)).last()["code"])
        // The stock: one IMPORTACION of 10 units at the landed total, dated the close, naming the file.
        val moves = d.c.movements(ready.file)
        assertEquals(1, moves.size)
        assertEquals("IMPORTACION", moves[0]["kind"])
        assertEquals(10_000L, (moves[0]["quantity_in"] as Number).toLong())
        assertEquals(834_125L, (moves[0]["value_in"] as Number).toLong())
        assertEquals(10_000L to 834_125L, d.c.stockOf(d.c.p1))
        // The close credits the account 16c debited: what the file's invoices and its DUCA's DAI put on it (merchandise 765000, freight
        // 19125, DAI 50000) is taken off by the close's credit, so the account nets to zero.
        val account = d.c.query("SELECT close_account_id AS id FROM import_file WHERE id = ?::uuid", ready.file).single()["id"]
        val debited =
            d.c
                .query(
                    "SELECT coalesce(sum(l.debit), 0) AS d FROM journal_entry_line l JOIN journal_entry e ON e.tenant_id = l.tenant_id " +
                        "AND e.id = l.entry_id WHERE l.account_id = ?::uuid AND e.status = 'POSTED' AND " +
                        "((e.document_type = 'SUPPLIER_INVOICE' AND e.document_id IN " +
                        "(SELECT id FROM supplier_invoice WHERE import_file_id = ?::uuid)) OR " +
                        "(e.document_type = 'IMPORT_DUCA' AND e.document_id IN (SELECT id FROM import_duca WHERE file_id = ?::uuid)))",
                    account.toString(),
                    ready.file,
                    ready.file,
                ).single()["d"] as Number
        assertEquals(834_125L, debited.toLong())
        // Closed means closed: no change follows (c-37 a).
        d.buyer
            .patch("$files/${ready.file}", """{"eta":"${d.c.today()}"}""", "\"${d.version(ready.file)}\"")
            .expectError(409, "PUR_IMPORT_STATUS_INVALID")
        assertTrue(d.c.drift().isEmpty())
    }

    @Test
    fun `TC-PUR-029-01 a rejected close sends the file back to open and a new request follows`() {
        val d = desk()
        val ready = d.closable()
        ready.requester.post("$files/${ready.file}/close", "", ifMatch(d.version(ready.file))).andExpect(status().isOk)
        ready.approver
            .post("$files/${ready.file}/close/reject", """{"reason":"Falta el seguro"}""", ifMatch(d.version(ready.file)))
            .andExpect(status().isOk)
        assertEquals("ABIERTO", d.reader.get("$files/${ready.file}").read<String>("$.status"))
        ready.requester.post("$files/${ready.file}/close", "", ifMatch(d.version(ready.file))).andExpect(status().isOk)
        ready.approver.post("$files/${ready.file}/close/approve", "", ifMatch(d.version(ready.file))).andExpect(status().isOk)
        assertEquals(1, d.c.movements(ready.file).size)
    }

    @Test
    fun `TC-PUR-028-02 the requester neither approves nor rejects the close, though it holds both codes`() {
        val d = desk()
        val ready = d.closable()
        val both = signedIn(d.c.tenant, "import_file.read", "import_file.close", "import_file.approve")
        both.post("$files/${ready.file}/close", "", ifMatch(d.version(ready.file))).andExpect(status().isOk)
        both.post("$files/${ready.file}/close/approve", "", ifMatch(d.version(ready.file))).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        both
            .post("$files/${ready.file}/close/reject", """{"reason":"Cambio de parecer"}""", ifMatch(d.version(ready.file)))
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("CIERRE_SOLICITADO", d.reader.get("$files/${ready.file}").read<String>("$.status"))
        // Another person decides: nothing was written by the refusals.
        ready.approver.post("$files/${ready.file}/close/approve", "", ifMatch(d.version(ready.file))).andExpect(status().isOk)
    }

    @Test
    fun `TC-PUR-027-03 a file with its close requested is frozen`() {
        val d = desk()
        val ready = d.closable()
        ready.requester.post("$files/${ready.file}/close", "", ifMatch(d.version(ready.file))).andExpect(status().isOk)
        d.invoice(ready.file, "SEGURO").andExpect(status().is4xxClientError)
        d.buyer
            .patch("$files/${ready.file}", """{"eta":"${d.c.today()}"}""", "\"${d.version(ready.file)}\"")
            .expectError(409, "PUR_IMPORT_STATUS_INVALID")
        d.buyer
            .post(
                "$files/${ready.file}/cancel",
                """{"reason":"Ya no"}""",
                ifMatch(d.version(ready.file)),
            ).expectError(409, "PUR_IMPORT_STATUS_INVALID")
        // A second request is refused too.
        ready.requester.post("$files/${ready.file}/close", "", ifMatch(d.version(ready.file))).expectError(409, "PUR_IMPORT_STATUS_INVALID")
    }

    @Test
    fun `TC-PUR-028-03 the allocation spreads the cents to the largest remainders, ties to the lower line`() {
        assertEquals(listOf(34L, 33L, 33L), ImportControlPanel.allocate(listOf(1, 1, 1), 100))
        assertEquals(listOf(1L, 1L, 0L), ImportControlPanel.allocate(listOf(10, 10, 10), 2))
        assertEquals(listOf(6L, 3L), ImportControlPanel.allocate(listOf(2, 1), 9))
        assertEquals(listOf(0L, 0L), ImportControlPanel.allocate(listOf(0, 0), 9))
        // The shares always add up to the costs.
        assertEquals(1234L, ImportControlPanel.allocate(listOf(7L, 13L, 29L, 101L), 1234).sum())
    }

    @Test
    fun `TC-PUR-028-04 the database refuses a close that disagrees with its documents`() {
        val d = desk()
        val ready = d.closable()
        val c = d.c
        ready.requester.post("$files/${ready.file}/close", "", ifMatch(d.version(ready.file))).andExpect(status().isOk)
        ready.approver.post("$files/${ready.file}/close/approve", "", ifMatch(d.version(ready.file))).andExpect(status().isOk)

        fun broken(
            fragment: String,
            vararg sql: String,
        ) {
            val message = c.ownerError(*sql)
            assertTrue(message?.contains(fragment) == true, "expected '$fragment' for: ${sql.toList()}, got: $message")
        }
        // A closed file never changes (import_file_guard), nor does a line's allocation (import_file_line_update_guard).
        broken("does not change", "UPDATE import_file SET eta = '${c.today()}', version = version + 1 WHERE id = '${ready.file}'")
        broken("allocation is written once", "UPDATE import_file_line SET allocated = allocated + 1 WHERE file_id = '${ready.file}'")
        // The agreement at commit: with the guard off, a wrong allocation or a wrong base is still refused.
        val off = "ALTER TABLE import_file_line DISABLE TRIGGER import_file_line_update_guard_tg"
        broken(
            "are all spread over the lines",
            off,
            "UPDATE import_file_line SET allocated = allocated - 1, landed_total = landed_total - 1 WHERE file_id = '${ready.file}'",
        )
        broken(
            "its product's merchandise",
            off,
            "UPDATE import_file_line SET base_gtq = base_gtq + 1, landed_total = landed_total + 1 WHERE file_id = '${ready.file}'",
        )
        // An invoice of a closed file stays (supplier_invoice_import_void_tg).
        val invoice = c.query("SELECT id FROM supplier_invoice WHERE import_file_id = ?::uuid LIMIT 1", ready.file).single()["id"]
        broken(
            "is not open, so the invoice stays",
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg",
            "UPDATE supplier_invoice SET status = 'ANULADA' WHERE id = '$invoice'",
        )
    }

    // ---- slice 16e-a: a cost that arrives after the close --------------------------------------------------------------------------

    private val transfers = "/api/v1/stock-transfers"

    /** The product's stock moved out of the file's branch to the second one, at the average cost: what the close brought is then sold. */
    private fun Desk.transferOut(
        quantity: Long,
        product: UUID = c.p1,
    ) {
        val requester = signedIn(c.tenant, "stock_transfer.create", "stock_transfer.read", "stock.read")
        val approver = signedIn(c.tenant, "stock_transfer.approve", "stock_transfer.read", "stock.read")
        val id =
            requester
                .post(
                    transfers,
                    """{"originBranchId":"${c.b1}","destinationBranchId":"${c.b2}","lines":[{"productId":"$product","quantity":$quantity}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val version = approver.get(transfers).read<List<Int>>("$.items[?(@.id == '$id')].version").single()
        approver.post("$transfers/$id/approve", null, ifMatch(version)).andExpect(status().isOk)
    }

    /** A file closed with its merchandise, one cost and its DUCA: 10 units, 834125 of stock value (TC-PUR-028-01). */
    private fun Desk.closed(): String {
        val ready = closable()
        ready.requester.post("$files/${ready.file}/close", "", ifMatch(version(ready.file))).andExpect(status().isOk)
        ready.approver.post("$files/${ready.file}/close/approve", "", ifMatch(version(ready.file))).andExpect(status().isOk)
        c.role("COST_OF_SALES", "511010101")
        return ready.file
    }

    private fun Desk.lateCost(file: String): String = invoice(file, "SEGURO").andExpect(status().isCreated).read("$.id")

    @Test
    fun `TC-PAY-003-92 a cost after the close of a file with all its stock on hand is capitalised in the stock`() {
        val d = desk()
        val file = d.closed()
        val closeVersion = d.version(file)
        val before = d.c.query("SELECT status, close_entry_id, close_total FROM import_file WHERE id = ?::uuid", file).single()
        assertEquals(10_000L to 834_125L, d.c.stockOf(d.c.p1))
        val owed = d.c.balance(d.exporter)
        val id = d.lateCost(file)
        // The split: one row for the file's one line, the whole share in stock (the stock holds all the file brought).
        val split = d.c.query("SELECT line_no, share, on_hand, stock_part, sold_part FROM import_late_cost WHERE invoice_id = ?::uuid", id)
        assertEquals(1, split.size)
        assertEquals(
            listOf(19_125L, 10_000L, 19_125L, 0L),
            listOf("share", "on_hand", "stock_part", "sold_part").map {
                (split[0][it] as Number).toLong()
            },
        )
        // The entry: the product's inventory account debited, the foreign payables credited; the close's own entry is not touched.
        val entry = d.c.entryOf(id)
        assertEquals(
            listOf(19_125L to 0L, 0L to 19_125L),
            d.c.entryLines(entry["id"]).map { (it["debit"] as Number).toLong() to (it["credit"] as Number).toLong() },
        )
        assertEquals(Codes.INVENTORY, d.c.entryLines(entry["id"])[0]["code"])
        // The stock: a value only, no quantity; the average cost rises.
        val moves = d.c.movements(id)
        assertEquals(listOf("COSTO_POSTERIOR"), moves.map { it["kind"] })
        assertEquals(0L, (moves[0]["quantity_in"] as Number).toLong())
        assertEquals(19_125L, (moves[0]["value_in"] as Number).toLong())
        assertEquals(10_000L to 853_250L, d.c.stockOf(d.c.p1))
        // The kardex reads a value-only row (no quantity) as any other.
        val kardex =
            signedIn(d.c.tenant, "stock.read", "stock_cost.read")
                .get("/api/v1/products/${d.c.p1}/movements", "branchId" to d.c.b1.toString())
                .andExpect(status().isOk)
        assertEquals("COSTO_POSTERIOR", kardex.read<List<String>>("\$.items[*].kind").first())
        // The close never changes (c-37 a): the file, its version, its entry and its figures stand.
        assertEquals(closeVersion, d.version(file))
        assertEquals(before, d.c.query("SELECT status, close_entry_id, close_total FROM import_file WHERE id = ?::uuid", file).single())
        assertEquals(
            834_125L,
            d.reader
                .get("$files/$file")
                .read<Number>("$.lines[0].landedTotal")
                .toLong(),
        )
        // The rubro totals of the file's page are the close's figures: the late document is not among them.
        assertEquals(
            1,
            d.reader
                .get("$files/$file")
                .read<List<Int>>("$.rubros[?(@.rubro == 'FLETE_INTERNACIONAL')].documents")
                .single(),
        )
        assertEquals(
            0,
            d.reader
                .get("$files/$file")
                .read<List<Int>>("$.rubros[?(@.rubro == 'SEGURO')].documents")
                .single(),
        )
        assertEquals(owed + 19_125L, d.c.balance(d.exporter))
        assertTrue(d.c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-003-93 a cost after the close splits between the stock left and the cost of sales`() {
        val d = desk()
        val file = d.closed()
        d.transferOut(4_000)
        assertEquals(6_000L to 500_475L, d.c.stockOf(d.c.p1))
        val id = d.lateCost(file)
        // 19125 of cost: the stock holds 6 of the 10 units the close brought, so 11475 stays in stock and 7650 is cost of sales.
        val split = d.c.query("SELECT share, on_hand, stock_part, sold_part FROM import_late_cost WHERE invoice_id = ?::uuid", id).single()
        assertEquals(
            listOf(19_125L, 6_000L, 11_475L, 7_650L),
            listOf("share", "on_hand", "stock_part", "sold_part").map {
                (split[it] as Number).toLong()
            },
        )
        val lines = d.c.entryLines(d.c.entryOf(id)["id"])
        assertEquals(
            listOf(11_475L to 0L, 7_650L to 0L, 0L to 19_125L),
            lines.map {
                (it["debit"] as Number).toLong() to
                    (it["credit"] as Number).toLong()
            },
        )
        assertEquals(listOf(Codes.INVENTORY, "511010101", Codes.OTHER_PAYABLES), lines.map { it["code"] })
        assertEquals(d.c.b1, lines[1]["branch_id"])
        assertEquals(6_000L to 511_950L, d.c.stockOf(d.c.p1))
        assertEquals(11_475L, (d.c.movements(id).single()["value_in"] as Number).toLong())
        assertTrue(d.c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-003-94 with no stock on hand the whole cost is cost of sales and no movement is written`() {
        val d = desk()
        val file = d.closed()
        d.transferOut(10_000)
        assertEquals(0L to 0L, d.c.stockOf(d.c.p1))
        val id = d.lateCost(file)
        val split = d.c.query("SELECT share, on_hand, stock_part, sold_part FROM import_late_cost WHERE invoice_id = ?::uuid", id).single()
        assertEquals(
            listOf(19_125L, 0L, 0L, 19_125L),
            listOf("share", "on_hand", "stock_part", "sold_part").map { (split[it] as Number).toLong() },
        )
        assertEquals(
            listOf(19_125L to 0L, 0L to 19_125L),
            d.c.entryLines(d.c.entryOf(id)["id"]).map { (it["debit"] as Number).toLong() to (it["credit"] as Number).toLong() },
        )
        assertEquals(emptyList<Any>(), d.c.movements(id))
        // Its void reverses the entry and has no stock to give back.
        d.c.void(id).andExpect(status().isOk)
        assertEquals("VOIDED", d.c.entryOf(id)["status"])
        assertTrue(d.c.drift().isEmpty())
    }

    /** A closed file of two products with unequal bases: 10 units for US$ 1000 and 3 units for US$ 333.33. */
    private fun Desk.closedTwo(): String {
        rate("7.65")
        val body =
            """{"supplierId":"$exporter","branchId":"${c.b1}","fileDate":"${c.today()}","shipmentRef":"BL-2","lines":[""" +
                """{"productId":"${c.p1}","quantity":10000,"amountUsd":100000},""" +
                """{"productId":"${c.p2}","quantity":3000,"amountUsd":33333}]}"""
        val file = open(body)
        duca(file, dai = 50_000, iva = 120_000).andExpect(status().isCreated)
        val reviewer = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.post")
        listOf(
            invoice(file, "MERCADERIA", c.p1, quantity = 10_000),
            invoice(file, "MERCADERIA", c.p2, quantity = 3_000, unitPrice = 11_111),
            invoice(file, "FLETE_INTERNACIONAL"),
        ).forEach {
            val id = it.andExpect(status().isCreated).read<String>("$.id")
            reviewer.post("/api/v1/supplier-invoices/$id/support/review", "", ifMatch(c.version(id))).andExpect(status().isOk)
        }
        val tick =
            """{"rubrosReviewed":["SEGURO","AGENTE_ADUANERO","TRANSPORTE_LOCAL","IMPUESTOS_NO_RECUPERABLES","OTROS_COSTOS"]}"""
        buyer.patch("$files/$file", tick, "\"${version(file)}\"").andExpect(status().isOk)
        signedIn(c.tenant, "import_file.read", "import_file.close")
            .post("$files/$file/close", "", ifMatch(version(file)))
            .andExpect(status().isOk)
        signedIn(c.tenant, "import_file.read", "import_file.approve")
            .post("$files/$file/close/approve", "", ifMatch(version(file)))
            .andExpect(status().isOk)
        c.role("COST_OF_SALES", "511010101")
        return file
    }

    @Test
    fun `TC-PAY-003-97 a cost after the close of two lines spreads by base and splits half up, as the database recomputes it`() {
        val d = desk()
        val file = d.closedTwo()
        // 6 of the first line's 10 units stay, 2 of the second's 3: 0.6 and 2/3 of each share, half up.
        d.transferOut(4_000, d.c.p1)
        d.transferOut(1_000, d.c.p2)
        // A cost of US$ 25 at 7.65 (19125 cents), spread over two bases that leave cents to the remainders.
        val id = d.lateCost(file)
        val lines = d.c.query("SELECT line_no, quantity, base_gtq FROM import_file_line WHERE file_id = ?::uuid ORDER BY line_no", file)
        val cost = (d.c.query("SELECT base_total FROM supplier_invoice WHERE id = ?::uuid", id).single()["base_total"] as Number).toLong()
        val shares = ImportControlPanel.allocate(lines.map { (it["base_gtq"] as Number).toLong() }, cost)
        assertEquals(cost, shares.sum())
        val split =
            d.c.query(
                "SELECT line_no, share, on_hand, stock_part, sold_part FROM import_late_cost WHERE invoice_id = ?::uuid ORDER BY line_no",
                id,
            )
        assertEquals(2, split.size)
        val held = listOf(6_000L, 2_000L)
        split.forEachIndexed { index, row ->
            val quantity = (lines[index]["quantity"] as Number).toLong()
            val kept = (2 * shares[index] * minOf(held[index], quantity) + quantity) / (2 * quantity)
            assertEquals(shares[index], (row["share"] as Number).toLong(), "share of line ${index + 1}")
            assertEquals(held[index], (row["on_hand"] as Number).toLong())
            assertEquals(kept, (row["stock_part"] as Number).toLong(), "stock part of line ${index + 1}")
            assertEquals(shares[index] - kept, (row["sold_part"] as Number).toLong())
        }
        assertTrue(split.sumOf { (it["sold_part"] as Number).toLong() } > 0, "a sold part reaches the cost of sales")
        // The entry is the split: a debit per product with stock, one for the sold parts, the credit of the whole.
        val entry = d.c.entryLines(d.c.entryOf(id)["id"])
        assertEquals(cost, entry.sumOf { (it["debit"] as Number).toLong() })
        assertEquals(cost, entry.sumOf { (it["credit"] as Number).toLong() })
        assertEquals(listOf(Codes.INVENTORY, Codes.INVENTORY, "511010101", Codes.OTHER_PAYABLES), entry.map { it["code"] })
        assertTrue(d.c.drift().isEmpty())
        d.c.void(id).andExpect(status().isOk)
        assertTrue(d.c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-003-98 the cost of sales line carries the invoice's dimensions when the account requires them`() {
        val d = desk()
        val file = d.closed()
        d.transferOut(4_000)
        val account = d.c.account("511010101")
        d.c.owner(
            "UPDATE account SET require_cost_center = true, require_business_line = true, version = version + 1 WHERE id = '$account'",
        )
        // With no dimension on the invoice the ledger refuses the cost of sales line, as it does any line.
        d.invoice(file, "SEGURO").expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
        val line = d.c.businessLine("21")
        val extra = """"costCenterId":"${d.c.cc}","businessLineId":"$line","""
        val id = d.invoice(file, "SEGURO", extra = extra).andExpect(status().isCreated).read<String>("$.id")
        val sold = d.c.entryLines(d.c.entryOf(id)["id"]).single { it["code"] == "511010101" }
        assertEquals(d.c.cc, sold["cost_center_id"])
        assertEquals(line, sold["business_line_id"])
    }

    @Test
    fun `TC-PUR-024-91 the database refuses a split row that is not its file's, a late flag changed and an undo with nothing to undo`() {
        val d = desk()
        val c = d.c
        val file = d.closedTwo()
        d.transferOut(4_000, c.p1)
        val id = d.invoice(file, "SEGURO").andExpect(status().isCreated).read<String>("$.id")
        val t = c.tenant

        fun broken(
            fragment: String,
            vararg sql: String,
        ) {
            val message = c.ownerError(*sql)
            assertTrue(message?.contains(fragment) == true, "expected '$fragment' for: ${sql.toList()}, got: $message")
        }
        val noDelete = "ALTER TABLE import_late_cost DISABLE TRIGGER import_late_cost_no_delete_tg"
        val columns = "tenant_id, invoice_id, file_id, line_no, product_id, share, on_hand, stock_part, sold_part, created_at, created_by"

        // A row written again is checked as a new one: the product, the file and the stock on hand are the file's and the stock's.
        fun rewrite(change: String) =
            "WITH gone AS (DELETE FROM import_late_cost WHERE invoice_id = '$id' AND line_no = 1 RETURNING *) " +
                "INSERT INTO import_late_cost ($columns) SELECT $change FROM gone"

        val same = "tenant_id, invoice_id, file_id, line_no, product_id, share, on_hand, stock_part, sold_part, created_at, created_by"
        broken("on-hand quantity is the stock at the file's branch", noDelete, rewrite(same.replace(" on_hand,", " on_hand + 1,")))
        broken("is one line of the file, of its product", noDelete, rewrite(same.replace(" product_id,", " '${c.p2}',")))
        broken("belongs to a posted cost document of its file", noDelete, rewrite(same.replace(" file_id,", " '${UUID.randomUUID()}',")))
        // The late flag is written once with the document, and a late document names its file.
        broken("is not a change of BR-PAY-011", "UPDATE supplier_invoice SET late_cost = false, version = version + 1 WHERE id = '$id'")
        broken(
            "supplier_invoice_late_cost_ck",
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg",
            "UPDATE supplier_invoice SET import_file_id = NULL WHERE id = '$id'",
        )
        // The agreement's own clauses, called as the commit calls them.
        val agrees = "SELECT import_late_cost_agrees('$t', '$id')"
        broken(
            "its split has one row for each line of the file",
            noDelete,
            "DELETE FROM import_late_cost WHERE invoice_id = '$id' AND line_no = 2",
            agrees,
        )
        broken(
            "a voided cost after the close takes each late cost back",
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg",
            "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}' WHERE id = '$id'",
            agrees,
        )
        // The stock refuses an undo of a late cost its invoice never had.
        val plain = c.query("SELECT id FROM supplier_invoice WHERE import_file_id = ?::uuid AND NOT late_cost LIMIT 1", file).first()["id"]
        broken(
            "mirrors its invoice's latest COSTO_POSTERIOR not yet undone",
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, value_in, " +
                "value_out, " +
                "document_type, document_id, document_number) SELECT '$t', product_id, branch_id, movement_date, " +
                "'ANULACION_COSTO_POSTERIOR', 0, 0, 0, 1, 'SUPPLIER_INVOICE', '$plain', document_number FROM stock_movement WHERE document_id = '$id'",
        )
        // The close's own agreement leaves a cost after the close out (it still agrees with the close's documents), and the late-cost
        // agreement has nothing to say of a document that is not one.
        c.owner("SELECT import_file_close_agrees('$t', '$file')")
        c.owner("SELECT import_late_cost_agrees('$t', '$plain')")
        // A cost document of another branch than its file's is refused whoever writes it.
        broken(
            "of a closed file's supplier, at its branch",
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg",
            "UPDATE supplier_invoice SET branch_id = '${c.b2}' WHERE id = '$id'",
        )
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-003-96 a closed file refuses merchandise and another branch, and a file in request refuses any document`() {
        val d = desk()
        val file = d.closed()
        d.invoice(file, "MERCADERIA").expectError(409, "PUR_IMPORT_STATUS_INVALID")
        val body =
            """{"supplierId":"${d.exporter}","dteType":"NOFEL","dteSeries":"A1","dteNumber":"${System.nanoTime()}",""" +
                """"invoiceDate":"${d.c.today()}","branchId":"${d.c.b2}","vatCredit":false,"currency":"USD","importFileId":"$file",""" +
                """"supportFileId":"${d.support(d.exporter)}",""" +
                """"lines":[{"kind":"IMPORTACION","rubro":"SEGURO","description":"Costo","quantity":1000,"unitPrice":2500}]}"""
        val refused = d.c.accountant.post(INVOICES, body, key())
        assertEquals(400, refused.andReturn().response.status, refused.andReturn().response.contentAsString)
        assertTrue(refused.fieldErrors().any { it.first == "branchId" })
    }

    @Test
    fun `TC-PAY-004-90 the void of a cost after the close takes its late cost back, refused once the stock moved`() {
        val d = desk()
        val file = d.closed()
        val owed = d.c.balance(d.exporter)
        val first = d.lateCost(file)
        assertEquals(10_000L to 853_250L, d.c.stockOf(d.c.p1))
        // Another person than its recorder voids it: the entry is reversed and the value comes out, at the stock date's business day.
        d.c.void(first).andExpect(status().isOk)
        assertEquals(listOf("COSTO_POSTERIOR", "ANULACION_COSTO_POSTERIOR"), d.c.movements(first).map { it["kind"] })
        assertEquals(19_125L, (d.c.movements(first)[1]["value_out"] as Number).toLong())
        assertEquals(10_000L to 834_125L, d.c.stockOf(d.c.p1))
        assertEquals(owed, d.c.balance(d.exporter))
        // A second one; the stock moves since; the void is refused and nothing is written.
        val second = d.lateCost(file)
        d.transferOut(1_000)
        d.c.void(second).expectError(409, "PAY_STOCK_MOVED")
        assertEquals(listOf("COSTO_POSTERIOR"), d.c.movements(second).map { it["kind"] })
        assertEquals("POSTED", d.c.entryOf(second)["status"])
        assertTrue(d.c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-004-91 a purchase made before a late cost is not voided under it`() {
        val d = desk()
        val file = d.closed()
        val purchase = d.c.recorded(d.c.body(lines = listOf(d.c.inventory(d.c.p1, 2_000, 1_120))))
        val late = d.lateCost(file)
        // The purchase's COMPRA is followed by the late cost, which is not undone: the stock moved since.
        d.c.void(purchase).expectError(409, "PAY_STOCK_MOVED")
        d.c.void(late).andExpect(status().isOk)
        d.c.void(purchase).andExpect(status().isOk)
        assertTrue(d.c.drift().isEmpty())
    }

    @Test
    fun `TC-PUR-024-90 the database proves a cost after the close's split, its entry and its movements again`() {
        val d = desk()
        val c = d.c
        val file = d.closed()
        d.transferOut(4_000)
        val id = d.lateCost(file)
        val t = c.tenant

        fun broken(
            fragment: String,
            vararg sql: String,
        ) {
            val message = c.ownerError(*sql)
            assertTrue(message?.contains(fragment) == true, "expected '$fragment' for: ${sql.toList()}, got: $message")
        }
        val off = "ALTER TABLE import_late_cost DISABLE TRIGGER import_late_cost_guard_tg"
        val agrees = "SELECT import_late_cost_agrees('$t', '$id')"
        val posting = "SELECT supplier_invoice_posting_agrees('$t', '$id')"
        // The split is written once and never changed or deleted.
        broken("written once with its document", "UPDATE import_late_cost SET share = share + 1 WHERE invoice_id = '$id'")
        broken("a row is never deleted", "DELETE FROM import_late_cost WHERE invoice_id = '$id'")
        // The split's arithmetic: the allocation of the costs and each share's part in stock.
        val allocation = "its split is the costs allocated by each line's base"
        broken(
            allocation,
            off,
            "UPDATE import_late_cost SET share = share + 1, stock_part = stock_part + 1 WHERE invoice_id = '$id'",
            agrees,
        )
        broken(
            allocation,
            off,
            "UPDATE import_late_cost SET stock_part = stock_part - 1, sold_part = sold_part + 1 WHERE invoice_id = '$id'",
            agrees,
        )
        broken("import_late_cost_parts_ck", off, "UPDATE import_late_cost SET sold_part = sold_part + 1 WHERE invoice_id = '$id'")
        broken("import_late_cost_empty_ck", off, "UPDATE import_late_cost SET on_hand = 0 WHERE invoice_id = '$id'")
        // The entry: its debit lines are the split's.
        broken(
            "debits each product's on-hand part to its inventory account",
            off,
            "UPDATE import_late_cost SET stock_part = stock_part - 1, sold_part = sold_part + 1 WHERE invoice_id = '$id'",
            posting,
        )
        // The movements: a second late cost of the product, one with no stock, one of a live document's undo, one with a quantity.
        val movement =
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, value_in, " +
                "document_type, document_id, document_number) SELECT '$t', product_id, branch_id, movement_date, " +
                "'COSTO_POSTERIOR', 0, 0, 1, " +
                "'SUPPLIER_INVOICE', '$id', document_number FROM stock_movement WHERE document_id = '$id'"
        broken("one row of its cost document's split", movement)
        broken(
            "one row of its cost document's split",
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, value_in, " +
                "document_type, document_id, document_number) SELECT '$t', product_id, branch_id, movement_date, " +
                "'ANULACION_COSTO_POSTERIOR', 0, 0, 0, 'SUPPLIER_INVOICE', '$id', document_number FROM stock_movement WHERE document_id = '$id'",
        )
        broken(
            "a late cost raises the value of stock on hand, and there is none",
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, value_in, " +
                "document_type, document_id, document_number) SELECT '$t', '${c.product()}', branch_id, movement_date, " +
                "'COSTO_POSTERIOR', " +
                "0, 0, 5, 'SUPPLIER_INVOICE', '$id', document_number FROM stock_movement WHERE document_id = '$id'",
        )
        broken("stock_movement_direction_ck", movement.replace("'COSTO_POSTERIOR', 0, 0, 1", "'COSTO_POSTERIOR', 1000, 0, 1"))
        broken("stock_movement_direction_ck", movement.replace("'COSTO_POSTERIOR', 0, 0, 1", "'COSTO_POSTERIOR', 0, 1000, 1"))
        broken("stock_movement_value_side_ck", movement.replace("'COSTO_POSTERIOR', 0, 0, 1", "'COSTO_POSTERIOR', 0, 0, 0"))
        // The undo takes its movement's value only while the stock stands as the late cost left it.
        d.transferOut(1_000)
        broken(
            "the stock moved since the late cost",
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, value_in, " +
                "document_type, document_id, document_number) SELECT '$t', product_id, branch_id, movement_date, " +
                "'ANULACION_COSTO_POSTERIOR', 0, 0, 0, 'SUPPLIER_INVOICE', '$id', document_number FROM stock_movement " +
                "WHERE document_id = '$id'",
        )
        // A document that is not a late cost has no late-cost movement.
        val plain = c.query("SELECT id FROM supplier_invoice WHERE import_file_id = ?::uuid AND NOT late_cost LIMIT 1", file).first()["id"]
        broken(
            "one row of its cost document's split",
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, value_in, " +
                "document_type, document_id, document_number) SELECT '$t', product_id, branch_id, movement_date, " +
                "'COSTO_POSTERIOR', 0, 0, 1, " +
                "'SUPPLIER_INVOICE', '$plain', document_number FROM stock_movement WHERE document_id = '$id'",
        )
        assertTrue(c.drift().isEmpty())
    }

    // ---- slice 16f: the DUCA paid to SAT (UC-PAY-020 A2, UC-PUR-025 E9, BR-PUR-017) -------------------------------------------------

    private fun Desk.satBody(
        duca: String,
        extra: String = "",
    ) = """{"kind":"DUCA","ducaId":"$duca","bankAccountId":"${c.otherBank}","paymentDate":"${c.today()}","method":"BANCASAT"$extra}"""

    private fun Desk.ducaId(file: String): String = reader.get("$files/$file").read("$.duca.id")

    private fun Desk.satVersion(id: String): Long =
        signedIn(c.tenant, "payment.read").get("/api/v1/sat-payments/$id").read<Number>("$.version").toLong()

    @Test
    fun `TC-PAY-020-10 a DUCA is paid to SAT, and its void waits for that payment`() {
        val d = desk()
        d.rate()
        val file = d.open()
        d.duca(file).andExpect(status().isCreated)
        val duca = d.ducaId(file)
        val treasurer = signedIn(d.c.tenant, "payment.read", "payment.prepare")
        val manager = signedIn(d.c.tenant, "payment.read", "payment.approve", "payment.void")
        val sat = "/api/v1/sat-payments"
        // A month sent is not the body of this kind: the DUCA's own is used.
        assertTrue(
            treasurer
                .post(sat, d.satBody(duca, ""","month":"${d.c.today().toString().take(7)}""""), key())
                .fieldErrors()
                .contains("month" to "UNKNOWN_FIELD"),
        )
        treasurer.post(sat, d.satBody(UUID.randomUUID().toString()), key()).andExpect(status().isBadRequest)
        // TC-PAY-070-01: the DUCA is listed to pay until a payment holds it.
        assertEquals(listOf(duca), treasurer.get("/api/v1/sat-payment-ducas").andExpect(status().isOk).read<List<String>>("$.items[*].id"))
        treasurer.get("/api/v1/sat-payment-ducas", "x" to "1").expectError(400, "QUERY_PARAM_INVALID")
        val prepared = treasurer.post(sat, d.satBody(duca), key()).andExpect(status().isCreated)
        val id = prepared.read<String>("$.id")
        assertEquals(emptyList<String>(), treasurer.get("/api/v1/sat-payment-ducas").read<List<String>>("$.items[*].id"))
        assertEquals("DUCA", prepared.read<String>("$.kind"))
        assertEquals(170_000L, prepared.read<Number>("$.total").toLong())
        assertEquals(listOf("DUCA"), prepared.read<List<String>>("$.lines[*].lineKind"))
        assertEquals(listOf(duca), prepared.read<List<String>>("$.lines[*].duca.id"))
        assertEquals(listOf(Codes.SUPPLIERS_SIBLING), prepared.read<List<String>>("$.lines[*].account.code"))
        assertEquals(id, d.reader.get("$files/$file").read<String>("$.duca.payment.id"))
        // The DUCA is held: a second payment and its void are refused (PUR_DUCA_PAID), while the payment is pending...
        treasurer.post(sat, d.satBody(duca), key()).expectError(409, "PUR_DUCA_PAID")
        d.voider.post("$ducas/$duca/void", """{"reason":"Cifra mal digitada"}""", ifMatch(1)).expectError(409, "PUR_DUCA_PAID")
        // ... and once it is posted: Dr the DUCA's payable, Cr the bank.
        treasurer.post("$sat/$id/approve", null, ifMatch(d.satVersion(id))).andExpect(status().isForbidden)
        manager.post("$sat/$id/approve", null, ifMatch(d.satVersion(id))).andExpect(status().isOk)
        assertEquals(
            listOf(listOf(Codes.SUPPLIERS_SIBLING, 170_000L, 0L), listOf(Codes.OTHER_BANK, 0L, 170_000L)),
            d.c
                .query(
                    "SELECT a.code, l.debit, l.credit FROM journal_entry_line l JOIN journal_entry e ON e.id = l.entry_id " +
                        "JOIN account a ON a.id = l.account_id WHERE e.document_type = 'SAT_PAYMENT' AND e.document_id = ?::uuid " +
                        "ORDER BY l.line_no",
                    id,
                ).map { listOf(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) },
        )
        d.voider.post("$ducas/$duca/void", """{"reason":"Cifra mal digitada"}""", ifMatch(1)).expectError(409, "PUR_DUCA_PAID")
        // A voided payment frees it; a rejected payment frees it too, and then the DUCA is voided.
        manager.post("$sat/$id/void", """{"reason":"Banco equivocado"}""", ifMatch(d.satVersion(id))).andExpect(status().isOk)
        assertNull(d.reader.get("$files/$file").read<Any?>("$.duca.payment"))
        val again = treasurer.post(sat, d.satBody(duca), key()).andExpect(status().isCreated).read<String>("$.id")
        manager.post("$sat/$again/reject", """{"reason":"Falta soporte"}""", ifMatch(d.satVersion(again))).andExpect(status().isOk)
        d.voider.post("$ducas/$duca/void", """{"reason":"Cifra mal digitada"}""", ifMatch(1)).andExpect(status().isOk)
        treasurer.post(sat, d.satBody(duca), key()).expectError(409, "PUR_DUCA_STATUS_INVALID")
    }

    @Test
    fun `TC-PAY-020-11 the database proves a DUCA payment and holds its DUCA`() {
        val d = desk()
        d.rate()
        val file = d.open()
        d.duca(file).andExpect(status().isCreated)
        val duca = d.ducaId(file)
        val treasurer = signedIn(d.c.tenant, "payment.read", "payment.prepare")
        val sat = "/api/v1/sat-payments"
        val first = treasurer.post(sat, d.satBody(duca), key()).andExpect(status().isCreated).read<String>("$.id")
        val c = d.c
        val t = c.tenant

        fun broken(
            fragment: String,
            vararg sql: String,
        ) {
            val message = c.ownerError(*sql)
            assertTrue(message?.contains(fragment) == true, "expected '$fragment' for: ${sql.toList()}, got: $message")
        }
        val paymentOff = "ALTER TABLE sat_payment DISABLE TRIGGER sat_payment_guard_tg"
        val lineOff = "ALTER TABLE sat_payment_line DISABLE TRIGGER sat_payment_line_guard_tg"
        val agrees = "SELECT sat_payment_lines_agree('$t', '$first')"
        // The shape of a line and of the payment.
        broken("sat_payment_kind_duca_ck", paymentOff, "UPDATE sat_payment SET line_count = 2 WHERE id = '$first'")
        broken("sat_payment_line_shape_ck", lineOff, "UPDATE sat_payment_line SET duca_id = NULL WHERE payment_id = '$first'")
        broken("sat_payment_line_shape_ck", lineOff, "UPDATE sat_payment_line SET line_kind = 'IMPUESTO' WHERE payment_id = '$first'")
        // The line is its DUCA's payable: the amount, the account, the month and the date.
        val line = "its line is its DUCA's payable, paid on or after the DUCA's date, in its month, while the DUCA is live"
        broken(
            line,
            paymentOff,
            lineOff,
            "UPDATE sat_payment SET total = total + 1 WHERE id = '$first'",
            "UPDATE sat_payment_line SET amount = amount + 1 WHERE payment_id = '$first'",
            agrees,
        )
        broken(
            line,
            lineOff,
            "UPDATE sat_payment_line SET account_id = (SELECT id FROM account WHERE tenant_id = '$t' AND code = '${Codes.OTHER_BANK}') " +
                "WHERE payment_id = '$first'",
            agrees,
        )
        broken(line, paymentOff, "UPDATE sat_payment SET period_month = period_month - interval '1 month' WHERE id = '$first'", agrees)
        broken(line, paymentOff, "UPDATE sat_payment SET payment_date = payment_date - 1 WHERE id = '$first'", agrees)
        broken(
            "every line is of its payment's kind",
            paymentOff,
            "UPDATE sat_payment SET kind = 'ISR_RETENCIONES' WHERE id = '$first'",
            agrees,
        )
        broken(
            line,
            "ALTER TABLE import_duca DISABLE TRIGGER import_duca_guard_tg",
            "UPDATE import_duca SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = gen_random_uuid() WHERE id = '$duca'",
            agrees,
        )
        // The line's own insert check: a line number beyond the payment's, and a line of another amount.
        broken("a DUCA line is the one line of a payment of a DUCA", "SELECT sat_payment_duca_line_agrees('$t', '$first', 2)")
        broken(
            "a DUCA line is the payable of a live DUCA",
            lineOff,
            "UPDATE sat_payment_line SET amount = amount + 1 WHERE payment_id = '$first'",
            "SELECT sat_payment_duca_line_agrees('$t', '$first', 1)",
        )
        // A pending or posted payment holds the DUCA once: a rejected payment revived beside a live one is refused.
        val manager = signedIn(t, "payment.read", "payment.approve")
        manager.post("$sat/$first/reject", """{"reason":"Falta soporte"}""", ifMatch(d.satVersion(first))).andExpect(status().isOk)
        val second = treasurer.post(sat, d.satBody(duca), key()).andExpect(status().isCreated).read<String>("$.id")
        assertTrue(second != first)
        broken(
            "its DUCA is held by another payment to SAT that is pending or posted",
            paymentOff,
            "UPDATE sat_payment SET status = 'PENDIENTE_APROBACION' WHERE id = '$first'",
            agrees,
        )
        // The DUCA's void: the guard of the DUCA itself, whoever writes.
        val other = UUID.randomUUID()
        broken(
            "its payment to SAT is pending or posted, so it is not voided",
            "UPDATE import_duca SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$other', updated_at = now(), " +
                "updated_by = '$other', version = version + 1 WHERE id = '$duca'",
        )
        assertTrue(c.drift().isEmpty())
    }
}
