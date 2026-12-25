package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * BR-SAL-050 (T-REF stage 4): the credit note on a paid or part-paid credit sale, and what every later event does to what the company
 * owes back to the customer. The clock is noon of 2026-11-26 in Guatemala; every person is invented.
 */
class SaleRefundPayableApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun refunds(c: SalesCompany): RefundDesk = RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun at(day: LocalDate) = clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    /** A credit customer marked a withholding agent (BR-CLI-017), with the role its receipts post the IVA withheld to. */
    private fun agent(c: SalesCompany): UUID {
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        return c.customer().also { c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$it'") }
    }

    /** An application that withholds [withheld] of its [amount]. */
    private fun withholding(
        sale: String,
        amount: Long,
        withheld: Long,
    ): String =
        """{"saleId":"$sale","amount":$amount,"vatWithheld":{"amount":$withheld,"certificateNumber":"CR-1",""" +
            """"certificateDate":"2026-11-26"}}"""

    /** A receipt of one application with its withholding: cash, or a cheque into the company's bank account. */
    private fun withheldReceipt(
        r: RefundDesk,
        customer: UUID,
        application: String,
        money: Long,
        cheque: Boolean = false,
    ): String {
        val body =
            """{"customerId":"$customer","receiptDate":"${r.c.today()}",""" +
                (
                    if (cheque) {
                        """"form":"CHEQUE","bankAccountId":"${r.c.bank}","reference":"CHQ-777001","""
                    } else {
                        """"form":"EFECTIVO","branchId":"${r.c.b1}","""
                    }
                ) + """"amount":$money,"applications":[$application]}"""
        return r.receipts.recorded(body)
    }

    @Test
    fun `TC-SAL-038-35 a credit note on a paid sale credits the payable alone`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        r.paid(sale, 100_000)
        assertEquals(Triple(0L, 0L, 100_000L), r.figures(sale))
        val id = r.requested(sale, 30_000)
        r.notes.authorize(id).andExpect(status().isOk).also {
            assertEquals(30_000L, it.read<Number>("$.refundPayableAmount").toLong())
        }
        // No receivable line: the returns account and the IVA debited, the payable credited.
        assertEquals(
            listOf(Codes.SALES_RETURNS, Codes.VAT_DEBIT, Codes.REFUNDS_PAYABLE),
            r.notes.lines(id).map { it.first },
        )
        assertEquals(
            30_000L,
            r.notes
                .lines(id)
                .last()
                .third,
        )
        assertEquals(Triple(0L, 30_000L, 70_000L), r.figures(sale))
        assertEquals(0L, c.balance())
        assertEquals(listOf<Pair<Any?, Long>>("NOTA" to 30_000L), r.movements(sale))
        r.invariants("a note on a paid sale")
    }

    @Test
    fun `TC-SAL-038-36 a part paid sale is credited up to its balance, the rest owed`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        r.paid(sale, 60_000)
        val id = r.noted(sale, 70_000)
        assertEquals(
            listOf(Codes.RECEIVABLES to 40_000L, Codes.REFUNDS_PAYABLE to 30_000L),
            r.notes
                .lines(id)
                .filter { it.third > 0 }
                .map { it.first to it.third },
        )
        r.shows(sale, balance = 0, owed = 30_000)
        r.invariants("a note on a part paid sale")
    }

    @Test
    fun `TC-SAL-038-37 several notes and receipts`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        r.noted(sale, 20_000)
        r.shows(sale, balance = 80_000, owed = 0)
        r.paid(sale, 50_000)
        r.noted(sale, 40_000)
        r.shows(sale, balance = 0, owed = 10_000)
        r.noted(sale, 10_000)
        r.shows(sale, balance = 0, owed = 20_000)
        assertEquals(listOf<Pair<Any?, Long>>("NOTA" to 10_000L, "NOTA" to 10_000L), r.movements(sale))
        r.invariants("several notes")
    }

    @Test
    fun `TC-SAL-036-41 the notes, the abonos and the IVA withheld never exceed the total`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        r.abono(sale, 60_000)
        r.notes.request(r.notes.body(sale, lines = r.notes.lines(1 to 50_000L))).expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED").also {
            assertEquals("ABOVE_BALANCE", it.read<String>("$.params.reason"))
            assertEquals(40_000L, it.read<Number>("$.params.available").toLong())
        }
        // A pending note counts at the request.
        r.requested(sale, 30_000)
        r.notes.request(r.notes.body(sale, lines = r.notes.lines(1 to 10_001L))).expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED").also {
            assertEquals(10_000L, it.read<Number>("$.params.available").toLong())
        }
        // The IVA withheld is not money either: it is never owed.
        val agent = agent(c)
        val withheld = r.sale(customer = agent)
        withheldReceipt(r, agent, withholding(withheld, 100_000, 1_500), 98_500)
        r.notes
            .request(
                r.notes.body(withheld, lines = r.notes.lines(1 to 98_501L)),
            ).expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED")
            .also {
                assertEquals(98_500L, it.read<Number>("$.params.available").toLong())
            }
        r.noted(withheld, 98_500)
        r.shows(withheld, balance = 0, owed = 98_500)
        assertEquals(0L, r.figures(withheld).third)
        r.invariants("the ceiling")
    }

    @Test
    fun `TC-SAL-010-13 a receipt's void takes back what it had made owed`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val receipt = r.paid(sale, 100_000)
        r.noted(sale, 30_000)
        r.receipts.void(receipt).andExpect(status().isOk)
        r.shows(sale, balance = 70_000, owed = 0)
        assertEquals(listOf<Pair<Any?, Long>>("NOTA" to 30_000L, "TRASLADO" to -30_000L), r.movements(sale))
        val transfer =
            c
                .query(
                    "SELECT e.id, e.type, e.entry_date, e.reference FROM journal_entry e JOIN customer_refund_movement m " +
                        "ON m.entry_id = e.id WHERE m.kind = 'TRASLADO' AND m.sale_id = ?::uuid AND e.document_type = " +
                        "'CUSTOMER_REFUND_TRANSFER' AND e.document_id = m.id",
                    sale,
                ).single()
        assertEquals("AJ", transfer["type"])
        assertEquals("2026-11-26", transfer["entry_date"].toString())
        assertEquals(
            listOf(Triple<Any?, Long, Long>(Codes.REFUNDS_PAYABLE, 30_000L, 0L), Triple<Any?, Long, Long>(Codes.RECEIVABLES, 0L, 30_000L)),
            c.entryLines(transfer["id"]).map { Triple(it["code"], it["debit"].long(), it["credit"].long()) },
        )
        assertEquals(
            "WARNING",
            c
                .query("SELECT severity FROM audit_event WHERE action = 'customer_refund_payable.transfer' AND entity_id = ?::uuid", sale)
                .single()["severity"],
        )
        r.invariants("a receipt voided after a note")
        // Voided before the note, nothing is owed and nothing moves.
        val other = r.sale()
        r.receipts.void(r.paid(other, 40_000)).andExpect(status().isOk)
        r.noted(other, 30_000)
        r.shows(other, balance = 70_000, owed = 0)
        assertEquals(emptyList<Any>(), r.movements(other))
        // Of two receipts, voiding one gives back what only it had made owed.
        val third = r.sale()
        r.paid(third, 80_000)
        val small = r.paid(third, 20_000)
        r.noted(third, 30_000)
        r.receipts.void(small).andExpect(status().isOk)
        r.shows(third, balance = 0, owed = 10_000)
        r.invariants("one of two receipts voided")
    }

    @Test
    fun `TC-SAL-011-21 a returned cheque takes back what it had made owed`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val cheque = r.returns.cheque(listOf(sale to 100_000L))
        r.noted(sale, 30_000)
        r.returns.returned(cheque)
        r.shows(sale, balance = 70_000, owed = 0)
        assertEquals(listOf<Pair<Any?, Long>>("NOTA" to 30_000L, "TRASLADO" to -30_000L), r.movements(sale))
        r.invariants("a cheque returned after a note")
        val other = r.sale()
        r.returns.returned(r.returns.cheque(listOf(other to 100_000L)))
        r.noted(other, 30_000)
        r.shows(other, balance = 70_000, owed = 0)
        assertEquals(emptyList<Any>(), r.movements(other))
        r.invariants("a note after a returned cheque")
    }

    @Test
    fun `TC-SAL-011-22 a cheque returned before the date of the note that made the customer owed`() {
        val c = company()
        val r = refunds(c)
        val sale = r.receipts.sale(100_000, c.credit, LocalDate.of(2026, 11, 21))
        val cheque = r.returns.cheque(listOf(sale to 100_000L), date = LocalDate.of(2026, 11, 21))
        r.notes.authorized(r.requested(sale, 30_000, LocalDate.of(2026, 11, 25)))
        r.returnedOn(cheque, LocalDate.of(2026, 11, 22)).andExpect(status().isOk)
        r.shows(sale, balance = 70_000, owed = 0)
        // The transfer takes the note's date, not the return's: entry and event.
        assertEquals(
            listOf("2026-11-25" to "2026-11-25"),
            c
                .query(
                    "SELECT m.event_date, e.entry_date FROM customer_refund_movement m JOIN journal_entry e ON e.id = m.entry_id " +
                        "WHERE m.kind = 'TRASLADO' AND m.sale_id = ?::uuid",
                    sale,
                ).map { it["event_date"].toString() to it["entry_date"].toString() },
        )

        // Between the two dates the sale owes its whole total, in the aging, the statement and the ledger; the payable is 0.
        fun ledgerAt(
            code: String,
            day: String,
        ): Long =
            c
                .query(
                    "SELECT coalesce(sum(l.debit - l.credit), 0) AS n FROM journal_entry_line l JOIN journal_entry e " +
                        "ON e.id = l.entry_id JOIN account a ON a.id = l.account_id WHERE e.tenant_id = ? AND a.code = ? " +
                        "AND e.entry_date <= ?::date",
                    c.tenant,
                    code,
                    day,
                ).single()["n"]
                .long()
        val reader = signedIn(c.tenant, SALE_READ, RECEIPT_READ, "customer.read")

        fun agedAt(day: String): Long =
            reader
                .get(RECEIVABLES, "asOf" to day, "customerId" to c.credit.toString())
                .read<List<Number>>("$.items[*].total")
                .sumOf { it.toLong() }

        fun closingAt(day: String): Long =
            reader
                .get("/api/v1/customers/${c.credit}/account-statement", "from" to "2026-11-21", "to" to day)
                .read<Number>("$.closingBalance")
                .toLong()
        listOf("2026-11-22" to 100_000L, "2026-11-24" to 100_000L, "2026-11-25" to 70_000L).forEach { (day, owing) ->
            assertEquals(owing, ledgerAt(Codes.RECEIVABLES, day), "receivable at $day")
            assertEquals(0L, ledgerAt(Codes.REFUNDS_PAYABLE, day), "payable at $day")
            assertEquals(owing, agedAt(day), "aging at $day")
            assertEquals(owing, closingAt(day), "statement at $day")
        }
        r.invariants("a cheque returned before the note's date")
    }

    @Test
    fun `TC-SAL-041-12 the cancellation of a note a later transfer had drawn on never leaves the payable below zero`() {
        val c = company()
        val r = refunds(c)
        val sale = r.receipts.sale(100_000, c.credit, LocalDate.of(2026, 11, 21))

        fun paidOn(
            day: Int,
            amount: Long,
        ): String = r.receipts.recorded(r.receipts.body(listOf(sale to amount), date = LocalDate.of(2026, 11, day)))

        fun notedOn(
            day: Int,
            amount: Long,
        ): String = r.requested(sale, amount, LocalDate.of(2026, 11, day)).also { r.notes.authorized(it) }
        val small = paidOn(21, 6_000)
        paidOn(22, 94_000)
        val first = notedOn(23, 10_000)
        r.receipts.void(small).andExpect(status().isOk)
        notedOn(25, 5_000)
        r.shows(sale, balance = 0, owed = 9_000)
        r.notes.void(first).andExpect(status().isOk)
        r.shows(sale, balance = 1_000, owed = 0)
        assertEquals(
            listOf<Pair<Any?, Long>>(
                "NOTA" to 10_000L,
                "TRASLADO" to -6_000L,
                "NOTA" to 5_000L,
                "NOTA_ANULADA" to -10_000L,
                "TRASLADO" to 6_000L,
                "TRASLADO" to -5_000L,
            ),
            r.movements(sale),
        )
        r.invariants("a cancelled note a transfer had drawn on")
    }

    @Test
    fun `TC-SAL-012-21 the void of a return after a note owes the customer (the sale's first movement)`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val cheque = r.returns.cheque(listOf(sale to 100_000L))
        r.returns.returned(cheque)
        r.noted(sale, 30_000)
        r.returns.voidReturn(cheque).andExpect(status().isOk)
        r.shows(sale, balance = 0, owed = 30_000)
        assertEquals(listOf<Pair<Any?, Long>>("TRASLADO" to 30_000L), r.movements(sale))
        r.invariants("a return voided after a note")
    }

    @Test
    fun `TC-SAL-012-22 with no payable account the void of a return that would owe is refused whole`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val cheque = r.returns.cheque(listOf(sale to 100_000L))
        r.returns.returned(cheque)
        r.noted(sale, 30_000)
        c.role("CUSTOMER_REFUNDS_PAYABLE", null)
        r.returns.voidReturn(cheque).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING").also {
            assertEquals("CUSTOMER_REFUNDS_PAYABLE", it.read<String>("$.params.role"))
        }
        assertEquals("DEVUELTO", r.returns.status(cheque))
        r.shows(sale, balance = 70_000, owed = 0)
        assertEquals(emptyList<Any>(), r.movements(sale))
        r.invariants("refused")
    }

    @Test
    fun `TC-SAL-012-23 a return is not voided when its IVA withheld no longer fits (E7)`() {
        val c = company()
        val r = refunds(c)
        val agent = agent(c)
        val sale = r.sale(customer = agent)
        val cheque = withheldReceipt(r, agent, withholding(sale, 100_000, 1_500), 98_500, cheque = true)
        r.returns.returned(cheque)
        r.noted(sale, 99_000)
        r.returns.voidReturn(cheque).expectError(422, "SAL_RECEIPT_ABOVE_BALANCE")
        assertEquals("DEVUELTO", r.returns.status(cheque))
        r.invariants("refused for the IVA withheld")
    }

    @Test
    fun `TC-SAL-033-10 an abono's void takes back what was owed`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val abono = r.abono(sale, 60_000)
        r.paid(sale, 40_000)
        r.noted(sale, 40_000)
        r.shows(sale, balance = 0, owed = 40_000)
        r.abonos.void(abono).andExpect(status().isOk)
        r.shows(sale, balance = 20_000, owed = 0)
        assertEquals(listOf<Pair<Any?, Long>>("NOTA" to 40_000L, "TRASLADO" to -40_000L), r.movements(sale))
        r.invariants("an abono voided")
    }

    @Test
    fun `TC-SAL-041-10 the cancellation of the note that owes gives the payable back`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val receipt = r.paid(sale, 100_000)
        r.notes.void(r.noted(sale, 30_000)).andExpect(status().isOk)
        r.shows(sale, balance = 0, owed = 0)
        assertEquals(listOf<Pair<Any?, Long>>("NOTA" to 30_000L, "NOTA_ANULADA" to -30_000L), r.movements(sale))
        r.invariants("cancelled")
        // The split changed since: the receipt was voided, so the reversal of the note's payable line is moved back.
        val note = r.noted(sale, 30_000)
        r.receipts.void(receipt).andExpect(status().isOk)
        r.notes.void(note).andExpect(status().isOk)
        r.shows(sale, balance = 100_000, owed = 0)
        r.invariants("cancelled after its receipt was voided")
    }

    @Test
    fun `TC-SAL-041-11 the cancellation of a note that did not owe takes back what another one owes`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val first = r.noted(sale, 30_000)
        r.paid(sale, 70_000)
        r.noted(sale, 20_000)
        r.shows(sale, balance = 0, owed = 20_000)
        r.notes.void(first).andExpect(status().isOk)
        r.shows(sale, balance = 10_000, owed = 0)
        assertEquals(listOf<Pair<Any?, Long>>("NOTA" to 20_000L, "TRASLADO" to -20_000L), r.movements(sale))
        r.invariants("the first note cancelled")
    }

    @Test
    fun `TC-SAL-038-38 the certifier rejects a note that owes`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        r.paid(sale, 100_000)
        mode(SimulatedMode.REJECT)
        val id = r.requested(sale, 30_000)
        r.notes
            .authorize(id)
            .andExpect(status().isOk)
            .also { assertEquals("ANULADA", it.read<String>("$.status")) }
        r.shows(sale, balance = 0, owed = 0)
        assertEquals(listOf<Pair<Any?, Long>>("NOTA" to 30_000L, "NOTA_ANULADA" to -30_000L), r.movements(sale))
        r.invariants("rejected")
    }

    @Test
    fun `TC-SAL-038-39 the certifier rejects a note after the split changed`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val receipt = r.paid(sale, 100_000)
        mode(SimulatedMode.UNREACHABLE)
        val id = r.noted(sale, 30_000)
        r.receipts.void(receipt).andExpect(status().isOk)
        r.shows(sale, balance = 70_000, owed = 0)
        mode(SimulatedMode.REJECT)
        runWorkerFor(c)
        assertEquals("ANULADA", r.notes.status(id))
        assertEquals(
            listOf<Pair<Any?, Long>>("NOTA" to 30_000L, "TRASLADO" to -30_000L, "NOTA_ANULADA" to -30_000L, "TRASLADO" to 30_000L),
            r.movements(sale),
        )
        r.shows(sale, balance = 100_000, owed = 0)
        r.invariants("rejected after its receipt was voided")
    }

    @Test
    fun `TC-SAL-010-14 a transfer after its month closed is posted today, never in the closed month`() {
        val c = company()
        var r = refunds(c)
        val sale = r.sale()
        val receipt = r.paid(sale, 100_000)
        r.noted(sale, 30_000)
        val cheque = r.sale()
        val number = r.returns.cheque(listOf(cheque to 100_000L))
        r.returns.returned(number)
        r.noted(cheque, 30_000)
        at(LocalDate.of(2026, 12, 2))
        c.closePeriod(2026, 11)
        r = refunds(c)
        r.receipts.void(receipt).andExpect(status().isOk)
        r.returns.voidReturn(number).andExpect(status().isOk)
        r.shows(sale, balance = 70_000, owed = 0)
        r.shows(cheque, balance = 0, owed = 30_000)
        assertEquals(
            listOf("2026-12-02"),
            c
                .query(
                    "SELECT DISTINCT e.entry_date FROM journal_entry e JOIN customer_refund_movement m ON m.entry_id = e.id " +
                        "WHERE m.kind = 'TRASLADO'",
                ).map { it["entry_date"].toString() },
        )
        r.invariants("the month closed between")
    }

    @Test
    fun `TC-SAL-010-15 a void dated before the entry of a note booked late in a closed month`() {
        val c = company()
        var r = refunds(c)
        val sale = r.sale()
        val note = r.requested(sale, 30_000)
        at(LocalDate.of(2026, 12, 2))
        r = refunds(c)
        val receipt = r.paid(sale, 100_000)
        at(LocalDate.of(2026, 12, 10))
        c.closePeriod(2026, 11)
        r = refunds(c)
        // Authorised with November closed: the note's entry is dated today, its movement the note's November date.
        r.notes.authorized(note)
        r.shows(sale, balance = 0, owed = 30_000)

        // The receipt's reversal takes its own date, the 2nd, before the note's entry of the 10th.
        r.receipts.void(receipt).andExpect(status().isOk)

        r.shows(sale, balance = 70_000, owed = 0)
        val moved =
            c
                .query(
                    "SELECT m.event_date, e.entry_date FROM customer_refund_movement m JOIN journal_entry e ON e.id = m.entry_id " +
                        "WHERE m.kind = 'TRASLADO'",
                ).single()
        assertEquals("2026-12-10", moved["entry_date"].toString())
        assertEquals("2026-12-10", moved["event_date"].toString())
        r.invariants("a void before a late note's entry")
    }

    @Test
    fun `TC-SAL-038-40 two notes authorised at once`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        r.paid(sale, 100_000)
        val one = r.requested(sale, 50_000)
        val two = r.requested(sale, 50_000)
        val versions = r.notes.version(one) to r.notes.version(two)
        val answers =
            r.receipts.concurrently(
                { r.notes.authorize(one, version = versions.first) },
                { r.notes.authorize(two, version = versions.second, by = r.notes.authoriser2) },
            )
        assertEquals(listOf(200, 200), answers.map { it.httpStatus() })
        r.shows(sale, balance = 0, owed = 100_000)
        r.invariants("two notes at once")
    }

    @Test
    fun `TC-SAL-038-41 a note authorised while its sale's receipt is voided`() {
        val c = company()
        val r = refunds(c)
        repeat(4) {
            val sale = r.sale()
            val receipt = r.paid(sale, 100_000)
            val note = r.requested(sale, 30_000)
            val versions = r.notes.version(note) to r.receipts.version(receipt)
            val answers =
                r.receipts.concurrently(
                    { r.notes.authorize(note, version = versions.first) },
                    { r.receipts.void(receipt, version = versions.second) },
                )
            assertEquals(listOf(200, 200), answers.map { it.httpStatus() })
            r.shows(sale, balance = 70_000, owed = 0)
            r.invariants("a note against a receipt's void")
        }
    }

    @Test
    fun `TC-SAL-038-42 with no payable account only a note that would owe is refused`() {
        val c = company()
        val r = refunds(c)
        val paid = r.sale()
        r.paid(paid, 100_000)
        val unpaid = r.sale()
        val owing = r.requested(paid, 30_000)
        c.role("CUSTOMER_REFUNDS_PAYABLE", null)
        r.notes.authorize(owing).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING").also {
            assertEquals("CUSTOMER_REFUNDS_PAYABLE", it.read<String>("$.params.role"))
        }
        assertEquals("PENDIENTE", r.notes.status(owing))
        r.noted(unpaid, 30_000)
        // The account the sale debited is no payable for it.
        val sibling = c.customer(receivables = Codes.RECEIVABLES_SIBLING)
        val onSibling = r.sale(customer = sibling)
        r.paid(onSibling, 100_000, customer = sibling)
        val refused = r.requested(onSibling, 30_000)
        c.role("CUSTOMER_REFUNDS_PAYABLE", Codes.RECEIVABLES_SIBLING)
        r.notes.authorize(refused).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
        assertEquals("PENDIENTE", r.notes.status(refused))
        r.notes.reject(refused).andExpect(status().isOk)
        c.role("CUSTOMER_REFUNDS_PAYABLE", Codes.REFUNDS_PAYABLE)
        r.notes.authorized(owing)
        // The sale's payable account stays the one its first movement fixed, whatever the role says later.
        c.role("CUSTOMER_REFUNDS_PAYABLE", null)
        r.noted(paid, 10_000)
        r.shows(paid, balance = 0, owed = 40_000)
        r.invariants("the role")
    }

    @Test
    fun `TC-SAL-002-09 the sale's amount owed, its note ceiling, and the creditable list`() {
        val c = company()
        val r = refunds(c)
        val paid = r.sale()
        r.paid(paid, 100_000)
        val full = r.sale()
        r.noted(full, 100_000)
        val cash = c.issued(c.cash())
        assertNull(
            r.notes.reader
                .get("$SALES/$cash")
                .read<Number?>("$.creditNoteAvailable"),
        )
        assertEquals(
            0L,
            r.notes.reader
                .get("$SALES/$cash")
                .read<Number>("$.refundOwed")
                .toLong(),
        )
        val creditable =
            r.notes.reader
                .get(SALES, "creditable" to "true")
                .read<List<String>>("$.items[*].id")
        assertEquals(listOf(paid), creditable)
        assertEquals(
            emptyList<String>(),
            r.notes.reader
                .get(SALES, "open" to "true")
                .read<List<String>>("$.items[*].id"),
        )
        r.requested(paid, 100_000)
        assertEquals(0L, r.figures(paid).third, "a pending note takes its part of the ceiling")
    }

    @Test
    fun `TC-CLI-002-07 the customer's page shows what is owed back`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        r.paid(sale, 100_000)
        r.noted(sale, 30_000)
        val reader = signedIn(c.tenant, "customer.read", SALE_READ)
        reader.get("/api/v1/customers/${c.credit}").andExpect(status().isOk).also {
            assertEquals(30_000L, it.read<Number>("$.refundsOwed").toLong())
            assertEquals(0L, it.read<Number>("$.receivablesBalance").toLong())
        }
        val body = signedIn(c.tenant, "customer.read").get("/api/v1/customers/${c.credit}").body()
        assertTrue("refundsOwed" !in body, "not shown without sale.read")
    }

    @Test
    fun `TC-SAL-025-08 the statement and the aging carry the transfers`() {
        val c = company()
        var r = refunds(c)
        val sale = r.sale()
        val receipt = r.paid(sale, 100_000)
        r.noted(sale, 30_000)
        at(LocalDate.of(2026, 11, 28))
        r = refunds(c)
        r.receipts.void(receipt).andExpect(status().isOk)
        val reader = signedIn(c.tenant, SALE_READ, RECEIPT_READ)
        val statement =
            reader
                .get("/api/v1/customers/${c.credit}/account-statement", "from" to "2026-11-01", "to" to "2026-11-28")
                .andExpect(status().isOk)
                .read<Map<String, Any?>>("$")

        @Suppress("UNCHECKED_CAST")
        val movements = statement["movements"] as List<Map<String, Any?>>
        assertEquals(
            listOf(30_000L to 0L, 0L to 30_000L),
            movements.filter { it["kind"] == "REFUND_TRANSFER" }.map { it["charge"].long() to it["credit"].long() },
        )
        assertEquals(70_000L, statement["closingBalance"].long())
        var running = statement["openingBalance"].long()
        movements.forEach {
            running += it["charge"].long() - it["credit"].long()
            assertEquals(running, it["balance"].long())
        }

        fun aging(asOf: String): Long =
            reader
                .get(RECEIVABLES, "asOf" to asOf, "customerId" to c.credit.toString())
                .read<List<Map<String, Any?>>>("$.items")
                .sumOf { it["total"].long() }
        assertEquals(0L, aging("2026-11-26"), "paid and credited, what is owed not receivable")
        assertEquals(70_000L, aging("2026-11-28"))
    }

    @Test
    fun `TC-SAL-002-10 another company sees none of it`() {
        val mine = company()
        val theirs = company()
        val r = refunds(mine)
        val sale = r.sale()
        r.paid(sale, 100_000)
        r.noted(sale, 30_000)
        assertEquals(1L, mine.appCount("SELECT count(*) FROM customer_refund_movement"))
        assertEquals(0L, theirs.appCount("SELECT count(*) FROM customer_refund_movement"))
        assertEquals(0L, theirs.appCount("SELECT count(*) FROM customer_refund_movement WHERE sale_id = '$sale'"))
        signedIn(theirs.tenant, SALE_READ).get("$SALES/$sale").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-SAL-038-43 the database refuses hand-made rows`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val receipt = r.paid(sale, 100_000)
        val note = r.noted(sale, 30_000)
        val movement =
            c
                .query(
                    "SELECT id, customer_id, account_id, document_id, created_by FROM customer_refund_movement WHERE sale_id = ?::uuid",
                    sale,
                ).single()
        // An entry of the sale's own that no movement uses, so the guards are reached, not the unique index.
        val other = c.query("SELECT entry_id FROM receipt WHERE id = ?::uuid", receipt).single()["entry_id"]

        fun insert(
            kind: String,
            amount: Long,
            account: Any? = movement["account_id"],
            of: String = sale,
            document: String = "RECEIPT",
            documentId: Any = receipt,
        ): String? =
            c.ownerError(
                "INSERT INTO customer_refund_movement (id, tenant_id, sale_id, customer_id, kind, amount, account_id, document_type, " +
                    "document_id, entry_id, event_date, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$of', " +
                    "'${movement["customer_id"]}', '$kind', $amount, '$account', '$document', '$documentId', '$other', '2026-11-26', " +
                    "'${movement["created_by"]}')",
            )

        fun refused(
            expected: String,
            message: String?,
        ) {
            assertNotNull(message, expected)
            assertTrue(expected in message!!, "'$expected' in: $message")
        }
        refused("a transfer's entry debits and credits", insert("TRASLADO", 1_000))
        refused("a transfer is caused by a document of its sale", insert("TRASLADO", 1_000, documentId = UUID.randomUUID()))
        refused("a refund's movement is what its entry", insert("REEMBOLSO", -1_000, document = "CUSTOMER_REFUND"))
        refused("on the payable account its first movement fixed", insert("TRASLADO", 1_000, account = c.account(Codes.RECEIVABLES)))
        refused("a movement is of a credit sale", insert("TRASLADO", 1_000, of = c.issued(c.cash())))
        refused("a movement is written once", c.ownerError("UPDATE customer_refund_movement SET amount = 1 WHERE id = '${movement["id"]}'"))
        assertNotNull(c.ownerError("DELETE FROM customer_refund_movement WHERE id = '${movement["id"]}'"))
        refused("permission denied", c.ownerError("BEGIN", "SET LOCAL ROLE bba_app", "UPDATE customer_refund_movement SET amount = 1"))

        /** The statements run with [table]'s own triggers off but [kept], in one transaction the refusal rolls back. */
        fun tampered(
            table: String,
            kept: String?,
            vararg sql: String,
        ): String? =
            c.ownerError(
                *(
                    listOf("BEGIN", "ALTER TABLE $table DISABLE TRIGGER USER") +
                        listOfNotNull(kept?.let { "ALTER TABLE $table ENABLE TRIGGER $it" }) + sql + "COMMIT"
                ).toTypedArray(),
            )
        // A receipt voided by hand, with no transfer: the movements are no longer P.
        refused(
            "is moved to what is owed to the customer",
            tampered(
                "receipt",
                "receipt_refund_movements_tg",
                "UPDATE receipt SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = created_by " +
                    "WHERE id = '$receipt'",
            ),
        )
        // The note's payable line on another account.
        refused(
            "its entry''s lines".replace("''", "'"),
            tampered(
                "journal_entry_line",
                null,
                "UPDATE journal_entry_line SET account_id = '${c.account(Codes.RECEIVABLES)}' WHERE account_id = " +
                    "'${movement["account_id"]}' AND entry_id = (SELECT entry_id FROM sale_note WHERE id = '$note')",
                "SELECT sale_note_entry_agrees('${c.tenant}', '$note')",
            ),
        )
        // A transfer entry is never voided.
        val later = r.sale()
        val voided = r.paid(later, 100_000)
        r.noted(later, 30_000)
        r.receipts.void(voided).andExpect(status().isOk)
        refused(
            "a transfer's entry debits and credits",
            tampered(
                "journal_entry",
                "journal_entry_refund_transfer_tg",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = " +
                    "(SELECT entry_id FROM sale WHERE id = '$later') WHERE document_type = 'CUSTOMER_REFUND_TRANSFER'",
            ),
        )
        // A transfer that lowers the payable, its entry dated before the sale's other movements.
        val lowering =
            c
                .query("SELECT id, entry_id FROM customer_refund_movement WHERE sale_id = ?::uuid AND kind = 'TRASLADO'", later)
                .single()
        refused(
            "no earlier than the sale's other movements",
            tampered(
                "journal_entry",
                null,
                "UPDATE journal_entry SET document_date = document_date - 1 WHERE id = '${lowering["entry_id"]}'",
                "SELECT customer_refund_transfer_agrees('${c.tenant}', '${lowering["id"]}')",
            ),
        )
        // And never later than its event, as the movement says it.
        refused(
            "dated no later than its event",
            tampered(
                "journal_entry",
                null,
                // Both dates, or the entry's own check refuses first.
                "UPDATE journal_entry SET document_date = document_date + 1, entry_date = entry_date + 1 " +
                    "WHERE id = '${lowering["entry_id"]}'",
                "SELECT customer_refund_transfer_agrees('${c.tenant}', '${lowering["id"]}')",
            ),
        )
        r.invariants("unchanged")
    }

    @Test
    fun `TC-SAL-038-47 the database keeps the two ceilings of a sale`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val abono = r.abono(sale, 60_000)
        r.paid(sale, 40_000)
        r.noted(sale, 40_000)

        fun held(
            abonos: Long,
            money: Long,
        ): String? =
            c.ownerError(
                "BEGIN",
                "ALTER TABLE customer_note_application DISABLE TRIGGER USER",
                "ALTER TABLE receipt_application DISABLE TRIGGER USER",
                "UPDATE customer_note_application SET amount = $abonos WHERE note_id = '$abono'",
                "UPDATE receipt_application SET amount = $money WHERE sale_id = '$sale'",
                "SELECT sale_receipts_hold('${c.tenant}', '$sale')",
                "COMMIT",
            )
        // Received and abonos above the total; then within it, with the note above what is left.
        assertTrue("apply" in held(70_000, 40_000).orEmpty())
        assertTrue("add up to" in held(70_000, 30_000).orEmpty())
        r.invariants("unchanged")
    }
}
