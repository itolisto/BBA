package com.bbacore.association.aso

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.util.UUID

/**
 * UC-ASO-071, UC-ASO-072 and UC-ASO-073 (T-ASOC S5 stage 2, ADR-0030; BR-ASO-028, BR-ASO-016, BR-APR-007): an exception to a loan's next
 * instalment, requested by one person and decided by another by the credit's route, and the queue. The loans' instalments are 112,000
 * (the first), 111,000 (the second) and so on, of a loan of 1,200,000; the limit of the Gerencia is set where a test needs a route.
 */
internal class AssociationExceptionApiTest : AssociationCollectionsApiBase() {
    private val createCode = AsoPermissions.EXCEPTION_CREATE
    private val approve = AsoPermissions.EXCEPTION_APPROVE
    private val unlimited = AsoPermissions.EXCEPTION_APPROVE_UNLIMITED

    /** An exception in any state, written as the owner with the guard set aside (the states the endpoints cannot reach). */
    private fun write(
        org: Org,
        loan: Loan,
        status: String,
        dueOn: String,
        reference: String,
        number: String,
        amount: Long = 1_000,
    ): String {
        val id = UUID.randomUUID().toString()
        val by = UUID.randomUUID().toString()
        val decider = UUID.randomUUID().toString()
        val decided =
            when (status) {
                "PENDIENTE" -> ", NULL, NULL, NULL, NULL, NULL, NULL, NULL"
                "REVOCADA" -> ", '$decider', now(), 'APPROVE', 'ACTA-9', '$decider', now(), 'Error'"
                else -> ", '$decider', now(), 'APPROVE', 'ACTA-9', NULL, NULL, NULL"
            }
        org.execEach(
            "ALTER TABLE association_instalment_exception DISABLE TRIGGER association_exception_guard_tg",
            "INSERT INTO association_instalment_exception (id, tenant_id, number, loan_id, instalment, due_on, planned, amount, reason, " +
                "reference, status, decided_by, decided_at, decided_with, decision_reference, revoked_by, revoked_at, revoke_reason, " +
                "created_by, updated_by) SELECT '$id', '$tenant0', '$number', '${loan.id}', " +
                "${if (status == "REVOCADA") 9 else 1}, '$dueOn', " +
                "112000, $amount, 'OTRA', '$reference', '$status'$decided, '$by', '$by' ",
            "ALTER TABLE association_instalment_exception ENABLE TRIGGER association_exception_guard_tg",
        )
        return id
    }

    private var tenant0: UUID = UUID.randomUUID()

    @Test
    fun `TC-ASO-071-01 a request`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val loan = org.live()
        for (instalment in loan.plan.take(3)) org.record(loan, org.operator, instalment.payment)
        val before = org.loanRow(loan)
        val planned = loan.plan[3].payment
        val answer = org.requestException(loan, org.operator2, org.exceptionBody(100_000, reference = "SOL-SECRETA-77")).created()
        val id = answer.read<String>("$.id")
        assertTrue(answer.read<String>("$.number").matches(Regex("EX-[0-9]{4}-[0-9]{6}")))
        assertEquals("PENDIENTE", answer.read<String>("$.status"))
        assertEquals(4, answer.read<Int>("$.instalment"))
        assertEquals(loan.plan[3].dueOn.toString(), answer.read<String>("$.dueOn"))
        assertEquals(planned.toInt(), answer.read<Int>("$.planned"))
        assertEquals(100_000, answer.read<Int>("$.amount"))
        assertEquals("GERENCIA", answer.read<String>("$.route"))
        assertEquals(loan.number, answer.read<String>("$.loanNumber"))
        answer
            .andExpect(header().string("Location", "$base/exceptions/$id"))
            .andExpect(header().string("ETag", "\"1\""))
        assertEquals(before, org.loanRow(loan))
        assertEquals("INFO", auditEvents(org.tenant, "association_exception.request").single().severity)
        val log = org.logs("association_exception.request").single()
        assertFalse((log["detail"] as String).contains("SOL-SECRETA-77"))
    }

    @Test
    fun `TC-ASO-071-02 a suspension`() {
        val org = Org()
        val loan = org.live()
        val answer = org.requestException(loan, org.operator, org.exceptionBody(0, "SUSPENSION_O_ACCIDENTE")).created()
        assertEquals(0, answer.read<Int>("$.amount"))
    }

    @Test
    fun `TC-ASO-071-03 one open per instalment`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val loan = org.live()
        val first = org.askFor(loan, org.operator)
        org
            .requestException(loan, org.operator, org.exceptionBody(500))
            .code(409, "ASO_EXCEPTION_OPEN")
            .andExpect(jsonPath("$.params.exceptionId").value(first))
            .andExpect(jsonPath("$.params.status").value("PENDIENTE"))
            .andExpect(jsonPath("$.params.number").exists())
        org.decide(first, org.gerencia, "RECHAZAR").ok()
        org.requestException(loan, org.operator, org.exceptionBody(500)).created()
    }

    @Test
    fun `TC-ASO-071-04 the amount`() {
        val org = Org()
        val loan = org.live()
        for (amount in listOf(112_000L, 112_001L)) {
            fieldCode(org.requestException(loan, org.operator, org.exceptionBody(amount)), "amount", "OUT_OF_RANGE")
        }
        fieldCode(org.requestException(loan, org.operator, org.exceptionBody(-1)), "amount", "OUT_OF_RANGE")
        fieldCode(
            org.requestException(loan, org.operator, """{"amount":"mil","reason":"OTRA","reference":"SOL-X"}"""),
            "amount",
            "INVALID_FORMAT",
        )
        assertEquals(0L, org.count("SELECT count(*) FROM association_instalment_exception"))
    }

    @Test
    fun `TC-ASO-071-05 the loan cannot take one`() {
        val org = Org()
        val settled = org.live()
        org.record(settled, org.operator, 1_200_000, kind = "ABONO_CAPITAL")
        org
            .requestException(settled, org.operator, org.exceptionBody(500))
            .code(409, "ASO_LOAN_STATUS_INVALID")
            .andExpect(jsonPath("$.params.action").value("EXCEPTION_REQUEST"))
            .andExpect(jsonPath("$.params.status").value("PAGADO"))
        org
            .requestException(org.authorisedLoan(), org.operator, org.exceptionBody(500))
            .code(409, "ASO_LOAN_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("AUTORIZADO"))
        // Every instalment taken and the loan still VIGENTE (arrears left by a partial payment of the only instalment): nothing to take.
        val held = org.live(amount = 100_000, term = 1)
        org.record(held, org.operator, 50_000, reason = "Pago parcial de la cuota")
        org
            .requestException(held, org.operator, org.exceptionBody(500))
            .code(409, "ASO_LOAN_STATUS_INVALID")
            .andExpect(jsonPath("$.params.action").value("EXCEPTION_REQUEST"))
            .andExpect(jsonPath("$.params.reason").value("NO_INSTALMENT"))
        val inLot = org.live()
        val (_, lotNumber) = org.lot(inLot)
        org
            .requestException(inLot, org.operator, org.exceptionBody(500))
            .code(409, "ASO_LOAN_IN_OPEN_LOT")
            .andExpect(jsonPath("$.params.number").value(lotNumber))
        assertEquals(0L, org.count("SELECT count(*) FROM association_instalment_exception"))
    }

    @Test
    fun `TC-ASO-071-06 the reference is unique in the company`() {
        val org = Org()
        val one = org.live()
        val two = org.live()
        val three = org.live()
        val first = org.requestException(one, org.operator, org.exceptionBody(500, reference = "SOL-2026-0031")).created()
        org
            .requestException(two, org.operator, org.exceptionBody(500, reference = "sol-2026-0031"))
            .code(409, "ASO_EXCEPTION_REFERENCE_DUPLICATE")
            .andExpect(jsonPath("$.params.number").value(first.read<String>("$.number")))
        org
            .requestException(two, org.operator, org.exceptionBody(500, reference = "SOL-2026-0031 "))
            .code(409, "ASO_EXCEPTION_REFERENCE_DUPLICATE")
        org.requestException(three, org.operator, org.exceptionBody(500, reference = "SOL-2026-0032")).created()
        assertEquals(2L, org.count("SELECT count(*) FROM association_instalment_exception"))
    }

    @Test
    fun `TC-ASO-071-07 body, key and idempotency`() {
        val org = Org()
        val loan = org.live()
        org.operator.client
            .post(
                "$base/loans/${loan.id}/exceptions",
                null,
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).code(400, "MALFORMED_REQUEST")
        fieldCode(
            org.requestException(loan, org.operator, """{"amount":500,"reason":"NADA","reference":"SOL-1"}"""),
            "reason",
            "NOT_ALLOWED_VALUE",
        )
        fieldCode(org.requestException(loan, org.operator, """{"amount":500,"reason":"OTRA","reference":""}"""), "reference", "REQUIRED")
        fieldCode(
            org.requestException(loan, org.operator, """{"amount":500,"reason":"OTRA","reference":"SOL-1","foo":1}"""),
            "foo",
            "UNKNOWN_FIELD",
        )
        org.operator.client
            .post("$base/loans/${loan.id}/exceptions", org.exceptionBody(500), emptyMap())
            .expect(400)
        val key = UUID.randomUUID().toString()
        val first = org.requestException(loan, org.operator, org.exceptionBody(500, reference = "SOL-IDEM"), key).created()
        val again = org.requestException(loan, org.operator, org.exceptionBody(500, reference = "SOL-IDEM"), key).created()
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(first.read<String>("$.number"), again.read<String>("$.number"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_instalment_exception"))
        assertEquals(1, org.logs("association_exception.request").size)
        assertEquals(1, auditEvents(org.tenant, "association_exception.request").size)
        org.requestException(loan, org.operator, org.exceptionBody(600, reference = "SOL-IDEM"), key).code(422, "IDEMPOTENCY_KEY_REUSED")
    }

    @Test
    fun `TC-ASO-071-08 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        forbidden(org.requestException(loan, org.reader, org.exceptionBody(500)), createCode)
        val other = Org()
        org.requestException(loan, other.operator, org.exceptionBody(500)).code(404, "RESOURCE_NOT_FOUND")
        val bare = Org(enabled = false)
        bare.requestException(loan, bare.operator, bare.exceptionBody(500)).code(409, "ASO_NOT_ENABLED")
    }

    @Test
    fun `TC-ASO-071-03 raced, a request and a payment of the same instalment never both win`() {
        val org = Org()
        repeat(6) {
            val loan = org.live()
            val start = java.util.concurrent.CountDownLatch(1)
            val pool =
                java.util.concurrent.Executors
                    .newFixedThreadPool(2)
            try {
                val paying =
                    pool.submit<Int> {
                        start.await()
                        org
                            .pay(loan, org.operator, org.paymentBody(amount = 112_000))
                            .andReturn()
                            .response.status
                    }
                val asking =
                    pool.submit<Int> {
                        start.await()
                        org
                            .requestException(loan, org.operator2, org.exceptionBody(500))
                            .andReturn()
                            .response.status
                    }
                start.countDown()
                val payStatus = paying.get()
                val askStatus = asking.get()
                // The loan's lock orders them: a payment first leaves the request for the next instalment (201); a request first
                // refuses the payment (409). Either way no instalment is both taken and held.
                assertTrue(payStatus == 201 || payStatus == 409, "payment $payStatus")
                assertEquals(201, askStatus)
                val taken = org.loanRow(loan)["instalments_taken"] as Int
                val instalment =
                    org
                        .query(
                            "SELECT instalment FROM association_instalment_exception WHERE loan_id = ?::uuid",
                            loan.id,
                        ).single()["instalment"]
                assertEquals(taken + 1, instalment)
            } finally {
                pool.shutdown()
            }
        }
    }

    // UC-ASO-072

    @Test
    fun `TC-ASO-072-01 authorise by route`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val small = org.live(amount = 5_000_000)
        val big = org.live(amount = 15_000_000)
        val first = org.askFor(small, org.operator)
        val second = org.askFor(big, org.operator)
        val a = org.decide(first, org.gerencia).ok()
        assertEquals("AUTORIZADA", a.read<String>("$.status"))
        assertEquals("APPROVE", a.read<String>("$.decidedWith"))
        assertEquals("ACTA-1", a.read<String>("$.decisionReference"))
        assertEquals(org.gerencia.id, a.read<String>("$.decidedBy"))
        assertEquals(2, a.read<Int>("$.version"))
        a.andExpect(header().string("ETag", "\"2\""))
        forbidden(org.decide(second, org.gerencia), unlimited)
        val b = org.decide(second, org.junta).ok()
        assertEquals("APPROVE_UNLIMITED", b.read<String>("$.decidedWith"))
        assertEquals(15_000_000L, org.loanRow(big)["balance"])
        assertEquals("INFO", auditEvents(org.tenant, "association_exception.decide").first().severity)
        assertTrue(org.logs("association_exception.decide").all { it["flag"] == true })
    }

    @Test
    fun `TC-ASO-072-02 a limit of zero sends everything to the Junta`() {
        val org = Org()
        val loan = org.live()
        val id = org.askFor(loan, org.operator)
        forbidden(org.decide(id, org.gerencia), unlimited)
        org.decide(id, org.junta).ok()
    }

    @Test
    fun `TC-ASO-072-03 reject`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val loan = org.live()
        val id = org.askFor(loan, org.operator)
        val answer = org.decide(id, org.gerencia, "RECHAZAR", "ACTA-2").ok()
        assertEquals("RECHAZADA", answer.read<String>("$.status"))
        assertEquals("ACTA-2", answer.read<String>("$.decisionReference"))
        org.requestException(loan, org.operator, org.exceptionBody(500)).created()
    }

    @Test
    fun `TC-ASO-072-04 the requester is barred, the administrator included`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val loan = org.live()
        val id = org.askFor(loan, org.admin)
        org
            .decide(id, org.admin)
            .code(422, "ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.action").value("DECIDE"))
        assertEquals("PENDIENTE", org.text("SELECT status FROM association_instalment_exception WHERE id = '$id'"))
        assertEquals(1L, org.exceptionVersion(id))
        org.decide(id, org.gerencia).ok()
    }

    @Test
    fun `TC-ASO-072-05 not pending, loan held`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val loan = org.live()
        val id = org.askFor(loan, org.operator)
        org.decide(id, org.gerencia).ok()
        org
            .decide(id, org.junta, version = org.exceptionVersion(id))
            .code(409, "ASO_EXCEPTION_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("AUTORIZADA"))
        val held = org.live()
        val pending = org.askFor(held, org.operator)
        val (_, lotNumber) = org.lot(held)
        org.decide(pending, org.junta).code(409, "ASO_LOAN_IN_OPEN_LOT").andExpect(jsonPath("$.params.number").value(lotNumber))
        assertEquals("PENDIENTE", org.text("SELECT status FROM association_instalment_exception WHERE id = '$pending'"))
    }

    @Test
    fun `TC-ASO-072-06 body and version`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val loan = org.live()
        val id = org.askFor(loan, org.operator)
        org.gerencia.client
            .post(
                "$base/exceptions/$id/decide",
                """{"decision":"AUTORIZAR","reference":"A"}""",
            ).code(428, "VERSION_REQUIRED")
        org.decide(id, org.gerencia, version = 9).code(412, "VERSION_CONFLICT")
        val ifMatch = mapOf("If-Match" to "\"1\"")
        fieldCode(
            org.gerencia.client.post("$base/exceptions/$id/decide", """{"decision":"TAL","reference":"A"}""", ifMatch),
            "decision",
            "NOT_ALLOWED_VALUE",
        )
        fieldCode(org.gerencia.client.post("$base/exceptions/$id/decide", """{"decision":"AUTORIZAR"}""", ifMatch), "reference", "REQUIRED")
        fieldCode(
            org.gerencia.client.post("$base/exceptions/$id/decide", """{"decision":"AUTORIZAR","reference":"A","x":1}""", ifMatch),
            "x",
            "UNKNOWN_FIELD",
        )
        assertEquals("PENDIENTE", org.text("SELECT status FROM association_instalment_exception WHERE id = '$id'"))
    }

    @Test
    fun `TC-ASO-072-07 permission, gate and tenant`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        val loan = org.live()
        val id = org.askFor(loan, org.operator)
        forbidden(org.decide(id, org.operator), approve)
        val other = Org()
        other.decide(id, other.junta, version = 1).code(404, "RESOURCE_NOT_FOUND")
        // Neither code: refused first, as the credit's decisions are (before the company, the id and the body are read).
        forbidden(org.decide(UUID.randomUUID().toString(), org.operator, version = 1), approve)
        org.operator.client
            .post("$base/exceptions/not-an-id/decide", "{}")
            .code(403, "AUTH_FORBIDDEN")
        val bare = Org(enabled = false)
        forbidden(bare.decide(UUID.randomUUID().toString(), bare.operator, version = 1), approve)
        bare.decide(UUID.randomUUID().toString(), bare.junta, version = 1).code(409, "ASO_NOT_ENABLED")
        // A caller holding only `approve` is refused on the Junta's route, which asks for `approve_unlimited`.
        org.settings("approval_limit = 100")
        forbidden(org.decide(id, org.gerencia), unlimited)
    }

    // UC-ASO-073

    private fun listOf(
        org: Org,
        vararg query: Pair<String, String>,
    ) = org.reader.client.get("$base/exceptions", *query)

    @Test
    fun `TC-ASO-073-01 pending first`() {
        val org = Org()
        org.settings("approval_limit = 10000000")
        tenant0 = org.tenant
        val a = org.live()
        val b = org.live()
        val c = org.live()
        val d = org.live()
        val authorised = write(org, a, "AUTORIZADA", "2027-01-30", "R-1", "EX-$NUM_YEAR-000001")
        val later = write(org, b, "PENDIENTE", "2027-02-28", "R-2", "EX-$NUM_YEAR-000002")
        val sooner = write(org, c, "PENDIENTE", "2027-01-30", "R-3", "EX-$NUM_YEAR-000003")
        val revoked = write(org, d, "REVOCADA", "2027-01-30", "R-4", "EX-$NUM_YEAR-000004")
        val answer = listOf(org).ok()
        assertEquals(listOf(sooner, later, authorised, revoked), answer.read<List<String>>("$.items[*].id"))
        assertEquals(listOf("GERENCIA", "GERENCIA"), answer.read<List<String>>("$.items[?(@.status=='PENDIENTE')].route"))
        assertTrue(answer.read<List<Any?>>("$.items[?(@.status!='PENDIENTE')].route").all { it == null })
        assertEquals(4, answer.read<Int>("$.page.total"))
    }

    @Test
    fun `TC-ASO-073-02 filters`() {
        val org = Org()
        tenant0 = org.tenant
        val a = org.live()
        val b = org.live()
        val c = org.live()
        write(org, a, "AUTORIZADA", "2027-01-30", "R-1", "EX-$NUM_YEAR-000001")
        write(org, b, "PENDIENTE", "2027-02-28", "R-2", "EX-$NUM_YEAR-000002")
        write(org, c, "PENDIENTE", "2027-01-30", "R-3", "EX-$NUM_YEAR-000003")
        write(org, a, "REVOCADA", "2027-01-30", "R-4", "EX-$NUM_YEAR-000004")
        assertEquals(2, listOf(org, "status" to "PENDIENTE").read<List<Any>>("$.items").size)
        assertEquals(3, listOf(org, "status" to "PENDIENTE", "status" to "AUTORIZADA").read<List<Any>>("$.items").size)
        assertEquals(2, listOf(org, "loanId" to a.id).read<List<Any>>("$.items").size)
        assertEquals(1, listOf(org, "dueFrom" to "2027-02-01").read<List<Any>>("$.items").size)
        assertEquals(1, listOf(org, "status" to "PENDIENTE", "loanId" to b.id, "dueFrom" to "2027-02-01").read<List<Any>>("$.items").size)
        assertEquals(3, listOf(org, "dueTo" to "2027-01-30").read<List<Any>>("$.items").size)
    }

    @Test
    fun `TC-ASO-073-03 sort, ties, invalid values`() {
        val org = Org()
        tenant0 = org.tenant
        val a = org.live()
        val b = org.live()
        val c = org.live()
        write(org, a, "PENDIENTE", "2027-01-30", "R-1", "EX-$NUM_YEAR-000001", 300)
        write(org, b, "PENDIENTE", "2027-01-30", "R-2", "EX-$NUM_YEAR-000002", 900)
        write(org, c, "PENDIENTE", "2027-01-30", "R-3", "EX-$NUM_YEAR-000003", 600)
        assertEquals(listOf(900, 600, 300), listOf(org, "sort" to "-amount").read<List<Int>>("$.items[*].amount"))
        // Equal due dates and statuses: the number breaks the tie, then the id.
        assertEquals(
            listOf("EX-$NUM_YEAR-000001", "EX-$NUM_YEAR-000002", "EX-$NUM_YEAR-000003"),
            listOf(org).read<List<String>>("$.items[*].number"),
        )
        listOf(org, "sort" to "name").code(400, "SORT_FIELD_INVALID").andExpect(jsonPath("$.params.field").value("name"))
        listOf(org, "status" to "OTRO").code(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("status"))
        listOf(org, "loanId" to "x").code(400, "QUERY_PARAM_INVALID")
        listOf(org, "dueFrom" to "2027-13-01").code(400, "QUERY_PARAM_INVALID")
        listOf(org, "foo" to "1").code(400, "QUERY_PARAM_INVALID")
        listOf(org, "size" to "201").code(400, "PAGE_SIZE_INVALID")
        val page = listOf(org, "page" to "1", "size" to "2").ok()
        assertEquals(true, page.read<Boolean>("$.page.hasNext"))
        assertEquals(1, listOf(org, "page" to "2", "size" to "2").read<List<Any>>("$.items").size)
    }

    @Test
    fun `TC-ASO-073-04 permission, gate and tenant`() {
        val org = Org()
        val other = Org()
        tenant0 = other.tenant
        write(other, other.live(), "PENDIENTE", "2027-01-30", "R-1", "EX-$NUM_YEAR-000001")
        val nobody = org.person(AsoPermissions.PAYMENT_CREATE)
        forbidden(nobody.client.get("$base/exceptions"), AsoPermissions.LOAN_READ)
        assertEquals(0, listOf(org).read<List<Any>>("$.items").size)
        val bare = Org(enabled = false)
        bare.reader.client
            .get("$base/exceptions")
            .code(409, "ASO_NOT_ENABLED")
    }
}
