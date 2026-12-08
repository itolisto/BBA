package com.bbacore.treasury.rec

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-TRE-009: Import a bank statement (BR-TRE-009, BR-TRE-010, BR-TRE-008). */
class StatementImportApiTest : ReconciliationTestBase() {
    private val sample =
        listOf(
            L("2026-11-03", 500_000, "778812", "DEPOSITO EFECTIVO", 2_500_000),
            L("2026-11-05", -849_600, "000123", "CHEQUE PAGADO", 1_650_400),
        )

    @Test
    fun `TC-TRE-009-02 the first statement, its opening line and the freeze`() {
        val c = Company()
        val result =
            c
                .import(c.importBody(11, sample, opening = 2_000_000, csv = true))
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("ABIERTO"))
                .andExpect(jsonPath("$.openingBalance").value(2_000_000))
                .andExpect(jsonPath("$.linesTotal").value(-349_600))
                .andExpect(jsonPath("$.lineCount").value(3))
                .andExpect(jsonPath("$.import.batch").value(1))
                .andExpect(jsonPath("$.import.imported").value(2))
                .andExpect(jsonPath("$.previous").value(null as Any?))
                .andExpect(jsonPath("$.canMatch").value(true))
        val id = UUID.fromString(result.read("$.id"))
        val lines = c.lines(id)
        assertEquals(listOf("SALDO_INICIAL", "MOVIMIENTO", "MOVIMIENTO"), lines.map { it["kind"] })
        assertEquals(listOf(2_000_000L, 500_000L, -849_600L), lines.map { (it["amount"] as Number).toLong() })
        assertEquals(listOf(1, 1, 1), lines.map { it["batch_no"] })
        assertEquals(listOf(0, 1, 2), lines.map { it["position"] })
        assertEquals(
            "2026-11-01",
            c.rows("SELECT line_date::text AS d FROM bank_statement_line WHERE kind = 'SALDO_INICIAL'").single()["d"],
        )
        val account = c.auditor.get("/api/v1/bank-accounts/${c.bi}")
        assertEquals(true, account.read<Boolean>("$.hasMovements"))
        assertEquals(4, account.read<Int>("$.statementFormat.debitColumn"))
        assertEquals("DD/MM/YYYY", account.read<String>("$.statementFormat.dateFormat"))
        c.manager
            .patch(
                "/api/v1/bank-accounts/${c.bi}",
                """{"ledgerAccountId":"${c.account("111020104")}"}""",
                "\"${account.read<Int>("$.version")}\"",
            ).expectError(409, "TRE_BANK_ACCOUNT_HAS_MOVEMENTS")
        val event = auditEvents(c.tenant, "bank_statement.import").first()
        listOf("\"source\": \"CSV\"", "BI-11.csv", "ab".repeat(32), "\"imported\": 2", "\"skipped\": 0", "\"total\": -349600").forEach {
            assertTrue(event.after!!.contains(it), "$it in ${event.after}")
        }
    }

    @Test
    fun `TC-TRE-009-03 append, then the next month`() {
        clock.setTo(Instant.parse("2027-03-10T18:00:00Z"))
        val c = Company()
        com.bbacore.testsupport.LedgerSeed
            .openYear(c.tenant, YEAR + 1)
        val november = c.imported(11, sample, opening = 2_000_000)
        c
            .import(c.importBody(11, listOf(L("2026-11-20", -4_500))))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.import.batch").value(2))
            .andExpect(jsonPath("$.version").value(2))
        c
            .import(c.importBody(12, listOf(L("2026-12-02", 1_000)), opening = 5))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("openingBalance"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        c
            .import(c.importBody(12, listOf(L("2026-12-02", 1_000))))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.previous.id").value(november.toString()))
            .andExpect(jsonPath("$.previous.status").value("ABIERTO"))
            .andExpect(jsonPath("$.openingBalance").value(null as Any?))
            .andExpect(jsonPath("$.canMatch").value(false))
        assertEquals(
            0,
            c
                .rows(
                    "SELECT 1 FROM bank_statement_line l JOIN bank_statement s ON s.id = l.statement_id WHERE s.month = 12 AND l.kind = 'SALDO_INICIAL'",
                ).size,
        )
        c
            .import(c.importBody(2, listOf(L("2027-02-02", 1_000)), year = YEAR + 1))
            .expectError(409, "TRE_STATEMENT_PREVIOUS_MISSING")
            .andExpect(jsonPath("$.params.year").value(2027))
            .andExpect(jsonPath("$.params.month").value(1))
    }

    @Test
    fun `TC-TRE-009-04 duplicates`() {
        val c = Company()
        val fees = listOf(L("2026-11-30", -4_500), L("2026-11-30", -4_500))
        val november = c.imported(11, fees + L("2026-11-29", -100, "123"), opening = 0)
        c
            .import(c.importBody(11, fees))
            .expectError(409, "TRE_STATEMENT_LINE_DUPLICATE")
            .andExpect(jsonPath("$.params.indexes[0]").value(0))
            .andExpect(jsonPath("$.params.indexes[1]").value(1))
            .andExpect(jsonPath("$.params.count").value(2))
        c
            .import(c.importBody(11, fees, skip = true))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.import.imported").value(0))
            .andExpect(jsonPath("$.import.batch").value(null as Any?))
            .andExpect(jsonPath("$.import.skipped.length()").value(2))
        c
            .import(c.importBody(11, fees + L("2026-11-30", -4_500), skip = true))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.import.imported").value(1))
            .andExpect(jsonPath("$.import.skipped.length()").value(2))
        c.import(c.importBody(11, listOf(L("2026-11-29", -100, "00 123")))).expectError(409, "TRE_STATEMENT_LINE_DUPLICATE")
        // Another bank account's identical line is not a duplicate.
        c.imported(11, fees, opening = 0, bank = c.bac)
        // A discarded line no longer counts: its file imports again.
        c.discard(november, """"lineIds":["${c.lineId(november, -100)}"]""").andExpect(status().isOk)
        c.import(c.importBody(11, listOf(L("2026-11-29", -100, "123")))).andExpect(status().isOk)
        // The database refuses a second live line with the same key.
        val key =
            c
                .rows(
                    "SELECT dedupe_key FROM bank_statement_line WHERE statement_id = ? AND amount = -4500 LIMIT 1",
                    november,
                ).single()["dedupe_key"]
        val refused =
            TestTenants.ownerAttempt(
                c.tenant,
                "INSERT INTO bank_statement_line (id, tenant_id, statement_id, bank_account_id, kind, batch_no, position, line_date, " +
                    "amount, dedupe_key, source) VALUES ('${UUID.randomUUID()}', '${c.tenant}', " +
                    "'$november', '${c.bi}', 'MOVIMIENTO', 9, 1, " +
                    "'2026-11-30', -4500, '$key', 'MANUAL')",
            )
        assertTrue(refused.orEmpty().contains("bank_statement_line_dedupe_uq"), refused)
    }

    @Test
    fun `TC-TRE-009-05 validation`() {
        val c = Company()

        fun errors(body: String) = c.import(body).expectError(400, "VALIDATION_FAILED").fieldErrors()
        assertEquals(
            setOf("year" to "REQUIRED", "month" to "REQUIRED", "source" to "REQUIRED", "lines" to "REQUIRED"),
            errors("{}").toSet(),
        )
        assertEquals(
            setOf("fileName" to "REQUIRED", "format" to "REQUIRED"),
            errors("""{"year":2026,"month":11,"source":"CSV","lines":[{"date":"2026-11-01","amount":1}]}""").toSet(),
        )
        assertEquals(listOf("month" to "OUT_OF_RANGE"), errors(c.importBody(13, listOf(L("2026-11-01", 1)))))
        assertEquals(listOf("month" to "OUT_OF_RANGE"), errors(c.importBody(12, listOf(L("2027-12-01", 1)), year = 2027)))
        assertEquals(listOf("year" to "OUT_OF_RANGE"), errors(c.importBody(12, listOf(L("2025-12-01", 1)), year = 2025)))
        assertEquals(listOf("lines[0].date" to "OUT_OF_RANGE"), errors(c.importBody(11, listOf(L("2026-10-31", 1)))))
        assertEquals(listOf("lines[0].amount" to "OUT_OF_RANGE"), errors(c.importBody(11, listOf(L("2026-11-01", 0)))))
        assertEquals(
            listOf("lines[0].amount" to "INVALID_FORMAT"),
            errors("""{"year":2026,"month":11,"source":"MANUAL","lines":[{"date":"2026-11-01","amount":12.5}]}"""),
        )
        assertEquals(listOf("lines" to "OUT_OF_RANGE"), errors(c.importBody(11, List(3001) { L("2026-11-01", 1) })))
        // A file has lines; a month typed with none is a statement with no movement (A5, TC-TRE-009-14).
        assertEquals(listOf("lines" to "OUT_OF_RANGE"), errors(c.importBody(11, emptyList(), csv = true)))
        assertEquals(
            listOf("lines[0].description" to "TOO_LONG"),
            errors(c.importBody(11, listOf(L("2026-11-01", 1, description = "x".repeat(201))))),
        )
        assertEquals(
            listOf("lines[0].reference" to "TOO_LONG"),
            errors(c.importBody(11, listOf(L("2026-11-01", 1, reference = "x".repeat(41))))),
        )
        assertEquals(listOf("format" to "UNKNOWN_FIELD"), errors(c.importBody(11, listOf(L("2026-11-01", 1)), extra = ""","format":{}""")))
        assertEquals(
            listOf("status" to "UNKNOWN_FIELD"),
            errors(c.importBody(11, listOf(L("2026-11-01", 1)), extra = ""","status":"CERRADO"""")),
        )
        assertEquals(
            listOf("lines[0].description" to "INVALID_FORMAT"),
            errors(c.importBody(11, listOf(L("2026-11-01", 1, description = "A\\u0007B")))),
        )
        // A tab is allowed in the bank's text.
        c.import(c.importBody(11, listOf(L("2026-11-01", 1, description = "A\\tB")), opening = 0)).andExpect(status().isCreated)
        assertEquals(
            setOf("format.dateFormat" to "NOT_ALLOWED_VALUE", "format.creditColumn" to "REQUIRED", "format.color" to "UNKNOWN_FIELD"),
            errors(
                """{"year":2026,"month":11,"source":"CSV","fileName":"a.csv","format":{"dateColumn":1,"debitColumn":2,""" +
                    """"dateFormat":"YYYYMMDD","decimalSeparator":".","color":1},"lines":[{"date":"2026-11-01","amount":1}]}""",
            ).toSet(),
        )
        assertEquals(1, c.rows("SELECT 1 FROM bank_statement").size, "only the tab line's statement was saved")
    }

    @Test
    fun `TC-TRE-009-06 running balances`() {
        val c = Company()
        c
            .import(c.importBody(11, listOf(L("2026-11-01", 100, balance = 1_100), L("2026-11-02", 200, balance = 1_400)), opening = 1_000))
            .expectError(422, "TRE_STATEMENT_BALANCE_CHAIN")
            .andExpect(jsonPath("$.params.index").value(1))
            .andExpect(jsonPath("$.params.expected").value(1_300))
            .andExpect(jsonPath("$.params.balance").value(1_400))
        assertEquals(0, c.rows("SELECT 1 FROM bank_statement").size)
        c
            .import(c.importBody(11, listOf(L("2026-11-01", 100, balance = 1_100), L("2026-11-02", 200)), opening = 1_000))
            .andExpect(status().isCreated)
    }

    @Test
    fun `TC-TRE-009-07 a closed month, before the first, the opening corrected`() {
        val c = Company()
        val october = c.imported(10, listOf(L("2026-10-05", 1_000)), opening = 50_000)
        val opening = c.openingLine(october)
        // October open: a corrected opening replaces the unmatched line.
        c.import(c.importBody(10, listOf(L("2026-10-06", 7)), opening = 60_000)).andExpect(status().isOk)
        assertEquals("DESCARTADA", c.rows("SELECT status FROM bank_statement_line WHERE id = ?", opening).single()["status"])
        val replaced = c.openingLine(october)
        assertEquals(
            60_000L,
            (c.rows("SELECT amount FROM bank_statement_line WHERE id = ?", replaced).single()["amount"] as Number).toLong(),
        )
        // The database: the opening balance does not change under a live opening line; a line is never edited, and goes only into
        // its statement's month; a later statement needs the previous month's.
        val user = UUID.randomUUID()
        assertTrue(
            TestTenants
                .ownerAttempt(c.tenant, "UPDATE bank_statement SET opening_balance = 1, version = version + 1 WHERE id = '$october'")
                .orEmpty()
                .contains("opening balance changes only"),
        )
        assertTrue(
            TestTenants
                .ownerAttempt(c.tenant, "UPDATE bank_statement_line SET amount = 9 WHERE id = '$replaced'")
                .orEmpty()
                .contains("never edited"),
        )
        assertTrue(
            TestTenants
                .ownerAttempt(
                    c.tenant,
                    "INSERT INTO bank_statement_line (id, tenant_id, statement_id, bank_account_id, kind, batch_no, position, line_date, " +
                        "amount, dedupe_key, source) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$october', " +
                        "'${c.bi}', 'MOVIMIENTO', 9, " +
                        "1, '2026-11-02', 5, '2026-11-02|5||1', 'MANUAL')",
                ).orEmpty()
                .contains("dated in its month"),
        )
        assertTrue(
            TestTenants
                .ownerAttempt(
                    c.tenant,
                    "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, created_by, updated_by) VALUES " +
                        "('${UUID.randomUUID()}', '${c.tenant}', '${c.bi}', 2026, 12, false, '$user', '$user')",
                ).orEmpty()
                .contains("needs the previous month"),
        )
        // Matched with the book's opening, the opening can no longer change.
        val goLive = c.manual(60_000, "2026-09-30")
        c.matched(october, listOf(replaced), listOf(goLive to 1))
        c
            .import(c.importBody(10, listOf(L("2026-10-07", 8)), opening = 70_000))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        // Close October and November, then import into each.
        c.closed(october, 60_000 + 1_000 + 7)
        val november = c.imported(11, listOf(L("2026-11-05", 10)))
        c.closed(november, 61_017)
        c
            .import(
                c.importBody(11, listOf(L("2026-11-06", 11))),
            ).expectError(409, "TRE_STATEMENT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("CERRADO"))
        c
            .import(c.importBody(9, listOf(L("2026-09-06", 11))))
            .expectError(409, "TRE_STATEMENT_BEFORE_FIRST")
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(10))
        assertEquals(4, c.rows("SELECT 1 FROM bank_statement_line WHERE status <> 'DESCARTADA'").size, "nothing imported by the refusals")
    }

    @Test
    fun `TC-TRE-009-08 idempotent replay`() {
        val c = Company()
        val key = UUID.randomUUID().toString()
        val body = c.importBody(11, sample, opening = 0)
        val first = c.import(body, key = key).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, c.import(body, key = key).andExpect(status().isCreated).read<String>("$.id"))
        c.import(c.importBody(11, sample, opening = 1), key = key).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(2, c.rows("SELECT 1 FROM bank_statement_line").size)
        assertEquals(1, auditEvents(c.tenant, "bank_statement.import").size)
    }

    @Test
    fun `TC-TRE-009-09 tenant isolation and no permission`() {
        val a = Company()
        val b = Company()
        b.import(b.importBody(11, sample, opening = 0), bank = a.bi).expectError(404, "RESOURCE_NOT_FOUND")
        a
            .import(
                a.importBody(11, sample, opening = 0),
                by = a.auditor,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        a.import(a.importBody(11, sample, opening = 0), bank = UUID.randomUUID()).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(0, a.rows("SELECT 1 FROM bank_statement").size)
        // As the application role, B's binding sees none of A's rows (RLS only, no tenant condition).
        a.imported(11, sample, opening = 0)
        assertEquals(1, a.rows("SELECT 1 FROM bank_statement").size)
        assertEquals(0, appCount(b.tenant, "bank_statement"))
        assertEquals(1, appCount(a.tenant, "bank_statement"))
        assertEquals(0, appCount(b.tenant, "bank_statement_line"))
    }

    @Test
    fun `TC-TRE-009-09 every table of the reconciliation is isolated by RLS alone`() {
        val a = Company()
        val b = Company()
        // In A: a CSV import (its mapping), a match, a close with a line outstanding, a reopening.
        val s =
            a
                .import(
                    a.importBody(11, sample, opening = 0, csv = true),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
                .let(UUID::fromString)
        a.matched(s, listOf(a.lineId(s, 500_000)), listOf(a.entryOf(a.movement(500_000, "2026-11-03")) to 1))
        a.closed(s, -349_600)
        a.reopen(s).andExpect(status().isOk)
        val tables =
            listOf(
                "bank_statement",
                "bank_statement_line",
                "bank_statement_format",
                "bank_match",
                "bank_match_item",
                "bank_statement_outstanding",
                "bank_statement_reopening",
            )
        assertEquals(tables.associateWith { true }, tables.associateWith { appCount(a.tenant, it) > 0 })
        assertEquals(tables.associateWith { 0L }, tables.associateWith { appCount(b.tenant, it) })
    }

    @Test
    fun `TC-TRE-009-10 two imports at once`() {
        clock.setTo(Instant.parse("2026-12-20T18:00:00Z"))
        val c = Company()
        val november = c.imported(11, listOf(L("2026-11-01", 5)), opening = 0)
        val body = c.importBody(11, listOf(L("2026-11-10", 100), L("2026-11-11", 200)), skip = true)
        repeat(3) { race(c, body, expectBoth = 200) }
        // Two imports that each create December at once: one creates it, the other appends to it.
        val december = c.importBody(12, listOf(L("2026-12-01", 1)), skip = true)
        val codes = race(c, december, expectBoth = null)
        assertEquals(setOf(200, 201), codes.toSet(), "one created, one appended")
        assertEquals(
            2,
            c
                .rows(
                    "SELECT 1 FROM bank_statement_line l JOIN bank_statement s ON s.id = l.statement_id WHERE s.month = 11 AND l.amount IN (100, 200)",
                ).size,
        )
        assertEquals(1, c.rows("SELECT 1 FROM bank_statement WHERE month = 12").size)
        assertNotNull(november)
    }

    @Test
    fun `TC-TRE-009-11 an inactive bank account that never had a movement`() {
        val c = Company()
        // E11 (BR-TRE-008, the user's decision of 10a stage 2): refused, nothing written, the account still unmarked.
        val closed = c.bankAccount("111020103", "BAC dólares", "BAC Credomatic", "000-3", active = false)
        c.import(c.importBody(11, sample, opening = 0), bank = closed).expectError(409, "TRE_BANK_ACCOUNT_INACTIVE")
        assertEquals(0, c.rows("SELECT 1 FROM bank_statement WHERE bank_account_id = ?", closed).size)
        assertEquals(false, c.auditor.get("/api/v1/bank-accounts/$closed").read<Boolean>("$.hasMovements"))
        // Its ledger account is free to change again (UC-TRE-004 E6 means movements only, as before 10a).
        c.manager
            .patch("/api/v1/bank-accounts/$closed", """{"ledgerAccountId":"${c.account("111020104")}"}""", "\"1\"")
            .andExpect(status().isOk)
        // An inactive account with movements still takes its last months' statements.
        c.movement(1_000, "2026-11-02", bank = c.bac)
        val version = c.auditor.get("/api/v1/bank-accounts/${c.bac}").read<Int>("$.version")
        c.manager.patch("/api/v1/bank-accounts/${c.bac}", """{"active":false}""", "\"$version\"").andExpect(status().isOk)
        c.import(c.importBody(11, sample, opening = 0), bank = c.bac).andExpect(status().isCreated)
        // The database refuses a statement of an unmarked account, active or not (bank_statement_guard, BR-TRE-008).
        val fresh = c.bankAccount("111020105", "Internacional", "Banco Internacional", "000-5")
        listOf(closed, fresh).forEach { bank ->
            val refused =
                TestTenants.ownerAttempt(
                    c.tenant,
                    "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance) " +
                        "VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$bank', 2026, 11, true, 0)",
                )
            assertTrue(refused.orEmpty().contains("BR-TRE-008"), refused)
        }
    }

    @Test
    fun `TC-TRE-009-12 two first statements of a used account at once`() {
        clock.setTo(Instant.parse("2026-12-20T18:00:00Z"))
        // Stage 1's follow-up: an account that already has movements and no statement; two imports at once, each creating the
        // account's first statement of another month. Both used to see no statement and race on bank_statement_first_uq (500).
        repeat(4) {
            val c = Company()
            c.movement(1_000, "2026-11-02")
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)
            val tasks =
                listOf(11, 12).map { month ->
                    pool.submit<Pair<Int, String>> {
                        start.await()
                        val result = c.import(c.importBody(month, listOf(L("2026-$month-05", 100)), opening = 0))
                        result.andReturn().response.status to result.body()
                    }
                }
            start.countDown()
            val answers = tasks.map { it.get(30, TimeUnit.SECONDS) }
            pool.shutdown()
            val codes = answers.map { it.first }
            assertTrue(codes.none { it >= 500 }, "no 500: $answers")
            assertTrue(201 in codes, "one created the first statement: $answers")
            assertEquals(1, c.rows("SELECT 1 FROM bank_statement WHERE is_first").size)
            // The loser is November before December's first (409 TRE_STATEMENT_BEFORE_FIRST), or December after November with an
            // opening it may not send (400 UNKNOWN_FIELD on openingBalance).
            answers.filter { it.first != 201 }.forEach { (code, body) ->
                assertTrue(
                    (code == 409 && body.contains("TRE_STATEMENT_BEFORE_FIRST")) || (code == 400 && body.contains("openingBalance")),
                    body,
                )
            }
        }
    }

    @Test
    fun `TC-TRE-009-13 a first import and the account's deactivation at once`() {
        // E11's race (owed from 10a stage 2): an active account without movements, its first import and its deactivation at once.
        // The import marks the account under its lock only while it is active (markUsed), so it either marks it first (the import
        // 201; the deactivation then 200, or 412 on the version the mark moved) or meets it inactive (409 E11). Never a 500, and
        // never a statement of an unmarked account.
        repeat(4) {
            val c = Company()
            val fresh = c.bankAccount("111020105", "Internacional", "Banco Internacional", "000-5")
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)
            val import =
                pool.submit<Pair<Int, String>> {
                    start.await()
                    c.import(c.importBody(11, sample, opening = 0), bank = fresh).let { it.andReturn().response.status to it.body() }
                }
            val deactivate =
                pool.submit<Pair<Int, String>> {
                    start.await()
                    c.manager
                        .patch("/api/v1/bank-accounts/$fresh", """{"active":false}""", "\"1\"")
                        .let { it.andReturn().response.status to it.body() }
                }
            start.countDown()
            val imported = import.get(30, TimeUnit.SECONDS)
            val deactivated = deactivate.get(30, TimeUnit.SECONDS)
            pool.shutdown()
            when (imported.first) {
                201 -> assertTrue(deactivated.first == 200 || deactivated.first == 412, "$imported / $deactivated")
                409 -> {
                    assertTrue(imported.second.contains("TRE_BANK_ACCOUNT_INACTIVE"), imported.second)
                    assertEquals(200, deactivated.first, deactivated.second)
                }
                else -> error("the import answered $imported (the deactivation $deactivated)")
            }
            val statements = c.rows("SELECT 1 FROM bank_statement WHERE bank_account_id = ?", fresh).size
            val marked = c.auditor.get("/api/v1/bank-accounts/$fresh").read<Boolean>("$.hasMovements")
            assertEquals(imported.first == 201, statements == 1)
            assertEquals(statements == 1, marked, "a statement exactly when the account is marked")
        }
    }

    /** Two imports of [body] at the same moment; answers both statuses. */
    private fun race(
        c: Company,
        body: String,
        expectBoth: Int?,
    ): List<Int> {
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val tasks =
            List(2) {
                pool.submit<Int> {
                    start.await()
                    c
                        .import(body)
                        .andReturn()
                        .response.status
                }
            }
        start.countDown()
        val codes = tasks.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()
        expectBoth?.let { assertEquals(listOf(it, it), codes) }
        return codes
    }
}
