package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration

/** UC-SAL-034..041: the sales' fiscal credit notes (slice 15d stage 2, BR-SAL-002, BR-SAL-038, BR-SAL-040, BR-SAL-043, BR-SAL-044). */
class SaleNoteApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    /** An abono of [amount] on [sale], approved: what lowers a sale and is no money of the customer's (BR-SAL-050). */
    private fun abono(
        c: SalesCompany,
        sale: String,
        amount: Long,
    ) {
        val d = NoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        d.approved(d.requested(d.body("ABONO", amount, applications = d.applications(Triple(sale, false, amount)))))
    }

    @Test
    fun `TC-SAL-036-01 a credit note requested on a credit sale posts nothing`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val before = c.balance()
        val created = n.request(n.body(sale)).andExpect(status().isCreated).andExpect(header().string("ETag", "\"1\""))
        assertEquals("PENDIENTE", created.read<String>("$.status"))
        assertEquals("NCV", created.read<String>("$.type"))
        assertTrue(created.read<String>("$.number").startsWith("NCV-${c.today().year}-"))
        assertEquals(listOf(50_000L, 44_643L, 5_357L), listOf("total", "base", "vat").map { created.read<Number>("$.$it").toLong() })
        assertEquals(listOf(1), created.read<List<Int>>("$.lines[*].saleLineNo"))
        assertEquals(50_000L, created.read<Number>("$.lines[0].amount").toLong())
        // Nothing posted: no entry, no balance change, the sale still owes all.
        assertNull(n.entry(created.read("$.id")))
        assertEquals(before, c.balance())
        assertEquals(100_000L, n.desk.saleBalance(sale))
        assertNull(created.read<String?>("$.fel.status"))
        assertEquals(
            1L,
            c
                .query(
                    "SELECT count(*) AS n FROM audit_event WHERE action = 'sale_note.request' AND entity_id = ?::uuid",
                    created.read<String>("$.id"),
                ).single()["n"]
                .long(),
        )
        assertEquals(1L, n.count())
    }

    @Test
    fun `TC-SAL-036-02 the body`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        listOf(
            n.body(sale, reason = "") to ("reason" to "REQUIRED"),
            n.body(sale, reason = "r".repeat(501)) to ("reason" to "TOO_LONG"),
            n.body(sale, date = c.today().plusDays(1)) to ("noteDate" to "OUT_OF_RANGE"),
            n.body(sale, reasonKind = "OTRO") to ("reasonKind" to "NOT_ALLOWED_VALUE"),
            n.body(sale, form = "CHEQUE") to ("refundForm" to "NOT_ALLOWED_VALUE"),
            n.body(sale, lines = "[]") to ("lines" to "OUT_OF_RANGE"),
            n.body(sale, lines = null) to ("lines" to "REQUIRED"),
            n.body(sale, lines = n.lines(1 to 0L)) to ("lines[0].amount" to "OUT_OF_RANGE"),
            n.body(sale, lines = n.lines(1 to 10_000L, 1 to 20_000L)) to ("lines[1].saleLineNo" to "NOT_UNIQUE"),
            n.body(sale, lines = n.lines(1 to 10_000L), reasonKind = "ANULACION") to ("lines" to "NOT_ALLOWED_VALUE"),
            n.body(sale, extra = """"foo":1""") to ("foo" to "UNKNOWN_FIELD"),
        ).forEach { (body, error) ->
            n.request(body).expectError(400, "VALIDATION_FAILED").also {
                assertTrue(it.fieldErrors().any { f -> f.first == error.first && f.second == error.second }, "$error in ${it.body()}")
            }
        }
        assertEquals(0L, n.count())
        assertNull(c.counter("NCV"))
    }

    @Test
    fun `TC-SAL-036-03 the sale it may be made on`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        // A cash sale refunds nothing to a balance (E8); a credit sale refunds to its balance only (stage 4); the debit note is stage 5's (SaleDebitNoteApiTest).
        val cash = c.issued(c.cash(listOf(c.line(c.service, 1000, 5_000)), customer = c.customer(limit = 0)))
        n.request(n.body(cash)).expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED").also {
            assertEquals("NOT_CREDIT", it.read<String>("$.params.reason"))
        }
        n.request(n.body(sale, form = "EFECTIVO")).expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED").also {
            assertEquals("NOT_PAID", it.read<String>("$.params.reason"))
        }
        // A voided sale and an unknown one (E4, E2).
        val voided = n.sale(40_000)
        c.void(voided, by = n.admin).andExpect(status().isOk)
        n.request(n.body(voided)).expectError(409, "SAL_SALE_NOTE_NOT_ALLOWED").also {
            assertEquals("ANNULLED", it.read<String>("$.params.reason"))
        }
        n.request(n.body("00000000-0000-7000-8000-000000000001")).expectError(400, "VALIDATION_FAILED")
        // Without the permission.
        n.reader.post("$SALE_NOTES/credit", n.body(sale), key()).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(0L, n.count())
    }

    @Test
    fun `TC-SAL-036-04 the window, the sale's lines and the balance`() {
        val c = company()
        val n = notes(c)
        // E5: sixty days from the sale (BR-TAX-003).
        val old = n.sale(100_000)
        c.owner(
            "ALTER TABLE sale DISABLE TRIGGER USER",
            "UPDATE sale SET sale_date = '${c.today().minusDays(70)}' WHERE id = '$old'",
            "ALTER TABLE sale ENABLE TRIGGER USER",
        )
        n.request(n.body(old)).expectError(409, "SAL_SALE_NOTE_WINDOW_CLOSED").also {
            assertEquals(c.today().minusDays(10).toString(), it.read<String>("$.params.deadline"))
        }
        val sale = n.sale(100_000)
        n.request(n.body(sale, date = c.today().minusDays(1))).expectError(400, "VALIDATION_FAILED")
        // E6: a line carries at most its net, across its live notes (pending count).
        n.request(n.body(sale, lines = n.lines(1 to 100_001L))).expectError(422, "SAL_SALE_NOTE_ABOVE_SALE").also {
            assertEquals(100_000L, it.read<Number>("$.params.available").toLong())
        }
        n.requested(n.body(sale, lines = n.lines(1 to 70_000L)))
        n.request(n.body(sale, lines = n.lines(1 to 30_001L))).expectError(422, "SAL_SALE_NOTE_ABOVE_SALE").also {
            assertEquals(30_000L, it.read<Number>("$.params.available").toLong())
        }
        n.requested(n.body(sale, lines = n.lines(1 to 30_000L)))
        // A line of another sale.
        n.request(n.body(sale, lines = n.lines(2 to 1_000L))).expectError(400, "VALIDATION_FAILED")
        // E8 (BR-SAL-040 as revised, BR-SAL-050): the notes, the abonos and the IVA withheld never exceed the total; money received
        // bars no note, an abono is no money.
        val paid = n.sale(60_000)
        abono(c, paid, 40_000)
        n.request(n.body(paid, lines = n.lines(1 to 30_000L))).expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED").also {
            assertEquals("ABOVE_BALANCE", it.read<String>("$.params.reason"))
            assertEquals(20_000L, it.read<Number>("$.params.available").toLong())
        }
        n.requested(n.body(paid, lines = n.lines(1 to 20_000L)))
    }

    @Test
    fun `TC-SAL-036-05 a total annulment is the whole open total`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val created =
            n
                .request(
                    n.body(sale, lines = null, reasonKind = "ANULACION", reason = "Factura emitida por error"),
                ).andExpect(status().isCreated)
        assertEquals(100_000L, created.read<Number>("$.total").toLong())
        assertEquals("ANULACION", created.read<String>("$.reasonKind"))
        // The rest of the sale is taken: nothing to credit (E6), and no second annulment.
        n.request(n.body(sale, lines = null, reasonKind = "ANULACION")).expectError(422, "SAL_SALE_NOTE_ABOVE_SALE")
        n.request(n.body(sale)).expectError(422, "SAL_SALE_NOTE_ABOVE_SALE")
        // A sale of goods: its annulment takes back every unit (stage 3, BR-SAL-039).
        val goods = c.issued(c.body(listOf(c.line(c.goods, 1000, 5_000)), customer = c.credit))
        n.request(n.body(goods, lines = null, reasonKind = "ANULACION", goods = n.goods())).andExpect(status().isCreated).also {
            assertEquals(5_000L, it.read<Number>("$.total").toLong())
            assertEquals(1000L, it.read<Number>("$.lines[0].quantityReturned").toLong())
        }
        // A sale with an abono cannot be annulled whole: the note and the abono would exceed its total (E8).
        val paid = n.sale(60_000)
        abono(c, paid, 10_000)
        n.request(n.body(paid, lines = null, reasonKind = "ANULACION")).expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED")
    }

    @Test
    fun `TC-SAL-038-01 authorising posts the note, lowers the balance and certifies it`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.requested(n.body(sale))
        val owed = c.balance()
        val answer = n.authorize(id).andExpect(status().isOk).andExpect(header().string("ETag", "\"3\""))
        assertEquals("AUTORIZADA", answer.read<String>("$.status"))
        assertEquals("CERTIFICADO", answer.read<String>("$.fel.status"))
        assertNotNull(answer.read<String>("$.fel.series"))
        assertEquals(c.today().toString(), answer.read<String>("$.fel.bookDate"))
        assertEquals(c.today().withDayOfMonth(c.today().lengthOfMonth()).toString(), answer.read<String>("$.voidableUntil"))
        // The entry (BR-SAL-038): the base to the returns account, the IVA to the IVA debit account, the total credited to receivables.
        val entry = checkNotNull(n.entry(id))
        assertEquals("VE", entry["type"])
        assertEquals("POSTED", entry["status"])
        assertEquals(50_000L, entry["total"].long())
        assertEquals(
            listOf(
                Triple<Any?, Long, Long>(Codes.SALES_RETURNS, 44_643L, 0L),
                Triple<Any?, Long, Long>(Codes.VAT_DEBIT, 5_357L, 0L),
                Triple<Any?, Long, Long>(Codes.RECEIVABLES, 0L, 50_000L),
            ),
            n.lines(id),
        )
        assertEquals(answer.read<String>("$.number"), entry["reference"])
        // The balance of the sale and the customer's counter (C-005) fell with it; the counter agrees with its documents.
        assertEquals(50_000L, n.desk.saleBalance(sale))
        assertEquals(owed - 50_000, c.balance())
        assertEquals(emptyList<Any>(), c.drift())
        assertEquals(
            c.today().toString(),
            c.query("SELECT entry_date FROM journal_entry WHERE id = ?::uuid", entry["id"].toString()).single()["entry_date"].toString(),
        )
        assertEquals(
            2L,
            c
                .query(
                    "SELECT count(*) AS n FROM audit_event WHERE action IN ('sale_note.authorize', 'sale_note.certify') AND entity_id = ?::uuid",
                    id,
                ).single()["n"]
                .long(),
        )
    }

    /** BR-APR-008: the list and the page mark the note the session requested, and the server still refuses it (UC-SAL-034). */
    @Test
    fun `TC-SAL-034-03 barred marks the notes the session requested and still refuses them`() {
        val c = company()
        val n = notes(c)
        val id = n.requested(n.body(n.sale(80_000)), by = n.admin)
        val role = { by: TestClient -> by.get(SALE_NOTES).read<List<String?>>("$.items[?(@.id == '$id')].barred.role").singleOrNull() }

        assertEquals("SUBMITTER", role(n.admin))
        assertNull(role(n.authoriser), "another authoriser may decide it")
        assertNull(role(n.reader), "no authorising code: the permission's reason, not this field's")
        assertEquals("SUBMITTER", n.admin.get("$SALE_NOTES/$id").read<String>("$.barred.role"))
        n.authorize(id, by = n.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        n.reject(id, by = n.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        n.authorized(id)
        assertNull(role(n.admin), "an authorised note waits for nothing")
    }

    @Test
    fun `TC-SAL-038-02 who authorises, and in which state`() {
        val c = company()
        val n = notes(c)
        val id = n.requested(n.body(n.sale(100_000)))
        // E4: not its requester (BR-APR-002), not without the code, not at a stale version.
        n.authorize(id, by = n.requester).expectError(403, "AUTH_FORBIDDEN")
        n.authorize(id, version = 0).expectError(412, "VERSION_CONFLICT")
        n.authorize(id, by = n.reader).expectError(403, "AUTH_FORBIDDEN")
        assertEquals("PENDIENTE", n.status(id))
        n.authorized(id)
        // E3: a note is decided once.
        n.authorize(id, by = n.authoriser2).expectError(409, "SAL_SALE_NOTE_STATUS_INVALID").also {
            assertEquals("AUTORIZADA", it.read<String>("$.params.status"))
        }
        n.reject(id, by = n.authoriser2).expectError(409, "SAL_SALE_NOTE_STATUS_INVALID")
        n.withdraw(id).expectError(409, "SAL_SALE_NOTE_STATUS_INVALID")
        // The administrator who requested a note cannot authorise it either.
        val own = n.requested(n.body(n.sale(80_000)), by = n.admin)
        n.authorize(own, by = n.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
    }

    @Test
    fun `TC-SAL-038-03 what the sale and the receipts left is read again at the authorisation`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.requested(n.body(sale, lines = n.lines(1 to 80_000L)))
        // An abono took 40 000 after the request: the credit of 80 000 and the abono would exceed the total (E8).
        abono(c, sale, 40_000)
        n.authorize(id).expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED").also {
            assertEquals("ABOVE_BALANCE", it.read<String>("$.params.reason"))
            assertEquals(60_000L, it.read<Number>("$.params.available").toLong())
        }
        assertEquals("PENDIENTE", n.status(id))
        // A sale voided meanwhile takes no note (E5).
        val other = n.sale(50_000)
        val second = n.requested(n.body(other))
        c.void(other, by = n.admin).andExpect(status().isOk)
        n.authorize(second).expectError(409, "SAL_SALE_NOTE_NOT_ALLOWED")
    }

    @Test
    fun `TC-SAL-038-04 the certifier's answers, pending then rejected`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val owed = c.balance()
        // The certifier is down: the note is authorised and posted, its DTE pending, its month held (BR-PER-005).
        mode(SimulatedMode.UNREACHABLE)
        val id = n.requested(n.body(sale))
        n.authorize(id).andExpect(status().isOk).also {
            assertEquals("AUTORIZADA", it.read<String>("$.status"))
            assertEquals("PENDIENTE", it.read<String>("$.fel.status"))
        }
        assertEquals(owed - 50_000, c.balance())
        assertEquals("UNREACHABLE", c.query("SELECT fel_last_error FROM sale_note WHERE id = ?::uuid", id).single()["fel_last_error"])
        // The worker retries it; the certifier answers (E-pending resolves).
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("CERTIFICADO", n.felStatus(id))
        assertNull(c.query("SELECT fel_last_error FROM sale_note WHERE id = ?::uuid", id).single()["fel_last_error"])
        // Rejected: the system cancels the note, its entry reversed and the balance given back (BR-SAL-043).
        mode(SimulatedMode.REJECT)
        val second = n.requested(n.body(sale, lines = n.lines(1 to 20_000L)))
        val rejected = n.authorize(second).andExpect(status().isOk)
        assertEquals("ANULADA", rejected.read<String>("$.status"))
        assertEquals("RECHAZADO", rejected.read<String>("$.fel.status"))
        assertEquals("VOIDED", checkNotNull(n.entry(second))["status"])
        assertEquals(owed - 50_000, c.balance())
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-038-05 a note waiting for the certifier holds its month`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        mode(SimulatedMode.UNREACHABLE)
        val id = n.requested(n.body(sale))
        n.authorized(id)
        val period = c.periods.getValue(c.today().year).getValue(c.today().monthValue)
        val checks = signedIn(c.tenant, "period.read", "sale.read")

        fun waiting() =
            checks
                .get("/api/v1/periods/$period/checks")
                .read<List<Map<String, Any?>>>("$.items[?(@.code == 'SAL_SALES_FEL_WAITING')]")
                .single()
        assertEquals(listOf(false, 1, "SALE"), waiting().let { listOf(it["passed"], it["count"], it["holder"]) })
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("CERTIFICADO", n.felStatus(id))
        assertEquals(listOf(true, 0), waiting().let { listOf(it["passed"], it["count"]) })
    }

    @Test
    fun `TC-SAL-025-05 the statement reads a credit note on its date and in the opening balance after it`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000, date = c.today().minusDays(3))
        val id = n.requested(n.body(sale, date = c.today().minusDays(2)))
        n.authorized(id)
        val reader = signedIn(c.tenant, "sale.read", "receipt.read")
        val path = "/api/v1/customers/${c.credit}/account-statement"
        val today = c.today().toString()
        // From the sale: the note is a credit of its own on its date, and the closing is the stored balance.
        val whole = reader.get(path, "from" to c.today().minusDays(3).toString(), "to" to today).andExpect(status().isOk)
        assertEquals(listOf("SALE", "SALE_NOTE"), whole.read<List<String>>("$.movements[*].kind"))
        assertEquals(c.balance(), whole.read<Number>("$.closingBalance").toLong())
        // From today, after the note: the opening balance already carries it (the aging's as-of reading) and no movement shows it.
        val later = reader.get(path, "from" to today, "to" to today).andExpect(status().isOk)
        assertEquals(50_000L, later.read<Number>("$.openingBalance").toLong())
        assertEquals(emptyList<String>(), later.read<List<String>>("$.movements[*].kind"))
        // The cancellation charges it back on its own day, and the opening balance of a later day carries both.
        n.void(id).andExpect(status().isOk)
        val voided = reader.get(path, "from" to c.today().minusDays(3).toString(), "to" to today)
        assertEquals(listOf("SALE", "SALE_NOTE", "SALE_NOTE_VOID"), voided.read<List<String>>("$.movements[*].kind"))
        assertEquals(c.balance(), voided.read<Number>("$.closingBalance").toLong())
    }

    @Test
    fun `TC-SAL-039-01 a note rejected`() {
        val c = company()
        val n = notes(c)
        val id = n.requested(n.body(n.sale(100_000)))
        n.reject(id, by = n.requester).expectError(403, "AUTH_FORBIDDEN")
        val own = n.requested(n.body(n.sale(80_000)), by = n.admin)
        n.reject(own, by = n.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        n.reject(id, reason = "").expectError(400, "VALIDATION_FAILED")
        val rejected = n.reject(id).andExpect(status().isOk)
        assertEquals("RECHAZADA", rejected.read<String>("$.status"))
        assertEquals("No procede", rejected.read<String>("$.rejectionReason"))
        assertNull(n.entry(id))
        assertEquals(0L, c.query("SELECT count(*) AS n FROM journal_entry WHERE document_type = 'SALE_NOTE'").single()["n"].long())
    }

    @Test
    fun `TC-SAL-040-01 the requester withdraws a pending note`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.requested(n.body(sale))
        n.withdraw(id, by = n.authoriser).expectError(403, "AUTH_FORBIDDEN")
        n.withdraw(id, by = n.admin).expectError(403, "AUTH_FORBIDDEN")
        assertEquals("RETIRADA", n.withdraw(id).andExpect(status().isOk).read<String>("$.status"))
        n.authorize(id).expectError(409, "SAL_SALE_NOTE_STATUS_INVALID")
        // Its credit is free again.
        n.requested(n.body(sale, lines = n.lines(1 to 100_000L)))
    }

    @Test
    fun `TC-SAL-041-01 an authorised note cancelled within its month`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val owed = c.balance()
        val id = n.requested(n.body(sale))
        n.authorized(id)
        // E5, BR-APR-007: neither the requester nor the authoriser; the permission; the version.
        assertEquals("AUTORIZADA", n.status(id))
        n.void(id, by = n.requester).expectError(403, "AUTH_FORBIDDEN")
        n.void(id, version = 0).expectError(412, "VERSION_CONFLICT")
        val cancelled = n.void(id).andExpect(status().isOk)
        assertEquals("ANULADA", cancelled.read<String>("$.status"))
        assertEquals("ANULADO", cancelled.read<String>("$.fel.status"))
        assertNotNull(cancelled.read<String>("$.voidedAt"))
        // Its entry is reversed and the sale owes its whole balance again.
        assertEquals("VOIDED", checkNotNull(n.entry(id))["status"])
        assertEquals(owed, c.balance())
        assertEquals(100_000L, n.desk.saleBalance(sale))
        assertEquals(emptyList<Any>(), c.drift())
        // A cancelled note takes no second cancellation, and its credit is free again.
        n.void(id).expectError(409, "SAL_SALE_NOTE_STATUS_INVALID")
        n.requested(n.body(sale, lines = n.lines(1 to 100_000L)))
    }

    @Test
    fun `TC-SAL-041-02 the cancellation refused by the certifier, and the author's bar`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.requested(n.body(sale), by = n.admin)
        n.authorized(id)
        // The requester (an administrator) and the authoriser may not cancel (BR-APR-007).
        n.void(id, by = n.admin).expectError(422, "JRN_VOID_BY_AUTHOR")
        n.void(id, by = n.authoriser).expectError(403, "AUTH_FORBIDDEN")
        val both = signedIn(c.tenant, SALE_NOTE_AUTHORIZE, "sale.void", "sale.read")
        val second = n.requested(n.body(sale, lines = n.lines(1 to 10_000L)))
        n.authorized(second, by = both)
        n.void(second, by = both).expectError(422, "JRN_VOID_BY_AUTHOR")
        // The certifier refuses: the note stands, with its code (E12's pattern).
        mode(SimulatedMode.REFUSE_CANCEL)
        val refused = n.void(second).andExpect(status().isOk)
        assertEquals("AUTORIZADA", refused.read<String>("$.status"))
        assertEquals("CERTIFICADO", refused.read<String>("$.fel.status"))
        assertEquals("5.3", refused.read<String>("$.fel.cancelRefusalCode"))
        assertEquals("POSTED", checkNotNull(n.entry(second))["status"])
        mode(SimulatedMode.SUCCEED)
        n.void(second).andExpect(status().isOk)
        assertEquals("ANULADA", n.status(second))
    }

    @Test
    fun `TC-SAL-041-03 after its month a note is not cancelled`() {
        val c = company()
        val n = notes(c)
        val id = n.requested(n.body(n.sale(100_000)))
        n.authorized(id)
        // E4 (a-12): the end of the note's own month; a person signs in after the clock moves (the tokens are short).
        clock.advance(Duration.ofDays(40))
        val late = signedIn(c.tenant, "sale.void", "sale.read")
        late.post("$SALE_NOTES/$id/void", """{"reason":"Tarde"}""", ifMatch(n.version(id))).expectError(422, "SAL_VOID_WINDOW_CLOSED")
        assertEquals("AUTORIZADA", n.status(id))
    }

    @Test
    fun `TC-SAL-004-18 a sale with a live credit note is not voided`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.requested(n.body(sale))
        n.authorized(id)
        // The note counts as collected (BR-SAL-009): the sale is voided only after the note is cancelled.
        c.void(sale, by = n.admin).expectError(409, "SAL_HAS_COLLECTIONS")
        n.void(id).andExpect(status().isOk)
        c.void(sale, by = n.admin).andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-034-01 the list and the page of a note`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val first = n.requested(n.body(sale, lines = n.lines(1 to 10_000L)))
        val second = n.requested(n.body(sale, lines = n.lines(1 to 20_000L)))
        n.authorized(second)
        val all = n.reader.get(SALE_NOTES).andExpect(status().isOk)
        // The default order: date, then number, descending.
        assertEquals(listOf(second, first), all.read<List<String>>("$.items[*].id"))
        assertEquals(listOf(second), n.reader.get(SALE_NOTES, "status" to "AUTORIZADA").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(first), n.reader.get(SALE_NOTES, "status" to "PENDIENTE").read<List<String>>("$.items[*].id"))
        assertEquals(
            2,
            n.reader
                .get(SALE_NOTES, "saleId" to sale, "type" to "NCV")
                .read<List<String>>("$.items[*].id")
                .size,
        )
        assertEquals(
            listOf(first, second),
            n.reader.get(SALE_NOTES, "sort" to "total").read<List<String>>("$.items[*].id"),
        )
        n.reader.get(SALE_NOTES, "sort" to "color").expectError(400, "SORT_FIELD_INVALID")
        n.reader.get(SALE_NOTES, "status" to "X").expectError(400, "QUERY_PARAM_INVALID")
        val page = n.note(second).andExpect(status().isOk)
        assertEquals(sale, page.read<String>("$.saleId"))
        assertTrue(page.read<String>("$.entryNumber").startsWith("VE-"))
        // Another company's note answers 404 (ADR-0004).
        val other = company()
        signedIn(other.tenant, "sale.read").get("$SALE_NOTES/$second").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, "customer.read").get(SALE_NOTES).expectError(403, "AUTH_FORBIDDEN")
    }
}
