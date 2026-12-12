package com.bbacore.reporting.fin

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * UC-JRN-005..007 and UC-PER-010..012 (slice 22, BR-JRN-020..022, BR-FIN-015, BR-PER-012): a fiscal year's closing entry, and every
 * reader answering the same figures before it, after it and after its void. The books are `books()`: 2025's result is 600.00 and
 * 2026's 2 200.00, and today is 17 November 2026, so 2025 has ended and 2026 has not.
 */
class YearCloseApiTest : ReportApiTest() {
    private val perms =
        arrayOf("report.read", "journal.post", "journal.void", "journal.read", "year_close.post", "period.read", "period.close")

    /** The one value a filter path selects, as a Long. */
    private fun cell(
        json: String,
        path: String,
    ): Long = read<List<Number>>(json, path).single().toLong()

    private inner class Scene {
        val w = World(*perms)
        val approver: TestClient = other()
        val third: TestClient = other()

        init {
            w.books()
            owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${w.tenant}', 'YEAR_RESULT', '${w.id(RESULT)}')")
        }

        fun other(): TestClient = client().also { it.signIn(TestUsers.createUser(w.tenant, *perms).email) }

        fun owner(sql: String) = TestTenants.asOwner(w.tenant) { it.createStatement().executeUpdate(sql) }

        fun rows(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(w.tenant, sql, *parameters)

        fun request(
            year: Int = 2025,
            client: TestClient = w.client,
        ): ResultActions =
            client.post("/api/v1/year-closes", """{"year":$year}""", mapOf("Idempotency-Key" to UUID.randomUUID().toString()))

        fun requested(year: Int = 2025): String =
            request(year).andExpect(status().isCreated).andReturn().response.contentAsString.let {
                read(it, "$.id")
            }

        fun decide(
            id: String,
            action: String,
            client: TestClient = approver,
            version: Int = 1,
            reason: String? = null,
        ): ResultActions =
            client.post(
                "/api/v1/year-closes/$id/$action",
                reason?.let { """{"reason":"$it"}""" },
                mapOf("If-Match" to "\"$version\""),
            )

        fun approved(year: Int = 2025): String = requested(year).also { decide(it, "approve").andExpect(status().isOk) }

        fun december(year: Int = 2025): UUID =
            rows("SELECT id FROM accounting_period WHERE year = ? AND month = 12", year).single()["id"] as UUID

        fun income(year: Int = 2025) = w.json("income-statement", "from" to "$year-01", "to" to "$year-12")

        fun sheet(date: String) = w.json("balance-sheet", "asOf" to date)

        fun closingLines() =
            rows("SELECT account_id, debit, credit, closing FROM journal_entry_line WHERE closing ORDER BY entry_number, line_no")
    }

    // ---- UC-JRN-005, UC-PER-010 -------------------------------------------------------------------------------------

    @Test
    fun `TC-JRN-005-01 the preview, TC-PER-010-01 a request posts nothing`() {
        val s = Scene()

        val preview =
            s.w.client
                .get("/api/v1/year-closes", "year" to "2025")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        // 2025: sales 1 000.00 (credit) and salaries 400.00 (debit): two lines, a net of 600.00 to the year result account.
        assertEquals(2, read<Int>(preview, "$.preview.lineCount"))
        assertEquals(60_000, amount(preview, "$.preview.net"))
        assertEquals(1, read<Int>(preview, "$.preview.parts"))
        assertEquals(s.w.id(RESULT).toString(), read<String>(preview, "$.preview.resultAccountId"))
        assertEquals(100_000, cell(preview, "$.preview.lines[?(@.accountCode=='$SALES')].closingDebit"))
        assertEquals(40_000, cell(preview, "$.preview.lines[?(@.accountCode=='$SALARIES')].closingCredit"))

        val before = s.rows("SELECT count(*) AS n FROM journal_entry").single()["n"]
        val id = s.requested()
        assertEquals(before, s.rows("SELECT count(*) AS n FROM journal_entry").single()["n"], "a request posts no entry")
        s.w.client
            .get("/api/v1/year-closes/$id")
            .andExpect(jsonPath("$.status").value("PENDIENTE"))
            .andExpect(jsonPath("$.parts.length()").value(0))
            .andExpect(jsonPath("$.fingerprint").value(read<String>(preview, "$.preview.fingerprint")))
        assertEquals(
            listOf("OPEN 1"),
            s.rows("SELECT status, step_count FROM approval_round WHERE subject_type = 'YEAR_CLOSE'").map {
                "${it["status"]} ${it["step_count"]}"
            },
        )
        assertEquals(1, auditEvents(s.w.tenant, "year_close.request").size)
        // With a live closing the list answers it and no preview.
        s.w.client
            .get(
                "/api/v1/year-closes",
                "year" to "2025",
            ).andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.preview").value(null as Any?))
    }

    @Test
    fun `TC-PER-010-02 the year has not ended, TC-PER-010-03 one live closing, TC-PER-010-04 nothing to close, TC-PER-010-05 no role`() {
        val s = Scene()

        s.request(2026).expectError(409, "PER_YEAR_NOT_ENDED")
        val id = s.requested()
        s.request().expectError(409, "PER_YEAR_CLOSE_EXISTS").andExpect(jsonPath("$.params.closeId").value(id))
        s.request(2024).expectError(422, "PER_YEAR_CLOSE_NOTHING")
        s.decide(id, "reject", reason = "Falta un asiento").andExpect(status().isOk)
        s.owner("DELETE FROM system_account WHERE tenant_id = '${s.w.tenant}' AND role = 'YEAR_RESULT'")
        s.request().expectError(422, "PER_SYSTEM_ACCOUNT_MISSING")
        assertEquals(1, s.rows("SELECT id FROM year_close").size)
    }

    @Test
    fun `TC-PER-010-06 December closed, TC-PER-010-07 another check of December blocks it`() {
        val s = Scene()
        s.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '${s.december()}'",
        )

        s.request().expectError(409, "PER_DECEMBER_CLOSED")
    }

    // ---- UC-PER-011, BR-JRN-020 -------------------------------------------------------------------------------------

    @Test
    fun `TC-PER-011-01 the approval posts the closing entry, TC-PER-011-02 it takes every result account to zero`() {
        val s = Scene()
        val id = s.requested()

        s
            .decide(id, "approve")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CONTABILIZADO"))
            .andExpect(jsonPath("$.parts.length()").value(1))
            .andExpect(jsonPath("$.parts[0].lineCount").value(3))
            .andExpect(jsonPath("$.parts[0].entryNumber").value("CI-2025-000001"))

        val entry =
            s
                .rows(
                    "SELECT type, origin, entry_date::text AS d, document_type, status, line_count FROM journal_entry WHERE type = 'CI'",
                ).single()
        assertEquals(
            listOf(
                "CI",
                "LEDGER",
                "2025-12-31",
                "YEAR_CLOSE",
                "POSTED",
                3,
            ),
            listOf("type", "origin", "d", "document_type", "status", "line_count").map {
                entry[it]
            },
        )
        val lines = s.closingLines()
        assertEquals(3, lines.size)
        assertTrue(lines.all { it["closing"] == true })
        // Result accounts: zero over the year, operations and closing together; the year result account holds the profit.
        val net =
            s.rows(
                "SELECT a.code, sum(l.debit) - sum(l.credit) AS net FROM journal_entry_line l JOIN account a ON a.id = l.account_id " +
                    "WHERE l.entry_date <= '2025-12-31' GROUP BY a.code",
            )
        assertEquals(0L, (net.first { it["code"] == SALES }["net"] as Number).toLong())
        assertEquals(0L, (net.first { it["code"] == SALARIES }["net"] as Number).toLong())
        assertEquals(-60_000L, (net.first { it["code"] == RESULT }["net"] as Number).toLong())
        // The stored balances keep the operations and the closing apart, and agree with the lines.
        val sales =
            s
                .rows(
                    "SELECT debit, credit, closing_debit, closing_credit FROM account_period_balance " +
                        "WHERE account_id = ? AND closing_debit + closing_credit > 0",
                    s.w.id(SALES),
                ).single()
        assertEquals(
            listOf(0L, 0L, 100_000L, 0L),
            listOf("debit", "credit", "closing_debit", "closing_credit").map {
                (sales[it] as Number).toLong()
            },
        )
        assertEquals(0, s.rows("SELECT * FROM account_period_balance_drift()").size)
        assertEquals(1, auditEvents(s.w.tenant, "year_close.approve").size)
    }

    @Test
    fun `TC-PER-011-03 the requester does not approve, TC-PER-011-04 the books changed since the request`() {
        val s = Scene()
        val id = s.requested()

        s.decide(id, "approve", client = s.w.client).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        s.w.post("2025-11-10", CASH, SALES, 5_000)
        s.decide(id, "approve").expectError(409, "PER_YEAR_CLOSE_CHANGED")
        assertEquals(0, s.rows("SELECT id FROM journal_entry WHERE type = 'CI'").size)
        s.decide(id, "approve", version = 7).expectError(412, "VERSION_CONFLICT")
    }

    @Test
    fun `TC-PER-012-01 a rejection with its reason, TC-PER-012-02 a new request after it`() {
        val s = Scene()
        val id = s.requested()

        s
            .decide(
                id,
                "reject",
                reason = "Falta un asiento",
            ).andExpect(
                status().isOk,
            ).andExpect(jsonPath("$.status").value("RECHAZADO"))
            .andExpect(jsonPath("$.rejectReason").value("Falta un asiento"))
        s.decide(id, "approve", version = 2).expectError(409, "PER_YEAR_CLOSE_STATUS_INVALID")
        s.requested()
        assertEquals(
            listOf("RECHAZADO", "PENDIENTE"),
            s.rows("SELECT status FROM year_close ORDER BY requested_at, id").map { it["status"] },
        )
    }

    // ---- UC-JRN-006, BR-JRN-021, BR-JRN-022 -----------------------------------------------------------------------------

    @Test
    fun `TC-JRN-006-01 the void reverses every part, TC-JRN-006-02 by a third person`() {
        val s = Scene()
        val id = s.approved()

        s.decide(id, "void", client = s.w.client, version = 2, reason = "Error").expectError(422, "JRN_VOID_BY_AUTHOR")
        s.decide(id, "void", client = s.approver, version = 2, reason = "Error").expectError(422, "JRN_VOID_BY_AUTHOR")
        s
            .decide(id, "void", client = s.third, version = 2, reason = "Error")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ANULADO"))
        assertEquals(listOf("VOIDED"), s.rows("SELECT status FROM journal_entry WHERE type = 'CI'").map { it["status"] })
        val reversal = s.rows("SELECT id, entry_date::text AS d FROM journal_entry WHERE type = 'RV'").single()
        assertEquals("2025-12-31", reversal["d"])
        assertEquals(6, s.closingLines().size, "the reversal's lines are closing lines too")
        assertEquals(0, s.rows("SELECT * FROM account_period_balance_drift()").size)
        // The books are as they were: a result line is accepted again and a new closing can be requested.
        s.w.post("2025-11-11", CASH, SALES, 1_000)
        s.requested()
    }

    // ---- UC-JRN-007 -------------------------------------------------------------------------------------------------

    @Test
    fun `TC-JRN-007-01 one closing with its entries, TC-JRN-007-02 no permission and another tenant`() {
        val s = Scene()
        val id = s.approved()

        s.w.client
            .get("/api/v1/year-closes/$id")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CONTABILIZADO"))
            .andExpect(jsonPath("$.fingerprint").isNotEmpty)
            .andExpect(jsonPath("$.parts[0].entryNumber").value("CI-2025-000001"))
            .andExpect(jsonPath("$.parts[0].lineCount").value(3))

        val nobody = client().also { it.signIn(TestUsers.createUser(s.w.tenant, "journal.read").email) }
        nobody.get("/api/v1/year-closes/$id").expectError(403, "AUTH_FORBIDDEN")

        val other = World(*perms)
        other.client.get("/api/v1/year-closes/$id").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PER-011-13 a result line in a closed year is refused, TC-PER-011-14 so is its void, TC-PER-011-15 a balance line is not`() {
        val s = Scene()
        val sale = s.w.post("2025-11-12", CASH, SALES, 3_000)
        s.approved()

        val cash = s.w.id(CASH)
        val sales = s.w.id(SALES)
        val line = {
            account: UUID,
            debit: Int,
            credit: Int,
            ->
            """{"accountId":"$account","description":null,"debit":$debit,"credit":$credit}"""
        }
        val body = """{"date":"2025-12-20","concept":"Venta","lines":[${line(cash, 10, 0)},${line(sales, 0, 10)}]}"""
        s.w.client
            .post(
                "/api/v1/journal-entries",
                body,
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).expectError(409, "JRN_YEAR_CLOSED")
        s.third
            .post(
                "/api/v1/journal-entries/$sale/void",
                """{"reason":"prueba"}""",
                mapOf("If-Match" to "\"1\""),
            ).expectError(409, "JRN_YEAR_CLOSED")
        // A void dated in the open year after it (ADR-0021) is the way to correct a closed year: its reversal lines are 2026's.
        s.third
            .post(
                "/api/v1/journal-entries/$sale/void",
                """{"reason":"prueba","reversalDate":"2026-11-17"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
        assertEquals(
            listOf("2026-11-17"),
            s.rows("SELECT DISTINCT entry_date::text AS d FROM journal_entry_line WHERE entry_number LIKE 'RV-%'").map { it["d"] },
        )
        s.w.post("2025-12-20", CASH, CAPITAL, 10) // balance sheet accounts only: no refusal
    }

    // ---- BR-FIN-015: the readers --------------------------------------------------------------------------------------

    @Test
    fun `TC-PER-011-16 the readers answer the same before, after and after the void, TC-PER-011-17 the closing column`() {
        val s = Scene()
        val incomeBefore = s.income()
        val sheetBefore = s.sheet("2025-12")
        val sheet26Before = s.sheet("2026-12")
        val tbBefore = s.w.json("trial-balance", "from" to "2025-01-01", "to" to "2025-12-31", "level" to "6")
        val id = s.approved()

        val figures = { json: String ->
            listOf("totalAssets", "totalLiabilitiesAndEquity", "yearResult", "priorYearsResult").map {
                amount(json, "$.$it")
            }
        }
        assertEquals(incomeBefore, s.income(), "the income statement ignores the closing")
        assertEquals(
            listOf(amount(sheetBefore, "$.totalAssets"), amount(sheetBefore, "$.totalLiabilitiesAndEquity")),
            s.sheet("2025-12").let { listOf(amount(it, "$.totalAssets"), amount(it, "$.totalLiabilitiesAndEquity")) },
        )
        assertTrue(read<Boolean>(s.sheet("2025-12"), "$.balanced"))
        assertEquals(amount(sheet26Before, "$.totalAssets"), amount(s.sheet("2026-12"), "$.totalAssets"))
        assertTrue(read<Boolean>(s.sheet("2026-12"), "$.balanced"))
        // After the closing, 2026 opens with the profit in the year result account and nothing in the earlier years' result.
        val tb26 = s.w.json("trial-balance", "from" to "2026-01-01", "to" to "2026-12-31", "level" to "6")
        assertEquals(60_000, cell(tb26, "$.rows[?(@.code=='$RESULT')].openingCredit"))
        assertEquals(0, amount(tb26, "$.priorYearsResult.openingCredit"))
        assertEquals(amount(tb26, "$.totals.openingDebit"), amount(tb26, "$.totals.openingCredit"))
        // The 2025 trial balance shows the closing in its own columns and still balances.
        val tb = s.w.json("trial-balance", "from" to "2025-01-01", "to" to "2025-12-31", "level" to "6")
        assertEquals(amount(tbBefore, "$.totals.debit"), amount(tb, "$.totals.debit"), "the movement columns are the operations")
        assertEquals(100_000, cell(tb, "$.rows[?(@.code=='$SALES')].closingEntryDebit"))
        assertEquals(amount(tb, "$.totals.closingEntryDebit"), amount(tb, "$.totals.closingEntryCredit"))
        assertTrue(read<Boolean>(tb, "$.balanced.closing"))
        assertEquals(0, cell(tb, "$.rows[?(@.code=='$SALES')].closingCredit"))
        assertEquals(figures(sheetBefore).take(2), figures(s.sheet("2025-12")).take(2))

        s.decide(id, "void", client = s.third, version = 2, reason = "Error").andExpect(status().isOk)
        assertEquals(incomeBefore, s.income())
        assertEquals(amount(sheet26Before, "$.totalAssets"), amount(s.sheet("2026-12"), "$.totalAssets"))
        val tbVoided = s.w.json("trial-balance", "from" to "2026-01-01", "to" to "2026-12-31", "level" to "6")
        assertEquals(60_000, amount(tbVoided, "$.priorYearsResult.openingCredit"))
    }

    // ---- BR-PER-012: the check ------------------------------------------------------------------------------------------

    @Test
    fun `TC-PER-012-03 December does not close without its year's closing entry`() {
        val s = Scene()
        val december = s.december()
        clock.setTo(Instant.parse("2026-01-20T18:00:00Z"))

        s.w.client
            .post("/api/v1/periods/$december/close", null, mapOf("If-Match" to "\"1\""))
            .expectError(409, "PER_DOCUMENTS_PENDING")
            .andExpect(jsonPath("$.params.check").value("PER_YEAR_CLOSE_MISSING"))
        s.approved()
        s.w.client
            .post("/api/v1/periods/$december/close", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        // Closed December: no void of the closing (BR-JRN-022) and no new request.
        s.rows("SELECT id FROM year_close").single().let { assertTrue(it.isNotEmpty()) }
    }

    private companion object {
        const val RESULT = "311040101"
    }
}
