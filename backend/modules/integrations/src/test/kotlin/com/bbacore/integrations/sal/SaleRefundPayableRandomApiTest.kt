package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.random.Random

/**
 * BR-SAL-050, BR-SAL-051: a few hundred events in any valid order on several credit sales (a fixed seed), refunds among them, with the
 * invariants of [RefundDesk.invariants] checked after each and, at every approval, the posted refunds within the confirmed money. The clock is noon of 2026-11-26 in Guatemala; documents are dated on any day from
 * their sale's (or receipt's) to today, so a cheque is returned before the date of a note recorded earlier.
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
            val sale = pick(sales().filter { (r.figures(it).third ?: 0) > 0 }) ?: return null
            val id = r.requested(sale, some(r.figures(sale).third!!), dayFrom(saleDate(sale)))
            return r.notes.authorize(id)
        }

        fun cancelNote(): ResultActions? {
            // Notes of a sale with a live refund are left out until the note's service asks the hold (TC-SAL-041-30): the database
            // refuses them meanwhile.
            val note =
                pick(
                    ids(
                        "SELECT n.id FROM sale_note n WHERE n.status = 'AUTORIZADA' AND NOT EXISTS (SELECT 1 FROM customer_refund f " +
                            "WHERE f.sale_id = n.sale_id AND f.status IN ('PENDIENTE', 'CONTABILIZADO')) ORDER BY n.number",
                    ),
                ) ?: return null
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
                          - s.total AS confirmed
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
            val sale = pick(sales().filter { abonoRoom(it) > 0 }) ?: return null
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

    private companion object {
        const val SEED = 20_261_224
        const val EVENTS = 600
    }
}
