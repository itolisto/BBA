package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.api.ExpenseInvoiceCommand
import com.bbacore.purchasing.api.InvoiceDteType
import com.bbacore.purchasing.api.SupplierInvoices
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/** UC-INT-004: record a row as a supplier invoice through UC-PAY-003's body (BR-INT-004, BR-INT-005; increment 10b, stage 2). */
class DteRecordApiTest : DteTestBase() {
    @Autowired
    private lateinit var invoices: SupplierInvoices

    @Autowired
    private lateinit var transactions: TenantTransaction

    @Test
    fun `TC-INT-004-02 the row is linked and the invoice is UC-PAY-003's`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val auth = UUID.randomUUID()
        val series = unique("A")
        val number = unique("N")
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(nit, series = series, number = number, authorization = auth, date = date)))
        val batchBefore = c.batchVersion(batch)
        val answer =
            c
                .record(batch, rows[0], c.recordBody(s, series, number, date, authorization = auth), version = 1)
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("REGISTRADA", answer.read<String>("$.status"))
        assertEquals(false, answer.read<Boolean>("$.bulkReady"))
        assertEquals(2, answer.read<Int>("$.version"))
        assertEquals("CONTABILIZADA", answer.read<String>("$.invoice.status"))
        assertNotNull(answer.read<String>("$.recordedAt"))
        assertNotNull(answer.read<String>("$.recordedBy.name"))
        val invoiceId = answer.read<String>("$.invoice.id")
        val number1 = answer.read<String>("$.invoice.number")
        assertTrue(number1.startsWith("CMP-${date.year}-"), number1)
        val invoice = c.invoiceJson(invoiceId)
        assertEquals(series, invoice.read<String>("$.dteSeries"))
        assertEquals(number, invoice.read<String>("$.dteNumber"))
        assertEquals(auth.toString(), invoice.read<String>("$.dteAuthorization"))
        assertEquals(date.toString(), invoice.read<String>("$.invoiceDate"))
        assertEquals(date.plusDays(30).toString(), invoice.read<String>("$.dueDate"))
        assertEquals("POSTED", invoice.read<String>("$.entry.status"))
        val entry = UUID.fromString(invoice.read<String>("$.entry.id"))
        val lines =
            c.query(
                "SELECT a.code, l.debit, l.credit FROM journal_entry_line l JOIN account a ON a.id = l.account_id WHERE l.entry_id = ? " +
                    "ORDER BY l.line_no",
                entry,
            )
        assertEquals(
            listOf(
                Triple(DteCodes.EXPENSE, 100_000L, 0L),
                Triple(DteCodes.VAT_CREDIT, 12_000L, 0L),
                Triple(DteCodes.SUPPLIERS, 0L, 112_000L),
            ),
            lines.map { Triple(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) },
        )
        assertEquals(
            112_000L,
            (c.query("SELECT balance FROM supplier_balance WHERE supplier_id = ?", s).single()["balance"] as Number).toLong(),
        )
        assertEquals(UUID.fromString(invoiceId), c.invoiceOf(rows[0]))
        assertEquals(batchBefore + 1, c.batchVersion(batch))
        val event = auditEvents(c.tenant, "dte_import_row.record").single { it.entityId == rows[0] }
        assertEquals("INFO", event.severity)
        listOf(
            "\"mode\": \"ONE\"",
            "\"invoice\": \"$number1\"",
            "\"series\": \"$series\"",
            "\"nit\": \"$nit\"",
            "\"position\": 1",
        ).forEach {
            assertTrue(event.after!!.contains(it), event.after)
        }
        assertEquals(1, auditEvents(c.tenant, "supplier_invoice.record").count { it.entityId == UUID.fromString(invoiceId) })
        assertTrue(auditEvents(c.tenant, "journal_entry.post").any { it.entityId == entry })
    }

    @Test
    fun `TC-INT-004-03 a CON_OC row bills its order`() {
        val c = company()
        val s = c.supplier()
        val order = c.approvedOrder(s, 112_000)
        val series = unique("O")
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = series, number = "1", date = date)))
        assertEquals("CON_OC", c.analysed(batch, 1)["status"])
        val lines =
            """{"kind":"GASTO","orderLineNo":1,"description":"Servicio","accountId":"${c.account(DteCodes.EXPENSE)}",""" +
                """"quantity":1000,"unitPrice":112000}"""
        c
            .record(batch, rows[0], c.recordBody(s, series, "1", date, order = order, lines = lines))
            .andExpect(status().isOk)
            .also { assertEquals("REGISTRADA", it.read<String>("$.status")) }
        assertEquals("FACTURADA", c.query("SELECT status FROM purchase_order WHERE id = ?", UUID.fromString(order)).single()["status"])
    }

    @Test
    fun `TC-INT-004-04 the body must be the row's DTE`() {
        val c = company()
        val s = c.supplier()
        val other = c.supplier()
        val small = c.supplier()
        val auth = UUID.randomUUID()
        val date = c.today().minusDays(1)
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(s), series = "Ab1", number = "77", authorization = auth, date = date),
                    c.row(c.nitOf(small), series = "P1", number = "5", date = date, type = "FPEQ", vat = 0),
                ),
            )
        val row = rows[0]
        val cmp = c.lastCmp(date.year)
        val invoicesBefore = c.invoiceCount()

        fun refused(
            body: String,
            field: String,
            expected: Any?,
            on: UUID = row,
        ) = c.record(batch, on, body).expectError(422, "INT_ROW_MISMATCH").also {
            assertEquals(field, it.read<String>("$.params.field"))
            assertEquals(expected, it.read<Any?>("$.params.expected"))
        }
        refused(c.recordBody(other, "Ab1", "77", date, authorization = auth), "supplierId", s.toString())
        refused(c.recordBody(s, "X", "77", date, authorization = auth), "dteSeries", "Ab1")
        refused(c.recordBody(s, "Ab1", "1", date, authorization = auth), "dteNumber", "77")
        refused(c.recordBody(s, "Ab1", "77", date), "dteAuthorization", auth.toString())
        refused(c.recordBody(s, "Ab1", "77", date, authorization = UUID.randomUUID()), "dteAuthorization", auth.toString())
        refused(c.recordBody(s, "Ab1", "77", date.minusDays(1), authorization = auth), "invoiceDate", date.toString())
        refused(c.recordBody(s, "Ab1", "77", date, total = 111_999, authorization = auth), "total", 112_000)
        refused(c.recordBody(small, "P1", "5", date, vatCredit = true, dteType = "FPEQ"), "vatCredit", false, on = rows[1])
        // A row with no authorisation refuses one in the body.
        val (plain, plainRows) = c.batchOf(listOf(c.row(c.nitOf(other), series = "Q1", number = "1", date = date)))
        c
            .record(
                plain,
                plainRows[0],
                c.recordBody(other, "Q1", "1", date, authorization = UUID.randomUUID()),
            ).expectError(422, "INT_ROW_MISMATCH")
            .also {
                assertEquals("dteAuthorization", it.read<String>("$.params.field"))
                assertNull(it.read<Any?>("$.params.expected"))
            }
        // Nothing saved and no number taken by the refusals.
        assertEquals(invoicesBefore, c.invoiceCount())
        assertEquals(cmp, c.lastCmp(date.year))
        assertEquals(1L, c.rowVersion(row))
        // The series and number in another case are the row's.
        c.record(batch, row, c.recordBody(s, "aB1", "77", date, authorization = auth)).andExpect(status().isOk).also {
            assertEquals("CMP-${date.year}-${"%06d".format(cmp + 1)}", it.read<String>("$.invoice.number"))
        }
        // The FPEQ row without IVA credit is recorded.
        c.record(batch, rows[1], c.recordBody(small, "P1", "5", date, vatCredit = false, dteType = "FPEQ")).andExpect(status().isOk)
    }

    @Test
    fun `TC-INT-004-16 no IVA credit the DTE gives as 0, and the IVA on record (the user, 2026-11-28, M1)`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val date = c.today().minusDays(1)
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(nit, series = "Z1", number = "1", date = date, vat = 0), // the file gives the IVA as 0
                    c.row(nit, series = "Z1", number = "2", date = date, vat = null), // the file has no IVA column for it
                    c.row(nit, series = "Z1", number = "3", date = date, vat = 11_999), // another IVA than the one computed
                ),
            )
        val cmp = c.lastCmp(date.year)

        // The file says 0: IVA credit is refused, before any number is taken.
        c.record(batch, rows[0], c.recordBody(s, "Z1", "1", date, vatCredit = true)).expectError(422, "INT_ROW_MISMATCH").also {
            assertEquals("vatCredit", it.read<String>("$.params.field"))
            assertEquals(false, it.read<Boolean>("$.params.expected"))
        }
        assertEquals(cmp, c.lastCmp(date.year))
        c.record(batch, rows[0], c.recordBody(s, "Z1", "1", date, vatCredit = false)).andExpect(status().isOk)
        // Absent is not 0: never refused.
        c.record(batch, rows[1], c.recordBody(s, "Z1", "2", date, vatCredit = true)).andExpect(status().isOk)
        // Any other difference is allowed and kept in the audit event: the invoice's IVA and the file's.
        c.record(batch, rows[2], c.recordBody(s, "Z1", "3", date, vatCredit = true)).andExpect(status().isOk)

        val events = auditEvents(c.tenant, "dte_import_row.record").associateBy { it.entityId }

        fun after(row: UUID) = checkNotNull(events.getValue(row).after)
        listOf("\"vat\": 0", "\"fileVat\": 0", "\"vatDiffers\": false").forEach { assertTrue(after(rows[0]).contains(it), after(rows[0])) }
        listOf(
            "\"vat\": 12000",
            "\"fileVat\": null",
            "\"vatDiffers\": false",
        ).forEach { assertTrue(after(rows[1]).contains(it), after(rows[1])) }
        listOf(
            "\"vat\": 12000",
            "\"fileVat\": 11999",
            "\"vatDiffers\": true",
        ).forEach { assertTrue(after(rows[2]).contains(it), after(rows[2])) }
    }

    @Test
    fun `TC-INT-004-05 rows that cannot be recorded`() {
        val c = company()
        val s = c.supplier()
        val pending = c.supplier(status = "PENDIENTE_VALIDACION")
        val date = c.today().minusDays(1)
        val nit = c.nitOf(s)
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(nit, series = "R5", number = "1", date = date),
                    c.row(nit, series = "R5", number = "2", date = date),
                    c.row(nit, series = "R5", number = "3", date = date, sat = "ANULADO"),
                    c.row(nit, series = "R5", number = "4", date = date),
                    c.row(nit, series = "R5", number = "5", date = date, idp = 100),
                    c.row(c.nitOf(pending), series = "R5", number = "6", date = date),
                ),
            )
        c.discard(batch, rows[0]).andExpect(status().isOk)
        c.link(rows[1], c.invoice(s, "R5", "2", date = date))
        c.invoice(s, "R5", "4", date = date)
        listOf(
            0 to ("DESCARTADA" to s),
            1 to ("REGISTRADA" to s),
            2 to ("ANULADA_SAT" to s),
            3 to ("DUPLICADA" to s),
            5 to ("BLOQUEADA" to pending),
        ).forEach { (index, expected) ->
            val (state, supplier) = expected
            val version = c.rowVersion(rows[index])
            c
                .record(
                    batch,
                    rows[index],
                    c.recordBody(supplier, "R5", "${index + 1}", date),
                ).expectError(409, "INT_ROW_STATUS_INVALID")
                .also {
                    assertEquals(state, it.read<String>("$.params.status"), state)
                    assertNotNull(it.read<List<String>>("$.params.issues"))
                }
            assertEquals(version, c.rowVersion(rows[index]))
        }
        // Since slice 17-rest stage 5 a row with IDP is recorded with it (BR-TAX-030): a body without it is the row's mismatch.
        c.record(batch, rows[4], c.recordBody(s, "R5", "5", date)).expectError(422, "INT_ROW_MISMATCH").also {
            assertEquals("idp", it.read<String>("$.params.field"))
            assertEquals(100, it.read<Number>("$.params.expected").toInt())
        }
        assertEquals(2L, c.invoiceCount())
    }

    @Test
    fun `TC-INT-004-06 purchasing's refusals pass through unchanged`() {
        val c = company()
        val date = c.today().minusDays(1)
        val blocked = c.supplier()
        val limited = c.supplier(creditLimit = 100_000)
        val dimensioned = c.supplier(debit = DteCodes.OTHER_EXPENSE)
        val byHand = c.supplier()
        val closed = c.supplier()
        val old = c.today().minusDays(40)
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(blocked), series = "E6", number = "1", date = date),
                    c.row(c.nitOf(limited), series = "E6", number = "2", date = date),
                    c.row(c.nitOf(dimensioned), series = "E6", number = "3", date = date),
                    c.row(c.nitOf(byHand), series = "E6", number = "4", date = date, authorization = UUID.randomUUID()),
                    c.row(c.nitOf(closed), series = "E6", number = "5", date = old),
                ),
            )
        val invoicesBefore = c.invoiceCount()
        c.block(blocked)
        c.record(batch, rows[0], c.recordBody(blocked, "E6", "1", date)).expectError(409, "INT_ROW_STATUS_INVALID").also {
            assertEquals("BLOQUEADA", it.read<String>("$.params.status"))
            assertEquals(listOf("SUPPLIER_NOT_ACTIVE"), it.read<List<String>>("$.params.issues"))
        }
        c.record(batch, rows[1], c.recordBody(limited, "E6", "2", date)).expectError(422, "PAY_CREDIT_LIMIT_EXCEEDED").also {
            assertEquals(100_000, it.read<Int>("$.params.limit"))
            assertEquals(112_000, it.read<Int>("$.params.total"))
        }
        c.owner("UPDATE account SET require_project = true, version = version + 1 WHERE id = '${c.account(DteCodes.OTHER_EXPENSE)}'")
        val project =
            """{"kind":"GASTO","description":"Servicio","accountId":"${c.account(
                DteCodes.OTHER_EXPENSE,
            )}","quantity":1000,"unitPrice":112000}"""
        c
            .record(
                batch,
                rows[2],
                c.recordBody(dimensioned, "E6", "3", date, lines = project),
            ).expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
        // The same DTE recorded by hand with another authorisation since the read: the analysis under the row's lock sees it.
        c.invoice(byHand, "E6", "4", date = date, authorization = UUID.randomUUID())
        c.record(batch, rows[3], c.recordBody(byHand, "E6", "4", date)).expectError(409, "INT_ROW_STATUS_INVALID").also {
            assertEquals("DUPLICADA", it.read<String>("$.params.status"))
        }
        // A DTE of a closed month posts late in the current month since slice 13b (BR-JRN-018): refused only with the current month
        // closed too, for that month.
        val today = c.today()
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE (year, month) IN ((${old.year}, ${old.monthValue}), (${today.year}, ${today.monthValue}))",
        )
        c
            .record(batch, rows[4], c.recordBody(closed, "E6", "5", old))
            .expectError(409, "JRN_PERIOD_CLOSED")
            .also { assertEquals(today.monthValue, it.read<Int>("$.params.month")) }
        assertEquals(invoicesBefore + 1, c.invoiceCount()) // the one recorded by hand
        rows.forEach { assertEquals(1L, c.rowVersion(it)) }
        rows.forEach { assertEquals("PENDIENTE", c.storedStatus(it)) }
    }

    @Test
    fun `TC-INT-004-07 stale and missing version`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = "V7", number = "1", date = date)))
        c.discard(batch, rows[0], version = 1, by = signedIn(c.tenant, READ, CREATE)).andExpect(status().isOk)
        c.record(batch, rows[0], c.recordBody(s, "V7", "1", date), version = 1).expectError(412, "VERSION_CONFLICT")
        c.record(batch, rows[0], c.recordBody(s, "V7", "1", date), version = null).expectError(428, "VERSION_REQUIRED")
        assertEquals(0L, c.invoiceCount())
    }

    @Test
    fun `TC-INT-004-08 idempotent replay`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = "I8", number = "1", date = date)))
        val body = c.recordBody(s, "I8", "1", date)
        val sent = key()
        val first = c.record(batch, rows[0], body, version = 1, key = sent).andExpect(status().isOk)
        val again = c.record(batch, rows[0], body, version = 1, key = sent).andExpect(status().isOk)
        assertEquals(first.read<String>("$.invoice.id"), again.read<String>("$.invoice.id"))
        c
            .record(batch, rows[0], c.recordBody(s, "I8", "1", date, total = 112_001), version = 1, key = sent)
            .expectError(422, "IDEMPOTENCY_KEY_REUSED")
        c.accountant
            .post("$BATCHES/$batch/rows/${rows[0]}/record", body, ifMatch(2))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("Idempotency-Key" to "REQUIRED"), it.fieldErrors()) }
        assertEquals(1L, c.invoiceCount())
        assertEquals(1L, c.entryCount())
        assertEquals(1L, c.lastCmp(date.year))
        assertEquals(1, auditEvents(c.tenant, "dte_import_row.record").size)
    }

    @Test
    fun `TC-INT-004-09 permissions`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = "P9", number = "1", date = date)))
        val withoutPost = signedIn(c.tenant, READ, CREATE, *ASSUMED)
        c.record(batch, rows[0], c.recordBody(s, "P9", "1", date), by = withoutPost).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals("supplier_invoice.post", it.read<String>("$.params.permission"))
        }
        // Checked before the body (step 3): an invalid body still answers 403.
        c.record(batch, rows[0], "{}", by = withoutPost).expectError(403, "AUTH_FORBIDDEN")
        c.record(batch, rows[0], c.recordBody(s, "P9", "1", date), by = c.auditor).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(CREATE, it.read<String>("$.params.permission"))
        }
        assertEquals(0L, c.invoiceCount())
        // purchasing.api.SupplierInvoices refuses on its own a session without supplier_invoice.post (TC-INT-005-08 too).
        val session = CurrentSession(c.tenant, UUID.randomUUID(), UUID.randomUUID(), setOf(READ, CREATE, *ASSUMED))
        val command = invoices.parse(ObjectMapper().readTree(c.recordBody(s, "P9", "1", date)))
        val refused = assertThrows<ApiException> { transactions.execute(c.tenant) { invoices.record(command, session) } }
        assertEquals("AUTH_FORBIDDEN", refused.errorCode.code)
        assertEquals("supplier_invoice.post", refused.params["permission"])
        val bulk =
            ExpenseInvoiceCommand(
                s,
                InvoiceDteType.FACT,
                "P9",
                "1",
                null,
                date,
                c.b1,
                null,
                true,
                c.account(DteCodes.EXPENSE),
                "DTE P9-1",
                112_000,
            )
        val refusedBulk = assertThrows<ApiException> { transactions.execute(c.tenant) { invoices.recordExpenses(listOf(bulk), session) } }
        assertEquals("AUTH_FORBIDDEN", refusedBulk.errorCode.code)
        assertEquals(0L, c.invoiceCount())
        // With the permission, the same call records (the check is the permission, nothing else).
        val allowed = session.copy(userId = UUID.randomUUID(), permissions = session.permissions + "supplier_invoice.post")
        transactions.execute(c.tenant) { invoices.record(command, allowed) }
        assertEquals(1L, c.invoiceCount())
    }

    @Test
    fun `TC-INT-004-10 tenant isolation`() {
        val a = company()
        val b = company()
        val date = a.today().minusDays(1)
        val sa = a.supplier()
        val sb = b.supplier()
        val (batchA, rowsA) = a.batchOf(listOf(a.row(a.nitOf(sa), series = "T1", number = "1", date = date)))
        val (batchB, rowsB) = b.batchOf(listOf(b.row(b.nitOf(sb), series = "T1", number = "1", date = date)))
        a.record(batchA, rowsA[0], a.recordBody(sa, "T1", "1", date), version = 1, by = b.accountant).expectError(404, "RESOURCE_NOT_FOUND")
        b.record(batchA, rowsB[0], b.recordBody(sb, "T1", "1", date), version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        b.record(batchB, rowsB[0], b.recordBody(sa, "T1", "1", date), version = 1).expectError(422, "INT_ROW_MISMATCH").also {
            assertEquals("supplierId", it.read<String>("$.params.field"))
            assertEquals(sb.toString(), it.read<String>("$.params.expected"))
        }
        a.record("no-es-un-id", rowsA[0], a.recordBody(sa, "T1", "1", date), version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(0L, a.invoiceCount())
        assertEquals(0L, b.invoiceCount())
        assertEquals(1L, a.rowVersion(rowsA[0]))
        assertEquals(1L, b.rowVersion(rowsB[0]))
    }

    @Test
    fun `TC-INT-004-12 recorded again after its invoice was voided`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = "A2", number = "1", date = date)))
        val first =
            c.record(batch, rows[0], c.recordBody(s, "A2", "1", date)).andExpect(status().isOk).read<String>("$.invoice.id")
        val firstNumber = c.invoiceJson(first).read<String>("$.number")
        // As the owner, a relink while the invoice is live is refused by the row's guard.
        val other = c.invoice(c.supplier(), unique("Z"), "1", date = date)
        assertTrue(
            c
                .ownerAttempt(
                    "UPDATE dte_import_row SET invoice_id = '$other', recorded_at = now() + interval '1 second', version = version + 1 " +
                        "WHERE id = '${rows[0]}'",
                )!!
                .contains("only once its invoice is voided"),
        )
        c.voidInvoice(first)
        c.analysed(batch, 1).also {
            assertEquals("LISTA", it["status"])
            assertEquals(first, (it["invoice"] as Map<*, *>)["id"])
            assertEquals("ANULADA", (it["invoice"] as Map<*, *>)["status"])
        }
        val again = c.record(batch, rows[0], c.recordBody(s, "A2", "1", date)).andExpect(status().isOk)
        val second = again.read<String>("$.invoice.id")
        assertNotEquals(first, second)
        assertEquals("REGISTRADA", again.read<String>("$.status"))
        assertEquals(UUID.fromString(second), c.invoiceOf(rows[0]))
        val event = auditEvents(c.tenant, "dte_import_row.record").last { it.entityId == rows[0] }
        assertTrue(event.after!!.contains("\"previousInvoice\": \"$firstNumber\""), event.after)
        assertTrue(event.after!!.contains("\"invoice\": \"${again.read<String>("$.invoice.number")}\""), event.after)
    }

    @Test
    fun `TC-INT-004-13 the database keeps the row and its invoice together`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val auth = UUID.randomUUID()
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(s), series = "D13", number = "1", date = date, authorization = auth),
                    c.row(c.nitOf(s), series = "D13", number = "2", date = date),
                ),
            )
        val recorded =
            UUID.fromString(
                c.record(batch, rows[0], c.recordBody(s, "D13", "1", date, authorization = auth)).read<String>("$.invoice.id"),
            )
        val other = c.supplier()

        fun relinkTo(invoice: String) =
            c.ownerError(
                "UPDATE dte_import_row SET status = 'REGISTRADA', invoice_id = '$invoice', recorded_at = now(), " +
                    "recorded_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '${rows[1]}'",
            )
        val agreement = "a row names a live invoice of its own DTE"
        listOf(
            c.invoice(other, "D13", "2", date = date),
            c.invoice(s, "D13X", "2", date = date),
            c.invoice(s, "D13", "2X", date = date.minusDays(1)),
            c.invoice(s, "D13", "2Y", date = date, total = 111_000),
        ).forEach { assertTrue(relinkTo(it)!!.contains(agreement), it) }
        // Another authorisation than the row's.
        val (authBatch, authRows) =
            c.batchOf(
                listOf(c.row(c.nitOf(s), series = "D13", number = "9", date = date, authorization = UUID.randomUUID())),
            )
        val withOther = c.invoice(s, "D13", "9", date = date, authorization = UUID.randomUUID())
        assertTrue(
            c
                .ownerError(
                    "UPDATE dte_import_row SET status = 'REGISTRADA', invoice_id = '$withOther', recorded_at = now(), " +
                        "recorded_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '${authRows[0]}'",
                )!!
                .contains(agreement),
            authBatch,
        )
        // A voided invoice.
        val voided = c.invoice(s, "D13", "2", date = date)
        c.voidInvoice(voided)
        assertTrue(relinkTo(voided)!!.contains(agreement))
        // A second row naming the same invoice.
        assertTrue(relinkTo(recorded.toString())!!.contains("dte_import_row_invoice_key"))
        // REGISTRADA without an invoice.
        assertTrue(
            c
                .ownerAttempt("UPDATE dte_import_row SET status = 'REGISTRADA', version = version + 1 WHERE id = '${rows[1]}'")!!
                .contains("dte_import_row_recorded_ck"),
        )
        assertEquals("PENDIENTE", c.storedStatus(rows[1]))
    }

    @Test
    fun `TC-INT-004-14 what the commit-time check refuses is a code first`() {
        // A re-record after the supplier's NIT changed since the import: the row's NIT names no supplier now.
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = "N14", number = "1", date = date)))
        val first = c.record(batch, rows[0], c.recordBody(s, "N14", "1", date)).andExpect(status().isOk).read<String>("$.invoice.id")
        c.voidInvoice(first)
        c.owner("UPDATE supplier SET nit = '${uniqueNit()}', version = version + 1 WHERE id = '$s'")
        c.record(batch, rows[0], c.recordBody(s, "N14", "1", date)).expectError(409, "INT_ROW_STATUS_INVALID").also {
            assertEquals("EXCEPCION", it.read<String>("$.params.status"))
            assertEquals(listOf("SUPPLIER_UNKNOWN"), it.read<List<String>>("$.params.issues"))
        }
        // Another supplier has the NIT now: the body's old supplier is not the row's.
        val newcomer =
            c.supplier(
                nit = c.query("SELECT issuer_nit FROM dte_import_row WHERE id = ?", rows[0]).single()["issuer_nit"] as String,
            )
        c.record(batch, rows[0], c.recordBody(s, "N14", "1", date)).expectError(422, "INT_ROW_MISMATCH").also {
            assertEquals("supplierId", it.read<String>("$.params.field"))
            assertEquals(newcomer.toString(), it.read<String>("$.params.expected"))
        }
        c.record(batch, rows[0], c.recordBody(newcomer, "N14", "1", date)).andExpect(status().isOk)
    }

    /** Slice 17-rest stage 5 (BR-TAX-030, provisional on a-66): a row with IDP is recorded with it, on the role FUEL_IDP's account. */
    @Test
    fun `TC-INT-004-21 a row with IDP is recorded with it, outside the expense line and the IVA`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) =
            c.batchOf(listOf(c.row(c.nitOf(s), series = "I21", number = "1", date = date, idp = 4_700, vat = 4_318, total = 45_000)))
        val body = c.recordBody(s, "I21", "1", date, total = 45_000, idp = 4_700)
        // Another IDP than the file's, the total kept, is the row's mismatch on the IDP.
        c.record(batch, rows[0], c.recordBody(s, "I21", "1", date, total = 45_000, idp = 4_600)).expectError(422, "INT_ROW_MISMATCH").also {
            assertEquals("idp", it.read<String>("$.params.field"))
            assertEquals(4_700, it.read<Number>("$.params.expected").toInt())
        }
        // With the role FUEL_IDP naming no account, UC-PAY-003 E11 passes through.
        c.record(batch, rows[0], body).expectError(422, "PAY_SYSTEM_ACCOUNT_MISSING").also {
            assertEquals("FUEL_IDP", it.read<String>("$.params.role"))
        }
        c.role("FUEL_IDP", DteCodes.FUEL_IDP)
        val answer = c.record(batch, rows[0], body).andExpect(status().isOk)
        val invoice = c.invoiceJson(answer.read<String>("$.invoice.id"))
        assertEquals(45_000, invoice.read<Number>("$.total").toLong())
        assertEquals(4_700, invoice.read<Number>("$.idp").toLong())
        assertEquals(4_318, invoice.read<Number>("$.vat").toLong())
        val lines =
            c.query(
                "SELECT a.code, l.debit, l.credit FROM journal_entry_line l JOIN account a ON a.id = l.account_id WHERE l.entry_id = ? " +
                    "ORDER BY l.line_no",
                UUID.fromString(invoice.read<String>("$.entry.id")),
            )
        assertEquals(
            listOf(
                listOf(DteCodes.EXPENSE, 35_982L, 0L),
                listOf(DteCodes.FUEL_IDP, 4_700L, 0L),
                listOf(DteCodes.VAT_CREDIT, 4_318L, 0L),
                listOf(DteCodes.SUPPLIERS, 0L, 45_000L),
            ),
            lines.map { listOf(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) },
        )
    }
}
