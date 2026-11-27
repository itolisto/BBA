package com.bbacore.treasury.rec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/** UC-TRE-010, UC-TRE-019, UC-TRE-020, UC-TRE-021, UC-TRE-022: the reconciliation's reads. */
class StatementReadApiTest : ReconciliationTestBase() {
    private val list = "/api/v1/bank-statements"

    // ---- UC-TRE-010 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-010-02 default order, tie and filters`() {
        val c = Company()
        val biOct = c.imported(10, listOf(L("2026-10-10", 5)), opening = 0)
        val biNov = c.imported(11, listOf(L("2026-11-10", 6)))
        val bacOct = c.imported(10, listOf(L("2026-10-10", 7)), opening = 0, bank = c.bac)
        c.closed(biOct, 5)
        // A discarded statement of BAC's November.
        val bacNov = c.imported(11, listOf(L("2026-11-11", 8)), bank = c.bac)
        c.discard(bacNov, """"all":true""").andExpect(status().isOk)

        fun ids(vararg params: Pair<String, String>) = c.auditor.get(list, *params).read<List<String>>("$.items[*].id")
        // Month descending, then the bank account's name (BAC before BI), then the id.
        assertEquals(listOf(biNov, bacOct, biOct).map { it.toString() }, ids())
        assertEquals(listOf(biNov, biOct).map { it.toString() }, ids("bankAccountId" to c.bi.toString()))
        assertEquals(3, c.auditor.get(list, "year" to "2026").read<Int>("$.page.total"))
        assertEquals(listOf(biOct.toString()), ids("status" to "CERRADO"))
        assertEquals(listOf(bacNov.toString()), ids("status" to "DESCARTADO"))
        assertEquals(listOf(bacOct, biNov, biOct).map { it.toString() }, ids("sort" to "bankAccount"))
        val second = c.auditor.get(list, "size" to "1", "page" to "2")
        assertEquals(listOf(bacOct.toString()), second.read<List<String>>("$.items[*].id"))
        assertEquals(true, second.read<Boolean>("$.page.hasNext"))
        assertEquals(3, second.read<Int>("$.page.total"))
        c.auditor
            .get(list)
            .andExpect(jsonPath("$.items[2].status").value("CERRADO"))
            .andExpect(jsonPath("$.items[2].closingBalance").value(5))
            .andExpect(jsonPath("$.items[0].openingBalance").value(5))
    }

    @Test
    fun `TC-TRE-010-03 invalid parameters`() {
        val c = Company()

        fun invalid(vararg params: Pair<String, String>) = c.auditor.get(list, *params)
        invalid(
            "bankAccountId" to "abc",
        ).expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("bankAccountId"))
        invalid("status" to "OTRO").expectError(400, "QUERY_PARAM_INVALID")
        invalid("year" to "dos").expectError(400, "QUERY_PARAM_INVALID")
        invalid("sort" to "closingBalance").expectError(400, "SORT_FIELD_INVALID").andExpect(jsonPath("$.params.allowed[0]").exists())
        invalid("size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        invalid("foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-TRE-010-04 tenant isolation and no permission`() {
        val a = Company()
        val b = Company()
        a.imported(11, listOf(L("2026-11-10", 5)), opening = 0)
        val own = b.imported(11, listOf(L("2026-11-10", 5)), opening = 0)
        assertEquals(listOf(own.toString()), b.auditor.get(list).read<List<String>>("$.items[*].id"))
        assertEquals(
            0,
            b.auditor
                .get(list, "bankAccountId" to a.bi.toString())
                .read<List<String>>("$.items")
                .size,
        )
        b.nobody
            .get(list)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
    }

    // ---- UC-TRE-019 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-019-02 live and frozen figures`() {
        clock.setTo(Instant.parse("2026-12-20T18:00:00Z"))
        val c = Company()
        // The bank's balances skip a line of 100 that was not imported: the difference shows it.
        // (Two requests: within one, the running balances would refuse the gap, E6.)
        val s = c.imported(11, listOf(L("2026-11-10", 1_000, balance = 1_000)), opening = 0)
        c.import(c.importBody(11, listOf(L("2026-11-12", 500, balance = 1_600)))).andExpect(status().isOk)
        c
            .get(s)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.bookBalance").value(0))
            .andExpect(jsonPath("$.lastBalance").value(1_600))
            .andExpect(jsonPath("$.difference").value(100))
            .andExpect(jsonPath("$.previous").value(null as Any?))
            .andExpect(jsonPath("$.canMatch").value(true))
        val payment = c.entryOf(c.movement(-300, "2026-11-20"))
        c.get(s).andExpect(jsonPath("$.bookBalance").value(-300)).andExpect(jsonPath("$.outstanding.bookCredits").value(300))
        c.import(c.importBody(11, listOf(L("2026-11-11", 100, balance = 1_100)))).andExpect(status().isOk)
        c.closed(s, 1_600)
        c.movement(-50, "2026-11-25") // posted in the closed month afterwards
        c
            .get(s)
            .andExpect(jsonPath("$.status").value("CERRADO"))
            .andExpect(jsonPath("$.bookBalance").value(-300))
            .andExpect(jsonPath("$.outstanding.bookCredits").value(300))
            .andExpect(jsonPath("$.difference").value(0))
        val december = c.imported(12, listOf(L("2026-12-02", -300)))
        c
            .get(december)
            .andExpect(jsonPath("$.previous.id").value(s.toString()))
            .andExpect(jsonPath("$.canMatch").value(true))
            .andExpect(jsonPath("$.openingBalance").value(1_600))
            .andExpect(jsonPath("$.outstanding.bookCredits").value(350))
        c.matched(december, listOf(c.lineId(december, -300)), listOf(payment to 1))
        c.get(december).andExpect(jsonPath("$.outstanding.bookCredits").value(50))
    }

    @Test
    fun `TC-TRE-019-03 not found, isolation, permission`() {
        val a = Company()
        val s = a.imported(11, listOf(L("2026-11-10", 5)), opening = 0)
        Company().auditor.get("$list/$s").expectError(404, "RESOURCE_NOT_FOUND")
        a.auditor.get("$list/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        a.auditor.get("$list/abc").expectError(404, "RESOURCE_NOT_FOUND")
        a.nobody
            .get("$list/$s")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
    }

    // ---- UC-TRE-020 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-020-01 default order, tie and filters`() {
        val c = Company()
        val october = c.imported(10, listOf(L("2026-10-30", -77, description = "Cargo pendiente")), opening = 0)
        c.closed(october, -77)
        val s = c.imported(11, listOf(L("2026-11-05", 10, description = "Depósito"), L("2026-11-05", 20, description = "Comisión ATM")))
        c.import(c.importBody(11, listOf(L("2026-11-05", 30), L("2026-11-05", 40)))).andExpect(status().isOk)
        c.matched(s, listOf(c.lineId(s, 10)), listOf(c.entryOf(c.movement(10, "2026-11-05")) to 1))
        c.discard(s, """"lineIds":["${c.lineId(s, 40)}"]""").andExpect(status().isOk)
        val path = "$list/$s/lines"

        fun amounts(vararg params: Pair<String, String>) = c.auditor.get(path, *params).read<List<Int>>("$.items[*].amount")
        assertEquals(listOf(10, 20, 30), amounts())
        assertEquals(listOf(20, 30), amounts("status" to "PENDIENTE"))
        assertEquals(listOf(40), amounts("status" to "DESCARTADA"))
        assertEquals(listOf(20), amounts("q" to "comision"))
        assertEquals(listOf(-77, 10, 20, 30), amounts("carried" to "true"))
        assertEquals(listOf(30, 20, 10), amounts("sort" to "-amount"))
        assertEquals(listOf(30), amounts("size" to "1", "page" to "3"))
        val page = c.auditor.get(path)
        assertEquals(3, page.read<Int>("$.page.total"))
        assertEquals(s.toString(), page.read<String>("$.items[0].match.statementId"))
        assertEquals(listOf(1, 1, 2), page.read<List<Int>>("$.items[*].batch"))
    }

    @Test
    fun `TC-TRE-020-02 invalid parameters, isolation, permission`() {
        val a = Company()
        val s = a.imported(11, listOf(L("2026-11-10", 5)), opening = 0)
        val path = "$list/$s/lines"
        a.auditor
            .get(path, "sort" to "description")
            .expectError(400, "SORT_FIELD_INVALID")
            .read<List<String>>("$.params.allowed")
            .let { assertEquals(setOf("date", "amount"), it.toSet()) }
        a.auditor.get(path, "status" to "OTRO").expectError(400, "QUERY_PARAM_INVALID")
        a.auditor.get(path, "carried" to "si").expectError(400, "QUERY_PARAM_INVALID")
        a.auditor.get(path, "q" to "x".repeat(51)).expectError(400, "QUERY_PARAM_INVALID")
        a.auditor.get(path, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        // A page past the first 10 000 rows, as UC-TRE-016 (fix round of 10a, security review LOW-5); the last one allowed answers.
        a.auditor
            .get(path, "page" to "201", "size" to "50")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("page"))
        a.auditor.get(path, "page" to "200", "size" to "50").andExpect(status().isOk)
        a.auditor.get(path, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
        Company().auditor.get(path).expectError(404, "RESOURCE_NOT_FOUND")
        a.nobody.get(path).expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-TRE-021 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-021-02 default order, tie, filters`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-20", 849_600)), opening = 0)
        c.movement(100, "2026-11-01", reference = "A")
        c.movement(-849_600, "2026-11-03", reference = "PAG-2026-000009")
        c.movement(300, "2026-11-03", reference = "C")
        val matched = c.movement(849_600, "2026-11-05", reference = "D")
        c.movement(-500, "2026-11-05", reference = "E")
        c.matched(s, listOf(c.lineId(s, 849_600)), listOf(c.entryOf(matched) to 1))
        val path = "$list/$s/book-items"

        fun amounts(vararg params: Pair<String, String>) = c.auditor.get(path, *params).read<List<Int>>("$.items[*].amount")
        // Date, then the posting order, then the line.
        assertEquals(listOf(100, -849_600, 300, -500), amounts())
        assertEquals(listOf(849_600), amounts("matched" to "true"))
        assertEquals(listOf(-849_600), amounts("amount" to "-849600"))
        assertEquals(listOf(-849_600), amounts("q" to "PAG-2026"))
        assertEquals(listOf(300, 100, -500, -849_600), amounts("sort" to "-amount"))
        val page = c.auditor.get(path, "size" to "2", "page" to "2")
        assertEquals(listOf(300, -500), page.read<List<Int>>("$.items[*].amount"))
        assertEquals(false, page.read<Boolean>("$.page.hasNext"))
        assertEquals(listOf(100, -849_600), amounts("size" to "2", "page" to "1"))
        c.auditor
            .get(path, "matched" to "true")
            .andExpect(jsonPath("$.items[0].match.statementId").value(s.toString()))
            .andExpect(jsonPath("$.items[0].document.type").value("BANK_MOVEMENT"))
            .andExpect(jsonPath("$.items[0].entryStatus").value("POSTED"))
    }

    @Test
    fun `TC-TRE-021-03 invalid parameters, isolation, permission`() {
        val a = Company()
        val s = a.imported(11, listOf(L("2026-11-10", 5)), opening = 0)
        val path = "$list/$s/book-items"
        a.auditor
            .get(path, "sort" to "party")
            .expectError(400, "SORT_FIELD_INVALID")
            .read<List<String>>("$.params.allowed")
            .let { assertEquals(setOf("date", "amount"), it.toSet()) }
        a.auditor.get(path, "matched" to "si").expectError(400, "QUERY_PARAM_INVALID")
        a.auditor.get(path, "from" to "2026-13-01").expectError(400, "QUERY_PARAM_INVALID")
        a.auditor.get(path, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
        a.auditor
            .get(path, "page" to "201", "size" to "50")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("page"))
        Company().auditor.get(path).expectError(404, "RESOURCE_NOT_FOUND")
        a.nobody.get(path).expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-TRE-022 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-022-03 closed, isolation, permission`() {
        val a = Company()
        val s = a.imported(11, listOf(L("2026-11-10", 5)), opening = 0)
        a.movement(5, "2026-11-09")
        val path = "$list/$s/suggestions"
        assertEquals(
            1,
            a.treasurer
                .get(path)
                .read<List<Any>>("$.items")
                .size,
        )
        a.closed(s, 5)
        a.treasurer
            .get(path)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(0))
        Company().treasurer.get(path).expectError(404, "RESOURCE_NOT_FOUND")
        a.treasurer.get(path, "x" to "1").expectError(400, "QUERY_PARAM_INVALID")
        a.auditor
            .get(path)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
    }

    @Test
    fun `TC-TRE-022-04 many equal amounts are bounded`() {
        // Security review MEDIUM-1: 300 lines and 300 book items of one amount on one day (a payroll by transfer) are weighed five per
        // line and five per item, never as 90 000 pairs; they tie, so none is proposed, and the answer says it left pairs out. A
        // line and an item of their own amount are still proposed, a reference ending with the other's digits as such (P7).
        val c = Company()
        val equal = (1..EQUAL).map { L("2026-11-10", 1_000, "N$it") }
        val s = c.imported(11, equal + L("2026-11-12", 7_777, "TRANSF987654"), opening = 0)
        val bank = """{"accountId":"${c.account("111020101")}","debit":1000,"credit":0}"""
        val other = """{"accountId":"${c.account("311010101")}","debit":0,"credit":${EQUAL * 1_000}}"""
        c.accountant
            .post(
                "/api/v1/journal-entries",
                """{"date":"2026-11-10","concept":"Planilla","lines":[${List(EQUAL) { bank }.joinToString(",")},$other]}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).andExpect(status().isCreated)
        c.movement(7_777, "2026-11-11", reference = "987654")
        val started = System.nanoTime()
        val answer = c.treasurer.get("$list/$s/suggestions").andExpect(status().isOk)
        val millis = (System.nanoTime() - started) / 1_000_000
        answer
            .andExpect(jsonPath("$.truncated").value(true))
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].line.amount").value(7_777))
            .andExpect(jsonPath("$.items[0].reason").value("REFERENCE_PARTIAL"))
            .andExpect(jsonPath("$.items[0].days").value(-1))
        assertTrue(millis < BUDGET_MS, "the suggestions took $millis ms")
    }

    private companion object {
        const val EQUAL = 300
        const val BUDGET_MS = 5_000L
    }
}
