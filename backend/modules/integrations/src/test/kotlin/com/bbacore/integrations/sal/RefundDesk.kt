package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.springframework.test.web.servlet.ResultActions
import java.time.LocalDate
import java.util.UUID

/** BR-SAL-050: what is owed back to a company's customers, and the invariants every event keeps (T-REF stage 4). */
internal class RefundDesk(
    val c: SalesCompany,
    private val signedIn: (Array<out String>) -> TestClient,
) {
    val returns = Returns(c, signedIn)
    val receipts = returns.desk
    val notes = SaleNoteDesk(c, signedIn)
    val abonos = NoteDesk(c, signedIn)

    private val reader by lazy { signedIn(arrayOf(SALE_READ, RECEIPT_READ)) }

    /** Whether [invariants] has seen a sale with IVA withheld that was also owed something. */
    var withheldAndOwed = false
        private set

    /**
     * The return of the cheque receipt [id] as recorded from a bank line of [day], which dates it: a return's date is today unless a
     * statement line says otherwise (UC-SAL-011 A1). A statement takes a date and amount once: when that line is taken, today's return.
     */
    fun returnedOn(
        id: String,
        day: LocalDate,
    ): ResultActions {
        val amount = c.query("SELECT amount FROM receipt WHERE id = ?::uuid", id).single()["amount"].long()

        fun free(): UUID? =
            c
                .query(
                    "SELECT l.id FROM bank_statement_line l JOIN bank_statement s ON s.id = l.statement_id WHERE s.tenant_id = ? " +
                        "AND l.amount = ? AND l.line_date = ? AND l.match_id IS NULL AND l.status <> 'DESCARTADA' ORDER BY l.id LIMIT 1",
                    c.tenant,
                    -amount,
                    day,
                ).singleOrNull()
                ?.get("id") as UUID?
        val line = free() ?: runCatching { returns.statement(listOf(day to -amount)) }.let { free() }
        return if (line == null) returns.returnOf(id) else returns.returnOf(id, returns.body(line = line, date = day))
    }

    /** A certified credit sale of [amount] cents, IVA included. */
    fun sale(
        amount: Long = 100_000,
        customer: UUID = c.credit,
    ): String = receipts.sale(amount, customer, c.today())

    /** A cash receipt of [amount] on [sale]; answers its id. */
    fun paid(
        sale: String,
        amount: Long,
        customer: UUID = c.credit,
    ): String = receipts.recorded(receipts.body(listOf(sale to amount), customer = customer, date = c.today()))

    /** A credit note of [amount] on line 1 of [sale], requested; answers its id. */
    fun requested(
        sale: String,
        amount: Long,
        date: LocalDate = c.today(),
    ): String = notes.requested(notes.body(sale, lines = notes.lines(1 to amount), date = date))

    /** A credit note of [amount] on [sale], authorised; answers its id. */
    fun noted(
        sale: String,
        amount: Long,
    ): String = requested(sale, amount).also { notes.authorized(it) }

    /** An abono of [amount] on [sale], approved; answers its id. */
    fun abono(
        sale: String,
        amount: Long,
        customer: UUID = c.credit,
    ): String =
        abonos
            .requested(
                abonos.body(
                    "ABONO",
                    amount,
                    customer = customer,
                    date = c.today(),
                    applications = abonos.applications(Triple(sale, false, amount)),
                ),
            ).also { abonos.approved(it) }

    /** The balance, the amount owed and the credit note's ceiling of [sale], as UC-SAL-002 answers them. */
    fun figures(sale: String): Triple<Long, Long, Long?> {
        val answer = notes.reader.get("$SALES/$sale")
        return Triple(
            answer.read<Number>("$.balance").toLong(),
            answer.read<Number>("$.refundOwed").toLong(),
            answer.read<Number?>("$.creditNoteAvailable")?.toLong(),
        )
    }

    /** [sale] owes [balance] and is owed [owed]. */
    fun shows(
        sale: String,
        balance: Long,
        owed: Long,
    ) = assertEquals(balance to owed, figures(sale).let { it.first to it.second }, "balance and owed of the sale")

    /** Debits less credits of every entry line of the account [code]: a reversed entry and its reversal net to nothing. */
    fun ledger(code: String): Long =
        c
            .query(
                "SELECT coalesce(sum(l.debit - l.credit), 0) AS n FROM journal_entry_line l JOIN account a ON a.tenant_id = l.tenant_id " +
                    "AND a.id = l.account_id WHERE l.tenant_id = ? AND a.code = ?",
                c.tenant,
                code,
            ).single()["n"]
            .long()

    /** The payable ledger of each sale is never below 0 at any date: the lines of its movements' entries, summed by entry date. */
    private fun neverBelowZero(label: String) {
        val below =
            c.query(
                """
                SELECT sale_id, entry_date, held FROM (
                  SELECT m.sale_id, e.entry_date,
                    sum(sum(l.credit - l.debit)) OVER (PARTITION BY m.sale_id ORDER BY e.entry_date) AS held
                  FROM customer_refund_movement m
                  JOIN journal_entry e ON e.tenant_id = m.tenant_id AND e.id = m.entry_id
                  JOIN journal_entry_line l ON l.tenant_id = e.tenant_id AND l.entry_id = e.id AND l.account_id = m.account_id
                  WHERE m.tenant_id = ? GROUP BY m.sale_id, e.entry_date
                ) d WHERE held < 0 ORDER BY sale_id, entry_date
                """.trimIndent(),
                c.tenant,
            )
        assertEquals(emptyList<Any>(), below, "$label: the payable of a sale is never below 0 at any date")
    }

    /** The movements of [sale] as (kind, amount), oldest first. */
    fun movements(sale: String): List<Pair<Any?, Long>> =
        c
            .query("SELECT kind, amount FROM customer_refund_movement WHERE sale_id = ?::uuid ORDER BY created_at, id", sale)
            .map { it["kind"] to it["amount"].long() }

    data class Figures(
        val id: UUID,
        val customerId: UUID,
        val total: Long,
        val notes: Long,
        val money: Long,
        val withheld: Long,
        val abonos: Long,
        val moved: Long,
        val refunded: Long,
    ) {
        /** What was moved to the payable: `max(N + M + W + B - T, refunds posted, 0)`. */
        val payable: Long get() = maxOf(notes + money + withheld + abonos - total, refunded, 0)
        val owed: Long get() = payable - refunded
        val balance: Long get() = total - notes - money - withheld - abonos + payable
    }

    /** Each credit sale, live or voided (UC-SAL-004 A7): a voided one's total counts 0, and its money is all owed back. */
    fun sales(): List<Figures> =
        c
            .query(
                """
                SELECT s.id, s.customer_id, CASE WHEN s.status = 'ANULADA' THEN 0 ELSE s.total END AS total,
                  coalesce((SELECT sum(t.total) FROM sale_note t WHERE t.tenant_id = s.tenant_id AND t.sale_id = s.id AND t.type = 'NCV'
                    AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA'), 0) AS notes,
                  coalesce((SELECT sum(x.amount - x.vat_withheld) FROM receipt_application x JOIN receipt r ON r.tenant_id = x.tenant_id
                    AND r.id = x.receipt_id WHERE x.tenant_id = s.tenant_id AND x.sale_id = s.id
                    AND r.status IN ('CONTABILIZADO', 'DEVUELTO') AND NOT EXISTS (SELECT 1 FROM receipt_return u
                    WHERE u.tenant_id = r.tenant_id AND u.receipt_id = r.id AND u.status = 'REGISTRADA')), 0) AS money,
                  coalesce((SELECT sum(x.vat_withheld) FROM receipt_application x JOIN receipt r ON r.tenant_id = x.tenant_id
                    AND r.id = x.receipt_id WHERE x.tenant_id = s.tenant_id AND x.sale_id = s.id
                    AND r.status IN ('CONTABILIZADO', 'DEVUELTO') AND NOT EXISTS (SELECT 1 FROM receipt_return u
                    WHERE u.tenant_id = r.tenant_id AND u.receipt_id = r.id AND u.status = 'REGISTRADA')), 0) AS withheld,
                  coalesce((SELECT sum(a.amount) FROM customer_note_application a JOIN customer_note n ON n.tenant_id = a.tenant_id
                    AND n.id = a.note_id WHERE a.tenant_id = s.tenant_id AND a.sale_id = s.id AND n.status = 'CONTABILIZADA'), 0) AS abonos,
                  coalesce((SELECT sum(m.amount) FROM customer_refund_movement m WHERE m.tenant_id = s.tenant_id
                    AND m.sale_id = s.id), 0) AS moved,
                  coalesce((SELECT -sum(m.amount) FROM customer_refund_movement m WHERE m.tenant_id = s.tenant_id AND m.sale_id = s.id
                    AND m.kind IN ('REEMBOLSO', 'REEMBOLSO_ANULADO')), 0) AS refunded
                FROM sale s WHERE s.tenant_id = ? AND s.condition = 'CREDITO' AND (s.status = 'EMITIDA' OR s.fel_status = 'ANULADO')
                ORDER BY s.id
                """.trimIndent(),
                c.tenant,
            ).map {
                Figures(
                    it["id"] as UUID,
                    it["customer_id"] as UUID,
                    it["total"].long(),
                    it["notes"].long(),
                    it["money"].long(),
                    it["withheld"].long(),
                    it["abonos"].long(),
                    it["moved"].long(),
                    it["refunded"].long(),
                )
            }

    /**
     * The invariants of every event, per sale and per customer: the balance is `T - N - M - W - B` plus what was moved to the payable and
     * never below 0; what is owed is what was collected over the total (or what was refunded, when more) less the refunds posted, never
     * more than the money received and never IVA withheld; the receivable
     * account ([receivables], the only one the sales of this company debit) equals the open balances and the payable what is owed; the
     * stored customer balance has no drift and equals the balances of the customer's sales.
     */
    fun invariants(
        label: String,
        receivables: String = Codes.RECEIVABLES,
    ) {
        val all = books(label, receivables)
        all.forEach { s ->
            val shown = figures(s.id.toString())
            assertEquals(s.balance to s.owed, shown.first to shown.second, "$label: what UC-SAL-002 answers for ${s.id} ($s)")
        }
        all.groupBy { it.customerId }.forEach { (customer, _) ->
            assertEquals(c.balance(customer), aged(customer), "$label: the aging at today of $customer")
        }
    }

    /** What the aging at today (UC-SAL-006) totals for [customer]. */
    private fun aged(customer: UUID): Long =
        reader
            .get(RECEIVABLES, "asOf" to c.today().toString(), "customerId" to customer.toString())
            .read<List<Number>>("$.items[*].total")
            .sumOf { it.toLong() }

    /** The same invariants of the documents, the ledger, the movements and the stored balances, without what the API's reads answer. */
    fun books(
        label: String,
        receivables: String = Codes.RECEIVABLES,
    ): List<Figures> {
        val all = sales()
        all.forEach { s ->
            assertEquals(s.owed, s.moved, "$label: the movements of ${s.id} are P less the refunds ($s)")
            assertTrue(s.balance >= 0, "$label: the balance of ${s.id} is never below 0 ($s)")
            assertTrue(s.owed <= s.money, "$label: never more owed than the money received ($s)")
        }
        assertEquals(all.sumOf { it.balance }, ledger(receivables), "$label: the receivable account equals the open balances")
        assertEquals(all.sumOf { it.owed }, -ledger(Codes.REFUNDS_PAYABLE), "$label: the payable equals what is owed")
        if (all.any { it.withheld > 0 && it.moved > 0 }) withheldAndOwed = true
        all.groupBy { it.customerId }.forEach { (customer, theirs) ->
            assertEquals(theirs.sumOf { it.balance }, c.balance(customer), "$label: the stored balance of $customer")
        }
        assertEquals(emptyList<Any>(), c.drift(), "$label: no drift")
        neverBelowZero(label)
        return all
    }
}
