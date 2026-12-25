package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-SAL-007 and UC-SAL-008: the list of receipts and a receipt's page (increment 7b-2). */
class ReceiptReadApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-007-02 body and default order`() {
        val c = company()
        val d = desk(c)
        val yesterday = c.today().minusDays(1)
        val sale = d.sale(100_000, date = yesterday)
        val old = d.recorded(d.body(listOf(sale to 1_000L), date = yesterday))
        val second = d.recorded(d.body(listOf(sale to 2_000L)))
        val third = d.recorded(d.body(listOf(sale to 3_000L)))
        val page = d.reader.get(RECEIPTS).andExpect(status().isOk)
        assertEquals(listOf(third, second, old), page.read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf("REC-${c.today().year}-000003", "REC-${c.today().year}-000002", "REC-${yesterday.year}-000001"),
            page.read<List<String>>("$.items[*].number"),
        )
        val item = page.read<Map<String, Any?>>("$.items[0]")
        assertEquals(
            setOf(
                "id",
                "number",
                "status",
                "customer",
                "receiptDate",
                "currency",
                "form",
                "bankAccount",
                "debitAccount",
                "reference",
                "amount",
                "vatWithheld",
                "applicationCount",
                "notes",
                "entry",
                "reversal",
                "chequeConfirmation",
                "cashSession",
                "recordedBy",
                "voidReason",
                "voidedAt",
                "voidedBy",
                "applications",
                "noteApplications",
                // 15d stage 5 (UC-SAL-009): the debit notes the receipt collects, on its page only.
                "debitApplications",
                // 10a-2 (UC-SAL-011): the live return, and every return on the receipt's page only.
                "return",
                "returns",
                "version",
                "createdAt",
                "createdBy",
                "updatedAt",
                "updatedBy",
            ),
            item.keys,
        )
        assertNull(item["applications"])
        assertNull(item["return"])
        assertNull(item["returns"])
        assertNull(item["bankAccount"])
        assertEquals(Codes.CASH, (item["debitAccount"] as Map<*, *>)["code"])
        assertTrue(((item["entry"] as Map<*, *>)["number"] as String).startsWith("IN-"))
        assertEquals("POSTED", (item["entry"] as Map<*, *>)["status"])
        assertEquals(c.idOf(d.treasurer).toString(), (item["recordedBy"] as Map<*, *>)["id"])
        assertFalse(page.read<Boolean>("$.page.hasNext"))
        assertFalse(page.read<Map<String, Any?>>("$.page").containsKey("total"))
    }

    @Test
    fun `TC-SAL-007-03 sort and invalid sort`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        val ids = listOf(5_000L, 3_000L, 3_000L, 9_000L).map { d.recorded(d.body(listOf(sale to it))) }

        fun sorted(sort: String) =
            d.reader
                .get(RECEIPTS, "sort" to sort)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(listOf(ids[1], ids[2]).sorted() + listOf(ids[0], ids[3]), sorted("amount"))
        assertEquals(ids.reversed(), sorted("-number"))
        d.reader.get(RECEIPTS, "sort" to "customer").expectError(400, "SORT_FIELD_INVALID").also {
            assertEquals(listOf("amount", "number", "receiptDate"), it.read<List<String>>("$.params.allowed").sorted())
        }
    }

    @Test
    fun `TC-SAL-007-04 filters`() {
        val c = company()
        val d = desk(c)
        val other = c.customer()
        val otherBank = c.bankAccount(Codes.OTHER_BANK, "BAC Monetaria", true)
        val twoDays = c.today().minusDays(2)
        val ours = d.sale(500_000, date = twoDays)
        val theirs = d.sale(500_000, customer = other, date = twoDays)
        val cash = d.recorded(d.body(listOf(ours to 1_000L), date = twoDays))
        val transfer = d.recorded(d.body(listOf(ours to 2_000L), form = "TRANSFERENCIA", bank = c.bank, reference = "TRF-AbC-77"))
        val cheque = d.recorded(d.body(listOf(theirs to 3_000L), customer = other, form = "CHEQUE", bank = otherBank, reference = "4455"))
        val voided = d.recorded(d.body(listOf(theirs to 4_000L), customer = other, date = c.today().minusDays(1)))
        d.void(voided).andExpect(status().isOk)

        fun ids(vararg q: Pair<String, String>) =
            d.reader
                .get(RECEIPTS, *q)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
                .toSet()
        assertEquals(setOf(cash, transfer), ids("customerId" to c.credit.toString()))
        assertEquals(setOf(voided), ids("status" to "ANULADO"))
        assertEquals(setOf(cash, voided), ids("form" to "EFECTIVO"))
        assertEquals(setOf(transfer, cheque), ids("form" to "TRANSFERENCIA", "form" to "CHEQUE"))
        assertEquals(setOf(cheque), ids("bankAccountId" to otherBank.toString()))
        assertEquals(setOf(cash, voided), ids("from" to twoDays.toString(), "to" to c.today().minusDays(1).toString()))
        assertEquals(setOf(transfer), ids("q" to "abc-7"))
        val second = d.receipt(transfer).read<String>("$.number").takeLast(6)
        assertEquals(setOf(transfer), ids("q" to second))
        val one = d.reader.get(RECEIPTS, "size" to "1")
        assertEquals(1, one.read<List<Any>>("$.items").size)
        assertTrue(one.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-SAL-007-05 invalid parameters`() {
        val c = company()
        val d = desk(c)
        listOf(
            "status" to "APLICADO",
            "form" to "TARJETA",
            "customerId" to "abc",
            "bankAccountId" to "abc",
            "from" to "2026-13-01",
            "q" to "x".repeat(51),
            "foo" to "1",
        ).forEach { (name, value) ->
            d.reader.get(RECEIPTS, name to value).expectError(400, "QUERY_PARAM_INVALID").also {
                assertEquals(name, it.read<String>("$.params.param"))
            }
        }
        d.reader.get(RECEIPTS, "from" to "2026-11-02", "to" to "2026-11-01").expectError(400, "QUERY_PARAM_INVALID").also {
            assertEquals("from", it.read<String>("$.params.param"))
        }
        d.reader.get(RECEIPTS, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-SAL-007-06 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val da = desk(a)
        val db = desk(b)
        val mine = db.recorded(db.body(listOf(db.sale(10_000) to 1_000L)))
        val theirs = da.recorded(da.body(listOf(da.sale(10_000) to 1_000L)))
        assertEquals(listOf(mine), db.reader.get(RECEIPTS).read<List<String>>("$.items[*].id"))
        assertEquals(emptyList<String>(), db.reader.get(RECEIPTS, "customerId" to a.credit.toString()).read<List<String>>("$.items[*].id"))
        assertFalse(
            db.reader
                .get(RECEIPTS)
                .body()
                .contains(theirs),
        )
        // RLS alone, as the application role with B bound and no tenant in the query: only B's rows (ADR-0004).
        assertEquals(1L, b.appCount("SELECT count(*) FROM receipt"))
        assertEquals(1L, b.appCount("SELECT count(*) FROM receipt_application"))
        b.seller.get(RECEIPTS).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(RECEIPT_READ, it.read<String>("$.params.permission"))
        }
    }

    @Test
    fun `TC-SAL-008-02 body with applications and entry`() {
        val c = company()
        val d = desk(c)
        val first = d.sale(1_100_000)
        val second = d.sale(550_000)
        val id = d.recorded(d.body(listOf(first to 1_100_000L, second to 300_000L)))
        val page =
            d.reader
                .get("$RECEIPTS/$id")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals(listOf(1, 2), page.read<List<Number>>("$.applications[*].lineNo").map { it.toInt() })
        assertEquals(listOf(first, second), page.read<List<String>>("$.applications[*].sale.id"))
        assertEquals(listOf(0L, 250_000L), page.read<List<Number>>("$.applications[*].sale.balance").map { it.toLong() })
        assertEquals(listOf(1_100_000L, 300_000L), page.read<List<Number>>("$.applications[*].amount").map { it.toLong() })
        assertEquals(listOf("CERTIFICADO", "CERTIFICADO"), page.read<List<String>>("$.applications[*].sale.felStatus"))
        assertEquals(c.sale(first).read<String>("$.fel.series"), page.read<String>("$.applications[0].sale.dteSeries"))
        assertTrue(page.read<String>("$.entry.number").startsWith("IN-"))
        assertEquals("POSTED", page.read<String>("$.entry.status"))
        assertNull(page.read<Any?>("$.bankAccount"))
        assertNull(page.read<Any?>("$.reversal"))
        assertEquals(c.idOf(d.treasurer).toString(), page.read<String>("$.recordedBy.id"))
        assertTrue(page.read<String?>("$.recordedBy.name") != null)
    }

    @Test
    fun `TC-SAL-008-03 a voided receipt`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        val id = d.recorded(d.body(listOf(sale to 70_000L)))
        d.void(id, reason = "Cheque devuelto").andExpect(status().isOk)
        val page = d.reader.get("$RECEIPTS/$id").andExpect(status().isOk)
        assertEquals("ANULADO", page.read<String>("$.status"))
        assertEquals("Cheque devuelto", page.read<String>("$.voidReason"))
        assertTrue(page.read<String?>("$.voidedAt") != null)
        assertEquals(c.idOf(d.finance).toString(), page.read<String>("$.voidedBy.id"))
        assertEquals("VOIDED", page.read<String>("$.entry.status"))
        assertTrue(page.read<String>("$.reversal.number").startsWith("RV-"))
        assertEquals(100_000, page.read<Number>("$.applications[0].sale.balance").toInt())
    }

    @Test
    fun `TC-SAL-008-04 not found, tenant isolation, no permission`() {
        val a = company()
        val b = company()
        val da = desk(a)
        val id = da.recorded(da.body(listOf(da.sale(10_000) to 1_000L)))
        val reader = desk(b).reader
        listOf(id, UUID.randomUUID().toString(), "abc").forEach { reader.get("$RECEIPTS/$it").expectError(404, "RESOURCE_NOT_FOUND") }
        a.seller.get("$RECEIPTS/$id").expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(RECEIPT_READ, it.read<String>("$.params.permission"))
        }
    }

    @Test
    fun `TC-SAL-008-05 the bank account of a receipt only for bank-read`() {
        val c = company()
        val d = desk(c)
        val id = d.recorded(d.body(listOf(d.sale(100_000) to 100_000L), form = "TRANSFERENCIA", bank = c.bank))
        // The treasurer holds bank.read: the account is named, on the page and in the list.
        val named = d.treasurer.get("$RECEIPTS/$id").andExpect(status().isOk)
        assertEquals("TRANSFERENCIA", named.read("$.form"))
        assertEquals(c.bank.toString(), named.read("$.bankAccount.id"))
        assertEquals("BI Monetaria", named.read("$.bankAccount.name"))
        assertEquals(listOf(c.bank.toString()), d.treasurer.get(RECEIPTS).read<List<String>>("$.items[*].bankAccount.id"))
        // The accountant holds receipt.read without bank.read: the form stays, the bankAccount key is absent, in both.
        val page = d.contador.get("$RECEIPTS/$id").andExpect(status().isOk)
        assertEquals("TRANSFERENCIA", page.read("$.form"))
        assertFalse(page.read<Map<String, Any?>>("$").containsKey("bankAccount"))
        val list = d.contador.get(RECEIPTS).andExpect(status().isOk)
        assertEquals(listOf("TRANSFERENCIA"), list.read<List<String>>("$.items[*].form"))
        assertFalse(list.read<Map<String, Any?>>("$.items[0]").containsKey("bankAccount"))
        // M1 (security review 2026-11-25): nor its debit account, the bank's ledger account, which names the bank too.
        assertEquals(Codes.BANK, named.read("$.debitAccount.code"))
        assertFalse(page.read<Map<String, Any?>>("$").containsKey("debitAccount"))
        assertFalse(list.read<Map<String, Any?>>("$.items[0]").containsKey("debitAccount"))
        // A cash receipt still answers bankAccount null to the accountant (the key is there), and names the cash account.
        val cash = d.recorded(d.body(listOf(d.sale(50_000) to 50_000L)))
        val cashPage = d.contador.get("$RECEIPTS/$cash").andExpect(status().isOk)
        assertTrue(cashPage.read<Map<String, Any?>>("$").containsKey("bankAccount"))
        assertNull(cashPage.read<Any?>("$.bankAccount"))
        assertEquals(Codes.CASH, cashPage.read("$.debitAccount.code"))
    }

    @Test
    fun `TC-SAL-007-07 the bank account filter only for bank-read`() {
        val c = company()
        val d = desk(c)
        val id = d.recorded(d.body(listOf(d.sale(100_000) to 100_000L), form = "DEPOSITO", bank = c.bank))
        d.contador
            .get(RECEIPTS, "bankAccountId" to c.bank.toString())
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
        assertEquals(listOf(id), d.treasurer.get(RECEIPTS, "bankAccountId" to c.bank.toString()).read<List<String>>("$.items[*].id"))
    }
}
