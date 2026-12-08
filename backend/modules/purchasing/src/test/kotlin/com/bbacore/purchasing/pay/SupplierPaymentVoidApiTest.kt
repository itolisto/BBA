package com.bbacore.purchasing.pay

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.api.PayablesAt
import com.bbacore.purchasing.api.PayablesSource
import com.bbacore.purchasing.api.PayablesTotal
import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-PAY-010: void a supplier payment (BR-PAY-019, BR-JRN-014); UC-PAY-004 E4 and UC-PAY-005 with payments (BR-PAY-007, C-004). */
class SupplierPaymentVoidApiTest : AbstractApiTest() {
    @Autowired private lateinit var payablesTotal: PayablesTotal

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun desk(): PaymentDesk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return PaymentDesk(PayCompany(clock, signer), signer)
    }

    @Test
    fun `TC-PAY-010-02 void reverses everything`() {
        val d = desk()
        val c = d.c
        val first = d.invoiceOf(649_600)
        val second = d.invoiceOf(400_000)
        val id = d.posted(d.body(listOf(first to 649_600L, second to 200_000L)))
        val balance = c.balance()
        val voided = d.void(id, version = 2).andExpect(status().isOk).andExpect(header().string("ETag", "\"3\""))
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertEquals("VOIDED", voided.read<String>("$.entry.status"))
        assertTrue(voided.read<String>("$.reversal.number").startsWith("RV-${c.today().year}-"))
        assertEquals("Pagado desde la cuenta equivocada", voided.read<String>("$.voidReason"))
        assertEquals(c.idOf(d.manager).toString(), voided.read<String>("$.voidedBy.id"))
        assertEquals(listOf(649_600, 400_000), voided.read<List<Int>>("$.lines[*].invoice.balance"))
        val entry = d.entryOf(id)
        val reversal = c.query("SELECT * FROM journal_entry WHERE id = ?", entry["reversed_by"]).single()
        assertEquals(entry["entry_date"], reversal["entry_date"])
        assertEquals(
            c.entryLines(entry["id"]).map { listOf(it["code"], it["credit"], it["debit"], it["branch_id"]) },
            c.entryLines(reversal["id"]).map { listOf(it["code"], it["debit"], it["credit"], it["branch_id"]) },
        )
        assertEquals(649_600L, d.balanceOf(first))
        assertTrue(
            first in c.reader.get(INVOICES, "supplierId" to c.supplier.toString(), "open" to "true").read<List<String>>("$.items[*].id"),
        )
        assertEquals(balance + 849_600, c.balance())
        assertTrue(d.hasMovements(c.bank), "the bank account keeps its movements")
    }

    @Test
    fun `TC-PAY-010-03 a posted payment stops the invoice's void, a voided one does not`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(649_600)
        val payment = d.posted(d.body(listOf(invoice to 300_000L)))
        c
            .void(invoice, by = d.manager)
            .refused(409, "PAY_INVOICE_PAID")
            .also {
                assertEquals(349_600L, it.read<Any>("$.params.balance").long())
                assertEquals(649_600L, it.read<Any>("$.params.total").long())
            }
        // As the owner role, the invoice set ANULADA while the payment is posted is refused at commit.
        assertNotNull(
            c.ownerError(
                "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = gen_random_uuid(), " +
                    "version = version + 1 WHERE id = '$invoice'",
            ),
        )
        d.void(payment).andExpect(status().isOk)
        c.void(invoice, by = d.manager).andExpect(status().isOk).also { assertEquals("ANULADA", it.read<String>("$.status")) }
    }

    @Test
    fun `TC-PAY-010-04 closed period, not posted, two at once`() {
        val d = desk()
        val c = d.c
        val lastMonth = c.today().minusMonths(1).withDayOfMonth(1)
        val invoice = d.invoiceOf(500_000, date = lastMonth)
        val inClosed = d.posted(d.body(listOf(invoice to 10_000L), date = lastMonth))
        c.closePeriod(lastMonth.year, lastMonth.monthValue)
        // Since slice 13b (BR-JRN-019): refused only while the current month is closed too, for it; then reversed today.
        val today = c.today()
        c.closePeriod(today.year, today.monthValue)
        val aj = c.counter("RV", today.year)
        d.void(inClosed).refused(409, "JRN_PERIOD_CLOSED").also { assertEquals(today.monthValue, it.read<Int>("$.params.month")) }
        assertEquals(aj, c.counter("RV", today.year), "no number taken")
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
                "WHERE year = ${today.year} AND month = ${today.monthValue}",
        )
        d.void(inClosed).andExpect(status().isOk)
        assertEquals(
            today.toString(),
            c
                .query(
                    "SELECT r.entry_date::text AS d FROM journal_entry r JOIN journal_entry e ON e.reversed_by = r.id " +
                        "WHERE e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = ?",
                    UUID.fromString(inClosed),
                ).single()["d"],
        )
        val open = d.invoiceOf(500_000)
        val pending = d.prepared(d.body(listOf(open to 10_000L)))
        val rejected = d.prepared(d.body(listOf(open to 10_000L))).also { d.reject(it).andExpect(status().isOk) }
        val voided = d.posted(d.body(listOf(open to 10_000L))).also { d.void(it).andExpect(status().isOk) }
        listOf(pending to "PENDIENTE_APROBACION", rejected to "RECHAZADO", voided to "ANULADO").forEach { (id, s) ->
            d.void(id).refused(409, "PAY_PAYMENT_STATUS_INVALID").also { assertEquals(s, it.read<String>("$.params.status")) }
        }
        val twice = d.posted(d.body(listOf(open to 10_000L)))
        val balance = c.balance()
        val second = d.person(PAY_READ, PAY_VOID)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val answers =
            listOf(d.manager, second)
                .map { by ->
                    pool.submit<Int> {
                        start.await()
                        d
                            .void(twice, by = by, version = 2)
                            .andReturn()
                            .response.status
                    }
                }.also { start.countDown() }
                .map { it.get(60, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(200, answers.min())
        assertTrue(answers.max() in setOf(409, 412), answers.toString())
        assertEquals(1L, c.appCount("SELECT count(*) FROM journal_entry WHERE reversal_of = '${d.entryOf(twice)["id"]}'"))
        assertEquals(balance + 10_000, c.balance())
    }

    @Test
    fun `TC-PAY-010-05 body and versions`() {
        val d = desk()
        val id = d.posted(d.body(listOf(d.invoiceOf(50_000) to 10_000L)))

        fun refused(
            body: String,
            expected: Pair<String, String>,
        ) = assertEquals(
            listOf(expected),
            d.manager
                .post("$PAYMENTS/$id/void", body, ifMatch(2))
                .refused(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        refused("{}", "reason" to "REQUIRED")
        refused("""{"reason":"   "}""", "reason" to "REQUIRED")
        refused("""{"reason":"${"r".repeat(501)}"}""", "reason" to "TOO_LONG")
        refused("""{"reason":"x","foo":1}""", "foo" to "UNKNOWN_FIELD")
        d.void(id, version = 1).refused(412, "VERSION_CONFLICT").also { assertEquals(2, it.read<Int>("$.params.current")) }
        d.manager.post("$PAYMENTS/$id/void", """{"reason":"x"}""").refused(428, "VERSION_REQUIRED")
        assertEquals("CONTABILIZADO", d.status(id))
        assertEquals(2L, d.version(id))
    }

    @Test
    fun `TC-PAY-010-06 tenant isolation and no permission`() {
        val a = desk()
        val b = desk()
        val id = a.posted(a.body(listOf(a.invoiceOf(50_000) to 10_000L)))
        b.void(id, version = 2).refused(404, "RESOURCE_NOT_FOUND")
        a.void(id, by = a.treasurer, version = 2).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals(PAY_VOID, it.read<String>("$.params.permission"))
        }
        assertEquals("CONTABILIZADO", a.status(id))
    }

    @Test
    fun `TC-PAY-010-07 the supplier's balance matches its invoices and payments`() {
        val d = desk()
        val c = d.c
        val suppliers = listOf(c.supplier, c.supplier(), c.supplier())

        fun check() {
            suppliers.forEach { s ->
                val owed =
                    c
                        .query(
                            "SELECT coalesce((SELECT sum(total) FROM supplier_invoice " +
                                "WHERE supplier_id = ? AND status = 'CONTABILIZADA'), 0) - " +
                                "coalesce((SELECT sum(total) FROM supplier_payment WHERE supplier_id = ? AND status = 'CONTABILIZADO'), 0) AS owed",
                            s,
                            s,
                        ).single()["owed"] as Number
                assertEquals(owed.toLong(), c.balance(s))
            }
            assertTrue(c.drift().isEmpty(), c.drift().toString())
            val aging = d.reader.get(PAYABLES, "size" to "200")
            suppliers.forEach { s ->
                val total = aging.read<List<Int>>("$.items[?(@.supplier.id == '$s')].total").singleOrNull()?.toLong() ?: 0
                assertEquals(c.balance(s), total, "UC-PAY-005 at today equals the stored balance")
            }
        }
        val invoices = suppliers.map { s -> listOf(d.invoiceOf(100_000, supplier = s), d.invoiceOf(50_000, supplier = s)) }
        val pay = suppliers.indices.map { i -> d.prepared(d.body(listOf(invoices[i][0] to 60_000L), supplier = suppliers[i])) }
        check()
        d.approved(pay[0])
        check()
        // An approval in a burst with an invoice of the same supplier.
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val approving =
            pool.submit<Int> {
                start.await()
                d
                    .approve(pay[1])
                    .andReturn()
                    .response.status
            }
        val recording =
            pool.submit<Int> {
                start.await()
                c
                    .record(c.body(listOf(c.expense(30_000)), supplier = suppliers[1], vatCredit = false))
                    .andReturn()
                    .response.status
            }
        start.countDown()
        assertEquals(listOf(200, 201), listOf(approving.get(60, TimeUnit.SECONDS), recording.get(60, TimeUnit.SECONDS)))
        pool.shutdown()
        check()
        d.reject(pay[2]).andExpect(status().isOk)
        check()
        d.void(pay[0]).andExpect(status().isOk)
        check()
        d.invoiceOf(12_000, supplier = suppliers[2])
        check()
        assertTrue(c.asApp("UPDATE supplier_balance SET balance = 0") != null, "the application role cannot update the row")
    }

    @Test
    fun `TC-PAY-010-08 the aging at a past date subtracts the payments that counted then`() {
        // D is twenty days ago; the clock stays at D + 20, so every void below is dated D + 20.
        val d = desk()
        val c = d.c
        val day0 = c.today().minusDays(20)
        val supplier = c.supplier(creditDays = 0)
        val invoice = d.invoiceOf(100_000, supplier = supplier, date = day0)
        d.posted(d.body(listOf(invoice to 40_000L), supplier = supplier, date = day0.plusDays(5)))
        val voided = d.posted(d.body(listOf(invoice to 10_000L), supplier = supplier, date = day0.plusDays(10)))
        d.void(voided).andExpect(status().isOk)
        d.prepared(d.body(listOf(invoice to 20_000L), supplier = supplier, date = day0.plusDays(3)))
        val paid = d.invoiceOf(5_000, supplier = supplier, date = day0)
        d.posted(d.body(listOf(paid to 5_000L), supplier = supplier, date = day0.plusDays(2)))

        fun at(days: Long) = d.reader.get(PAYABLES, "asOf" to day0.plusDays(days).toString(), "supplierId" to supplier.toString())
        assertEquals(105_000, at(1).read<Int>("$.totals.total"))
        assertEquals(2, at(1).read<Int>("$.totals.invoiceCount"))
        assertEquals(100_000, at(4).read<Int>("$.totals.total"))
        assertEquals(1, at(4).read<Int>("$.totals.invoiceCount"), "the invoice paid in full on D + 2 is left out")
        assertEquals(60_000, at(5).read<Int>("$.totals.total"))
        assertEquals(50_000, at(12).read<Int>("$.totals.total"), "the voided payment counts at D + 12, voided after it")
        assertEquals(60_000, at(20).read<Int>("$.totals.total"), "and not at D + 20; the pending payment never counts")
        assertEquals(60_000L, c.balance(supplier))
    }

    /**
     * `purchasing.api.PayablesTotal` (slice 11a-2, for UC-REP-003's "Cuentas por pagar"): at today the stored balances (C-004), equal to
     * UC-PAY-005's total at today; at an earlier date UC-PAY-005's total at that date, to the cent, for every supplier of the company.
     */
    @Test
    fun `PayablesTotal equals UC-PAY-005's total at today and at an earlier date`() {
        val d = desk()
        val c = d.c
        val day0 = c.today().minusDays(20)
        val supplier = c.supplier(creditDays = 0)
        val invoice = d.invoiceOf(100_000, supplier = supplier, date = day0)
        d.posted(d.body(listOf(invoice to 40_000L), supplier = supplier, date = day0.plusDays(5)))
        val voided = d.posted(d.body(listOf(invoice to 10_000L), supplier = supplier, date = day0.plusDays(10)))
        d.void(voided).andExpect(status().isOk)
        d.prepared(d.body(listOf(invoice to 20_000L), supplier = supplier, date = day0.plusDays(3)))
        d.invoiceOf(30_000, date = day0.plusDays(8))
        desk().invoiceOf(999_000)

        fun aging(asOf: LocalDate): Long =
            checkNotNull(
                d.reader
                    .get(PAYABLES, "asOf" to asOf.toString())
                    .read<Any>("$.totals.total")
                    .long(),
            )

        fun total(asOf: LocalDate): PayablesAt = tenantTransaction.execute(c.tenant) { payablesTotal.at(asOf, c.today()) }

        val today = c.today()
        val now = total(today)
        assertEquals(PayablesAt(aging(today), PayablesSource.STORED), now)
        assertEquals(c.balance(supplier) + c.balance(c.supplier), now.amount)
        assertEquals(60_000L + 30_000, now.amount, "the pending payment never counts; the other company's invoice left out")
        for (days in listOf(4L, 6L, 12L)) {
            val at = day0.plusDays(days)
            assertEquals(PayablesAt(aging(at), PayablesSource.AGING), total(at), "at D + $days")
        }
        assertEquals(100_000L, total(day0.plusDays(4)).amount)
        assertEquals(50_000L + 30_000, total(day0.plusDays(12)).amount, "the payment voided after D + 12 still counts")
        assertThrows<IllegalArgumentException> { total(today.plusDays(1)) }
    }

    @Test
    fun `TC-PAY-010-09 audit event`() {
        val d = desk()
        val c = d.c
        val id = d.posted(d.body(listOf(d.invoiceOf(50_000) to 10_000L)))
        val voided = d.void(id, reason = "Cheque extraviado").andExpect(status().isOk)
        val event = auditEvents(c.tenant, "supplier_payment.void").single()
        assertEquals(UUID.fromString(id), event.entityId)
        assertEquals("INFO", event.severity)
        val after = checkNotNull(event.after)
        assertTrue(after.contains("\"reason\": \"Cheque extraviado\""), after)
        assertTrue(after.contains("\"reversal\": \"${voided.read<String>("$.reversal.number")}\""), after)
        assertTrue(after.contains("\"status\": \"ANULADO\"") && checkNotNull(event.before).contains("\"status\": \"CONTABILIZADO\""))
        val entry = d.entryOf(id)["id"]
        assertEquals(1, auditEvents(c.tenant, "journal_entry.void").count { it.entityId == entry })
        assertEquals(1, auditEvents(c.tenant, "journal_entry.post").count { it.entityId == entry })
    }

    // ---- BR-APR-007: whoever prepared the payment cannot void it ---------------------------------------------------------

    @Test
    fun `TC-PAY-010-10 whoever prepared the payment cannot void it, another person can`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(112_000)
        // One person who prepares and voids (as ADMIN does); another approves, so the payment is posted.
        val both = d.person(PAY_READ, PAY_PREPARE, PAY_VOID, INV_READ, "supplier.read", "bank.read")
        val id = d.prepare(d.body(listOf(invoice to 112_000L)), by = both).andExpect(status().isCreated).read<String>("$.id")
        d.approved(id)
        d
            .void(id, by = both)
            .refused(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("SUPPLIER_PAYMENT"))
        assertEquals("CONTABILIZADO", d.status(id))
        assertEquals(0L, d.balanceOf(invoice))
        assertEquals("POSTED", d.entryOf(id)["status"])
        assertTrue(auditEvents(c.tenant, "supplier_payment.void").isEmpty())

        // The approver, who posted its entry, is not its preparer and may void it.
        d.void(id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADO"))
        assertEquals(112_000L, d.balanceOf(invoice))
    }

    @Test
    fun `TC-PAY-010-11 the database refuses the void of a payment by whoever prepared it`() {
        val d = desk()
        val id = d.posted(d.body(listOf(d.invoiceOf(112_000) to 112_000L)))

        fun void(voider: String) =
            TestTenants.ownerAttempt(
                d.c.tenant,
                "UPDATE supplier_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = $voider, " +
                    "updated_at = now(), updated_by = $voider, version = version + 1 WHERE id = '$id'",
            )

        val refused = void("created_by")
        assertTrue(refused?.contains("whoever prepared a payment cannot void it (BR-APR-007)") == true, refused)
        assertEquals(null, void("gen_random_uuid()"), "another person's identical void passes the guard")
        assertEquals("CONTABILIZADO", d.status(id))
    }
}
