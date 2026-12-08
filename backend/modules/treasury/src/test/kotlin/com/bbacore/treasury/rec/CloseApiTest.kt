package com.bbacore.treasury.rec

import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** UC-TRE-013 (the close), UC-TRE-024 (the reopening), UC-TRE-025 (the discard); BR-TRE-009, BR-TRE-012, BR-TRE-013. */
class CloseApiTest : ReconciliationTestBase() {
    /** A first statement of November: opening 1 000 000 matched with the go-live entry, a deposit of 300 000 matched. */
    private fun Company.reconciled(): UUID {
        val s = imported(11, listOf(L("2026-11-10", 300_000), L("2026-11-30", -4_500, "FEE")), opening = 1_000_000)
        matched(s, listOf(openingLine(s)), listOf(manual(1_000_000, "2026-10-31") to 1))
        matched(s, listOf(lineId(s, 300_000)), listOf(entryOf(movement(300_000, "2026-11-10")) to 1))
        return s
    }

    @Test
    fun `TC-PER-006-03 the bank accounts' line of the period checks`() {
        val c = Company()
        val reader = signedIn(c.tenant, "period.read", "bank.read")

        fun line(month: Int): Pair<Boolean, Long> =
            JsonPath
                .read<List<Map<String, Any?>>>(
                    reader.get("/api/v1/periods/${c.periods.getValue(month)}/checks").andExpect(status().isOk).body(),
                    "$.items[?(@.code == 'TRE_RECONCILIATIONS_OPEN')]",
                ).single()
                .let { (it["passed"] as Boolean) to (it["count"] as Number).toLong() }
        assertEquals(true to 0L, line(11), "no book item, no statement")

        val s = c.reconciled()
        assertEquals(false to 1L, line(11), "BI: book items and its statement open; BAC: nothing")
        assertEquals(false to 1L, line(10), "BI's opening entry is dated in October, which has no statement")
        c.closed(s, 1_295_500)
        assertEquals(true to 0L, line(11))
        c.imported(11, listOf(L("2026-11-02", 1_000)), opening = 0, bank = c.bac)
        assertEquals(false to 1L, line(11), "BAC's statement of the month counts with no book item")
    }

    @Test
    fun `TC-TRE-009-14 a month the bank shows no movement in`() {
        val c = Company()
        val reader = signedIn(c.tenant, "period.read", "bank.read")

        fun december(): Long =
            JsonPath
                .read<List<Any>>(
                    reader.get("/api/v1/periods/${c.periods.getValue(12)}/checks").andExpect(status().isOk).body(),
                    "$.items[?(@.code == 'TRE_RECONCILIATIONS_OPEN')].count",
                ).single()
                .let { (it as Number).toLong() }
        c.closed(c.reconciled(), 1_295_500)
        // December: a cheque the bank has not cleared, and nothing in the bank. The month blocks until its statement is closed.
        c.movement(-150_000, "2026-12-05")
        assertEquals(1, december())
        // Typed with no lines (A5): created, opening at November's close, no batch.
        val created = c.import(c.importBody(12, emptyList())).andExpect(status().isCreated)
        assertEquals(listOf(null, 0), listOf(created.read<Int?>("$.import.batch"), created.read<Int>("$.import.imported")))
        val s = UUID.fromString(created.read("$.id"))
        assertEquals(0, c.lines(s).size)
        assertEquals(1, auditEvents(c.tenant, "bank_statement.import").count { it.entityId == s })
        // Typed again: appended to, nothing written.
        c.import(c.importBody(12, emptyList())).andExpect(status().isOk).andExpect(jsonPath("$.import.imported").value(0))
        assertEquals(1L, c.version(s))
        // Closed at the previous balance, the cheque outstanding; the month's check passes.
        c
            .close(s, 1_295_500)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CERRADO"))
            .andExpect(jsonPath("$.linesTotal").value(0))
            .andExpect(jsonPath("$.bookBalance").value(1_150_000))
            .andExpect(jsonPath("$.outstanding.bankDebits").value(4_500)) // November's fee, still not in the books
            .andExpect(jsonPath("$.outstanding.bookCredits").value(150_000))
            .andExpect(jsonPath("$.difference").value(0))
            .andExpect(jsonPath("$.lastBalance").value(1_295_500))
        assertEquals(0, december())
        // At another balance it does not close, its lines missing (UC-TRE-013 E5), and a mistaken empty statement is discarded whole (UC-TRE-025).
        c.reopen(s).andExpect(status().isOk)
        c.close(s, 1_000_000).expectError(422, "TRE_RECONCILIATION_LINES_INCOMPLETE")
        c.discard(s, """"all":true""").andExpect(status().isOk).andExpect(jsonPath("$.status").value("DESCARTADO"))
        assertEquals(1, december())
    }

    @Test
    fun `TC-TRE-013-02 close with items outstanding`() {
        val c = Company()
        val s = c.reconciled()
        c.movement(200_000, "2026-11-25") // in the books, not in the bank
        c.movement(-150_000, "2026-11-26") // a cheque not cleared
        val version = c.version(s)
        c
            .close(s, 1_295_500)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"${version + 1}\""))
            .andExpect(jsonPath("$.status").value("CERRADO"))
            .andExpect(jsonPath("$.closingBalance").value(1_295_500))
            .andExpect(jsonPath("$.bookBalance").value(1_350_000))
            .andExpect(jsonPath("$.outstanding.bookDebits").value(200_000))
            .andExpect(jsonPath("$.outstanding.bookCredits").value(150_000))
            .andExpect(jsonPath("$.outstanding.bankCredits").value(0))
            .andExpect(jsonPath("$.outstanding.bankDebits").value(4_500))
            .andExpect(jsonPath("$.difference").value(0))
            .andExpect(jsonPath("$.lastBalance").value(1_295_500))
            .andExpect(jsonPath("$.closedBy").isNotEmpty)
        // The three outstanding items (the deposit, the cheque, the fee) frozen with close number 1.
        assertEquals(
            listOf("BANK" to -4_500L, "BOOK" to -150_000L, "BOOK" to 200_000L),
            c
                .rows(
                    "SELECT kind, amount FROM bank_statement_outstanding WHERE statement_id = ? AND close_no = 1 ORDER BY kind, amount",
                    s,
                ).map { it["kind"] to (it["amount"] as Number).toLong() },
        )
        val event = auditEvents(c.tenant, "bank_statement.close").single()
        assertEquals("WARNING", event.severity)
        assertTrue(event.after!!.contains("\"bookBalance\": 1350000") && event.after!!.contains("\"bankDebits\": 4500"), event.after)
        // A2: a later posting in the month moves nothing frozen.
        c.movement(1, "2026-11-27")
        c.get(s).andExpect(jsonPath("$.bookBalance").value(1_350_000))
    }

    @Test
    fun `TC-TRE-013-03 the checks`() {
        val c = Company()
        val october = c.imported(10, listOf(L("2026-10-10", 500)), opening = 0)
        c.closed(october, 500)
        c.close(october, 500).expectError(409, "TRE_STATEMENT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("CERRADO"))
        val november = c.imported(11, listOf(L("2026-11-10", 700)))
        c.reopen(october).andExpect(status().isOk)
        c.close(november, 1_200).expectError(409, "TRE_STATEMENT_PREVIOUS_OPEN").andExpect(jsonPath("$.params.month").value(10))
        c.closed(october, 500)
        c
            .close(november, 1_300)
            .expectError(422, "TRE_RECONCILIATION_LINES_INCOMPLETE")
            .andExpect(jsonPath("$.params.openingBalance").value(500))
            .andExpect(jsonPath("$.params.linesTotal").value(700))
            .andExpect(jsonPath("$.params.closingBalance").value(1_300))
        assertEquals("ABIERTO", c.status(november))
        // Both openings outstanding: the opening line under bank credits, the book's opening under book debits.
        val first = Company()
        val s = first.imported(11, listOf(L("2026-11-10", 100)), opening = 1_000)
        first.manual(1_000, "2026-10-31")
        first.matched(s, listOf(first.lineId(s, 100)), listOf(first.entryOf(first.movement(100, "2026-11-10")) to 1))
        first
            .close(s, 1_100)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.outstanding.bankCredits").value(1_000))
            .andExpect(jsonPath("$.outstanding.bookDebits").value(1_000))
        // The opening line discarded by SQL: the equation no longer holds.
        val broken = Company()
        val b = broken.imported(11, listOf(L("2026-11-10", 100)), opening = 1_000)
        broken.manual(1_000, "2026-10-31")
        broken.matched(b, listOf(broken.lineId(b, 100)), listOf(broken.entryOf(broken.movement(100, "2026-11-10")) to 1))
        broken.owner(
            "UPDATE bank_statement_line SET status = 'DESCARTADA', discard_reason = 'x', discarded_at = now(), " +
                "discarded_by = '${UUID.randomUUID()}' WHERE id = '${broken.openingLine(b)}'",
        )
        val refused = broken.close(b, 1_100).expectError(422, "TRE_RECONCILIATION_UNBALANCED")
        assertEquals(1_000, abs(refused.read<Int>("$.params.difference")))
        assertEquals("ABIERTO", broken.status(b))
    }

    @Test
    fun `TC-TRE-013-05 versions`() {
        val c = Company()
        val s = c.reconciled()
        val version = c.version(s)
        c
            .close(
                s,
                1_295_500,
                version = version - 1,
            ).expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(version))
        c.close(s, 1_295_500, version = null).expectError(428, "VERSION_REQUIRED")
        assertEquals(
            listOf("closingBalance" to "REQUIRED"),
            c.treasurer
                .post("/api/v1/bank-statements/$s/close", "{}", mapOf("If-Match" to "\"$version\""))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals("ABIERTO", c.status(s))
    }

    @Test
    fun `TC-TRE-013-12 the close reads the books at one moment`() {
        // Security review LOW-1: a posting on the bank's ledger account that commits while the close reads its figures is in the
        // book balance and in the outstanding items, or in neither. The interleave is forced: a second session holds journal_entry
        // (ACCESS EXCLUSIVE) with the posting written and not committed, the close starts and waits for that table (nothing it reads
        // before its figures touches journal_entry: the statement has no match), and the session commits once the close waits.
        // Read in two statements, the balance would be read before the wait without the posting, the outstanding items after it
        // with it, and the close would answer TRE_RECONCILIATION_UNBALANCED.
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1_000)), opening = 300)
        c.movement(1_000, "2026-11-10")
        val waiting = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val posted =
            pool.submit {
                TestTenants.asOwner(c.tenant) { cn ->
                    cn.createStatement().use { st ->
                        val entry = UUID.randomUUID()
                        val user = UUID.randomUUID()
                        st.execute("LOCK TABLE journal_entry IN ACCESS EXCLUSIVE MODE")
                        st.execute("INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', 'DI', 2026, 1)")
                        st.execute(
                            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, " +
                                "currency, total, line_count, created_at, created_by, updated_at, updated_by) VALUES ('$entry', " +
                                "'${c.tenant}', 'DI-2026-000001', 'DI', 'MANUAL', '2026-11-12', '${c.periods.getValue(11)}', 'Depósito', " +
                                "'POSTED', 'GTQ', 500, 2, now(), '$user', now(), '$user')",
                        )
                        st.execute(
                            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) VALUES " +
                                "('${c.tenant}', '$entry', 1, '${c.account("111020101")}', 500, 0), " +
                                "('${c.tenant}', '$entry', 2, '${c.account("311010101")}', 0, 500)",
                        )
                        waiting.countDown()
                        // Commit once the close waits for journal_entry (pg_locks shows every session's waits).
                        var polls = 0
                        while (polls++ < POLLS) {
                            val blocked =
                                st
                                    .executeQuery(
                                        "SELECT count(*) FROM pg_locks WHERE relation = 'journal_entry'::regclass AND NOT granted",
                                    ).use { rows ->
                                        rows.next()
                                        rows.getLong(1)
                                    }
                            if (blocked > 0) break
                            Thread.sleep(POLL_MS)
                        }
                        check(polls < POLLS) { "the close never waited for journal_entry" }
                    }
                }
            }
        waiting.await(30, TimeUnit.SECONDS)
        val close = pool.submit<Pair<Int, String>> { c.close(s, 1_300).let { it.andReturn().response.status to it.body() } }
        posted.get(60, TimeUnit.SECONDS)
        val answer = close.get(60, TimeUnit.SECONDS)
        pool.shutdown()
        assertEquals(200, answer.first, answer.second)
        val frozen = c.rows("SELECT book_balance, outstanding_book_debits FROM bank_statement WHERE id = ?", s).single()
        assertEquals(1_500L, (frozen["book_balance"] as Number).toLong(), "the posting in the balance")
        assertEquals(1_500L, (frozen["outstanding_book_debits"] as Number).toLong(), "and among the outstanding items")
    }

    @Test
    fun `TC-TRE-013-13 the frozen book balance is the ledger's, a voided entry included`() {
        // bookFigures sums the book items (a voided entry and its reversal left out); the ledger's balance sums every line: equal,
        // since the reversal is dated as its entry (db-reviewer 2026-11-27, N5).
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1_000)), opening = 0)
        c.movement(1_000, "2026-11-10")
        val voided = c.movement(7_000, "2026-11-12")
        c.manager
            .post("/api/v1/bank-movements/$voided/void", """{"reason":"Error"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        c.closed(s, 1_000)
        val ledger =
            (
                c
                    .rows(
                        "SELECT coalesce(sum(debit - credit), 0) AS b FROM journal_entry_line WHERE account_id = ? AND entry_date <= '2026-11-30'",
                        c.account("111020101"),
                    ).single()["b"] as Number
            ).toLong()
        assertEquals(1_000L, ledger)
        assertEquals(
            ledger,
            (c.rows("SELECT book_balance FROM bank_statement WHERE id = ?", s).single()["book_balance"] as Number).toLong(),
        )
    }

    @Test
    fun `TC-TRE-013-06 a void and the close at once`() {
        repeat(RACES) {
            val c = Company()
            val s = c.imported(11, listOf(L("2026-11-10", 300_000)), opening = 0)
            val movement = c.movement(300_000, "2026-11-10")
            c.matched(s, listOf(c.lineId(s, 300_000)), listOf(c.entryOf(movement) to 1))
            val version = c.version(s)
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)
            val close =
                pool.submit<Pair<Int, String>> {
                    start.await()
                    c.close(s, 300_000, version).let { it.andReturn().response.status to it.body() }
                }
            val void =
                pool.submit<Pair<Int, String>> {
                    start.await()
                    c.manager
                        .post("/api/v1/bank-movements/$movement/void", """{"reason":"Error"}""", mapOf("If-Match" to "\"1\""))
                        .let { it.andReturn().response.status to it.body() }
                }
            start.countDown()
            val closed = close.get(60, TimeUnit.SECONDS)
            val voided = void.get(60, TimeUnit.SECONDS)
            pool.shutdown()
            if (closed.first == 200) {
                assertEquals(409, voided.first, voided.second)
                assertTrue(voided.second.contains("TRE_ENTRY_RECONCILED"), voided.second)
                assertEquals("REGISTRADO", c.rows("SELECT status FROM bank_movement WHERE id = ?", movement).single()["status"])
            } else {
                assertEquals(200, voided.first, voided.second)
                assertEquals(409, closed.first, closed.second)
                assertTrue(closed.second.contains("TRE_RECONCILIATION_MATCH_VOIDED"), closed.second)
                assertEquals("ABIERTO", c.status(s))
            }
            // Never a closed statement with a voided match.
            assertEquals(
                0,
                c
                    .rows(
                        "SELECT 1 FROM bank_match m JOIN bank_match_item i ON i.match_id = m.id JOIN journal_entry e ON e.id " +
                            "= i.entry_id " +
                            "JOIN bank_statement s ON s.id = m.statement_id WHERE m.status = 'ACTIVA' AND s.status = 'CERRADO' AND e.status = 'VOIDED'",
                    ).size,
            )
        }
    }

    @Test
    fun `TC-TRE-013-07 the database keeps the close`() {
        val c = Company()
        val october = c.imported(10, listOf(L("2026-10-10", 500)), opening = 0)
        val november = c.imported(11, listOf(L("2026-11-10", 700)))

        fun refused(sql: String): String = assertThrows(SQLException::class.java, { c.owner(sql) }, sql).message.orEmpty()
        val user = UUID.randomUUID()

        fun close(
            id: UUID,
            closing: Long,
            by: UUID = user,
        ) = "UPDATE bank_statement SET status = 'CERRADO', closing_balance = $closing, book_balance = $closing, " +
            "outstanding_book_debits = 0, outstanding_book_credits = 0, outstanding_bank_credits = 0, outstanding_bank_debits = 0, " +
            "close_count = close_count + 1, closed_at = now(), closed_by = '$by', updated_at = now(), updated_by = '$user', " +
            "version = version + 1 WHERE id = '$id'"
        // Figures that disagree with the lines (the opening plus the lines is 500), and with the pending lines.
        assertTrue(refused(close(october, 900)).contains("BR-TRE-012"))
        assertTrue(refused(close(october, 500)).contains("BR-TRE-012"), "the pending line is outstanding, not frozen")
        // Every frozen figure consistent (the pending line of 500 frozen with the close), only the lines' equation broken: 0 + 500 <> 900.
        assertTrue(
            refused(
                "UPDATE bank_statement SET status = 'CERRADO', closing_balance = 900, book_balance = 400, outstanding_book_debits = 0, " +
                    "outstanding_book_credits = 0, outstanding_bank_credits = 500, outstanding_bank_debits = 0, close_count = 1, " +
                    "closed_at = now(), closed_by = '$user', updated_at = now(), updated_by = '$user', version = version + 1 " +
                    "WHERE id = '$october'; INSERT INTO bank_statement_outstanding (id, tenant_id, statement_id, close_no, kind, " +
                    "statement_line_id, amount) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$october', 1, 'BANK', " +
                    "'${c.lineId(october, 500)}', 500)",
            ).contains("the opening plus the lines"),
        )
        // With the previous open; closed_by another than the updater.
        assertTrue(refused(close(november, 1_200)).contains("BR-TRE-012"))
        assertTrue(refused(close(october, 500, by = UUID.randomUUID())).contains("BR-TRE-012"))
        // A frozen figure of a closed statement never changes; nor are frozen items added later (B2 of the review).
        c.closed(october, 500)
        assertTrue(
            refused("UPDATE bank_statement SET book_balance = 1, version = version + 1 WHERE id = '$october'").contains("BR-TRE-012"),
        )
        assertTrue(
            refused(
                "INSERT INTO bank_statement_outstanding (id, tenant_id, statement_id, close_no, kind, statement_line_id, amount) VALUES " +
                    "('${UUID.randomUUID()}', '${c.tenant}', '$october', 1, 'BANK', '${c.lineId(october, 500)}', 500)",
            ).contains("BR-TRE-012"),
        )
        assertTrue(refused("DELETE FROM bank_statement WHERE id = '$october'").isNotEmpty())
        // Each branch of the close's commit-time check alone, on statements of another bank account.
        val first = c.imported(10, listOf(L("2026-10-10", 500)), opening = 0, bank = c.bac)

        fun bacClose(
            book: Long,
            bankCredits: Long,
        ) = "UPDATE bank_statement SET status = 'CERRADO', closing_balance = 500, book_balance = $book, outstanding_book_debits = 0, " +
            "outstanding_book_credits = 0, outstanding_bank_credits = $bankCredits, outstanding_bank_debits = 0, close_count = 1, " +
            "closed_at = now(), closed_by = '$user', updated_at = now(), updated_by = '$user', version = version + 1 WHERE id = '$first'"
        // The pending line frozen in the totals but not as an item: the frozen items do not add up.
        assertTrue(refused(bacClose(0, 500)).contains("frozen outstanding items add up"))
        // A match of the statement naming an entry voided since (the statement still open when it was voided).
        val deposit = c.movement(500, "2026-10-10", bank = c.bac)
        c.matched(first, listOf(c.lineId(first, 500)), listOf(c.entryOf(deposit) to 1))
        c.manager
            .post(
                "/api/v1/bank-movements/$deposit/void",
                """{"reason":"Error"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
        assertTrue(refused(bacClose(500, 0)).contains("names posted entries only"))
    }

    @Test
    fun `TC-TRE-013-08 tenant isolation and no permission`() {
        val a = Company()
        val s = a.reconciled()
        Company().close(s, 1_295_500, version = a.version(s)).expectError(404, "RESOURCE_NOT_FOUND")
        a
            .close(
                s,
                1_295_500,
                by = a.auditor,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        a.close(UUID.randomUUID(), 1, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("ABIERTO", a.status(s))
    }

    @Test
    fun `TC-TRE-013-11 the database refuses a reconciled void`() {
        val c = Company()
        val closed = c.imported(11, listOf(L("2026-11-10", 900)), opening = 0)
        val reconciled = c.manual(900, "2026-11-10")
        c.matched(closed, listOf(c.lineId(closed, 900)), listOf(reconciled to 1))
        c.closed(closed, 900)
        val open = c.imported(11, listOf(L("2026-11-10", 800)), opening = 0, bank = c.bac)
        val pending = c.manual(800, "2026-11-10", bankLedger = "111020102")
        c.matched(open, listOf(c.lineId(open, 800)), listOf(pending to 1))

        fun voidSql(entry: UUID): Array<String> {
            val reversal = UUID.randomUUID()
            val user = UUID.randomUUID()
            return arrayOf(
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', 'RV', $YEAR, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, " +
                    "total, line_count, " +
                    "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                    "'RV-$YEAR-000001', " +
                    "'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, id, now(), " +
                    "'$user', now(), '$user' " +
                    "FROM journal_entry WHERE id = '$entry'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, '$reversal', " +
                    "line_no, account_id, credit, debit FROM journal_entry_line WHERE entry_id = '$entry'",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', updated_by = '$user', " +
                    "version = version + 1 WHERE id = '$entry'",
            )
        }
        val refused = TestTenants.ownerAttempt(c.tenant, *voidSql(reconciled))
        assertTrue(refused.orEmpty().contains("BR-TRE-013"), refused)
        assertNull(TestTenants.ownerAttempt(c.tenant, *voidSql(pending)), "an open reconciliation's match does not stop the void")
    }

    // ---- UC-TRE-024 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-024-02 reopen and its effects`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 300_000), L("2026-11-11", 7)), opening = 0)
        val movement = c.movement(300_000, "2026-11-10")
        val match = c.matched(s, listOf(c.lineId(s, 300_000)), listOf(c.entryOf(movement) to 1))
        c.closed(s, 300_007)
        c.manager
            .post(
                "/api/v1/bank-movements/$movement/void",
                """{"reason":"Error"}""",
                mapOf("If-Match" to "\"1\""),
            ).expectError(409, "TRE_ENTRY_RECONCILED")
        c
            .reopen(s, by = c.manager)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ABIERTO"))
            .andExpect(jsonPath("$.closingBalance").value(null as Any?))
            .andExpect(jsonPath("$.reopenings[0].reason").value("Corregir una conciliación"))
            .andExpect(jsonPath("$.reopenings[0].by").isNotEmpty)
        val event = auditEvents(c.tenant, "bank_statement.reopen").single()
        assertEquals("WARNING", event.severity)
        assertTrue(event.before!!.contains("\"closingBalance\": 300007"), event.before)
        c.manager
            .post(
                "/api/v1/bank-movements/$movement/void",
                """{"reason":"Error"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
        c.close(s, 300_007).expectError(409, "TRE_RECONCILIATION_MATCH_VOIDED")
        c.removeMatch(s, match).andExpect(status().isOk)
        c.closed(s, 300_007)
        assertEquals(
            listOf(1 to 1L, 2 to 2L),
            c
                .rows(
                    "SELECT close_no, count(*) AS n FROM bank_statement_outstanding WHERE statement_id = ? GROUP BY close_no ORDER BY close_no",
                    s,
                ).map { it["close_no"] as Int to (it["n"] as Number).toLong() },
        )
    }

    @Test
    fun `TC-TRE-024-03 the closer, the order, the state`() {
        val c = Company()
        val november = c.imported(11, listOf(L("2026-11-10", 5)), opening = 0)
        c.close(november, 5, by = c.other).andExpect(status().isOk)
        c.reopen(november, by = c.other).expectError(422, "TRE_REOPEN_BY_CLOSER")
        // In another company: November and December closed, then December reopened and matched.
        clock.setTo(java.time.Instant.parse("2026-12-20T18:00:00Z"))
        val d = Company()
        val nov = d.imported(11, listOf(L("2026-11-10", 5)), opening = 0)
        d.closed(nov, 5)
        val dec = d.imported(12, listOf(L("2026-12-10", 6)))
        d.closed(dec, 11)
        d.reopen(nov).expectError(409, "TRE_RECONCILIATION_NOT_LAST").andExpect(jsonPath("$.params.statementId").value(dec.toString()))
        d.reopen(dec).andExpect(status().isOk)
        d.matched(dec, listOf(d.lineId(dec, 6)), listOf(d.entryOf(d.movement(6, "2026-12-10")) to 1))
        d.reopen(nov).expectError(409, "TRE_RECONCILIATION_NOT_LAST").andExpect(jsonPath("$.params.month").value(12))
        d.reopen(dec).expectError(409, "TRE_STATEMENT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("ABIERTO"))
        // As the owner role, the guard refuses a reopening by its closer.
        val closer = c.rows("SELECT closed_by FROM bank_statement WHERE id = ?", november).single()["closed_by"]
        val refused =
            TestTenants.ownerAttempt(
                c.tenant,
                "INSERT INTO bank_statement_reopening (id, tenant_id, statement_id, close_no, reopened_at, reopened_by, reason) VALUES " +
                    "('${UUID.randomUUID()}', '${c.tenant}', '$november', 1, now(), '$closer', 'x')",
            )
        assertTrue(refused.orEmpty().contains("BR-TRE-012"), refused)
    }

    @Test
    fun `TC-TRE-024-04 body, versions, isolation, permission`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 5)), opening = 0)
        c.closed(s, 5)
        val version = c.version(s)
        assertEquals(listOf("reason" to "REQUIRED"), c.reopen(s, reason = "").expectError(400, "VALIDATION_FAILED").fieldErrors())
        c.reopen(s, version = version - 1).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(version))
        c.reopen(s, version = null).expectError(428, "VERSION_REQUIRED")
        Company().reopen(s, version = version).expectError(404, "RESOURCE_NOT_FOUND")
        c.reopen(s, by = c.treasurer).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("bank.approve"))
        assertEquals("CERRADO", c.status(s))
        assertEquals(version, c.version(s))
    }

    // ---- UC-TRE-025 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-025-02 lines, a batch, the whole statement`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1), L("2026-11-11", 2), L("2026-11-12", 3)), opening = 100)
        c.import(c.importBody(11, listOf(L("2026-11-13", 4), L("2026-11-14", 5)))).andExpect(status().isOk)
        val deposit = c.entryOf(c.movement(5, "2026-11-14"))
        val match = c.matched(s, listOf(c.lineId(s, 5)), listOf(deposit to 1))
        c
            .discard(s, """"lineIds":["${c.lineId(s, 1)}","${c.lineId(s, 2)}"]""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.discardedCount").value(2))
            .andExpect(jsonPath("$.linesTotal").value(12))
        val discarded = c.rows("SELECT discard_reason, discarded_by, discarded_at FROM bank_statement_line WHERE status = 'DESCARTADA'")
        assertTrue(
            discarded.all { it["discard_reason"] == "Importado por error" && it["discarded_by"] != null && it["discarded_at"] != null },
        )
        c.discard(s, """"batch":2""").andExpect(status().isOk).andExpect(jsonPath("$.linesTotal").value(8))
        assertEquals(
            "CONCILIADA",
            c.rows("SELECT status FROM bank_statement_line WHERE amount = 5").single()["status"],
            "the batch's matched line stays",
        )
        c.removeMatch(s, match).andExpect(status().isOk)
        c.discard(s, """"all":true""").andExpect(status().isOk).andExpect(jsonPath("$.status").value("DESCARTADO"))
        assertEquals(0, c.rows("SELECT 1 FROM bank_statement_line WHERE status <> 'DESCARTADA'").size, "the opening line goes with it")
        assertEquals(3, auditEvents(c.tenant, "bank_statement.discard").size)
        // The month is free again, and the discarded lines are no longer duplicates.
        c.import(c.importBody(11, listOf(L("2026-11-10", 1)), opening = 100)).andExpect(status().isCreated)
        assertEquals(true, c.auditor.get("/api/v1/bank-accounts/${c.bi}").read<Boolean>("$.hasMovements"))
    }

    @Test
    fun `TC-TRE-025-03 refusals`() {
        val c = Company()
        val s = c.imported(10, listOf(L("2026-10-10", 1), L("2026-10-11", 2)), opening = 100)
        c.matched(s, listOf(c.lineId(s, 1)), listOf(c.entryOf(c.movement(1, "2026-10-10")) to 1))
        c.discard(s, """"lineIds":["${c.lineId(s, 2)}"]""").andExpect(status().isOk)
        val discarded = c.lines(s).first { it["status"] == "DESCARTADA" }["id"]
        // The database: a statement with live lines is not discarded.
        val user = UUID.randomUUID()
        assertTrue(
            TestTenants
                .ownerAttempt(
                    c.tenant,
                    "UPDATE bank_statement SET status = 'DESCARTADO', discarded_at = now(), discarded_by = '$user', updated_at = now(), " +
                        "updated_by = '$user', version = version + 1 WHERE id = '$s'",
                ).orEmpty()
                .contains("no live line"),
        )
        // The same with no match and no later statement: the live line alone refuses it.
        val lone = c.imported(10, listOf(L("2026-10-10", 3)), opening = 0, bank = c.bac)
        assertTrue(
            TestTenants
                .ownerAttempt(
                    c.tenant,
                    "UPDATE bank_statement SET status = 'DESCARTADO', discarded_at = now(), discarded_by = '$user', updated_at = now(), " +
                        "updated_by = '$user', version = version + 1 WHERE id = '$lone'",
                ).orEmpty()
                .contains("no live line"),
        )

        fun reason(line: Any?) =
            c.discard(s, """"lineIds":["$line"]""").expectError(409, "TRE_LINE_STATUS_INVALID").read<String>("$.params.reason")
        assertEquals("MATCHED", reason(c.lineId(s, 1)))
        assertEquals("DISCARDED", reason(discarded))
        assertEquals("OPENING", reason(c.openingLine(s)))
        // A first statement with a later one: `all` discards the movement lines and keeps the opening line and the statement.
        val other = Company()
        val first = other.imported(10, listOf(L("2026-10-10", 1)), opening = 100)
        other.imported(11, listOf(L("2026-11-10", 1)))
        other.discard(first, """"all":true""").andExpect(status().isOk).andExpect(jsonPath("$.status").value("ABIERTO"))
        assertEquals("PENDIENTE", other.rows("SELECT status FROM bank_statement_line WHERE kind = 'SALDO_INICIAL'").single()["status"])
        c.closed(s, 101)
        c.discard(s, """"all":true""").expectError(409, "TRE_STATEMENT_STATUS_INVALID")
    }

    @Test
    fun `TC-TRE-025-04 body, versions, isolation, permission`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1)), opening = 0)
        val line = c.lineId(s, 1)
        assertEquals(
            listOf("all" to "NOT_ALLOWED_VALUE"),
            c.discard(s, """"lineIds":["$line"],"all":true""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(listOf("lineIds" to "REQUIRED"), c.discard(s, """"batch":null""").expectError(400, "VALIDATION_FAILED").fieldErrors())
        assertEquals(
            listOf("batch" to "REFERENCE_NOT_FOUND"),
            c.discard(s, """"batch":9""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            listOf("lineIds[1]" to "NOT_UNIQUE"),
            c.discard(s, """"lineIds":["$line","$line"]""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        c.discard(s, """"all":true""", version = c.version(s) - 1).expectError(412, "VERSION_CONFLICT")
        c.discard(s, """"all":true""", version = null).expectError(428, "VERSION_REQUIRED")
        Company().discard(s, """"all":true""", version = c.version(s)).expectError(404, "RESOURCE_NOT_FOUND")
        c
            .discard(
                s,
                """"all":true""",
                by = c.auditor,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        assertEquals("PENDIENTE", c.rows("SELECT status FROM bank_statement_line WHERE id = ?", line).single()["status"])
    }

    private companion object {
        const val RACES = 5
        const val POLLS = 500
        const val POLL_MS = 10L
    }
}
