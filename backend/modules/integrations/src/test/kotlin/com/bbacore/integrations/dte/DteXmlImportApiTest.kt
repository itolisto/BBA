package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** A line of an XML row's body (BR-INT-009). */
internal fun xmlLine(
    total: Long,
    kind: String = "B",
    description: String = "ACEITE VEGETAL 1 LT",
    quantity: Long = 1_000,
    unit: String = "UNI",
    vat: Long = 0,
    idp: Long = 0,
): String =
    """{"description":"$description","unit":"$unit","kind":"$kind","quantity":$quantity,"total":$total,"vat":$vat,"idp":$idp,""" +
        """"otherTax":0}"""

/** A row of an XML load: [row]'s fields with its receiver and its lines. */
internal fun xmlRow(
    row: String,
    lines: List<String>,
    receiver: String? = null,
): String {
    val receiverField = receiver?.let { """"receiverNit":"$it",""" } ?: ""
    return row.dropLast(1) + ",$receiverField\"lines\":[${lines.joinToString(",")}]}"
}

/** An XML load's body, one file per row (BR-INT-009): the first file's name followed by "+ N más". */
internal fun xmlFile(rows: List<String>): String {
    val files = rows.indices.map { """{"name":"DTE-$it.xml","sha256":"${"%064x".format(it + 1)}"}""" }
    val name = "DTE-0.xml" + if (rows.size > 1) " + ${rows.size - 1} más" else ""
    return """{"source":"XML","fileName":"$name","files":[${files.joinToString(",")}],"rows":[${rows.joinToString(",")}]}"""
}

/** UC-INT-002 revision 17-rest (XML with lines, A4, A5, E6), UC-INT-003 revision 17-rest and UC-INT-011 before the map (stage 3). */
class DteXmlImportApiTest : DteTestBase() {
    @Test
    fun `TC-INT-002-12 an XML load with lines (revision 17-rest, BR-INT-009)`() {
        val c = company()
        val nit = c.nitOf(c.supplier())
        val first = c.row(nit, total = 112_000, vat = 12_000)
        val second = c.row(nit, total = 5_000, vat = 536)
        val answer =
            c
                .import(
                    xmlFile(
                        listOf(
                            xmlRow(
                                first,
                                listOf(xmlLine(57_600), xmlLine(48_800, description = "AZUCAR 1 LB"), xmlLine(5_600, kind = "S")),
                                receiver = "1234567-k",
                            ),
                            xmlRow(second, listOf(xmlLine(4_999)), receiver = "1234567K"),
                        ),
                    ),
                ).andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        assertEquals("XML", answer.read<String>("$.source"))
        assertNull(answer.read<String?>("$.fileSha256"))
        assertEquals(4, answer.read<Int>("$.lineCount"))
        assertEquals(0, answer.read<Int>("$.attachedCount"))
        assertEquals("DTE-0.xml + 1 más", answer.read<String>("$.fileName"))
        val rows = c.rows(id)
        assertEquals(3, rows.getValue(1)["lineCount"])
        assertEquals(1, rows.getValue(2)["lineCount"])
        assertEquals("1234567K", rows.getValue(1)["receiverNit"])
        val lines =
            c.query(
                "SELECT line_no, kind, total FROM dte_import_row_line WHERE row_id = ? ORDER BY line_no",
                c.rowId(id, 1),
            )
        assertEquals(listOf("B", "B", "S"), lines.map { it["kind"] })
        assertEquals(listOf(57_600L, 48_800L, 5_600L), lines.map { (it["total"] as Number).toLong() })
        val after = checkNotNull(auditEvents(c.tenant, "dte_import_batch.import").single().after)
        listOf(
            "\"source\": \"XML\"",
            "\"name\": \"DTE-0.xml\"",
            "\"name\": \"DTE-1.xml\"",
            "\"sha256\": \"${"%064x".format(2)}\"",
            "\"lineCount\": 4",
        ).forEach { assertTrue(after.contains(it), "$it in $after") }
    }

    @Test
    fun `TC-INT-002-13 the lines' checks (E2, E6)`() {
        val c = company()
        val nit = c.nitOf(c.supplier())
        val ok = xmlRow(c.row(nit, total = 1_000, vat = 0), listOf(xmlLine(1_000)))

        // Lines on a CSV load.
        c
            .import(c.file(listOf(xmlRow(c.row(nit, total = 1_000, vat = 0), listOf(xmlLine(1_000))))))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertTrue(("rows[0].lines" to "NOT_ALLOWED_VALUE") in it.fieldErrors(), "${it.fieldErrors()}") }
        // The SHA-256 with XML; a kind X; 201 lines on a row.
        val many = (1..201).map { xmlLine(5) }
        c
            .import(
                xmlFile(
                    listOf(
                        ok,
                        xmlRow(c.row(nit, total = 1_000, vat = 0), listOf(xmlLine(1_000, kind = "X"))),
                        xmlRow(c.row(nit, total = 1_005, vat = 0), many),
                    ),
                ).replace("\"source\":\"XML\",", "\"source\":\"XML\",\"fileSha256\":\"${"a".repeat(64)}\","),
            ).expectError(400, "VALIDATION_FAILED")
            .also {
                val errors = it.fieldErrors()
                assertTrue(("fileSha256" to "NOT_ALLOWED_VALUE") in errors, "$errors")
                assertTrue(("rows[1].lines[0].kind" to "NOT_ALLOWED_VALUE") in errors, "$errors")
                assertTrue(("rows[2].lines" to "OUT_OF_RANGE") in errors, "$errors")
            }
        // 201 rows on an XML load.
        c
            .import(xmlFile((1..201).map { xmlRow(c.row(nit, total = 1_000, vat = 0), listOf(xmlLine(1_000))) }))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertTrue(("rows" to "OUT_OF_RANGE") in it.fieldErrors(), "${it.fieldErrors()}") }
        // A load of 2 001 lines: 11 rows of 182.
        c
            .import(xmlFile((1..11).map { xmlRow(c.row(nit, total = 182, vat = 0), (1..182).map { xmlLine(1) }) }))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("rows" to "OUT_OF_RANGE"), it.fieldErrors()) }
        // Lines two cents short of the total.
        c
            .import(xmlFile(listOf(ok, xmlRow(c.row(nit, total = 1_000, vat = 0), listOf(xmlLine(600), xmlLine(398))))))
            .expectError(422, "INT_DTE_LINES_MISMATCH")
            .also {
                assertEquals(2, it.read<Int>("$.params.row"))
                assertEquals(1_000, it.read<Number>("$.params.expected").toInt())
                assertEquals(998, it.read<Number>("$.params.actual").toInt())
            }
        // One cent short is within the tolerance.
        c.import(xmlFile(listOf(xmlRow(c.row(nit, total = 1_000, vat = 0), listOf(xmlLine(999)))))).andExpect(status().isCreated)
        assertEquals(1L, (c.query("SELECT count(*) AS n FROM dte_import_batch").single()["n"] as Number).toLong())
    }

    @Test
    fun `TC-INT-002-14 lines attached to a stored row (A4) and a conflict (A5)`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val date = c.today().minusDays(2)
        val d1 = c.row(nit, series = "X1", number = "1", date = date)
        val d2 = c.row(nit, series = "X1", number = "2", date = date)
        val d3 = c.row(nit, series = "X1", number = "3", date = date)
        val csv = c.imported(c.file(listOf(d1, d2, d3)))
        val r1 = c.rowId(csv, 1)
        val r2 = c.rowId(csv, 2)
        val r3 = c.rowId(csv, 3)
        c.link(r3, c.invoice(s, "X1", "3", date = date))
        val csvVersion = c.batchVersion(csv)
        val r1Version = c.rowVersion(r1)

        val answer =
            c
                .import(
                    xmlFile(
                        listOf(
                            xmlRow(d1, listOf(xmlLine(100_000), xmlLine(12_000, kind = "S")), receiver = "1234567K"),
                            xmlRow(d2.replace("\"total\":112000", "\"total\":113000"), listOf(xmlLine(113_000))),
                            xmlRow(d3, listOf(xmlLine(112_000))),
                        ),
                    ),
                ).andExpect(status().isCreated)
        assertEquals(0, answer.read<Int>("$.rowCount"))
        assertEquals(3, answer.read<Int>("$.skippedCount"))
        assertEquals(2, answer.read<Int>("$.lineCount"))
        assertEquals(1, answer.read<Int>("$.attachedCount"))
        assertEquals(listOf(1, 2, 3), answer.read<List<Int>>("$.import.skipped"))
        assertEquals(listOf(r1.toString()), answer.read<List<String>>("$.import.attached[*].rowId"))
        assertEquals(listOf(csv), answer.read<List<String>>("$.import.attached[*].batchId"))
        assertEquals(listOf(r2.toString()), answer.read<List<String>>("$.import.conflicts[*].rowId"))
        assertEquals(listOf("total"), answer.read<List<String>>("$.import.conflicts[0].fields"))

        val rows = c.rows(csv)
        assertEquals(2, rows.getValue(1)["lineCount"])
        assertEquals("1234567K", rows.getValue(1)["receiverNit"])
        assertEquals(0, rows.getValue(2)["lineCount"])
        assertEquals(0, rows.getValue(3)["lineCount"])
        assertEquals(r1Version + 1, c.rowVersion(r1))
        assertEquals(csvVersion + 1, c.batchVersion(csv))
        assertEquals(
            0L,
            (c.query("SELECT count(*) AS n FROM dte_import_row_line WHERE row_id IN (?, ?)", r2, r3).single()["n"] as Number).toLong(),
        )

        // A second XML of D1 skips it: it has lines now.
        val again = c.import(xmlFile(listOf(xmlRow(d1, listOf(xmlLine(112_000)))))).andExpect(status().isCreated)
        assertEquals(emptyList<String>(), again.read<List<String>>("$.import.attached"))
        assertEquals(0, again.read<Int>("$.lineCount"))
        assertEquals(2, c.rows(csv).getValue(1)["lineCount"])
    }

    @Test
    fun `TC-INT-002-15 the database keeps the lines (BR-INT-009)`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val date = c.today().minusDays(1)
        val xml =
            c.imported(
                xmlFile(
                    listOf(
                        xmlRow(c.row(nit, total = 300, vat = 0, date = date), (1..3).map { xmlLine(100) }, receiver = "1234567K"),
                    ),
                ),
            )
        val withLines = c.rowId(xml, 1)
        val csv = c.imported(c.file(listOf(c.row(nit, total = 300, vat = 0, series = "Y1", number = "1", date = date))))
        val without = c.rowId(csv, 1)

        fun refused(
            expected: String,
            vararg sql: String,
        ) {
            val message = c.ownerAttempt(*sql)
            assertTrue(message?.contains(expected) == true, "$expected in $message")
        }

        fun line(
            row: UUID,
            number: Int,
            total: Long,
        ) = "INSERT INTO dte_import_row_line (tenant_id, row_id, line_no, description, unit, kind, quantity, total, vat, idp, " +
            "other_tax) VALUES ('${c.tenant}', '$row', $number, 'L', 'UNI', 'B', 1000, $total, 0, 0, 0)"
        refused("a line enters only a pending row its own import writes", line(without, 1, 300))
        refused("a line enters only a pending row its own import writes", line(withLines, 4, 1))
        refused("never change", "UPDATE dte_import_row_line SET total = 1 WHERE row_id = '$withLines'")
        refused("never deleted", "DELETE FROM dte_import_row_line WHERE row_id = '$withLines'")
        refused("never truncated", "TRUNCATE dte_import_row_line")
        refused(
            "is given its lines once",
            "UPDATE dte_import_row SET line_count = 2, version = version + 1 WHERE id = '$withLines'",
        )
        refused(
            "is given its lines once",
            "UPDATE dte_import_row SET receiver_nit = '7654321', version = version + 1 WHERE id = '$withLines'",
        )
        // A row not pending: discarded.
        c.discard(csv, without).andExpect(status().isOk)
        refused(
            "is given its lines once",
            "UPDATE dte_import_row SET line_count = 1, version = version + 1 WHERE id = '$without'",
        )
        // A row whose lines add to its total less 2 cents, at commit.
        val batch = UUID.randomUUID()
        val row = UUID.randomUUID()
        val short =
            c.ownerError(
                "INSERT INTO dte_import_batch (id, tenant_id, source, file_name, line_count, row_count, skipped_count, omitted_count, " +
                    "annulled_count, date_from, date_to, total) VALUES ('$batch', '${c.tenant}', 'XML', 'f.xml', 1, 1, 0, 0, 0, " +
                    "'$date', '$date', 100)",
                "INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, " +
                    "issue_date, sat_status, currency, total, line_count) VALUES ('$row', '${c.tenant}', '$batch', 1, '$nit', 'E', " +
                    "'FACT', 'Y9', '1', '$date', 'VIGENTE', 'GTQ', 100, 1)",
                line(row, 1, 98),
            )
        assertTrue(short?.contains("adding to its total within one cent") == true, short)
        // A stored row given lines without its batch's version raised (no import), at commit.
        val other = c.imported(c.file(listOf(c.row(nit, total = 300, vat = 0, series = "Y2", number = "1", date = date))))
        val pending = c.rowId(other, 1)
        val loose =
            c.ownerError(
                "UPDATE dte_import_row SET line_count = 1, version = version + 1 WHERE id = '$pending'",
                line(pending, 1, 300),
            )
        assertTrue(loose?.contains("raises its batch's version") == true, loose)
        // The batch's line count holds its rows' lines.
        val wrongBatch = UUID.randomUUID()
        val wrongRow = UUID.randomUUID()
        val count =
            c.ownerError(
                "INSERT INTO dte_import_batch (id, tenant_id, source, file_name, line_count, row_count, skipped_count, omitted_count, " +
                    "annulled_count, date_from, date_to, total) VALUES ('$wrongBatch', '${c.tenant}', 'XML', 'f.xml', 2, 1, 0, 0, 0, " +
                    "'$date', '$date', 100)",
                "INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, " +
                    "issue_date, sat_status, currency, total, line_count) VALUES ('$wrongRow', '${c.tenant}', '$wrongBatch', 1, '$nit', " +
                    "'E', 'FACT', 'Y9', '2', '$date', 'VIGENTE', 'GTQ', 100, 1)",
                line(wrongRow, 1, 100),
            )
        assertTrue(count?.contains("its line count holds the lines") == true, count)
        // Nothing of the refusals stayed.
        assertEquals(3, (c.query("SELECT line_count FROM dte_import_row WHERE id = ?", withLines).single()["line_count"] as Number).toInt())
        assertEquals(0, (c.query("SELECT line_count FROM dte_import_row WHERE id = ?", pending).single()["line_count"] as Number).toInt())
    }

    @Test
    fun `TC-INT-003-16 the receiver and the lines (revision 17-rest)`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val companyNit = "4455667"
        c.owner(
            "INSERT INTO company_profile (id, tenant_id, legal_name, nit, fiscal_address) VALUES ('${UUID.randomUUID()}', " +
                "'${c.tenant}', 'Empresa, S.A.', '$companyNit', 'Ciudad')",
        )
        val batch =
            c.imported(
                xmlFile(
                    listOf(
                        xmlRow(c.row(nit), listOf(xmlLine(112_000)), receiver = companyNit),
                        xmlRow(c.row(nit), listOf(xmlLine(112_000)), receiver = "7654321"),
                        xmlRow(c.row(nit), listOf(xmlLine(112_000))),
                    ),
                ),
            )

        fun issues(row: Map<String, Any?>) = (row["issues"] as List<*>).map { it as Map<*, *> }
        val rows = c.rows(batch)
        val first = rows.getValue(1)
        assertEquals("LISTA", first["status"])
        assertEquals(false, first["bulkReady"])
        assertEquals(listOf(mapOf("count" to 1)), issues(first).filter { it["code"] == "LINES_PRESENT" }.map { it["params"] })
        assertEquals(1, first["lineCount"])
        assertEquals(companyNit, first["receiverNit"])
        val second = rows.getValue(2)
        assertEquals("EXCEPCION", second["status"])
        assertEquals(
            listOf(mapOf("receiverNit" to "7654321")),
            issues(second).filter { it["code"] == "RECEIVER_NOT_COMPANY" }.map { it["params"] },
        )
        val third = rows.getValue(3)
        assertEquals("LISTA", third["status"])
        assertNull(third["receiverNit"])
        // A reader with `dte_import.read` only sees the receiver's issue and its params (the file's own fact).
        val reader = signedIn(c.tenant, READ)
        val seen = c.rows(batch, reader).getValue(2)
        assertEquals(
            listOf(mapOf("receiverNit" to "7654321")),
            issues(seen).filter { it["code"] == "RECEIVER_NOT_COMPANY" }.map { it["params"] },
        )
        // A row with lines is never recorded in bulk.
        c.bulk(batch, listOf(c.rowId(batch, 1))).expectError(409, "INT_ROW_NOT_READY").also {
            assertTrue("LINES_PRESENT" in it.read<List<String>>("$.params.issues"))
        }
        // With no company NIT, nothing is compared.
        c.owner("DELETE FROM company_profile WHERE tenant_id = '${c.tenant}'")
        assertEquals("LISTA", c.rows(batch).getValue(2)["status"])
    }

    @Test
    fun `TC-INT-011-02 a row with no lines, and a goods line with no equivalence`() {
        val c = company()
        val nit = c.nitOf(c.supplier())
        val csv = c.imported(c.file(listOf(c.row(nit))))
        val reader = signedIn(c.tenant, READ, "product.read")
        val empty = reader.get("$BATCHES/$csv/rows/${c.rowId(csv, 1)}/lines").andExpect(status().isOk)
        assertEquals(emptyList<Any>(), empty.read<List<Any>>("$.items"))
        assertEquals(0, empty.read<Int>("$.lineCount"))
        val xml =
            c.imported(
                xmlFile(
                    listOf(xmlRow(c.row(nit, total = 1_000, vat = 0), listOf(xmlLine(600, quantity = 2_000), xmlLine(400, kind = "S")))),
                ),
            )
        val row = c.rowId(xml, 1)
        val answer = reader.get("$BATCHES/$xml/rows/$row/lines").andExpect(status().isOk)
        assertEquals(row.toString(), answer.read<String>("$.rowId"))
        assertEquals(nit, answer.read<String>("$.issuerNit"))
        assertEquals(2, answer.read<Int>("$.lineCount"))
        assertEquals(listOf(1, 2), answer.read<List<Int>>("$.items[*].lineNo"))
        assertEquals(listOf("NO_MAP", "SERVICE_LINE"), answer.read<List<String>>("$.items[*].issue.code"))
        assertEquals(2_000, answer.read<Number>("$.items[0].quantity").toInt())
        assertNull(answer.read<Any?>("$.items[0].map"))
        assertNull(answer.read<Any?>("$.items[0].resolved"))
    }

    @Test
    fun `TC-INT-011-03 permissions, parameters and tenants`() {
        val a = company()
        val b = company()
        val nit = a.nitOf(a.supplier())
        val xml = a.imported(xmlFile(listOf(xmlRow(a.row(nit, total = 1_000, vat = 0), listOf(xmlLine(1_000))))))
        val row = a.rowId(xml, 1)
        val path = "$BATCHES/$xml/rows/$row/lines"
        signedIn(a.tenant, READ).get(path).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals("product.read", it.read<String>("$.params.permission"))
        }
        val reader = signedIn(a.tenant, READ, "product.read")
        reader.get(path, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
        signedIn(b.tenant, READ, "product.read").get(path).expectError(404, "RESOURCE_NOT_FOUND")
        reader.get("$BATCHES/${UUID.randomUUID()}/rows/$row/lines").expectError(404, "RESOURCE_NOT_FOUND")
        reader.get("$BATCHES/$xml/rows/no-uuid/lines").expectError(404, "RESOURCE_NOT_FOUND")
        // Tenant B's equivalence of A's very key is never seen by A (stage 4).
        signedIn(b.tenant, READ, CREATE, "product.read")
            .put(ITEM_MAP, mapBody(nit, b.product(), description = "ACEITE VEGETAL 1 LT", unit = "UNI", factor = "1"), "\"0\"")
            .andExpect(status().isOk)
        val answer = reader.get(path).andExpect(status().isOk)
        assertNull(answer.read<Any?>("$.items[0].map"))
        assertEquals("NO_MAP", answer.read<String>("$.items[0].issue.code"))
    }
}
