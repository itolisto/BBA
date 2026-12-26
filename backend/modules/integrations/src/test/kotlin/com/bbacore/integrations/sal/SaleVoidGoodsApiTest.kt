package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.pos.PosDesk
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * V344:N-103b (UC-SAL-004 E23, BR-SAL-039, migration `sal_sale_void_goods`): a void that puts units back in stock says what happened
 * to them, as a credit note does, and cites the warehouse's receipt, which only a cash sale counted in a cash session may leave out.
 */
class SaleVoidGoodsApiTest : SaleTestBase() {
    private fun said(
        outcome: String? = "RECIBIDA",
        reference: String? = "REC-001",
    ): String =
        listOfNotNull(
            outcome?.let { """"goodsOutcome":"$it"""" },
            reference?.let { """"goodsReference":"$it"""" },
        ).joinToString(",")

    private fun SalesCompany.askVoid(
        id: String,
        goods: String,
        by: TestClient = finance,
        version: Long = version(id),
        key: Map<String, String> = key(),
    ): ResultActions = by.post("$SALES/$id/void", """{"reason":"Error"${if (goods.isEmpty()) "" else ",$goods"}}""", ifMatch(version) + key)

    private fun ResultActions.refused(vararg faults: Pair<String, String>) =
        expectError(400, "VALIDATION_FAILED").also { assertEquals(faults.toSet(), it.fieldErrors()) }

    /** `goodsOutcome`, `goodsReference` and `voidReturnsGoods` as [answer] says them. */
    private fun goodsOf(answer: ResultActions): Triple<String?, String?, Boolean> {
        val body = answer.andExpect(status().isOk).body()
        return Triple(
            JsonPath.read<String?>(body, "$.goodsOutcome"),
            JsonPath.read<String?>(body, "$.goodsReference"),
            JsonPath.read<Boolean>(body, "$.voidReturnsGoods"),
        )
    }

    private fun SalesCompany.goodsOfPage(id: String) = goodsOf(sale(id))

    private fun SalesCompany.audited(
        action: String,
        id: String,
    ): Pair<Any?, Any?> =
        query(
            "SELECT after->>'goodsOutcome' AS outcome, after->>'goodsReference' AS reference FROM audit_event " +
                "WHERE action = ? AND entity_id = ?::uuid",
            action,
            id,
        ).single().let { it["outcome"] to it["reference"] }

    private fun SalesCompany.untouched(
        id: String,
        version: Long,
    ) {
        assertEquals(version, version(id))
        assertEquals("CERTIFICADO", felStatus(id))
        assertTrue(outbox(id).none { it["action"] == "CANCEL" })
        assertEquals(0, query("SELECT 1 FROM audit_event WHERE action = 'sale.void_request' AND entity_id = ?::uuid", id).size)
    }

    @Test
    fun `TC-SAL-004-40 a void of goods says what happened to them, and cites the receipt the warehouse gave`() {
        val c = company()
        val (first, second, third) = (1..3).map { c.issued(c.body()) }
        assertEquals(Triple(null, null, true), c.goodsOfPage(first))
        certifier.reset()
        c.askVoid(first, "").refused("goodsOutcome" to "REQUIRED")
        c.askVoid(first, said(reference = null)).refused("goodsReference" to "REQUIRED")
        c.askVoid(first, said(reference = "   ")).refused("goodsReference" to "REQUIRED")
        c.askVoid(first, said(outcome = null)).refused("goodsOutcome" to "REQUIRED")
        c.askVoid(first, said("FUERA")).refused("goodsOutcome" to "NOT_ALLOWED_VALUE")
        c.askVoid(first, said(reference = "ab")).refused("goodsReference" to "TOO_SHORT")
        c.askVoid(first, said(reference = "📦📦")).refused("goodsReference" to "TOO_SHORT")
        c.askVoid(first, said(reference = "a".repeat(81))).refused("goodsReference" to "TOO_LONG")
        c.askVoid(first, said(reference = """AB\nCD""")).refused("goodsReference" to "INVALID_FORMAT")
        c.askVoid(first, """"goodsOutcome":"RECIBIDA","goodsReference":12345""").refused("goodsReference" to "INVALID_FORMAT")
        // Every fault of the body in one answer: the reason and the goods.
        c.finance
            .post("$SALES/$first/void", """{"goodsOutcome":"FUERA"}""", ifMatch(c.version(first)) + key())
            .refused("reason" to "REQUIRED", "goodsOutcome" to "NOT_ALLOWED_VALUE")
        // The goods are asked before the version, as every other fault of the body is.
        c.askVoid(first, "", version = 1).refused("goodsOutcome" to "REQUIRED")
        assertEquals(0, certifier.cancelCalls.get())
        c.untouched(first, 2)

        val received = c.askVoid(first, said(reference = "  REC-001  "))
        assertEquals(Triple("RECIBIDA", "REC-001", false), goodsOf(received))
        assertEquals("ANULADO", received.read("$.felStatus"))
        val never = c.askVoid(second, said("NO_SALIO", null))
        assertEquals(Triple("NO_SALIO", null, false), goodsOf(never))
        val named = c.askVoid(third, said("NO_SALIO", "ACTA-7"))
        assertEquals(Triple("NO_SALIO", "ACTA-7", false), goodsOf(named))
        assertEquals(Triple("RECIBIDA", "REC-001", false), c.goodsOfPage(first))
        // Both outcomes move the stock alike.
        assertEquals(c.movements(first).map { it["kind"] }, c.movements(second).map { it["kind"] })
        assertEquals(listOf("VENTA", "ANULACION_VENTA"), c.movements(second).map { it["kind"] })
        for (action in listOf("sale.void_request", "sale.void")) {
            assertEquals("RECIBIDA" to "REC-001", c.audited(action, first))
            assertEquals("NO_SALIO" to null, c.audited(action, second))
        }
    }

    @Test
    fun `TC-SAL-004-41 a sale with no units to return takes neither field, and the other refusals keep their order`() {
        val c = company()
        val id = c.issued(c.body(listOf(c.line(c.service))))
        assertEquals(Triple(null, null, false), c.goodsOfPage(id))
        certifier.reset()
        c.askVoid(id, said()).refused("goodsOutcome" to "NOT_ALLOWED_VALUE", "goodsReference" to "NOT_ALLOWED_VALUE")
        c.askVoid(id, said("NO_SALIO", null)).refused("goodsOutcome" to "NOT_ALLOWED_VALUE")
        c.askVoid(id, said(outcome = null)).refused("goodsReference" to "NOT_ALLOWED_VALUE")
        assertEquals(0, certifier.cancelCalls.get())
        c.untouched(id, 2)
        // A blank reference is read as absent.
        assertEquals(Triple(null, null, false), goodsOf(c.askVoid(id, said(outcome = null, reference = "  "))))
        assertEquals(null to null, c.audited("sale.void", id))

        // A sale already annulled answers its state, whatever the goods fields say; its issuer and a person with no permission first.
        val goods = c.issued(c.body())
        c.void(goods).andExpect(status().isOk)
        c.askVoid(goods, "").expectError(409, "SAL_STATUS_INVALID")
        c.askVoid(id, said()).expectError(409, "SAL_STATUS_INVALID")
        val both = signedIn(c.tenant, SALE_READ, SALE_CREATE, SALE_VOID, "stock_cost.read", "journal.read", "bank.read")
        val own = c.issue(by = both).andExpect(status().isCreated).read<String>("$.id")
        c.askVoid(own, "", by = both).expectError(422, "JRN_VOID_BY_AUTHOR")
        c.askVoid(own, "", by = c.accountant).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-SAL-004-42 a cash sale counted in a cash session may leave the receipt out, and no other sale`() {
        val c = company()
        c.role("CARD_RECEIVABLES", PosDesk.CARD)

        fun received(json: String) = c.issued(c.cash(extra = """"receivedIn":$json"""))
        val atTill = c.issued(c.cash())
        val named = c.issued(c.cash(customer = c.customer(limit = 0)))
        val boss = signedIn(c.tenant, SALE_VOID_TILL, SALE_READ)
        val supervised = c.issued(c.cash())
        val card = received("""{"kind":"CARD","reference":"VOU-1"}""")
        val mixed = received("""{"kind":"MIXED","cashAmount":4000,"cardAmount":1000,"reference":"VOU-2"}""")
        val bank = received("""{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-1"}""")
        val credit = c.issued(c.body())

        for (id in listOf(card, mixed, bank, credit)) {
            c.askVoid(id, said(reference = null)).refused("goodsReference" to "REQUIRED")
            assertEquals("CERTIFICADO", c.felStatus(id))
        }
        for (id in listOf(atTill, named)) {
            c.askVoid(id, "").refused("goodsOutcome" to "REQUIRED")
            assertEquals(Triple("RECIBIDA", null, false), goodsOf(c.askVoid(id, said(reference = null))))
        }
        c.askVoid(supervised, "", by = boss).refused("goodsOutcome" to "REQUIRED")
        assertEquals(Triple("RECIBIDA", null, false), goodsOf(c.askVoid(supervised, said(reference = null), by = boss)))
        assertEquals(Triple("NO_SALIO", null, false), goodsOf(c.askVoid(bank, said("NO_SALIO", null))))
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-004-43 a refused cancellation clears the goods, a pending one keeps them, and a pending sale is asked before find`() {
        val c = company()
        val id = c.issued(c.body())
        certifier.refuseCode = "5.3"
        mode(SimulatedMode.REFUSE_CANCEL)
        c.askVoid(id, said()).expectError(422, "SAL_FEL_CANCEL_REFUSED")
        assertEquals(Triple(null, null, true), c.goodsOfPage(id))
        assertEquals("RECIBIDA" to "REC-001", c.audited("sale.void_request", id))

        // Asked again with another outcome, and left pending: the request says it, and the worker's completion keeps it.
        mode(SimulatedMode.UNREACHABLE)
        val pending = c.askVoid(id, said("NO_SALIO", null))
        assertEquals("ANULACION_PENDIENTE", pending.read("$.felStatus"))
        assertEquals(Triple("NO_SALIO", null, false), goodsOf(pending))
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("ANULADO", c.felStatus(id))
        assertEquals(Triple("NO_SALIO", null, false), c.goodsOfPage(id))
        assertEquals("NO_SALIO" to null, c.audited("sale.void", id))

        // A3: the goods are asked before the certifier's find.
        mode(SimulatedMode.TIMEOUT_AFTER_SUCCESS)
        val issuing = c.issued(c.body())
        mode(SimulatedMode.SUCCEED)
        assertEquals("PENDIENTE", c.felStatus(issuing))
        assertEquals(Triple(null, null, true), c.goodsOfPage(issuing))
        val version = c.version(issuing)
        certifier.reset()
        c.askVoid(issuing, "").refused("goodsOutcome" to "REQUIRED")
        assertEquals(0, certifier.findCalls.get())
        assertEquals("PENDIENTE", c.felStatus(issuing))
        assertEquals(Triple("RECIBIDA", "REC-2", false), goodsOf(c.askVoid(issuing, said(reference = "REC-2"), version = version)))
    }

    /**
     * Leaves [id] as a void asked before the goods were: both fields empty. No writer can do it, so the owner does, with the sale's
     * guard off for the transaction.
     */
    private fun SalesCompany.fromBefore(id: String) =
        owner(
            "ALTER TABLE sale DISABLE TRIGGER sale_guard_tg",
            "UPDATE sale SET goods_outcome = NULL, goods_reference = NULL WHERE id = '$id'",
            "SET CONSTRAINTS ALL IMMEDIATE",
            "ALTER TABLE sale ENABLE TRIGGER sale_guard_tg",
        )

    @Test
    fun `TC-SAL-004-44 a void pending from before the goods were asked completes, or is refused and asked again`() {
        val c = company()
        val (completed, refused) = (1..2).map { c.issued(c.body()) }

        fun askedBefore(id: String) {
            mode(SimulatedMode.UNREACHABLE)
            c.void(id).andExpect(status().isOk)
            c.fromBefore(id)
            assertEquals("ANULACION_PENDIENTE", c.felStatus(id))
            assertEquals(Triple(null, null, false), c.goodsOfPage(id))
        }
        askedBefore(completed)
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("ANULADO", c.felStatus(completed))
        assertEquals(Triple(null, null, false), c.goodsOfPage(completed))
        assertEquals(null to null, c.audited("sale.void", completed))

        askedBefore(refused)
        certifier.refuseCode = "5.3"
        mode(SimulatedMode.REFUSE_CANCEL)
        runWorkerFor(c)
        assertEquals("CERTIFICADO", c.felStatus(refused))
        assertEquals(Triple(null, null, true), c.goodsOfPage(refused))
    }

    @Test
    fun `TC-SAL-004-45 another company's sale is not found, with the goods fields or without`() {
        val c = company()
        val id = c.issued(c.body())
        val other = company()
        for (goods in listOf("", said(), said("NO_SALIO", null))) {
            other.askVoid(id, goods, version = 2).expectError(404, "RESOURCE_NOT_FOUND")
        }
        c.untouched(id, 2)
    }

    private fun request(
        id: String,
        goods: String,
    ) = "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
        "void_requested_by = gen_random_uuid(), ${goods}version = version + 1 WHERE id = '$id'"

    private fun outcome(
        value: String,
        reference: String? = null,
    ) = "goods_outcome = '$value', goods_reference = ${reference?.let { "'$it'" } ?: "NULL"}, "

    private fun SalesCompany.refusedByDatabase(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    @Test
    fun `TC-SAL-004-46 the database keeps the goods of a void, whoever writes`() {
        val c = company()
        val goods = c.issued(c.body())
        val service = c.issued(c.body(listOf(c.line(c.service))))
        val cash = c.issued(c.cash())
        val said = "a void says what happened to the goods exactly when it puts units back in stock"

        // The request: an outcome exactly when units come back, whatever is run early.
        c.refusedByDatabase(said, request(goods, ""))
        c.refusedByDatabase(said, "SET CONSTRAINTS ALL IMMEDIATE", request(goods, ""))
        c.refusedByDatabase(said, request(service, outcome("NO_SALIO")))
        // A switched tenant sees no sale: nothing is written.
        c.owner("SET LOCAL app.tenant_id = '${java.util.UUID.randomUUID()}'", request(goods, ""))
        assertEquals("CERTIFICADO", c.felStatus(goods))
        // Fail closed: with the sale visible and its lines hidden, no line is not read as no goods. The last statement puts FORCE
        // back should the update ever pass.
        c.refusedByDatabase(
            "0 of its 1 lines are visible to the check of its goods",
            "ALTER TABLE sale NO FORCE ROW LEVEL SECURITY",
            "SET LOCAL app.tenant_id = '${java.util.UUID.randomUUID()}'",
            request(goods, ""),
            "ALTER TABLE sale FORCE ROW LEVEL SECURITY",
        )
        // The row's own rules: the domain, the text, and the receipt of what the warehouse received.
        c.refusedByDatabase("sale_goods_outcome_ck", request(goods, outcome("FUERA", "REC-1")))
        listOf("ab", " REC-1", "REC-1 ", "a".repeat(81)).forEach {
            c.refusedByDatabase("sale_goods_reference_ck", request(goods, outcome("RECIBIDA", it)))
        }
        c.refusedByDatabase("sale_goods_shape_ck", request(goods, outcome("RECIBIDA")))
        c.refusedByDatabase(said, request(goods, "goods_reference = 'REC-1', "))
        // A reference with no outcome passes the guard where no units return: the row refuses it.
        c.refusedByDatabase("sale_goods_shape_ck", request(service, "goods_reference = 'REC-1', "))
        // With the guard off, the row itself holds them empty outside a void.
        c.refusedByDatabase(
            "sale_goods_shape_ck",
            "ALTER TABLE sale DISABLE TRIGGER sale_guard_tg",
            "UPDATE sale SET goods_outcome = 'NO_SALIO' WHERE id = '$goods'",
        )
        // Nothing outside the request writes them: the application holds the grant, the guard refuses it.
        c.refusedByDatabase(
            "is not a change of BR-SAL-010",
            "UPDATE sale SET goods_outcome = 'NO_SALIO', version = version + 1 WHERE id = '$goods'",
        )
        assertEquals("23514", c.asApp("UPDATE sale SET goods_outcome = 'NO_SALIO', version = version + 1 WHERE id = '$goods'"))
        assertEquals("23514", c.asApp(request(goods, "")))
        assertNull(c.asApp(request(goods, outcome("NO_SALIO"))))
        assertNull(c.asApp(request(cash, outcome("RECIBIDA"))), "a cash sale counted in a session needs no receipt")
        assertNull(c.asApp(request(service, "")))

        // Kept once the certifier accepts, cleared when it refuses.
        mode(SimulatedMode.UNREACHABLE)
        c.void(goods).andExpect(status().isOk)
        val refusal =
            "UPDATE sale SET fel_status = 'CERTIFICADO', fel_cancel_refusal_code = 'x', void_reason = NULL, " +
                "void_requested_at = NULL, void_requested_by = NULL, version = version + 1 WHERE id = '$goods'"
        c.refusedByDatabase("sale_goods_shape_ck", refusal)
        c.refusedByDatabase(
            "is not a change of BR-SAL-010",
            "UPDATE sale SET goods_outcome = 'RECIBIDA', goods_reference = 'REC-9', version = version + 1 WHERE id = '$goods'",
        )
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals(Triple("NO_SALIO", null, false), c.goodsOfPage(goods))
        c.refusedByDatabase(
            "is not a change of BR-SAL-010",
            "UPDATE sale SET goods_outcome = NULL, version = version + 1 WHERE id = '$goods'",
        )
    }
}
