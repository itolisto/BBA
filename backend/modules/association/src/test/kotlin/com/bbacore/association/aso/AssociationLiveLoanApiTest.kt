package com.bbacore.association.aso

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.util.UUID

/**
 * UC-ASO-077 (revoke an authorised exception), UC-ASO-078 (a loan's remaining plan) and the live reads of UC-ASO-043 (standing, payments,
 * exceptions, the open lot, the plan's source) (T-ASOC S5 stage B; BR-ASO-026, BR-ASO-028).
 */
internal class AssociationLiveLoanApiTest : AssociationLotApiBase() {
    private val approve = AsoPermissions.EXCEPTION_APPROVE
    private val unlimited = AsoPermissions.EXCEPTION_APPROVE_UNLIMITED

    private fun Org.revoke(
        id: String,
        by: Person = gerencia,
        reason: String = "Acta anulada por la Gerencia",
        version: Long? = exceptionVersion(id),
    ): ResultActions =
        by.client.post(
            "$base/exceptions/$id/revoke",
            """{"reason":"$reason"}""",
            version?.let { mapOf("If-Match" to "\"$it\"") } ?: emptyMap(),
        )

    /** An exception of the loan's next instalment, requested by the operator and authorised by the Gerencia. */
    private fun Org.authorised(
        loan: Loan,
        by: Person = operator,
        amount: Long = 1_000,
    ): String {
        settings("approval_limit = 10000000")
        val id = askFor(loan, by, amount)
        decide(id, gerencia).ok()
        return id
    }

    // ---- UC-ASO-077 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-077-01 a revocation`() {
        val org = Org()
        val loan = org.live()
        val id = org.authorised(loan)
        val before =
            org
                .query(
                    "SELECT decided_by, decided_at, decided_with, decision_reference FROM association_instalment_exception WHERE id = ?::uuid",
                    id,
                ).single()
        assertEquals(
            1_000,
            org
                .preview(monthOf(loan))
                .ok()
                .read<List<Map<String, Any>>>("$.rows")
                .single { it["loanId"] == loan.id }["expected"],
        )
        val answer = org.revoke(id, reason = "Acta anulada por la Gerencia").ok()
        assertEquals("REVOCADA", answer.read<String>("$.status"))
        assertEquals(org.gerencia.id, answer.read<String>("$.revokedBy"))
        assertEquals("Acta anulada por la Gerencia", answer.read<String>("$.revokeReason"))
        assertNotNull(answer.read<String>("$.revokedAt"))
        assertEquals(
            before,
            org
                .query(
                    "SELECT decided_by, decided_at, decided_with, decision_reference FROM association_instalment_exception WHERE id = ?::uuid",
                    id,
                ).single(),
        )
        val rows = org.preview(monthOf(loan)).ok().read<List<Map<String, Any>>>("$.rows")
        assertEquals(loan.plan[0].payment.toInt(), rows.single { it["loanId"] == loan.id }["expected"])
        org.pay(loan, org.operator, org.paymentBody(amount = loan.plan[0].payment)).created()
        val audit = auditEvents(org.tenant, "association_exception.revoke").single()
        assertEquals("WARNING", audit.severity)
        assertEquals(true, org.logs("association_exception.revoke").single()["flag"])
    }

    @Test
    fun `TC-ASO-077-02 the requester is barred, the administrator included`() {
        val org = Org()
        val loan = org.live()
        val id = org.authorised(loan, by = org.admin)
        val version = org.exceptionVersion(id)
        org
            .revoke(id, by = org.admin)
            .code(422, "ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.action").value("REVOKE"))
        assertEquals("AUTORIZADA", org.text("SELECT status FROM association_instalment_exception WHERE id = '$id'"))
        assertEquals(version, org.exceptionVersion(id))
        org.revoke(id).ok()
    }

    @Test
    fun `TC-ASO-077-03 not revocable`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val pending = org.live()
        val pendingId = org.askFor(pending, org.operator)
        org
            .revoke(
                pendingId,
            ).code(
                409,
                "ASO_EXCEPTION_STATUS_INVALID",
            ).andExpect(jsonPath("$.params.status").value("PENDIENTE"))
            .andExpect(jsonPath("$.params.action").value("REVOKE"))
        val rejected = org.live()
        val rejectedId = org.askFor(rejected, org.operator)
        org.decide(rejectedId, org.gerencia, "RECHAZAR", "ACTA-2").ok()
        org.revoke(rejectedId).code(409, "ASO_EXCEPTION_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("RECHAZADA"))
        val revoked = org.live()
        val revokedId = org.authorised(revoked)
        org.revoke(revokedId).ok()
        org.revoke(revokedId).code(409, "ASO_EXCEPTION_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("REVOCADA"))
        // An exception whose instalment a lot took.
        val taken = org.live(daysAgo = 75)
        val takenId = org.authorised(taken)
        val month = monthOf(taken)
        val lot = org.sent(month)
        val (_, total) = org.returned(lot)
        org.apply(lot, total).ok()
        org
            .revoke(takenId)
            .code(409, "ASO_EXCEPTION_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("AUTORIZADA"))
            .andExpect(jsonPath("$.params.action").value("REVOKE"))
        // An exception whose loan is in an open lot.
        val held = org.live(daysAgo = 110)
        val heldId = org.authorised(held)
        val heldLot = org.issued(monthOf(held))
        org
            .revoke(
                heldId,
            ).code(
                409,
                "ASO_LOAN_IN_OPEN_LOT",
            ).andExpect(jsonPath("$.params.number").value(org.text("SELECT number FROM association_lot WHERE id = '$heldLot'")))
        assertEquals("AUTORIZADA", org.text("SELECT status FROM association_instalment_exception WHERE id = '$heldId'"))
    }

    @Test
    fun `TC-ASO-077-04 body, version, permission and tenant`() {
        val org = Org()
        val loan = org.live()
        val id = org.authorised(loan)
        org.revoke(id, version = null).code(428, "VERSION_REQUIRED")
        org.revoke(id, version = 99).code(412, "VERSION_CONFLICT")
        fieldCode(
            org.gerencia.client.post("$base/exceptions/$id/revoke", "{}", mapOf("If-Match" to "\"${org.exceptionVersion(id)}\"")),
            "reason",
            "REQUIRED",
        )
        // Neither permission: refused before anything is read, naming the lower one.
        forbidden(org.revoke(id, by = org.operator), approve)
        forbidden(org.revoke(id, by = org.reader), approve)
        Org().let { it.revoke(id, by = it.gerencia, version = 2).code(404, "RESOURCE_NOT_FOUND") }
        // A credit the Junta decides: the Gerencia's revoke asks for the Junta's permission.
        val big = org.live(amount = 15_000_000)
        val bigId = org.askFor(big, org.operator)
        org.decide(bigId, org.junta).ok()
        forbidden(org.revoke(bigId, by = org.gerencia), unlimited)
        org.revoke(bigId, by = org.junta).ok()
        assertEquals("AUTORIZADA", org.text("SELECT status FROM association_instalment_exception WHERE id = '$id'"))
    }

    // ---- UC-ASO-078 -------------------------------------------------------------------------------------------------------

    private fun Org.remaining(
        loan: Loan,
        by: Person = operator,
    ): ResultActions = by.client.get("$base/loans/${loan.id}/remaining-plan")

    private fun Org.detail(loan: Loan): ResultActions = operator.client.get("$base/loans/${loan.id}")

    @Test
    fun `TC-ASO-078-01 the original plan`() {
        val org = Org()
        val loan = org.live(daysAgo = 75)
        org.record(loan, org.operator, loan.plan[0].payment)
        org.record(loan, org.operator, loan.plan[1].payment)
        val answer = org.remaining(loan).ok()
        assertEquals("ORIGINAL", answer.read<String>("$.source"))
        assertEquals(loan.number, answer.read<String>("$.loanNumber"))
        val rows = answer.read<List<Map<String, Any>>>("$.instalments")
        assertEquals(loan.plan.size, rows.size)
        assertEquals(listOf("TAKEN", "TAKEN"), rows.take(2).map { it["status"] })
        assertTrue(rows.drop(2).all { it["status"] == "PENDING" })
        val plan = org.detail(loan).ok().read<List<Map<String, Any>>>("$.plan.instalments")
        assertEquals(plan.map { it.filterKeys { key -> key != "status" } }, rows.map { it.filterKeys { key -> key != "status" } })
        assertEquals(0, answer.read<List<Any>>("$.owed").size)
        assertNull(answer.read<Any?>("$.revisedByPaymentId"))
        val pending = rows.drop(2)
        assertEquals(pending.sumOf { (it["payment"] as Number).toLong() }, answer.read<Number>("$.totals.payment").toLong())
    }

    @Test
    fun `TC-ASO-078-02 after an extra payment`() {
        val org = Org()
        val loan = org.live(daysAgo = 75)
        org.record(loan, org.operator, loan.plan[0].payment)
        org.record(loan, org.operator, loan.plan[1].payment)
        val original = org.detail(loan).ok().read<List<Map<String, Any>>>("$.plan.instalments")
        val extra = org.record(loan, org.operator, 300_000, kind = "ABONO_CAPITAL")
        val answer = org.remaining(loan).ok()
        assertEquals("REVISED", answer.read<String>("$.source"))
        assertEquals(extra, answer.read<String>("$.revisedByPaymentId"))
        val rows = answer.read<List<Map<String, Any>>>("$.instalments")
        val pending = rows.filter { it["status"] == "PENDING" }
        assertTrue(rows.size < loan.plan.size || pending.size < loan.plan.size - 2, "fewer instalments to come")
        assertEquals(0L, (rows.last()["closing"] as Number).toLong())
        for (row in pending) {
            val opening = (row["opening"] as Number).toLong()
            assertEquals((opening * 1200 + 60_000) / 120_000, (row["interest"] as Number).toLong(), "interest of $row")
            assertEquals(opening - (row["capital"] as Number).toLong(), (row["closing"] as Number).toLong())
        }
        // UC-ASO-043's plan is the original, unchanged.
        assertEquals(original, org.detail(loan).ok().read<List<Map<String, Any>>>("$.plan.instalments"))
        assertEquals("REVISED", org.detail(loan).ok().read<String>("$.planSource"))
        org.voidPayment(extra, org.accountant).ok()
        val back = org.remaining(loan).ok()
        assertEquals("ORIGINAL", back.read<String>("$.source"))
        assertEquals("ORIGINAL", org.detail(loan).ok().read<String>("$.planSource"))
    }

    @Test
    fun `TC-ASO-078-03 what is owed`() {
        val org = Org()
        val loan = org.live(daysAgo = 75)
        org.record(loan, org.operator, 50_000, reason = "Pago parcial")
        val lot =
            org.sent(
                loan.plan[1]
                    .dueOn
                    .toString()
                    .take(7),
            )
        val (_, total) = org.returned(lot)
        org.apply(lot, total).ok()
        val answer = org.remaining(loan).ok()
        val rows = answer.read<List<Map<String, Any>>>("$.instalments")
        // The lot's deduction pays what is owed oldest first: the first instalment is settled, the second is left owing.
        assertEquals("TAKEN", rows[0]["status"])
        assertEquals("OWED", rows[1]["status"])
        val owed = answer.read<List<Map<String, Any>>>("$.owed")
        assertEquals(listOf(2), owed.map { it["instalment"] })
        val sum = owed.sumOf { (it["interest"] as Number).toLong() + (it["capital"] as Number).toLong() }
        assertEquals(sum, answer.read<Number>("$.standing.arrears").toLong())
        assertEquals(sum, org.loanRow(loan)["arrears"])
        // The next instalment is the plan's own, not higher.
        assertEquals(loan.plan[2].payment, (rows[2]["payment"] as Number).toLong())
    }

    @Test
    fun `TC-ASO-078-04 a loan with no live plan`() {
        val org = Org()
        val authorised = org.authorisedLoan()
        org.remaining(authorised).code(409, "ASO_LOAN_STATUS_INVALID").andExpect(jsonPath("$.params.action").value("REMAINING_PLAN"))
        val member = org.member()
        val quote = UUID.randomUUID().toString()
        org.exec(
            "INSERT INTO association_loan (id, tenant_id, folio, member_id, product, " +
                "amount, rate_bps, band, policy, method, term_months, " +
                "overrides, disbursement_date, purpose, created_by, updated_by) VALUES ('$quote', '${org.tenant}', " +
                "'SC-$NUM_YEAR-990001', " +
                "'${member.id}', 'EXTRAFINANCIAMIENTO', 1000000, 1200, 'HASTA_100K', 'TARIFARIO', 'CAPITAL_UNIFORME', 12, '[]'::jsonb, " +
                "'${today.minusDays(5)}', 'Compra', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        org
            .operator
            .client
            .get("$base/loans/$quote/remaining-plan")
            .code(409, "ASO_LOAN_STATUS_INVALID")
            .andExpect(jsonPath("$.params.action").value("REMAINING_PLAN"))
    }

    @Test
    fun `TC-ASO-078-05 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        Org().let { it.remaining(loan, it.operator).code(404, "RESOURCE_NOT_FOUND") }
        forbidden(
            org.operator.client.let { _ ->
                org.person(AsoPermissions.PAYMENT_CREATE).client.get("$base/loans/${loan.id}/remaining-plan")
            },
            AsoPermissions.LOAN_READ,
        )
        Org(enabled = false).let { it.remaining(loan, it.operator).code(409, "ASO_NOT_ENABLED") }
    }

    // ---- UC-ASO-043 (S5) --------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-043-12 the standing, the payments and the exceptions in the detail`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val loan = org.live(daysAgo = 75)
        val approved = org.detail(loan).ok().read<List<Map<String, Any>>>("$.plan.instalments")
        val first = org.record(loan, org.operator, loan.plan[0].payment)
        org.record(loan, org.operator, 100_000, kind = "ABONO_CAPITAL")
        val voided = org.record(loan, org.operator, 50_000, kind = "ABONO_CAPITAL")
        org.voidPayment(voided, org.accountant).ok()
        val exception = org.askFor(loan, org.operator, 1_000)
        val (lot, lotNumber) = org.lot(loan, month = "2020-01")
        val answer = org.detail(loan).ok()
        val last =
            org
                .query(
                    "SELECT balance_after, interest_due_after, arrears_after, taken_after " +
                        "FROM association_loan_payment WHERE loan_id = ?::uuid " +
                        "AND status = 'REGISTRADO' ORDER BY seq DESC LIMIT 1",
                    loan.id,
                ).single()
        assertEquals(last["balance_after"], answer.read<Number>("$.standing.balance").toLong())
        assertEquals(last["interest_due_after"], answer.read<Number>("$.standing.interestDue").toLong())
        assertEquals(last["arrears_after"], answer.read<Number>("$.standing.arrears").toLong())
        assertEquals((last["taken_after"] as Number).toInt(), answer.read<Int>("$.standing.instalmentsTaken"))
        val payments = answer.read<List<Map<String, Any?>>>("$.payments")
        assertEquals(3, payments.size)
        assertEquals(voided, payments[0]["id"])
        assertEquals("ANULADO", payments[0]["status"])
        assertEquals(org.accountant.id, payments[0]["voidedBy"])
        assertEquals(first, payments[2]["id"])
        assertEquals(listOf("REGISTRADO", "REGISTRADO"), payments.drop(1).map { it["status"] })
        assertEquals(listOf(exception), answer.read<List<Map<String, Any>>>("$.exceptions").map { it["id"] })
        assertEquals(lot, answer.read<String>("$.openLot.id"))
        assertEquals(lotNumber, answer.read<String>("$.openLot.number"))
        assertEquals("REVISED", answer.read<String>("$.planSource"))
        assertEquals(approved, answer.read<List<Map<String, Any>>>("$.plan.instalments"))
        val listed = answer.read<List<Any>>("$.payments").toString() + answer.read<List<Any>>("$.exceptions").toString()
        assertFalse(listed.contains("bank", ignoreCase = true), "no bank datum")
        assertFalse(listed.contains("account", ignoreCase = true), "no bank datum")
    }

    @Test
    fun `TC-ASO-043-13 a lot's payments and a settled loan`() {
        val org = Org()
        val loan = org.live(daysAgo = 75, term = 2)
        val other = org.live(daysAgo = 75)
        org.record(loan, org.operator, loan.plan[0].payment)
        org.record(other, org.operator, other.plan[0].payment)
        val id =
            org.sent(
                loan.plan[1]
                    .dueOn
                    .toString()
                    .take(7),
            )
        val short = Deducted(other.plan[1].payment - 10_000, "Descuento parcial en planilla")
        val (_, total) = org.returned(id, mapOf(other.number to short))
        org.apply(id, total).ok()
        val answer = org.detail(loan).ok()
        assertEquals("PAGADO", answer.read<String>("$.status"))
        assertEquals(listOf(0, 0, 0), listOf("balance", "interestDue", "arrears").map { answer.read<Number>("$.standing.$it").toInt() })
        val payment = answer.read<List<Map<String, Any?>>>("$.payments")[0]
        assertEquals("LOTE", payment["kind"])
        assertEquals(id, payment["lotId"])
        assertNull(answer.read<Any?>("$.openLot"))
        val partial = org.detail(other).ok().read<List<Map<String, Any?>>>("$.payments")[0]
        assertEquals("LOTE", partial["kind"])
        assertEquals("Descuento parcial en planilla", partial["reason"])
    }
}
