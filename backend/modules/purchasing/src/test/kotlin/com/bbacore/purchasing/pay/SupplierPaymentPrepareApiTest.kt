package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-PAY-008: prepare a supplier payment (BR-PAY-006, BR-PAY-013..017); UC-PAY-004 E12 (BR-PAY-011). */
class SupplierPaymentPrepareApiTest : AbstractApiTest() {
    private fun desk(): PaymentDesk {
        val c = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })
        return PaymentDesk(c) { tenant, permissions -> signedIn(tenant, *permissions) }
    }

    @Test
    fun `TC-PAY-008-02 a payment of two invoices is prepared`() {
        val d = desk()
        val c = d.c
        val first = d.invoiceOf(649_600)
        val second = d.invoiceOf(400_000)
        val balance = c.balance()
        val egBefore = c.counter("EG")
        val response =
            d
                .prepare(d.body(listOf(first to 649_600L, second to 200_000L), method = "CHEQUE", reference = "000123"))
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
        val id = response.read<String>("$.id")
        response.andExpect(header().string("Location", "$PAYMENTS/$id"))
        assertEquals("PAG-${c.today().year}-000001", response.read<String>("$.number"))
        assertEquals("PENDIENTE_APROBACION", response.read<String>("$.status"))
        assertEquals(849_600L, response.read<Any>("$.total").long())
        assertEquals(2, response.read<Int>("$.lineCount"))
        assertEquals(Codes.BANK, response.read<String>("$.bankLedgerAccount.code"))
        assertEquals("OPEN", response.read<String>("$.round.status"))
        assertEquals(1, response.read<Int>("$.round.stepCount"))
        assertEquals(c.idOf(d.treasurer).toString(), response.read<String>("$.round.submittedBy"))
        assertNull(response.read<Any?>("$.entry"))
        assertEquals(listOf(1, 2), response.read<List<Int>>("$.lines[*].lineNo"))
        assertEquals(649_600L, response.read<Any>("$.lines[0].invoice.balance").long())
        assertNotNull(response.read<Any?>("$.payee"), "the preparer holds payment.prepare")
        assertEquals(egBefore, c.counter("EG"), "no EG number taken")
        assertEquals(balance, c.balance(), "supplier_balance unchanged")
        val steps =
            c.query(
                "SELECT kind FROM approval_step WHERE round_id = (SELECT current_round_id FROM supplier_payment WHERE id = ?::uuid)",
                id,
            )
        assertEquals(listOf("SUBMIT"), steps.map { it["kind"] })
        // UC-PAY-001: the balances and what pending payments hold.
        val items = c.reader.get(INVOICES, "supplierId" to c.supplier.toString())
        assertEquals(649_600L, items.read<List<Any>>("$.items[?(@.id == '$first')].balance").single().long())
        assertEquals(649_600L, items.read<List<Any>>("$.items[?(@.id == '$first')].pendingPayments").single().long())
        assertEquals(400_000L, items.read<List<Any>>("$.items[?(@.id == '$second')].balance").single().long())
        assertEquals(200_000L, items.read<List<Any>>("$.items[?(@.id == '$second')].pendingPayments").single().long())
    }

    @Test
    fun `TC-PAY-008-03 pending payments hold their amounts`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(100_000)
        d.prepared(d.body(listOf(invoice to 60_000L)))
        val before = c.counter("PAG")
        d
            .prepare(d.body(listOf(invoice to 40_001L)))
            .refused(422, "PAY_AMOUNT_ABOVE_BALANCE")
            .also {
                assertEquals(1, it.read<Int>("$.params.line"))
                assertTrue(it.read<String>("$.params.invoice").startsWith("CMP-"))
                assertEquals(100_000L, it.read<Any>("$.params.balance").long())
                assertEquals(60_000L, it.read<Any>("$.params.pending").long())
                assertEquals(40_001L, it.read<Any>("$.params.amount").long())
            }
        assertEquals(before, c.counter("PAG"), "a refusal takes no number")
        d.prepare(d.body(listOf(invoice to 40_000L))).andExpect(status().isCreated)
        d
            .prepare(d.body(listOf(invoice to 1L)))
            .refused(422, "PAY_AMOUNT_ABOVE_BALANCE")
            .also { assertEquals(100_000L, it.read<Any>("$.params.pending").long()) }
        assertEquals(2L, c.appCount("SELECT count(*) FROM supplier_payment"))
    }

    @Test
    fun `TC-PAY-008-04 invoices that cannot be paid`() {
        val d = desk()
        val c = d.c
        val voided = d.invoiceOf(10_000).also { c.voided(it) }
        val other = c.supplier()
        val theirs = d.invoiceOf(10_000, supplier = other)
        val open = d.invoiceOf(10_000)
        d
            .prepare(d.body(listOf(voided to 1_000L)))
            .refused(409, "PAY_INVOICE_STATUS_INVALID")
            .also {
                assertEquals("ANULADA", it.read<String>("$.params.status"))
                assertTrue(it.read<String>("$.params.invoice").startsWith("CMP-"))
            }
        val notAllowed = d.prepare(d.body(listOf(theirs to 1_000L))).refused(400, "VALIDATION_FAILED")
        assertEquals(listOf("lines[0].invoiceId" to "REFERENCE_NOT_ALLOWED"), notAllowed.fieldErrors())
        val missing = d.prepare(d.body(listOf(UUID.randomUUID().toString() to 1_000L))).refused(400, "VALIDATION_FAILED")
        assertEquals(listOf("lines[0].invoiceId" to "REFERENCE_NOT_FOUND"), missing.fieldErrors())
        val twice = d.prepare(d.body(listOf(open to 1_000L, open to 2_000L))).refused(400, "VALIDATION_FAILED")
        assertEquals(listOf("lines[1].invoiceId" to "NOT_UNIQUE"), twice.fieldErrors())
        assertEquals(0L, c.appCount("SELECT count(*) FROM supplier_payment"))
    }

    @Test
    fun `TC-PAY-008-05 supplier not active`() {
        val d = desk()
        val c = d.c
        val supplier = c.supplier(method = "TRANSFERENCIA", bankVerified = true)
        val invoice = d.invoiceOf(50_000, supplier = supplier)
        val editor = d.person("supplier.read", "supplier.update")
        val version = editor.get("/api/v1/suppliers/$supplier").read<Number>("$.version")
        editor
            .patch("/api/v1/suppliers/$supplier", """{"bankAccountNumber":"000-999999-1","bankVerified":true}""", "\"$version\"")
            .andExpect(status().isOk)
            .also { assertEquals("PENDIENTE_VALIDACION", it.read<String>("$.status")) }
        val body = d.body(listOf(invoice to 50_000L), supplier = supplier, method = "TRANSFERENCIA")
        d
            .prepare(body)
            .refused(422, "PAY_SUPPLIER_NOT_ACTIVE")
            .also { assertEquals("PENDIENTE_VALIDACION", it.read<String>("$.params.status")) }
        val reviewer = d.person("supplier.read", "supplier.review")
        val approver = d.person("supplier.read", "supplier.approve")
        reviewer
            .post(
                "/api/v1/suppliers/$supplier/validate",
                null,
                ifMatch(reviewer.get("/api/v1/suppliers/$supplier").read<Number>("$.version")),
            ).andExpect(status().isOk)
        approver
            .post(
                "/api/v1/suppliers/$supplier/approve",
                null,
                ifMatch(approver.get("/api/v1/suppliers/$supplier").read<Number>("$.version")),
            ).andExpect(status().isOk)
        d.prepare(body).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-008-06 electronic methods need verified bank details`() {
        val d = desk()
        val c = d.c
        val supplier = c.supplier(bankVerified = false)
        val invoice = d.invoiceOf(50_000, supplier = supplier)
        listOf("TRANSFERENCIA", "ACH", "ELECTRONICO").forEach { method ->
            d
                .prepare(d.body(listOf(invoice to 10_000L), supplier = supplier, method = method))
                .refused(422, "PAY_BANK_NOT_VERIFIED")
                .also { assertEquals(method, it.read<String>("$.params.method")) }
        }
        d.prepare(d.body(listOf(invoice to 10_000L), supplier = supplier, method = "CHEQUE")).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-008-07 a cheque number once per bank account`() {
        // BR-PAY-016 as revised by the user on 2026-11-24: a cheque number is digits, compared without its leading zeros.
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(500_000)
        val first = d.prepare(d.body(listOf(invoice to 10_000L), reference = "000123")).andExpect(status().isCreated)
        val firstId = first.read<String>("$.id")
        listOf("123", "0123").forEach { same ->
            d
                .prepare(d.body(listOf(invoice to 10_000L), reference = same))
                .refused(409, "PAY_CHEQUE_DUPLICATE")
                .also { assertEquals(first.read<String>("$.number"), it.read<String>("$.params.payment"), same) }
        }
        d.prepare(d.body(listOf(invoice to 10_000L), reference = "123", bank = c.otherBank)).andExpect(status().isCreated)
        val supplier = c.supplier(method = "TRANSFERENCIA", bankVerified = true)
        val theirs = d.invoiceOf(50_000, supplier = supplier)
        d
            .prepare(d.body(listOf(theirs to 10_000L), supplier = supplier, method = "TRANSFERENCIA", reference = "000123"))
            .andExpect(status().isCreated)
        // A transfer's reference keeps its format and is not compared.
        d
            .prepare(d.body(listOf(theirs to 10_000L), supplier = supplier, method = "TRANSFERENCIA", reference = "TRF 000123"))
            .andExpect(status().isCreated)
        d.reject(firstId).andExpect(status().isOk)
        val again = d.prepared(d.body(listOf(invoice to 10_000L), reference = "123"))
        d.approved(again)
        d.void(again).andExpect(status().isOk)
        d.prepare(d.body(listOf(invoice to 10_000L), reference = "0000123")).refused(409, "PAY_CHEQUE_DUPLICATE")
        // All zeros: "0" and "000" are one number.
        d.prepare(d.body(listOf(invoice to 10_000L), reference = "0")).andExpect(status().isCreated)
        d.prepare(d.body(listOf(invoice to 10_000L), reference = "000")).refused(409, "PAY_CHEQUE_DUPLICATE")
        // As the owner role, a second live cheque row whose number differs only in leading zeros is refused by the index, and a cheque
        // reference that is not digits is refused at insert.
        val forged = forgePayment(c, from = again, reference = "0123")
        assertTrue(c.ownerError(*forged)!!.contains("supplier_payment_cheque_uq"))
        val letters = forgePayment(c, from = again, reference = "CHQ-9")
        assertTrue(c.ownerError(*letters)!!.contains("a cheque number is 1 to 20 digits"))
    }

    @Test
    fun `TC-PAY-008-08 bank accounts that cannot be used`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(50_000)
        val inactive = d.prepare(d.body(listOf(invoice to 1_000L), bank = c.closedBank)).refused(400, "VALIDATION_FAILED")
        assertEquals(listOf("bankAccountId" to "REFERENCE_INACTIVE"), inactive.fieldErrors())
        val other = desk()
        val foreign = d.prepare(d.body(listOf(invoice to 1_000L), bank = other.c.bank)).refused(400, "VALIDATION_FAILED")
        assertEquals(listOf("bankAccountId" to "REFERENCE_NOT_FOUND"), foreign.fieldErrors())
        val random = d.prepare(d.body(listOf(invoice to 1_000L), bank = UUID.randomUUID())).refused(400, "VALIDATION_FAILED")
        assertEquals(listOf("bankAccountId" to "REFERENCE_NOT_FOUND"), random.fieldErrors())
        assertEquals(0L, c.appCount("SELECT count(*) FROM supplier_payment"))
    }

    @Test
    fun `TC-PAY-008-09 dates and numbers`() {
        clock.setTo(Instant.parse("2027-01-05T18:00:00Z"))
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(500_000, date = LocalDate.parse("2026-12-20"))
        d
            .prepare(d.body(listOf(invoice to 1_000L), date = LocalDate.parse("2026-12-31")))
            .andExpect(status().isCreated)
            .also { assertTrue(it.read<String>("$.number").startsWith("PAG-2026-")) }
        d
            .prepare(d.body(listOf(invoice to 1_000L), date = LocalDate.parse("2027-01-05")))
            .andExpect(status().isCreated)
            .also { assertEquals("PAG-2027-000001", it.read<String>("$.number")) }
        listOf("2027-01-06" to ("max" to "2027-01-05"), "2025-12-31" to ("min" to "2026-01-01"), "2026-12-19" to ("min" to "2026-12-20"))
            .forEach { (date, param) ->
                val refused = d.prepare(d.body(listOf(invoice to 1_000L), date = LocalDate.parse(date))).refused(400, "VALIDATION_FAILED")
                assertEquals(listOf("paymentDate" to "OUT_OF_RANGE"), refused.fieldErrors())
                assertEquals(param.second, refused.read<String>("$.fieldErrors[0].params.${param.first}"))
            }
    }

    @Test
    fun `TC-PAY-008-10 invalid body`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(50_000)

        fun refusedWith(
            body: String,
            vararg expected: Pair<String, String>,
        ) {
            val answer = d.prepare(body).refused(400, "VALIDATION_FAILED")
            assertEquals(expected.toList(), answer.fieldErrors(), body)
        }
        val one = listOf(invoice to 1_000L)
        refusedWith(d.body(emptyList()), "lines" to "OUT_OF_RANGE")
        refusedWith(d.body((1..51).map { UUID.randomUUID().toString() to 1L }), "lines" to "OUT_OF_RANGE")
        refusedWith(d.body(listOf(invoice to 0L)), "lines[0].amount" to "OUT_OF_RANGE")
        refusedWith(d.body(listOf(invoice to 600_000_000_000L, c.supplier.toString() to 600_000_000_000L)), "lines" to "OUT_OF_RANGE")
        refusedWith(d.body(one, method = "EFECTIVO"), "method" to "NOT_ALLOWED_VALUE")
        refusedWith(d.body(one, reference = "A#1"), "reference" to "INVALID_FORMAT")
        refusedWith(d.body(one, reference = "A".repeat(41)), "reference" to "TOO_LONG")
        // BR-PAY-016: a cheque number is 1 to 20 digits; a transfer's reference keeps the general format.
        listOf("12A", "12 3", "0".repeat(21), "123-4").forEach { cheque ->
            val answer = d.prepare(d.body(one, reference = cheque)).refused(400, "VALIDATION_FAILED")
            assertEquals(listOf("reference" to "INVALID_FORMAT"), answer.fieldErrors(), cheque)
            assertEquals("chequeNumber", answer.read<String>("$.fieldErrors[0].params.format"))
        }
        refusedWith(d.body(one, extra = """"notes":"${"n".repeat(501)}""""), "notes" to "TOO_LONG")
        refusedWith(d.body(one, extra = """"currency":"USD""""), "currency" to "NOT_ALLOWED_VALUE")
        refusedWith(d.body(one, extra = """"status":"CONTABILIZADO""""), "status" to "UNKNOWN_FIELD")
        refusedWith(d.body(one, extra = """"foo":1"""), "foo" to "UNKNOWN_FIELD")
        // Every error in one answer.
        val many =
            d
                .prepare("""{"method":"EFECTIVO","reference":"#","lines":[{"invoiceId":"abc","amount":0}],"number":"X"}""")
                .refused(400, "VALIDATION_FAILED")
                .fieldErrors()
                .toSet()
        assertTrue(
            many.containsAll(
                setOf(
                    "supplierId" to "REQUIRED",
                    "bankAccountId" to "REQUIRED",
                    "paymentDate" to "REQUIRED",
                    "reference" to "INVALID_FORMAT",
                    "method" to "NOT_ALLOWED_VALUE",
                    "lines[0].invoiceId" to "INVALID_FORMAT",
                    "lines[0].amount" to "OUT_OF_RANGE",
                    "number" to "UNKNOWN_FIELD",
                ),
            ),
            many.toString(),
        )
        assertEquals(0L, c.appCount("SELECT count(*) FROM supplier_payment"))
    }

    @Test
    fun `TC-PAY-008-11 idempotent replay`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(50_000)
        val body = d.body(listOf(invoice to 1_000L))
        val k = key()
        val first = d.prepare(body, key = k).andExpect(status().isCreated)
        val second = d.prepare(body, key = k).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), second.read<String>("$.id"))
        assertEquals(first.read<String>("$.number"), second.read<String>("$.number"))
        // L3 (security review of 6c-2): the first answer names the payee; the stored answer, and so the replay, does not (A5).
        assertNotNull(first.read<Any?>("$.payee"))
        assertNotNull(first.read<Any?>("$.payee.beneficiary"))
        assertNull(second.read<Any?>("$.payee"))
        val stored = c.query("SELECT response_body FROM idempotency_key WHERE key = ?::uuid", k.values.single()).single()["response_body"]
        assertTrue(stored.toString().contains("\"payee\":null"), stored.toString())
        assertFalse(stored.toString().contains("bankAccountNumber"), stored.toString())
        d.prepare(d.body(listOf(invoice to 2_000L)), key = k).refused(422, "IDEMPOTENCY_KEY_REUSED")
        val missing = d.prepare(body, key = emptyMap()).refused(400, "VALIDATION_FAILED")
        assertEquals("Idempotency-Key", missing.fieldErrors().single().first)
        assertEquals(1L, c.appCount("SELECT count(*) FROM supplier_payment"))
        assertEquals(1L, c.appCount("SELECT count(*) FROM approval_round WHERE subject_type = 'PAYMENT'"))
        assertEquals(1L, c.counter("PAG"))
    }

    @Test
    fun `TC-PAY-008-12 audit event`() {
        val d = desk()
        val c = d.c
        val first = d.invoiceOf(649_600)
        val second = d.invoiceOf(400_000)
        val id = d.prepared(d.body(listOf(first to 649_600L, second to 200_000L), reference = "88412"))
        val event = auditEvents(c.tenant, "supplier_payment.prepare").single()
        assertEquals(UUID.fromString(id), event.entityId)
        assertEquals("supplier_payment", event.entityType)
        assertEquals("INFO", event.severity)
        val after = checkNotNull(event.after)
        listOf(
            "\"number\"",
            "\"supplier\"",
            "\"bankAccount\"",
            "\"method\"",
            "\"reference\": \"88412\"",
            "\"paymentDate\"",
            "\"total\": 849600",
        ).forEach { assertTrue(after.contains(it), "$it in $after") }
        assertTrue(after.contains("\"amount\": 649600") && after.contains("\"amount\": 200000"), after)
    }

    @Test
    fun `TC-PAY-008-13 tenant isolation and no permission`() {
        val a = desk()
        val b = desk()
        val invoice = a.invoiceOf(50_000)
        val refused =
            b
                .prepare(
                    b.body(listOf(invoice to 1_000L), supplier = a.c.supplier, bank = b.c.bank),
                ).refused(400, "VALIDATION_FAILED")
        assertEquals(
            setOf("supplierId" to "REFERENCE_NOT_FOUND", "lines[0].invoiceId" to "REFERENCE_NOT_FOUND"),
            refused.fieldErrors().toSet(),
        )
        listOf(a.manager, a.c.accountant).forEach {
            a
                .prepare(a.body(listOf(invoice to 1_000L)), by = it)
                .refused(403, "AUTH_FORBIDDEN")
                .also { r -> assertEquals(PAY_PREPARE, r.read<String>("$.params.permission")) }
        }
        assertEquals(0L, a.c.appCount("SELECT count(*) FROM supplier_payment"))
        assertEquals(0L, b.c.appCount("SELECT count(*) FROM supplier_payment"))
    }

    @Test
    fun `TC-PAY-008-14 two preparations of one invoice at once`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(100_000)
        val clients = listOf(d.treasurer, d.person(PAY_READ, PAY_PREPARE))
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val results =
            clients
                .map { client ->
                    pool.submit<Int> {
                        start.await()
                        val answer = d.prepare(d.body(listOf(invoice to 100_000L)), by = client).andReturn().response
                        answer.status
                    }
                }.also { start.countDown() }
                .map { it.get(60, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(listOf(201, 422), results.sorted())
        assertEquals(100_000L, d.pendingOf(invoice), "the pending amounts never exceed the total")
    }

    @Test
    fun `TC-PAY-008-15 a pending payment stops the invoice's void`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(100_000)
        val payment = d.prepare(d.body(listOf(invoice to 30_000L))).andExpect(status().isCreated)
        c
            .void(invoice, by = d.manager)
            .refused(409, "PAY_INVOICE_PAYMENT_PENDING")
            .also { assertEquals(payment.read<String>("$.number"), it.read<String>("$.params.payment")) }
        // As the owner role, an invoice set to ANULADA while a pending payment names it is refused at commit.
        val message =
            c.ownerError(
                "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = gen_random_uuid(), " +
                    "version = version + 1 WHERE id = '$invoice'",
            )
        assertNotNull(message)
        d.reject(payment.read("$.id")).andExpect(status().isOk)
        c.void(invoice, by = d.manager).andExpect(status().isOk).also { assertEquals("ANULADA", it.read<String>("$.status")) }
        // The void and a preparation of another invoice at once: one waits for the other under the invoice's lock.
        val other = d.invoiceOf(100_000)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val version = c.version(other)
        val voiding =
            pool.submit<Pair<Int, String>> {
                start.await()
                c
                    .void(other, version = version, by = d.manager)
                    .andReturn()
                    .response
                    .let { it.status to it.contentAsString }
            }
        val preparing =
            pool.submit<Pair<Int, String>> {
                start.await()
                d
                    .prepare(d.body(listOf(other to 10_000L)))
                    .andReturn()
                    .response
                    .let { it.status to it.contentAsString }
            }
        start.countDown()
        val v = voiding.get(60, TimeUnit.SECONDS)
        val p = preparing.get(60, TimeUnit.SECONDS)
        pool.shutdown()
        assertTrue(
            (v.first == 200 && p.first == 409 && p.second.contains("PAY_INVOICE_STATUS_INVALID")) ||
                (p.first == 201 && v.first == 409 && v.second.contains("PAY_INVOICE_PAYMENT_PENDING")),
            "void $v, prepare $p",
        )
    }

    /** A copy of the payment [from] as a new pending payment with [reference], its round and its line, as SQL for the owner. */
    private fun forgePayment(
        c: PayCompany,
        from: String,
        reference: String,
    ): Array<String> {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val year = c.today().year
        return arrayOf(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '${c.tenant}', 'PAYMENT', '$id', 1, now())",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "SELECT '${c.tenant}', '$round', 'SUBMIT', created_by, now() FROM supplier_payment WHERE id = '$from'",
            "INSERT INTO supplier_payment (id, tenant_id, number, supplier_id, bank_account_id, bank_ledger_account_id, method, " +
                "reference, " +
                "payment_date, total, bank_amount, line_count, current_round_id, payee_fingerprint, created_by) SELECT '$id', tenant_id, " +
                "'PAG-$year-9${(10_000..99_999).random()}', " +
                "supplier_id, bank_account_id, bank_ledger_account_id, method, '$reference', payment_date, 1, 1, 1, '$round', " +
                "payee_fingerprint, created_by " +
                "FROM supplier_payment WHERE id = '$from'",
        )
    }
}
