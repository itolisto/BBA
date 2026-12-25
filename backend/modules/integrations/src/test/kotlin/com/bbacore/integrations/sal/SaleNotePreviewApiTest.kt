package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.random.Random

/**
 * V344 N-108 (T-NOTE stage N2): a credit note's entry is seen before it posts, in the preview (UC-SAL-070) and on a pending note
 * (UC-SAL-035), and it is the entry that posts. The clock is noon of 2026-11-26 in Guatemala; every person is invented.
 */
class SaleNotePreviewApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    /** An entry's line as (account code, debit, credit). */
    private data class Line(
        val code: String,
        val debit: Long,
        val credit: Long,
    )

    /** What an answer shows of the note's posting, at [path] of its body. */
    private class Shown(
        val body: String,
        private val path: String = "$",
    ) {
        private val node: Map<String, Any?> = JsonPath.read(body, path)

        fun has(field: String): Boolean = node.containsKey(field)

        fun number(field: String): Long? = (node[field] as Number?)?.toLong()

        fun flag(field: String): Boolean = node[field] as Boolean

        fun lines(field: String = "entry"): List<Line> =
            JsonPath.read<List<Map<String, Any?>>>(body, "$path.$field").map {
                Line(it["accountCode"] as String, (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong())
            }

        fun refusal(): String? = (node["refusal"] as Map<*, *>?)?.get("code") as String?

        fun figures() = listOf("base", "vat", "total", "balanceLowered", "refundOwed").map { number(it) }
    }

    /** A cash sale of 3 units at 5 000 cents to a named customer (the consumer final's takes no note, V344:R-74). */
    private fun SalesCompany.cashSale(): String = issued(cash(listOf(line(goods, 3000, 5_000)), customer = customer(limit = 0)))

    private companion object {
        /** Every table a request, an authorisation or a stock movement of a note locks a row of. */
        val LOCKED =
            listOf(
                "sale",
                "sale_note",
                "customer",
                "customer_balance",
                "customer_refund_movement",
                "cash_session",
                "product",
                "stock_balance",
                "bank_account",
                "account",
                "accounting_period",
                "journal_entry",
                "number_sequence",
                "approval_round",
                "system_account",
            )
    }

    private class Desk(
        val r: RefundDesk,
        /** Requests, previews and may see the accounts and the cost. */
        val clerk: TestClient,
    ) {
        val c = r.c
        val n = r.notes

        fun preview(
            body: String,
            by: TestClient = clerk,
        ): ResultActions = by.post("$SALE_NOTES/credit/preview", body)

        fun previewed(
            body: String,
            by: TestClient = clerk,
        ): Shown = Shown(preview(body, by).andExpect(status().isOk).body())

        /** The `posting` of `GET /sale-notes/{id}`, or null when the answer has none. */
        fun posting(
            id: String,
            by: TestClient = clerk,
        ): Shown? {
            val body = n.note(id, by).andExpect(status().isOk).body()
            return if (JsonPath.read<Map<String, Any?>>(body, "$").containsKey("posting")) Shown(body, "$.posting") else null
        }

        fun posted(id: String): List<Line> = n.lines(id).map { Line(it.first as String, it.second, it.third) }

        fun postedCost(id: String): List<Line> =
            n.costEntry(id)?.let { entry ->
                c.entryLines(entry["id"]).map { Line(it["code"] as String, it["debit"].long(), it["credit"].long()) }
            } ?: emptyList()

        /** [shown]'s entry and cost entry are what the note [id] posted. */
        fun same(
            shown: Shown,
            id: String,
            why: String,
        ) {
            assertEquals(posted(id), shown.lines(), "$why: the entry")
            assertEquals(postedCost(id), shown.lines("costEntry"), "$why: the cost entry")
        }
    }

    private fun previewing(c: SalesCompany): Desk =
        Desk(
            RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) },
            signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "journal.read", "stock_cost.read", "bank.read", "cash.operate"),
        )

    /** Previews [body], then requests and authorises the same note: the two answers and what posted are one. Answers the preview. */
    private fun Desk.previewThenPost(
        body: String,
        why: String,
    ): Shown {
        val preview = previewed(body)
        assertFalse(preview.has("refusal"), "$why: ${preview.body}")
        val id = n.requested(body, clerk)
        val pending = checkNotNull(posting(id))
        assertEquals(preview.figures(), pending.figures(), "$why: the pending note's figures")
        assertEquals(preview.lines(), pending.lines(), "$why: the pending note's entry")
        assertEquals(preview.lines("costEntry"), pending.lines("costEntry"), "$why: the pending note's cost")
        n.authorized(id)
        same(preview, id, why)
        n.note(id).andExpect(status().isOk).also {
            assertEquals(preview.number("total"), it.read<Number>("$.total").toLong(), why)
            assertEquals(preview.number("base"), it.read<Number>("$.base").toLong(), why)
            assertEquals(preview.number("vat"), it.read<Number>("$.vat").toLong(), why)
        }
        return preview
    }

    @Test
    fun `TC-SAL-070-01 the previewed entry is the posted one on an unpaid, part-paid and paid credit sale`() {
        val c = company()
        val d = previewing(c)
        listOf(0L to (30_000L to 0L), 80_000L to (20_000L to 10_000L), 100_000L to (0L to 30_000L)).forEach { (paid, split) ->
            val sale = d.r.sale()
            if (paid > 0) d.r.paid(sale, paid)
            val before = d.r.figures(sale)
            val preview = d.previewThenPost(d.n.body(sale, lines = d.n.lines(1 to 30_000L)), "paid $paid")
            assertEquals(split.first to split.second, preview.number("balanceLowered") to preview.number("refundOwed"), "paid $paid")
            d.r.shows(sale, balance = before.first - split.first, owed = before.second + split.second)
            assertEquals(emptyList<Line>(), preview.lines("costEntry"))
        }
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-070-01 the previewed entry is the posted one on goods, a bank refund, an advance and a cash refund`() {
        val c = company()
        c.role("CUSTOMER_ADVANCES", "211020101")
        val d = previewing(c)
        // Goods come back: the cost entry is previewed too, at a cost that does not divide evenly.
        val other = c.product("PRODUCTO", 4_000).also { c.opening(it, quantity = 7_000, value = 10_001) }
        val goods = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000), c.line(other, 3000, 4_000)), customer = c.credit))
        val returned =
            d.previewThenPost(
                d.n.body(goods, lines = d.n.goodsLines(1 to 1000L, 2 to 1000L), reasonKind = "DEVOLUCION", reason = "Dañado"),
                "goods",
            )
        assertEquals(4, returned.lines("costEntry").size)
        assertFalse(returned.flag("costEntryHidden"))

        // To a bank account, on a cash sale (only a cash sale's note refunds; a paid credit sale's is owed back, BR-SAL-050).
        val paid = c.cashSale()
        val bank = """"bankAccountId":"${c.bank}","reference":"TRF-1""""
        val byBank = d.previewThenPost(d.n.body(paid, lines = d.n.lines(1 to 5_000L), form = "BANCO", extra = bank), "bank")
        assertEquals(0L to 0L, byBank.number("balanceLowered") to byBank.number("refundOwed"))

        // A customer's advance.
        val advance =
            c.issued(
                c.body(
                    listOf("""{"description":"Anticipo 2027","amount":11200}"""),
                    c.credit,
                    "CONTADO",
                    extra = """"kind":"ANTICIPO"""",
                ),
            )
        d.previewThenPost(
            d.n.body(
                advance,
                lines = d.n.lines(1 to 4_480L),
                form = "BANCO",
                extra = """"bankAccountId":"${c.bank}","reference":"TRF-2"""",
            ),
            "advance",
        )

        // Cash at the till: previewed without the co-signature, posted by its own request.
        val cash = c.cashSale()
        val till = d.clerk
        val body =
            d.n.body(cash, lines = d.n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION", form = "EFECTIVO", reason = "Devuelto")
        // No open session: the same refusal as the request's.
        d.preview(body, till).expectError(409, "POS_SESSION_REQUIRED")
        c.openSession(till, float = 10_000).andExpect(status().isCreated)
        val preview = d.previewed(body, till)
        val boss = TestUsers.createUser(c.tenant, SALE_NOTE_AUTHORIZE)
        val proof =
            till
                .post(
                    "/api/v1/auth/co-signatures",
                    """{"purpose":"CREDIT_NOTE","subject":{"saleId":"$cash","refundForm":"EFECTIVO","total":5000},""" +
                        """"reason":"Autorizado en caja","email":"${boss.email}","password":"${TestUsers.PASSWORD}"}""",
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val id = d.n.requested(body.dropLast(1) + ""","coSignatureId":"$proof"}""", till)
        d.same(preview, id, "cash")
        assertEquals(5_000L, preview.number("total"))
        assertEquals(null, d.posting(id), "a posted note has no posting")
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-070-02 over random partial returns the previewed cost is the posted cost`() {
        val c = company()
        val d = previewing(c)
        val random = Random(70)
        val odd = c.product("PRODUCTO", 4_000).also { c.opening(it, quantity = 7_000, value = 10_001) }
        val sale =
            c.issued(
                c.body(
                    listOf(c.line(odd, 3000, 4_000), c.line(c.goods, 2000, 5_000), c.line(odd, 2500, 4_000)),
                    customer = c.credit,
                ),
            )
        // A later entry moves the product's average cost: a return is valued at its own exit, not at today's average.
        c.opening(c.product("PRODUCTO", 1_000), quantity = 1_000, value = 1_000)
        val left = mutableMapOf(1 to 3000L, 2 to 2000L, 3 to 2500L)
        val live = mutableListOf<Pair<String, Map<Int, Long>>>()
        var notes = 0
        var undone = 0
        while (notes < 14 && left.values.any { it > 0 }) {
            if (live.isNotEmpty() && random.nextInt(4) == 0) {
                val (id, took) = live.removeAt(random.nextInt(live.size))
                d.n.void(id).andExpect(status().isOk)
                took.forEach { (line, quantity) -> left.merge(line, quantity, Long::plus) }
                undone++
                continue
            }
            val open = left.filterValues { it > 0 }.keys.sorted()
            val took =
                open.shuffled(random).take(1 + random.nextInt(open.size)).sorted().associateWith { line ->
                    val most = left.getValue(line)
                    // Often all that is left, so the remainder's rule runs.
                    if (random.nextInt(3) == 0) most else 1 + random.nextLong(most)
                }
            val body =
                d.n.body(
                    sale,
                    lines = d.n.goodsLines(*took.map { it.key to it.value }.toTypedArray()),
                    reasonKind = "DEVOLUCION",
                    reason = "Devuelto",
                )
            val answer = d.preview(body)
            // A few thousandths can round to no money at all: the request refuses it as the preview does.
            if (answer.andReturn().response.status != 200) {
                assertEquals(
                    answer.andReturn().response.status,
                    d.n
                        .request(body, d.clerk)
                        .andReturn()
                        .response.status,
                )
                continue
            }
            val preview = Shown(answer.body())
            val id = d.n.requested(body, d.clerk)
            d.n.authorized(id)
            d.same(preview, id, "note $notes returning $took")
            took.forEach { (line, quantity) -> left.merge(line, -quantity, Long::plus) }
            live += id to took
            notes++
        }
        assertTrue(notes >= 6 && undone > 0, "the seed returns ($notes) and undoes ($undone)")
        assertEquals(emptyList<Any>(), c.drift())
    }

    /** Everything a request would write or number. */
    private fun SalesCompany.written(): Map<String, Any?> =
        listOf(
            "sale_note",
            "sale_note_line",
            "journal_entry",
            "journal_entry_line",
            "stock_movement",
            "bank_reference",
            "approval_round",
            "approval_step",
            "customer_refund_movement",
            "audit_event",
        ).associateWith { query("SELECT count(*) AS n FROM $it").single()["n"] } +
            mapOf(
                "numbers" to query("SELECT * FROM number_sequence ORDER BY 1, 2, 3").toString(),
                "sales" to query("SELECT id, version FROM sale ORDER BY id").toString(),
                "banks" to query("SELECT id, version FROM bank_account ORDER BY id").toString(),
            )

    @Test
    fun `TC-SAL-070-03 a preview writes nothing, takes no number and waits for no writer's lock`() {
        val c = company()
        c.role("CUSTOMER_ADVANCES", "211020101")
        val d = previewing(c)
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        val cash = c.cashSale()
        val advance =
            c.issued(
                c.body(
                    listOf("""{"description":"Anticipo 2027","amount":11200}"""),
                    c.credit,
                    "CONTADO",
                    extra = """"kind":"ANTICIPO"""",
                ),
            )
        val goodsBack = d.n.body(sale, lines = d.n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION", reason = "Devuelto")
        val bank = { reference: String -> """"bankAccountId":"${c.bank}","reference":"$reference"""" }
        c.openSession(d.clerk, float = 10_000).andExpect(status().isCreated)
        val bodies =
            listOf(
                goodsBack,
                d.n.body(cash, lines = d.n.lines(1 to 5_000L), form = "BANCO", extra = bank("TRF-1")),
                d.n.body(cash, lines = d.n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION", form = "EFECTIVO", reason = "Devuelto"),
                d.n.body(advance, lines = d.n.lines(1 to 4_480L), form = "BANCO", extra = bank("TRF-2")),
            )
        // A pending note, whose page shows what it would post.
        val pending = d.n.requested(goodsBack, d.clerk)
        val before = c.written()
        // Every row a writer of these notes would lock is held: the previews and the pending note's page answer all the same.
        TestTenants.asOwner(c.tenant) { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                LOCKED.forEach { statement.execute("SELECT 1 FROM $it WHERE tenant_id = '${c.tenant}' FOR UPDATE") }
                bodies.forEach { assertFalse(d.previewed(it).has("refusal"), it) }
                assertFalse(checkNotNull(d.posting(pending)).has("refusal"))
            }
            connection.rollback()
        }
        assertEquals(before, c.written())
        // The note requested after them takes the next number.
        val id = d.n.requested(goodsBack, d.clerk)
        d.n
            .note(id)
            .andExpect(status().isOk)
            .also { assertTrue(it.read<String>("$.number").endsWith("-000002"), it.body()) }
    }

    @Test
    fun `TC-SAL-070-03 what each permission sees, the request's refusals and another company`() {
        val c = company()
        val d = previewing(c)
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        val body = d.n.body(sale, lines = d.n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION", reason = "Devuelto")
        val amounts = listOf(4_464L, 536L, 5_000L, 5_000L, 0L)

        // Without journal.read: the amounts and the split, no account; absent, not empty.
        val cashier = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "stock_cost.read")
        val bare = d.previewed(body, cashier)
        assertEquals(amounts, bare.figures())
        assertTrue(bare.flag("entryHidden"))
        assertTrue(bare.flag("costEntryHidden"))
        assertFalse(bare.has("entry") || bare.has("costEntry"))
        // With no goods back there is no cost to hide, and still no account at all.
        val money = d.previewed(d.n.body(sale, lines = d.n.lines(1 to 1_000L)), cashier)
        assertFalse(money.flag("costEntryHidden"))
        assertFalse(money.has("entry") || money.has("costEntry"))
        // With journal.read, no stock_cost.read: the entry, not the cost.
        val books = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "journal.read")
        val entryOnly = d.previewed(body, books)
        assertFalse(entryOnly.flag("entryHidden"))
        assertTrue(entryOnly.flag("costEntryHidden"))
        assertFalse(entryOnly.has("costEntry"))
        assertEquals(
            listOf(Codes.SALES_RETURNS, Codes.VAT_DEBIT, Codes.RECEIVABLES),
            entryOnly.lines().map { it.code },
        )
        // Only who may request previews.
        d.preview(body, d.n.authoriser).andExpect(status().isForbidden)
        // The request's refusals, the co-signature aside, which the preview does not accept.
        d
            .preview(body.dropLast(1) + ""","coSignatureId":"${UUID.randomUUID()}"}""")
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("coSignatureId" to "UNKNOWN_FIELD"), it.fieldErrors()) }
        d
            .preview(d.n.body(sale, lines = d.n.goodsLines(1 to 3001L), reasonKind = "DEVOLUCION"))
            .expectError(422, "SAL_SALE_NOTE_RETURN_ABOVE_SOLD")
        d
            .preview(d.n.body(sale, lines = d.n.lines(1 to 1_000L), form = "BANCO", extra = """"bankAccountId":"${c.bank}""""))
            .expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED")
            .also { assertEquals("NOT_PAID", it.read<String>("$.params.reason")) }

        // The pending note, as each reads it.
        val id = d.n.requested(body, d.clerk)
        val seen = checkNotNull(d.posting(id, d.n.authoriser))
        assertEquals(amounts, seen.figures())
        assertTrue(seen.flag("entryHidden"))
        assertFalse(seen.has("entry") || seen.has("costEntry"))
        val controller = signedIn(c.tenant, SALE_NOTE_AUTHORIZE, "sale.read", "journal.read", "stock_cost.read")
        assertEquals(2, checkNotNull(d.posting(id, controller)).lines("costEntry").size)

        // Another company: the sale is no sale of theirs, the note no note.
        val other = company()
        val stranger = previewing(other).clerk
        d
            .preview(body, stranger)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("saleId" to "REFERENCE_NOT_FOUND"), it.fieldErrors()) }
        d.n.note(id, stranger).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-SAL-035-02 a pending note shows what it would post, and no other note does`() {
        val c = company()
        val d = previewing(c)
        val sale = d.r.sale()
        // A credit note, withdrawn.
        val withdrawn = d.n.requested(d.n.body(sale, lines = d.n.lines(1 to 10_000L)), d.clerk)
        assertEquals(listOf(8_929L, 1_071L, 10_000L, 10_000L, 0L), checkNotNull(d.posting(withdrawn)).figures())
        d.n.withdraw(withdrawn, by = d.clerk).andExpect(status().isOk)
        assertEquals(null, d.posting(withdrawn))
        // A debit note: its entry before it is authorised, no split, no goods.
        val debit = d.n.debitRequested(d.n.debitBody(sale), d.clerk)
        val shown = checkNotNull(d.posting(debit))
        assertEquals(listOf(8_929L, 1_071L, 10_000L, null, null), shown.figures())
        assertEquals(emptyList<Line>(), shown.lines("costEntry"))
        assertFalse(shown.has("balanceLowered") || shown.has("refundOwed"))
        d.n.authorized(debit)
        d.same(shown, debit, "debit note")
        assertEquals(null, d.posting(debit))
    }

    @Test
    fun `TC-SAL-038-50 a receipt before the authorisation changes the split, and a refused note still opens`() {
        val c = company()
        val d = previewing(c)
        val sale = d.r.sale()
        val id = d.n.requested(d.n.body(sale, lines = d.n.lines(1 to 30_000L)), d.clerk)
        val unpaid = checkNotNull(d.posting(id))
        assertEquals(30_000L to 0L, unpaid.number("balanceLowered") to unpaid.number("refundOwed"))
        d.r.paid(sale, 100_000)
        val paid = checkNotNull(d.posting(id))
        assertEquals(0L to 30_000L, paid.number("balanceLowered") to paid.number("refundOwed"))
        assertTrue(Codes.REFUNDS_PAYABLE in paid.lines().map { it.code }, paid.body)

        // The account of what is owed back is taken away: the note still opens, with the code the authorisation answers.
        c.role("CUSTOMER_REFUNDS_PAYABLE", null)
        val refused = checkNotNull(d.posting(id))
        assertEquals("SAL_SYSTEM_ACCOUNT_MISSING", refused.refusal())
        assertFalse(refused.has("entry") || refused.has("costEntry"))
        assertEquals(30_000L, refused.number("refundOwed"))
        d.n.authorize(id).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
        d.previewed(d.n.body(sale, lines = d.n.lines(1 to 1_000L))).also { assertEquals("SAL_SYSTEM_ACCOUNT_MISSING", it.refusal()) }
        c.role("CUSTOMER_REFUNDS_PAYABLE", Codes.REFUNDS_PAYABLE)
        d.n.authorized(id)
        d.same(paid, id, "after the receipt")
    }

    @Test
    fun `TC-SAL-070-01 what is owed back is previewed on the account the sale's first movement fixed`() {
        val c = company()
        val d = previewing(c)
        val sale = d.r.sale()
        d.r.paid(sale, 100_000)
        d.r.noted(sale, 10_000)
        // The role names another account now; the sale keeps its own.
        c.role("CUSTOMER_REFUNDS_PAYABLE", null)
        c.role("CUSTOMER_REFUNDS_PAYABLE", "211020101")
        val preview = d.previewThenPost(d.n.body(sale, lines = d.n.lines(1 to 20_000L)), "a second note")
        assertEquals(listOf(Codes.REFUNDS_PAYABLE), preview.lines().filter { it.credit > 0 }.map { it.code })
    }

    @Test
    fun `TC-SAL-035-02 a refusal with a field error is shown on the page of the pending note`() {
        val c = company()
        val d = previewing(c)
        val sale = c.cashSale()
        val bank = c.bankAccount(Codes.OTHER_BANK, "Banco de la prueba", true)
        val extra = """"bankAccountId":"$bank","reference":"TRF-9""""
        val id = d.n.requested(d.n.body(sale, lines = d.n.lines(1 to 5_000L), form = "BANCO", extra = extra), d.clerk)
        c.owner("UPDATE bank_account SET active = false, version = version + 1 WHERE id = '$bank'")
        val refused = checkNotNull(d.posting(id))
        assertEquals("VALIDATION_FAILED", refused.refusal(), refused.body)
        assertEquals("bankAccountId", JsonPath.read<String>(refused.body, "$.posting.refusal.fieldErrors[0].field"))
        assertFalse(refused.has("entry"))
        d.n.authorize(id).expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-SAL-038-50 a return the stock refuses is shown as refused, not as a failure`() {
        val c = company()
        val d = previewing(c)
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        val id = d.n.requested(d.n.body(sale, lines = d.n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"), d.clerk)
        // The product moves two days later than the day the note would be authorised on.
        val today = clock.instant()
        clock.advance(Duration.ofDays(2))
        val later = signedIn(c.tenant, SALE_READ, SALE_CREATE, "customer.read", "product.read", "stock.read", CASH_OPERATE, "cash.read")
        c.issue(c.body(listOf(c.line(c.goods, 1000, 5_000)), customer = c.credit), later).andExpect(status().isCreated)
        clock.setTo(today)
        val refused = checkNotNull(d.posting(id))
        assertEquals("INV_MOVEMENT_BEFORE_LAST", refused.refusal(), refused.body)
        d.n.authorize(id).expectError(409, "INV_MOVEMENT_BEFORE_LAST")
    }
}
