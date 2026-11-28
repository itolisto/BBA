package com.bbacore.treasury.card

import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-TRE-015 (record), UC-TRE-016 (list), UC-TRE-017 (see): the card processors' settlements (BR-TRE-014, BR-TRE-015). */
class CardSettlementApiTest : CardTestBase() {
    @Test
    fun `TC-TRE-015-02 the entry and its match`() {
        val k = Card()
        val c = k.c
        k.sales(1_500_000, "2026-11-02")
        val region = TestDimensions.region(c.tenant, "01")
        val branch = TestDimensions.branch(c.tenant, region, "0101")
        val s = c.imported(11, listOf(L("2026-11-04", 1_206_250, "LIQ-0032")), opening = 0)
        val line = c.lineId(s, 1_206_250)
        val before = c.version(s)
        val result =
            k
                .settle(k.body(line, 1_250_000, 43_750, reference = "LIQ-20261104-0032", extra = ""","branchId":"$branch""""))
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.net").value(1_206_250))
                .andExpect(jsonPath("$.status").value("REGISTRADA"))
                .andExpect(jsonPath("$.entry.status").value("POSTED"))
                .andExpect(jsonPath("$.statementLine.id").value(line.toString()))
                .andExpect(jsonPath("$.statementLine.statementId").value(s.toString()))
                .andExpect(jsonPath("$.match.statementId").value(s.toString()))
                .andExpect(jsonPath("$.match.month").value(11))
                .andExpect(jsonPath("$.branch.id").value(branch.toString()))
        val id = UUID.fromString(result.read("$.id"))
        assertTrue(result.read<String>("$.entry.number").startsWith("IN-2026-"))
        val entry = k.entryOf(id)
        val header =
            c
                .rows(
                    "SELECT type, origin, document_type, document_id, document_purpose, reference, status FROM journal_entry WHERE id = ?",
                    entry,
                ).single()
        assertEquals(
            listOf("IN", "TREASURY", "CARD_SETTLEMENT", id, "MAIN", "LIQ-20261104-0032", "POSTED"),
            listOf("type", "origin", "document_type", "document_id", "document_purpose", "reference", "status").map { header[it] },
        )
        val lines =
            c.rows(
                "SELECT line_no, account_id, debit, credit, branch_id FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no",
                entry,
            )
        assertEquals(
            listOf(
                listOf(1, c.account("111020101"), 1_206_250L, 0L, branch),
                listOf(2, k.feeAccount, 43_750L, 0L, branch),
                listOf(3, k.receivable, 0L, 1_250_000L, branch),
            ),
            lines.map {
                listOf(
                    it["line_no"],
                    it["account_id"],
                    (it["debit"] as Number).toLong(),
                    (it["credit"] as Number).toLong(),
                    it["branch_id"],
                )
            },
        )
        assertEquals(250_000, k.receivableBalance())
        assertEquals(true, c.auditor.get("/api/v1/bank-accounts/${c.bi}").read<Boolean>("$.hasMovements"))
        val matched = c.rows("SELECT status, match_id FROM bank_statement_line WHERE id = ?", line).single()
        assertEquals("CONCILIADA", matched["status"])
        assertEquals(
            listOf(entry to 1),
            c.rows("SELECT entry_id, line_no FROM bank_match_item WHERE match_id = ? AND active", matched["match_id"]).map {
                it["entry_id"] to it["line_no"]
            },
        )
        assertEquals(before + 1, c.version(s))
        val created = auditEvents(c.tenant, "card_settlement.create").single()
        listOf("VisaNet", "LIQ-20261104-0032", "\"gross\": 1250000", "\"fee\": 43750", "\"net\": 1206250", "IN-2026-").forEach {
            assertTrue(created.after!!.contains(it), "$it in ${created.after}")
        }
        assertEquals(1, auditEvents(c.tenant, "bank_match.create").size)
        assertTrue(auditEvents(c.tenant, "journal_entry.post").any { it.entityId == entry })
    }

    @Test
    fun `TC-TRE-015-03 the unsettled amount`() {
        val k = Card(fees = false)
        val c = k.c
        k.sales(70_000, "2026-11-02")
        k.sales(30_000, "2026-11-10")
        val s =
            c.imported(
                11,
                listOf(
                    L("2026-11-04", 100_000, "A"),
                    L("2026-11-04", 70_000, "B"),
                    L("2026-11-26", 30_001, "C"),
                    L("2026-11-26", 20_000, "D"),
                    L("2026-11-26", 20_000, "E"),
                    L("2026-11-26", 1, "F"),
                ),
                opening = 0,
            )
        val lines = c.lines(s).filter { it["kind"] == "MOVIMIENTO" }.map { it["id"] as UUID }
        // The balance only for who reads balances (report.read; the fix round of 10a, security review INFO-4): the treasurer of this
        // fixture has none, so the refusals carry the gross only (the balance itself: TC-TRE-015-10).
        // Up to the 4th only 70 000 is unsettled; over all dates 100 000: the lower one is available.
        k
            .settle(k.body(lines[0], 100_000, 0))
            .expectError(422, "TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE")
            .andExpect(jsonPath("$.params.gross").value(100_000))
            .andExpect(jsonPath("$.params.available").doesNotExist())
        k.settled(lines[1], 70_000, 0)
        k
            .settle(k.body(lines[2], 30_001, 0, date = "2026-11-26"))
            .expectError(422, "TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE")
        // Two settlements of 20 000 at once on the 30 000 left, from the statements of two bank accounts (so no statement lock
        // orders them): the company's settlement lock serialises them, so never both.
        val bac = c.imported(11, listOf(L("2026-11-26", 20_000, "E")), opening = 0, bank = c.bac)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val tasks =
            listOf(lines[3] to c.bi, c.lineId(bac, 20_000) to c.bac).map { (line, bank) ->
                pool.submit<Int> {
                    start.await()
                    k
                        .settle(k.body(line, 20_000, 0, date = "2026-11-26", bank = bank))
                        .andReturn()
                        .response.status
                }
            }
        start.countDown()
        val codes = tasks.map { it.get(30, TimeUnit.SECONDS) }.sorted()
        pool.shutdown()
        assertEquals(listOf(201, 422), codes)
        assertEquals(10_000, k.receivableBalance())
        // A card sale voided after its settlement (a credit of 15 000) leaves the account below zero: nothing can be settled.
        k.sales(-15_000, "2026-11-20")
        k
            .settle(k.body(lines[5], 1, 0, date = "2026-11-26"))
            .expectError(422, "TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE")
            .andExpect(jsonPath("$.params.gross").value(1))
        assertEquals(2, c.rows("SELECT 1 FROM card_settlement").size)
    }

    @Test
    fun `TC-TRE-015-04 no commission, roles missing`() {
        val k = Card(fees = false)
        val c = k.c
        k.sales(100_000, "2026-11-02")
        val s = c.imported(11, listOf(L("2026-11-04", 10_000, "A"), L("2026-11-04", 9_900, "B"), L("2026-11-04", 8_000, "C")), opening = 0)
        // A1: no commission, two lines; CARD_FEES is not read.
        val two = k.settled(c.lineId(s, 10_000), 10_000, 0)
        assertEquals(
            listOf(1, 2),
            c.rows("SELECT line_no FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no", k.entryOf(two)).map { it["line_no"] },
        )
        val entries = c.rows("SELECT 1 FROM journal_entry WHERE type = 'IN'").size
        k
            .settle(k.body(c.lineId(s, 9_900), 10_000, 100))
            .expectError(422, "TRE_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CARD_FEES"))
        k.role("CARD_RECEIVABLES", null)
        k
            .settle(k.body(c.lineId(s, 8_000), 8_000, 0))
            .expectError(422, "TRE_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CARD_RECEIVABLES"))
        assertEquals(entries, c.rows("SELECT 1 FROM journal_entry WHERE type = 'IN'").size, "no entry, no number")
        assertEquals(1, c.rows("SELECT 1 FROM card_settlement").size)
    }

    @Test
    fun `TC-TRE-015-05 the payout line`() {
        val k = Card()
        val c = k.c
        k.sales(2_000_000, "2026-11-02")
        val s = c.imported(11, listOf(L("2026-11-04", 1_206_250), L("2026-11-04", -500), L("2026-11-05", 7_000)), opening = 0)
        val line = c.lineId(s, 1_206_250)
        c.matched(s, listOf(c.lineId(s, 7_000)), listOf(c.entryOf(c.movement(7_000, "2026-11-05")) to 1))
        // BAC: October open, so November takes no match; its November line.
        c.imported(10, listOf(L("2026-10-10", 1)), opening = 0, bank = c.bac)
        val bacNovember = c.imported(11, listOf(L("2026-11-04", 9_000)), bank = c.bac)
        val version = c.version(s)
        k
            .settle(k.body(line, 1_250_000, 43_751))
            .expectError(422, "TRE_LINE_AMOUNT_MISMATCH")
            .andExpect(jsonPath("$.params.lineAmount").value(1_206_250))
            .andExpect(jsonPath("$.params.amount").value(1_206_249))
            .andExpect(jsonPath("$.params.kind").value("CARD_SETTLEMENT"))
        k.settle(k.body(c.lineId(s, -500), 1_000, 0)).expectError(422, "TRE_LINE_AMOUNT_MISMATCH")
        k
            .settle(k.body(c.lines(s).first { (it["amount"] as Number).toLong() == 7_000L }["id"] as UUID, 7_000, 0))
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("MATCHED"))
        k
            .settle(k.body(c.lineId(bacNovember, 9_000), 9_000, 0))
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("OTHER_ACCOUNT"))
        k
            .settle(k.body(c.lineId(bacNovember, 9_000), 9_000, 0, bank = c.bac))
            .expectError(409, "TRE_STATEMENT_PREVIOUS_OPEN")
            .andExpect(jsonPath("$.params.month").value(10))
        k.settle(k.body(null, 1_250_000, 43_750)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("statementLineId" to "REQUIRED"), it.fieldErrors())
        }
        k.settle(k.body(UUID.randomUUID(), 1_250_000, 43_750)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("statementLineId" to "REFERENCE_NOT_FOUND"), it.fieldErrors())
        }
        k.settle(k.body(line, 1_250_000, 43_750, date = "2026-11-03")).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("date" to "OUT_OF_RANGE"), it.fieldErrors())
        }
        assertEquals(version, c.version(s), "nothing written by the refusals")
        assertEquals(0, c.rows("SELECT 1 FROM card_settlement").size)
        val id = k.settled(line, 1_250_000, 43_750)
        k.get(id).andExpect(jsonPath("$.statementLine.id").value(line.toString())).andExpect(jsonPath("$.match.id").exists())
        assertEquals(version + 1, c.version(s))
        assertEquals("CONCILIADA", c.rows("SELECT status FROM bank_statement_line WHERE id = ?", line).single()["status"])
    }

    @Test
    fun `TC-TRE-015-05 never dated after today`() {
        // BR-TRE-015 (the user's decision of 2026-11-27): the window UC-TRE-012 shares ends at the earlier of the month's end and today
        // (the clock's noon of the 26th); the body's check (E2, `max` today) refuses a later date before the window does (E8).
        val k = Card()
        val c = k.c
        k.sales(500_000, "2026-11-02")
        val s = c.imported(11, listOf(L("2026-11-20", 96_500)), opening = 0)
        val line = c.lineId(s, 96_500)
        k.settle(k.body(line, 100_000, 3_500, date = "2026-11-27")).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("date" to "OUT_OF_RANGE"), it.fieldErrors())
            it.andExpect(jsonPath("$.fieldErrors[0].params.max").value("2026-11-26"))
        }
        assertEquals(0, c.rows("SELECT 1 FROM card_settlement").size)
        val id = k.settled(line, 100_000, 3_500, date = "2026-11-26")
        k.get(id).andExpect(jsonPath("$.date").value("2026-11-26"))
    }

    @Test
    fun `TC-TRE-015-05 a payout line carried from a closed month is matched in the next open one`() {
        val k = Card()
        val c = k.c
        k.sales(50_000, "2026-10-02")
        // October closes with the payout outstanding (BR-TRE-015: recorded and matched in a later month, dated in it).
        val october = c.imported(10, listOf(L("2026-10-30", 48_000, "LIQ-OCT")), opening = 0)
        c.closed(october, 48_000)
        val november = c.imported(11, listOf(L("2026-11-03", 5)))
        val line = c.lineId(october, 48_000)
        k.settle(k.body(line, 50_000, 2_000, date = "2026-10-30")).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("date" to "OUT_OF_RANGE"), it.fieldErrors(), "dated in November, the month it is matched in")
        }
        val id = k.settled(line, 50_000, 2_000, date = "2026-11-02")
        k.get(id).andExpect(jsonPath("$.match.statementId").value(november.toString())).andExpect(jsonPath("$.match.month").value(11))
    }

    @Test
    fun `TC-TRE-015-05 the opening line, and a line whose settlement's match was removed`() {
        val k = Card()
        val c = k.c
        k.sales(100_000, "2026-11-01")
        val s = c.imported(11, listOf(L("2026-11-04", 9_000)), opening = 5_000)
        k
            .settle(k.body(c.openingLine(s), 5_000, 0, date = "2026-11-01"))
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("OPENING"))
        val line = c.lineId(s, 9_000)
        val id = k.settled(line, 9_000, 0)
        val match = c.rows("SELECT match_id FROM bank_statement_line WHERE id = ?", line).single()["match_id"] as UUID
        c.removeMatch(s, match).andExpect(status().isOk)
        // The line is pending again, but its settlement is still registered: a second one is refused (db-reviewer B1), and the
        // line can be matched again with the settlement's entry (UC-TRE-011).
        k
            .settle(k.body(line, 9_000, 0))
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("SETTLED"))
            .andExpect(jsonPath("$.params.documentType").value("CARD_SETTLEMENT"))
            .andExpect(jsonPath("$.params.documentId").value(id.toString()))
        // BR-TRE-016: nor a bank movement from it (the bank's ledger account would be debited twice, security review LOW-2).
        val deposit = """{"kind":"DEPOSITO","concept":"Depósito","counterpartAccountId":"${c.account("111020115")}"}"""
        c.treasurer
            .post("/api/v1/bank-statements/$s/lines/$line/movement", deposit, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("CARD_SETTLEMENT"))
        assertEquals(0, c.rows("SELECT 1 FROM bank_movement").size)
        c.matched(s, listOf(line), listOf(k.entryOf(id) to 1))
    }

    @Test
    fun `TC-TRE-015-09 a voided settlement frees its line for a movement`() {
        // BR-TRE-016: the void (which removes its match, UC-TRE-018) frees the line; then a bank movement may be recorded from it,
        // and the line no longer takes a settlement while that movement lives.
        val k = Card()
        val c = k.c
        k.sales(100_000, "2026-11-01")
        val s = c.imported(11, listOf(L("2026-11-04", 9_000, "LIQ-9")), opening = 0)
        val line = c.lineId(s, 9_000)
        val id = k.settled(line, 9_000, 0)
        k.void(id).andExpect(status().isOk)
        val deposit = """{"kind":"DEPOSITO","concept":"Depósito","counterpartAccountId":"${c.account("111020115")}"}"""
        val movement =
            c.treasurer
                .post("/api/v1/bank-statements/$s/lines/$line/movement", deposit, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
        c.removeMatch(s, UUID.fromString(movement.read("$.match.id"))).andExpect(status().isOk)
        k
            .settle(k.body(line, 9_000, 0))
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("BANK_MOVEMENT"))
    }

    @Test
    fun `TC-TRE-015-06 validation and the ledger`() {
        val k = Card()
        val c = k.c
        k.sales(100_000, "2026-10-02")
        val october = c.imported(10, listOf(L("2026-10-04", 9_000)), opening = 0)
        val november = c.imported(11, listOf(L("2026-11-05", 8_000)), opening = 0, bank = c.bac)
        val body = k.settle("{}").expectError(400, "VALIDATION_FAILED")
        assertEquals(
            setOf("statementLineId", "bankAccountId", "date", "processor", "processorReference", "gross", "fee", "concept"),
            body
                .fieldErrors()
                .filter { it.second == "REQUIRED" }
                .map { it.first }
                .toSet(),
        )
        val line = c.lineId(october, 9_000)
        k.settle(k.body(line, 9_000, 9_000, date = "2026-10-04")).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("fee" to "OUT_OF_RANGE"), it.fieldErrors())
        }
        k.settle(k.body(line, 9_000, 0, date = "2026-10-04", extra = ""","net":1""")).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("net" to "UNKNOWN_FIELD"), it.fieldErrors())
        }
        k
            .settle(k.body(line, 9_000, 0, date = "2026-11-27"))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertTrue(it.fieldErrors().contains("date" to "OUT_OF_RANGE"), "a date after today") }
        k
            .settle(k.body(line, 9_000, 0, reference = "x".repeat(31), processor = "p".repeat(81), date = "2026-10-04"))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("processorReference" to "TOO_LONG", "processor" to "TOO_LONG"), it.fieldErrors().toSet()) }
        // The ledger: a closed period; a commission's account that requires a cost centre (line 2).
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '${c.periods.getValue(10)}'",
        )
        k.settle(k.body(line, 9_000, 0, date = "2026-10-04")).expectError(409, "JRN_PERIOD_CLOSED")
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE code = '$FEES'")
        k
            .settle(k.body(c.lineId(november, 8_000), 8_500, 500, date = "2026-11-05", bank = c.bac))
            .expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .andExpect(jsonPath("$.params.line").value(2))
        assertEquals(0, c.rows("SELECT 1 FROM card_settlement").size)
        assertEquals(0, c.rows("SELECT 1 FROM journal_entry WHERE document_type = 'CARD_SETTLEMENT'").size)
    }

    @Test
    fun `TC-TRE-015-07 replay, isolation, permission`() {
        val k = Card()
        val c = k.c
        val b = Card()
        k.sales(100_000, "2026-11-02")
        val s = c.imported(11, listOf(L("2026-11-04", 9_000), L("2026-11-05", 8_000)), opening = 0)
        val key = UUID.randomUUID().toString()
        val body = k.body(c.lineId(s, 9_000), 10_000, 1_000, reference = "LIQ-1")
        val first = k.settle(body, key = key).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, k.settle(body, key = key).andExpect(status().isCreated).read<String>("$.id"))
        k.settle(k.body(c.lineId(s, 8_000), 8_000, 0), key = key).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, c.rows("SELECT 1 FROM card_settlement").size)
        assertEquals(1, c.rows("SELECT 1 FROM bank_match").size)
        // B names A's bank account and line: neither is a reference of B.
        b.settle(b.body(c.lineId(s, 8_000), 8_000, 0, bank = c.bi)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(
                setOf("bankAccountId" to "REFERENCE_NOT_FOUND", "statementLineId" to "REFERENCE_NOT_FOUND"),
                it.fieldErrors().toSet(),
            )
        }
        k
            .settle(k.body(c.lineId(s, 8_000), 8_000, 0), by = c.auditor)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank_movement.create"))
        k
            .settle(k.body(c.lineId(s, 8_000), 8_000, 0), by = c.manager)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        // As the application role, B's binding sees none of A's settlements (RLS only).
        assertEquals(1L, appCount(c.tenant, "card_settlement"))
        assertEquals(0L, appCount(b.tenant, "card_settlement"))
    }

    @Test
    fun `TC-TRE-016-02 default order, tie, filters`() {
        val k = Card()
        val c = k.c
        k.sales(1_000_000, "2026-11-01")
        val s =
            c.imported(
                11,
                listOf(L("2026-11-03", 1_000, "A"), L("2026-11-05", 2_000, "B"), L("2026-11-05", 3_000, "C"), L("2026-11-07", 4_000, "D")),
                opening = 0,
            )
        val a = k.settled(c.lineId(s, 1_000), 1_000, 0, date = "2026-11-03")
        val b = k.settle(k.body(c.lineId(s, 2_000), 2_000, 0, date = "2026-11-05", processor = "BAC Credomatic")).read<String>("$.id")
        val cc = k.settled(c.lineId(s, 3_000), 3_100, 100, date = "2026-11-05")
        val d = k.settled(c.lineId(s, 4_000), 4_000, 0, date = "2026-11-07")
        k.void(d).andExpect(status().isOk)
        val ids = listOf(d.toString(), maxOf(b, cc.toString()), minOf(b, cc.toString()), a.toString())
        val list = c.auditor.get("/api/v1/card-settlements")
        assertEquals(ids, list.read<List<String>>("$.items[*].id"))
        assertEquals(false, list.read<Boolean>("$.page.hasNext"))
        assertEquals(ids.take(2), c.auditor.get("/api/v1/card-settlements", "size" to "2").read<List<String>>("$.items[*].id"))
        assertEquals(
            ids.drop(2),
            c.auditor.get("/api/v1/card-settlements", "size" to "2", "page" to "2").read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            4,
            c.auditor
                .get("/api/v1/card-settlements", "bankAccountId" to c.bi.toString())
                .read<List<String>>("$.items")
                .size,
        )
        assertEquals(
            0,
            c.auditor
                .get("/api/v1/card-settlements", "bankAccountId" to c.bac.toString())
                .read<List<String>>("$.items")
                .size,
        )
        assertEquals(
            ids.drop(1).take(2).toSet(),
            c.auditor
                .get("/api/v1/card-settlements", "from" to "2026-11-04", "to" to "2026-11-06")
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(listOf(b), c.auditor.get("/api/v1/card-settlements", "processor" to "credómatic").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(d.toString()),
            c.auditor.get("/api/v1/card-settlements", "status" to "ANULADA").read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(1_000, 2_000, 3_100, 4_000),
            c.auditor.get("/api/v1/card-settlements", "sort" to "gross").read<List<Int>>("$.items[*].gross"),
        )
        assertEquals(
            listOf(4_000, 3_100, 2_000, 1_000),
            c.auditor.get("/api/v1/card-settlements", "sort" to "-gross").read<List<Int>>("$.items[*].gross"),
        )
        // Each row carries its match: the live ones matched, the voided one's match removed by its void (UC-TRE-018).
        val matches = list.read<List<Any?>>("$.items[*].match")
        assertEquals(listOf(true, false, false, false), matches.map { it == null })
    }

    @Test
    fun `TC-TRE-016-03 invalid parameters, isolation, permission`() {
        val a = Card()
        val b = Card()
        a.sales(10_000, "2026-11-01")
        val s = a.c.imported(11, listOf(L("2026-11-03", 1_000)), opening = 0)
        a.settled(a.c.lineId(s, 1_000), 1_000, 0, date = "2026-11-03")
        a.c.auditor
            .get("/api/v1/card-settlements", "sort" to "net")
            .expectError(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.allowed[0]").value("date"))
            .andExpect(jsonPath("$.params.allowed[1]").value("gross"))
        a.c.auditor
            .get("/api/v1/card-settlements", "status" to "OTRA")
            .expectError(400, "QUERY_PARAM_INVALID")
        a.c.auditor
            .get("/api/v1/card-settlements", "size" to "201")
            .expectError(400, "PAGE_SIZE_INVALID")
        a.c.auditor
            .get("/api/v1/card-settlements", "foo" to "1")
            .expectError(400, "QUERY_PARAM_INVALID")
        a.c.auditor
            .get("/api/v1/card-settlements", "processor" to "x".repeat(81))
            .expectError(400, "QUERY_PARAM_INVALID")
        assertEquals(
            0,
            b.c.auditor
                .get("/api/v1/card-settlements")
                .read<List<Any>>("$.items")
                .size,
        )
        a.c.nobody
            .get("/api/v1/card-settlements")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
    }

    @Test
    fun `TC-TRE-017-02 body, not found, isolation`() {
        val a = Card()
        val b = Card()
        a.sales(10_000, "2026-11-01")
        val s = a.c.imported(11, listOf(L("2026-11-03", 1_000)), opening = 0)
        val id = a.settled(a.c.lineId(s, 1_000), 1_100, 100, date = "2026-11-03")
        a
            .get(id)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.bankAccount.name").value("BI Monetaria"))
            .andExpect(jsonPath("$.date").value("2026-11-03"))
            .andExpect(jsonPath("$.gross").value(1_100))
            .andExpect(jsonPath("$.fee").value(100))
            .andExpect(jsonPath("$.net").value(1_000))
            .andExpect(jsonPath("$.entry.number").exists())
            .andExpect(jsonPath("$.entry.status").value("POSTED"))
            .andExpect(jsonPath("$.reversal").value(null as Any?))
            .andExpect(jsonPath("$.statementLine.statementId").value(s.toString()))
            .andExpect(jsonPath("$.match.statementId").value(s.toString()))
            .andExpect(jsonPath("$.voidReason").value(null as Any?))
        b.get(id).expectError(404, "RESOURCE_NOT_FOUND")
        a.get(UUID.randomUUID()).expectError(404, "RESOURCE_NOT_FOUND")
        a.c.auditor
            .get("/api/v1/card-settlements/abc")
            .expectError(404, "RESOURCE_NOT_FOUND")
        a.c.nobody
            .get("/api/v1/card-settlements/$id")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
    }
}
