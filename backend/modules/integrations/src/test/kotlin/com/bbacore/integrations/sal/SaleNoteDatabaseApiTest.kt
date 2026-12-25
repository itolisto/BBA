package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * UC-SAL-036 TC-DB and UC-SAL-038 TC-DB: the database keeps a sale note, its lines, its entry and the sale's balance together, whoever
 * writes them (migration `sal_sale_note`). Each break runs as the owner role in one transaction and asserts the text of the check that
 * refuses it.
 */
class SaleNoteDatabaseApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    @Test
    fun `TC-SAL-036-10 a note's lines are written once and agree with the note`() {
        val c = company()
        val n = notes(c)
        val sale = c.issued(c.body(listOf(c.line(c.service, 1000, 60_000), c.line(c.service, 1000, 40_000))))
        val id = n.requested(n.body(sale, lines = n.lines(1 to 10_000L)))
        c.refused("a line is written once with its note", "UPDATE sale_note_line SET amount = 1, base = 1, vat = 0 WHERE note_id = '$id'")
        c.refused("a line is written once with its note", "DELETE FROM sale_note_line WHERE note_id = '$id'")
        // A stray second line: the lines no longer add up to the note (deferred, at commit).
        c.refused(
            "its lines number 1 to",
            "INSERT INTO sale_note_line (tenant_id, note_id, line_no, sale_id, sale_line_no, quantity_returned, amount, base, vat) " +
                "SELECT tenant_id, note_id, 2, sale_id, 2, 0, amount, base, vat FROM sale_note_line WHERE note_id = '$id'",
        )
    }

    @Test
    fun `TC-SAL-038-10 the decision's transitions`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val pending = n.requested(n.body(sale))
        val user = UUID.randomUUID()
        c.refused(
            "AUTORIZADA only with its round approved by the updater",
            "UPDATE sale_note SET status = 'AUTORIZADA', fel_status = 'PENDIENTE', version = version + 1, updated_by = '$user' " +
                "WHERE id = '$pending'",
        )
        c.refused(
            "RETIRADA only with its round withdrawn by its requester",
            "UPDATE sale_note SET status = 'RETIRADA', version = version + 1, updated_by = '$user' WHERE id = '$pending'",
        )
        c.refused("is not a change of BR-SAL-002", "UPDATE sale_note SET status = 'ANULADA', version = version + 1 WHERE id = '$pending'")
        val approved = n.requested(n.body(sale, lines = n.lines(1 to 10_000L)))
        n.authorized(approved)
        c.refused(
            "cancelled by a person who neither requested nor authorised it",
            "UPDATE sale_note SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = created_by, updated_by = created_by, version = version + 1 WHERE id = '$approved'",
        )
        c.refused(
            "cancelled by a person who neither requested nor authorised it",
            "UPDATE sale_note SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = authorised_by, updated_by = authorised_by, version = version + 1 WHERE id = '$approved'",
        )
        c.refused(
            "only the decision's columns change",
            "UPDATE sale_note SET reason = 'otra', fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = '$user', updated_by = '$user', version = version + 1 WHERE id = '$approved'",
        )
    }

    @Test
    fun `TC-SAL-038-11 the note's entry and the sale's balance`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.requested(n.body(sale))
        n.authorized(id)
        val entry = checkNotNull(n.entry(id))["id"]
        // An entry copied under a pending note's id is not that note's entry: refused at commit.
        val other = n.requested(n.body(sale, lines = n.lines(1 to 5_000L)))
        val copy = UUID.randomUUID()
        val year = c.today().year
        val last = checkNotNull(c.counter("VE", year))
        c.refused(
            "an entry of a sale note is that note's entry",
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'VE' AND year = $year",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose, document_date) " +
                "SELECT '$copy', tenant_id, 'VE-$year-${"%06d".format(
                    last + 1,
                )}', type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, now(), created_by, now(), updated_by, document_type, '$other', document_purpose, document_date " +
                "FROM journal_entry WHERE id = '$entry'",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                "business_line_id, project_id) SELECT tenant_id, '$copy', line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                "business_line_id, project_id FROM journal_entry_line WHERE entry_id = '$entry'",
        )
        // A sale with a live credit note is not cancelled by the database either (sale_receipts_hold).
        val user = UUID.randomUUID()
        c.refused(
            "has a posted receipt or abono",
            "INSERT INTO sale_fel_outbox (id, tenant_id, sale_id, action, next_attempt_at, created_at) VALUES ('${UUID.randomUUID()}', " +
                "'${c.tenant}', '$sale', 'CANCEL', now(), now())",
            "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = '$user', ${GOODS_SAID}version = version + 1 WHERE id = '$sale'",
        )
    }

    @Test
    fun `TC-SAL-036-12 a note copies its sale and a DTE is booked as the sale's is`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val source = n.requested(n.body(sale))
        val other = c.customer()
        val copy = UUID.randomUUID()
        val round = UUID.randomUUID()
        val requester = UUID.randomUUID()
        val year = c.today().year
        val last = checkNotNull(c.counter("NCV", year))
        // The note as the application writes it, but for another customer than its sale's: refused at commit.
        c.refused(
            "a note copies its sale's customer",
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'NCV' AND year = $year",
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', '${c.tenant}', " +
                "'SALE_NOTE', '$copy', 1, '2026-01-01')",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', 'SUBMIT', " +
                "'$requester', '2026-01-01')",
            "CREATE TEMP TABLE forged AS SELECT * FROM sale_note WHERE id = '$source'",
            "UPDATE forged SET id = '$copy', number = 'NCV-$year-${"%06d".format(last + 1)}', current_round_id = '$round', " +
                "customer_id = '$other', created_by = '$requester', updated_by = '$requester'",
            "INSERT INTO sale_note SELECT * FROM forged",
            "INSERT INTO sale_note_line SELECT tenant_id, '$copy', line_no, sale_id, sale_line_no, quantity_returned, amount, base, vat " +
                "FROM sale_note_line WHERE note_id = '$source'",
        )
        // A certification booked on a date that is not its entry's: refused by the guard.
        mode(com.bbacore.integrations.api.SimulatedMode.UNREACHABLE)
        val waiting = n.requested(n.body(sale, lines = n.lines(1 to 10_000L)))
        n.authorized(waiting)
        c.refused(
            "a DTE is booked on its entry's date while that month is open",
            "UPDATE sale_note SET fel_status = 'CERTIFICADO', fel_uuid = '${UUID.randomUUID()}', fel_series = 'X', fel_number = '1', " +
                "fel_certified_at = now(), book_date = '2020-01-01', version = version + 1 WHERE id = '$waiting'",
        )
    }
}
