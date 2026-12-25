package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * V344 N-103 (UC-SAL-036 E11, UC-SAL-070, BR-SAL-039, migration `sal_sale_note_goods_outcome`): a credit note that takes units back
 * says what happened to them and cites the warehouse's receipt, which only a cash refund at the till may leave out.
 */
class SaleNoteGoodsApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    /** 10 units at 5 000 cents, on credit. */
    private fun goodsSale(c: SalesCompany): String = c.issued(c.body(listOf(c.line(c.goods, 10_000, 5_000)), customer = c.credit))

    /** The same, paid in cash by a named customer. */
    private fun cashGoodsSale(c: SalesCompany): String =
        c.issued(c.cash(listOf(c.line(c.goods, 10_000, 5_000)), customer = c.customer(limit = 0)))

    private fun SaleNoteDesk.oneBack(
        sale: String,
        goods: String,
        form: String = "SALDO",
        extra: String = "",
    ): String =
        body(
            sale,
            lines = goodsLines(1 to 1000L),
            reasonKind = "DEVOLUCION",
            form = form,
            reason = "Devuelto",
            extra = extra,
            goods = goods,
        )

    private fun SaleNoteDesk.preview(
        body: String,
        by: TestClient,
    ) = by.post("$SALE_NOTES/credit/preview", body)

    /** [body] is refused for [faults], by the request and by the preview alike. */
    private fun SaleNoteDesk.refusedBoth(
        body: String,
        vararg faults: Pair<String, String>,
        by: TestClient = requester,
    ) {
        request(body, by).expectError(400, "VALIDATION_FAILED").also { assertEquals(faults.toSet(), it.fieldErrors(), body) }
        // The preview has no co-signature.
        val previewed = body.replace(Regex(""","coSignatureId":"[^"]*""""), "")
        preview(previewed, by).expectError(400, "VALIDATION_FAILED").also { assertEquals(faults.toSet(), it.fieldErrors(), previewed) }
    }

    /** The goods fields of the note [id] as its page answers them. */
    private fun SaleNoteDesk.goodsOf(id: String): Pair<String?, String?> {
        val body = note(id).andExpect(status().isOk).body()
        return JsonPath.read<String?>(body, "$.goodsOutcome") to JsonPath.read<String?>(body, "$.goodsReference")
    }

    private fun proof(
        c: SalesCompany,
        sale: String,
        total: Long,
        by: TestClient,
    ): String {
        val boss = TestUsers.createUser(c.tenant, SALE_NOTE_AUTHORIZE)
        val body =
            by
                .post(
                    "/api/v1/auth/co-signatures",
                    """{"purpose":"CREDIT_NOTE","subject":{"saleId":"$sale","refundForm":"EFECTIVO","total":$total},""" +
                        """"reason":"Autorizado en caja","email":"${boss.email}","password":"${TestUsers.PASSWORD}"}""",
                ).andExpect(status().isCreated)
                .body()
        return """"coSignatureId":"${JsonPath.read<String>(body, "$.id")}""""
    }

    private val unsaid = "goodsOutcome" to "REQUIRED"
    private val neither = arrayOf("goodsOutcome" to "NOT_ALLOWED_VALUE", "goodsReference" to "NOT_ALLOWED_VALUE")

    @Test
    fun `TC-SAL-036-62 units that come back need the outcome, and the receipt when the warehouse got them, on the balance and to a bank`() {
        val c = company()
        val n = notes(c)
        val clerk = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "bank.read")
        val sale = goodsSale(c)
        val paid = cashGoodsSale(c)
        val bank = """"bankAccountId":"${c.bank}","reference":"TRF-1""""
        listOf(Triple(sale, "SALDO", ""), Triple(paid, "BANCO", bank)).forEach { (on, form, extra) ->
            n.refusedBoth(n.oneBack(on, "", form, extra), unsaid, by = clerk)
            n.refusedBoth(n.oneBack(on, n.goods(reference = null), form, extra), "goodsReference" to "REQUIRED", by = clerk)
            n.refusedBoth(n.oneBack(on, n.goods(outcome = null), form, extra), "goodsOutcome" to "REQUIRED", by = clerk)
            n.refusedBoth(n.oneBack(on, n.goods("FUERA"), form, extra), "goodsOutcome" to "NOT_ALLOWED_VALUE", by = clerk)
        }
        // An annulment takes the units back too.
        n.refusedBoth(n.body(sale, lines = null, reasonKind = "ANULACION"), unsaid, by = clerk)
        assertEquals(0L, n.count())
        assertNull(c.counter("NCV"))

        // With both, either outcome is requested; a refused request claimed no bank reference.
        listOf("RECIBIDA", "NO_SALIO").forEach { outcome ->
            val id = n.requested(n.oneBack(sale, n.goods(outcome, "REC-$outcome")), clerk)
            assertEquals(outcome to "REC-$outcome", n.goodsOf(id))
        }
        // Goods that never left may have no receipt, on every form (V344:N-103c).
        val nameless = n.requested(n.oneBack(sale, n.goods("NO_SALIO", null)), clerk)
        assertEquals("NO_SALIO" to null, n.goodsOf(nameless))
        n.authorized(nameless)
        n.preview(n.oneBack(paid, n.goods("NO_SALIO", null), "BANCO", bank), clerk).andExpect(status().isOk)
        val byBank = n.requested(n.oneBack(paid, n.goods("NO_SALIO", "ACTA-7"), "BANCO", bank), clerk)
        assertEquals("NO_SALIO" to "ACTA-7", n.goodsOf(byBank))
        n.preview(n.body(sale, lines = null, reasonKind = "ANULACION", goods = n.goods()), clerk).andExpect(status().isOk)
        val whole = n.requested(n.body(goodsSale(c), lines = null, reasonKind = "ANULACION", goods = n.goods()), clerk)
        assertEquals("RECIBIDA" to "REC-001", n.goodsOf(whole))
    }

    @Test
    fun `TC-SAL-036-62 a cash refund at the till needs the outcome and may leave out the receipt`() {
        val c = company()
        val n = notes(c)
        val till = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "cash.operate")
        c.openSession(till, float = 50_000).andExpect(status().isCreated)
        val sale = cashGoodsSale(c)
        val first = proof(c, sale, 5_000, till)
        n.refusedBoth(n.oneBack(sale, "", "EFECTIVO", first), "goodsOutcome" to "REQUIRED", by = till)
        n.refusedBoth(n.oneBack(sale, n.goods(outcome = null), "EFECTIVO", first), "goodsOutcome" to "REQUIRED", by = till)
        // The refusals consumed no proof: the same one authorises the note, with no receipt.
        val without = n.requested(n.oneBack(sale, n.goods("NO_SALIO", null), "EFECTIVO", first), till)
        assertEquals("AUTORIZADA", n.status(without))
        assertEquals("NO_SALIO" to null, n.goodsOf(without))
        val named = n.requested(n.oneBack(sale, n.goods(), "EFECTIVO", proof(c, sale, 5_000, till)), till)
        assertEquals("RECIBIDA" to "REC-001", n.goodsOf(named))
        // Blank is absent; a short one is still refused.
        n.refusedBoth(
            n.oneBack(sale, n.goods(reference = "ab"), "EFECTIVO", proof(c, sale, 5_000, till)),
            "goodsReference" to "TOO_SHORT",
            by = till,
        )
        val blank = n.requested(n.oneBack(sale, n.goods(reference = "   "), "EFECTIVO", proof(c, sale, 5_000, till)), till)
        assertEquals("RECIBIDA" to null, n.goodsOf(blank))
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-036-62 the receipt is one trimmed line of 3 to 80 characters`() {
        val c = company()
        val n = notes(c)
        val sale = goodsSale(c)

        fun with(reference: String) = n.oneBack(sale, n.goods(reference = reference))
        n.refusedBoth(with("   "), "goodsReference" to "REQUIRED")
        n.refusedBoth(with("ab"), "goodsReference" to "TOO_SHORT")
        n.refusedBoth(with("   ab   "), "goodsReference" to "TOO_SHORT")
        // Two characters of four UTF-16 units: counted as characters, as the database counts them.
        n.refusedBoth(with("📦📦"), "goodsReference" to "TOO_SHORT")
        n.refusedBoth(with("a".repeat(81)), "goodsReference" to "TOO_LONG")
        n.refusedBoth(with("""AB\nCD"""), "goodsReference" to "INVALID_FORMAT")
        n.refusedBoth(with("""AB\tCD"""), "goodsReference" to "INVALID_FORMAT")
        n.refusedBoth(n.oneBack(sale, """"goodsOutcome":"RECIBIDA","goodsReference":12345"""), "goodsReference" to "INVALID_FORMAT")
        assertEquals(0L, n.count())
        assertEquals("abc", n.goodsOf(n.requested(with("abc"))).second)
        assertEquals("xyz", n.goodsOf(n.requested(with("   xyz   "))).second)
        assertEquals("a".repeat(80), n.goodsOf(n.requested(with("a".repeat(80)))).second)
        assertEquals("📦📦📦", n.goodsOf(n.requested(with("📦📦📦"))).second)
    }

    @Test
    fun `TC-SAL-036-62 a note that takes no units back refuses both fields, and a debit note has neither`() {
        val c = company()
        val n = notes(c)
        val goods = goodsSale(c)
        val services = n.sale(100_000)
        listOf(
            // A discount or an error on goods, a return and an annulment of services: nothing comes back.
            n.body(goods, lines = n.lines(1 to 1_000L)),
            n.body(goods, lines = n.lines(1 to 1_000L), reasonKind = "ERROR"),
            n.body(services, lines = n.lines(1 to 1_000L), reasonKind = "DEVOLUCION"),
            n.body(services, lines = null, reasonKind = "ANULACION"),
        ).forEach { body ->
            val open = body.dropLast(1)
            n.refusedBoth("$open,${n.goods()}}", *neither)
            n.refusedBoth("$open,${n.goods(reference = null)}}", "goodsOutcome" to "NOT_ALLOWED_VALUE")
            n.refusedBoth("$open,${n.goods(outcome = null)}}", "goodsReference" to "NOT_ALLOWED_VALUE")
        }
        assertEquals(0L, n.count())
        // Without them, and with a blank receipt, they are requested and say nothing.
        val discount = n.requested(n.body(goods, lines = n.lines(1 to 1_000L), goods = """"goodsReference":"   """"))
        assertEquals(null to null, n.goodsOf(discount))
        val annulment = n.requested(n.body(services, lines = null, reasonKind = "ANULACION"))
        assertEquals(null to null, n.goodsOf(annulment))
        // A debit note's body has no such fields.
        n
            .requestDebit(n.debitBody(goods, extra = n.goods()))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("goodsOutcome" to "UNKNOWN_FIELD", "goodsReference" to "UNKNOWN_FIELD"), it.fieldErrors()) }
        assertEquals(null to null, n.goodsOf(n.debitRequested(n.debitBody(goods))))
    }

    @Test
    fun `TC-SAL-036-62 both outcomes move the stock and post alike, and the note's page, list and audit say which`() {
        val c = company()
        val n = notes(c)
        val (received, never) =
            listOf("RECIBIDA", "NO_SALIO").map { outcome ->
                val id = n.requested(n.oneBack(goodsSale(c), n.goods(outcome, "REC-9")))
                n.authorized(id)
                id
            }

        fun moved(id: String) = n.movements(id).map { listOf(it["kind"], it["quantity_in"], it["value_in"]) }
        assertEquals(moved(received), moved(never))
        assertEquals("DEVOLUCION_VENTA", moved(never).single()[0])
        assertEquals(n.lines(received), n.lines(never))

        fun cost(id: String) = c.entryLines(checkNotNull(n.costEntry(id))["id"]).map { listOf(it["code"], it["debit"], it["credit"]) }
        assertEquals(cost(received), cost(never))

        assertEquals("NO_SALIO" to "REC-9", n.goodsOf(never))
        val list =
            n.reader
                .get(SALE_NOTES, "sort" to "number")
                .andExpect(status().isOk)
                .body()
        assertEquals(listOf("RECIBIDA", "NO_SALIO"), JsonPath.read<List<String>>(list, "$.items[*].goodsOutcome"))
        assertEquals(listOf("REC-9", "REC-9"), JsonPath.read<List<String>>(list, "$.items[*].goodsReference"))
        val audit =
            c
                .query(
                    "SELECT after->>'goodsOutcome' AS outcome, after->>'goodsReference' AS reference FROM audit_event " +
                        "WHERE action = 'sale_note.request' AND entity_id = ?::uuid",
                    never,
                ).single()
        assertEquals("NO_SALIO" to "REC-9", audit["outcome"] to audit["reference"])
    }

    @Test
    fun `TC-SAL-036-62 another company sees neither the note nor its sale`() {
        val c = company()
        val n = notes(c)
        val sale = goodsSale(c)
        val id = n.requested(n.oneBack(sale, n.goods()))
        val other = notes(company())
        other.note(id).andExpect(status().isNotFound)
        other.reader
            .get(SALE_NOTES)
            .andExpect(status().isOk)
            .also { assertEquals(0, JsonPath.read<List<Any>>(it.body(), "$.items").size) }
        other.refusedBoth(other.oneBack(sale, other.goods()), "saleId" to "REFERENCE_NOT_FOUND")
    }

    /**
     * Leaves [id] as a note requested before the goods were asked: both fields empty. No writer can do it, so the owner does, with the
     * note's guard off for the transaction.
     */
    private fun fromBefore(
        c: SalesCompany,
        id: String,
    ) = c.owner(
        "ALTER TABLE sale_note DISABLE TRIGGER sale_note_guard_tg",
        "UPDATE sale_note SET goods_outcome = NULL, goods_reference = NULL WHERE id = '$id'",
        "SET CONSTRAINTS ALL IMMEDIATE",
        "ALTER TABLE sale_note ENABLE TRIGGER sale_note_guard_tg",
    )

    @Test
    fun `TC-SAL-036-62 a note from before, with goods and nothing said, is authorised, rejected, withdrawn and cancelled`() {
        val c = company()
        val n = notes(c)
        val sale = goodsSale(c)
        val (authorised, rejected, withdrawn) =
            (1..3).map { n.requested(n.oneBack(sale, n.goods())).also { fromBefore(c, it) } }
        assertEquals(null to null, n.goodsOf(authorised))
        n.authorized(authorised)
        n.reject(rejected).andExpect(status().isOk)
        n.withdraw(withdrawn).andExpect(status().isOk)
        n.void(authorised).andExpect(status().isOk)
        assertEquals(listOf("ANULADA", "RECHAZADA", "RETIRADA"), listOf(authorised, rejected, withdrawn).map { n.status(it) })
        assertEquals(null to null, n.goodsOf(authorised))
        assertEquals(emptyList<Any>(), c.drift())
    }

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    /**
     * The owner writes a copy of the pending note [source] as the application would, with its number and round, changed by [change]:
     * the message of the refusal, or null when the database takes it.
     */
    private fun copied(
        c: SalesCompany,
        source: String,
        change: String?,
        vararg first: String,
    ): String? {
        val copy = UUID.randomUUID()
        val round = UUID.randomUUID()
        val requester = UUID.randomUUID()
        val year = c.today().year
        val next = checkNotNull(c.counter("NCV", year)) + 1
        return c.ownerError(
            *first,
            "UPDATE number_sequence SET last_value = $next WHERE type = 'NCV' AND year = $year",
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', '${c.tenant}', " +
                "'SALE_NOTE', '$copy', 1, '2026-01-01')",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', 'SUBMIT', " +
                "'$requester', '2026-01-01')",
            "CREATE TEMP TABLE forged ON COMMIT DROP AS SELECT * FROM sale_note WHERE id = '$source'",
            "UPDATE forged SET id = '$copy', number = 'NCV-$year-${"%06d".format(next)}', current_round_id = '$round', " +
                "created_by = '$requester', updated_by = '$requester'" + (change?.let { ", $it" } ?: ""),
            "INSERT INTO sale_note SELECT * FROM forged",
            "INSERT INTO sale_note_line SELECT tenant_id, '$copy', line_no, sale_id, sale_line_no, quantity_returned, amount, base, vat " +
                "FROM sale_note_line WHERE note_id = '$source'",
        )
    }

    @Test
    fun `TC-SAL-036-63 the database keeps the goods fields, whoever writes`() {
        val c = company()
        val n = notes(c)
        val sale = goodsSale(c)
        val goods = n.requested(n.oneBack(sale, n.goods()))
        val discount = n.requested(n.body(sale, lines = n.lines(1 to 1_000L)))
        val debit = n.debitRequested(n.debitBody(sale))
        val free = "ALTER TABLE sale_note DISABLE TRIGGER sale_note_guard_tg"

        // The row: the domain, the text, and which note carries what.
        fun set(
            id: String,
            assignment: String,
        ) = "UPDATE sale_note SET $assignment WHERE id = '$id'"
        c.refused("sale_note_goods_outcome_ck", free, set(goods, "goods_outcome = 'FUERA'"))
        listOf("'ab'", "' REC-1'", "'REC-1 '", "'   '", "repeat('a', 81)", "E'RE\\tC'").forEach {
            c.refused("sale_note_goods_reference_ck", free, set(goods, "goods_reference = $it"))
        }
        c.refused("sale_note_goods_shape_ck", free, set(goods, "goods_outcome = NULL"))
        c.refused("sale_note_goods_shape_ck", free, set(goods, "goods_reference = NULL"))
        c.refused("sale_note_goods_shape_ck", free, set(discount, "goods_reference = 'REC-1'"))
        c.refused("sale_note_goods_shape_ck", free, set(debit, "goods_outcome = 'RECIBIDA', goods_reference = 'REC-1'"))
        // Goods the warehouse received go without a receipt on a cash refund only; goods that never left, on any form.
        c.refused("sale_note_goods_shape_ck", free, set(goods, "refund_form = 'BANCO', goods_reference = NULL"))

        // An outcome exactly when the note takes units back, at its insert: the copy unchanged is taken, so the refusals are the check's.
        val said = "what happened to the goods is said exactly when the note takes units back"
        assertNull(copied(c, goods, null))
        assertNull(copied(c, goods, "goods_outcome = 'NO_SALIO', goods_reference = NULL"))
        // Units back with nothing said: refused by the line itself, so running the deferred checks early opens no way round it.
        val silent = "a note says what happened to the goods before it takes units back"
        val nothing = "goods_outcome = NULL, goods_reference = NULL"
        assertTrue(checkNotNull(copied(c, goods, nothing)).contains(silent))
        assertTrue(checkNotNull(copied(c, goods, nothing, "SET CONSTRAINTS sale_note_goods_tg IMMEDIATE")).contains(silent))
        assertNull(copied(c, discount, null))
        assertTrue(checkNotNull(copied(c, discount, "goods_outcome = 'RECIBIDA', goods_reference = 'REC-1'")).contains(said))

        // Written once: the application has no grant, and the guard refuses the owner.
        assertEquals("42501", c.asApp("UPDATE sale_note SET goods_outcome = 'NO_SALIO' WHERE id = '$goods'"))
        assertEquals("42501", c.asApp("UPDATE sale_note SET goods_reference = 'REC-2' WHERE id = '$goods'"))
        c.refused("is not a change of BR-SAL-002", set(goods, "goods_outcome = 'NO_SALIO'"))
        c.refused("is not a change of BR-SAL-002", set(goods, "goods_reference = 'REC-2'"))
        n.authorized(goods)
        c.refused("is not a change of BR-SAL-002", set(goods, "goods_reference = 'REC-2', updated_at = now()"))
        assertEquals("RECIBIDA" to "REC-001", n.goodsOf(goods))
    }
}
