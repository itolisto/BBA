package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-INT-005: record the ready rows in bulk as one-line expense invoices (BR-INT-005; increment 10b, stage 2). */
class DteBulkRecordApiTest : DteTestBase() {
    @Test
    fun `TC-INT-005-02 each row becomes a one-line expense invoice`() {
        val c = company()
        val general = c.supplier(costCenter = c.cc, name = "Limpiezas del Valle, S.A.")
        val small = c.supplier(vatRegime = "PEQUENO")
        val d1 = c.today().minusDays(3)
        val d2 = c.today().minusDays(2)
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(general), series = "B2", number = "1", date = d1, name = "Limpiezas\\tdel Valle, S.A."),
                    c.row(c.nitOf(general), series = "B2", number = "2", date = d2, total = 56_000, vat = 6_000),
                    c.row(c.nitOf(small), series = "B2", number = "3", date = d1, type = "FPEQ", total = 30_000, vat = 0),
                ),
            )
        val version = c.batchVersion(batch)
        val answer = c.bulk(batch, rows).andExpect(status().isOk).andExpect(header().string("ETag", "\"${version + 1}\""))
        assertEquals((version + 1).toInt(), answer.read<Int>("$.version"))
        val recorded = answer.read<List<Map<String, Any?>>>("$.recorded")
        assertEquals(rows.map { it.toString() }, recorded.map { it["rowId"] })
        assertEquals(listOf(1, 2, 3), recorded.map { it["position"] })
        // Numbers in row order.
        assertEquals((1..3).map { "CMP-${d1.year}-${"%06d".format(it)}" }, recorded.map { (it["invoice"] as Map<*, *>)["number"] })
        val expected = listOf(Triple(112_000L, 12_000L, d1), Triple(56_000L, 6_000L, d2), Triple(30_000L, 0L, d1))
        recorded.forEachIndexed { index, r ->
            val invoice = c.invoiceJson((r["invoice"] as Map<*, *>)["id"]!!)
            val (total, vat, date) = expected[index]
            assertEquals("CONTABILIZADA", invoice.read<String>("$.status"))
            assertEquals(total, invoice.read<Number>("$.total").toLong())
            assertEquals(vat, invoice.read<Number>("$.vat").toLong())
            assertEquals(index < 2, invoice.read<Boolean>("$.vatCredit"))
            assertEquals(date.toString(), invoice.read<String>("$.invoiceDate"))
            assertEquals(c.b1.toString(), invoice.read<String>("$.branch.id"))
            assertEquals(if (index < 2) c.cc.toString() else null, invoice.read<Map<String, Any?>?>("$.costCenter")?.get("id"))
            assertEquals(null, invoice.read<Any?>("$.purchaseOrder"))
            val lines = invoice.read<List<Map<String, Any?>>>("$.lines")
            assertEquals(1, lines.size)
            assertEquals("GASTO", lines[0]["kind"])
            assertEquals(1000, lines[0]["quantity"])
            assertEquals(total, (lines[0]["unitPrice"] as Number).toLong())
            assertEquals(DteCodes.EXPENSE, (lines[0]["account"] as Map<*, *>)["code"])
            // One IVA line on the entries that claim it: expense, IVA and payables, or expense and payables.
            val entryLines =
                c.query(
                    "SELECT count(*) AS n FROM journal_entry_line WHERE entry_id = ?",
                    UUID.fromString(invoice.read<String>("$.entry.id")),
                )
            assertEquals(if (vat > 0) 3L else 2L, (entryLines.single()["n"] as Number).toLong())
        }
        // The issuer's tab becomes a space in the line's description.
        assertEquals(
            "DTE B2-1 Limpiezas del Valle, S.A.",
            c.invoiceJson((recorded[0]["invoice"] as Map<*, *>)["id"]!!).read<List<Map<String, Any?>>>("$.lines")[0]["description"],
        )
        // No stock movement.
        assertEquals(0L, (c.query("SELECT count(*) AS n FROM stock_movement").single()["n"] as Number).toLong())
        rows.forEach { assertEquals("REGISTRADA", c.storedStatus(it)) }
        assertEquals(version + 1, c.batchVersion(batch))
        val events = auditEvents(c.tenant, "dte_import_row.record")
        assertEquals(3, events.size)
        events.forEach { assertTrue(it.after!!.contains("\"mode\": \"BULK\""), it.after) }
        assertEquals(3, auditEvents(c.tenant, "supplier_invoice.record").size)
    }

    @Test
    fun `TC-INT-005-02 an issuer's name of 200 characters is cut to the line's 200`() {
        val c = company()
        val supplier = c.supplier(costCenter = c.cc)
        val name = "N" + "o".repeat(198) + "X"
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(supplier), series = "L1", number = "77", name = name)))
        val recorded = c.bulk(batch, rows).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.recorded")
        val description =
            c.invoiceJson((recorded.single()["invoice"] as Map<*, *>)["id"]!!).read<List<Map<String, Any?>>>("$.lines")[0]["description"]
        assertEquals("DTE L1-77 $name".take(200), description)
    }

    @Test
    fun `TC-INT-005-14 format characters become spaces and the cut never splits a character (Claude's choice 2026-11-28, L4)`() {
        val c = company()
        val supplier = c.supplier(costCenter = c.cc)
        // A right-to-left override, a zero-width space and a left-to-right isolate (category Cf), then an emoji (a surrogate pair)
        // as the description's 200th code point: "DTE L2-78 " is 10, the seven marked characters 17, the o's 182.
        val name = "A\u202EB\u200BC\u2066D" + "o".repeat(182) + "\uD83D\uDE00" + "zz"
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(supplier), series = "L2", number = "78", name = name)))
        val recorded = c.bulk(batch, rows).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.recorded")
        val invoice = c.invoiceJson((recorded.single()["invoice"] as Map<*, *>)["id"]!!)
        val description = invoice.read<List<Map<String, Any?>>>("$.lines")[0]["description"] as String
        val expected = "DTE L2-78 A B C D" + "o".repeat(182) + "\uD83D\uDE00"
        assertEquals(expected, description)
        assertEquals(200, description.codePointCount(0, description.length))
        assertTrue(description.none { Character.getType(it) == Character.FORMAT.toInt() }, description)
        // The journal line carries the same text, whole.
        val entry = UUID.fromString(invoice.read<String>("$.entry.id"))
        assertEquals(
            expected,
            c.query("SELECT description FROM journal_entry_line WHERE entry_id = ? AND line_no = 1", entry).single()["description"],
        )
    }

    @Test
    fun `TC-INT-005-03 a row no longer ready refuses the request`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf((1..3).map { c.row(c.nitOf(s), series = "B3", number = "$it", date = date) })
        val version = c.batchVersion(batch)
        c.invoice(s, "B3", "2", date = date)
        c.bulk(batch, rows, version = version).expectError(409, "INT_ROW_NOT_READY").also {
            assertEquals(2, it.read<Int>("$.params.row"))
            assertEquals(rows[1].toString(), it.read<String>("$.params.rowId"))
            assertEquals("DUPLICADA", it.read<String>("$.params.status"))
            assertEquals(listOf("DUPLICATE_INVOICE"), it.read<List<String>>("$.params.issues"))
        }
        assertEquals(1L, c.invoiceCount())
        assertEquals(1L, c.lastCmp(date.year))
        rows.forEach { assertEquals("PENDIENTE", c.storedStatus(it)) }
    }

    @Test
    fun `TC-INT-005-04 a refusal at posting refuses the request`() {
        // On 1 December: the day before is November's, open; a DTE of October posts late in December (BR-JRN-018, slice 13b), so with
        // October and December closed it is refused at posting while the November row before it posted.
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
        val c = company()
        val limited = c.supplier(creditLimit = 150_000)
        val other = c.supplier()
        val date = c.today().minusDays(1)
        val old = c.today().minusDays(40)
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(other), series = "B4", number = "1", date = date),
                    c.row(c.nitOf(limited), series = "B4", number = "2", date = date),
                    c.row(c.nitOf(limited), series = "B4", number = "3", date = date),
                    c.row(c.nitOf(other), series = "B4", number = "4", date = old),
                ),
            )
        c.bulk(batch, rows.take(3)).expectError(422, "INT_BULK_ROW_REFUSED").also {
            assertEquals(3, it.read<Int>("$.params.row"))
            assertEquals(rows[2].toString(), it.read<String>("$.params.rowId"))
            assertEquals("PAY_CREDIT_LIMIT_EXCEEDED", it.read<String>("$.params.reason"))
            assertEquals(150_000, it.read<Int>("$.params.reasonParams.limit"))
            assertEquals(112_000, it.read<Int>("$.params.reasonParams.balance"))
            assertEquals(112_000, it.read<Int>("$.params.reasonParams.total"))
        }
        val today = c.today()
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE (year, month) IN ((${old.year}, ${old.monthValue}), (${today.year}, ${today.monthValue}))",
        )
        c.bulk(batch, listOf(rows[0], rows[3])).expectError(422, "INT_BULK_ROW_REFUSED").also {
            assertEquals(4, it.read<Int>("$.params.row"))
            assertEquals("JRN_PERIOD_CLOSED", it.read<String>("$.params.reason"))
            assertEquals(today.monthValue, it.read<Int>("$.params.reasonParams.month"))
            assertEquals(old.year, it.read<Int>("$.params.reasonParams.year"))
        }
        assertEquals(0L, c.invoiceCount())
        assertEquals(0L, c.entryCount())
        assertEquals(0L, c.lastCmp(date.year))
        rows.forEach { assertEquals("PENDIENTE", c.storedStatus(it)) }
    }

    @Test
    fun `TC-INT-005-05 validation`() {
        val c = company()
        val s = c.supplier()
        val (batch, rows) = c.batchOf((1..2).map { c.row(c.nitOf(s)) })
        val (otherBatch, otherRows) = c.batchOf(listOf(c.row(c.nitOf(s))))
        val version = c.batchVersion(batch)

        fun send(body: String) =
            c.accountant.post(
                "$BATCHES/$batch/record",
                body,
                com.bbacore.integrations.sal
                    .ifMatch(version) + key(),
            )
        send("""{"rowIds":["${rows[0]}"]}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("branchId" to "REQUIRED"), it.fieldErrors())
        }
        send("""{"branchId":"${c.b1}","rowIds":[]}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("rowIds" to "OUT_OF_RANGE"), it.fieldErrors())
            assertEquals(50, it.read<Int>("$.fieldErrors[0].params.max"))
        }
        val many = (1..51).joinToString(",") { "\"${UUID.randomUUID()}\"" }
        send("""{"branchId":"${c.b1}","rowIds":[$many]}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("rowIds" to "OUT_OF_RANGE"), it.fieldErrors())
        }
        send("""{"branchId":"${c.b1}","rowIds":["${rows[0]}","${rows[0]}"]}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("rowIds[1]" to "NOT_UNIQUE"), it.fieldErrors())
        }
        send("""{"branchId":"${c.b1}","rowIds":["abc"]}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("rowIds[0]" to "INVALID_FORMAT"), it.fieldErrors())
        }
        send("""{"branchId":"${c.b1}","rowIds":["${rows[0]}","${otherRows[0]}"]}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("rowIds[1]" to "REFERENCE_NOT_FOUND"), it.fieldErrors())
        }
        c.owner("UPDATE branch SET active = false, version = version + 1 WHERE id = '${c.b1}'")
        send("""{"branchId":"${c.b1}","rowIds":["${rows[0]}"]}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("branchId" to "REFERENCE_INACTIVE"), it.fieldErrors())
        }
        send("""{"branchId":"${UUID.randomUUID()}","rowIds":["${rows[0]}"]}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("branchId" to "REFERENCE_NOT_FOUND"), it.fieldErrors())
        }
        send("""{"branchId":"${c.b1}","rowIds":["${rows[0]}"],"lines":[]}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("lines" to "UNKNOWN_FIELD"), it.fieldErrors())
        }
        assertEquals(0L, c.invoiceCount())
        assertEquals(version, c.batchVersion(batch))
        assertEquals(1L, c.batchVersion(otherBatch))
    }

    @Test
    fun `TC-INT-005-06 stale and missing version`() {
        val c = company()
        val s = c.supplier()
        val (batch, rows) = c.batchOf((1..2).map { c.row(c.nitOf(s)) })
        val version = c.batchVersion(batch)
        c.discard(batch, rows[1], by = signedIn(c.tenant, READ, CREATE)).andExpect(status().isOk)
        c.bulk(batch, listOf(rows[0]), version = version).expectError(412, "VERSION_CONFLICT")
        c.bulk(batch, listOf(rows[0]), version = null).expectError(428, "VERSION_REQUIRED")
        assertEquals(0L, c.invoiceCount())
    }

    @Test
    fun `TC-INT-005-07 idempotent replay`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf((1..2).map { c.row(c.nitOf(s), series = "B7", number = "$it", date = date) })
        val version = c.batchVersion(batch)
        val sent = key()
        val first = c.bulk(batch, rows, version = version, key = sent).andExpect(status().isOk)
        val again = c.bulk(batch, rows, version = version, key = sent).andExpect(status().isOk)
        assertEquals(first.read<List<Any>>("$.recorded"), again.read<List<Any>>("$.recorded"))
        c.bulk(batch, rows.take(1), version = version, key = sent).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(2L, c.invoiceCount())
        assertEquals(2L, c.lastCmp(date.year))
        assertEquals(2L, c.entryCount())
    }

    @Test
    fun `TC-INT-005-08 permissions and tenant isolation`() {
        val a = company()
        val b = company()
        val s = a.supplier()
        val (batch, rows) = a.batchOf(listOf(a.row(a.nitOf(s))))
        a.bulk(batch, rows, version = 1, by = b.accountant).expectError(404, "RESOURCE_NOT_FOUND")
        val withoutPost = signedIn(a.tenant, READ, CREATE, *ASSUMED)
        a.bulk(batch, rows, by = withoutPost).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals("supplier_invoice.post", it.read<String>("$.params.permission"))
        }
        // Before the body: an invalid one answers 403 too.
        withoutPost
            .post(
                "$BATCHES/$batch/record",
                "{}",
                com.bbacore.integrations.sal
                    .ifMatch(1) + key(),
            ).expectError(403, "AUTH_FORBIDDEN")
        a.bulk(batch, rows, by = a.auditor).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(CREATE, it.read<String>("$.params.permission"))
        }
        assertEquals(0L, a.invoiceCount())
        assertEquals(0L, b.invoiceCount())
        assertEquals(1L, a.batchVersion(batch))
    }

    @Test
    fun `TC-INT-005-10 ready rows of one supplier against its limit`() {
        val c = company()
        val s = c.supplier(creditLimit = 300_000)
        val date = c.today().minusDays(1)
        val (batch, rows) =
            c.batchOf(
                (1..4).map { c.row(c.nitOf(s), series = "B10", number = "$it", date = date, total = 100_000, vat = null) },
            )
        c.bulk(batch, rows.take(3)).andExpect(status().isOk)
        assertEquals(
            300_000L,
            (c.query("SELECT balance FROM supplier_balance WHERE supplier_id = ?", s).single()["balance"] as Number).toLong(),
        )
        c.bulk(batch, rows.drop(3)).expectError(422, "INT_BULK_ROW_REFUSED").also {
            assertEquals(4, it.read<Int>("$.params.row"))
            assertEquals("PAY_CREDIT_LIMIT_EXCEEDED", it.read<String>("$.params.reason"))
        }
    }

    /** Slice 14a, BR-PAY-025: a ready row of a supplier whose ISR is withheld at payment is recorded with its mode and base. */
    @Test
    fun `TC-INT-005-17 a ready row of a supplier whose ISR is withheld at payment records its mode and base`() {
        val c = company()
        val s = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO")
        val date = c.today().minusDays(1)
        val (batch, rows) =
            c.batchOf(
                listOf(c.row(c.nitOf(s), series = "B17", number = "1", date = date, total = 1_120_000, vat = 120_000)),
            )
        val recorded = c.bulk(batch, rows).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.recorded")
        val id = (recorded.single()["invoice"] as Map<*, *>)["id"]!!
        val row = c.query("SELECT isr_mode, isr_base FROM supplier_invoice WHERE id = ?::uuid", id.toString()).single()
        assertEquals("AUTO", row["isr_mode"])
        assertEquals(1_000_000L, (row["isr_base"] as Number).toLong())
    }

    /**
     * Slice 14c-1 stage b, BR-PAY-032 (N-13 a): a bulk row cannot say it is independent of its supplier's open advances, so it is
     * refused while the supplier has one. The paid advance is written as the owner with the advance's triggers off for that one
     * statement (its payment is purchasing's to test).
     */
    @Test
    fun `TC-INT-005-19 a ready row of a supplier with an open advance is refused`() {
        val c = company()
        val s = c.supplier()
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = "B19", number = "1", date = c.today().minusDays(1))))
        c.owner(
            "ALTER TABLE advance DISABLE TRIGGER USER",
            "INSERT INTO advance (id, tenant_id, number, kind, supplier_id, branch_id, advance_date, amount, purpose, account_id, " +
                "status, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'ANT-${c.today().year}-000001', 'PROVEEDOR', '$s', " +
                "'${c.b1}', '${c.today().minusDays(2)}', 10000, 'Anticipo', " +
                "(SELECT id FROM account WHERE tenant_id = '${c.tenant}' ORDER BY code LIMIT 1), 'PAGADO', '${UUID.randomUUID()}')",
            "ALTER TABLE advance ENABLE TRIGGER USER",
        )
        c.bulk(batch, rows).expectError(422, "INT_BULK_ROW_REFUSED").also {
            assertEquals(1, it.read<Int>("$.params.row"))
            assertEquals("PAY_ADVANCE_CONFIRMATION_REQUIRED", it.read<String>("$.params.reason"))
        }
        assertEquals(0L, (c.query("SELECT count(*) AS n FROM supplier_invoice WHERE supplier_id = ?", s).single()["n"] as Number).toLong())
    }

    @Test
    fun `TC-INT-005-11 a bulk across two years takes each year's numbers in row order, the years ascending`() {
        clock.setTo(Instant.parse("2027-01-05T18:00:00Z"))
        val c = company()
        val s1 = c.supplier()
        val s2 = c.supplier()
        val dec = LocalDate.of(2026, 12, 30)
        val jan = LocalDate.of(2027, 1, 4)
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(s1), series = "Y", number = "1", date = jan),
                    c.row(c.nitOf(s2), series = "Y", number = "2", date = dec),
                    c.row(c.nitOf(s1), series = "Y", number = "3", date = jan),
                    c.row(c.nitOf(s2), series = "Y", number = "4", date = dec),
                ),
            )
        val recorded = c.bulk(batch, rows).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.recorded")
        assertEquals(
            listOf("CMP-2027-000001", "CMP-2026-000001", "CMP-2027-000002", "CMP-2026-000002"),
            recorded.map { (it["invoice"] as Map<*, *>)["number"] },
        )
        // The 2026 invoices were recorded first (their counters taken before 2027's): purchasing's audit events in their order.
        val numbers = c.query("SELECT id, number FROM supplier_invoice").associate { it["id"] to it["number"] }
        assertEquals(
            listOf("CMP-2026-000001", "CMP-2026-000002", "CMP-2027-000001", "CMP-2027-000002"),
            auditEvents(c.tenant, "supplier_invoice.record").map { numbers[it.entityId] },
        )
    }

    @Test
    fun `TC-INT-005-12 a bulk of 50 rows, timed against the role's lock timeout`() {
        val c = company()
        val suppliers = (1..10).map { c.supplier(costCenter = c.cc) }
        val date = c.today().minusDays(1)
        val (batch, rows) =
            c.batchOf((1..50).map { c.row(c.nitOf(suppliers[it % 10]), series = "B50", number = "$it", date = date) })
        val started = System.nanoTime()
        c.bulk(batch, rows).andExpect(status().isOk)
        val millis = (System.nanoTime() - started) / 1_000_000
        println("TC-INT-005-12: a bulk record of 50 rows over 10 suppliers took $millis ms (bba_app lock_timeout 5 s)")
        assertTrue(millis < 5_000, "a bulk of 50 holds the CMP and CO counters for $millis ms, past the role's 5 s lock timeout")
        assertEquals(50L, c.invoiceCount())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    /** Slice 17-rest stage 5 (BR-TAX-030): a ready row with IDP is recorded with it; without the role FUEL_IDP's account it is not ready. */
    @Test
    fun `TC-INT-005-18 a row with IDP is ready only while the role FUEL_IDP names an account, and records its IDP`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) =
            c.batchOf(listOf(c.row(c.nitOf(s), series = "B18", number = "1", date = date, idp = 4_700, vat = 4_318, total = 45_000)))
        c.rows(batch).getValue(1).also {
            assertEquals("LISTA", it["status"])
            assertEquals(false, it["bulkReady"])
            val issues = it["issues"] as List<*>
            assertEquals(listOf("SYSTEM_ACCOUNT_MISSING"), issues.map { i -> (i as Map<*, *>)["code"] })
            assertEquals("FUEL_IDP", ((issues.single() as Map<*, *>)["params"] as Map<*, *>)["role"])
        }
        c.role("FUEL_IDP", DteCodes.FUEL_IDP)
        assertEquals(true, c.rows(batch).getValue(1)["bulkReady"])
        val recorded = c.bulk(batch, rows).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.recorded")
        val invoice = c.invoiceJson((recorded.single()["invoice"] as Map<*, *>)["id"]!!)
        assertEquals(45_000, invoice.read<Number>("$.total").toLong())
        assertEquals(4_700, invoice.read<Number>("$.idp").toLong())
        assertEquals(40_300, (invoice.read<List<Map<String, Any?>>>("$.lines")[0]["unitPrice"] as Number).toLong())
    }
}
