package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_SESSIONS
import com.bbacore.integrations.sal.Codes
import com.bbacore.integrations.sal.RECEIPTS
import com.bbacore.integrations.sal.SALES
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.body
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/** UC-POS-001 and UC-POS-002: listing and reading cash sessions, and who sees which (BR-POS-001). */
class CashSessionReadApiTest : SaleTestBase() {
    /** A session written as the owner, opened by [cashier] at [openedAt], so the tests control the order (UC-POS-001). */
    private fun PosDesk.forge(
        cashier: TestClient,
        number: Int,
        openedAt: Instant,
        branch: UUID = c.b1,
        date: LocalDate = c.today(),
        float: Long = 0,
    ): String {
        val id = UUID.randomUUID()
        val user = c.idOf(cashier)
        c.owner(
            "INSERT INTO cash_session (id, tenant_id, number, branch_id, terminal_id, cashier_id, opening_date, opened_at, " +
                "opening_float, created_by) VALUES ('$id', '${c.tenant}', 'CAJ-${date.year}-${"%06d".format(number)}', '$branch', " +
                "'${c.newTerminal(branch)}', '$user', '$date', '$openedAt', $float, '$user')",
        )
        return id.toString()
    }

    private fun TestClient.list(vararg query: Pair<String, String>) = get(CASH_SESSIONS, *query)

    private fun numbers(answer: org.springframework.test.web.servlet.ResultActions): List<String> = answer.read("$.items[*].number")

    @Test
    fun `TC-POS-001-02 body and default order`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val earlier = t.forge(t.cashier, 1, now.minusSeconds(3_600), float = 50_000)
        val second = t.forge(t.cashier2, 2, now)
        val third = t.forge(t.accountant, 3, now)
        // The earlier one closed with a shortage (its entry), the third one left open with a cash sale.
        t.close(earlier, counted = 45_000, notes = "Billete faltante").andExpect(status().isOk)
        t.close(second, counted = 0, by = t.cashier2).andExpect(status().isOk)
        t.sold(12_000, by = t.accountant)
        val page = t.auditor.list().andExpect(status().isOk)
        assertEquals(
            listOf("CAJ-${c.today().year}-000003", "CAJ-${c.today().year}-000002", "CAJ-${c.today().year}-000001"),
            numbers(page),
        )
        assertEquals(false, page.read<Boolean>("$.page.hasNext"))
        assertNull(JsonPath.parse(page.body()).read<Map<String, Any?>>("$.page")["total"])
        val keys = page.read<Map<String, Any?>>("$.items[0]").keys.toList()
        assertEquals(
            listOf(
                "id",
                "number",
                "status",
                "branch",
                "terminal",
                "cashier",
                "openedAt",
                "openingDate",
                "openingFloat",
                "cashSales",
                "cashReceipts",
                "shortageRepayments",
                "noteRefunds",
                "cardSales",
                "deposits",
                "expectedCash",
                "pendingCertification",
                "countedCash",
                "difference",
                "closeNotes",
                "closedAt",
                "closeDate",
                "closedBy",
                "closeCostCenter",
                "closeBusinessLine",
                "closeProject",
                "closeEntry",
                "toDeposit",
                "reviewedBy",
                "reviewedAt",
                "reviewReason",
                "shortageBearer",
                "cashierOrphaned",
                "sales",
                "receipts",
                "cashDeposits",
                "depositAccounts",
                "version",
                "createdAt",
                "createdBy",
                "updatedAt",
                "updatedBy",
            ),
            keys,
        )
        assertEquals(third, page.read("$.items[0].id"))
        assertEquals("ABIERTA", page.read("$.items[0].status"))
        assertEquals(12_000, page.read<Number>("$.items[0].cashSales").toInt())
        assertEquals(12_000, page.read<Number>("$.items[0].expectedCash").toInt())
        assertNull(page.read<Any?>("$.items[0].countedCash"))
        assertNull(page.read<Any?>("$.items[0].sales"), "the lists are the detail's")
        assertEquals("CERRADA", page.read("$.items[2].status"))
        assertEquals(50_000, page.read<Number>("$.items[2].expectedCash").toInt())
        assertEquals(45_000, page.read<Number>("$.items[2].countedCash").toInt())
        assertEquals(-5_000, page.read<Number>("$.items[2].difference").toInt())
        assertEquals("Billete faltante", page.read("$.items[2].closeNotes"))
        assertTrue(page.read<String>("$.items[2].closeEntry.number").startsWith("EG-${c.today().year}-"))
        assertEquals("POSTED", page.read("$.items[2].closeEntry.status"))
        assertNull(page.read<Any?>("$.items[1].closeEntry"))
        assertEquals(c.idOf(t.cashier).toString(), page.read("$.items[2].closedBy.id"))
        assertNull(page.read<Any?>("$.items[2].reviewedBy"))
        assertNull(page.read<Any?>("$.items[0].cashierOrphaned"), "the list never says it")
        assertEquals(3, page.read<List<Any>>("$.cashiers").size, "the cashiers of the company's sessions (P15)")
    }

    @Test
    fun `TC-POS-001-03 sort and invalid sort`() {
        val c = company()
        val t = till(c)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        t.forge(t.cashier, 2, now.minusSeconds(60))
        t.forge(t.cashier2, 1, now)
        t.forge(t.accountant, 3, now.minusSeconds(120))
        val y = c.today().year
        assertEquals(listOf("CAJ-$y-000001", "CAJ-$y-000002", "CAJ-$y-000003"), numbers(t.auditor.list("sort" to "number")))
        assertEquals(listOf("CAJ-$y-000003", "CAJ-$y-000002", "CAJ-$y-000001"), numbers(t.auditor.list("sort" to "-number")))
        assertEquals(listOf("CAJ-$y-000003", "CAJ-$y-000002", "CAJ-$y-000001"), numbers(t.auditor.list("sort" to "openedAt")))
        t.auditor
            .list("sort" to "difference")
            .expectError(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.allowed").isArray)
    }

    @Test
    fun `TC-POS-001-04 filters`() {
        val c = company()
        val t = till(c)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val today = c.today()
        val a = t.forge(t.cashier, 1, now.minusSeconds(3), date = today.minusDays(2))
        val b = t.forge(t.cashier2, 2, now.minusSeconds(2), branch = c.b2, date = today.minusDays(1))
        val d = t.forge(t.cashier, 3, now.minusSeconds(1), branch = c.b2)
        t.close(a, counted = 0).andExpect(status().isOk)
        val y = today.year

        fun filtered(vararg query: Pair<String, String>) = numbers(t.auditor.list(*query).andExpect(status().isOk))
        assertEquals(listOf("CAJ-$y-000003", "CAJ-$y-000002"), filtered("branchId" to c.b2.toString()))
        assertEquals(listOf("CAJ-$y-000003", "CAJ-$y-000001"), filtered("cashierId" to c.idOf(t.cashier).toString()))
        assertEquals(listOf("CAJ-$y-000003", "CAJ-$y-000002"), filtered("status" to "ABIERTA"))
        assertEquals(
            listOf("CAJ-$y-000003", "CAJ-$y-000002", "CAJ-$y-000001"),
            numbers(t.auditor.get(CASH_SESSIONS, "status" to "ABIERTA", "status" to "CERRADA")),
        )
        assertEquals(listOf("CAJ-$y-000002"), filtered("from" to today.minusDays(1).toString(), "to" to today.minusDays(1).toString()))
        assertEquals(listOf("CAJ-$y-000003", "CAJ-$y-000001"), numbers(t.cashier.list("mine" to "true")))
        val one = t.auditor.list("size" to "1")
        assertEquals(listOf("CAJ-$y-000003"), numbers(one))
        assertEquals(true, one.read<Boolean>("$.page.hasNext"))
        assertEquals(listOf(d, b, a), t.auditor.list().read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-POS-001-05 invalid parameters`() {
        val c = company()
        val t = till(c)
        listOf(
            arrayOf("status" to "X") to "status",
            arrayOf("branchId" to "abc") to "branchId",
            arrayOf("cashierId" to "abc") to "cashierId",
            arrayOf("from" to "2026-13-01") to "from",
            arrayOf("from" to "2026-11-02", "to" to "2026-11-01") to "from",
            arrayOf("mine" to "si") to "mine",
            arrayOf("foo" to "1") to "foo",
        ).forEach { (query, param) ->
            t.auditor
                .list(*query)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(param))
        }
        t.auditor.list("size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-POS-001-06 a cashier sees their own`() {
        val c = company()
        val t = till(c)
        val mine = t.opened(t.cashier)
        val theirs = t.opened(t.cashier2)
        assertEquals(listOf(mine), t.cashier.list().read<List<String>>("$.items[*].id"))
        assertEquals(emptyList<String>(), t.cashier.list("cashierId" to c.idOf(t.cashier2).toString()).read<List<String>>("$.items[*].id"))
        assertEquals(
            setOf(mine, theirs),
            t.accountant
                .list()
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
    }

    @Test
    fun `TC-POS-001-07 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val ta = till(a)
        val tb = till(b)
        ta.opened()
        val own = tb.opened()
        assertEquals(listOf(own), tb.treasurer.list().read<List<String>>("$.items[*].id"))
        assertEquals(emptyList<String>(), tb.treasurer.list("branchId" to a.b1.toString()).read<List<String>>("$.items[*].id"))
        tb.commercial
            .list()
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.read"))
        // As the application role with B bound, RLS alone shows none of A's sessions.
        assertEquals(1L, b.appCount("SELECT count(*) FROM cash_session"))
        assertEquals(0L, b.appCount("SELECT count(*) FROM cash_session WHERE tenant_id = '${a.tenant}'"))
    }

    @Test
    fun `TC-POS-002-02 body with documents and expected cash`() {
        val c = company()
        val t = till(c)
        c.bankAccount(Codes.OTHER_BANK, "Aaa Monetaria", true)
        val credit = t.creditSale(400_000)
        val id = t.opened(float = 50_000)
        val s1 = t.sale(8_500, tendered = 10_000).andExpect(status().isCreated).read<String>("$.id")
        t.sold(12_000)
        t.sold(30_000, kind = "CARD")
        t.received(credit, 300_000)
        t.deposited(id, 100_000)
        val page = t.session(id, by = t.cashier).andExpect(status().isOk).andExpect(header().string("ETag", "\"1\""))
        assertEquals(20_500, page.read<Number>("$.cashSales").toInt())
        assertEquals(30_000, page.read<Number>("$.cardSales").toInt())
        assertEquals(300_000, page.read<Number>("$.cashReceipts").toInt())
        assertEquals(100_000, page.read<Number>("$.deposits").toInt())
        assertEquals(270_500, page.read<Number>("$.expectedCash").toInt())
        assertEquals(0, page.read<Number>("$.pendingCertification").toInt())
        assertEquals(listOf("CASH", "CASH", "CARD"), page.read<List<String>>("$.sales[*].receivedIn"))
        assertEquals(s1, page.read("$.sales[0].id"))
        assertEquals(10_000, page.read<Number>("$.sales[0].cashTendered").toInt())
        assertEquals(listOf(false, false, false), page.read<List<Boolean>>("$.sales[*].voidedAfterClose"))
        assertEquals(listOf("CONTABILIZADO"), page.read<List<String>>("$.receipts[*].status"))
        assertEquals(c.credit.toString(), page.read("$.receipts[0].customer.id"))
        assertEquals("EN_TRANSITO", page.read("$.cashDeposits[0].status"))
        assertTrue(page.read<String>("$.cashDeposits[0].entry.number").startsWith("IN-"))
        assertEquals(listOf("Aaa Monetaria", "BI Monetaria"), page.read<List<String>>("$.depositAccounts[*].name"))
        assertEquals(setOf("id", "name", "bankName"), page.read<Map<String, Any?>>("$.depositAccounts[0]").keys)
    }

    @Test
    fun `TC-POS-002-03 who sees it`() {
        val c = company()
        val t = till(c)
        val mine = t.opened(t.cashier)
        val theirs = t.opened(t.cashier2)
        t.session(theirs, by = t.cashier).expectError(404, "RESOURCE_NOT_FOUND")
        val read = t.session(theirs, by = t.accountant).andExpect(status().isOk)
        assertNull(read.read<Any?>("$.depositAccounts"), "not its cashier")
        t.session(mine, by = t.cashier).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-002-04 bank accounts and receipts by permission`() {
        val c = company()
        val t = till(c)
        val credit = t.creditSale(100_000)
        val id = t.opened()
        t.received(credit, 50_000)
        t.deposited(id, 10_000)
        for (by in listOf(t.cashier, t.treasurer)) {
            val page = t.session(id, by = by).andExpect(status().isOk)
            assertEquals("BI Monetaria", page.read("$.cashDeposits[0].bankAccount.name"))
            assertEquals(1, page.read<List<Any>>("$.receipts").size)
        }
        val accountant = t.session(id, by = t.accountant).andExpect(status().isOk)
        assertFalse(accountant.read<Map<String, Any?>>("$.cashDeposits[0]").containsKey("bankAccount"))
        assertEquals(1, accountant.read<List<Any>>("$.receipts").size)
        val ventas = t.opened(t.ventas)
        val own = t.session(ventas, by = t.ventas).andExpect(status().isOk)
        assertNull(own.read<Any?>("$.receipts"))
        assertEquals(0, own.read<Number>("$.cashReceipts").toInt())
    }

    @Test
    fun `TC-POS-002-05 voided documents`() {
        val c = company()
        val t = till(c)
        val id = t.opened()
        val first = t.sold(10_000)
        val second = t.sold(20_000)
        c.void(first, by = t.finance).andExpect(status().isOk)
        val open = t.session(id)
        assertEquals("ANULADA", open.read<List<String>>("$.sales[?(@.id=='$first')].status").single())
        assertEquals(20_000, open.read<Number>("$.cashSales").toInt())
        t.close(id, counted = 20_000).andExpect(status().isOk)
        assertEquals(20_000, t.session(id).read<Number>("$.cashSales").toInt())
        c.void(second, by = t.finance).andExpect(status().isOk)
        val closed = t.session(id)
        assertEquals(20_000, closed.read<Number>("$.cashSales").toInt(), "frozen")
        assertEquals(listOf(true), closed.read<List<Boolean>>("$.sales[?(@.id=='$second')].voidedAfterClose"))
        assertEquals(listOf(false), closed.read<List<Boolean>>("$.sales[?(@.id=='$first')].voidedAfterClose"))
    }

    @Test
    fun `TC-POS-002-06 not found, tenant isolation, no permission`() {
        val a = company()
        val b = company()
        val ta = till(a)
        val tb = till(b)
        val id = ta.opened()
        tb.session(id, by = tb.treasurer).expectError(404, "RESOURCE_NOT_FOUND")
        tb.session(UUID.randomUUID().toString(), by = tb.treasurer).expectError(404, "RESOURCE_NOT_FOUND")
        tb.session("abc", by = tb.treasurer).expectError(404, "RESOURCE_NOT_FOUND")
        ta
            .session(id, by = ta.commercial)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.read"))
    }

    @Test
    fun `TC-POS-002-07 the sale and the receipt name their session`() {
        val c = company()
        val t = till(c)
        val credit = t.creditSale(100_000)
        val id = t.opened()
        val number = t.session(id).read<String>("$.number")
        val cash = t.sale(8_500, tendered = 10_000).andExpect(status().isCreated).read<String>("$.id")
        val card = t.sold(5_000, kind = "CARD")
        val receipt = t.received(credit, 20_000)
        val bank =
            c.accountant
                .post(
                    SALES,
                    c.body(
                        listOf(c.line(c.service, 1000, 7_000)),
                        customer = c.credit,
                        condition = "CONTADO",
                        extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-15B"}""",
                    ),
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val sale = c.sale(cash).andExpect(status().isOk)
        assertEquals(mapOf("id" to id, "number" to number, "status" to "ABIERTA"), sale.read<Map<String, Any?>>("$.cashSession"))
        assertEquals(1_500, sale.read<Number>("$.change").toInt())
        assertEquals("CARD", c.sale(card).read("$.receivedIn.kind"))
        assertEquals(id, c.sale(card).read("$.cashSession.id"))
        assertNull(c.sale(bank).read<Any?>("$.cashSession"))
        assertNull(c.sale(bank).read<Any?>("$.change"))
        val read = t.cashier.get("$RECEIPTS/$receipt").andExpect(status().isOk)
        assertEquals(id, read.read("$.cashSession.id"))
        assertEquals(number, read.read("$.cashSession.number"))
        assertEquals("0101", read.read("$.cashSession.branch.code"))
        assertEquals(
            listOf(id),
            c.accountant
                .get(SALES, "condition" to "CONTADO")
                .read<List<String?>>("$.items[*].cashSession.id")
                .filterNotNull()
                .distinct(),
        )
    }

    @Test
    fun `TC-POS-001-08 a deposit's session and the cashiers`() {
        val c = company()
        val t = till(c)
        val mine = t.opened(t.cashier)
        t.sold(20_000)
        val deposit = t.deposited(mine, 10_000)
        val theirs = t.opened(t.cashier2)
        t.sold(20_000, by = t.cashier2)
        val theirDeposit = t.deposited(theirs, 5_000, by = t.cashier2)
        val b = company()
        val tb = till(b)
        val bSession = tb.opened()
        tb.sold(10_000)
        val bDeposit = tb.deposited(bSession, 1_000)
        assertEquals(listOf(mine), t.accountant.list("depositId" to deposit).read<List<String>>("$.items[*].id"))
        assertEquals(emptyList<String>(), t.accountant.list("depositId" to UUID.randomUUID().toString()).read<List<String>>("$.items"))
        assertEquals(emptyList<String>(), t.accountant.list("depositId" to bDeposit).read<List<String>>("$.items"), "another tenant's")
        t.accountant
            .list(
                "depositId" to "abc",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("depositId"))
        // The cashiers of the company's sessions, by name, whatever the filters say.
        val names = mapOf(c.idOf(t.cashier).toString() to "a", c.idOf(t.cashier2).toString() to "b")
        val filtered = t.accountant.list("cashierId" to c.idOf(t.cashier2).toString())
        assertEquals(listOf(theirs), filtered.read<List<String>>("$.items[*].id"))
        val cashiers = filtered.read<List<String>>("$.cashiers[*].id")
        assertEquals(names.keys, cashiers.toSet())
        val listed = filtered.read<List<String?>>("$.cashiers[*].name")
        assertEquals(listed.sortedBy { it }, listed, "by name")
        // A cashier without cash.read: their own only, and no cashiers.
        assertEquals(emptyList<String>(), t.cashier.list("depositId" to theirDeposit).read<List<String>>("$.items"))
        assertNull(t.cashier.list().read<Any?>("$.cashiers"))
        assertFalse(
            tb.accountant
                .list()
                .body()
                .contains(c.idOf(t.cashier).toString()),
            "no user of another tenant",
        )
    }

    @Test
    fun `TC-POS-002-08 sales by permission and the orphaned cashier`() {
        val c = company()
        val t = till(c)
        val id = t.opened()
        t.sold(12_000)
        val noSales = signedIn(c.tenant, "cash.read")
        val hidden = noSales.get("$CASH_SESSIONS/$id").andExpect(status().isOk)
        assertNull(hidden.read<Any?>("$.sales"), "L5: the sales only for sale.read")
        assertEquals(12_000, hidden.read<Number>("$.cashSales").toInt())
        val read = t.accountant.get("$CASH_SESSIONS/$id").andExpect(status().isOk)
        assertEquals(1, read.read<List<Any>>("$.sales").size)
        assertEquals(false, read.read<Boolean>("$.cashierOrphaned"))
        assertNull(t.cashier.get("$CASH_SESSIONS/$id").read<Any?>("$.cashierOrphaned"), "the cashier holds no cash.read")
        val cashier = c.idOf(t.cashier)
        c.owner("UPDATE app_user SET active = false, version = version + 1 WHERE id = '$cashier'")
        assertEquals(true, t.accountant.get("$CASH_SESSIONS/$id").read<Boolean>("$.cashierOrphaned"))
        val plain = signedIn(c.tenant, "sale.read")
        c.owner(
            "UPDATE app_user SET active = true, profile_id = (SELECT profile_id FROM app_user WHERE id = '${c.idOf(plain)}'), " +
                "version = version + 1 WHERE id = '$cashier'",
        )
        assertEquals(true, t.accountant.get("$CASH_SESSIONS/$id").read<Boolean>("$.cashierOrphaned"))
    }
}
