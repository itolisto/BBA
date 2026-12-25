package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.random.Random

/**
 * BR-SAL-050, BR-SAL-051: a few hundred events in any valid order on several credit sales (a fixed seed), refunds among them, with the
 * invariants of [RefundDesk.invariants] checked after each and, at every approval, the posted refunds within the confirmed money. The clock is noon of 2026-11-26 in Guatemala; documents are dated on any day from
 * their sale's (or receipt's) to today, so a cheque is returned before the date of a note recorded earlier.
 *
 * TC-SAL-004-39 is a second run with its own seed: voids accepted, refused and left pending, the worker, and receipts on a voided sale
 * that owes again (UC-SAL-004 A7), over the same events and invariants.
 */
class SaleRefundPayableRandomApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private class Run(
        val r: RefundDesk,
        val customers: List<UUID>,
        val agent: UUID,
        val random: Random,
        val d: RefundDocDesk,
    ) {
        val c = r.c
        var cheques = 0

        fun ids(
            sql: String,
            vararg parameters: Any?,
        ): List<String> = c.query(sql, *parameters).map { it.values.first().toString() }

        fun <T> pick(items: List<T>): T? = if (items.isEmpty()) null else items[random.nextInt(items.size)]

        /** A whole number of cents up to [most], often all of it. */
        fun some(most: Long): Long = if (most <= 1 || random.nextInt(3) == 0) most else 1 + random.nextLong(most)

        fun sales(): List<String> = ids("SELECT id FROM sale WHERE status = 'EMITIDA' ORDER BY number")

        /** The live sales a credit note or an abono is asked for: none while the sale's void waits (UC-SAL-004 A3). */
        private fun noteable(): List<String> =
            ids("SELECT id FROM sale WHERE status = 'EMITIDA' AND fel_status = 'CERTIFICADO' ORDER BY number")

        /** Any day from [from] to today. */
        fun dayFrom(from: LocalDate): LocalDate = from.plusDays(random.nextLong(ChronoUnit.DAYS.between(from, c.today()) + 1))

        fun dateOf(
            sql: String,
            id: String,
        ): LocalDate =
            LocalDate.parse(
                c
                    .query(sql, id)
                    .single()
                    .values
                    .first()
                    .toString(),
            )

        fun saleDate(sale: String) = dateOf("SELECT sale_date FROM sale WHERE id = ?::uuid", sale)

        fun customerOf(sale: String): UUID =
            c.query("SELECT customer_id FROM sale WHERE id = ?::uuid", sale).single()["customer_id"] as UUID

        fun sell(): ResultActions? {
            if (sales().size >= MOST_SALES) return null
            return sellTo(if (random.nextInt(4) == 0) agent else customers[random.nextInt(customers.size)])
        }

        fun sellTo(customer: UUID): ResultActions {
            val amount = (20 + random.nextInt(180)) * 1_000L
            val date = dayFrom(c.today().minusDays(MOST_DAYS))
            return c.issue(c.body(listOf(c.line(c.service, 1000, amount)), customer = customer, date = date))
        }

        /** What the credit notes and abonos leave of the total (BR-SAL-050): after a refund and a return the customer may owe more. */
        fun withholdingRoom(sale: String): Long =
            c
                .query(
                    "SELECT s.total - coalesce((SELECT sum(n.total) FROM sale_note n WHERE n.sale_id = s.id AND n.status = 'AUTORIZADA' " +
                        "AND n.type = 'NCV' AND n.refund_form = 'SALDO'), 0) - coalesce((SELECT sum(a.amount) " +
                        "FROM customer_note_application a JOIN customer_note n ON n.id = a.note_id WHERE a.sale_id = s.id " +
                        "AND n.status = 'CONTABILIZADA'), 0) AS room FROM sale s WHERE s.id = ?::uuid",
                    sale,
                ).single()["room"]
                .long()

        fun collect(cheque: Boolean): ResultActions? {
            val sale = pick(sales().filter { r.figures(it).first > 0 }) ?: return null
            val balance = r.figures(sale).first
            val amount = some(balance)
            val customer = customerOf(sale)
            // A withholding agent's receipt withholds what the law lets it (15% of the sale's IVA) while no live receipt withholds it.
            val withholding =
                ids(
                    "SELECT x.receipt_id FROM receipt_application x JOIN receipt r ON r.id = x.receipt_id " +
                        "WHERE x.sale_id = ?::uuid AND x.vat_withheld > 0 AND r.status = 'CONTABILIZADO'",
                    sale,
                )
            val withheld =
                if (customer != agent || withholding.isNotEmpty()) {
                    0
                } else {
                    val vat = c.query("SELECT vat_total FROM sale WHERE id = ?::uuid", sale).single()["vat_total"].long()
                    minOf(vat * 15 / 100, amount - 1, withholdingRoom(sale)).coerceAtLeast(0)
                }
            val date = dayFrom(saleDate(sale))
            val application =
                """{"saleId":"$sale","amount":$amount""" +
                    (
                        if (withheld > 0) {
                            ""","vatWithheld":{"amount":$withheld,"certificateNumber":"CR-${++cheques}",""" +
                                """"certificateDate":"$date"}"""
                        } else {
                            ""
                        }
                    ) + "}"
            val form =
                if (cheque) {
                    """"form":"CHEQUE","bankAccountId":"${c.bank}","reference":"CHQ-${++cheques}","""
                } else {
                    """"form":"EFECTIVO","branchId":"${c.b1}","""
                }
            return r.receipts.record(
                """{"customerId":"$customer","receiptDate":"$date",$form"amount":${amount - withheld},""" +
                    """"applications":[$application]}""",
            )
        }

        fun credit(): ResultActions? {
            val sale = pick(noteable().filter { (r.figures(it).third ?: 0) > 0 }) ?: return null
            val id = r.requested(sale, some(r.figures(sale).third!!), dayFrom(saleDate(sale)))
            return r.notes.authorize(id)
        }

        fun cancelNote(): ResultActions? {
            // One of a sale with a live refund is refused (BR-SAL-052).
            val note = pick(ids("SELECT n.id FROM sale_note n WHERE n.status = 'AUTORIZADA' ORDER BY n.number")) ?: return null
            return r.notes.void(note)
        }

        private fun cheque(confirmed: Boolean): String? =
            pick(
                ids(
                    "SELECT id FROM receipt WHERE status = 'CONTABILIZADO' AND form = 'CHEQUE' AND funds_released_on IS " +
                        (if (confirmed) "NOT NULL" else "NULL") + " ORDER BY number",
                ),
            )

        fun confirm(): ResultActions? {
            val receipt = cheque(confirmed = false) ?: return null
            val day = dayFrom(dateOf("SELECT receipt_date FROM receipt WHERE id = ?::uuid", receipt))
            return d.confirmer.post(
                "$RECEIPTS/$receipt/confirm-cheque",
                """{"fundsReleasedOn":"$day"}""",
                ifMatch(r.returns.version(receipt)),
            )
        }

        fun unconfirm(): ResultActions? {
            val receipt = cheque(confirmed = true) ?: return null
            return d.confirmer.post("$RECEIPTS/$receipt/unconfirm-cheque", null, ifMatch(r.returns.version(receipt)))
        }

        private fun refund(status: String): String? = pick(ids("SELECT id FROM customer_refund WHERE status = '$status' ORDER BY number"))

        fun prepare(): ResultActions? {
            val payables = d.preparer.get(REFUND_PAYABLES, "size" to "200")
            val open = payables.read<List<Map<String, Any?>>>("$.items[?(@.available > 0)]")
            val row = pick(open) ?: return null
            val sale = (row["sale"] as Map<*, *>)["id"] as String
            val floor = LocalDate.parse(row["earliestRefundDate"] as String)
            val method = if (random.nextBoolean()) "CHEQUE" else "TRANSFERENCIA"
            return d.prepare(d.body(sale, some((row["available"] as Number).toLong()), dayFrom(floor), method))
        }

        fun approve(): ResultActions? {
            val id = refund("PENDIENTE") ?: return null
            val answer = d.approve(id)
            if (answer.andReturn().response.status == 200) withinConfirmedMoney(id)
            return answer
        }

        /** BR-SAL-053: right after an approval, the sale's posted refunds are within `max(N + confirmed M + W + B - T, 0)`. */
        private fun withinConfirmedMoney(id: String) {
            val row =
                c
                    .query(
                        """
                        SELECT
                          (SELECT coalesce(sum(f2.amount), 0) FROM customer_refund f2 WHERE f2.sale_id = s.id
                             AND f2.status = 'CONTABILIZADO') AS posted,
                          coalesce((SELECT sum(t.total) FROM sale_note t WHERE t.sale_id = s.id AND t.type = 'NCV'
                             AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA'), 0)
                          + coalesce((SELECT sum(x.amount) FROM receipt_application x JOIN receipt r ON r.id = x.receipt_id
                             WHERE x.sale_id = s.id AND r.status = 'CONTABILIZADO'), 0)
                          - coalesce((SELECT sum(x.amount - x.vat_withheld) FROM receipt_application x JOIN receipt r
                             ON r.id = x.receipt_id WHERE x.sale_id = s.id AND r.status = 'CONTABILIZADO' AND r.form = 'CHEQUE'
                             AND r.funds_released_on IS NULL), 0)
                          + coalesce((SELECT sum(a.amount) FROM customer_note_application a JOIN customer_note n ON n.id = a.note_id
                             WHERE a.sale_id = s.id AND n.status = 'CONTABILIZADA'), 0)
                          - CASE WHEN s.status = 'ANULADA' THEN 0 ELSE s.total END AS confirmed
                        FROM customer_refund f JOIN sale s ON s.id = f.sale_id WHERE f.id = ?::uuid
                        """.trimIndent(),
                        id,
                    ).single()
            assertTrue(row["posted"].long() <= maxOf(row["confirmed"].long(), 0), "posted refunds within the confirmed money: $row")
        }

        fun reject(): ResultActions? = refund("PENDIENTE")?.let { d.reject(it) }

        fun voidRefund(): ResultActions? = refund("CONTABILIZADO")?.let { d.void(it) }

        fun voidReceipt(): ResultActions? {
            val receipt = pick(ids("SELECT id FROM receipt WHERE status = 'CONTABILIZADO' ORDER BY number")) ?: return null
            return r.receipts.void(receipt, version = r.returns.version(receipt))
        }

        fun returnCheque(): ResultActions? {
            val receipt =
                pick(ids("SELECT id FROM receipt WHERE status = 'CONTABILIZADO' AND form = 'CHEQUE' ORDER BY number")) ?: return null
            return r.returnedOn(receipt, dayFrom(dateOf("SELECT receipt_date FROM receipt WHERE id = ?::uuid", receipt)))
        }

        fun voidReturn(): ResultActions? {
            val receipt = pick(ids("SELECT id FROM receipt WHERE status = 'DEVUELTO' ORDER BY number")) ?: return null
            return r.returns.voidReturn(receipt)
        }

        /**
         * What an abono may apply to [sale] (BR-SAL-050): its balance, within what the credit notes, the IVA withheld and the abonos leave
         * of its total, which after a refund and a returned cheque is less.
         */
        private fun abonoRoom(sale: String): Long {
            val taken =
                c
                    .query(
                        """
                        SELECT s.total
                          - coalesce((SELECT sum(t.total) FROM sale_note t WHERE t.sale_id = s.id AND t.type = 'NCV'
                              AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA'), 0)
                          - coalesce((SELECT sum(x.vat_withheld) FROM receipt_application x JOIN receipt r ON r.id = x.receipt_id
                              WHERE x.sale_id = s.id AND r.status = 'CONTABILIZADO'), 0)
                          - coalesce((SELECT sum(a.amount) FROM customer_note_application a JOIN customer_note n ON n.id = a.note_id
                              WHERE a.sale_id = s.id AND n.status = 'CONTABILIZADA'), 0) AS room
                        FROM sale s WHERE s.id = ?::uuid
                        """.trimIndent(),
                        sale,
                    ).single()["room"]
                    .long()
            return minOf(r.figures(sale).first, taken)
        }

        fun abono(): ResultActions? {
            val sale = pick(noteable().filter { abonoRoom(it) > 0 }) ?: return null
            val customer = customerOf(sale)
            val amount = some(abonoRoom(sale))
            val id =
                r.abonos.requested(
                    r.abonos.body(
                        "ABONO",
                        amount,
                        customer = customer,
                        date = dayFrom(saleDate(sale)),
                        applications = r.abonos.applications(Triple(sale, false, amount)),
                    ),
                )
            return r.abonos.approve(id)
        }

        fun voidAbono(): ResultActions? {
            val note = pick(ids("SELECT id FROM customer_note WHERE status = 'CONTABILIZADA' ORDER BY number")) ?: return null
            return r.abonos.void(note)
        }

        companion object {
            const val MOST_SALES = 10

            // The furthest back a sale may be dated (UC-SAL-003).
            const val MOST_DAYS = 5L
        }
    }

    @Test
    fun `TC-SAL-038-44 six hundred events in a random order keep every figure`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val r = RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        val agent =
            c.customer().also { c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$it'") }
        val d = RefundDocDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        val run = Run(r, listOf(c.credit, c.customer()), agent, Random(SEED), d)
        repeat(3) { run.sellTo(agent).andReturn() }
        val events: List<Pair<String, () -> ResultActions?>> =
            listOf(
                "sale" to run::sell,
                "cash receipt" to { run.collect(cheque = false) },
                "cheque receipt" to { run.collect(cheque = true) },
                "cheque receipt" to { run.collect(cheque = true) },
                "credit note" to run::credit,
                "credit note" to run::credit,
                "credit note" to run::credit,
                "note cancelled" to run::cancelNote,
                "receipt void" to run::voidReceipt,
                "cheque return" to run::returnCheque,
                "return void" to run::voidReturn,
                "abono" to run::abono,
                "abono void" to run::voidAbono,
                "confirmation" to run::confirm,
                "confirmation" to run::confirm,
                "confirmation removed" to run::unconfirm,
                "refund" to run::prepare,
                "refund" to run::prepare,
                "refund" to run::prepare,
                "refund approval" to run::approve,
                "refund approval" to run::approve,
                "refund rejection" to run::reject,
                "refund void" to run::voidRefund,
            )
        val done = mutableMapOf<String, Int>()
        val refused = mutableMapOf<String, Int>()
        var steps = 0
        while (done.values.sum() < EVENTS && steps < EVENTS * 4) {
            steps++
            val (name, event) = events[run.random.nextInt(events.size)]
            val answer = event()?.andReturn()?.response ?: continue
            if (answer.status < 300) {
                done.merge(name, 1, Int::plus)
                r.invariants("event $steps, $name")
            } else {
                // A rule may refuse an event (a return's void past the total, a certificate used); nothing else may happen. An approval is
                // also refused when the payable, or a cheque's funds, came after the pending refund's date since it was prepared.
                val dateMoved = name == "refund approval" && answer.status == 400 && "\"refundDate\"" in answer.contentAsString
                assertTrue(answer.status in setOf(409, 422) || dateMoved, "event $steps, $name: ${answer.status} ${answer.contentAsString}")
                refused.merge("$name ${answer.contentAsString.substringAfter("\"code\":\"").substringBefore('"')}", 1, Int::plus)
                r.invariants("event $steps, $name refused")
            }
        }
        println("random events: $done; refused: $refused")
        assertTrue(done.values.sum() >= EVENTS, "$done; refused: $refused")
        assertTrue(done.size == events.map { it.first }.distinct().size, "every kind of event happened: $done; $refused")
        val kinds = c.query("SELECT DISTINCT kind FROM customer_refund_movement ORDER BY kind").map { it["kind"] }
        assertTrue(
            kinds == listOf("NOTA", "NOTA_ANULADA", "REEMBOLSO", "REEMBOLSO_ANULADO", "TRASLADO"),
            "every movement kind happened: $kinds",
        )
        assertTrue(r.withheldAndOwed, "some sale with IVA withheld was owed something")
        val moved =
            c.query(
                "SELECT count(*) AS n FROM receipt_return t JOIN customer_refund_movement m ON m.document_id = t.id " +
                    "AND m.document_type = 'RECEIPT_RETURN' WHERE t.return_date < m.event_date",
            )
        println("transfers dated after their cheque's return: ${moved.single()["n"]}")
    }

    /** What an event answered: the status and body of its request, or 200 for a run of the worker that did its work. */
    private data class Answer(
        val status: Int,
        val body: String = "",
    ) {
        val code: String
            get() = if (status >= 400 && "\"code\":\"" in body) body.substringAfter("\"code\":\"").substringBefore('"') else ""
    }

    /** An event of the run with voids: [expected] says which answer counts it as done, any other 409 or 422 as refused. */
    private class Event(
        val name: String,
        val act: () -> Answer?,
        val expected: (Answer) -> Boolean = { it.status < 300 },
    )

    private fun ResultActions.answer(): Answer = andReturn().response.let { Answer(it.status, it.contentAsString) }

    /** UC-SAL-004 A7: the voids, the worker and what a voided sale takes afterwards, over the events of [run]. */
    private inner class Voids(
        private val run: Run,
    ) {
        private val r = run.r
        private val c = run.c

        private fun felStatus(sale: String): String =
            c.query("SELECT fel_status FROM sale WHERE id = ?::uuid", sale).single()["fel_status"] as String

        /** What BR-SAL-009 refuses a void for: a note, an abono, IVA withheld or a live refund. */
        private val held =
            """
            (EXISTS (SELECT 1 FROM sale_note n WHERE n.sale_id = s.id AND (n.status = 'AUTORIZADA'
               OR (n.status = 'ANULADA' AND n.stock_kept)))
             OR EXISTS (SELECT 1 FROM customer_note_application a JOIN customer_note n ON n.id = a.note_id
               WHERE a.sale_id = s.id AND n.status = 'CONTABILIZADA')
             OR EXISTS (SELECT 1 FROM receipt_application x JOIN receipt v ON v.id = x.receipt_id
               WHERE x.sale_id = s.id AND v.status = 'CONTABILIZADO' AND x.vat_withheld > 0)
             OR EXISTS (SELECT 1 FROM customer_refund f WHERE f.sale_id = s.id AND f.status IN ('PENDIENTE', 'CONTABILIZADO')))
            """.trimIndent()

        private fun certified(where: String): List<String> =
            run.ids(
                "SELECT s.id FROM sale s WHERE s.status = 'EMITIDA' AND s.fel_status = 'CERTIFICADO' AND $where ORDER BY s.number",
            )

        /** A sale a void is accepted for, most often one with a posted receipt, and of those most often a cheque's. */
        private fun voidable(): String? {
            fun with(form: String) =
                certified(
                    "NOT $held AND EXISTS (SELECT 1 FROM receipt_application x JOIN receipt v ON v.id = x.receipt_id " +
                        "WHERE x.sale_id = s.id AND v.status = 'CONTABILIZADO' AND v.form LIKE '$form')",
                )
            val choice = run.random.nextInt(8)
            val preferred =
                when {
                    choice < 4 -> with("CHEQUE")
                    choice < 6 -> with("%")
                    else -> emptyList()
                }
            return run.pick(preferred.ifEmpty { certified("NOT $held") })
        }

        private fun <T> certifierIn(
            mode: SimulatedMode,
            action: () -> T,
        ): T {
            mode(mode)
            try {
                return action()
            } finally {
                mode(SimulatedMode.SUCCEED)
            }
        }

        private fun ask(
            sale: String,
            mode: SimulatedMode,
        ): Answer {
            val version = c.query("SELECT version FROM sale WHERE id = ?::uuid", sale).single()["version"].long()
            return certifierIn(mode) { c.void(sale, version = version, by = r.receipts.finance).answer() }
        }

        fun accepted(): Answer? {
            val sale = voidable() ?: return null
            val answer = ask(sale, SimulatedMode.SUCCEED)
            assertEquals(200 to "ANULADO", answer.status to felStatus(sale), "the void of $sale: ${answer.body}")
            return answer
        }

        fun leftPending(): Answer? {
            if (pending().size >= MOST_PENDING) return null
            val sale = voidable() ?: return null
            val answer = ask(sale, SimulatedMode.UNREACHABLE)
            assertEquals(200 to "ANULACION_PENDIENTE", answer.status to felStatus(sale), "the void of $sale: ${answer.body}")
            return answer
        }

        fun refusedByCertifier(): Answer? {
            val sale = voidable() ?: return null
            val answer = ask(sale, SimulatedMode.REFUSE_CANCEL)
            assertEquals(422 to "SAL_FEL_CANCEL_REFUSED", answer.status to answer.code, "the void of $sale: ${answer.body}")
            assertEquals("CERTIFICADO", felStatus(sale), "the refused void of $sale")
            return answer
        }

        fun refusedByRule(): Answer? {
            val sale = run.pick(certified(held)) ?: return null
            val answer = ask(sale, SimulatedMode.SUCCEED)
            assertTrue(answer.status == 409 && answer.code.startsWith("SAL_HAS_"), "the void of $sale: ${answer.status} ${answer.body}")
            return answer
        }

        private fun pending(): List<String> = run.ids("SELECT id FROM sale WHERE fel_status = 'ANULACION_PENDIENTE' ORDER BY number")

        /** One run of the worker for one pending void, made due without moving the clock. */
        private fun worked(
            mode: SimulatedMode,
            left: String,
        ): Answer? {
            val sale = run.pick(pending()) ?: return null
            c.owner(
                "UPDATE sale_fel_outbox SET next_attempt_at = '${clock.instant().minus(Duration.ofHours(1))}', claimed_until = NULL " +
                    "WHERE sale_id = '$sale' AND done_at IS NULL",
            )
            certifierIn(mode) { worker.runFor(c.tenant) }
            val failure = c.outbox(sale).filter { it["action"] == "CANCEL" }.map { it["last_error"] }
            assertEquals(left, felStatus(sale), "the worker on $sale: $failure")
            return Answer(200)
        }

        fun workerAccepts(): Answer? = worked(SimulatedMode.SUCCEED, "ANULADO")

        fun workerRefused(): Answer? = worked(SimulatedMode.REFUSE_CANCEL, "CERTIFICADO")

        fun voided(): List<String> = run.ids("SELECT id FROM sale WHERE status = 'ANULADA' ORDER BY number")

        /** The voided sales that owe [owing] again, or nothing, with what each owes, in their numbers' order. */
        private fun voidedSales(owing: Boolean): List<Pair<String, Long>> {
            val balances = r.sales().associate { it.id.toString() to it.balance }
            return run
                .ids("SELECT id FROM sale WHERE status = 'ANULADA' AND condition = 'CREDITO' ORDER BY number")
                .map { it to balances.getValue(it) }
                .filter { (it.second > 0) == owing }
        }

        private fun receipt(
            sale: String,
            amount: Long,
        ): Answer {
            val form =
                if (run.random.nextBoolean()) {
                    """"form":"CHEQUE","bankAccountId":"${c.bank}","reference":"CHQ-${++run.cheques}","""
                } else {
                    """"form":"EFECTIVO","branchId":"${c.b1}","""
                }
            return r.receipts
                .record(
                    """{"customerId":"${run.customerOf(sale)}","receiptDate":"${c.today()}",$form"amount":$amount,""" +
                        """"applications":[{"saleId":"$sale","amount":$amount}]}""",
                ).answer()
        }

        /** A money receipt on a voided sale that owes again (V344:R-79b): always taken. */
        fun collected(): Answer? {
            val (sale, balance) = run.pick(voidedSales(owing = true)) ?: return null
            val answer = receipt(sale, run.some(balance))
            assertEquals(201, answer.status, "the receipt of voided $sale, owing $balance: ${answer.body}")
            return answer
        }

        /** More than a voided sale owes, or anything when it owes nothing. */
        fun receiptRefused(): Answer? {
            val owing = run.random.nextBoolean()
            val (sale, balance) = run.pick(voidedSales(owing)) ?: return null
            val answer = receipt(sale, balance + 1_000)
            val refusal = if (owing) 422 to "SAL_RECEIPT_ABOVE_BALANCE" else 409 to "SAL_SALE_NOT_COLLECTABLE"
            assertEquals(refusal, answer.status to answer.code, "the receipt of voided $sale, owing $balance: ${answer.body}")
            return answer
        }

        /** A credit note or an abono asked for a sale that is voided or being voided. */
        fun noteRefused(): Answer? {
            val sale =
                run.pick(run.ids("SELECT id FROM sale WHERE fel_status IN ('ANULACION_PENDIENTE', 'ANULADO') ORDER BY number"))
                    ?: return null
            return if (run.random.nextBoolean()) {
                r.notes.request(r.notes.body(sale, lines = r.notes.lines(1 to 1_000L), date = c.today())).answer()
            } else {
                r.abonos
                    .request(
                        r.abonos.body(
                            "ABONO",
                            1_000,
                            customer = run.customerOf(sale),
                            date = c.today(),
                            applications = r.abonos.applications(Triple(sale, false, 1_000L)),
                        ),
                    ).answer()
            }
        }

        private val refundedCheques =
            "SELECT v.id FROM receipt v WHERE v.status = 'CONTABILIZADO' AND v.form = 'CHEQUE' AND EXISTS " +
                "(SELECT 1 FROM receipt_application x JOIN sale s ON s.id = x.sale_id WHERE x.receipt_id = v.id " +
                "AND s.status = 'ANULADA'"

        /** Half the time, the return of a cheque whose voided sale has a posted refund: the sale owes again. */
        fun returnCheque(): Answer? {
            val cheque =
                run.pick(
                    run.ids(
                        "$refundedCheques AND EXISTS (SELECT 1 FROM customer_refund f WHERE f.sale_id = s.id " +
                            "AND f.status = 'CONTABILIZADO')) ORDER BY v.number",
                    ),
                )
            if (cheque == null || run.random.nextBoolean()) return run.returnCheque()?.answer()
            val date = run.dayFrom(run.dateOf("SELECT receipt_date FROM receipt WHERE id = ?::uuid", cheque))
            return r.returnedOn(cheque, date).answer()
        }

        /** Half the time, the confirmation of a cheque of a voided sale, without which its money is not refunded. */
        fun confirm(): Answer? {
            val cheque = run.pick(run.ids("$refundedCheques) AND v.funds_released_on IS NULL ORDER BY v.number"))
            if (cheque == null || run.random.nextBoolean()) return run.confirm()?.answer()
            val day = run.dayFrom(run.dateOf("SELECT receipt_date FROM receipt WHERE id = ?::uuid", cheque))
            return run.d.confirmer
                .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"$day"}""", ifMatch(r.returns.version(cheque)))
                .answer()
        }
    }

    @Test
    fun `TC-SAL-004-39 random events with voids keep every figure`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val r = RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        val agent =
            c.customer().also { c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$it'") }
        val d = RefundDocDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        val run = Run(r, listOf(c.credit, c.customer()), agent, Random(SEED_VOIDS), d)
        val voids = Voids(run)
        repeat(3) { run.sellTo(c.credit).andReturn() }

        fun http(
            name: String,
            event: () -> ResultActions?,
        ) = Event(name, { event()?.answer() })
        val events =
            listOf(
                http("sale", run::sell),
                http("sale", run::sell),
                http("sale", run::sell),
                http("cash receipt") { run.collect(cheque = false) },
                http("cheque receipt") { run.collect(cheque = true) },
                http("cheque receipt") { run.collect(cheque = true) },
                http("cheque receipt") { run.collect(cheque = true) },
                http("credit note", run::credit),
                http("note cancelled", run::cancelNote),
                http("receipt void", run::voidReceipt),
                Event("cheque return", voids::returnCheque),
                Event("cheque return", voids::returnCheque),
                http("return void", run::voidReturn),
                http("abono", run::abono),
                http("abono void", run::voidAbono),
                Event("confirmation", voids::confirm),
                Event("confirmation", voids::confirm),
                http("confirmation removed", run::unconfirm),
                http("refund", run::prepare),
                http("refund", run::prepare),
                http("refund", run::prepare),
                http("refund approval", run::approve),
                http("refund approval", run::approve),
                http("refund approval", run::approve),
                http("refund rejection", run::reject),
                http("refund void", run::voidRefund),
                Event("void accepted", voids::accepted),
                Event("void accepted", voids::accepted),
                Event("void left pending", voids::leftPending),
                Event("void refused by the certifier", voids::refusedByCertifier) { it.code == "SAL_FEL_CANCEL_REFUSED" },
                Event("void refused by a rule", voids::refusedByRule) { it.status == 409 },
                Event("worker accepts", voids::workerAccepts),
                Event("worker refused", voids::workerRefused),
                Event("voided sale collected", voids::collected),
                Event("voided sale collected", voids::collected),
                Event("voided sale collected", voids::collected),
                Event("receipt refused on a voided sale", voids::receiptRefused) { it.status in setOf(409, 422) },
                Event("note or abono refused on a void", voids::noteRefused) { it.status in setOf(409, 422) },
            )
        val done = mutableMapOf<String, Int>()
        val refused = mutableMapOf<String, Int>()
        val log = mutableListOf<String>()
        try {
            var steps = 0
            while (done.values.sum() < EVENTS && steps < EVENTS * 6) {
                steps++
                val event = events[run.random.nextInt(events.size)]
                log.add("$steps ${event.name}")
                val answer = event.act()
                if (answer == null) {
                    log.removeLast()
                    continue
                }
                log[log.lastIndex] = "${log.last()} ${answer.status} ${answer.code}"
                val label = "event $steps, ${event.name}"
                if (event.expected(answer)) {
                    done.merge(event.name, 1, Int::plus)
                } else {
                    // As in TC-SAL-038-44: a rule may refuse an event, and an approval's date may have moved; nothing else may happen.
                    val dateMoved = event.name == "refund approval" && answer.status == 400 && "\"refundDate\"" in answer.body
                    assertTrue(answer.status in setOf(409, 422) || dateMoved, "$label: ${answer.status} ${answer.body}")
                    refused.merge("${event.name} ${answer.code}", 1, Int::plus)
                }
                r.invariants(label)
            }
            println("random events with voids: $done; refused: $refused; voided sales: ${voids.voided().size}")
            assertTrue(done.values.sum() >= EVENTS, "$done; refused: $refused")
            val missing = events.map { it.name }.distinct() - done.keys
            assertEquals(emptyList<String>(), missing, "every kind of event happened: $done; $refused")
            val kinds = c.query("SELECT DISTINCT kind FROM customer_refund_movement ORDER BY kind").map { it["kind"] }
            assertEquals(listOf("NOTA", "NOTA_ANULADA", "REEMBOLSO", "REEMBOLSO_ANULADO", "TRASLADO"), kinds, "every movement kind")
        } catch (failure: Throwable) {
            throw AssertionError("seed $SEED_VOIDS: ${failure.message}\nevents:\n${log.joinToString("\n")}", failure)
        }
    }

    private companion object {
        const val SEED = 20_261_224
        const val SEED_VOIDS = 20_261_225
        const val EVENTS = 600
        const val MOST_PENDING = 3
    }
}
