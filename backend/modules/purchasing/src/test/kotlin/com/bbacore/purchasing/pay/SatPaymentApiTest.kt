package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Slice 14a stage 3: the payment of a month's ISR withholdings to SAT, prepared, approved or rejected by another person, voided,
 * with BancaSAT's reference completed later (BR-PAY-027, BR-PAY-028, BR-PAY-029; UC-PAY-018..024), and the supplier payment's void
 * refused while its withholding is in one (UC-PAY-010 E11).
 */
class SatPaymentApiTest : AbstractApiTest() {
    private val sat = "/api/v1/sat-payments"
    private val withholdings = "/api/v1/isr-withholdings"
    private val updateReference = "payment_reference.update"

    private fun desk(): PaymentDesk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return PaymentDesk(PayCompany(clock, signer), signer)
    }

    private fun PaymentDesk.isrSupplier(): UUID = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = true)

    /** A posted supplier payment of one invoice of [cents] (1 120 000 withholds 50 000), dated [date]; its id. */
    private fun PaymentDesk.withheld(
        supplier: UUID,
        date: LocalDate = c.today(),
        cents: Long = 1_120_000,
    ): String {
        val body = c.body(listOf(c.expense(cents)), supplier = supplier, date = date)
        val invoice = if (date < c.today()) c.recordedOn(date, body) else c.recorded(body)
        val payment =
            """{"supplierId":"$supplier","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                """"paymentDate":"$date","lines":[{"invoiceId":"$invoice","amount":$cents}]}"""
        return posted(payment)
    }

    private fun month(date: LocalDate) = date.toString().take(MONTH_TEXT)

    private fun PaymentDesk.satBody(
        month: String,
        total: Long,
        count: Int,
        bank: UUID = c.otherBank,
        date: LocalDate = c.today(),
        method: String = "BANCASAT",
        extra: String = "",
    ) = """{"month":"$month","bankAccountId":"$bank","paymentDate":"$date","total":$total,"count":$count,"method":"$method"$extra}"""

    private fun PaymentDesk.satPrepare(
        body: String,
        by: TestClient = treasurer,
        key: Map<String, String> = key(),
    ): ResultActions = by.post(sat, body, key)

    /** A prepared payment to SAT of the current month's pending withholdings (default 50 000, one), by the treasurer; its id. */
    private fun PaymentDesk.satPrepared(
        total: Long = 50_000,
        count: Int = 1,
        month: LocalDate = c.today(),
        date: LocalDate = c.today(),
        extra: String = "",
        by: TestClient = treasurer,
    ): String =
        satPrepare(satBody(month(month), total, count, date = date, extra = extra), by = by).andExpect(status().isCreated).read("$.id")

    private fun PaymentDesk.satVersion(id: String): Long = reader.get("$sat/$id").read<Number>("$.version").toLong()

    private fun PaymentDesk.satStatus(id: String): String = reader.get("$sat/$id").read("$.status")

    private fun PaymentDesk.satApprove(
        id: String,
        by: TestClient = manager,
        version: Long = satVersion(id),
    ): ResultActions = by.post("$sat/$id/approve", null, ifMatch(version))

    private fun PaymentDesk.satReject(
        id: String,
        reason: String = "Revisar los montos",
        by: TestClient = manager,
        version: Long = satVersion(id),
    ): ResultActions = by.post("$sat/$id/reject", """{"reason":"$reason"}""", ifMatch(version))

    private fun PaymentDesk.satVoid(
        id: String,
        reason: String = "Pagado desde la cuenta equivocada",
        by: TestClient = manager,
        version: Long = satVersion(id),
    ): ResultActions = by.post("$sat/$id/void", """{"reason":"$reason"}""", ifMatch(version))

    private fun PaymentDesk.satReference(
        id: String,
        reference: String,
        by: TestClient,
        version: Long = satVersion(id),
    ): ResultActions = by.patch("$sat/$id/bank-reference", """{"reference":"$reference"}""", "\"$version\"")

    private fun PaymentDesk.completer(): TestClient = person(PAY_READ, updateReference)

    private fun PaymentDesk.satRow(id: String): Map<String, Any?> = c.query("SELECT * FROM sat_payment WHERE id = ?::uuid", id).single()

    private fun PaymentDesk.satEntry(id: String): Map<String, Any?> =
        c.query("SELECT * FROM journal_entry WHERE document_type = 'SAT_PAYMENT' AND document_id = ?::uuid", id).single()

    /** The withholdings of the company: state and the payment to SAT each names, oldest first. */
    private fun PaymentDesk.states(): List<Pair<String, Any?>> =
        c
            .query("SELECT status, sat_payment_id FROM isr_withholding WHERE tenant_id = ? ORDER BY created_at, id", c.tenant)
            .map { it["status"] as String to it["sat_payment_id"] }

    private fun PaymentDesk.number(id: String): String = reader.get("$sat/$id").read("$.number")

    private fun count(
        d: PaymentDesk,
        sql: String,
    ): Long =
        d.c
            .query(sql, d.c.tenant)
            .single()["n"]
            .long()!!

    private fun events(
        d: PaymentDesk,
        action: String,
    ): Long = count(d, "SELECT count(*) AS n FROM audit_event WHERE tenant_id = ? AND action = '$action'")

    // ---- UC-PAY-018 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-018-02 the list, newest date then number first, with the shape of a payment`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val old = d.c.today().minusDays(95)
        d.withheld(supplier, old)
        d.withheld(supplier)
        val first = d.satPrepared(month = old, date = old)
        val second = d.satPrepared()
        d.withheld(supplier)
        val third = d.satPrepared()
        val list = d.reader.get(sat).andExpect(status().isOk)
        assertEquals(listOf(third, second, first), list.read<List<String>>("$.items[*].id"), "the date, then the number, newest first")
        assertNull(runCatching { list.read<Any>("$.page.total") }.getOrNull(), "no total in page")
        val row = list.read<Map<String, Any?>>("$.items[0]")
        assertTrue((row["number"] as String).startsWith("PSA-"))
        assertEquals("ISR_RETENCIONES", row["kind"])
        assertEquals("PENDIENTE_APROBACION", row["status"])
        assertEquals("BANCASAT", row["method"])
        assertEquals("GTQ", row["currency"])
        assertEquals(50_000L, row["total"].long())
        assertEquals(1, row["lineCount"])
        assertEquals(
            d.c
                .today()
                .withDayOfMonth(1)
                .toString(),
            row["periodMonth"],
        )
        assertEquals(d.c.otherBank.toString(), (row["bankAccount"] as Map<*, *>)["id"])
        assertEquals(Codes.OTHER_BANK, (row["bankLedgerAccount"] as Map<*, *>)["code"])
        assertNull(row["entry"], "none while pending")
        assertNull(row["reference"])
        assertNull(row["lines"], "the lines only in the answers about one payment")
        assertNotNull(row["round"])
        assertNotNull(row["preparedBy"])
    }

    @Test
    fun `TC-PAY-018-03 sort, filters and invalid parameters`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val old = d.c.today().minusDays(95)
        d.withheld(supplier, old)
        d.withheld(supplier)
        val posted = d.satPrepared(month = old, date = old).also { d.satApprove(it).andExpect(status().isOk) }
        val rejected = d.satPrepared().also { d.satReject(it).andExpect(status().isOk) }
        val voided = d.satPrepared().also { d.satApprove(it).andExpect(status().isOk) }.also { d.satVoid(it).andExpect(status().isOk) }
        val pending = d.satPrepared()

        fun ids(vararg query: Pair<String, String>) =
            d.reader
                .get(sat, *query)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(4, ids().size)
        assertEquals(listOf(rejected), ids("status" to "RECHAZADO"))
        assertEquals(setOf(posted, pending), ids("status" to "CONTABILIZADO", "status" to "PENDIENTE_APROBACION").toSet())
        assertEquals(listOf(posted), ids("month" to month(old)))
        assertEquals(4, ids("kind" to "ISR_RETENCIONES").size)
        assertEquals(4, ids("bankAccountId" to d.c.otherBank.toString()).size)
        assertEquals(0, ids("bankAccountId" to d.c.bank.toString()).size)
        assertEquals(listOf(pending), ids("q" to d.number(pending).lowercase()))
        assertEquals(listOf(posted), ids("to" to old.toString()))
        assertEquals(3, ids("from" to d.c.today().toString()).size)
        assertEquals(
            0,
            ids(
                "from" to
                    d.c
                        .today()
                        .plusDays(1)
                        .toString(),
            ).size,
        )
        val byTotal =
            d.reader
                .get(sat, "sort" to "total")
                .read<List<Any>>("$.items[*].total")
                .map { it.long()!! }
        assertEquals(byTotal.sorted(), byTotal)
        val byNumber = d.reader.get(sat, "sort" to "-number").read<List<String>>("$.items[*].number")
        assertEquals(byNumber.sortedDescending(), byNumber)
        d.reader.get(sat, "sort" to "supplier").refused(400, "SORT_FIELD_INVALID")
        listOf(
            "status" to "X",
            "kind" to "X",
            "month" to "2026-13",
            "month" to "2026-1",
            "bankAccountId" to "x",
            "from" to "2026-02-30",
            "foo" to "1",
        ).forEach {
            val refused = d.reader.get(sat, it).refused(400, "QUERY_PARAM_INVALID")
            assertEquals(it.first, refused.read<String>("$.params.param"))
        }
        d.reader.get(sat, "size" to "201").refused(400, "PAGE_SIZE_INVALID")
        assertNotNull(voided)
    }

    @Test
    fun `TC-PAY-018-04 another company's payments and a user without payment read`() {
        val a = desk()
        val b = desk()
        a.withheld(a.isrSupplier())
        b.withheld(b.isrSupplier())
        a.satPrepared()
        val own = b.satPrepared()
        assertEquals(listOf(own), b.reader.get(sat).read<List<String>>("$.items[*].id"))
        assertEquals(
            1,
            a.reader
                .get(sat)
                .read<List<Any>>("$.items")
                .size,
        )
        a.person(INV_READ).get(sat).andExpect(status().isForbidden)
    }

    // ---- UC-PAY-019 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-019-02 the body of a pending, a posted and a voided payment`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val supplierPayment = d.withheld(supplier)
        val pending = d.satPrepared()
        val one = d.reader.get("$sat/$pending").andExpect(status().isOk)
        assertEquals("PENDIENTE_APROBACION", one.read<String>("$.status"))
        one.andExpect(header().string("ETag", "\"${one.read<Number>("$.version")}\""))
        assertEquals(1, one.read<List<Any>>("$.lines").size)
        assertEquals(1, one.read<Int>("$.lines[0].lineNo"))
        assertEquals(50_000L, one.read<Any>("$.lines[0].amount").long())
        assertEquals(1_000_000L, one.read<Any>("$.lines[0].withholding.base").long())
        assertEquals(supplier.toString(), one.read<String>("$.lines[0].withholding.supplier.id"))
        assertEquals(d.paymentRow(supplierPayment)["number"], one.read<String>("$.lines[0].withholding.paymentNumber"))
        // The id of that payment, so the page links it (final pass, the PAG link).
        assertEquals(supplierPayment.toString(), one.read<String>("$.lines[0].withholding.paymentId"))
        assertEquals("OPEN", one.read<String>("$.round.status"))
        assertEquals(1, one.read<Int>("$.round.stepCount"))
        assertNull(one.read<Any?>("$.entry"))
        assertNull(one.read<Any?>("$.reversal"))

        d.satApprove(pending).andExpect(status().isOk)
        val posted = d.reader.get("$sat/$pending").andExpect(status().isOk)
        assertEquals("CONTABILIZADO", posted.read<String>("$.status"))
        assertEquals("APPROVED", posted.read<String>("$.round.status"))
        assertEquals("POSTED", posted.read<String>("$.entry.status"))
        assertTrue(posted.read<String>("$.entry.number").startsWith("EG-"))
        assertNull(posted.read<Any?>("$.reversal"))
        assertNotNull(posted.read<Any?>("$.decidedAt"))

        d.satVoid(pending, reason = "Se pagó desde otra cuenta").andExpect(status().isOk)
        val voided = d.reader.get("$sat/$pending").andExpect(status().isOk)
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertEquals("VOIDED", voided.read<String>("$.entry.status"))
        assertNotNull(voided.read<Any?>("$.reversal.number"))
        assertEquals("Se pagó desde otra cuenta", voided.read<String>("$.voidReason"))
        assertNotNull(voided.read<Any?>("$.voidedBy"))
    }

    @Test
    fun `TC-PAY-019-03 not found and permission`() {
        val a = desk()
        val b = desk()
        a.withheld(a.isrSupplier())
        val own = a.satPrepared()
        b.reader.get("$sat/$own").andExpect(status().isNotFound)
        b.reader.get("$sat/${UUID.randomUUID()}").andExpect(status().isNotFound)
        b.reader.get("$sat/not-an-id").andExpect(status().isNotFound)
        a.person(INV_READ).get("$sat/$own").andExpect(status().isForbidden)
    }

    // ---- UC-PAY-020 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-020-02 prepared, the month's withholdings in the payment and November's untouched`() {
        val d = desk()
        val c = d.c
        val supplier = d.isrSupplier()
        d.withheld(supplier, c.today().minusDays(95))
        d.withheld(supplier)
        d.withheld(supplier, cents = 2_240_000)
        val before = c.counter("PSA")
        val created = d.satPrepare(d.satBody(month(c.today()), 150_000, 2)).andExpect(status().isCreated)
        assertEquals("PENDIENTE_APROBACION", created.read<String>("$.status"))
        assertEquals("PSA-${c.today().year}-000001", created.read<String>("$.number"))
        assertEquals(1L, c.counter("PSA", c.today().year)!! - (before ?: 0L))
        assertEquals(150_000L, created.read<Any>("$.total").long())
        assertEquals(2, created.read<Int>("$.lineCount"))
        assertEquals(listOf(50_000L, 100_000L), created.read<List<Any>>("$.lines[*].amount").map { it.long() })
        val id = created.read<String>("$.id")
        val states = d.states()
        assertEquals(listOf("PENDIENTE_SAT", "EN_PAGO_SAT", "EN_PAGO_SAT"), states.map { it.first }, "the old month untouched")
        assertEquals(listOf(null, UUID.fromString(id), UUID.fromString(id)), states.map { it.second })
        val round = created.read<Map<String, Any?>>("$.round")
        assertEquals("OPEN", round["status"])
        assertEquals(1, round["stepCount"])
        assertEquals(
            1L,
            count(
                d,
                "SELECT count(*) AS n FROM approval_step WHERE tenant_id = ? AND kind = 'SUBMIT' AND round_id = (" +
                    "SELECT current_round_id FROM sat_payment WHERE id = '$id')",
            ),
        )
        assertEquals(1L, events(d, "sat_payment.prepare"))
        assertNull(created.read<Any?>("$.entry"))
        assertFalse(d.hasMovements(c.otherBank), "the bank account is marked by the posting")
        // The withholdings' list shows the payment each is in (UC-PAY-016).
        val listed = d.reader.get(withholdings, "status" to "EN_PAGO_SAT").read<List<Map<String, Any?>>>("$.items")
        assertEquals(2, listed.size)
        listed.forEach {
            val ref = it["satPayment"] as Map<*, *>
            assertEquals(id, ref["id"])
            assertEquals(created.read<String>("$.number"), ref["number"])
            assertEquals("PENDIENTE_APROBACION", ref["status"])
        }
        // A reference given at preparation is the preparer's (BR-PAY-029).
        d.withheld(supplier)
        val withReference =
            d
                .satPrepare(d.satBody(month(c.today()), 50_000, 1, extra = ""","reference":"BS-1001","notes":"Pago de diciembre""""))
                .andExpect(status().isCreated)
        assertEquals("BS-1001", withReference.read<String>("$.reference"))
        assertNotNull(withReference.read<Any?>("$.referenceSetAt"))
        assertEquals(c.idOf(d.treasurer).toString(), withReference.read<String>("$.referenceSetBy.id"))
        assertEquals("Pago de diciembre", withReference.read<String>("$.notes"))
    }

    @Test
    fun `TC-PAY-020-03 the total changed and nothing pending`() {
        val d = desk()
        val c = d.c
        val supplier = d.isrSupplier()
        d.withheld(supplier)
        val shown = d.satBody(month(c.today()), 50_000, 1)
        d.withheld(supplier, cents = 2_240_000) // posted after the page loaded
        val counter = c.counter("PSA")
        val changed = d.satPrepare(shown).refused(409, "PAY_SAT_TOTAL_CHANGED")
        assertEquals(150_000L, changed.read<Any>("$.params.total").long())
        assertEquals(2L, changed.read<Any>("$.params.count").long())
        d.satPrepare(d.satBody(month(c.today()), 150_000, 1)).refused(409, "PAY_SAT_TOTAL_CHANGED")
        val empty = d.satPrepare(d.satBody("2026-02", 1, 1)).refused(422, "PAY_SAT_NOTHING_PENDING")
        assertEquals("2026-02", empty.read<String>("$.params.month"))
        assertEquals(counter, c.counter("PSA"), "no number taken")
        assertEquals(listOf("PENDIENTE_SAT", "PENDIENTE_SAT"), d.states().map { it.first })
        d.satPrepare(d.satBody(month(c.today()), 150_000, 2)).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-020-04 refusals`() {
        val d = desk()
        val c = d.c
        val supplier = d.isrSupplier()
        d.withheld(supplier)
        val month = month(c.today())

        fun nothingChanged() {
            assertEquals(0L, count(d, "SELECT count(*) AS n FROM sat_payment WHERE tenant_id = ?"))
            assertEquals(listOf("PENDIENTE_SAT"), d.states().map { it.first })
        }

        fun invalid(
            body: String,
            field: String,
        ) {
            val refused = d.satPrepare(body).refused(400, "VALIDATION_FAILED")
            assertTrue(refused.fieldErrors().any { it.first == field }, "$field in ${refused.fieldErrors()}")
            nothingChanged()
        }
        invalid(d.satBody(month, 50_000, 1, method = "TRANSFERENCIA"), "method")
        invalid(d.satBody(month, 50_000, 1, method = "CHEQUE"), "method")
        invalid(d.satBody(month, 50_000, 1, date = c.today().plusDays(1)), "paymentDate")
        invalid(d.satBody(month, 50_000, 1, date = LocalDate.of(2025, 12, 31)), "paymentDate")
        invalid(d.satBody(month, 50_000, 1, date = c.today().minusDays(1)), "paymentDate")
        invalid(d.satBody(month, 50_000, 1, extra = ""","reference":"${"R".repeat(41)}""""), "reference")
        invalid(d.satBody(month, 50_000, 1, extra = ""","reference":"A_B""""), "reference")
        invalid(d.satBody(month, 50_000, 1, extra = ""","notes":"${"N".repeat(501)}""""), "notes")
        invalid(d.satBody(month, 50_000, 1, bank = c.closedBank), "bankAccountId")
        invalid(d.satBody(month, 50_000, 1, bank = UUID.randomUUID()), "bankAccountId")
        invalid(d.satBody("2026-13", 50_000, 1), "month")
        invalid(d.satBody(month, 0, 1), "total")
        invalid(d.satBody(month, 50_000, 0), "count")
        invalid("""{"month":"$month"}""", "bankAccountId")
        d.satPrepare(d.satBody(month, 50_000, 1), key = emptyMap()).refused(400, "VALIDATION_FAILED")
        d.satPrepare(d.satBody(month, 50_000, 1), by = d.manager).andExpect(status().isForbidden)
        d.satPrepare(d.satBody(month, 50_000, 1), by = d.reader).andExpect(status().isForbidden)
        nothingChanged()
        // The same key replays the answer; the same key with another body is refused.
        val k = key()
        val first = d.satPrepare(d.satBody(month, 50_000, 1), key = k).andExpect(status().isCreated)
        val replay = d.satPrepare(d.satBody(month, 50_000, 1), key = k).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), replay.read<String>("$.id"))
        d.satPrepare(d.satBody(month, 50_000, 1, extra = ""","notes":"otra""""), key = k).refused(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1L, count(d, "SELECT count(*) AS n FROM sat_payment WHERE tenant_id = ?"))
        // A BancaSAT reference once among the payments not rejected (BR-PAY-027).
        d.withheld(supplier)
        d.satPrepare(d.satBody(month, 50_000, 1, extra = ""","reference":"BS-7""""), key = key()).andExpect(status().isCreated)
        d.withheld(supplier)
        d
            .satPrepare(d.satBody(month, 50_000, 1, extra = ""","reference":"bs-7""""))
            .refused(409, "PAY_SAT_REFERENCE_DUPLICATE")
            .also { assertNotNull(it.read<String>("$.params.payment")) }
    }

    @Test
    fun `TC-PAY-020-05 two preparations at once and a supplier payment's void at the same time`() {
        val d = desk()
        val c = d.c
        val supplier = d.isrSupplier()
        d.withheld(supplier)
        val body = d.satBody(month(c.today()), 50_000, 1)
        val results =
            inParallel(
                listOf({
                    d
                        .satPrepare(body)
                        .andReturn()
                        .response.status
                }, {
                    d
                        .satPrepare(body, by = d.person(PAY_READ, PAY_PREPARE))
                        .andReturn()
                        .response.status
                }),
            )
        assertEquals(201, results.min())
        assertTrue(results.max() in setOf(409, 422), results.toString())
        assertEquals(1L, count(d, "SELECT count(*) AS n FROM sat_payment WHERE tenant_id = ?"))
        assertEquals(1L, count(d, "SELECT count(*) AS n FROM isr_withholding WHERE tenant_id = ? AND sat_payment_id IS NOT NULL"))

        // A supplier payment's void against a preparation of the same withholding: one wins, with no deadlock.
        val other = desk()
        val s2 = other.isrSupplier()
        val payment = other.withheld(s2)
        val prepare = other.satBody(month(other.c.today()), 50_000, 1)
        val answers =
            inParallel(
                listOf(
                    {
                        other
                            .void(payment)
                            .andReturn()
                            .response.status
                    },
                    {
                        other
                            .satPrepare(prepare)
                            .andReturn()
                            .response.status
                    },
                ),
            )
        assertTrue(answers == listOf(200, 422) || answers == listOf(200, 409) || answers == listOf(409, 201), answers.toString())
        val voidedFirst = answers[0] == 200
        assertEquals(if (voidedFirst) listOf("ANULADA") else listOf("EN_PAGO_SAT"), other.states().map { it.first })
    }

    private fun inParallel(actions: List<() -> Int>): List<Int> {
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(actions.size)
        val futures =
            actions
                .map { action ->
                    pool.submit<Int> {
                        start.await()
                        action()
                    }
                }.also { start.countDown() }
        val results = futures.map { it.get(60, TimeUnit.SECONDS) }
        pool.shutdown()
        return results
    }

    // ---- UC-PAY-021 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-021-02 approved and posted, one debit on the ISR account and one credit on the bank`() {
        val d = desk()
        val c = d.c
        val supplier = d.isrSupplier()
        d.withheld(supplier)
        d.withheld(supplier, cents = 2_240_000)
        val id = d.satPrepared(total = 150_000, count = 2)
        val eg = c.counter("EG")
        val approved = d.satApprove(id).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", approved.read<String>("$.status"))
        assertEquals("APPROVED", approved.read<String>("$.round.status"))
        assertNotNull(approved.read<Any?>("$.decidedBy"))
        val entry = d.satEntry(id)
        assertEquals("EG", entry["type"])
        assertEquals("POSTED", entry["status"])
        assertEquals(c.today().toString(), entry["entry_date"].toString())
        assertEquals(150_000L, entry["total"].long())
        assertEquals(d.satRow(id)["number"], entry["reference"])
        assertEquals((eg ?: 0) + 1, c.counter("EG"))
        val lines = c.entryLines(entry["id"])
        assertEquals(2, lines.size, "one debit per account the withholdings credited, the bank last")
        assertEquals(Codes.ISR_WITHHELD, lines[0]["code"])
        assertEquals(150_000L, lines[0]["debit"].long())
        assertEquals(Codes.OTHER_BANK, lines[1]["code"])
        assertEquals(150_000L, lines[1]["credit"].long())
        lines.forEach {
            assertEquals(
                listOf(null, null, null, null),
                listOf(it["branch_id"], it["cost_center_id"], it["business_line_id"], it["project_id"]),
            )
        }
        assertEquals(listOf("PAGADA_SAT", "PAGADA_SAT"), d.states().map { it.first })
        assertTrue(d.hasMovements(c.otherBank))
        assertEquals(1L, events(d, "sat_payment.approve"))
        val listed = d.reader.get(withholdings, "status" to "PAGADA_SAT").read<List<Map<String, Any?>>>("$.items")
        assertEquals(2, listed.size)
        listed.forEach {
            val ref = it["satPayment"] as Map<*, *>
            assertEquals(id, ref["id"])
            assertEquals("CONTABILIZADO", ref["status"])
        }
        assertEquals(
            0L,
            d.reader
                .get(withholdings)
                .read<Any>("$.summary.pendingTotal")
                .long(),
        )
    }

    @Test
    fun `TC-PAY-021-03 the preparer cannot approve`() {
        val d = desk()
        d.withheld(d.isrSupplier())
        val preparer = d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE)
        val id = d.satPrepared(by = preparer)
        val refused = d.satApprove(id, by = preparer).refused(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("SUBMITTER", refused.read<String>("$.params.role"))
        assertEquals("PENDIENTE_APROBACION", d.satStatus(id))
        assertEquals(listOf("EN_PAGO_SAT"), d.states().map { it.first })
        assertNull(d.c.query("SELECT entry_id FROM sat_payment WHERE id = ?::uuid", id).single()["entry_id"])
        d.satApprove(id).andExpect(status().isOk)
    }

    /** BR-APR-008: the list and the page mark the payment the session prepared, and the server still refuses it (UC-PAY-018). */
    @Test
    fun `TC-PAY-018-06 barred marks the payments the session prepared and still refuses them`() {
        val d = desk()
        d.withheld(d.isrSupplier())
        val preparer = d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE)
        val id = d.satPrepared(by = preparer)
        val role = { by: TestClient -> by.get(sat).read<List<String?>>("$.items[?(@.id == '$id')].barred.role").singleOrNull() }

        assertEquals("SUBMITTER", role(preparer))
        assertNull(role(d.manager), "another approver may decide it")
        assertNull(role(d.reader), "no permission to approve: the permission's reason, not this field's")
        assertEquals("SUBMITTER", preparer.get("$sat/$id").read<String>("$.barred.role"))
        d.satApprove(id, by = preparer).refused(422, "APR_SEGREGATION_OF_DUTIES")
        d.satReject(id, by = preparer).refused(422, "APR_SEGREGATION_OF_DUTIES")
        d.satApprove(id).andExpect(status().isOk)
        assertNull(role(preparer), "an approved payment waits for nothing")
    }

    @Test
    fun `TC-PAY-021-04 wrong status, stale and missing version, another company, no permission`() {
        val d = desk()
        val other = desk()
        d.withheld(d.isrSupplier())
        val posted = d.satPrepared().also { d.satApprove(it).andExpect(status().isOk) }
        d.withheld(d.isrSupplier())
        val rejected = d.satPrepared().also { d.satReject(it).andExpect(status().isOk) }
        listOf(posted to "CONTABILIZADO", rejected to "RECHAZADO").forEach { (id, state) ->
            d.satApprove(id).refused(409, "PAY_SAT_PAYMENT_STATUS_INVALID").also { assertEquals(state, it.read<String>("$.params.status")) }
        }
        d.withheld(d.isrSupplier())
        val pending = d.satPrepared(total = 100_000, count = 2)
        d.satApprove(pending, version = 0).andExpect(status().`is`(412))
        d.manager.post("$sat/$pending/approve").andExpect(status().`is`(428))
        other.satApprove(pending, by = other.manager, version = 1).andExpect(status().isNotFound)
        d.satApprove(pending, by = d.treasurer).andExpect(status().isForbidden)
        assertEquals("PENDIENTE_APROBACION", d.satStatus(pending))
    }

    @Test
    fun `TC-PAY-021-05 a closed month`() {
        val d = desk()
        val c = d.c
        val supplier = d.isrSupplier()
        val old = c.today().minusDays(95)
        d.withheld(supplier, old)
        d.withheld(supplier)
        val current = d.satPrepared()
        val ofOld = d.satPrepared(month = old, date = old)
        val today = c.today()
        c.closePeriod(today.year, today.monthValue)
        val eg = c.counter("EG")
        d.satApprove(current).refused(409, "JRN_PERIOD_CLOSED")
        assertEquals(eg, c.counter("EG"), "no number taken")
        assertEquals("PENDIENTE_APROBACION", d.satStatus(current))
        assertEquals(listOf("EN_PAGO_SAT", "EN_PAGO_SAT"), d.states().map { it.first })
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
                "WHERE year = ${today.year} AND month = ${today.monthValue}",
        )
        // Since slice 13b (BR-JRN-018) a payment of a closed month posts today, the payment's own date kept.
        c.closePeriod(old.year, old.monthValue)
        d.satApprove(ofOld).andExpect(status().isOk)
        assertEquals(today.toString(), d.satEntry(ofOld)["entry_date"].toString())
        assertEquals(old.toString(), d.satEntry(ofOld)["document_date"].toString())
        d.satApprove(current).andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-021-06 the bank account inactive or changed`() {
        val d = desk()
        val c = d.c
        d.withheld(d.isrSupplier())
        val own = c.bankAccount("111020115", "BANRURAL", true)
        val body = d.satBody(month(c.today()), 50_000, 1, bank = own)
        val id = d.satPrepare(body).andExpect(status().isCreated).read<String>("$.id")
        c.owner("UPDATE bank_account SET active = false, version = version + 1 WHERE id = '$own'")
        d.satApprove(id).refused(422, "PAY_BANK_ACCOUNT_INACTIVE")
        c.owner("UPDATE bank_account SET active = true, version = version + 1 WHERE id = '$own'")
        c.owner("UPDATE bank_account SET ledger_account_id = '${c.account("111020105")}', version = version + 1 WHERE id = '$own'")
        d.satApprove(id).refused(409, "PAY_BANK_ACCOUNT_CHANGED")
        assertEquals("PENDIENTE_APROBACION", d.satStatus(id))
        assertFalse(d.hasMovements(own))
        c.owner("UPDATE bank_account SET ledger_account_id = '${c.account("111020115")}', version = version + 1 WHERE id = '$own'")
        d.satApprove(id).andExpect(status().isOk)
        assertTrue(d.hasMovements(own), "BR-TRE-008: a posted payment marks the account")
    }

    @Test
    fun `TC-PAY-021-07 the role names no account`() {
        val d = desk()
        d.withheld(d.isrSupplier())
        val id = d.satPrepared()
        d.c.role("ISR_WITHHELD", null)
        val refused = d.satApprove(id).refused(422, "PAY_SYSTEM_ACCOUNT_MISSING")
        assertEquals("ISR_WITHHELD", refused.read<String>("$.params.role"))
        assertEquals("PENDIENTE_APROBACION", d.satStatus(id))
        d.c.role("ISR_WITHHELD", Codes.ISR_WITHHELD)
        d.satApprove(id).andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-021-08 an approval and a rejection at once`() {
        val d = desk()
        d.withheld(d.isrSupplier())
        val id = d.satPrepared()
        val approver = d.person(PAY_READ, PAY_APPROVE)
        val answers =
            inParallel(
                listOf(
                    {
                        d
                            .satApprove(id, version = 1)
                            .andReturn()
                            .response.status
                    },
                    {
                        d
                            .satReject(id, by = approver, version = 1)
                            .andReturn()
                            .response.status
                    },
                ),
            )
        assertEquals(200, answers.min())
        assertTrue(answers.max() in setOf(409, 412), answers.toString())
        val state = d.satStatus(id)
        assertTrue(state == "CONTABILIZADO" || state == "RECHAZADO")
        assertEquals(if (state == "CONTABILIZADO") listOf("PAGADA_SAT") else listOf("PENDIENTE_SAT"), d.states().map { it.first })
        assertEquals(
            if (state ==
                "CONTABILIZADO"
            ) {
                1L
            } else {
                0L
            },
            count(d, "SELECT count(*) AS n FROM journal_entry WHERE tenant_id = ? AND document_type = 'SAT_PAYMENT'"),
        )
    }

    @Test
    fun `TC-PAY-021-09 the database keeps the order`() {
        val d = desk()
        val c = d.c
        d.withheld(d.isrSupplier())
        val pending = d.satPrepared()
        val round = c.query("SELECT current_round_id FROM sat_payment WHERE id = ?::uuid", pending).single()["current_round_id"]
        val t = c.tenant
        assertTrue(
            c
                .ownerError(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                        "VALUES (gen_random_uuid(), '$t', 'SAT_PAYMENT', gen_random_uuid(), 1, now(), 2)",
                ).orEmpty()
                .contains("approval_round_step_count_ck"),
            "one step only",
        )
        assertTrue(
            c
                .ownerError(
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$t', '$round', 'VALIDATE', " +
                        "gen_random_uuid(), now())",
                ).orEmpty()
                .contains("has no validation"),
            "no validation step",
        )
        assertNotNull(
            c.ownerError(
                "UPDATE sat_payment SET status = 'CONTABILIZADO', entry_id = gen_random_uuid(), version = version + 1 WHERE id = '$pending'",
            ),
            "posted with its round open",
        )
        assertNotNull(
            c.ownerError("UPDATE sat_payment SET total = total + 1, version = version + 1 WHERE id = '$pending'"),
            "the total is frozen",
        )
        assertNotNull(c.ownerError("UPDATE sat_payment SET bank_account_id = '${c.bank}', version = version + 1 WHERE id = '$pending'"))
        assertNotNull(c.ownerError("UPDATE sat_payment_line SET amount = amount + 1 WHERE payment_id = '$pending'"), "lines written once")
        assertNotNull(c.ownerError("DELETE FROM sat_payment_line WHERE payment_id = '$pending'"))
        assertNotNull(c.ownerError("DELETE FROM sat_payment WHERE id = '$pending'"))
        assertNotNull(
            c.ownerError("UPDATE isr_withholding SET status = 'PAGADA_SAT', version = version + 1 WHERE sat_payment_id = '$pending'"),
            "paid while its payment is pending",
        )
        assertNotNull(
            c.ownerError(
                "UPDATE isr_withholding SET status = 'PENDIENTE_SAT', sat_payment_id = NULL, version = version + 1 " +
                    "WHERE sat_payment_id = '$pending'",
            ),
            "freed while its payment is pending",
        )
        assertEquals("42501", c.asApp("UPDATE sat_payment_line SET amount = 1 WHERE payment_id = '$pending'"))
        assertEquals("42501", c.asApp("UPDATE sat_payment SET total = 1 WHERE id = '$pending'"))
        // A line of a withholding of another month, or of one already in a payment, is refused at commit.
        val other = d.withheld(d.isrSupplier(), c.today().minusDays(95))
        assertNotNull(other)
        val old =
            c.query("SELECT id FROM isr_withholding WHERE tenant_id = ? AND status = 'PENDIENTE_SAT'", c.tenant).single()["id"]
        assertNotNull(
            c.ownerError(
                "INSERT INTO sat_payment_line (tenant_id, payment_id, line_no, withholding_id, amount) " +
                    "VALUES ('$t', '$pending', 2, '$old', 50000)",
            ),
        )
        // Once posted: the state of the payment goes with its entry, and its withholdings with it.
        d.satApprove(pending).andExpect(status().isOk)
        assertNotNull(
            c.ownerError(
                "UPDATE sat_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = gen_random_uuid(), " +
                    "version = version + 1 WHERE id = '$pending'",
            ),
            "annulled with its entry still posted",
        )
        assertNotNull(
            c.ownerError(
                "UPDATE isr_withholding SET status = 'PENDIENTE_SAT', sat_payment_id = NULL, version = version + 1 " +
                    "WHERE sat_payment_id = '$pending'",
            ),
            "freed while its payment is posted",
        )
        assertEquals("CONTABILIZADO", d.satStatus(pending))
        // Its author trail and its final states stay as they are (a same-status update is refused).
        d.satVoid(pending).andExpect(status().isOk)
        val alone = "reference changes alone"
        val reference = "reference is set or changed only on a posted payment"

        fun guard(
            id: String,
            set: String,
            expect: String,
        ) {
            val message = c.ownerError("UPDATE sat_payment SET $set, version = version + 1 WHERE id = '$id'")
            assertTrue(message.orEmpty().contains(expect), "$set: $message")
        }
        val given = "reference = 'R-FINAL', reference_set_at = now(), reference_set_by = created_by"
        guard(pending, "voided_by = created_by", alone) // voided: the author trail is final
        guard(pending, "voided_at = now()", alone)
        guard(pending, "updated_by = created_by", alone) // a same-status update of a final row
        guard(pending, given, reference)
        // A rejected payment is as final: no same-status update, no reference.
        val rejected = d.satPrepared().also { d.satReject(it).andExpect(status().isOk) }
        guard(rejected, "updated_by = created_by", alone)
        guard(rejected, given, reference)
        // A pending one has no reference to change either, and no same-status update.
        val waiting = d.satPrepared()
        guard(waiting, "updated_by = created_by", alone)
        guard(waiting, given, reference)
    }

    @Test
    fun `TC-PAY-021-09 the agreement function refuses an entry that is not the payment's own`() {
        val d = desk()
        val c = d.c
        d.withheld(d.isrSupplier())
        val id = d.satPrepared().also { d.satApprove(it).andExpect(status().isOk) }
        val entry = d.satEntry(id)["id"]
        val agrees = "SELECT public.sat_payment_entry_agrees('${c.tenant}', '$id')"
        assertNull(c.ownerError(agrees), "the entry the application posts agrees")

        // The journal's own guards refuse a change of a posted line, so they are off for the one forged change (rolled back).
        fun refused(
            statement: String,
            line: Int,
            expect: String,
        ) {
            val message =
                c.ownerError(
                    "ALTER TABLE journal_entry_line DISABLE TRIGGER USER",
                    "$statement WHERE entry_id = '$entry' AND line_no = $line",
                    "ALTER TABLE journal_entry_line ENABLE TRIGGER USER",
                    agrees,
                )
            assertTrue(message.orEmpty().contains(expect), "$statement ($line): $message")
        }
        val eachDebit = "each debit of its entry"
        refused("UPDATE journal_entry_line SET account_id = '${c.account(Codes.OTHER_PAYABLES)}'", 1, eachDebit)
        refused("UPDATE journal_entry_line SET debit = debit + 1", 1, eachDebit)
        refused("UPDATE journal_entry_line SET branch_id = '${c.b1}'", 1, eachDebit)
        refused("UPDATE journal_entry_line SET credit = credit + 1", 2, eachDebit) // the bank's credit a cent off
        refused("UPDATE journal_entry_line SET account_id = '${c.account(Codes.BANK)}'", 2, eachDebit) // another bank account
        refused("DELETE FROM journal_entry_line", 1, "one debit line per account") // a missing debit line
        refused("DELETE FROM journal_entry_line", 2, "one debit line per account") // a missing bank line
        assertNull(c.ownerError(agrees), "nothing was kept")
    }

    // ---- UC-PAY-022 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-022-02 rejected, withholdings freed, number kept and the reference free`() {
        val d = desk()
        val c = d.c
        val supplier = d.isrSupplier()
        d.withheld(supplier)
        d.withheld(supplier, cents = 2_240_000)
        val id = d.satPrepared(total = 150_000, count = 2, extra = ""","reference":"BS-22"""")
        val number = d.number(id)
        val counter = c.counter("PSA")
        val rejected = d.satReject(id, reason = "El monto no coincide con la constancia").andExpect(status().isOk)
        assertEquals("RECHAZADO", rejected.read<String>("$.status"))
        assertEquals("REJECTED", rejected.read<String>("$.round.status"))
        assertEquals("El monto no coincide con la constancia", rejected.read<String>("$.round.rejectionReason"))
        assertEquals(counter, c.counter("PSA"), "the number is kept, not given back")
        assertEquals(listOf("PENDIENTE_SAT", "PENDIENTE_SAT"), d.states().map { it.first })
        assertEquals(listOf(null, null), d.states().map { it.second })
        assertNull(rejected.read<Any?>("$.entry"))
        assertEquals(1L, events(d, "sat_payment.reject"))
        assertEquals(0L, count(d, "SELECT count(*) AS n FROM journal_entry WHERE tenant_id = ? AND document_type = 'SAT_PAYMENT'"))
        // The lines stay as history; the reference is free again; the next payment takes the next number.
        assertEquals(
            2,
            d.reader
                .get("$sat/$id")
                .read<List<Any>>("$.lines")
                .size,
        )
        val again = d.satPrepare(d.satBody(month(c.today()), 150_000, 2, extra = ""","reference":"BS-22"""")).andExpect(status().isCreated)
        assertNotEquals(number, again.read<String>("$.number"))
        assertEquals((counter ?: 0L) + 1, c.counter("PSA"))
        assertEquals(1L, count(d, "SELECT count(*) AS n FROM sat_payment WHERE tenant_id = ? AND status = 'PENDIENTE_APROBACION'"))
    }

    @Test
    fun `TC-PAY-022-03 refusals`() {
        val d = desk()
        val other = desk()
        d.withheld(d.isrSupplier())
        val preparer = d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE)
        val id = d.satPrepared(by = preparer)
        d.satReject(id, by = preparer).refused(422, "APR_SEGREGATION_OF_DUTIES")
        listOf("{}", """{"reason":"  "}""", """{"reason":"${"x".repeat(501)}"}""").forEach {
            d.manager.post("$sat/$id/reject", it, ifMatch(1)).andExpect(status().isBadRequest)
        }
        d.satReject(id, version = 0).andExpect(status().`is`(412))
        d.manager.post("$sat/$id/reject", """{"reason":"x"}""").andExpect(status().`is`(428))
        other.satReject(id, by = other.manager, version = 1).andExpect(status().isNotFound)
        d.satReject(id, by = d.treasurer).andExpect(status().isForbidden)
        assertEquals("PENDIENTE_APROBACION", d.satStatus(id))
        assertEquals(listOf("EN_PAGO_SAT"), d.states().map { it.first })
        d.satApprove(id).andExpect(status().isOk)
        d
            .satReject(
                id,
            ).refused(409, "PAY_SAT_PAYMENT_STATUS_INVALID")
            .also { assertEquals("CONTABILIZADO", it.read<String>("$.params.status")) }
    }

    // ---- UC-PAY-023 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-023-02 voided, the withholdings back and a new payment can take them`() {
        val d = desk()
        val c = d.c
        val supplier = d.isrSupplier()
        d.withheld(supplier)
        d.withheld(supplier, cents = 2_240_000)
        val id = d.satPrepared(total = 150_000, count = 2)
        d.satApprove(id).andExpect(status().isOk)
        val entry = d.satEntry(id)
        val voided = d.satVoid(id, reason = "Se pagó desde otra cuenta").andExpect(status().isOk)
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertEquals("VOIDED", d.satEntry(id)["status"])
        assertEquals(1L, count(d, "SELECT count(*) AS n FROM journal_entry WHERE tenant_id = ? AND reversal_of = '${entry["id"]}'"))
        assertEquals(listOf("PENDIENTE_SAT", "PENDIENTE_SAT"), d.states().map { it.first })
        assertEquals(listOf(null, null), d.states().map { it.second })
        assertEquals(1L, events(d, "sat_payment.void"))
        assertEquals(
            150_000L,
            d.reader
                .get(withholdings)
                .read<Any>("$.summary.pendingTotal")
                .long(),
        )
        d.satPrepare(d.satBody(month(c.today()), 150_000, 2)).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-023-03 the supplier payment is voided after the payment to SAT`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val payment = d.withheld(supplier)
        val id = d.satPrepared().also { d.satApprove(it).andExpect(status().isOk) }
        val refused = d.void(payment).refused(409, "PAY_ISR_WITHHELD_PAID")
        assertEquals(d.number(id), refused.read<String>("$.params.satPayment"))
        assertEquals("PAGADA_SAT", refused.read<String>("$.params.status"))
        d.satVoid(id).andExpect(status().isOk)
        d.void(payment).andExpect(status().isOk)
        assertEquals(listOf("ANULADA"), d.states().map { it.first }, "BR-PAY-028")
    }

    @Test
    fun `TC-PAY-023-04 a closed month`() {
        val d = desk()
        val c = d.c
        val old = c.today().minusDays(95)
        d.withheld(d.isrSupplier(), old)
        val id = d.satPrepared(month = old, date = old).also { d.satApprove(it).andExpect(status().isOk) }
        c.closePeriod(old.year, old.monthValue)
        d.satVoid(id).andExpect(status().isOk)
        assertEquals(
            c.today().toString(),
            c
                .query(
                    "SELECT r.entry_date::text AS d FROM journal_entry r JOIN journal_entry e ON e.reversed_by = r.id " +
                        "WHERE e.document_type = 'SAT_PAYMENT' AND e.document_id = ?::uuid",
                    id,
                ).single()["d"],
        )
    }

    @Test
    fun `TC-PAY-023-05 the preparer cannot void it`() {
        val d = desk()
        d.withheld(d.isrSupplier())
        val preparer = d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE, PAY_VOID)
        val id = d.satPrepared(by = preparer)
        d.satApprove(id).andExpect(status().isOk)
        val refused = d.satVoid(id, by = preparer).refused(422, "JRN_VOID_BY_AUTHOR")
        assertEquals("SAT_PAYMENT", refused.read<String>("$.params.document"))
        assertEquals("CONTABILIZADO", d.satStatus(id))
        assertEquals(listOf("PAGADA_SAT"), d.states().map { it.first })
        // The database refuses the preparer's void as the owner role too; another person's gets past the guard.
        val update =
            "UPDATE sat_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = %s, version = version + 1 " +
                "WHERE id = '$id'"
        assertTrue(
            d.c
                .ownerError(update.format("created_by"))
                .orEmpty()
                .contains("BR-APR-007"),
        )
        assertFalse(
            d.c
                .ownerError(update.format("gen_random_uuid()"))
                .orEmpty()
                .contains("BR-APR-007"),
        )
        assertEquals("CONTABILIZADO", d.satStatus(id))
    }

    @Test
    fun `TC-PAY-023-06 refusals`() {
        val d = desk()
        d.withheld(d.isrSupplier())
        val pending = d.satPrepared()
        d.satVoid(pending).refused(409, "PAY_SAT_PAYMENT_STATUS_INVALID").also {
            assertEquals("PENDIENTE_APROBACION", it.read<String>("$.params.status"))
        }
        d.satApprove(pending).andExpect(status().isOk)
        d.manager.post("$sat/$pending/void", "{}", ifMatch(2)).andExpect(status().isBadRequest)
        d.manager.post("$sat/$pending/void", """{"reason":"x"}""", ifMatch(0)).andExpect(status().`is`(412))
        d.satVoid(pending, by = d.treasurer).andExpect(status().isForbidden)
        assertEquals("CONTABILIZADO", d.satStatus(pending))
        d.satVoid(pending).andExpect(status().isOk)
        d
            .satVoid(
                pending,
            ).refused(409, "PAY_SAT_PAYMENT_STATUS_INVALID")
            .also { assertEquals("ANULADO", it.read<String>("$.params.status")) }
    }

    // ---- UC-PAY-024 ------------------------------------------------------------------------------------------------------------

    private fun postedPayment(
        d: PaymentDesk,
        supplier: UUID,
        extra: String = "",
    ): String {
        d.withheld(supplier)
        return d.satPrepared(extra = extra).also { d.satApprove(it).andExpect(status().isOk) }
    }

    @Test
    fun `TC-PAY-024-02 set and change`() {
        val d = desk()
        val id = postedPayment(d, d.isrSupplier())
        val completer = d.completer()
        assertNull(d.reader.get("$sat/$id").read<Any?>("$.reference"))
        val before = d.satVersion(id)
        val set = d.satReference(id, "BS-2001", completer).andExpect(status().isOk)
        assertEquals("BS-2001", set.read<String>("$.reference"))
        assertEquals(before + 1, set.read<Number>("$.version").toLong())
        assertEquals(d.c.idOf(completer).toString(), set.read<String>("$.referenceSetBy.id"))
        assertNotNull(set.read<Any?>("$.referenceSetAt"))
        set.andExpect(header().string("ETag", "\"${before + 1}\""))
        val changed = d.satReference(id, "BS-2002", completer).andExpect(status().isOk)
        assertEquals("BS-2002", changed.read<String>("$.reference"))
        assertEquals("BS-2002", d.satRow(id)["reference"])
        assertEquals("CONTABILIZADO", changed.read<String>("$.status"))
        assertEquals(2L, events(d, "sat_payment.reference"))
        // The reference is kept when the payment is voided, and shows in the books' bank reference (UC-TRE-021) by its entry.
        assertEquals("BS-2002", d.satRow(id)["reference"])
    }

    @Test
    fun `TC-PAY-024-03 unique, and freed by a rejection`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val first = postedPayment(d, supplier, extra = ""","reference":"R-1"""")
        val second = postedPayment(d, supplier)
        d.withheld(supplier)
        d.satPrepared(extra = ""","reference":"R-2"""").also { d.satReject(it).andExpect(status().isOk) }
        val completer = d.completer()
        val duplicate = d.satReference(second, "r-1", completer).refused(409, "PAY_SAT_REFERENCE_DUPLICATE")
        assertEquals(d.number(first), duplicate.read<String>("$.params.payment"))
        assertNull(d.satRow(second)["reference"])
        d.satReference(second, "R-2", completer).andExpect(status().isOk)
        // Its own reference again is not a duplicate of itself.
        d.satReference(second, "R-2", completer).andExpect(status().isOk)
        // Since slice 14b the registry's index backs it, per bank account (BR-TRE-018); the change released R-2's old claim.
        val message =
            d.c.ownerError(
                "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id, " +
                    "created_by) SELECT gen_random_uuid(), tenant_id, bank_account_id, 'BANCASAT', 'R-1', 'SAT_PAYMENT', id, created_by " +
                    "FROM sat_payment WHERE id = '$second'",
            )
        assertTrue(message.orEmpty().contains("bank_reference_live_uq"), message)
        assertEquals(
            listOf("R-2"),
            d.c
                .query(
                    "SELECT reference_key FROM bank_reference WHERE document_id = ?::uuid AND released_at IS NULL",
                    second,
                ).map { it["reference_key"] },
        )
    }

    @Test
    fun `TC-PAY-024-04 frozen once matched`() {
        val d = desk()
        val c = d.c
        val id = postedPayment(d, d.isrSupplier(), extra = ""","reference":"R-9"""")
        val entry = d.satEntry(id)["id"]
        val statement = UUID.randomUUID()
        val match = UUID.randomUUID()
        val today = c.today()
        c.owner(
            "ALTER TABLE bank_statement DISABLE TRIGGER USER",
            "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance) " +
                "VALUES ('$statement', '${c.tenant}', '${c.otherBank}', ${today.year}, ${today.monthValue}, true, 0)",
            "ALTER TABLE bank_statement ENABLE TRIGGER USER",
            "ALTER TABLE bank_match DISABLE TRIGGER USER",
            "ALTER TABLE bank_match_item DISABLE TRIGGER USER",
            "INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count, created_by, updated_by) " +
                "VALUES ('$match', '${c.tenant}', '$statement', -50000, 1, 1, gen_random_uuid(), gen_random_uuid())",
            "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', '$match', '$entry', 2, -50000, '$today')",
            "ALTER TABLE bank_match ENABLE TRIGGER USER",
            "ALTER TABLE bank_match_item ENABLE TRIGGER USER",
        )
        val before = d.satVersion(id)
        d.satReference(id, "R-10", d.completer()).refused(409, "PAY_REFERENCE_FROZEN")
        assertEquals("R-9", d.satRow(id)["reference"])
        assertEquals(before, d.satVersion(id))
        assertEquals(0L, events(d, "sat_payment.reference"))
    }

    @Test
    fun `TC-PAY-024-06 the bank reconciliation's book item shows BancaSAT's reference and SAT`() {
        val d = desk()
        val c = d.c
        val id = postedPayment(d, d.isrSupplier())
        val statement = UUID.randomUUID()
        val today = c.today()
        c.owner(
            "ALTER TABLE bank_statement DISABLE TRIGGER USER",
            "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance) " +
                "VALUES ('$statement', '${c.tenant}', '${c.otherBank}', ${today.year}, ${today.monthValue}, true, 0)",
            "ALTER TABLE bank_statement ENABLE TRIGGER USER",
        )
        val reader = d.person(PAY_READ, "bank.read")

        fun item(): Map<String, Any?> =
            reader
                .get("/api/v1/bank-statements/$statement/book-items", "size" to "50")
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.items")
                .single { (it["document"] as Map<*, *>?)?.get("type") == "SAT_PAYMENT" }
        assertNull(item()["bankReference"], "none until BancaSAT's reference is given")
        assertEquals("SAT", item()["party"])
        assertEquals(-50_000L, item()["amount"].long())
        d.satReference(id, "BS-7001", d.completer()).andExpect(status().isOk)
        assertEquals("BS-7001", item()["bankReference"])
        assertEquals("SAT", item()["party"])
    }

    @Test
    fun `TC-PAY-024-05 refusals`() {
        val d = desk()
        val other = desk()
        val supplier = d.isrSupplier()
        val posted = postedPayment(d, supplier)
        d.withheld(supplier)
        val pending = d.satPrepared()
        val completer = d.completer()
        d.satReference(pending, "R-5", completer).refused(409, "PAY_SAT_PAYMENT_STATUS_INVALID")
        val voided = postedPayment(d, supplier).also { d.satVoid(it).andExpect(status().isOk) }
        d.satReference(voided, "R-5", completer).refused(409, "PAY_SAT_PAYMENT_STATUS_INVALID")
        listOf(
            "{}",
            """{"reference":""}""",
            """{"reference":"${"R".repeat(41)}"}""",
            """{"reference":"A_B"}""",
            """{"reference":"R-5","status":"X"}""",
        ).forEach { completer.patch("$sat/$posted/bank-reference", it, "\"${d.satVersion(posted)}\"").andExpect(status().isBadRequest) }
        d.satReference(posted, "R-5", d.manager).andExpect(status().isForbidden)
        d.manager.patch("$sat/$posted/bank-reference", "{}").andExpect(status().isForbidden) // E1 before the body and the version
        // The use case's second precondition: the update code alone does not read the payment.
        d.person("payment_reference.update").patch("$sat/$posted/bank-reference", "{}").andExpect(status().isForbidden)
        d.satReference(posted, "R-5", completer, version = 0).andExpect(status().`is`(412))
        completer.patch("$sat/$posted/bank-reference", """{"reference":"R-5"}""").andExpect(status().`is`(428))
        other.satReference(posted, "R-5", other.completer(), version = 1).andExpect(status().isNotFound)
        assertNull(d.satRow(posted)["reference"])
        assertEquals(0L, events(d, "sat_payment.reference"))
    }

    // ---- UC-PAY-010 and UC-PAY-017 with a payment to SAT ----------------------------------------------------------------------

    @Test
    fun `TC-PAY-010-13 the supplier payment's void is refused while its withholding is in a payment to SAT`() {
        val d = desk()
        val payment = d.withheld(d.isrSupplier())
        val id = d.satPrepared()
        val number = d.number(id)
        d.void(payment).refused(409, "PAY_ISR_WITHHELD_PAID").also {
            assertEquals(number, it.read<String>("$.params.satPayment"))
            assertEquals("EN_PAGO_SAT", it.read<String>("$.params.status"))
        }
        d.satApprove(id).andExpect(status().isOk)
        d.void(payment).refused(409, "PAY_ISR_WITHHELD_PAID").also {
            assertEquals(number, it.read<String>("$.params.satPayment"))
            assertEquals("PAGADA_SAT", it.read<String>("$.params.status"))
        }
        assertEquals("CONTABILIZADO", d.paymentRow(payment)["status"])
        assertEquals(listOf("PAGADA_SAT"), d.states().map { it.first })
    }

    @Test
    fun `TC-PAY-010-14 the void goes through once the payment to SAT is rejected`() {
        val d = desk()
        val payment = d.withheld(d.isrSupplier())
        val id = d.satPrepared()
        d.satReject(id).andExpect(status().isOk)
        d.void(payment).andExpect(status().isOk)
        assertEquals(listOf("ANULADA"), d.states().map { it.first })
        assertEquals("RECHAZADO", d.satStatus(id))
    }

    @Test
    fun `TC-PAY-017-02 the certificate of a withholding in a payment to SAT, pending or posted`() {
        val d = desk()
        d.withheld(d.isrSupplier())
        val accountant = d.person(PAY_READ, "isr_withholding.update")
        val row =
            d.reader
                .get(withholdings)
                .read<List<Map<String, Any?>>>("$.items")
                .single()
        val withholding = row["id"] as String
        val today = d.c.today().toString()

        fun certificate(number: String): ResultActions {
            val version =
                d.reader
                    .get(withholdings)
                    .read<List<Any>>("$.items[*].version")
                    .single()
                    .long()
            return accountant.patch(
                "$withholdings/$withholding",
                """{"certificateNumber":"$number","certificateDate":"$today"}""",
                "\"$version\"",
            )
        }
        val id = d.satPrepared()
        certificate("ISR-IN-1").andExpect(status().isOk).also { assertEquals("EN_PAGO_SAT", it.read<String>("$.status")) }
        d.satApprove(id).andExpect(status().isOk)
        val paid = certificate("ISR-PAID-1").andExpect(status().isOk)
        assertEquals("PAGADA_SAT", paid.read<String>("$.status"))
        assertEquals("ISR-PAID-1", paid.read<String>("$.certificateNumber"))
        assertEquals(id, paid.read<String>("$.satPayment.id"))
        assertEquals("ISR-PAID-1", d.reader.get("$sat/$id").read<String>("$.lines[0].withholding.certificateNumber"))
    }

    private fun assertNotEquals(
        unexpected: Any?,
        actual: Any?,
    ) = assertTrue(unexpected != actual, "both are $actual")

    private companion object {
        const val MONTH_TEXT = 7
    }
}
