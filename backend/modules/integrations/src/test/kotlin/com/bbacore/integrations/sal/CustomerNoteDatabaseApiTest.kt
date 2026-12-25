package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-SAL-030 TC-09 to TC-14 and UC-SAL-032 TC-04: the database keeps a customer note, its applications, its entry and the
 * customer's balance together, whoever writes them (migrations `sal_customer_note`, `sal_receivable_documents` and
 * `apr_customer_note_withdraw`). Each break runs as the owner role in one transaction and asserts the text of the check that refuses it.
 */
class CustomerNoteDatabaseApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): NoteDesk = NoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    /** A note written by hand as the application writes it: its round with its SUBMIT step, then the note. */
    private fun forgeNote(
        c: SalesCompany,
        requester: UUID,
        counter: UUID = c.account("613010103"),
        status: String = "PENDIENTE",
        extra: String = "",
        extraValues: String = "",
    ): Array<String> {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val date = c.today()
        return arrayOf(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', '${c.tenant}', " +
                "'CUSTOMER_NOTE', '$id', 1, '2026-01-01')",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', 'SUBMIT', " +
                "'$requester', '2026-01-01')",
            "INSERT INTO customer_note (id, tenant_id, number, customer_id, kind, note_date, branch_id, amount, counter_account_id, " +
                "reason, due_date, current_round_id, status, created_by, updated_by$extra) VALUES ('$id', '${c.tenant}', " +
                "'NRC-${date.year}-9${(10_000..99_999).random()}', '${c.credit}', 'CARGO', '$date', '${c.b1}', 5000, '$counter', " +
                "'Forjada', '$date', '$round', '$status', '$requester', '$requester'$extraValues)",
        )
    }

    /** SQL that copies the entry of posted cargo [from] as the entry of [note] (its document), with its lines. */
    private fun entryFor(
        c: SalesCompany,
        note: String,
        from: String,
        n: NoteDesk,
        entry: UUID = UUID.randomUUID(),
        debitAccount: UUID? = null,
        reference: String? = null,
    ): Array<String> {
        val source = checkNotNull(n.entry(from))["id"]
        val year = c.today().year
        val last = c.counter("AJ", year)
        val number = "AJ-$year-${"%06d".format((last ?: 0) + 1)}"
        return arrayOf(
            if (last == null) {
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', 'AJ', $year, 1)"
            } else {
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'AJ' AND year = $year"
            },
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose, document_date) " +
                "SELECT '$entry', tenant_id, '$number', type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "(SELECT ${reference?.let {
                    "'$it'"
                } ?: "number"} FROM customer_note WHERE id = '$note'), now(), created_by, now(), updated_by, document_type, '$note', " +
                "document_purpose, document_date FROM journal_entry WHERE id = '$source'",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                "business_line_id, project_id) SELECT tenant_id, '$entry', line_no, " +
                (if (debitAccount == null) "account_id" else "CASE WHEN line_no = 1 THEN '$debitAccount'::uuid ELSE account_id END") +
                ", debit, credit, branch_id, " +
                "cost_center_id, business_line_id, project_id FROM journal_entry_line WHERE entry_id = '$source'",
        )
    }

    @Test
    fun `TC-SAL-030-09 the database keeps the note and its decision`() {
        val c = company()
        val n = notes(c)
        val pending = n.requested()
        val posted = n.requested()
        n.approved(posted)
        val user = UUID.randomUUID()
        val requester = c.query("SELECT created_by FROM customer_note WHERE id = ?::uuid", posted).single()["created_by"]

        c.refused(
            "only the status and the decision's columns change",
            "UPDATE customer_note SET amount = amount + 1, version = version + 1 WHERE id = '$pending'",
        )
        c.refused("version goes up by one", "UPDATE customer_note SET status = 'RETIRADA' WHERE id = '$pending'")
        c.refused(
            "CONTABILIZADA only with its round approved by the updater",
            "UPDATE customer_note SET status = 'CONTABILIZADA', version = version + 1, updated_by = '$user' WHERE id = '$pending'",
        )
        c.refused(
            "RETIRADA only with its round withdrawn by its requester",
            "UPDATE customer_note SET status = 'RETIRADA', version = version + 1, updated_by = '$requester' WHERE id = '$pending'",
        )
        c.refused(
            "is not a change of BR-SAL-036",
            "UPDATE customer_note SET status = 'ANULADA', version = version + 1 WHERE id = '$pending'",
        )
        c.refused(
            "voided by a person who neither requested nor approved it",
            "UPDATE customer_note SET status = 'ANULADA', version = version + 1, updated_by = '$requester', voided_by = '$requester', " +
                "voided_at = now(), void_reason = 'x' WHERE id = '$posted'",
        )
        val abono = n.requested(n.body("ABONO", 10_000, applications = n.applications(Triple(n.desk.sale(50_000), false, 10_000L))))
        c.refused("an application is written once with its note", "DELETE FROM customer_note_application WHERE note_id = '$abono'")
        c.refused(
            "an application is written once with its note",
            "UPDATE customer_note_application SET amount = 1 WHERE note_id = '$abono'",
        )
    }

    @Test
    fun `TC-SAL-030-15 the new note's round, its counter account and its fee`() {
        val c = company()
        val requester = UUID.randomUUID()
        // A note written as the application writes it is accepted (the control of every break below).
        assertNull(c.ownerError(*forgeNote(c, requester)))
        c.refused("a new note is PENDIENTE at version 1", *forgeNote(c, requester, status = "CONTABILIZADA"))
        val text = "the counter account is an active posting account no system role names and no bank account uses"
        c.refused(text, *forgeNote(c, requester, counter = c.account(Codes.SALES)))
        c.refused(text, *forgeNote(c, requester, counter = c.account(Codes.BANK)))
        // The fee case: a movement and a return that do not agree with the note's amount.
        val r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val receipt = r.cheque(listOf(r.sale(100_000) to 100_000L))
        r.returned(receipt)
        val returnId = r.returnsOf(receipt).single()["id"]
        val movement =
            r.treasurer
                .post(
                    "/api/v1/bank-movements",
                    """{"kind":"NOTA_DEBITO_BANCARIA","bankAccountId":"${c.bank}","date":"${c.today()}","amount":12500,""" +
                        """"bankReference":"ND-1","concept":"Comisión","counterpartAccountId":"${c.account("613010103")}"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.refused(
            "a fee cargo is for exactly the live debit movement of the returned cheque's bank account",
            *forgeNote(c, requester, extra = ", receipt_return_id, bank_movement_id", extraValues = ", '$returnId', '$movement'"),
        )
    }

    @Test
    fun `TC-SAL-030-11 a sale with a posted abono is not voided`() {
        val c = company()
        val n = notes(c)
        val sale = n.desk.sale(100_000)
        val abono = n.requested(n.body("ABONO", 40_000, applications = n.applications(Triple(sale, false, 40_000L))))
        n.approved(abono)
        val user = UUID.randomUUID()
        c.void(sale).expectError(409, "SAL_HAS_COLLECTIONS")
        // sale_note_applications_tg over sale_receipts_hold: asked (its CANCEL row open, as the service writes it), as sale_guard lets
        // it pass (it guards the receipts alone).
        c.refused(
            "has a posted receipt or abono",
            "INSERT INTO sale_fel_outbox (id, tenant_id, sale_id, action, next_attempt_at, created_at) VALUES ('${UUID.randomUUID()}', " +
                "'${c.tenant}', '$sale', 'CANCEL', now(), now())",
            "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = '$user', ${GOODS_SAID}version = version + 1 WHERE id = '$sale'",
        )
    }

    @Test
    fun `TC-SAL-030-13 the stored balance cannot drift and a collected cargo is held`() {
        val c = company()
        val n = notes(c)
        val cargo = n.requested(n.body(amount = 20_000))
        n.approved(cargo)
        // A second cargo keeps the balance above the first's amount, so the hold, not the balance's check, refuses the annulment.
        n.approved(n.requested(n.body(amount = 20_000)))
        n.receiptOnCargo(cargo, 5_000).andExpect(status().isCreated)
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        c.owner("UPDATE customer_balance SET balance = balance + 1 WHERE customer_id = '${c.credit}'")
        assertEquals(1, c.drift().size)
        c.owner("UPDATE customer_balance SET balance = balance - 1 WHERE customer_id = '${c.credit}'")
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        // customer_note_holds (called by customer_note_check on the note's own change): the direct call only gets past customer_note_agrees.
        val user = UUID.randomUUID()
        c.refused(
            "has a receipt or an abono applied",
            "UPDATE customer_note SET status = 'ANULADA', version = version + 1, voided_at = now(), voided_by = '$user', " +
                "void_reason = 'x', updated_by = '$user' WHERE id = '$cargo'",
            "SELECT public.customer_note_holds('${c.tenant}', '$cargo')",
        )
    }

    @Test
    fun `TC-SAL-030-14 customer_note_agrees breaks`() {
        val c = company()
        val n = notes(c)
        val posted = n.requested(n.body(amount = 20_000))
        n.approved(posted)
        val approver = c.idOf(n.approver)

        /** SQL that posts [note] by hand: the round's APPROVE step, then the note CONTABILIZADA over [entry] and [receivable]. */
        fun approvedBy(
            note: String,
            entry: Any?,
            receivable: String,
        ): Array<String> {
            val round = c.query("SELECT current_round_id FROM customer_note WHERE id = ?::uuid", note).single()["current_round_id"]
            return arrayOf(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', " +
                    "'APPROVE', " +
                    "'$approver', now())",
                "UPDATE customer_note SET status = 'CONTABILIZADA', entry_id = '$entry', receivable_account_id = $receivable, " +
                    "version = version + 1, updated_by = '$approver' WHERE id = '$note'",
            )
        }
        // An entry that is not named for this note (its reference is another) is not its own.
        val first = n.requested(n.body(amount = 20_000))
        val own = UUID.randomUUID()
        c.refused(
            "its entry must be its own, of its date and amount",
            *entryFor(c, first, posted, n, entry = own, reference = "OTRA"),
            *approvedBy(first, own, "(SELECT account_id FROM journal_entry_line WHERE entry_id = '$own' AND line_no = 1)"),
            "SET CONSTRAINTS ALL IMMEDIATE",
        )
        // An entry whose debit line is not the note's receivable account is not a cargo's.
        val second = n.requested(n.body(amount = 20_000))
        val entry = UUID.randomUUID()
        c.refused(
            "its entry debits and credits as a cargo or an abono does",
            *entryFor(c, second, posted, n, entry = entry),
            *approvedBy(second, entry, "'${c.account(Codes.RECEIVABLES_SIBLING)}'"),
            "SET CONSTRAINTS ALL IMMEDIATE",
        )
        // A pending note has no entry: an entry of the document naming it is refused.
        val pending = n.requested(n.body(amount = 20_000))
        c.refused("an entry of a customer note is that note's entry", *entryFor(c, pending, posted, n), "SET CONSTRAINTS ALL IMMEDIATE")
    }

    @Test
    fun `TC-SAL-030-12 the copied credit lines are exempt, a debit line is not (BR-JRN-016)`() {
        val c = company()
        val n = notes(c)
        val posted = n.requested(n.body(amount = 5_000))
        n.approved(posted)
        val pending = n.requested(n.body(amount = 5_000))
        // A debit line is not a copy: on an account deactivated since, the entry's line is refused whatever the document.
        c.refused(
            "a manual entry uses active posting accounts",
            "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${n.counter}'",
            *entryFor(c, pending, posted, n, debitAccount = n.counter),
        )
        // The credit line (the counter account) is exempt from the active check as a copy, so the note's own agreement proves it: a
        // note posted by hand over a counter account deactivated since is refused by customer_note_agrees.
        val round = c.query("SELECT current_round_id FROM customer_note WHERE id = ?::uuid", pending).single()["current_round_id"]
        val approver = c.idOf(n.approver)
        val entry = UUID.randomUUID()
        c.refused(
            "a cargo credits an active posting account no system role names and no bank account uses",
            "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${n.counter}'",
            *entryFor(c, pending, posted, n, entry = entry),
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', 'APPROVE', " +
                "'$approver', now())",
            "UPDATE customer_note SET status = 'CONTABILIZADA', entry_id = '$entry', " +
                "receivable_account_id = (SELECT account_id FROM journal_entry_line WHERE entry_id = '$entry' AND line_no = 1), " +
                "version = version + 1, updated_by = '$approver' WHERE id = '$pending'",
            "SET CONSTRAINTS ALL IMMEDIATE",
        )
        assertEquals("PENDIENTE", n.status(pending))
    }

    @Test
    fun `TC-SAL-032-04 a round is withdrawn only for the subjects that allow it`() {
        val c = company()
        val n = notes(c)
        val user = UUID.randomUUID()

        fun withdrawn(subject: String): Array<String> {
            val round = UUID.randomUUID()
            return arrayOf(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', " +
                    "'${c.tenant}', " +
                    "'$subject', '${UUID.randomUUID()}', 1, '2026-01-01')",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', 'SUBMIT', " +
                    "'$user', '2026-01-01')",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', " +
                    "'WITHDRAW', '$user', '2026-01-02')",
            )
        }
        assertNull(c.ownerError(*withdrawn("CUSTOMER_NOTE")))
        c.refused("a SAT_PAYMENT round is not withdrawn", *withdrawn("SAT_PAYMENT"))
        val definition =
            c
                .query(
                    "SELECT pg_get_constraintdef(oid) AS d FROM pg_constraint WHERE conname = 'approval_round_withdrawn_ck'",
                ).first()["d"] as String
        assertTrue(definition.contains("CUSTOMER_NOTE"), definition)
        val id = n.requested()
        n.withdraw(id).andExpect(status().isOk)
        assertEquals("WITHDRAWN", c.query("SELECT status FROM approval_round WHERE subject_id = ?::uuid", id).single()["status"])
    }
}
