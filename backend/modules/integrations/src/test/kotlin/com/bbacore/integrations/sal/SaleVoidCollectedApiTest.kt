package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.ledger.api.PeriodJob
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * UC-SAL-004 A7, TC-30 to 35 and 38 (BR-SAL-009, BR-SAL-050): a credit sale with money receipts is voided, and what they apply moves
 * to what is owed to its customer. The database's side is TC-37 (`SaleVoidCollectedDatabaseApiTest`).
 */
class SaleVoidCollectedApiTest : SaleTestBase() {
    @Autowired private lateinit var periods: PeriodJob

    @BeforeEach
    fun fixedToday() = at(day(11, 26))

    private fun at(day: LocalDate) = clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    private fun day(
        month: Int,
        n: Int,
    ): LocalDate = LocalDate.of(2026, month, n)

    private fun refunds(c: SalesCompany): RefundDesk = RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    /** A transfer a void posted: what it moved, when it is shown and its entry's two dates. */
    private data class Moved(
        val receipt: String,
        val amount: Long,
        val eventDate: LocalDate,
        val entryDate: LocalDate,
        val documentDate: LocalDate,
    )

    private fun moved(
        c: SalesCompany,
        sale: String,
    ): List<Moved> =
        c
            .query(
                "SELECT m.document_id, m.amount, m.event_date, e.entry_date, e.document_date FROM customer_refund_movement m " +
                    "JOIN journal_entry e ON e.id = m.entry_id WHERE m.sale_id = ?::uuid AND m.kind = 'TRASLADO' " +
                    "ORDER BY e.document_date, e.number",
                sale,
            ).map {
                Moved(
                    it["document_id"].toString(),
                    it["amount"].long(),
                    date(it["event_date"]),
                    date(it["entry_date"]),
                    date(it["document_date"]),
                )
            }

    private fun date(value: Any?): LocalDate = (value as java.sql.Date).toLocalDate()

    private fun owed(
        c: SalesCompany,
        sale: String,
    ): Long =
        c.query("SELECT coalesce(sum(amount), 0) AS n FROM customer_refund_movement WHERE sale_id = ?::uuid", sale).single()["n"].long()

    private fun fel(
        c: SalesCompany,
        sale: String,
    ): Any? = c.query("SELECT fel_status FROM sale WHERE id = ?::uuid", sale).single()["fel_status"]

    private fun voided(
        c: SalesCompany,
        sale: String,
        r: RefundDesk,
    ): ResultActions = asked(c, sale, r).andExpect(status().isOk)

    private fun version(
        c: SalesCompany,
        sale: String,
    ): Long = c.query("SELECT version FROM sale WHERE id = ?::uuid", sale).single()["version"].long()

    private fun asked(
        c: SalesCompany,
        sale: String,
        r: RefundDesk,
    ): ResultActions = c.void(sale, version = version(c, sale), by = r.receipts.finance)

    /** Makes the open outbox row of [sale] due now, so the worker takes it without moving the clock under the requests beside it. */
    private fun due(
        c: SalesCompany,
        sale: String,
    ) = c.owner(
        "UPDATE sale_fel_outbox SET next_attempt_at = '${clock.instant().minus(Duration.ofHours(1))}', claimed_until = NULL " +
            "WHERE sale_id = '$sale' AND done_at IS NULL",
    )

    @Test
    fun `TC-SAL-004-30 a wholly and a partly collected sale are voided and their money is owed`() {
        val c = company()
        val r = refunds(c)
        val whole = r.receipts.sale(100_000, date = day(11, 23))
        val part = r.receipts.sale(100_000, date = day(11, 23))
        val first = r.receipts.recorded(r.receipts.body(listOf(whole to 100_000L), date = day(11, 24)))
        val second = r.receipts.recorded(r.receipts.body(listOf(part to 60_000L), date = day(11, 24)))
        assertEquals(40_000L, c.balance())

        listOf(whole to 100_000, part to 60_000).forEach { (sale, amount) ->
            val answer = voided(c, sale, r)
            assertEquals(listOf("ANULADA", "ANULADO"), listOf(answer.read<String>("$.status"), answer.read<String>("$.felStatus")))
            assertEquals(0, answer.read<Number>("$.balance").toInt())
            assertEquals(amount, answer.read<Number>("$.refundOwed").toInt())
        }
        // The customer's balance loses what was not collected; the payable holds what was.
        assertEquals(0L, c.balance())
        assertEquals(-160_000L, r.ledger(Codes.REFUNDS_PAYABLE))
        assertEquals(listOf(Moved(first, 100_000, day(11, 26), day(11, 24), day(11, 24))), moved(c, whole))
        assertEquals(listOf(Moved(second, 60_000, day(11, 26), day(11, 24), day(11, 24))), moved(c, part))
        // One `AJ` per sale: debit the receivable, credit the payable; the sale's entry is reversed on its own date.
        val entry =
            c
                .query(
                    "SELECT e.id, e.number FROM journal_entry e JOIN customer_refund_movement m ON m.entry_id = e.id " +
                        "WHERE m.sale_id = ?::uuid",
                    part,
                ).single()
        assertTrue((entry["number"] as String).startsWith("AJ-"), entry.toString())
        assertEquals(
            listOf(Triple<Any?, Long, Long>(Codes.RECEIVABLES, 60_000, 0), Triple<Any?, Long, Long>(Codes.REFUNDS_PAYABLE, 0, 60_000)),
            c.entryLines(entry["id"]).map { Triple(it["code"], it["debit"].long(), it["credit"].long()) },
        )
        assertEquals(
            listOf(day(11, 23)),
            c
                .query("SELECT DISTINCT e.entry_date FROM journal_entry e WHERE e.reversal_of IN (SELECT entry_id FROM sale)")
                .map { date(it["entry_date"]) },
        )
        assertEquals(160_000L, auditEvents(c.tenant, "sale.void").sumOf { JsonPath.read<Number>(it.after, "$.owed").toLong() })
        r.books("voided, wholly and partly collected")
    }

    @Test
    fun `TC-SAL-004-31 a transfer per receipt, and a receipt over two sales moves only the voided one's part`() {
        val c = company()
        val r = refunds(c)
        val sale = r.receipts.sale(100_000, date = day(11, 23))
        val other = r.receipts.sale(50_000, date = day(11, 23))
        val early = r.receipts.recorded(r.receipts.body(listOf(sale to 30_000L), date = day(11, 24)))
        val both = r.receipts.recorded(r.receipts.body(listOf(sale to 45_000L, other to 20_000L), date = day(11, 25)))

        voided(c, sale, r)

        assertEquals(
            listOf(Moved(early, 30_000, day(11, 26), day(11, 24), day(11, 24)), Moved(both, 45_000, day(11, 26), day(11, 25), day(11, 25))),
            moved(c, sale),
        )
        assertEquals(emptyList<Moved>(), moved(c, other))
        assertEquals(30_000L, c.balance())
        r.books("two receipts, one of them over two sales")
    }

    @Test
    fun `TC-SAL-004-32 IVA withheld, an abono, a note or no payable account refuse the void before the certifier`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val r = refunds(c)
        val agent = c.customer()
        c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$agent'")
        val withheld = r.sale(100_000, customer = agent)
        r.receipts
            .record(
                """{"customerId":"$agent","receiptDate":"${c.today()}","form":"EFECTIVO","branchId":"${c.b1}","amount":99000,""" +
                    """"applications":[{"saleId":"$withheld","amount":100000,"vatWithheld":{"amount":1000,""" +
                    """"certificateNumber":"CR-1","certificateDate":"${c.today()}"}}]}""",
            ).andExpect(status().isCreated)
        val abonado = r.sale()
        r.abono(abonado, 10_000)
        val noted = r.sale()
        r.paid(noted, 20_000)
        r.noted(noted, 10_000)
        val unnamed = r.sale()
        r.paid(unnamed, 20_000)
        c.role("CUSTOMER_REFUNDS_PAYABLE", null)
        certifier.reset()
        val reversals = c.counter("RV")

        fun refused(
            sale: String,
            httpStatus: Int,
            code: String,
        ) = asked(c, sale, r).expectError(httpStatus, code)

        refused(withheld, 409, "SAL_HAS_COLLECTIONS").also {
            assertEquals("VAT_WITHHELD", it.read<String>("$.params.reason"))
            assertEquals(100_000, it.read<Number>("$.params.total").toInt())
        }
        refused(abonado, 409, "SAL_HAS_COLLECTIONS").also {
            assertEquals("ABONO", it.read<String>("$.params.reason"))
            assertEquals(90_000, it.read<Number>("$.params.balance").toInt())
        }
        refused(noted, 409, "SAL_HAS_NOTES")
        refused(unnamed, 422, "SAL_SYSTEM_ACCOUNT_MISSING").also {
            assertEquals("CUSTOMER_REFUNDS_PAYABLE", it.read<String>("$.params.role"))
        }
        assertEquals(0, certifier.cancelCount)
        listOf(withheld, abonado, noted, unnamed).forEach { sale ->
            assertEquals("CERTIFICADO", fel(c, sale))
            assertTrue(c.outbox(sale).none { it["action"] == "CANCEL" })
            assertEquals(emptyList<Moved>(), moved(c, sale))
        }
        assertEquals(reversals, c.counter("RV"))
    }

    @Test
    fun `TC-SAL-004-33 only what is live when the certifier accepts is moved`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale(100_000)
        val voidedMeanwhile = r.paid(sale, 30_000)
        val kept = r.paid(sale, 20_000)
        val bounced = r.returns.cheque(listOf(sale to 40_000L))
        certifier.refuseCode = "5.3"
        mode(SimulatedMode.REFUSE_CANCEL)
        asked(c, sale, r).expectError(422, "SAL_FEL_CANCEL_REFUSED")
        assertEquals("CERTIFICADO", fel(c, sale))
        assertEquals(emptyList<Moved>(), moved(c, sale))

        mode(SimulatedMode.UNREACHABLE)
        voided(c, sale, r)
        assertEquals("ANULACION_PENDIENTE", fel(c, sale))
        assertEquals(emptyList<Moved>(), moved(c, sale))
        // Nothing holds the receipts while the void waits.
        r.receipts.void(voidedMeanwhile).andExpect(status().isOk)
        r.returns.returned(bounced)

        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("ANULADO", fel(c, sale))
        assertEquals(listOf(kept to 20_000L), moved(c, sale).map { it.receipt to it.amount })
        assertEquals(0L, c.balance())
        r.books("completed by the worker")
    }

    @Test
    fun `TC-SAL-004-34 the role cleared while the void waits leaves it pending until it is named`() {
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        r.paid(sale, 60_000)
        mode(SimulatedMode.UNREACHABLE)
        voided(c, sale, r)
        c.role("CUSTOMER_REFUNDS_PAYABLE", null)
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("ANULACION_PENDIENTE", fel(c, sale))
        assertEquals("RECORD_FAILED", c.outbox(sale).single { it["action"] == "CANCEL" }["last_error"])
        assertEquals(listOf("POSTED"), c.entries(sale).map { it["status"] }.distinct())
        assertEquals(emptyList<Moved>(), moved(c, sale))

        c.role("CUSTOMER_REFUNDS_PAYABLE", Codes.REFUNDS_PAYABLE)
        runWorkerFor(c)
        assertEquals("ANULADO", fel(c, sale))
        assertEquals(60_000L, owed(c, sale))
        r.books("named again")
    }

    @Test
    fun `TC-SAL-004-35 a closed month of the sale refuses, and one of a receipt posts its transfer today`() {
        // The sale's month closed: refused before the certifier.
        val c = company()
        var r = refunds(c)
        val sale = r.sale()
        r.paid(sale, 50_000)
        at(day(12, 2))
        c.closePeriod(2026, 11)
        r = refunds(c)
        certifier.reset()
        asked(c, sale, r).expectError(409, "JRN_PERIOD_CLOSED")
        assertEquals(0, certifier.cancelCount)
        assertEquals("CERTIFICADO", fel(c, sale))

        // Only the receipt's month closed, between the request and the acceptance: the sale's reversal keeps October, the transfer
        // is posted today and keeps the receipt's date as its document's.
        at(day(10, 28))
        val d = company()
        var s = refunds(d)
        val october = s.sale()
        at(day(11, 3))
        s = refunds(d)
        val receipt = s.paid(october, 50_000)
        mode(SimulatedMode.UNREACHABLE)
        voided(d, october, s)
        at(day(12, 3))
        d.closePeriod(2026, 11)
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(d)
        assertEquals(listOf(Moved(receipt, 50_000, day(12, 3), day(12, 3), day(11, 3))), moved(d, october))
        refunds(d).books("the receipt's month closed")
    }

    @Test
    fun `TC-SAL-004-35 a forced close while the void waits posts the reversal and the transfer today`() {
        at(day(10, 20))
        val c = company()
        val r = refunds(c)
        val sale = r.sale()
        val receipt = r.paid(sale, 100_000)
        mode(SimulatedMode.UNREACHABLE)
        voided(c, sale, r)
        at(day(12, 1))
        assertTrue(java.time.YearMonth.of(2026, 10) in periods.runFor(c.tenant).closed)
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("ANULADO", fel(c, sale))
        assertEquals(listOf(Moved(receipt, 100_000, day(12, 1), day(12, 1), day(12, 1))), moved(c, sale))
        refunds(c).books("the sale's month closed by force")
    }

    @Test
    fun `TC-SAL-004-38 a receipt, a cheque's return, a second worker and a refund at once with the void`() {
        val c = company()
        val r = refunds(c)
        val docs = RefundDocDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        val d = r.receipts
        listOf(d.treasurer, d.finance, r.returns.treasurer, docs.preparer).forEach { it.hashCode() } // signed in before the races
        repeat(3) {
            // A receipt and the void's request: the void passes; the receipt only when it came first.
            val sale = r.sale()
            val version = c.version(sale)
            val (receipt, asked) =
                d.concurrently(
                    { d.record(d.body(listOf(sale to 40_000L))) },
                    { c.void(sale, version = version, by = d.finance) },
                )
            assertEquals(200, asked.httpStatus(), asked.body())
            assertEquals(if (receipt.httpStatus() == 201) 40_000L else 0L, owed(c, sale), receipt.body())

            // A cheque's return and the acceptance: the money moves only when the return came second, and then settles back.
            val cheque = r.sale()
            val number = r.returns.cheque(listOf(cheque to 100_000L))
            mode(SimulatedMode.UNREACHABLE)
            voided(c, cheque, r)
            mode(SimulatedMode.SUCCEED)
            val returnVersion = r.returns.version(number)
            due(c, cheque)
            val returned = atOnce({ worker.runFor(c.tenant) }, { r.returns.returnOf(number, version = returnVersion).httpStatus() })
            assertEquals(200, returned[1])
            assertEquals("ANULADO", fel(c, cheque))
            assertEquals(0L, owed(c, cheque))

            // Two workers: one transfer.
            val twice = r.sale()
            r.paid(twice, 70_000)
            mode(SimulatedMode.UNREACHABLE)
            voided(c, twice, r)
            mode(SimulatedMode.SUCCEED)
            due(c, twice)
            atOnce({ worker.runFor(c.tenant) }, { worker.runFor(c.tenant) })
            assertEquals("ANULADO", fel(c, twice))
            assertEquals(1, moved(c, twice).size)

            // A refund and the void: nothing is owed before the acceptance, so the refund passes only after it.
            val refunded = r.sale()
            r.paid(refunded, 80_000)
            mode(SimulatedMode.UNREACHABLE)
            voided(c, refunded, r)
            mode(SimulatedMode.SUCCEED)
            due(c, refunded)
            val answer = atOnce({ worker.runFor(c.tenant) }, { docs.prepare(docs.body(refunded, 80_000)).httpStatus() })
            assertTrue(answer[1] == 201 || answer[1] in 409..422, "refund answered ${answer[1]}")
            assertEquals(80_000L, owed(c, refunded))
            r.books("round $it")
        }
    }

    /** Runs [actions] at once and answers their results, in order. */
    private fun atOnce(vararg actions: () -> Int): List<Int> {
        val pool = Executors.newFixedThreadPool(actions.size)
        try {
            return pool.invokeAll(actions.map { action -> Callable { action() } }, 60, TimeUnit.SECONDS).map { it.get() }
        } finally {
            pool.shutdownNow()
        }
    }
}
