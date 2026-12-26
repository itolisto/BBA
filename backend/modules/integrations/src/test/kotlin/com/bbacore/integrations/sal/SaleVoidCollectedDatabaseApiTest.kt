package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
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

    private class Voided(
        val c: SalesCompany,
        val r: RefundDesk,
        val docs: RefundDocDesk,
    )

    private fun voidedWorld(c: SalesCompany): Voided {
        val signer = { permissions: Array<out String> -> signedIn(c.tenant, *permissions) }
        return Voided(c, RefundDesk(c, signer), RefundDocDesk(c, signer))
    }

    private fun Voided.voided(sale: String) {
        val version = c.query("SELECT version FROM sale WHERE id = ?::uuid", sale).single()["version"].long()
        c.void(sale, version = version, by = r.receipts.finance).andExpect(status().isOk)
    }

    /** [sale], of 100 000, collected 60 000 by a confirmed cheque, voided, that money refunded and the cheque returned: it owes it again. */
    private fun Voided.owingAgain(
        sale: String,
        customer: UUID = c.credit,
    ) {
        val cheque = r.returns.cheque(listOf(sale to 60_000L), customer = customer)
        docs.admin
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${c.today()}"}""", ifMatch(r.returns.version(cheque)))
            .andExpect(status().isOk)
        voided(sale)
        docs.approved(docs.prepared(sale, 60_000))
        r.returns.returned(cheque)
        assertEquals(60_000L, r.books("owing again").single { it.id == UUID.fromString(sale) }.balance)
    }

    /**
     * The approval of the pending note [pending] of [table] as the application writes it, everything but the sale's state copied from
     * [template], a note of the same amount approved on a live sale: its entry, the step, the round and the note's decision.
     */
    private fun approval(
        c: SalesCompany,
        table: String,
        template: String,
        pending: String,
        decision: String,
    ): Array<String> {
        val entry = UUID.randomUUID()
        val actor = UUID.randomUUID()
        val year = c.today().year
        val of = "(SELECT entry_id FROM $table WHERE id = '$template')"
        val type = c.query("SELECT type FROM journal_entry WHERE id = $of").single()["type"] as String
        val number = "$type-$year-${"%06d".format(c.counter(type, year)!! + 1)}"
        return arrayOf(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = '$type' AND year = $year",
            "INSERT INTO journal_entry SELECT (jsonb_populate_record(NULL::journal_entry, to_jsonb(e) || jsonb_build_object(" +
                "'id', '$entry', 'number', '$number', 'document_id', n.id, 'reference', n.number))).* " +
                "FROM journal_entry e, $table n WHERE e.id = $of AND n.id = '$pending'",
            "INSERT INTO journal_entry_line SELECT (jsonb_populate_record(NULL::journal_entry_line, to_jsonb(l) || " +
                "jsonb_build_object('id', gen_random_uuid(), 'entry_id', '$entry'))).* FROM journal_entry_line l " +
                "WHERE l.entry_id = $of",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "SELECT tenant_id, current_round_id, 'APPROVE', '$actor', now() FROM $table WHERE id = '$pending'",
            "UPDATE approval_round SET status = 'APPROVED', closed_at = now() " +
                "WHERE id = (SELECT current_round_id FROM $table WHERE id = '$pending')",
            "UPDATE $table p SET $decision, entry_id = '$entry', updated_by = '$actor', updated_at = now(), version = p.version + 1 " +
                "FROM $table t WHERE t.id = '$template' AND p.id = '$pending'",
        )
    }

    private fun abonoApproval(
        c: SalesCompany,
        template: String,
        pending: String,
    ) = approval(c, "customer_note", template, pending, "status = 'CONTABILIZADA', receivable_account_id = t.receivable_account_id")

    private fun creditNoteApproval(
        c: SalesCompany,
        template: String,
        pending: String,
    ): Array<String> =
        approval(
            c,
            "sale_note",
            template,
            pending,
            "status = 'AUTORIZADA', fel_status = 'PENDIENTE', returns_account_id = t.returns_account_id, " +
                "vat_account_id = t.vat_account_id, receivable_account_id = t.receivable_account_id, " +
                "authorised_by = gen_random_uuid(), authorised_at = now(), fel_next_attempt_at = now()",
        ).also { statements ->
            // Whoever authorised is whoever wrote the decision and signed its step.
            val actor = statements.last().substringAfter("updated_by = '").substringBefore('\'')
            statements[statements.lastIndex] = statements.last().replace("authorised_by = gen_random_uuid()", "authorised_by = '$actor'")
        }

    /**
     * A receipt of [sale] written as the application writes it, copied from [template], a receipt of one application on a live sale of
     * the same customer: its entry, its credit copying the debit line of [sale]'s entry, the receipt and its application.
     */
    private fun receiptOn(
        c: SalesCompany,
        template: String,
        sale: String,
    ): Array<String> {
        val receipt = UUID.randomUUID()
        val entry = UUID.randomUUID()
        val year = c.today().year
        val number = c.query("SELECT number FROM receipt WHERE id = ?::uuid", template).single()["number"] as String
        val next = number.dropLast(6) + "%06d".format(900_000 + (c.query("SELECT count(*) AS n FROM receipt").single()["n"].long()))
        val entryNumber = "IN-$year-${"%06d".format(c.counter("IN", year)!! + 1)}"
        val of = "(SELECT entry_id FROM receipt WHERE id = '$template')"
        return arrayOf(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'IN' AND year = $year",
            "INSERT INTO journal_entry SELECT (jsonb_populate_record(NULL::journal_entry, to_jsonb(e) || jsonb_build_object(" +
                "'id', '$entry', 'number', '$entryNumber', 'document_id', '$receipt', 'reference', '$next'))).* " +
                "FROM journal_entry e WHERE e.id = $of",
            "INSERT INTO journal_entry_line SELECT (jsonb_populate_record(NULL::journal_entry_line, to_jsonb(l) || " +
                "jsonb_build_object('id', gen_random_uuid(), 'entry_id', '$entry') || " +
                "CASE WHEN l.credit > 0 THEN jsonb_build_object('account_id', d.account_id, " +
                "'branch_id', d.branch_id, 'cost_center_id', d.cost_center_id, 'business_line_id', d.business_line_id, " +
                "'project_id', d.project_id) ELSE '{}'::jsonb END)).* FROM journal_entry_line l, journal_entry_line d " +
                "WHERE l.entry_id = $of AND d.line_no = 1 AND d.entry_id = (SELECT entry_id FROM sale WHERE id = '$sale')",
            "INSERT INTO receipt SELECT (jsonb_populate_record(NULL::receipt, to_jsonb(r) || jsonb_build_object(" +
                "'id', '$receipt', 'number', '$next', 'entry_id', '$entry'))).* FROM receipt r WHERE r.id = '$template'",
            "INSERT INTO receipt_application SELECT (jsonb_populate_record(NULL::receipt_application, to_jsonb(a) || " +
                "jsonb_build_object('id', gen_random_uuid(), 'receipt_id', '$receipt', 'sale_id', '$sale') || " +
                "CASE WHEN a.vat_withheld > 0 " +
                "THEN jsonb_build_object('vat_certificate_number', 'CR-$next') ELSE '{}'::jsonb END)).* " +
                "FROM receipt_application a WHERE a.receipt_id = '$template'",
        )
    }

    @Test
    fun `TC-SAL-004-37 a voided sale that owes again takes no abono, credit note or IVA withheld, however written`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val w = voidedWorld(c)
        val r = w.r
        val agent = c.customer()
        c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$agent'")

        fun pendingAbono(sale: String) =
            r.abonos.requested(
                r.abonos.body("ABONO", 10_000, date = c.today(), applications = r.abonos.applications(Triple(sale, false, 10_000L))),
            )
        // For each forgery: a genuine twin on a live sale, a live sale for the control, and the sale that is voided. The notes are
        // requested while their sale is live: a pending note does not stop the void.
        val templateAbono = r.abono(r.sale(), 10_000)
        val controlAbono = pendingAbono(r.sale())
        val abonoSale = r.sale()
        val forgedAbono = pendingAbono(abonoSale)
        val templateNote = r.noted(r.sale(), 10_000)
        val controlNote = r.requested(r.sale(), 10_000)
        val noteSale = r.sale()
        val forgedNote = r.requested(noteSale, 10_000)

        fun withholding(sale: String): String =
            r.receipts.recorded(
                """{"customerId":"$agent","receiptDate":"${c.today()}","form":"EFECTIVO","branchId":"${c.b1}","amount":19500,""" +
                    """"applications":[{"saleId":"$sale","amount":20000,"vatWithheld":{"amount":500,""" +
                    """"certificateNumber":"CR-1","certificateDate":"${c.today()}"}}]}""",
            )
        val templateReceipt = withholding(r.sale(customer = agent))
        val controlSale = r.sale(customer = agent)
        val withheldSale = r.sale(customer = agent)
        w.owingAgain(abonoSale)
        w.owingAgain(noteSale)
        w.owingAgain(withheldSale, agent)

        // The same statements on a live sale commit: nothing else in them is refused.
        assertNull(c.ownerError(*abonoApproval(c, templateAbono, controlAbono)))
        assertNull(c.ownerError(*creditNoteApproval(c, templateNote, controlNote)))
        assertNull(c.ownerError(*receiptOn(c, templateReceipt, controlSale)))

        val doesNotKeep = "does not keep: no credit note, abono or IVA withheld"
        refused(c, doesNotKeep, *abonoApproval(c, templateAbono, forgedAbono))
        // The credit note meets the rule that a note is on a certified sale first; the voided sale's own rule stands behind it.
        refused(c, "an authorised note is on a certified sale", *creditNoteApproval(c, templateNote, forgedNote))
        refused(c, doesNotKeep, *creditNoteApproval(c, templateNote, forgedNote), "SELECT sale_receipts_hold('${c.tenant}', '$noteSale')")
        refused(c, doesNotKeep, *receiptOn(c, templateReceipt, withheldSale))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-004-37 a receipt on a voided cash sale is refused, however written`() {
        val c = company()
        val w = voidedWorld(c)
        val r = w.r
        val template = r.paid(r.sale(), 20_000)
        val controlSale = r.sale()
        val cash = c.issued(c.cash(listOf(c.line(c.service, 1000, 100_000)), customer = c.credit))
        w.voided(cash)
        assertEquals("ANULADO", c.felStatus(cash))

        assertNull(c.ownerError(*receiptOn(c, template, controlSale)))
        // A receipt collects credit sales only, which it meets first; the voided sale's refund bound stands behind it.
        refused(c, "each application collects a credit sale", *receiptOn(c, template, cash))
        refused(
            c,
            "takes a receipt only up to what was refunded",
            *receiptOn(c, template, cash),
            "SELECT sale_takes_receipt('${c.tenant}', '$cash', false)",
        )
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
                "void_requested_by = '$user', ${GOODS_SAID}version = version + 1 WHERE id = '$sale'",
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
