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
 * BR-SAL-050: a few hundred events in any valid order on several credit sales (a fixed seed), with the invariants of
 * [RefundDesk.invariants] checked after each. The clock is noon of 2026-11-26 in Guatemala; documents are dated on any day from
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
                    minOf(vat * 15 / 100, amount - 1).coerceAtLeast(0)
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
            val note = pick(ids("SELECT id FROM sale_note WHERE status = 'AUTORIZADA' ORDER BY number")) ?: return null
            return r.notes.void(note)
        }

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

        fun abono(): ResultActions? {
            val sale = pick(sales().filter { r.figures(it).first > 0 }) ?: return null
            val customer = customerOf(sale)
            val amount = some(r.figures(sale).first)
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
    fun `TC-SAL-038-44 three hundred events in a random order keep every figure`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val r = RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        val agent =
            c.customer().also { c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$it'") }
        val run = Run(r, listOf(c.credit, c.customer()), agent, Random(SEED))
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
                // A rule may refuse an event (a return's void past the total, a certificate used); nothing else may happen.
                assertTrue(answer.status in setOf(409, 422), "event $steps, $name: ${answer.status} ${answer.contentAsString}")
                refused.merge("$name ${answer.contentAsString.substringAfter("\"code\":\"").substringBefore('"')}", 1, Int::plus)
                r.invariants("event $steps, $name refused")
            }
        }
        println("random events: $done; refused: $refused")
        assertTrue(done.values.sum() >= EVENTS, "$done; refused: $refused")
        assertTrue(done.size == events.map { it.first }.distinct().size, "every kind of event happened: $done; $refused")
        val kinds = c.query("SELECT DISTINCT kind FROM customer_refund_movement ORDER BY kind").map { it["kind"] }
        assertTrue(kinds == listOf("NOTA", "NOTA_ANULADA", "TRASLADO"), "every movement kind happened: $kinds")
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
        const val EVENTS = 300
    }
}
