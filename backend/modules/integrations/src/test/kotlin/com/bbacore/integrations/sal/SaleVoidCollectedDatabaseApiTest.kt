package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-004 TC-37 (BR-SAL-009, BR-SAL-050): the database keeps a collected sale's void and the money it moves to the payable together,
 * whoever writes them (migration `sal_sale_void_collected`). Each break runs as the owner role in one transaction.
 */
class SaleVoidCollectedDatabaseApiTest : SaleTestBase() {
    /** A certified credit sale of a service, collected by one receipt per amount of [parts], on the days before today. */
    private class Collected(
        val sale: String,
        val receipts: List<Receipt>,
    )

    private class Receipt(
        val id: String,
        val amount: Long,
        val date: LocalDate,
    )

    private fun collected(
        c: SalesCompany,
        vararg parts: Long,
    ): Collected {
        val d = desk(c)
        val sale = d.sale(100_000, date = c.today().minusDays(3))
        val receipts =
            parts.mapIndexed { index, amount ->
                val date = c.today().minusDays(2L - index)
                Receipt(d.recorded(d.body(listOf(sale to amount), date = date)), amount, date)
            }
        return Collected(sale, receipts)
    }

    /** A transfer to forge: what [receipt] moves, its entry's date and the day the reports show it. */
    private data class Transfer(
        val receipt: String,
        val amount: Long,
        val date: LocalDate,
        val eventDate: LocalDate,
    )

    private fun transfers(
        c: SalesCompany,
        of: Collected,
    ) = of.receipts.map { Transfer(it.id, it.amount, it.date, c.today()) }

    @Test
    fun `TC-SAL-004-37 a void that moves each receipt to the payable passes, and only that one`() {
        val c = company()
        val one = collected(c, 40_000)
        val two = collected(c, 40_000, 60_000)
        val (first, second) = transfers(c, two)
        // The customer owes on another sale too: without it the stored balance would refuse a void that moves nothing, by itself.
        desk(c).sale(500_000)

        // No transfer at all, and one of two: what was collected would vanish from the books.
        refused(c, "moves each posted receipt", *void(c, one.sale, emptyList()))
        refused(c, "moves each posted receipt", *void(c, two.sale, listOf(first)))
        refused(c, "moves each posted receipt", *void(c, two.sale, listOf(first), then = arrayOf(PROOF_NOW)))
        // Twice the same receipt.
        refused(c, "customer_refund_movement_receipt_uq", *void(c, two.sale, listOf(first, first, second)))
        // Not what the receipt applied: refused by the void's proof, and by the movement's own check.
        val short = listOf(first.copy(amount = 39_999), second)
        refused(c, "moves each posted receipt", *void(c, two.sale, short))
        refused(c, "only when its sale is voided", *void(c, two.sale, short, then = arrayOf(MOVEMENTS_NOW)))
        // Dated before the money, after it, or shown on another day than the void's.
        val early = listOf(first, second.copy(eventDate = c.today().minusDays(2)))
        refused(c, "no later than", *void(c, two.sale, early, then = arrayOf(MOVEMENTS_NOW)))
        refused(c, "dated the later of", *void(c, two.sale, early))
        refused(c, "dated the later of", *void(c, two.sale, listOf(first.copy(date = c.today().minusDays(3)), second)))
        refused(c, "dated the later of", *void(c, two.sale, listOf(first.copy(date = c.today()), second)))
        refused(c, "dated the later of", *void(c, two.sale, listOf(first, second.copy(eventDate = c.today().minusDays(1)))))
        // The checks run before the transfers exist.
        refused(c, "moves each posted receipt", *void(c, one.sale, emptyList(), then = arrayOf("SET CONSTRAINTS ALL IMMEDIATE")))

        assertNull(c.ownerError(*void(c, two.sale, listOf(first, second))))
        assertNull(c.ownerError(*void(c, one.sale, transfers(c, one))))
        assertEquals("ANULADO", c.felStatus(one.sale))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals(500_000, c.balance())
    }

    @Test
    fun `TC-SAL-004-37 the checks fail closed under a switched tenant and a stale snapshot`() {
        val c = company()
        val one = collected(c, 40_000)
        val stranger = "SELECT set_config('app.tenant_id', '${UUID.randomUUID()}', true)"
        refused(c, "not visible", *void(c, one.sale, transfers(c, one), then = arrayOf(stranger, PROOF_NOW)))
        refused(
            c,
            "not visible",
            "UPDATE receipt SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '${one.receipts.single().id}'",
            stranger,
            "SET CONSTRAINTS receipt_refund_movements_tg IMMEDIATE",
        )
        val stale =
            arrayOf("COMMIT", "SET TRANSACTION ISOLATION LEVEL REPEATABLE READ", "SELECT set_config('app.tenant_id', '${c.tenant}', true)")
        refused(c, "READ COMMITTED", *stale, *void(c, one.sale, transfers(c, one)))
        refused(c, "READ COMMITTED", *stale, "SELECT sale_refund_movements_agree('${c.tenant}', '${one.sale}')")
        refused(c, "READ COMMITTED", *stale, "SELECT sale_takes_receipt('${c.tenant}', '${one.sale}', false)")
        assertEquals("CERTIFICADO", c.felStatus(one.sale))
    }

    @Test
    fun `TC-SAL-004-37 a receipt moves nothing to the payable while its sale stands`() {
        val c = company()
        val one = collected(c, 40_000)
        refused(c, "only when its sale is voided", *forge(c, one.sale, listOf(transfers(c, one).single())))
    }

    private fun refused(
        c: SalesCompany,
        expected: String,
        vararg sql: String,
    ) {
        val message = c.ownerError(*sql)
        assertNotNull(message, "refused: $expected")
        assertTrue(expected in message!!, "'$expected' in: $message")
    }

    /**
     * The statements that void [sale], of a service only, as the application writes it: the request, the reversal of its entry, the
     * transfers of [moved] and the sale `ANULADA`; [then] runs before the commit.
     */
    private fun void(
        c: SalesCompany,
        sale: String,
        moved: List<Transfer>,
        then: Array<String> = emptyArray(),
    ): Array<String> {
        val t = c.tenant
        val user = UUID.randomUUID()
        val reversal = UUID.randomUUID()
        val entry = c.entries(sale).single()
        val date = (entry["entry_date"] as java.sql.Date).toLocalDate()
        val last = c.counter("RV", date.year)
        return arrayOf(
            "INSERT INTO sale_fel_outbox (id, tenant_id, sale_id, action, next_attempt_at, created_at) VALUES " +
                "('${UUID.randomUUID()}', '$t', '$sale', 'CANCEL', now(), now())",
            "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = '$user', version = version + 1 WHERE id = '$sale'",
            if (last == null) {
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'RV', ${date.year}, 1)"
            } else {
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'RV' AND year = ${date.year}"
            },
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                "line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                "'RV-${date.year}-${"%06d".format((last ?: 0) + 1)}', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', " +
                "total, line_count, number, id, now(), '$user', now(), '$user' FROM journal_entry WHERE id = '${entry["id"]}'",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                "business_line_id, project_id) SELECT tenant_id, '$reversal', line_no, account_id, credit, debit, branch_id, " +
                "cost_center_id, business_line_id, project_id FROM journal_entry_line WHERE entry_id = '${entry["id"]}'",
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1 " +
                "WHERE id = '${entry["id"]}'",
            *forge(c, sale, moved),
            "UPDATE sale_fel_outbox SET done_at = now() WHERE sale_id = '$sale' AND action = 'CANCEL' AND done_at IS NULL",
            "UPDATE sale SET status = 'ANULADA', fel_status = 'ANULADO', fel_cancelled_at = now(), " +
                "voided_at = '${c.today()} 18:00:00+00', voided_by = '$user', version = version + 1 WHERE id = '$sale'",
            *then,
        )
    }

    /**
     * The statements that write transfers to the payable as the application writes them: each an entry AJ (debit the sale's receivable
     * line, credit the payable, both with the line's dimensions) and its movement, caused by a receipt.
     */
    private fun forge(
        c: SalesCompany,
        sale: String,
        moved: List<Transfer>,
    ): Array<String> {
        val t = c.tenant
        val user = UUID.randomUUID()
        val year = c.today().year
        val last = c.counter("AJ", year)
        val line =
            c
                .query(
                    "SELECT l.account_id, l.branch_id, l.cost_center_id, l.business_line_id, l.project_id, s.customer_id, s.number " +
                        "FROM sale s JOIN journal_entry_line l ON l.entry_id = s.entry_id AND l.line_no = 1 WHERE s.id = ?::uuid",
                    sale,
                ).single()

        fun value(v: Any?) = v?.let { "'$it'" } ?: "NULL"
        val dimensions =
            listOf("branch_id", "cost_center_id", "business_line_id", "project_id").joinToString(", ") { value(line[it]) }
        val payable = c.account(Codes.REFUNDS_PAYABLE)
        return moved
            .flatMapIndexed { index, transfer ->
                val movement = UUID.randomUUID()
                val entry = UUID.randomUUID()
                val number = "AJ-$year-${"%06d".format((last ?: 0) + index + 1)}"

                fun entryLine(
                    lineNo: Int,
                    account: Any?,
                    debit: Long,
                    credit: Long,
                ) = "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, " +
                    "cost_center_id, business_line_id, project_id) VALUES ('$t', '$entry', $lineNo, '$account', $debit, $credit, " +
                    "$dimensions)"
                listOf(
                    if (last == null && index == 0) {
                        "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'AJ', $year, 1)"
                    } else {
                        "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'AJ' AND year = $year"
                    },
                    "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                        "line_count, reference, concept, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                        "document_purpose) VALUES ('$entry', '$t', '$number', 'AJ', 'SALES', '${transfer.date}', " +
                        "(SELECT id FROM accounting_period WHERE year = $year AND month = ${transfer.date.monthValue}), 'POSTED', " +
                        "'GTQ', ${transfer.amount}, 2, '${line["number"]}', 'x', now(), '$user', now(), '$user', " +
                        "'CUSTOMER_REFUND_TRANSFER', '$movement', 'MAIN')",
                    entryLine(1, line["account_id"], transfer.amount, 0),
                    entryLine(2, payable, 0, transfer.amount),
                    "INSERT INTO customer_refund_movement (id, tenant_id, sale_id, customer_id, kind, amount, account_id, " +
                        "document_type, document_id, entry_id, event_date, created_by) VALUES ('$movement', '$t', '$sale', " +
                        "'${line["customer_id"]}', 'TRASLADO', ${transfer.amount}, '$payable', 'RECEIPT', '${transfer.receipt}', " +
                        "'$entry', '${transfer.eventDate}', '$user')",
                )
            }.toTypedArray()
    }

    private companion object {
        /** Runs the void's proof now, alone: the other deferred checks still wait for the commit. */
        const val PROOF_NOW = "SET CONSTRAINTS sale_note_applications_tg IMMEDIATE"

        /** Runs each movement's check now. */
        const val MOVEMENTS_NOW = "SET CONSTRAINTS customer_refund_movement_check_tg IMMEDIATE"
    }
}
