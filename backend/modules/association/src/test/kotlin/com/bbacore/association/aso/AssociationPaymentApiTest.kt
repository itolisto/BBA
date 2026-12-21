package com.bbacore.association.aso

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.util.UUID

/**
 * UC-ASO-069 and UC-ASO-070 (T-ASOC S5 stage 2, ADR-0030; BR-ASO-022, BR-ASO-023, BR-APR-007): a manual payment (an instalment, a
 * recovery, an extra capital payment) and its void. The loans are `VIGENTE` through the real disbursement; the plan is the exact engine's
 * (1,200,000 in 12 equal-capital instalments at 12 % a year: each instalment 100,000 of capital and 1 % of the balance as interest).
 */
internal class AssociationPaymentApiTest : AssociationCollectionsApiBase() {
    private val payCode = AsoPermissions.PAYMENT_CREATE
    private val voidCode = AsoPermissions.PAYMENT_VOID

    @Test
    fun `TC-ASO-069-01 an instalment in full`() {
        val org = Org()
        val loan = org.live()
        val first = loan.plan[0]
        val answer = org.pay(loan, org.operator, org.paymentBody(amount = first.payment)).created()
        assertTrue(answer.read<String>("$.number").matches(Regex("CB-[0-9]{4}-[0-9]{6}")))
        assertEquals("CUOTA", answer.read<String>("$.kind"))
        assertEquals(1, answer.read<Int>("$.seq"))
        assertEquals(1, answer.read<Int>("$.instalment"))
        assertEquals(first.interest.toInt(), answer.read<Int>("$.interest"))
        assertEquals(first.capital.toInt(), answer.read<Int>("$.capital"))
        assertEquals(first.payment.toInt(), answer.read<Int>("$.planned"))
        assertEquals("REGISTRADO", answer.read<String>("$.status"))
        assertEquals((loan.amount - first.capital).toInt(), answer.read<Int>("$.standing.balanceAfter"))
        assertEquals(loan.amount.toInt(), answer.read<Int>("$.standing.balanceBefore"))
        assertEquals(1, answer.read<Int>("$.loan.paymentsApplied"))
        assertEquals(1, answer.read<Int>("$.loan.instalmentsTaken"))
        assertEquals(0, answer.read<Int>("$.loan.interestDue"))
        assertEquals(0, answer.read<Int>("$.loan.arrears"))
        assertNull(answer.read<Any?>("$.revision"))
        val id = answer.read<String>("$.id")
        answer
            .andExpect(header().string("Location", "$base/payments/$id"))
            .andExpect(header().string("ETag", "\"${answer.read<Int>("$.loan.version")}\""))
        val row = org.loanRow(loan)
        assertEquals(loan.amount - first.capital, row["balance"])
        assertEquals(1, row["payments_applied"])
        assertEquals(1, row["instalments_taken"])
        // The original plan is untouched and nothing is posted.
        assertEquals(
            loan.plan.map { it.payment },
            org
                .query(
                    "SELECT payment FROM association_loan_instalment WHERE loan_id = ?::uuid ORDER BY number",
                    loan.id,
                ).map { it["payment"] },
        )
        assertNull(org.query("SELECT entry_id FROM association_loan_payment WHERE id = ?::uuid", id).single()["entry_id"])
        assertEquals(0L, org.count("SELECT count(*) FROM journal_entry WHERE document_id = '$id'"))
        val audit = auditEvents(org.tenant, "association_payment.create").single()
        assertEquals("INFO", audit.severity)
        assertTrue(audit.after!!.contains(answer.read<String>("$.number")))
        val log = org.logs("association_payment.create").single()
        assertEquals(false, log["flag"])
    }

    @Test
    fun `TC-ASO-069-02 less than the instalment needs its reason and more is refused`() {
        val org = Org()
        val loan = org.live()
        val planned = loan.plan[0].payment
        val ok = org.pay(loan, org.operator, org.paymentBody(amount = 80_000, reason = "Descuento parcial")).created()
        // Interest first (12,000), then capital; the rest of the instalment's capital is owed.
        assertEquals(12_000, ok.read<Int>("$.interest"))
        assertEquals(68_000, ok.read<Int>("$.capital"))
        assertEquals(0, ok.read<Int>("$.loan.interestDue"))
        assertEquals(32_000, ok.read<Int>("$.loan.arrears"))
        assertEquals(1_132_000, ok.read<Int>("$.loan.balance"))
        assertEquals("Descuento parcial", ok.read<String>("$.reason"))
        assertEquals(true, org.logs("association_payment.create").single()["flag"])
        org
            .pay(loan, org.operator, org.paymentBody(amount = 50_000))
            .code(422, "ASO_PAYMENT_DIFFERENCE_REASON")
            .andExpect(jsonPath("$.params.planned").value(111_000))
        org
            .pay(loan, org.operator, org.paymentBody(amount = 111_001))
            .code(422, "ASO_PAYMENT_OVER_PLANNED")
            .andExpect(jsonPath("$.params.max").value(111_000))
        assertEquals(112_000L, planned)
    }

    @Test
    fun `TC-ASO-069-03 a payment of less than the interest`() {
        val org = Org()
        val loan = org.live()
        val first = org.pay(loan, org.operator, org.paymentBody(amount = 10_000, reason = "Solo intereses parciales")).created()
        assertEquals(10_000, first.read<Int>("$.interest"))
        assertEquals(0, first.read<Int>("$.capital"))
        assertEquals(2_000, first.read<Int>("$.loan.interestDue"))
        assertEquals(102_000, first.read<Int>("$.loan.arrears"))
        val recovery = org.pay(loan, org.operator, org.paymentBody("RECUPERACION", 2_000)).created()
        assertEquals(2_000, recovery.read<Int>("$.interest"))
        assertEquals(0, recovery.read<Int>("$.loan.interestDue"))
        assertEquals(100_000, recovery.read<Int>("$.loan.arrears"))
        assertNull(recovery.read<Any?>("$.reason"))
        // A reason sent with a recovery is refused (UC-ASO-069 E3).
        fieldCode(
            org.pay(loan, org.operator, org.paymentBody("RECUPERACION", 1_000, reason = "Pago parcial de la mora")),
            "reason",
            "NOT_ALLOWED_VALUE",
        )
        // The next instalment is the plan's, not higher: no penalty anywhere.
        val next = org.pay(loan, org.operator, org.paymentBody(amount = 111_000)).created()
        assertEquals(111_000, next.read<Int>("$.planned"))
        assertEquals(2, next.read<Int>("$.instalment"))
        assertEquals(100_000, next.read<Int>("$.loan.arrears"))
    }

    @Test
    fun `TC-ASO-069-04 recovery of arrears`() {
        val org = Org()
        val loan = org.live()
        org.pay(loan, org.operator, org.paymentBody(amount = 80_000, reason = "Descuento parcial")).created()
        val ok = org.pay(loan, org.operator, org.paymentBody("RECUPERACION", 10_000)).created()
        assertEquals(0, ok.read<Int>("$.interest"))
        assertEquals(10_000, ok.read<Int>("$.capital"))
        assertEquals(22_000, ok.read<Int>("$.loan.arrears"))
        assertEquals(32_000, ok.read<Int>("$.planned"))
        org
            .pay(loan, org.operator, org.paymentBody("RECUPERACION", 22_001))
            .code(422, "ASO_PAYMENT_OVER_PLANNED")
            .andExpect(jsonPath("$.params.max").value(22_000))
        val clean = org.live()
        org
            .pay(clean, org.operator, org.paymentBody("RECUPERACION", 1_000))
            .code(422, "ASO_PAYMENT_KIND_INVALID")
            .andExpect(jsonPath("$.params.reason").value("NO_ARREARS"))
            .andExpect(jsonPath("$.params.kind").value("RECUPERACION"))
    }

    @Test
    fun `TC-ASO-069-05 an extra payment shortens the plan and the original stays`() {
        val org = Org()
        val loan = org.live()
        for (instalment in loan.plan.take(3)) org.record(loan, org.operator, instalment.payment)
        val answer = org.pay(loan, org.operator, org.paymentBody("ABONO_CAPITAL", 300_000)).created()
        assertEquals(0, answer.read<Int>("$.interest"))
        assertEquals(300_000, answer.read<Int>("$.capital"))
        assertEquals(600_000, answer.read<Int>("$.loan.balance"))
        assertEquals(3, answer.read<Int>("$.loan.instalmentsTaken"))
        assertEquals(0, answer.read<Int>("$.planned"))
        val rows = answer.read<List<Map<String, Any?>>>("$.revision.instalments")
        // The instalment is kept (100,000 of capital and the interest) and the plan ends at the ninth instalment, not the twelfth.
        assertEquals(listOf(4, 5, 6, 7, 8, 9), rows.map { it["number"] })
        assertEquals(loan.plan[3].dueOn.toString(), rows.first()["dueOn"])
        assertEquals(600_000, rows.first()["opening"])
        assertEquals(0, rows.last()["closing"])
        assertEquals(
            loan.plan.map { it.payment },
            org
                .query(
                    "SELECT payment FROM association_loan_instalment WHERE loan_id = ?::uuid ORDER BY number",
                    loan.id,
                ).map { it["payment"] },
        )
        assertEquals(6L, org.count("SELECT count(*) FROM association_loan_plan_revision WHERE loan_id = '${loan.id}'"))
        // The next instalment is the revised one.
        val next = org.pay(loan, org.operator, org.paymentBody(amount = 106_000)).created()
        assertEquals(4, next.read<Int>("$.instalment"))
        assertEquals(6_000, next.read<Int>("$.interest"))
    }

    @Test
    fun `TC-ASO-069-05 a second extra payment builds on the live revised plan, and the next instalment is the revised one`() {
        val org = Org()
        val loan = org.live()
        for (instalment in loan.plan.take(3)) org.record(loan, org.operator, instalment.payment)
        org.record(loan, org.operator, 300_000, kind = "ABONO_CAPITAL")
        // The fourth instalment is the revised one (6,000 of interest on 600,000), not the original's 9,000 on 900,000.
        val fourth = org.pay(loan, org.operator, org.paymentBody(amount = 106_000)).created()
        assertEquals(4, fourth.read<Int>("$.instalment"))
        assertEquals(6_000, fourth.read<Int>("$.interest"))
        assertEquals(500_000, fourth.read<Int>("$.loan.balance"))
        // The second extra starts from the live plan: instalments 5 to 8 over 400,000, 4,000 of interest in the first.
        val second = org.pay(loan, org.operator, org.paymentBody("ABONO_CAPITAL", 100_000)).created()
        val rows = second.read<List<Map<String, Any?>>>("$.revision.instalments")
        assertEquals(listOf(5, 6, 7, 8), rows.map { it["number"] })
        assertEquals(400_000, rows.first()["opening"])
        assertEquals(4_000, rows.first()["interest"])
        assertEquals(0, rows.last()["closing"])
        val fifth = org.pay(loan, org.operator, org.paymentBody(amount = 104_000)).created()
        assertEquals(5, fifth.read<Int>("$.instalment"))
        assertEquals(4_000, fifth.read<Int>("$.interest"))
    }

    @Test
    fun `TC-ASO-069-06 an extra payment and the interest due`() {
        val org = Org()
        val owing = org.live()
        org.pay(owing, org.operator, org.paymentBody(amount = 10_000, reason = "Solo intereses parciales")).created()
        org
            .pay(owing, org.operator, org.paymentBody("ABONO_CAPITAL", 1_200_000))
            .code(422, "ASO_INTEREST_DUE_FIRST")
            .andExpect(jsonPath("$.params.interestDue").value(2_000))
        org
            .pay(owing, org.operator, org.paymentBody("ABONO_CAPITAL", 1_200_001))
            .code(422, "ASO_PAYMENT_OVER_PLANNED")
            .andExpect(jsonPath("$.params.max").value(1_200_000))
        val almost = org.pay(owing, org.operator, org.paymentBody("ABONO_CAPITAL", 1_199_999)).created()
        assertEquals(1, almost.read<Int>("$.loan.balance"))
        assertEquals("VIGENTE", almost.read<String>("$.loan.status"))
        val clean = org.live()
        val settled = org.pay(clean, org.operator, org.paymentBody("ABONO_CAPITAL", 1_200_000)).created()
        assertEquals("PAGADO", settled.read<String>("$.loan.status"))
        assertEquals(0, settled.read<Int>("$.loan.balance"))
        assertEquals(0, settled.read<Int>("$.loan.interestDue"))
        assertEquals("PAGADO", org.loanRow(clean)["status"])
        org
            .pay(clean, org.operator, org.paymentBody(amount = 1_000))
            .code(409, "ASO_LOAN_STATUS_INVALID")
            .andExpect(jsonPath("$.params.action").value("PAYMENT"))
            .andExpect(jsonPath("$.params.status").value("PAGADO"))
    }

    @Test
    fun `TC-ASO-069-07 a loan held by a lot or an exception takes no manual payment`() {
        val org = Org()
        val inLot = org.live()
        val (lotId, lotNumber) = org.lot(inLot)
        org
            .pay(inLot, org.operator, org.paymentBody(amount = 112_000))
            .code(409, "ASO_LOAN_IN_OPEN_LOT")
            .andExpect(jsonPath("$.params.number").value(lotNumber))
            .andExpect(jsonPath("$.params.lotId").value(lotId))
        val pending = org.live()
        val pendingId = org.askFor(pending, org.operator, 50_000)
        org
            .pay(pending, org.operator, org.paymentBody(amount = 112_000))
            .code(409, "ASO_EXCEPTION_OPEN")
            .andExpect(jsonPath("$.params.exceptionId").value(pendingId))
            .andExpect(jsonPath("$.params.status").value("PENDIENTE"))
        val authorised = org.live()
        val authorisedId = org.askFor(authorised, org.operator, 50_000)
        org.decide(authorisedId, org.junta).ok()
        org
            .pay(authorised, org.operator, org.paymentBody(amount = 112_000))
            .code(409, "ASO_EXCEPTION_OPEN")
            .andExpect(jsonPath("$.params.status").value("AUTORIZADA"))
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_payment"))
    }

    @Test
    fun `TC-ASO-069-08 the date and the reference`() {
        val org = Org()
        val loan = org.live()
        org.pay(loan, org.operator, org.paymentBody(amount = 112_000, reference = "REC-9 A")).created()
        val before = org.count("SELECT count(*) FROM association_loan_payment")
        val day = org.today()
        org
            .pay(loan, org.operator, org.paymentBody(amount = 111_000, paidOn = day.minusDays(1), reference = "REC-10"))
            .code(422, "ASO_PAYMENT_DATE_BACKWARDS")
            .andExpect(jsonPath("$.params.lastOn").value(day.toString()))
        fieldCode(
            org.pay(loan, org.operator, org.paymentBody(amount = 111_000, paidOn = day.plusDays(1), reference = "REC-10")),
            "paidOn",
            "OUT_OF_RANGE",
        )
        for (reference in listOf("REC-9 A", "rec-9   a", loan.reference)) {
            val answer =
                org
                    .pay(
                        loan,
                        org.operator,
                        org.paymentBody(amount = 111_000, reference = reference),
                    ).code(409, "ASO_PAYMENT_REFERENCE_DUPLICATE")
            if (reference ==
                loan.reference
            ) {
                answer.andExpect(jsonPath("$.params.number").value(org.text("SELECT number FROM association_disbursement")))
            }
        }
        assertEquals(before, org.count("SELECT count(*) FROM association_loan_payment"))
    }

    @Test
    fun `TC-ASO-069-09 body, key and idempotency`() {
        val org = Org()
        val loan = org.live()
        val key = UUID.randomUUID().toString()
        fieldCode(
            org.pay(loan, org.operator, """{"kind":"OTRO","amount":1000,"paidOn":"${org.today()}","reference":"R-1"}"""),
            "kind",
            "NOT_ALLOWED_VALUE",
        )
        fieldCode(org.pay(loan, org.operator, """{"kind":"CUOTA","paidOn":"${org.today()}","reference":"R-1"}"""), "amount", "REQUIRED")
        fieldCode(org.pay(loan, org.operator, org.paymentBody(amount = 0)), "amount", "OUT_OF_RANGE")
        fieldCode(
            org.pay(loan, org.operator, org.paymentBody("ABONO_CAPITAL", 1_000, reason = "No corresponde")),
            "reason",
            "NOT_ALLOWED_VALUE",
        )
        fieldCode(
            org.pay(loan, org.operator, """{"kind":"CUOTA","amount":1000,"paidOn":"${org.today()}","reference":"R-1","foo":1}"""),
            "foo",
            "UNKNOWN_FIELD",
        )
        org.operator.client
            .post("$base/loans/${loan.id}/payments", org.paymentBody(amount = 112_000), emptyMap())
            .expect(400)
        val first = org.pay(loan, org.operator, org.paymentBody(amount = 112_000, reference = "R-IDEM"), key).created()
        val again = org.pay(loan, org.operator, org.paymentBody(amount = 112_000, reference = "R-IDEM"), key).created()
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(first.read<String>("$.number"), again.read<String>("$.number"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_loan_payment"))
        val row = org.loanRow(loan)
        assertEquals(1, row["payments_applied"])
        assertEquals(1, row["instalments_taken"])
        assertEquals(loan.amount - loan.plan[0].capital, row["balance"])
        assertEquals(1L, org.logs("association_payment.create").size.toLong())
        assertEquals(1, auditEvents(org.tenant, "association_payment.create").size)
        org
            .pay(loan, org.operator, org.paymentBody(amount = 111_000, reference = "R-IDEM"), key)
            .code(422, "IDEMPOTENCY_KEY_REUSED")
    }

    @Test
    fun `TC-ASO-069-15 a closed month refuses the payment`() {
        val org = Org()
        val loan = org.live()
        org.closeMonth(org.today())
        org
            .pay(loan, org.operator, org.paymentBody(amount = 112_000))
            .code(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.month").value(org.today().monthValue))
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_payment"))
    }

    @Test
    fun `TC-ASO-069-14 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        forbidden(org.pay(loan, org.reader, org.paymentBody(amount = 112_000)), payCode)
        val authorised = org.authorisedLoan()
        org
            .pay(authorised, org.operator, org.paymentBody(amount = 112_000))
            .code(409, "ASO_LOAN_STATUS_INVALID")
            .andExpect(jsonPath("$.params.action").value("PAYMENT"))
        val other = Org()
        org.pay(loan, other.operator, org.paymentBody(amount = 112_000)).code(404, "RESOURCE_NOT_FOUND")
        val bare = Org(enabled = false)
        bare.pay(loan, bare.operator, bare.paymentBody(amount = 112_000)).code(409, "ASO_NOT_ENABLED")
    }

    // UC-ASO-070

    @Test
    fun `TC-ASO-070-01 a void restores the standing`() {
        val org = Org()
        val loan = org.live()
        val first = org.pay(loan, org.operator, org.paymentBody(amount = 112_000, reference = "R-A")).created()
        val second = org.pay(loan, org.operator, org.paymentBody(amount = 111_000, reference = "R-B")).created()
        val id = second.read<String>("$.id")
        val voided = org.voidPayment(id, org.accountant).ok()
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertEquals("Recibo duplicado", voided.read<String>("$.voidReason"))
        assertEquals(org.accountant.id, voided.read<String>("$.voidedBy"))
        assertEquals(2, voided.read<Int>("$.version"))
        voided.andExpect(header().string("ETag", "\"2\""))
        val row = org.loanRow(loan)
        assertEquals(first.read<Int>("$.standing.balanceAfter").toLong(), row["balance"])
        assertEquals(1, row["payments_applied"])
        assertEquals(1, row["instalments_taken"])
        // The voided reference is free again and the next payment has a new number.
        val again = org.pay(loan, org.operator, org.paymentBody(amount = 111_000, reference = "R-B")).created()
        assertTrue(again.read<String>("$.number") != second.read<String>("$.number"))
        val audit = auditEvents(org.tenant, "association_payment.void").single()
        assertEquals("WARNING", audit.severity)
        assertEquals(true, org.logs("association_payment.void").single()["flag"])
    }

    @Test
    fun `TC-ASO-070-01 a voided extra payment gives the original plan back`() {
        val org = Org()
        val loan = org.live()
        for (instalment in loan.plan.take(3)) org.record(loan, org.operator, instalment.payment)
        val extra = org.record(loan, org.operator, 300_000, kind = "ABONO_CAPITAL")
        org.voidPayment(extra, org.accountant).ok()
        assertEquals(900_000L, org.loanRow(loan)["balance"])
        // The fourth instalment is the original's again (9,000 of interest on 900,000), and the revision rows stay as written.
        val fourth = org.pay(loan, org.operator, org.paymentBody(amount = 109_000)).created()
        assertEquals(4, fourth.read<Int>("$.instalment"))
        assertEquals(9_000, fourth.read<Int>("$.interest"))
        assertEquals(6L, org.count("SELECT count(*) FROM association_loan_plan_revision WHERE loan_id = '${loan.id}'"))
        org
            .pay(
                loan,
                org.operator,
                org.paymentBody(amount = 110_000),
            ).code(422, "ASO_PAYMENT_OVER_PLANNED")
            .andExpect(jsonPath("$.params.max").value(108_000))
    }

    @Test
    fun `TC-ASO-070-02 only the last, newest first`() {
        val org = Org()
        val loan = org.live()
        val first = org.record(loan, org.operator, 112_000)
        val second = org.record(loan, org.operator, 111_000)
        org
            .voidPayment(
                first,
                org.accountant,
            ).code(409, "ASO_PAYMENT_VOID_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("NOT_LAST"))
        org.voidPayment(second, org.accountant).ok()
        org.voidPayment(first, org.accountant).ok()
        val row = org.loanRow(loan)
        assertEquals(loan.amount, row["balance"])
        assertEquals(0, row["payments_applied"])
        assertEquals(0, row["instalments_taken"])
        assertEquals(0L, row["arrears"])
    }

    @Test
    fun `TC-ASO-070-03 the recorder cannot void, the administrator included`() {
        val org = Org()
        val loan = org.live()
        val id = org.record(loan, org.admin, 112_000)
        org
            .voidPayment(id, org.admin)
            .code(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("ASSOCIATION_PAYMENT"))
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_loan_payment WHERE id = '$id'"))
        assertEquals(1L, org.paymentVersion(id))
        org.voidPayment(id, org.admin2).ok()
    }

    @Test
    fun `TC-ASO-070-04 a settled loan stays settled`() {
        val org = Org()
        val loan = org.live()
        val id = org.record(loan, org.operator, 1_200_000, kind = "ABONO_CAPITAL")
        assertEquals("PAGADO", org.loanRow(loan)["status"])
        org.voidPayment(id, org.accountant).code(409, "ASO_PAYMENT_VOID_REFUSED").andExpect(jsonPath("$.params.reason").value("LOAN_PAID"))
        assertEquals("PAGADO", org.loanRow(loan)["status"])
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_loan_payment WHERE id = '$id'"))
    }

    @Test
    fun `TC-ASO-070-05 a lot's payment, a voided one, a posted one`() {
        val org = Org()
        val loan = org.live()
        val fromLot = org.record(loan, org.operator, 112_000)
        val (lotId, _) = org.lot()
        org.makeLotRow(fromLot, lotId)
        org
            .voidPayment(
                fromLot,
                org.accountant,
            ).code(409, "ASO_PAYMENT_VOID_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("FROM_LOT"))
        val other = org.live()
        val done = org.record(other, org.operator, 112_000)
        org.voidPayment(done, org.accountant).ok()
        org
            .voidPayment(done, org.accountant, version = org.paymentVersion(done))
            .code(409, "ASO_PAYMENT_VOID_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("ALREADY_VOIDED"))
        val third = org.live()
        val posted = org.record(third, org.operator, 112_000)
        org.markPosted(posted)
        org.voidPayment(posted, org.accountant).code(409, "ASO_PAYMENT_VOID_REFUSED").andExpect(jsonPath("$.params.reason").value("POSTED"))
    }

    @Test
    fun `TC-ASO-070-06 the loan is in an open lot`() {
        val org = Org()
        val loan = org.live()
        val id = org.record(loan, org.operator, 112_000)
        val (_, lotNumber) = org.lot(loan)
        org
            .voidPayment(id, org.accountant)
            .code(409, "ASO_LOAN_IN_OPEN_LOT")
            .andExpect(jsonPath("$.params.number").value(lotNumber))
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_loan_payment WHERE id = '$id'"))
        assertEquals(1, org.loanRow(loan)["payments_applied"])
    }

    @Test
    fun `TC-ASO-070-07 body, version and tenant`() {
        val org = Org()
        val loan = org.live()
        val id = org.record(loan, org.operator, 112_000)
        org.accountant.client
            .post("$base/payments/$id/void", """{"reason":"Error"}""")
            .code(428, "VERSION_REQUIRED")
        org.voidPayment(id, org.accountant, version = 7).code(412, "VERSION_CONFLICT")
        fieldCode(org.accountant.client.post("$base/payments/$id/void", "{}", mapOf("If-Match" to "\"1\"")), "reason", "REQUIRED")
        fieldCode(org.voidPayment(id, org.accountant, reason = "x".repeat(201)), "reason", "TOO_LONG")
        fieldCode(
            org.accountant.client.post("$base/payments/$id/void", """{"reason":"Error","foo":1}""", mapOf("If-Match" to "\"1\"")),
            "foo",
            "UNKNOWN_FIELD",
        )
        val other = Org()
        other.voidPayment(id, other.accountant, version = 1).code(404, "RESOURCE_NOT_FOUND")
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_loan_payment WHERE id = '$id'"))
    }

    @Test
    fun `TC-ASO-070-08 permission and gate`() {
        val org = Org()
        val loan = org.live()
        val id = org.record(loan, org.operator, 112_000)
        forbidden(org.voidPayment(id, org.operator), voidCode)
        val bare = Org(enabled = false)
        bare.voidPayment(UUID.randomUUID().toString(), bare.accountant, version = 1).code(409, "ASO_NOT_ENABLED")
    }

    @Test
    fun `TC-ASO-054-15 a manual payment stops the void of the disbursement`() {
        val org = Org()
        val loan = org.live()
        org.record(loan, org.operator, loan.plan[0].payment)
        org.voidDisbursement(loan).code(409, "ASO_DISBURSEMENT_HAS_PAYMENTS")
        org.assertVoidRefused(loan)
    }

    @Test
    fun `TC-ASO-070-21 the version in the loan's detail is the void's If-Match`() {
        val org = Org()
        val loan = org.live()
        val id = org.record(loan, org.operator, loan.plan[0].payment)
        val row =
            org.operator.client
                .get("$base/loans/${loan.id}")
                .ok()
                .read<List<Map<String, Any>>>("$.payments")
                .single { it["id"] == id }
        val version = (row["version"] as Number).toLong()
        org.voidPayment(id, org.accountant, version = version + 1).code(412, "VERSION_CONFLICT")
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_loan_payment WHERE id = '$id'"))
        org.voidPayment(id, org.accountant, version = version).ok()
        assertEquals("ANULADO", org.text("SELECT status FROM association_loan_payment WHERE id = '$id'"))
    }
}
