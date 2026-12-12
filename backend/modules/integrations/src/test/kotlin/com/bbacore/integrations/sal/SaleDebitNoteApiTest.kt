package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-SAL-037 (slice 15d stage 5, BR-SAL-041): the debit note on a sale, its entry, its collection by receipts and its readers. */
class SaleDebitNoteApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    /** A receipt in cash of [amount] applied to the debit note [note]. */
    private fun receive(
        c: SalesCompany,
        n: SaleNoteDesk,
        note: String,
        amount: Long,
    ): ResultActions =
        n.desk.record(
            """{"customerId":"${c.credit}","receiptDate":"${c.today()}","form":"EFECTIVO","branchId":"${c.b1}","amount":$amount,""" +
                """"applications":[{"saleNoteId":"$note","amount":$amount}]}""",
        )

    @Test
    fun `TC-SAL-037-01 a debit note requested posts nothing and falls due after the customer's credit days`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val before = c.balance()
        val created = n.requestDebit(n.debitBody(sale)).andExpect(status().isCreated)
        assertEquals("PENDIENTE", created.read<String>("$.status"))
        assertEquals("NDV", created.read<String>("$.type"))
        assertEquals("NINGUNO", created.read<String>("$.refundForm"))
        assertTrue(created.read<String>("$.number").startsWith("NDV-${c.today().year}-"))
        assertEquals(listOf(10_000L, 8_929L, 1_071L), listOf("total", "base", "vat").map { created.read<Number>("$.$it").toLong() })
        assertEquals(c.today().plusDays(30).toString(), created.read<String>("$.dueDate"))
        assertNull(n.entry(created.read("$.id")))
        assertEquals(before, c.balance())
        assertEquals(
            1L,
            c
                .query(
                    "SELECT count(*) AS n FROM audit_event WHERE action = 'sale_note.request' AND entity_id = ?::uuid",
                    created.read<String>("$.id"),
                ).single()["n"]
                .long(),
        )
    }

    @Test
    fun `TC-SAL-037-02 the body and the sale it may be made on`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        listOf(
            n.debitBody(sale, reasonKind = "DEVOLUCION") to ("reasonKind" to "NOT_ALLOWED_VALUE"),
            n.debitBody(sale, reason = "") to ("reason" to "REQUIRED"),
            n.debitBody(sale, date = c.today().plusDays(1)) to ("noteDate" to "OUT_OF_RANGE"),
            n.debitBody(sale, lines = "[]") to ("lines" to "OUT_OF_RANGE"),
            n.debitBody(sale, lines = n.lines(1 to 0L)) to ("lines[0].amount" to "OUT_OF_RANGE"),
            n.debitBody(sale, lines = n.lines(1 to 1_000L, 1 to 2_000L)) to ("lines[1].saleLineNo" to "NOT_UNIQUE"),
            n.debitBody(sale, extra = """"refundForm":"SALDO"""") to ("refundForm" to "UNKNOWN_FIELD"),
        ).forEach { (body, error) ->
            n.requestDebit(body).expectError(400, "VALIDATION_FAILED").also {
                assertTrue(it.fieldErrors().any { f -> f.first == error.first && f.second == error.second }, "$error in ${it.body()}")
            }
        }
        // A credit note's form and reason are not a debit note's, and the reverse.
        n.request(n.body(sale, reasonKind = "AJUSTE")).expectError(400, "VALIDATION_FAILED")
        n.request(n.body(sale, form = "NINGUNO")).expectError(400, "VALIDATION_FAILED")
        // A line of another sale; the consumer final's sale; a voided sale; the window.
        n.requestDebit(n.debitBody(sale, lines = n.lines(2 to 1_000L))).expectError(400, "VALIDATION_FAILED")
        val consumer = c.issued(c.cash(listOf(c.line(c.service, 1000, 5_000))))
        n.requestDebit(n.debitBody(consumer)).expectError(409, "SAL_SALE_NOTE_NOT_ALLOWED").also {
            assertEquals("FINAL_CONSUMER", it.read<String>("$.params.reason"))
        }
        val voided = n.sale(40_000)
        c.void(voided, by = n.admin).andExpect(status().isOk)
        n.requestDebit(n.debitBody(voided)).expectError(409, "SAL_SALE_NOTE_NOT_ALLOWED").also {
            assertEquals("ANNULLED", it.read<String>("$.params.reason"))
        }
        n.reader.post("$SALE_NOTES/debit", n.debitBody(sale), key()).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(0L, n.count())
    }

    @Test
    fun `TC-SAL-038-30 authorising a debit note posts the receivable and the sales it copies and certifies it as NDEB`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.debitRequested(n.debitBody(sale))
        n.authorize(id, by = n.requester).expectError(403, "AUTH_FORBIDDEN")
        val owed = c.balance()
        val answer = n.authorize(id).andExpect(status().isOk)
        assertEquals("AUTORIZADA", answer.read<String>("$.status"))
        assertEquals("CERTIFICADO", answer.read<String>("$.fel.status"))
        // BR-SAL-041: the receivable debited on line 1, the base to the sale's own sales account, the IVA to the IVA debit account.
        val entry = checkNotNull(n.entry(id))
        assertEquals("VE", entry["type"])
        assertEquals("POSTED", entry["status"])
        assertEquals(10_000L, entry["total"].long())
        assertEquals(
            listOf(
                Triple<Any?, Long, Long>(Codes.RECEIVABLES, 10_000L, 0L),
                Triple<Any?, Long, Long>(Codes.SALES, 0L, 8_929L),
                Triple<Any?, Long, Long>(Codes.VAT_DEBIT, 0L, 1_071L),
            ),
            n.lines(id),
        )
        assertNull(n.costEntry(id))
        assertEquals(0L, n.movements(id).size.toLong())
        // The customer owes more, and its counter agrees with its documents (the aging reads the note as a document of its own).
        assertEquals(owed + 10_000, c.balance())
        assertEquals(emptyList<Any>(), c.drift())
        // The sale's own balance is not changed: the note is a document of its own.
        assertEquals(100_000L, n.desk.saleBalance(sale))
    }

    @Test
    fun `TC-SAL-038-31 a debit note is collected by receipts, aged and shown in the statement`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.debitRequested(n.debitBody(sale))
        // Not collectable before it is authorised and certified.
        receive(c, n, id, 4_000).expectError(409, "SAL_SALE_NOT_COLLECTABLE")
        n.authorized(id)
        val first = receive(c, n, id, 4_000).andExpect(status().isCreated)
        assertEquals(listOf(id), first.read<List<String>>("$.debitApplications[*].note.id"))
        assertEquals(6_000L, first.read<Number>("$.debitApplications[0].note.balance").toLong())
        receive(c, n, id, 6_001).expectError(422, "SAL_RECEIPT_ABOVE_BALANCE")
        assertEquals(emptyList<Any>(), c.drift())
        // The statement: the charge of the note on its date, the receipt as a credit; the open document is the note.
        val reader = signedIn(c.tenant, "sale.read", "receipt.read")
        val statement =
            reader
                .get(
                    "/api/v1/customers/${c.credit}/account-statement",
                    "from" to c.today().toString(),
                    "to" to c.today().toString(),
                ).andExpect(status().isOk)
        assertTrue(statement.read<List<String>>("$.movements[*].kind").contains("DEBIT_NOTE"))
        assertEquals(c.balance(), statement.read<Number>("$.closingBalance").toLong())
        assertEquals(listOf("DEBIT_NOTE"), statement.read<List<String>>("$.openDocuments[*].documentType").filter { it == "DEBIT_NOTE" })
        // While a receipt applies, the note cannot be cancelled (SAL_HAS_COLLECTIONS); once the receipt is voided it can.
        n.void(id).expectError(409, "SAL_HAS_COLLECTIONS")
        val receipt = first.read<String>("$.id")
        n.desk.void(receipt).andExpect(status().isOk)
        assertEquals(emptyList<Any>(), c.drift())
        n.void(id).andExpect(status().isOk)
        assertEquals("ANULADA", n.status(id))
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-038-33 the certifier's answers for a debit note, rejected or refusing its cancellation`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val owed = c.balance()
        // Rejected: the system cancels the note, its entry reversed and what it added given back; it has no stock to put out.
        mode(SimulatedMode.REJECT)
        val rejected = n.authorize(n.debitRequested(n.debitBody(sale))).andExpect(status().isOk)
        val first = rejected.read<String>("$.id")
        assertEquals("ANULADA", rejected.read<String>("$.status"))
        assertEquals("RECHAZADO", rejected.read<String>("$.fel.status"))
        assertEquals("VOIDED", checkNotNull(n.entry(first))["status"])
        assertEquals(false, c.query("SELECT stock_kept FROM sale_note WHERE id = ?::uuid", first).single()["stock_kept"])
        assertEquals(owed, c.balance())
        assertEquals(emptyList<Any>(), c.drift())
        // The certifier down, then up: the worker certifies it as NDEB; a refused cancellation leaves the note standing.
        mode(SimulatedMode.UNREACHABLE)
        val second = n.debitRequested(n.debitBody(sale))
        n.authorize(second).andExpect(status().isOk).also { assertEquals("PENDIENTE", it.read<String>("$.fel.status")) }
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("CERTIFICADO", n.felStatus(second))
        mode(SimulatedMode.REFUSE_CANCEL)
        val kept = n.void(second).andExpect(status().isOk)
        assertEquals("AUTORIZADA", kept.read<String>("$.status"))
        assertEquals("POSTED", checkNotNull(n.entry(second))["status"])
        assertEquals(owed + 10_000, c.balance())
        mode(SimulatedMode.SUCCEED)
        n.void(second).andExpect(status().isOk)
        assertEquals("ANULADA", n.status(second))
        assertEquals(owed, c.balance())
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-012-20 a cheque applied to a debit note is returned and the return voided`() {
        val c = company()
        val n = notes(c)
        val r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val sale = n.sale(100_000)
        val id = n.debitRequested(n.debitBody(sale))
        n.authorized(id)
        val owed = c.balance()
        val cheque =
            r.desk
                .record(
                    r.desk.body(listOf(id to 4_000L), form = "CHEQUE", bank = c.bank).replace("\"saleId\"", "\"saleNoteId\""),
                    by = r.treasurer,
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        assertEquals(owed - 4_000, c.balance())
        // The return gives back what the receipt took, to the note (its balance again 10 000).
        r.returned(cheque)
        assertEquals(owed, c.balance())
        assertEquals(emptyList<Any>(), c.drift())
        // Another receipt cannot take more than the note's balance while the return stands; the void of the return takes it again.
        r.voidReturn(cheque).andExpect(status().isOk)
        assertEquals(owed - 4_000, c.balance())
        assertEquals(emptyList<Any>(), c.drift())
        // The note, now collected in part, is not cancellable until its receipt is voided.
        n.void(id).expectError(409, "SAL_HAS_COLLECTIONS")
    }

    @Test
    fun `TC-SAL-037-03 the sale with a debit note cannot be voided while it stands`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.debitRequested(n.debitBody(sale))
        n.authorized(id)
        c.void(sale, by = n.admin).expectError(409, "SAL_HAS_NOTES")
    }

    @Test
    fun `TC-SAL-038-32 the debit note's entry agrees with its lines, its sale's credit lines and its lack of stock`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.debitRequested(n.debitBody(sale))
        n.authorized(id)
        val agree = "SELECT public.sale_note_entry_agrees('${c.tenant}', '$id')"
        val freeNote = "ALTER TABLE sale_note DISABLE TRIGGER sale_note_guard_tg"
        val freeEntry = "ALTER TABLE journal_entry DISABLE TRIGGER USER"
        val freeLines = "ALTER TABLE journal_entry_line DISABLE TRIGGER USER"
        val entry = "(SELECT entry_id FROM sale_note WHERE id = '$id')"
        // A debit note has no cost entry.
        c.refused(
            "a debit note has no cost entry and no stock movement",
            freeNote,
            "UPDATE sale_note SET cost_entry_id = entry_id WHERE id = '$id'",
            agree,
        )
        // Its entry is its own: its total.
        c.refused(
            "its entry must be its own, of its date and total",
            freeEntry,
            "UPDATE journal_entry SET total = total + 1 WHERE id = $entry",
            agree,
        )
        // Its lines: the sales credit is the sale's own account (here changed to the receivable), and the amounts.
        c.refused(
            "its entry debits the total to its receivables account",
            freeLines,
            "UPDATE journal_entry_line SET account_id = " +
                "(SELECT account_id FROM journal_entry_line m WHERE m.entry_id = $entry AND m.line_no = 1) " +
                "WHERE entry_id = $entry AND line_no = 2",
            agree,
        )
        c.refused(
            "its entry debits the total to its receivables account",
            freeLines,
            "UPDATE journal_entry_line SET credit = credit + 1 WHERE entry_id = $entry AND line_no = 3",
            agree,
        )
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-037-11 the database keeps the sale a debit note is on, its lines and its accounts`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val source = n.debitRequested(n.debitBody(sale))
        val user = UUID.randomUUID()
        val year = c.today().year
        val last = checkNotNull(c.counter("NDV", year))
        // A debit note on the consumer final's sale (here, the sale moved to it) is refused at its insert.
        val copy = UUID.randomUUID()
        val round = UUID.randomUUID()
        c.refused(
            "a debit note is on a certified sale that is no advance, no asset sale and not the consumer final's",
            "ALTER TABLE sale DISABLE TRIGGER USER",
            "UPDATE sale SET customer_id = '${c.finalConsumer}' WHERE id = '$sale'",
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'NDV' AND year = $year",
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', '${c.tenant}', " +
                "'SALE_NOTE', '$copy', 1, '2026-01-01')",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', 'SUBMIT', " +
                "'$user', '2026-01-01')",
            "CREATE TEMP TABLE forged AS SELECT * FROM sale_note WHERE id = '$source'",
            "UPDATE forged SET id = '$copy', number = 'NDV-$year-${"%06d".format(last + 1)}', current_round_id = '$round', " +
                "created_by = '$user', updated_by = '$user', customer_id = '${c.finalConsumer}'",
            "INSERT INTO sale_note SELECT * FROM forged",
        )
        // A line of a sale that carries no credit is refused by the lines' agreement (its text), and an authorisation with another
        // receivable account than the customer's own, by the guard.
        c.refused(
            "a debit note debits its customer's receivables account and credits the IVA debit account",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "SELECT tenant_id, current_round_id, 'APPROVE', '$user', now() FROM sale_note WHERE id = '$source'",
            "UPDATE sale_note SET status = 'AUTORIZADA', fel_status = 'PENDIENTE', authorised_by = '$user', authorised_at = now(), " +
                "updated_by = '$user', version = version + 1, vat_account_id = (SELECT account_id FROM system_account " +
                "WHERE role = 'SALES' LIMIT 1), receivable_account_id = " +
                "(SELECT account_id FROM system_account WHERE role = 'SALES' LIMIT 1) " +
                "WHERE id = '$source'",
        )
        // An application on a credit note (not a debit note's) is refused by the hold's own text.
        val ncv = n.requested(n.body(sale, lines = n.lines(1 to 1_000L)))
        n.authorized(ncv)
        val receipt = n.desk.recorded(n.desk.body(listOf(sale to 1_000L)))
        c.refused(
            "a debit note is collected only while authorised and certified",
            "ALTER TABLE receipt_application DISABLE TRIGGER USER",
            "INSERT INTO receipt_application (tenant_id, receipt_id, line_no, document_type, sale_note_id, amount, vat_withheld) " +
                "VALUES ('${c.tenant}', '$receipt', 2, 'SALE_NOTE', '$ncv', 1, 0)",
            "SELECT public.sale_note_holds('${c.tenant}', '$ncv')",
        )
        // A line of its sale that carries no credit (the sale line's base and advance base are 0) is refused by the lines' agreement.
        c.refused(
            "a debit note charges lines of its sale that carry a credit",
            "ALTER TABLE sale_line DISABLE TRIGGER USER",
            "UPDATE sale_line SET vat = base + vat, base = 0 WHERE sale_id = '$sale' AND line_no = 1",
            "SELECT public.sale_note_lines_agree('${c.tenant}', '$source')",
        )
    }

    @Test
    fun `TC-SAL-038-34 a debit note is authorised only on a sale still issued and certified, in the service and in the database`() {
        val c = company()
        val n = notes(c)
        // E5: the sale is voided between the request and the authorisation; the service refuses and the note stays pending.
        val voided = n.sale(100_000)
        val id = n.debitRequested(n.debitBody(voided))
        c.void(voided, by = n.admin).andExpect(status().isOk)
        n.authorize(id).expectError(409, "SAL_SALE_NOTE_NOT_ALLOWED").also {
            assertEquals("ANNULLED", it.read<String>("$.params.reason"))
        }
        assertEquals("PENDIENTE", n.status(id))
        // The database's own clause (sale_note_debit_sale_live), called on the voided sale's note; and on a live sale's, which passes.
        val clause = "a debit note is authorised only on a sale that is still issued and certified"
        c.refused(clause, "SELECT public.sale_note_debit_sale_live('${c.tenant}', '$id')")
        val live = n.sale(50_000)
        val liveNote = n.debitRequested(n.debitBody(live))
        assertNull(c.ownerError("SELECT public.sale_note_debit_sale_live('${c.tenant}', '$liveNote')"))
        // A sale that is not certified: the same text.
        c.refused(
            clause,
            "ALTER TABLE sale DISABLE TRIGGER USER",
            "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), void_requested_by = created_by WHERE id = '$live'",
            "SELECT public.sale_note_debit_sale_live('${c.tenant}', '$liveNote')",
        )
        // The trigger calls it: sale_note_check's NDV branch names the function, on the transition to AUTORIZADA only.
        val definition = c.query("SELECT pg_get_functiondef('public.sale_note_check()'::regprocedure) AS def").single()["def"] as String
        val branch = definition.substringAfter("IF NEW.type = 'NDV' THEN").substringBefore("RETURN NULL")
        assertTrue(branch.contains("NEW.status = 'AUTORIZADA' AND (TG_OP = 'INSERT' OR OLD.status <> 'AUTORIZADA')"), branch)
        assertTrue(branch.contains("sale_note_debit_sale_live(NEW.tenant_id, NEW.id)"), branch)
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-037-10 the database keeps a debit note's shape and its entry`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.debitRequested(n.debitBody(sale))
        // A debit note has no refund form but NINGUNO, a reason of its own, no co-signature and a due date on or after its date.
        c.refused(
            "sale_note_debit_shape_ck",
            "ALTER TABLE sale_note DISABLE TRIGGER USER",
            "UPDATE sale_note SET refund_form = 'SALDO' WHERE id = '$id'",
        )
        c.refused(
            "sale_note_debit_shape_ck",
            "ALTER TABLE sale_note DISABLE TRIGGER USER",
            "UPDATE sale_note SET reason_kind = 'DEVOLUCION' WHERE id = '$id'",
        )
        c.refused(
            "sale_note_debit_shape_ck",
            "ALTER TABLE sale_note DISABLE TRIGGER USER",
            "UPDATE sale_note SET due_date = note_date - 1 WHERE id = '$id'",
        )
        c.refused(
            "sale_note_debit_shape_ck",
            "ALTER TABLE sale_note DISABLE TRIGGER USER",
            "UPDATE sale_note SET due_date = NULL WHERE id = '$id'",
        )
        // A receipt cannot stand on a note that is not authorised and certified (sale_note_holds): the application of a pending one.
        val pending = n.debitRequested(n.debitBody(sale, lines = n.lines(1 to 2_000L)))
        val receipt = n.desk.recorded(n.desk.body(listOf(sale to 1_000L)))
        c.refused(
            "a debit note is collected only while authorised and certified",
            "ALTER TABLE receipt_application DISABLE TRIGGER USER",
            "INSERT INTO receipt_application (tenant_id, receipt_id, line_no, document_type, sale_note_id, amount, vat_withheld) " +
                "VALUES ('${c.tenant}', '$receipt', 2, 'SALE_NOTE', '$pending', 1, 0)",
            "SELECT public.sale_note_holds('${c.tenant}', '$pending')",
        )
        // And above its total.
        n.authorized(pending)
        c.refused(
            "its receipts apply",
            "ALTER TABLE receipt_application DISABLE TRIGGER USER",
            "INSERT INTO receipt_application (tenant_id, receipt_id, line_no, document_type, sale_note_id, amount, vat_withheld) " +
                "VALUES ('${c.tenant}', '$receipt', 2, 'SALE_NOTE', '$pending', 2001, 0)",
            "SELECT public.sale_note_holds('${c.tenant}', '$pending')",
        )
    }
}
