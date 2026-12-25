package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-SAL-060..067 (V344 T-REF part 5b, BR-SAL-051, BR-SAL-052): the refund that pays a customer what is owed on a credit sale. The clock
 * is noon of 2026-11-26 in Guatemala unless a test moves it; every person is invented.
 */
class CustomerRefundApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private class World(
        val r: RefundDesk,
        val d: RefundDocDesk,
    ) {
        val c = r.c

        /** A certified credit sale of 100 000 paid in full, then a credit note of [owed], all dated [date]: the customer is owed [owed]. */
        fun owedSale(
            owed: Long = 30_000,
            customer: UUID = c.credit,
            date: LocalDate = c.today(),
        ): String {
            val sale = r.receipts.sale(100_000, customer, date)
            r.receipts.recorded(r.receipts.body(listOf(sale to 100_000L), customer = customer, date = date))
            r.notes.authorized(r.requested(sale, owed, date))
            return sale
        }
    }

    private fun world(c: SalesCompany = company()): World =
        World(RefundDesk(c) { p -> signedIn(c.tenant, *p) }, RefundDocDesk(c) { p -> signedIn(c.tenant, *p) })

    private fun at(day: LocalDate) = clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    // ---- UC-SAL-063, UC-SAL-064 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-063-01 a prepared refund holds its amount and posts nothing`() {
        val w = world()
        val sale = w.owedSale()
        val answer =
            w.d
                .prepare(w.d.body(sale, 30_000))
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("PENDIENTE"))
                .andExpect(jsonPath("$.number").value("RCL-2026-000001"))
                .andExpect(jsonPath("$.amount").value(30_000))
                .andExpect(jsonPath("$.method").value("TRANSFERENCIA"))
                .andExpect(jsonPath("$.bankAccount.name").value("BI Monetaria"))
                .andExpect(jsonPath("$.payableAccount.code").value(Codes.REFUNDS_PAYABLE))
                .andExpect(jsonPath("$.entry").doesNotExist())
        val id = answer.read<String>("$.id")
        assertEquals(1L, w.d.claims(id))
        assertEquals(listOf("NOTA" to 30_000L), w.r.movements(sale).map { it.first.toString() to it.second })
        w.r.shows(sale, balance = 0, owed = 30_000)
        w.d.preparer
            .get(REFUND_PAYABLES, "saleId" to sale)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].owed").value(30_000))
            .andExpect(jsonPath("$.items[0].pending").value(30_000))
            .andExpect(jsonPath("$.items[0].available").value(0))
            .andExpect(jsonPath("$.items[0].earliestRefundDate").doesNotExist())
        w.r.invariants("prepared")
    }

    @Test
    fun `TC-SAL-064-01 another person approves it and it posts the payable to the bank`() {
        val w = world()
        val sale = w.owedSale()
        val id = w.d.prepared(sale, 30_000)
        w.d
            .approved(id)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("CONTABILIZADO"))
            .andExpect(jsonPath("$.entry.number").exists())
        assertEquals(listOf(Triple(Codes.REFUNDS_PAYABLE, 30_000L, 0L), Triple(Codes.BANK, 0L, 30_000L)), w.d.lines(id))
        assertEquals(listOf("NOTA" to 30_000L, "REEMBOLSO" to -30_000L), w.r.movements(sale).map { it.first.toString() to it.second })
        assertEquals(Triple(0L, 0L, 70_000L), w.r.figures(sale))
        assertEquals(0L, -w.r.ledger(Codes.REFUNDS_PAYABLE))
        assertEquals(0L, w.c.balance())
        w.d.preparer
            .get(REFUND_PAYABLES, "saleId" to sale)
            .andExpect(jsonPath("$.items").isEmpty)
    }

    @Test
    fun `TC-SAL-063-02 refunds of one sale never add up to more than is owed`() {
        val w = world()
        val sale = w.owedSale(30_000)
        w.d.approved(w.d.prepared(sale, 20_000))
        w.d
            .prepare(
                w.d.body(sale, 10_001),
            ).expectError(422, "SAL_REFUND_ABOVE_PAYABLE")
            .andExpect(jsonPath("$.params.available").value(10_000))
        val second = w.d.prepared(sale, 10_000)
        w.d
            .prepare(w.d.body(sale, 1))
            .expectError(422, "SAL_REFUND_ABOVE_PAYABLE")
            .andExpect(jsonPath("$.params.available").value(0))
        w.d.approved(second)
        w.d.prepare(w.d.body(sale, 1)).expectError(422, "SAL_REFUND_ABOVE_PAYABLE")
        assertEquals(2L, w.d.count())
        assertEquals(0L, -w.r.ledger(Codes.REFUNDS_PAYABLE))
    }

    @Test
    fun `TC-SAL-063-03 every fault of the body is answered at once and a sale with nothing owed takes no refund`() {
        val w = world()
        val sale = w.owedSale()
        assertEquals(
            setOf(
                "saleId" to "REQUIRED",
                "amount" to "REQUIRED",
                "refundDate" to "REQUIRED",
                "method" to "REQUIRED",
                "bankAccountId" to "REQUIRED",
                "reference" to "REQUIRED",
            ),
            w.d
                .prepare("{}")
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("method" to "NOT_ALLOWED_VALUE", "amount" to "OUT_OF_RANGE"),
            w.d
                .prepare(w.d.body(sale, 0, method = "EFECTIVO", reference = "1"))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("reference" to "INVALID_FORMAT"),
            w.d
                .prepare(w.d.body(sale, 1, method = "CHEQUE", reference = "A-12"))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("saleId" to "REFERENCE_NOT_FOUND"),
            w.d
                .prepare(w.d.body(UUID.randomUUID().toString(), 1))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("bankAccountId" to "REFERENCE_INACTIVE"),
            w.d
                .prepare(w.d.body(sale, 1, bank = w.c.closedBank))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("refundDate" to "OUT_OF_RANGE"),
            w.d
                .prepare(w.d.body(sale, 1, date = w.c.today().plusDays(1)))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        // Before the note that made the customer owed: there is no payable yet on that day.
        w.d
            .prepare(w.d.body(sale, 1, date = w.c.today().minusDays(1)))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].params.min").value(w.c.today().toString()))
        val paid = w.r.sale()
        w.r.paid(paid, 100_000)
        w.d.prepare(w.d.body(paid, 1)).expectError(422, "SAL_REFUND_ABOVE_PAYABLE")
        assertEquals(0L, w.d.count())
        assertNull(w.c.counter("RCL"))
    }

    @Test
    fun `TC-SAL-063-04 a bank reference is used once and a repeated request answers the same refund`() {
        val w = world()
        val sale = w.owedSale()
        val key = key()
        val body = w.d.body(sale, 10_000, method = "CHEQUE", reference = "000123")
        val first =
            w.d
                .prepare(body, key = key)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        assertEquals(
            first,
            w.d
                .prepare(body, key = key)
                .andExpect(status().isCreated)
                .read<String>("$.id"),
        )
        assertEquals(1L, w.d.count())
        w.d.prepare(w.d.body(sale, 10_000, method = "CHEQUE", reference = "123")).expectError(409, "TRE_REFERENCE_DUPLICATE")
        w.d.prepare(w.d.body(sale, 10_000, method = "TRANSFERENCIA", reference = "123")).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-063-05 the permissions and another company's sale`() {
        val w = world()
        val sale = w.owedSale()
        w.d.approver
            .post(REFUNDS, w.d.body(sale, 1), key())
            .expectError(403, "AUTH_FORBIDDEN")
        val blind = signedIn(w.c.tenant, REFUND_READ, REFUND_PREPARE, SALE_READ)
        blind.post(REFUNDS, w.d.body(sale, 1), key()).expectError(403, "AUTH_FORBIDDEN")
        val id = w.d.prepared(sale, 30_000)
        w.d.preparer
            .post("$REFUNDS/$id/approve", "{}", ifMatch(1))
            .expectError(403, "AUTH_FORBIDDEN")
        w.d.accountant
            .get("$REFUNDS/$id")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bankAccount").doesNotExist())
        val other = world()
        other.d.approver
            .get("$REFUNDS/$id")
            .expectError(404, "RESOURCE_NOT_FOUND")
        other.d.approver
            .post("$REFUNDS/$id/approve", "{}", ifMatch(1))
            .expectError(404, "RESOURCE_NOT_FOUND")
        other.d.approver
            .post("$REFUNDS/$id/void", """{"reason":"x"}""", ifMatch(1))
            .expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(
            setOf("saleId" to "REFERENCE_NOT_FOUND"),
            other.d
                .prepare(other.d.body(sale, 1))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        other.d.approver
            .get(REFUNDS)
            .andExpect(jsonPath("$.items").isEmpty)
        other.d.approver
            .get(REFUND_PAYABLES)
            .andExpect(jsonPath("$.items").isEmpty)
    }

    @Test
    fun `TC-SAL-064-02 neither its preparer nor who confirmed its cheque approves it, ADMIN included`() {
        val w = world()
        val sale = w.r.sale()
        val cheque = w.r.returns.cheque(listOf(sale to 100_000))
        w.r.noted(sale, 30_000)
        // Nothing counts until treasury confirms the cheque.
        w.d
            .prepare(w.d.body(sale, 30_000))
            .expectError(409, "SAL_REFUND_CHEQUE_UNCONFIRMED")
            .andExpect(jsonPath("$.params.available").value(0))
            .andExpect(jsonPath("$.params.receipts[0]").exists())
        w.d.confirmer
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${w.c.today()}"}""", ifMatch(w.r.returns.version(cheque)))
            .andExpect(status().isOk)
        val byAdmin = w.d.prepared(sale, 10_000, by = w.d.admin)
        w.d
            .approve(
                byAdmin,
                w.d.admin,
            ).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        w.d.reject(byAdmin, w.d.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        w.d
            .approve(byAdmin, w.d.confirmer)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("CONFIRMER"))
        w.d.view(byAdmin, w.d.confirmer).andExpect(jsonPath("$.barred.role").value("CONFIRMER"))
        w.d.view(byAdmin, w.d.admin).andExpect(jsonPath("$.barred.role").value("SUBMITTER"))
        w.d.view(byAdmin).andExpect(jsonPath("$.barred").doesNotExist())
        w.d.confirmer
            .get(REFUNDS)
            .andExpect(jsonPath("$.items[0].barred.role").value("CONFIRMER"))
        // The confirmer may still reject (V344:Q3h bars the approval), and another approves.
        val second = w.d.prepared(sale, 10_000)
        w.d.approved(second)
        w.d.reject(byAdmin, w.d.confirmer).andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-064-03 a stale version, a second approval and two approvals at once`() {
        val w = world()
        val sale = w.owedSale()
        val id = w.d.prepared(sale, 30_000)
        w.d.approve(id, version = 2).expectError(412, "VERSION_CONFLICT")
        w.d.approver
            .post("$REFUNDS/$id/approve", "{}")
            .expectError(428, "VERSION_REQUIRED")
        val other = signedIn(w.c.tenant, REFUND_READ, REFUND_APPROVE)
        other.get("$REFUNDS/$id")
        w.d.approver.get("$REFUNDS/$id")
        val answers =
            w.r.receipts.concurrently(
                { w.d.approve(id, w.d.approver, version = 1) },
                { w.d.approve(id, other, version = 1) },
            )
        assertEquals(listOf(200, 409), answers.map { it.andReturn().response.status }.sorted())
        w.d
            .approve(id)
            .expectError(409, "SAL_REFUND_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("CONTABILIZADO"))
        w.d.reject(id).expectError(409, "SAL_REFUND_STATUS_INVALID")
        w.d.withdraw(id).expectError(409, "SAL_REFUND_STATUS_INVALID")
        assertEquals(
            1L,
            w.c
                .query("SELECT count(*) AS n FROM journal_entry WHERE document_type = 'CUSTOMER_REFUND'")
                .single()["n"]
                .long(),
        )
    }

    @Test
    fun `TC-SAL-063-06 two refunds prepared at once that together exceed what is owed, one is refused`() {
        val w = world()
        val sale = w.owedSale(30_000)
        val one = w.d.body(sale, 20_000)
        val two = w.d.body(sale, 20_000)
        w.d.preparer.get(REFUNDS)
        w.d.admin.get(REFUNDS)
        val answers = w.r.receipts.concurrently({ w.d.prepare(one, w.d.preparer) }, { w.d.prepare(two, w.d.admin) })
        assertEquals(listOf(201, 422), answers.map { it.andReturn().response.status }.sorted())
        assertEquals(1L, w.d.count())
    }

    @Test
    fun `TC-SAL-064-04 a returned cheque is recorded whatever refund is pending, and the approval is refused`() {
        val w = world()
        val sale = w.r.sale()
        val cheque = w.r.returns.cheque(listOf(sale to 100_000))
        w.r.noted(sale, 30_000)
        w.d.confirmer
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${w.c.today()}"}""", ifMatch(w.r.returns.version(cheque)))
            .andExpect(status().isOk)
        val id = w.d.prepared(sale, 30_000)
        w.r.returns.returned(cheque)
        w.r.shows(sale, balance = 70_000, owed = 0)
        w.d
            .approve(id)
            .expectError(422, "SAL_REFUND_ABOVE_PAYABLE")
            .andExpect(jsonPath("$.params.available").value(0))
        assertEquals("PENDIENTE", w.d.status(id))
        w.d.reject(id).andExpect(status().isOk)
        w.r.invariants("after the return and the rejection")
    }

    @Test
    fun `TC-SAL-064-05 no refund is prepared or approved while a note of the sale waits for the certifier`() {
        val w = world()
        val sale = w.owedSale(20_000)
        val id = w.d.prepared(sale, 20_000)
        mode(SimulatedMode.UNREACHABLE)
        val waiting = w.r.requested(sale, 10_000)
        w.r.notes
            .authorize(waiting)
            .andExpect(status().isOk)
        assertEquals("PENDIENTE", w.r.notes.felStatus(waiting))
        w.d
            .approve(id)
            .expectError(409, "SAL_REFUND_NOTE_PENDING")
            .andExpect(jsonPath("$.params.notes[0]").exists())
        w.d.prepare(w.d.body(sale, 1)).expectError(409, "SAL_REFUND_NOTE_PENDING")
        w.d.preparer
            .get(REFUND_PAYABLES, "saleId" to sale)
            .andExpect(jsonPath("$.items[0].pendingNotes[0]").exists())
        certifier.ready()
        runWorkerFor(w.c)
        w.d.approved(id)
        w.r.invariants("certified and approved")
    }

    @Test
    fun `TC-SAL-064-06 a refund dated in a closed month posts today`() {
        var w = world()
        at(day(1))
        w = world(w.c)
        val sale = w.owedSale()
        val id = w.d.prepared(sale, 30_000, date = day(2).minusDays(1))
        at(LocalDate.of(2026, 12, 3))
        w = world(w.c)
        w.c.closePeriod(2026, 11)
        w.d.approved(id).andExpect(jsonPath("$.refundDate").value(day(1).toString()))
        val entry = w.c.query("SELECT entry_date, document_date FROM journal_entry WHERE document_type = 'CUSTOMER_REFUND'").single()
        assertEquals("2026-12-03", entry["entry_date"].toString())
        assertEquals(day(1).toString(), entry["document_date"].toString())
        w.r.invariants("posted in the current month")
    }

    @Test
    fun `TC-SAL-064-07 a bank account deactivated since the preparation is refused at the approval`() {
        val w = world()
        val sale = w.owedSale()
        val id = w.d.prepared(sale, 30_000)
        w.c.owner("UPDATE bank_account SET active = false, version = version + 1 WHERE id = '${w.c.bank}'")
        assertEquals(
            setOf("bankAccountId" to "REFERENCE_INACTIVE"),
            w.d
                .approve(id)
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals("PENDIENTE", w.d.status(id))
    }

    // ---- UC-SAL-065, UC-SAL-066 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-065-01 a rejection frees the amount and the reference`() {
        val w = world()
        val sale = w.owedSale()
        val id = w.d.prepare(w.d.body(sale, 30_000, method = "CHEQUE", reference = "555")).read<String>("$.id")
        assertEquals(
            setOf("reason" to "REQUIRED"),
            w.d.approver
                .post("$REFUNDS/$id/reject", "{}", ifMatch(1))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        w.d
            .reject(id)
            .andExpect(jsonPath("$.status").value("RECHAZADO"))
            .andExpect(jsonPath("$.round.reason").value("No corresponde"))
        assertEquals(0L, w.d.claims(id))
        w.d.prepare(w.d.body(sale, 30_000, method = "CHEQUE", reference = "555")).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-066-01 only its preparer withdraws a pending refund`() {
        val w = world()
        val sale = w.owedSale()
        val id = w.d.prepared(sale, 30_000)
        w.d.admin
            .post("$REFUNDS/$id/withdraw", "{}", ifMatch(1))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.reason").value("NOT_REQUESTER"))
        w.d
            .withdraw(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("RETIRADO"))
        assertEquals(0L, w.d.claims(id))
        w.d.prepared(sale, 30_000)
    }

    // ---- UC-SAL-067 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-067-01 a third person voids it, the payable is owed again and a transfer frees its reference`() {
        val w = world()
        val sale = w.owedSale()
        val id = w.d.prepare(w.d.body(sale, 30_000, reference = "TRF-9"), w.d.admin).read<String>("$.id")
        w.d.approved(id)
        w.d.void(id, w.d.admin).expectError(422, "JRN_VOID_BY_AUTHOR")
        w.d.void(id, w.d.approver).expectError(422, "JRN_VOID_BY_AUTHOR")
        w.d.void(id, version = 1).expectError(412, "VERSION_CONFLICT")
        w.d
            .void(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ANULADO"))
            .andExpect(jsonPath("$.reversal.number").exists())
        w.r.shows(sale, balance = 0, owed = 30_000)
        assertEquals(30_000L, -w.r.ledger(Codes.REFUNDS_PAYABLE))
        assertEquals(0L, w.r.ledger(Codes.BANK))
        assertEquals(0L, w.d.claims(id))
        assertEquals(
            listOf("NOTA" to 30_000L, "REEMBOLSO" to -30_000L, "REEMBOLSO_ANULADO" to 30_000L),
            w.r.movements(sale).map { it.first.toString() to it.second },
        )
        w.d.void(id).expectError(409, "SAL_REFUND_STATUS_INVALID")
        w.d.prepare(w.d.body(sale, 30_000, reference = "TRF-9")).andExpect(status().isCreated)
        w.r.invariants("voided")
    }

    @Test
    fun `TC-SAL-067-02 a voided cheque keeps its number`() {
        val w = world()
        val sale = w.owedSale()
        val id = w.d.prepare(w.d.body(sale, 30_000, method = "CHEQUE", reference = "777")).read<String>("$.id")
        w.d.approved(id)
        w.d.void(id).andExpect(status().isOk)
        assertEquals(1L, w.d.claims(id))
        w.d.prepare(w.d.body(sale, 30_000, method = "CHEQUE", reference = "0777")).expectError(409, "TRE_REFERENCE_DUPLICATE")
    }

    @Test
    fun `TC-SAL-067-03 voiding a refund after the cheque bounced moves the payable back to the invoice`() {
        val w = world()
        val sale = w.r.sale()
        val cheque = w.r.returns.cheque(listOf(sale to 100_000))
        w.r.noted(sale, 30_000)
        w.d.confirmer
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${w.c.today()}"}""", ifMatch(w.r.returns.version(cheque)))
            .andExpect(status().isOk)
        val id = w.d.prepared(sale, 30_000)
        w.d.approved(id)
        // The return is recorded with a posted refund, which stays paid: the customer owes the whole sale again.
        w.r.returns.returned(cheque)
        w.r.shows(sale, balance = 100_000, owed = 0)
        w.r.invariants("returned after the refund")
        w.d.void(id).andExpect(status().isOk)
        w.r.shows(sale, balance = 70_000, owed = 0)
        assertEquals(0L, -w.r.ledger(Codes.REFUNDS_PAYABLE))
        w.r.invariants("voided after the return")
    }

    @Test
    fun `TC-SAL-029-40 after a refund and the cheque's return, an abono stops at what the notes leave of the total`() {
        val w = world()
        val sale = w.r.sale()
        val cheque = w.r.returns.cheque(listOf(sale to 100_000))
        w.r.noted(sale, 30_000)
        w.d.confirmer
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${w.c.today()}"}""", ifMatch(w.r.returns.version(cheque)))
            .andExpect(status().isOk)
        w.d.approved(w.d.prepared(sale, 30_000))
        w.r.returns.returned(cheque)
        // The customer owes the whole invoice again, 30 000 of it because they were refunded: only money pays that part.
        w.r.shows(sale, balance = 100_000, owed = 0)
        val body =
            w.r.abonos.body(
                "ABONO",
                70_001,
                customer = w.c.credit,
                date = w.c.today(),
                applications = w.r.abonos.applications(Triple(sale, false, 70_001L)),
            )
        w.r.abonos
            .request(body)
            .expectError(422, "SAL_CUSTOMER_NOTE_ABOVE_BALANCE")
            .andExpect(jsonPath("$.params.balance").value(70_000))
        w.r.abono(sale, 70_000)
        w.r.paid(sale, 30_000)
        w.r.shows(sale, balance = 0, owed = 0)
        w.r.invariants("abono and receipt after a refund and a return")
    }

    @Test
    fun `TC-SAL-009-40 after a refund and the cheque's return, a withholding stops at what the notes leave of the total`() {
        val w = world()
        w.c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val agent = w.c.customer()
        w.c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$agent'")
        val sale = w.r.sale(customer = agent)

        fun receipt(
            form: String,
            application: String,
            money: Long,
        ): String = """{"customerId":"$agent","receiptDate":"${w.c.today()}",$form,"amount":$money,"applications":[$application]}"""

        fun withholding(
            amount: Long,
            withheld: Long,
        ): String =
            """{"saleId":"$sale","amount":$amount,"vatWithheld":{"amount":$withheld,"certificateNumber":"CR-1",""" +
                """"certificateDate":"${w.c.today()}"}}"""
        val cheque =
            w.r.receipts.recorded(
                receipt(
                    """"form":"CHEQUE","bankAccountId":"${w.c.bank}","reference":"CHQ-777002"""",
                    """{"saleId":"$sale","amount":100000}""",
                    100_000,
                ),
            )
        w.r.noted(sale, 99_000)
        w.d.confirmer
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${w.c.today()}"}""", ifMatch(w.r.returns.version(cheque)))
            .andExpect(status().isOk)
        w.d.approved(w.d.prepared(sale, 99_000))
        w.r.returns.returned(cheque)
        w.r.shows(sale, balance = 100_000, owed = 0)
        val cash = """"form":"EFECTIVO","branchId":"${w.c.b1}""""
        // Above the balance, the refusal names the balance; above the room the note leaves, the withholding's field names the room.
        w.r.receipts
            .record(receipt(cash, withholding(100_001, 1_001), 99_000))
            .expectError(422, "SAL_RECEIPT_ABOVE_BALANCE")
            .andExpect(jsonPath("$.params.balance").value(100_000))
        w.r.receipts
            .record(receipt(cash, withholding(100_000, 1_001), 98_999))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("applications[0].vatWithheld.amount"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value(1_000))
        w.r.receipts.recorded(receipt(cash, withholding(100_000, 1_000), 99_000))
        w.r.shows(sale, balance = 0, owed = 0)
        w.r.invariants("withholding after a refund and a return")
    }

    // ---- BR-SAL-052, the holds ----------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-010-30 a receipt is not voided while a refund of its sale lives, pending or posted`() {
        val w = world()
        val sale = w.r.sale()
        val receipt = w.r.paid(sale, 100_000)
        w.r.noted(sale, 30_000)
        val id = w.d.prepared(sale, 30_000)
        val refused =
            w.r.receipts
                .void(receipt, version = w.r.returns.version(receipt))
                .expectError(409, "SAL_HAS_REFUNDS")
        refused.andExpect(jsonPath("$.params.refunds[0]").value("RCL-2026-000001"))
        w.d.approved(id)
        w.r.receipts
            .void(receipt, version = w.r.returns.version(receipt))
            .expectError(409, "SAL_HAS_REFUNDS")
        w.d.void(id).andExpect(status().isOk)
        w.r.receipts
            .void(receipt, version = w.r.returns.version(receipt))
            .andExpect(status().isOk)
        w.r.invariants("voided once the refund is gone")
    }

    @Test
    fun `TC-SAL-010-31 a rejected or withdrawn refund holds nothing`() {
        val w = world()
        val sale = w.r.sale()
        val receipt = w.r.paid(sale, 100_000)
        w.r.noted(sale, 30_000)
        w.d.reject(w.d.prepared(sale, 30_000)).andExpect(status().isOk)
        w.d.withdraw(w.d.prepared(sale, 30_000)).andExpect(status().isOk)
        w.r.receipts
            .void(receipt, version = w.r.returns.version(receipt))
            .andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-069-20 a cheque's confirmation is not removed while a refund of its sale lives`() {
        val w = world()
        val sale = w.r.sale()
        val cheque = w.r.returns.cheque(listOf(sale to 100_000))
        w.r.noted(sale, 30_000)
        w.d.confirmer
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${w.c.today()}"}""", ifMatch(w.r.returns.version(cheque)))
            .andExpect(status().isOk)
        val id = w.d.prepared(sale, 30_000)

        fun unconfirm() = w.d.confirmer.post("$RECEIPTS/$cheque/unconfirm-cheque", null, ifMatch(w.r.returns.version(cheque)))
        unconfirm().expectError(409, "SAL_HAS_REFUNDS")
        w.d.withdraw(id).andExpect(status().isOk)
        unconfirm().andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-033-20 an abono is not voided while a refund of its sale lives`() {
        val w = world()
        val sale = w.r.sale()
        w.r.paid(sale, 70_000)
        val abono = w.r.abono(sale, 30_000)
        w.r.noted(sale, 30_000)
        val id = w.d.prepared(sale, 30_000)
        w.r.abonos
            .void(abono)
            .expectError(409, "SAL_HAS_REFUNDS")
        w.d.reject(id).andExpect(status().isOk)
        w.r.abonos
            .void(abono)
            .andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-041-30 a credit note is not cancelled while a refund of its sale lives`() {
        val w = world()
        val sale = w.r.sale()
        w.r.paid(sale, 100_000)
        val note = w.r.noted(sale, 30_000)
        val refund = w.d.prepared(sale, 30_000)
        w.r.notes
            .void(note)
            .expectError(409, "SAL_HAS_REFUNDS")
        assertEquals("CERTIFICADO", w.r.notes.felStatus(note))
        // Once the refund is refused, the note is free again.
        w.d.reject(refund).andExpect(status().isOk)
        w.r.notes
            .void(note)
            .andExpect(status().isOk)
        assertEquals("ANULADO", w.r.notes.felStatus(note))
    }

    // ---- the return with something owed, dated in a closed month (BR-SAL-052, the case stage 4 left open) ---------------------------

    private fun bouncedInClosedMonth(refund: (World, String) -> Unit): World {
        val first = world()
        at(day(3))
        var w = world(first.c)
        val sale = w.r.sale()
        val cheque = w.r.returns.cheque(listOf(sale to 100_000))
        w.d.confirmer
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${w.c.today()}"}""", ifMatch(w.r.returns.version(cheque)))
            .andExpect(status().isOk)
        w.r.noted(sale, 30_000)
        refund(w, sale)
        at(LocalDate.of(2026, 12, 3))
        w = world(w.c)
        w.c.closePeriod(2026, 11)
        // A return taken from a bank line stays in the line's month, so a closed one refuses it (BR-TRE-015, UC-SAL-011 E9): that is the
        // ledger's refusal, whatever refund stands. Recorded by hand it is dated today, and nothing about the refund holds it.
        w.r.returnedOn(cheque, day(4)).expectError(409, "JRN_PERIOD_CLOSED")
        w.r.returns.returned(cheque)
        assertEquals("DEVUELTO", w.r.returns.status(cheque))
        return w
    }

    /** The entry date and the document date of each transfer between the payable and the receivable. */
    private fun transfers(w: World): List<Pair<String, String>> =
        w.c
            .query(
                "SELECT entry_date, document_date FROM journal_entry WHERE document_type = 'CUSTOMER_REFUND_TRANSFER' ORDER BY number",
            ).map { it["entry_date"].toString() to it["document_date"].toString() }

    @Test
    fun `TC-SAL-011-40 a cheque of a closed month returned with something owed is recorded and its transfer posts today`() {
        val w = bouncedInClosedMonth { _, _ -> }
        assertEquals(listOf("2026-12-03"), transfers(w).map { it.first })
        assertEquals(0L, -w.r.ledger(Codes.REFUNDS_PAYABLE))
        w.r.invariants("returned in a closed month")
    }

    @Test
    fun `TC-SAL-011-41 the same with a refund pending`() {
        val w = bouncedInClosedMonth { world, sale -> world.d.prepared(sale, 30_000) }
        assertEquals(listOf("2026-12-03"), transfers(w).map { it.first })
        w.r.invariants("returned with a refund pending")
    }

    @Test
    fun `TC-SAL-011-42 the same with a refund posted for part of what is owed`() {
        val w = bouncedInClosedMonth { world, sale -> world.d.approved(world.d.prepared(sale, 20_000)) }
        assertEquals(listOf("2026-12-03"), transfers(w).map { it.first })
        assertEquals(0L, -w.r.ledger(Codes.REFUNDS_PAYABLE))
        w.r.invariants("returned with a refund posted")
    }

    // ---- UC-SAL-060..062 ----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-060-01 the list's default order, its filters and its refused sort`() {
        val w = world()
        val sale = w.owedSale(date = day(23))
        val older = w.d.prepared(sale, 1_000, date = day(23))
        val tie1 = w.d.prepared(sale, 2_000)
        val tie2 = w.d.prepared(sale, 3_000)

        fun ids(result: ResultActions): List<String> = result.andExpect(status().isOk).read("$.items[*].id")
        assertEquals(listOf(tie2, tie1, older), ids(w.d.approver.get(REFUNDS)))
        assertEquals(listOf(older, tie1, tie2), ids(w.d.approver.get(REFUNDS, "sort" to "amount")))
        assertEquals(listOf(older), ids(w.d.approver.get(REFUNDS, "to" to day(23).toString())))
        assertEquals(listOf(tie2), ids(w.d.approver.get(REFUNDS, "q" to "000003")))
        w.d.approved(older)
        assertEquals(listOf(older), ids(w.d.approver.get(REFUNDS, "status" to "CONTABILIZADO")))
        assertEquals(listOf(tie2, tie1), ids(w.d.approver.get(REFUNDS, "status" to "PENDIENTE")))
        assertEquals(3, ids(w.d.approver.get(REFUNDS, "saleId" to sale)).size)
        assertEquals(3, ids(w.d.approver.get(REFUNDS, "customerId" to w.c.credit.toString())).size)
        w.d.approver
            .get(REFUNDS, "sort" to "status")
            .expectError(400, "SORT_FIELD_INVALID")
        w.d.approver
            .get(REFUNDS, "status" to "X")
            .expectError(400, "QUERY_PARAM_INVALID")
        signedIn(w.c.tenant, SALE_READ).get(REFUNDS).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-SAL-062-01 what is owed, sale by sale, with what a new refund may pay`() {
        val w = world()
        val first = w.owedSale(10_000, date = day(23))
        val second = w.owedSale(20_000, w.c.customer())
        w.d.prepared(second, 5_000)
        val answer =
            w.d.preparer
                .get(REFUND_PAYABLES)
                .andExpect(status().isOk)
        assertEquals(listOf(first, second), answer.read<List<String>>("$.items[*].sale.id"))
        answer
            .andExpect(jsonPath("$.items[0].available").value(10_000))
            .andExpect(jsonPath("$.items[0].earliestRefundDate").value(day(23).toString()))
            .andExpect(jsonPath("$.items[1].owed").value(20_000))
            .andExpect(jsonPath("$.items[1].pending").value(5_000))
            .andExpect(jsonPath("$.items[1].available").value(15_000))
        assertEquals(
            listOf(second, first),
            w.d.preparer
                .get(REFUND_PAYABLES, "sort" to "-owed")
                .read<List<String>>("$.items[*].sale.id"),
        )
        w.d.preparer
            .get(REFUND_PAYABLES, "sort" to "total")
            .expectError(400, "SORT_FIELD_INVALID")
    }

    @Test
    fun `TC-SAL-061-01 a refund shows who prepared and who decided it`() {
        val w = world()
        val sale = w.owedSale()
        val id = w.d.prepared(sale, 30_000)
        val answer = w.d.view(id).andExpect(status().isOk)
        assertNotNull(answer.read<String>("$.round.requestedBy.id"))
        answer.andExpect(jsonPath("$.round.decidedBy").doesNotExist()).andExpect(jsonPath("$.sale.balance").value(0))
        w.d.approved(id)
        assertTrue(
            w.d
                .view(id)
                .read<String>("$.round.decidedBy.id")
                .isNotEmpty(),
        )
        w.d.view(UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
    }
}
