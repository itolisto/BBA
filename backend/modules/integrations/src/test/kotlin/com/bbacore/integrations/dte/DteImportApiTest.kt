package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-INT-002: import a SAT file of received DTEs (increment 10b, stage 1). */
class DteImportApiTest : DteTestBase() {
    private val sampleAuthorization = UUID.fromString("a1b2c3d4-0000-4e5f-8a9b-0c1d2e3f4a5b")

    @Test
    fun `TC-INT-002-02 the batch, its rows and the audit`() {
        val c = company()
        val authorization = UUID.randomUUID()
        val d1 = c.today().minusDays(5)
        val d2 = c.today().minusDays(3)
        val sha = "4BE15C0D9A8E7F6C5B4A3E2D1C0B9A8F7E6D5C4B3A2F1E0D9C8B7A6F5E4D3C2B"
        val answer =
            c
                .import(
                    c.file(
                        listOf(
                            c.row(
                                "1234567-K",
                                112_000,
                                12_000,
                                series = "A1B2C3D4",
                                number = "1234567890",
                                authorization = authorization,
                                date = d1,
                                name = "Servicios de Limpieza, S.A.",
                            ),
                            c.row(
                                "7654321",
                                45_000,
                                3_915,
                                4_700,
                                series = "9F8E7D6C",
                                number = "55501",
                                date = d2,
                                name = "Combustibles del Sur",
                            ),
                        ),
                        name = "DTE-recibidos-noviembre.csv",
                        omitted = 1,
                        sha = sha,
                    ),
                ).andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
        val id = answer.read<String>("$.id")
        answer.andExpect(header().string("Location", "$BATCHES/$id"))
        assertEquals(2, answer.read<Int>("$.rowCount"))
        assertEquals(1, answer.read<Int>("$.omittedCount"))
        assertEquals(0, answer.read<Int>("$.skippedCount"))
        assertEquals(d1.toString(), answer.read<String>("$.dateFrom"))
        assertEquals(d2.toString(), answer.read<String>("$.dateTo"))
        assertEquals(157_000, answer.read<Number>("$.total").toLong())
        assertEquals(sha.lowercase(), answer.read<String>("$.fileSha256"))
        assertEquals(2, answer.read<Int>("$.import.imported"))
        assertEquals(emptyList<Int>(), answer.read<List<Int>>("$.import.skipped"))
        assertEquals(0, answer.read<Int>("$.recordedCount"))
        assertNotNull(answer.read<String>("$.importedBy.name"))

        val rows = c.rows(id)
        assertEquals("1234567K", (rows.getValue(1)["issuer"] as Map<*, *>)["nit"])
        assertEquals("7654321", (rows.getValue(2)["issuer"] as Map<*, *>)["nit"])
        assertEquals(
            listOf("PENDIENTE", "PENDIENTE"),
            c.query("SELECT status FROM dte_import_row WHERE batch_id = ? ORDER BY position", UUID.fromString(id)).map { it["status"] },
        )
        val event = auditEvents(c.tenant, "dte_import_batch.import").single()
        assertEquals("INFO", event.severity)
        assertEquals(UUID.fromString(id), event.entityId)
        val after = checkNotNull(event.after)
        listOf(
            "\"fileName\": \"DTE-recibidos-noviembre.csv\"",
            "\"fileSha256\": \"${sha.lowercase()}\"",
            "\"imported\": 2",
            "\"skipped\": 0",
            "\"omitted\": 1",
            "\"dateFrom\": \"$d1\"",
            "\"dateTo\": \"$d2\"",
            "\"total\": 157000",
        ).forEach { assertTrue(after.contains(it), "$it in $after") }
    }

    @Test
    fun `TC-INT-002-03 a DTE is imported once (BR-INT-007)`() {
        val c = company()
        val first = c.row("1234567", series = "Ab1", number = "x9", authorization = UUID.randomUUID())
        val second = c.row("7654321", series = "S2", number = "N2")
        val firstAuthorization = Regex("\"authorization\":\"([^\"]+)\"").find(first)!!.groupValues[1]
        val batch = c.imported(c.file(listOf(first, second)))

        // The same file again: every row skipped, by position, and the batch still created (A1).
        val again = c.import(c.file(listOf(first, second))).andExpect(status().isCreated)
        assertEquals(0, again.read<Int>("$.rowCount"))
        assertEquals(listOf(1, 2), again.read<List<Int>>("$.import.skipped"))
        assertNull(again.read<String?>("$.dateFrom"))
        assertNull(again.read<String?>("$.dateTo"))
        assertEquals(0, again.read<Number>("$.total").toLong())

        // The key ignores case and leading zeros.
        c
            .import(c.file(listOf(c.row("01234567", series = "AB1", number = "X9"))))
            .andExpect(status().isCreated)
            .also { assertEquals(listOf(1), it.read<List<Int>>("$.import.skipped")) }

        // A row twice in one file: one stored, the second skipped.
        val twice = c.row("9876543", series = "T1", number = "T1")
        c
            .import(c.file(listOf(twice, twice)))
            .andExpect(status().isCreated)
            .also {
                assertEquals(1, it.read<Int>("$.rowCount"))
                assertEquals(listOf(2), it.read<List<Int>>("$.import.skipped"))
            }

        // A new series and number with the first row's authorisation.
        c
            .import(c.file(listOf(c.row("1234567", series = "OTRA", number = "1", authorization = UUID.fromString(firstAuthorization)))))
            .andExpect(status().isCreated)
            .also { assertEquals(listOf(1), it.read<List<Int>>("$.import.skipped")) }

        // A discarded DTE is imported again (BR-INT-007 as revised by the user, 2026-11-28; TC-INT-006-07 too): the discarded row
        // frees it, and a new pending row holds it.
        c.discard(batch, c.rowId(batch, 2)).andExpect(status().isOk)
        c
            .import(c.file(listOf(second)))
            .andExpect(status().isCreated)
            .also {
                assertEquals(emptyList<Int>(), it.read<List<Int>>("$.import.skipped"))
                assertEquals(1, it.read<Int>("$.rowCount"))
            }
        assertEquals(
            listOf("DESCARTADA", "PENDIENTE"),
            c.query("SELECT status FROM dte_import_row WHERE issuer_nit = '7654321' ORDER BY status").map { it["status"] },
        )

        // The owner role cannot store a second row of one DTE either: the unique indexes refuse it.
        fun ownerBatchWith(row: String): String {
            val id = UUID.randomUUID()
            return c.ownerError(
                "INSERT INTO dte_import_batch (id, tenant_id, source, file_name, row_count, skipped_count, omitted_count, " +
                    "annulled_count, " +
                    "date_from, date_to, total) VALUES ('$id', '${c.tenant}', 'CSV', 'f.csv', 1, 0, 0, 0, '${c.today()}', " +
                    "'${c.today()}', 100)",
                "INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, " +
                    "dte_authorization, issue_date, sat_status, currency, total) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$id', " +
                    "1, $row, " +
                    "'${c.today()}', 'VIGENTE', 'GTQ', 100)",
            ) ?: "accepted"
        }
        val byKey = ownerBatchWith("'1234567', 'Emisor', 'FACT', 'ab1', 'X9', NULL")
        assertTrue(byKey.contains("dte_import_row_dte_uq"), byKey)
        val byAuthorization = ownerBatchWith("'1234567', 'Emisor', 'FACT', 'NUEVA', 'NUEVO', '$firstAuthorization'")
        assertTrue(byAuthorization.contains("dte_import_row_authorization_uq"), byAuthorization)
        // The live row of the re-imported DTE holds its key again: a third row of it is refused too.
        val third = ownerBatchWith("'7654321', 'Emisor', 'FACT', 's2', 'n2', NULL")
        assertTrue(third.contains("dte_import_row_dte_uq"), third)
    }

    @Test
    fun `TC-INT-002-10 a discarded DTE frees its key and its authorisation (BR-INT-007, revised 2026-11-28)`() {
        val c = company()
        val authorization = UUID.randomUUID()
        val nit = uniqueNit()
        val row = c.row(nit, series = "F1", number = "1", authorization = authorization)
        val batch = c.imported(c.file(listOf(row)))
        val first = c.rowId(batch, 1)
        c.discard(batch, first).andExpect(status().isOk)

        // By its key and by its authorisation alone (another series and number): each brings the DTE in again once.
        val again = c.imported(c.file(listOf(row)))
        val second = c.rowId(again, 1)
        c.discard(again, second).andExpect(status().isOk)
        c
            .import(
                c.file(listOf(c.row(nit, series = "F2", number = "2", authorization = authorization))),
            ).andExpect(status().isCreated)
            .also {
                assertEquals(1, it.read<Int>("$.rowCount"))
                assertEquals(emptyList<Int>(), it.read<List<Int>>("$.import.skipped"))
            }
        // The live one now holds the authorisation: a fourth import of it is skipped.
        c.import(c.file(listOf(row))).andExpect(status().isCreated).also { assertEquals(listOf(1), it.read<List<Int>>("$.import.skipped")) }
        assertEquals(
            listOf("DESCARTADA", "DESCARTADA", "PENDIENTE"),
            c.query("SELECT status FROM dte_import_row WHERE dte_authorization = ? ORDER BY status", authorization).map { it["status"] },
        )

        // The partial indexes as the owner role: a row beside discarded twins is accepted, beside a live one refused.
        fun ownerBatchWith(values: String): String? {
            val id = UUID.randomUUID()
            return c.ownerError(
                "INSERT INTO dte_import_batch (id, tenant_id, source, file_name, row_count, skipped_count, omitted_count, " +
                    "annulled_count, date_from, date_to, total) VALUES ('$id', '${c.tenant}', 'CSV', 'f.csv', 1, 0, 0, 0, " +
                    "'${c.today()}', '${c.today()}', 100)",
                "INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, " +
                    "dte_authorization, issue_date, sat_status, currency, total) VALUES ('${UUID.randomUUID()}', '${c.tenant}', " +
                    "'$id', 1, " +
                    "$values, '${c.today()}', 'VIGENTE', 'GTQ', 100)",
            )
        }
        val discardedOnly = UUID.randomUUID()
        val (b2, r2) = c.batchOf(listOf(c.row(nit, series = "G1", number = "1", authorization = discardedOnly)))
        c.discard(b2, r2[0]).andExpect(status().isOk)
        assertNull(ownerBatchWith("'$nit', 'Emisor', 'FACT', 'g1', '1', '$discardedOnly'"))
        val refused = ownerBatchWith("'$nit', 'Emisor', 'FACT', 'H9', 'H9', '$authorization'")
        assertTrue(refused!!.contains("dte_import_row_authorization_uq"), refused)
        // A discarded row stays discarded (the guard: DESCARTADA is terminal), so it can never come back into the indexes.
        val back = c.ownerError("UPDATE dte_import_row SET status = 'PENDIENTE', version = version + 1 WHERE id = '$first'")
        assertTrue(back != null && back.contains("is not a change a row makes"), back)
    }

    @Test
    fun `TC-INT-002-11 an annulment by authorisation alone reaches a stored row only under its own NIT`() {
        val c = company()
        val authorization = UUID.randomUUID()
        val nit = uniqueNit()
        val batch = c.imported(c.file(listOf(c.row(nit, series = "J1", number = "1", authorization = authorization))))
        val stored = c.rowId(batch, 1)
        val version = c.rowVersion(stored)

        // Another NIT with the stored row's authorisation, ANULADO: skipped (the authorisation index holds it), annuls nothing.
        c
            .import(c.file(listOf(c.row(uniqueNit(), series = "J9", number = "9", authorization = authorization, sat = "ANULADO"))))
            .andExpect(status().isCreated)
            .also {
                assertEquals(listOf(1), it.read<List<Int>>("$.import.skipped"))
                assertEquals(0, it.read<Int>("$.rowCount"))
                assertEquals(0, it.read<Int>("$.annulledCount"))
                assertEquals(emptyList<Any>(), it.read<List<Any>>("$.import.annulled"))
            }
        assertEquals("VIGENTE", c.query("SELECT sat_status FROM dte_import_row WHERE id = ?", stored).single()["sat_status"])
        assertEquals(version, c.rowVersion(stored))
        assertEquals(0, auditEvents(c.tenant, "dte_import_row.sat_annulled").size)

        // The same NIT with the authorisation under another series and number: the stored row is annulled.
        c
            .import(c.file(listOf(c.row(nit, series = "J8", number = "8", authorization = authorization, sat = "ANULADO"))))
            .andExpect(status().isCreated)
            .also { assertEquals(1, it.read<Int>("$.annulledCount")) }
        assertEquals("ANULADO", c.query("SELECT sat_status FROM dte_import_row WHERE id = ?", stored).single()["sat_status"])
        assertEquals(1, auditEvents(c.tenant, "dte_import_row.sat_annulled").size)
    }

    @Test
    fun `TC-INT-002-04 a later export shows an earlier DTE annulled`() {
        val c = company()
        val supplier = c.supplier()
        val nit = c.nitOf(supplier)
        val authorization = UUID.randomUUID()
        val date = c.today().minusDays(2)
        val r1 = c.row(nit, 112_000, 12_000, series = "A1", number = unique(), authorization = authorization, date = date)
        val r2 = c.row(nit, 50_000, null, series = "A1", number = unique(), date = date)
        val batch = c.imported(c.file(listOf(r1, r2)))
        val row1 = c.rowId(batch, 1)
        val row2 = c.rowId(batch, 2)
        val n1 = Regex("\"number\":\"([^\"]+)\"").find(r1)!!.groupValues[1]
        val invoice = c.invoice(supplier, "A1", n1, 112_000, date, authorization)
        c.link(row1, invoice)
        val before = c.batchVersion(batch)
        val v1 = c.rowVersion(row1)
        val v2 = c.rowVersion(row2)

        val annulled = c.file(listOf(r1.replace("\"VIGENTE\"", "\"ANULADO\""), r2.replace("\"VIGENTE\"", "\"ANULADO\"")))
        val answer = c.import(annulled).andExpect(status().isCreated)
        assertEquals(0, answer.read<Int>("$.rowCount"))
        assertEquals(2, answer.read<Int>("$.annulledCount"))
        assertEquals(listOf(1, 2), answer.read<List<Int>>("$.import.annulled[*].position"))
        assertEquals(listOf(row1.toString(), row2.toString()), answer.read<List<String>>("$.import.annulled[*].rowId"))

        val stored =
            c.query(
                "SELECT id, sat_status, sat_status_changed_at, version FROM dte_import_row WHERE batch_id = ? ORDER BY position",
                UUID.fromString(batch),
            )
        assertTrue(stored.all { it["sat_status"] == "ANULADO" && it["sat_status_changed_at"] != null })
        assertEquals(listOf(v1 + 1, v2 + 1), stored.map { (it["version"] as Number).toLong() })
        assertEquals(before + 1, c.batchVersion(batch))

        val rows = c.rows(batch)
        assertEquals("REGISTRADA", rows.getValue(1)["status"])
        assertEquals("ANULADA_SAT_REGISTRADA", rows.getValue(1)["alert"])
        assertEquals("ANULADA_SAT", rows.getValue(2)["status"])
        assertNull(rows.getValue(2)["alert"])

        val events = auditEvents(c.tenant, "dte_import_row.sat_annulled")
        assertEquals(2, events.size)
        assertTrue(events.all { it.severity == "WARNING" })
        val number = c.recorder.get("/api/v1/supplier-invoices/$invoice").read<String>("$.number")
        assertTrue(events.first { it.entityId == row1 }.after!!.contains("\"invoice\": \"$number\""))
        assertTrue(events.first { it.entityId == row2 }.after!!.contains("\"invoice\": null"))

        // A third import of the file annuls nothing again.
        c.import(annulled).andExpect(status().isCreated).also { assertEquals(0, it.read<Int>("$.annulledCount")) }
        assertEquals(2, auditEvents(c.tenant, "dte_import_row.sat_annulled").size)
    }

    @Test
    fun `TC-INT-002-05 validation`() {
        val c = company()
        val today = c.today()
        val answer =
            c
                .import(
                    c
                        .file(
                            listOf(
                                """{"issuerName":"x","dteType":"FACT","series":"A","number":"1","issueDate":"$today","satStatus":"VIGENTE","total":1}""",
                                c.row("1234567", date = today.plusDays(1)),
                                c.row("1234567", date = java.time.LocalDate.of(2025, 12, 31)),
                                c.row("1234567", total = 0, vat = null),
                                c.row("1234567", vat = 200_000),
                                c.row("1234567", vat = 100_000, idp = 20_000),
                                c.row("1234567", series = "A 1"),
                                c.row("1234567", number = "1".repeat(21)),
                                c.row("1234567", extra = "\"authorization\":\"abc\"").replace("\"authorization\":null,", ""),
                                c.row("---"),
                                c.row("1234567", sat = "PENDIENTE"),
                                c.row("1234567", extra = "\"status\":\"REGISTRADA\""),
                                c.row("1234567", name = "Emisor\\u0007"),
                                c.row("1234567", name = "Emisor\\notro"),
                                c.row("1234567", name = "Emisor\\u0085"),
                                c.row("1234567", name = "E".repeat(201)),
                                c.row("12345678901234"),
                                c.row("5"),
                                c.row("K123"),
                                c.row("1234567", type = "ÉFACT"),
                                c.row("1234567", type = "F"),
                                c.row("1234567", currency = "GTÑ"),
                                c.row("1234567").replace("\"total\":112000", "\"total\":12.5"),
                            ),
                        ).replace("\"source\":\"CSV\"", "\"source\":\"XLS\"")
                        .replace("\"omittedRows\":0", "\"omittedRows\":-1"),
                ).expectError(400, "VALIDATION_FAILED")
        val errors = answer.fieldErrors()
        listOf(
            "source" to "NOT_ALLOWED_VALUE",
            "omittedRows" to "OUT_OF_RANGE",
            "rows[0].issuerNit" to "REQUIRED",
            "rows[1].issueDate" to "OUT_OF_RANGE",
            "rows[2].issueDate" to "OUT_OF_RANGE",
            "rows[3].total" to "OUT_OF_RANGE",
            "rows[4].vat" to "OUT_OF_RANGE",
            "rows[5].idp" to "OUT_OF_RANGE",
            "rows[6].series" to "INVALID_FORMAT",
            "rows[7].number" to "TOO_LONG",
            "rows[8].authorization" to "INVALID_FORMAT",
            "rows[9].issuerNit" to "INVALID_FORMAT",
            "rows[10].satStatus" to "NOT_ALLOWED_VALUE",
            "rows[11].status" to "UNKNOWN_FIELD",
            "rows[12].issuerName" to "INVALID_FORMAT",
            "rows[13].issuerName" to "INVALID_FORMAT",
            "rows[14].issuerName" to "INVALID_FORMAT",
            "rows[15].issuerName" to "TOO_LONG",
            "rows[16].issuerNit" to "INVALID_FORMAT",
            "rows[17].issuerNit" to "INVALID_FORMAT",
            "rows[18].issuerNit" to "INVALID_FORMAT",
            "rows[19].dteType" to "INVALID_FORMAT",
            "rows[20].dteType" to "INVALID_FORMAT",
            "rows[21].currency" to "INVALID_FORMAT",
            "rows[22].total" to "INVALID_FORMAT",
        ).forEach { assertTrue(it in errors, "$it in $errors") }
        val params = answer.read<List<Map<String, Any?>>>("$.fieldErrors")
        assertEquals(today.toString(), (params.first { it["field"] == "rows[1].issueDate" }["params"] as Map<*, *>)["max"])
        assertEquals("2026-01-01", (params.first { it["field"] == "rows[2].issueDate" }["params"] as Map<*, *>)["min"])

        // The file's limits: no row, 2 001 rows, a file name of two lines or with a tab, too many omitted rows, a short hash.
        c
            .import(
                c.file(emptyList()),
            ).expectError(400, "VALIDATION_FAILED")
            .also { assertTrue("rows" to "OUT_OF_RANGE" in it.fieldErrors()) }
        c
            .import(c.file(List(2001) { c.row("1234567") }))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertTrue("rows" to "OUT_OF_RANGE" in it.fieldErrors()) }
        c.import(c.file(listOf(c.row("1234567")), name = "a\\nb.csv")).expectError(400, "VALIDATION_FAILED")
        c.import(c.file(listOf(c.row("1234567")), name = "a\\tb.csv")).expectError(400, "VALIDATION_FAILED")
        c.import(c.file(listOf(c.row("1234567")), omitted = 1_000_001)).expectError(400, "VALIDATION_FAILED")
        c.import(c.file(listOf(c.row("1234567")), sha = "abc")).expectError(400, "VALIDATION_FAILED")
        c.import("""{"source":"CSV","rows":[]}""").expectError(400, "VALIDATION_FAILED").also {
            assertTrue("fileName" to "REQUIRED" in it.fieldErrors())
        }
        // E5: a body over the platform's 1 MB is refused before it is read (2 000 rows of the longest names, and some).
        c
            .import(
                c.file(
                    List(2000) {
                        c.row("1234567", name = "Ñ".repeat(200), series = "S".repeat(20), number = "N".repeat(20))
                    },
                    name = "x".repeat(200_000),
                ),
            ).expectError(413, "PAYLOAD_TOO_LARGE")
        assertTrue(c.query("SELECT id FROM dte_import_batch").isEmpty(), "nothing saved")

        // The edges the columns accept: a tab inside the name, the NIT of 13 characters, a lower-case type and currency.
        val ok =
            c
                .import(c.file(listOf(c.row("123456789012k", name = "Emisor\\tUno", type = "fcam", currency = "gtq"))))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val stored =
            c
                .query(
                    "SELECT issuer_nit, issuer_name, dte_type, currency FROM dte_import_row WHERE batch_id = ?",
                    UUID.fromString(ok),
                ).single()
        assertEquals("123456789012K", stored["issuer_nit"])
        assertEquals("Emisor\tUno", stored["issuer_name"])
        assertEquals("FCAM", stored["dte_type"])
        assertEquals("GTQ", stored["currency"])

        // Texts that look like array syntax travel through the rows' text arrays as they are (db-reviewer 2026-11-27, INFO 2).
        val odd = listOf("NULL", "null", "{x}", "a,b \\\"q\\\"", "x\\\\y")
        val oddBatch =
            c
                .import(c.file(odd.map { c.row(uniqueNit(), name = it) }))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        assertEquals(
            listOf("NULL", "null", "{x}", "a,b \"q\"", "x\\y"),
            c
                .query(
                    "SELECT issuer_name FROM dte_import_row WHERE batch_id = ? ORDER BY position",
                    UUID.fromString(oddBatch),
                ).map { it["issuer_name"] },
        )
    }

    @Test
    fun `TC-INT-002-06 idempotent replay`() {
        val c = company()
        val body = c.file(listOf(c.row("1234567")))
        val k = key()
        val first = c.import(body, key = k).andExpect(status().isCreated).read<String>("$.id")
        val second = c.import(body, key = k).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, second)
        c.import(c.file(listOf(c.row("7654321"))), key = k).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        c
            .import(body, key = emptyMap())
            .expectError(400, "VALIDATION_FAILED")
            .also { assertTrue(it.fieldErrors().any { (field, _) -> field == "Idempotency-Key" }, it.fieldErrors().toString()) }
        assertEquals(1, c.query("SELECT id FROM dte_import_batch").size)
        assertEquals(1, auditEvents(c.tenant, "dte_import_batch.import").size)
    }

    @Test
    fun `TC-INT-002-07 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val row = a.row("1234567", series = "ISO", number = "1")
        a.imported(a.file(listOf(row)))
        val inB = b.import(b.file(listOf(row))).andExpect(status().isCreated)
        assertEquals(1, inB.read<Int>("$.rowCount"))
        a.import(a.file(listOf(row)), by = a.auditor).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(CREATE, it.read<String>("$.params.permission"))
        }
        assertEquals(1, a.query("SELECT id FROM dte_import_row").size)
        assertEquals(1, a.query("SELECT id FROM dte_import_batch").size)
    }

    @Test
    fun `TC-INT-002-08 two imports at once`() {
        val c = company()
        val other = signedIn(c.tenant, READ, CREATE)
        repeat(5) {
            val rows = List(30) { c.row(uniqueNit()) }
            val left = c.file(rows.subList(0, 20))
            val right = c.file(rows.subList(10, 30))
            val pool = Executors.newFixedThreadPool(2)
            val answers =
                try {
                    pool
                        .invokeAll(
                            listOf(
                                Callable { c.import(left).andReturn().response },
                                Callable { c.import(right, by = other).andReturn().response },
                            ),
                        ).map { it.get(60, TimeUnit.SECONDS) }
                } finally {
                    pool.shutdown()
                }
            answers.forEach { assertEquals(201, it.status, it.contentAsString) }
            val parsed =
                answers.map {
                    com.jayway.jsonpath.JsonPath
                        .parse(it.contentAsString)
                }
            // Each DTE stored once; the later batch skipped exactly the ten rows the first stored of its file.
            assertEquals(30, parsed.sumOf { it.read<Int>("$.rowCount") })
            assertEquals(10, parsed.sumOf { it.read<Int>("$.skippedCount") })
            assertTrue(parsed.any { it.read<Int>("$.rowCount") == 20 } && parsed.any { it.read<Int>("$.rowCount") == 10 })
        }
        assertEquals(150, c.query("SELECT id FROM dte_import_row").size)
    }

    @Test
    fun `TC-INT-002-09 the database keeps the batch and its rows`() {
        val c = company()
        val supplier = c.supplier()
        val nit = c.nitOf(supplier)
        val date = c.today().minusDays(1)
        val batch =
            c.imported(
                c.file(listOf(c.row(nit, series = "G1", number = "1", date = date), c.row(nit, series = "G1", number = "2", date = date))),
            )
        val row = c.rowId(batch, 1)
        val other = c.rowId(batch, 2)

        fun refused(
            expected: String,
            vararg sql: String,
        ) {
            val message = c.ownerAttempt(*sql)
            assertTrue(message?.contains(expected) == true, "$expected in $message")
        }
        refused("a batch is written once", "UPDATE dte_import_batch SET file_name = 'otro.csv', version = version + 1 WHERE id = '$batch'")
        refused("a batch is written once", "UPDATE dte_import_batch SET row_count = 1, version = version + 1 WHERE id = '$batch'")
        refused("version goes up by one", "UPDATE dte_import_batch SET updated_at = now() WHERE id = '$batch'")
        refused(
            "a row enters only the batch its own import inserts",
            "INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, " +
                "issue_date, " +
                "sat_status, currency, total) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$batch', 3, '$nit', 'E', 'FACT', 'G1', " +
                "'3', " +
                "'$date', 'VIGENTE', 'GTQ', 100)",
        )
        listOf("total = 1", "issuer_nit = '99999'", "series = 'OTRA'", "issue_date = issue_date - 1", "position = 9").forEach {
            refused("is never edited", "UPDATE dte_import_row SET $it, version = version + 1 WHERE id = '$row'")
        }
        refused("version goes up by one", "UPDATE dte_import_row SET updated_at = now() WHERE id = '$row'")
        c.owner(
            "UPDATE dte_import_row SET sat_status = 'ANULADO', sat_status_changed_at = now(), version = version + 1 WHERE id = '$other'",
        )
        refused(
            "goes only from VIGENTE to ANULADO",
            "UPDATE dte_import_row SET sat_status = 'VIGENTE', version = version + 1 WHERE id = '$other'",
        )
        refused(
            "changes only with it",
            "UPDATE dte_import_row SET sat_status_changed_at = now() - interval '1 day', version = version + 1 WHERE id = '$other'",
        )
        refused("dte_import_row_discarded_ck", "UPDATE dte_import_row SET status = 'DESCARTADA', version = version + 1 WHERE id = '$row'")
        // A DTE annulled in SAT is never recorded (BR-INT-004), whoever links it.
        val n2 = c.invoice(supplier, "G1", "2", date = date)
        refused(
            "never recorded",
            "UPDATE dte_import_row SET status = 'REGISTRADA', invoice_id = '$n2', recorded_at = now(), recorded_by = " +
                "'${UUID.randomUUID()}', version = version + 1 WHERE id = '$other'",
        )
        // The row and its invoice agree at commit: an invoice of another number is refused (the deferred check).
        val mismatch =
            c.ownerError(
                "UPDATE dte_import_row SET status = 'REGISTRADA', invoice_id = '$n2', recorded_at = now(), " +
                    "recorded_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$row'",
            )
        assertTrue(mismatch?.contains("a row names a live invoice of its own DTE") == true, mismatch)
        c.discard(batch, row).andExpect(status().isOk)
        refused(
            "is not a change a row makes",
            "UPDATE dte_import_row SET status = 'PENDIENTE', discard_reason = NULL, discarded_at = NULL, discarded_by = NULL, version " +
                "= version + 1 WHERE id = '$row'",
        )
        refused(
            "the record and the discard change only with the row's status",
            "UPDATE dte_import_row SET discard_reason = 'Otro motivo', version = version + 1 WHERE id = '$row'",
        )
        refused("a row is never deleted", "DELETE FROM dte_import_row WHERE id = '$row'")
        refused("a row is never deleted", "DELETE FROM dte_import_batch WHERE id = '$batch'")
        // Since slice 17-rest the lines reference the rows, so a plain TRUNCATE of the rows is refused for them first; both at once
        // reach the guards.
        refused("never truncated", "TRUNCATE dte_import_row, dte_import_row_line")

        // The batch's commit-time check: its figures are its rows'.
        val id = UUID.randomUUID()
        val wrong =
            c.ownerError(
                "INSERT INTO dte_import_batch (id, tenant_id, source, file_name, row_count, skipped_count, omitted_count, " +
                    "annulled_count, " +
                    "date_from, date_to, total) VALUES ('$id', '${c.tenant}', 'CSV', 'f.csv', 1, 0, 0, 0, '$date', '$date', 999)",
                "INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, " +
                    "issue_date, " +
                    "sat_status, currency, total) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$id', 1, '$nit', 'E', 'FACT', 'G9', " +
                    "'1', " +
                    "'$date', 'VIGENTE', 'GTQ', 100)",
            )
        assertTrue(wrong?.contains("are those of its rows") == true, wrong)

        // The application role holds no delete, and updates only the record's, the discard's and SAT's columns (the record's since
        // stage 2, V20261128100000__int_dte_record): the DTE as the file gave it is never written after its insert.
        val grants =
            c
                .query(
                    "SELECT privilege_type, column_name FROM information_schema.column_privileges WHERE grantee = 'bba_app' " +
                        "AND table_name = 'dte_import_row' AND privilege_type = 'UPDATE' ORDER BY column_name",
                ).map { it["column_name"] }
        assertEquals(
            listOf(
                "discard_reason",
                "discarded_at",
                "discarded_by",
                "invoice_id",
                "line_count",
                "receiver_nit",
                "recorded_at",
                "recorded_by",
                "sat_status",
                "sat_status_changed_at",
                "status",
                "updated_at",
                "updated_by",
                "version",
            ),
            grants,
        )
        assertTrue(
            c
                .query(
                    "SELECT 1 FROM information_schema.table_privileges WHERE grantee = 'bba_app' AND table_name LIKE 'dte_import_%' " +
                        "AND privilege_type = 'DELETE'",
                ).isEmpty(),
        )
    }
}
