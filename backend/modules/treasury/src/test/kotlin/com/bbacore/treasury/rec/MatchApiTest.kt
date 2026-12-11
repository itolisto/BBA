package com.bbacore.treasury.rec

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

/** UC-TRE-011 (a match), UC-TRE-023 (its removal), UC-TRE-012 (a movement recorded from a line); BR-TRE-011, BR-TRE-015. */
class MatchApiTest : ReconciliationTestBase() {
    // ---- UC-TRE-011 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-011-03 one to many and many to one`() {
        val c = Company()
        val s =
            c.imported(
                11,
                listOf(L("2026-11-10", 300_000), L("2026-11-11", -50_000), L("2026-11-12", -30_000), L("2026-11-13", 7)),
                opening = 0,
            )
        val r1 = c.entryOf(c.movement(100_000, "2026-11-09"))
        val r2 = c.entryOf(c.movement(200_000, "2026-11-09"))
        val pay = c.entryOf(c.movement(-80_000, "2026-11-08"))
        c
            .match(s, listOf(c.lineId(s, 300_000)), listOf(r1 to 1, r2 to 1))
            .andExpect(status().isCreated)
            .andExpect(header().exists("Location"))
            .andExpect(jsonPath("$.total").value(300_000))
            .andExpect(jsonPath("$.status").value("ACTIVA"))
            .andExpect(jsonPath("$.items.length()").value(2))
        c
            .match(s, listOf(c.lineId(s, -50_000), c.lineId(s, -30_000)), listOf(pay to 1))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.total").value(-80_000))
            .andExpect(jsonPath("$.lines.length()").value(2))
        val a = c.entryOf(c.movement(3, "2026-11-01"))
        val b = c.entryOf(c.movement(4, "2026-11-01"))
        val other = c.imported(11, listOf(L("2026-11-14", 3), L("2026-11-15", 4)))
        c
            .match(other, listOf(c.lineId(other, 3), c.lineId(other, 4)), listOf(a to 1, b to 1))
            .expectError(422, "TRE_MATCH_SHAPE_INVALID")
            .andExpect(jsonPath("$.params.lines").value(2))
            .andExpect(jsonPath("$.params.items").value(2))
        assertEquals(2, auditEvents(c.tenant, "bank_match.create").size)
        val event = auditEvents(c.tenant, "bank_match.create").first()
        assertTrue(event.after!!.contains("\"total\": 300000") && event.after!!.contains("IN-2026-"), event.after)
    }

    @Test
    fun `TC-TRE-011-04 lines and items that cannot be matched`() {
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        val nov =
            c.imported(
                11,
                listOf(L("2026-11-10", 1_000), L("2026-11-11", 2_000), L("2026-11-12", 3_000), L("2026-11-13", -4_000)),
                opening = 0,
            )
        val bacNov = c.imported(11, listOf(L("2026-11-10", 1_000)), opening = 0, bank = c.bac)
        val deposit = c.entryOf(c.movement(1_000, "2026-11-09"))
        c.matched(nov, listOf(c.lineId(nov, 1_000)), listOf(deposit to 1))
        val matchedLine = c.lineId(nov, 1_000)
        c.discard(nov, """"lineIds":["${c.lineId(nov, 2_000)}"]""").andExpect(status().isOk)
        val discarded = c.lines(nov).first { it["status"] == "DESCARTADA" }["id"] as UUID
        val fresh = c.entryOf(c.movement(3_000, "2026-11-09"))
        val pending = c.lineId(nov, 3_000)

        fun lineReason(line: UUID) =
            c.match(nov, listOf(line), listOf(fresh to 1)).expectError(409, "TRE_LINE_STATUS_INVALID").read<String>("$.params.reason")
        assertEquals("MATCHED", lineReason(matchedLine))
        assertEquals("DISCARDED", lineReason(discarded))
        assertEquals("OTHER_ACCOUNT", lineReason(c.lineId(bacNov, 1_000)))
        // December's line from November's statement (November is the account's first, so it takes matches).
        val dec = c.imported(12, listOf(L("2026-12-02", 3_000)))
        assertEquals("LATER_STATEMENT", lineReason(c.lineId(dec, 3_000)))

        fun itemReason(item: Pair<UUID, Int>) =
            c.match(nov, listOf(pending), listOf(item)).expectError(422, "TRE_MATCH_ITEM_INVALID").read<String>("$.params.reason")
        val voidedMovement = c.movement(-4_000, "2026-11-08")
        val voided = c.entryOf(voidedMovement)
        c.manager
            .post(
                "/api/v1/bank-movements/$voidedMovement/void",
                """{"reason":"Error"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
        val reversal = c.rows("SELECT id FROM journal_entry WHERE reversal_of = ?", voided).single()["id"] as UUID
        assertEquals("VOIDED", itemReason(voided to 1))
        assertEquals("REVERSAL", itemReason(reversal to 1))
        assertEquals("NOT_BANK_ACCOUNT", itemReason(fresh to 2))
        assertEquals("AFTER_MONTH", itemReason(c.entryOf(c.movement(3_000, "2026-12-01")) to 1))
        assertEquals("MATCHED", itemReason(deposit to 1))
        assertEquals(1, c.rows("SELECT 1 FROM bank_match").size, "nothing written by the refusals")
    }

    @Test
    fun `TC-TRE-011-04 two matches of one line at once`() {
        repeat(RACES) {
            val c = Company()
            val s = c.imported(11, listOf(L("2026-11-10", 1_000)), opening = 0)
            val line = c.lineId(s, 1_000)
            val one = c.entryOf(c.movement(1_000, "2026-11-09"))
            val two = c.entryOf(c.movement(1_000, "2026-11-09"))
            val start = java.util.concurrent.CountDownLatch(1)
            val pool =
                java.util.concurrent.Executors
                    .newFixedThreadPool(2)
            val tasks =
                listOf(one, two).map { entry ->
                    pool.submit<Pair<Int, String>> {
                        start.await()
                        c.match(s, listOf(line), listOf(entry to 1)).let { it.andReturn().response.status to it.body() }
                    }
                }
            start.countDown()
            val answers = tasks.map { it.get(60, java.util.concurrent.TimeUnit.SECONDS) }
            pool.shutdown()
            assertEquals(listOf(201, 409), answers.map { it.first }.sorted(), answers.toString())
            assertTrue(answers.single { it.first == 409 }.second.contains("\"reason\":\"MATCHED\""), answers.toString())
            assertEquals(1, c.rows("SELECT 1 FROM bank_match WHERE status = 'ACTIVA'").size)
        }
    }

    @Test
    fun `TC-TRE-011-05 totals, body, statement state`() {
        val c = Company()
        val october = c.imported(10, listOf(L("2026-10-10", 500)), opening = 0)
        val november = c.imported(11, listOf(L("2026-11-10", 1_000)))
        val deposit = c.entryOf(c.movement(999, "2026-11-09"))
        val line = c.lineId(november, 1_000)
        c
            .match(november, listOf(line), listOf(deposit to 1))
            .expectError(409, "TRE_STATEMENT_PREVIOUS_OPEN")
            .andExpect(jsonPath("$.params.statementId").value(october.toString()))
            .andExpect(jsonPath("$.params.month").value(10))
        c.closed(october, 500)
        val version = c.version(november)
        c
            .match(november, listOf(line), listOf(deposit to 1))
            .expectError(422, "TRE_MATCH_UNBALANCED")
            .andExpect(jsonPath("$.params.linesTotal").value(1_000))
            .andExpect(jsonPath("$.params.itemsTotal").value(999))

        fun errors(body: String) =
            c.treasurer
                .post("/api/v1/bank-statements/$november/matches", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors()
                .toSet()
        assertEquals(setOf("lineIds" to "REQUIRED", "items" to "REQUIRED"), errors("{}"))
        assertEquals(
            setOf("lineIds[0]" to "INVALID_FORMAT", "items[0].lineNo" to "INVALID_FORMAT", "items[1].entryId" to "REQUIRED"),
            errors("""{"lineIds":["abc"],"items":[{"entryId":"$deposit","lineNo":0},{"lineNo":1}]}"""),
        )
        assertEquals(
            setOf("lineIds[1]" to "NOT_UNIQUE"),
            errors("""{"lineIds":["$line","$line"],"items":[{"entryId":"$deposit","lineNo":1}]}"""),
        )
        assertEquals(
            setOf("items[1]" to "NOT_UNIQUE"),
            errors("""{"lineIds":["$line"],"items":[{"entryId":"$deposit","lineNo":1},{"entryId":"$deposit","lineNo":1}]}"""),
        )
        assertEquals(
            setOf("lineIds" to "OUT_OF_RANGE"),
            errors(
                """{"lineIds":[${List(
                    201,
                ) { "\"${UUID.randomUUID()}\"" }.joinToString(",")}],"items":[{"entryId":"$deposit","lineNo":1}]}""",
            ),
        )
        assertEquals(
            setOf("foo" to "UNKNOWN_FIELD"),
            errors("""{"lineIds":["$line"],"items":[{"entryId":"$deposit","lineNo":1}],"foo":1}"""),
        )
        assertEquals(
            setOf("lineIds[0]" to "REFERENCE_NOT_FOUND", "items[0]" to "REFERENCE_NOT_FOUND"),
            errors(
                c.matchBody(
                    listOf(UUID.randomUUID()),
                    listOf(
                        UUID.randomUUID() to 1,
                    ),
                ),
            ),
        )
        c
            .match(
                november,
                emptyList(),
                listOf(deposit to 1),
            ).expectError(422, "TRE_MATCH_SHAPE_INVALID")
            .andExpect(jsonPath("$.params.lines").value(0))
        assertEquals(version, c.version(november), "the refusals leave the statement's version")
        c.closed(november, 1_500)
        c
            .match(
                november,
                listOf(line),
                listOf(deposit to 1),
            ).expectError(409, "TRE_STATEMENT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("CERRADO"))
    }

    @Test
    fun `TC-TRE-011-06 a carried line`() {
        val c = Company()
        val october = c.imported(10, listOf(L("2026-10-28", -20_000)), opening = 0)
        c.closed(october, -20_000)
        val frozen =
            c
                .rows(
                    "SELECT closing_balance, book_balance, outstanding_bank_debits, version FROM bank_statement WHERE id = ?",
                    october,
                ).single()
        val november = c.imported(11, listOf(L("2026-11-03", 900)))
        val payment = c.entryOf(c.movement(-20_000, "2026-11-02"))
        val carried = c.lineId(october, -20_000)
        val match = c.matched(november, listOf(carried), listOf(payment to 1))
        assertEquals(november, c.rows("SELECT statement_id FROM bank_match WHERE id = ?", match).single()["statement_id"])
        assertEquals(
            frozen,
            c
                .rows(
                    "SELECT closing_balance, book_balance, outstanding_bank_debits, version FROM bank_statement WHERE id = ?",
                    october,
                ).single(),
        )
        val line = c.auditor.get("/api/v1/bank-statements/$october/lines", "status" to "CONCILIADA")
        assertEquals("CONCILIADA", line.read<String>("$.items[0].status"))
        assertEquals(november.toString(), line.read<String>("$.items[0].match.statementId"))
    }

    @Test
    fun `TC-TRE-011-08 idempotent replay`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1_000), L("2026-11-11", 2_000)), opening = 0)
        val d = c.entryOf(c.movement(1_000, "2026-11-09"))
        val key = UUID.randomUUID().toString()
        val first = c.match(s, listOf(c.lineId(s, 1_000)), listOf(d to 1), key = key).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(
            first,
            c.match(s, listOf(c.lineId(s, 1_000)), listOf(d to 1), key = key).andExpect(status().isCreated).read<String>("$.id"),
        )
        c.match(s, listOf(c.lineId(s, 2_000)), listOf(d to 1), key = key).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, c.rows("SELECT 1 FROM bank_match").size)
    }

    @Test
    fun `TC-TRE-011-09 tenant isolation and no permission`() {
        val a = Company()
        val b = Company()
        val sa = a.imported(11, listOf(L("2026-11-10", 1_000)), opening = 0)
        val sb = b.imported(11, listOf(L("2026-11-10", 1_000)), opening = 0)
        val da = a.entryOf(a.movement(1_000, "2026-11-09"))
        b.match(sa, listOf(a.lineId(sa, 1_000)), listOf(da to 1)).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(
            setOf("lineIds[0]" to "REFERENCE_NOT_FOUND", "items[0]" to "REFERENCE_NOT_FOUND"),
            b
                .match(sb, listOf(a.lineId(sa, 1_000)), listOf(da to 1))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors()
                .toSet(),
        )
        a
            .match(
                sa,
                listOf(a.lineId(sa, 1_000)),
                listOf(da to 1),
                by = a.auditor,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        assertEquals(0, a.rows("SELECT 1 FROM bank_match").size)
    }

    @Test
    fun `TC-TRE-011-10 the database keeps the match`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1_000), L("2026-11-11", 2_000)), opening = 0)
        val d = c.entryOf(c.movement(1_000, "2026-11-09"))
        val line = c.lineId(s, 1_000)
        val otherLine = c.lineId(s, 2_000)

        fun refused(vararg sql: String): String =
            assertThrows(SQLException::class.java, { c.owner(sql.joinToString("; ")) }).message.orEmpty()

        fun matchSql(
            match: UUID,
            total: Long,
            item: Pair<UUID, Int>,
            itemAmount: Long,
            itemDate: String,
            lineId: UUID = line,
            statement: UUID = s,
        ) = arrayOf(
            "INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count) VALUES ('$match', '${c.tenant}', '$statement', $total, 1, 1)",
            "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) VALUES " +
                "('${UUID.randomUUID()}', " +
                "'${c.tenant}', '$match', '${item.first}', ${item.second}, $itemAmount, '$itemDate')",
            "UPDATE bank_statement_line SET status = 'CONCILIADA', match_id = '$match' WHERE id = '$lineId'",
        )
        // Sums that differ: the item copied as 999; and a true copy of a 2 000 deposit against the line of 1 000.
        assertTrue(refused(*matchSql(UUID.randomUUID(), 1_000, d to 1, 999, "2026-11-09")).contains("BR-TRE-011"))
        val big = c.entryOf(c.movement(2_000, "2026-11-09"))
        assertTrue(refused(*matchSql(UUID.randomUUID(), 1_000, big to 1, 2_000, "2026-11-09")).contains("add up to its total"))
        // An item on another account (the deposit's line 2), a voided entry's line, a line dated after the month.
        assertTrue(refused(*matchSql(UUID.randomUUID(), 1_000, d to 2, -1_000, "2026-11-09")).contains("BR-TRE-011"))
        val voidedMovement = c.movement(2_000, "2026-11-09")
        val voided = c.entryOf(voidedMovement)
        c.manager
            .post(
                "/api/v1/bank-movements/$voidedMovement/void",
                """{"reason":"Error"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
        assertTrue(refused(*matchSql(UUID.randomUUID(), 2_000, voided to 1, 2_000, "2026-11-09", otherLine)).contains("BR-TRE-011"))
        val december = c.entryOf(c.movement(2_000, "2026-12-01"))
        assertTrue(refused(*matchSql(UUID.randomUUID(), 2_000, december to 1, 2_000, "2026-12-01", otherLine)).contains("BR-TRE-011"))
        // A line of another bank account, with the line's guard switched off in the same transaction (so the commit-time check is
        // what refuses it; the DDL is undone with the refused commit).
        val gt = c.bankAccount("111020104", "G&T Monetaria", "G&T Continental", "000-4")
        val bacStatement = c.imported(11, listOf(L("2026-11-10", 1_000)), opening = 0, bank = gt)
        val foreign =
            refused(
                "ALTER TABLE bank_statement_line DISABLE TRIGGER bank_statement_line_guard_tg",
                *matchSql(UUID.randomUUID(), 1_000, d to 1, 1_000, "2026-11-09", c.lineId(bacStatement, 1_000)),
            )
        assertTrue(foreign.contains("of its bank account and of this or an earlier statement"), foreign)
        assertEquals(1, c.rows("SELECT 1 FROM pg_trigger WHERE tgname = 'bank_statement_line_guard_tg' AND tgenabled = 'O'").size)
        // A line CONCILIADA with no match.
        assertTrue(refused("UPDATE bank_statement_line SET status = 'CONCILIADA' WHERE id = '$line'").contains("BR-TRE-011"))
        // A second live match of an item and of a line.
        val match = c.matched(s, listOf(line), listOf(d to 1))
        assertTrue(refused(*matchSql(UUID.randomUUID(), 2_000, d to 1, 1_000, "2026-11-09", otherLine)).contains("bank_match_item_line_uq"))
        assertTrue(refused("UPDATE bank_statement_line SET match_id = '${UUID.randomUUID()}' WHERE id = '$line'").isNotEmpty())
        // A later transaction cannot add an item or a line to a live match (B1 of the review).
        val another = c.entryOf(c.movement(2_000, "2026-11-09"))
        assertTrue(
            refused(
                "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) VALUES " +
                    "('${UUID.randomUUID()}', " +
                    "'${c.tenant}', '$match', '$another', 1, 2000, '2026-11-09')",
            ).contains("with its match"),
        )
        assertTrue(
            refused(
                "UPDATE bank_statement_line SET status = 'CONCILIADA', match_id = '$match' WHERE id = '$otherLine'",
            ).contains("BR-TRE-011"),
        )
        // A match inserted in a closed statement, a delete of a match row.
        val closed = c.imported(11, listOf(L("2026-11-20", 5)), opening = 0, bank = c.bac)
        c.closed(closed, 5)
        assertTrue(
            refused(*matchSql(UUID.randomUUID(), 5, another to 1, 5, "2026-11-09", c.lineId(closed, 5), closed)).contains("BR-TRE-011"),
        )
        assertTrue(refused("DELETE FROM bank_match WHERE id = '$match'").isNotEmpty())
        val grant = TestTenants.query(c.tenant, "SELECT has_table_privilege('bba_app', 'bank_match', 'DELETE') AS d").single()["d"]
        assertEquals(false, grant)
    }

    // ---- UC-TRE-023 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-023-02 remove, its effects and audit`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 300_000)), opening = 0)
        val r1 = c.entryOf(c.movement(100_000, "2026-11-09"))
        val r2 = c.entryOf(c.movement(200_000, "2026-11-09"))
        val line = c.lineId(s, 300_000)
        val match = c.matched(s, listOf(line), listOf(r1 to 1, r2 to 1))
        val version = c.version(s)
        c
            .removeMatch(s, match)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DESHECHA"))
            .andExpect(jsonPath("$.version").value(2))
            .andExpect(jsonPath("$.removeReason").value("Error de conciliación"))
            .andExpect(jsonPath("$.removedBy").isNotEmpty)
            .andExpect(jsonPath("$.lines[0].id").value(line.toString()))
        assertEquals("PENDIENTE", c.rows("SELECT status FROM bank_statement_line WHERE id = ?", line).single()["status"])
        assertEquals(version + 1, c.version(s))
        val items = c.auditor.get("/api/v1/bank-statements/$s/book-items")
        assertEquals(2, items.read<List<Any>>("$.items").size)
        assertEquals(1, auditEvents(c.tenant, "bank_match.remove").size)
        c.matched(s, listOf(line), listOf(r1 to 1, r2 to 1))
    }

    @Test
    fun `TC-TRE-023-03 closed, removed, versions, isolation, permission`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1_000), L("2026-11-11", 2_000)), opening = 0)
        val d1 = c.entryOf(c.movement(1_000, "2026-11-09"))
        val d2 = c.entryOf(c.movement(2_000, "2026-11-09"))
        val live = c.matched(s, listOf(c.lineId(s, 1_000)), listOf(d1 to 1))
        val removed = c.matched(s, listOf(c.lineId(s, 2_000)), listOf(d2 to 1))
        c.removeMatch(s, removed).andExpect(status().isOk)
        c
            .removeMatch(
                s,
                removed,
                version = "\"2\"",
            ).expectError(409, "TRE_MATCH_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("DESHECHA"))
        c.removeMatch(s, live, version = "\"2\"").expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        c.removeMatch(s, live, version = null).expectError(428, "VERSION_REQUIRED")
        c.removeMatch(s, live, reason = " ").expectError(400, "VALIDATION_FAILED")
        val bac = c.imported(11, listOf(L("2026-11-10", 1)), opening = 0, bank = c.bac)
        c.removeMatch(bac, live).expectError(404, "RESOURCE_NOT_FOUND")
        Company().removeMatch(s, live).expectError(404, "RESOURCE_NOT_FOUND")
        c
            .removeMatch(
                s,
                live,
                by = c.auditor,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        c.closed(s, 3_000) // the opening 0 and the two lines
        c.removeMatch(s, live).expectError(409, "TRE_STATEMENT_STATUS_INVALID")
        assertEquals("ACTIVA", c.rows("SELECT status FROM bank_match WHERE id = ?", live).single()["status"])
        assertTrue(
            assertThrows(SQLException::class.java) { c.owner("DELETE FROM bank_match WHERE id = '$live'") }.message.orEmpty().isNotEmpty(),
        )
    }

    // ---- UC-TRE-012 --------------------------------------------------------------------------------------------------------------

    private fun Company.fromLine(
        statement: UUID,
        line: UUID,
        body: String,
        by: com.bbacore.testsupport.TestClient = treasurer,
        key: String = UUID.randomUUID().toString(),
    ) = by.post("/api/v1/bank-statements/$statement/lines/$line/movement", body, mapOf("Idempotency-Key" to key))

    private fun Company.fee(extra: String = "") =
        """{"kind":"NOTA_DEBITO_BANCARIA","concept":"Comisión por manejo de cuenta","counterpartAccountId":"${account(
            "613010102",
        )}"$extra}"""

    @Test
    fun `TC-TRE-012-02 a debit note from a line`() {
        // A day after November (BR-TRE-015: a document from a line is never dated after today), so the month's whole window is open.
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-30", -4_500, "ND-77")), opening = 0)
        val line = c.lineId(s, -4_500)
        val version = c.version(s)
        val result =
            c
                .fromLine(s, line, c.fee())
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.kind").value("NOTA_DEBITO_BANCARIA"))
                .andExpect(jsonPath("$.amount").value(4_500))
                .andExpect(jsonPath("$.date").value("2026-11-30"))
                .andExpect(jsonPath("$.bankReference").value("ND-77"))
                .andExpect(jsonPath("$.entry.status").value("POSTED"))
        val match = UUID.fromString(result.read("$.match.id"))
        val entry = UUID.fromString(result.read("$.entry.id"))
        assertEquals("EG", c.rows("SELECT type FROM journal_entry WHERE id = ?", entry).single()["type"])
        assertEquals(
            listOf(entry, 1),
            c.rows("SELECT entry_id, line_no FROM bank_match_item WHERE match_id = ? AND active", match).single().let {
                listOf(it["entry_id"], it["line_no"])
            },
        )
        assertEquals("CONCILIADA", c.rows("SELECT status FROM bank_statement_line WHERE id = ?", line).single()["status"])
        assertEquals(version + 1, c.version(s))
        listOf(
            "bank_movement.create",
            "journal_entry.post",
            "bank_match.create",
        ).forEach { assertEquals(1, auditEvents(c.tenant, it).size, it) }
    }

    @Test
    fun `TC-TRE-012-03 kinds and the line's sign, dates`() {
        // A day after November (BR-TRE-015: a document from a line is never dated after today), so the month's whole window is open.
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        val s =
            c.imported(
                11,
                listOf(
                    L("2026-11-10", 1_000, "A"),
                    L("2026-11-11", 2_000, "B"),
                    L("2026-11-12", 3_000, "C"),
                    L("2026-11-13", -500, "D"),
                    L("2026-11-14", -600),
                ),
                opening = 0,
            )
        val deposit = """{"kind":"DEPOSITO","concept":"Depósito","counterpartAccountId":"${c.account("111020115")}"}"""
        val credit = """{"kind":"NOTA_CREDITO_BANCARIA","concept":"Intereses","counterpartAccountId":"${c.account("613010201")}"}"""
        c.fromLine(s, c.lineId(s, 1_000), deposit).andExpect(status().isCreated)
        c.fromLine(s, c.lineId(s, 2_000), credit).andExpect(status().isCreated)
        c
            .fromLine(s, c.lineId(s, 3_000), c.fee())
            .expectError(422, "TRE_LINE_AMOUNT_MISMATCH")
            .andExpect(jsonPath("$.params.lineAmount").value(3_000))
            .andExpect(jsonPath("$.params.kind").value("NOTA_DEBITO_BANCARIA"))
        val transfer = """{"kind":"TRANSFERENCIA","concept":"A BAC","destinationBankAccountId":"${c.bac}"}"""
        val moved = c.fromLine(s, c.lineId(s, -500), transfer).andExpect(status().isCreated)
        val entry = UUID.fromString(moved.read("$.entry.id"))
        assertEquals(1, c.rows("SELECT line_no FROM bank_match_item WHERE entry_id = ?", entry).single()["line_no"])
        assertEquals(
            listOf("date" to "OUT_OF_RANGE"),
            c
                .fromLine(
                    s,
                    c.lineId(s, 3_000),
                    deposit.replace("}", ""","date":"2026-11-11"}"""),
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            listOf("date" to "OUT_OF_RANGE"),
            c
                .fromLine(
                    s,
                    c.lineId(s, 3_000),
                    deposit.replace("}", ""","date":"2026-12-01"}"""),
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            listOf("bankReference" to "REQUIRED"),
            c.fromLine(s, c.lineId(s, -600), c.fee()).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("bankAccountId" to "UNKNOWN_FIELD", "amount" to "UNKNOWN_FIELD"),
            c
                .fromLine(
                    s,
                    c.lineId(s, -600),
                    c.fee(""","bankAccountId":"${c.bi}","amount":600"""),
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors()
                .toSet(),
        )
        c
            .fromLine(
                s,
                c.lineId(s, -600),
                c.fee(""","bankReference":"ND-1","date":"2026-11-30""""),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.date").value("2026-11-30"))
    }

    @Test
    fun `TC-TRE-012-03 never dated after today`() {
        // BR-TRE-015 (the user's decision of 2026-11-27): the window ends at the earlier of the month's end and today, the business
        // date of the clock; a line dated after today has an empty window, its default date refused too.
        clock.setTo(Instant.parse("2026-11-20T18:00:00Z"))
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", -700, "ND-8"), L("2026-11-25", -800, "ND-9")), opening = 0)
        val line = c.lineId(s, -700)
        val refused = c.fromLine(s, line, c.fee(""","date":"2026-11-21"""")).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("date" to "OUT_OF_RANGE"), refused.fieldErrors())
        refused
            .andExpect(jsonPath("$.fieldErrors[0].params.min").value("2026-11-10"))
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value("2026-11-20"))
        assertEquals(
            listOf("date" to "OUT_OF_RANGE"),
            c.fromLine(s, c.lineId(s, -800), c.fee()).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(0, c.rows("SELECT 1 FROM bank_movement").size)
        c
            .fromLine(s, line, c.fee(""","date":"2026-11-20""""))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.date").value("2026-11-20"))
    }

    @Test
    fun `TC-TRE-012-04 UC-TRE-007's checks and the period`() {
        // A day after November (BR-TRE-015: a document from a line is never dated after today), so the month's whole window is open.
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        val october =
            c.imported(
                10,
                listOf(L("2026-10-20", -900, "F1"), L("2026-10-21", -100, "F2"), L("2026-10-22", -200, "F3")),
                opening = 0,
            )
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 " +
                "WHERE id = '${c.periods.getValue(10)}'",
        )
        c.fromLine(october, c.lineId(october, -900), c.fee()).expectError(409, "JRN_PERIOD_CLOSED")
        c.owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'CASH', '${c.account("111010101")}')")
        val cash = """{"kind":"NOTA_DEBITO_BANCARIA","concept":"Retiro","counterpartAccountId":"${c.account("111010101")}"}"""
        assertEquals(
            listOf("counterpartAccountId" to "REFERENCE_NOT_ALLOWED"),
            c.fromLine(october, c.lineId(october, -100), cash).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        val goLive = c.manual(-200, "2026-09-30")
        c.matched(october, listOf(c.lineId(october, -200)), listOf(goLive to 1))
        c
            .fromLine(
                october,
                c.lineId(october, -200),
                c.fee(),
            ).expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("MATCHED"))
        val november = c.imported(11, listOf(L("2026-11-03", 50)))
        c.fromLine(november, c.lineId(october, -900), c.fee(""","date":"2026-11-05"""")).expectError(409, "TRE_STATEMENT_PREVIOUS_OPEN")
        assertEquals(0, c.rows("SELECT 1 FROM bank_movement").size)
        assertEquals(1, c.rows("SELECT 1 FROM bank_match").size)
        assertEquals(
            listOf("DI"),
            c.rows("SELECT type FROM number_sequence ORDER BY type").map { it["type"] },
            "no IN, EG or TB number taken",
        )
        // A1: October closes with its fees outstanding; the carried line is recorded from November's statement, dated in it.
        c.closed(october, -1_200)
        c.fromLine(november, c.lineId(october, -900), c.fee(""","date":"2026-11-05"""")).andExpect(status().isCreated)
        // BR-TRE-015 (the user's decision of 2026-11-27): a carried line is dated from November's first day, by default too; an
        // October date is out of the window.
        val carried = c.lineId(october, -100)
        val refused = c.fromLine(november, carried, c.fee(""","date":"2026-10-21"""")).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("date" to "OUT_OF_RANGE"), refused.fieldErrors())
        refused
            .andExpect(jsonPath("$.fieldErrors[0].params.min").value("2026-11-01"))
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value("2026-11-30"))
        c.fromLine(november, carried, c.fee()).andExpect(status().isCreated).andExpect(jsonPath("$.date").value("2026-11-01"))
    }

    @Test
    fun `TC-TRE-012-04 a carried line while the earlier period is open`() {
        // October's reconciliation closed with the line outstanding, October's period still open: the carried line takes no October
        // date, so October's frozen figures keep agreeing with its ledger (BR-TRE-015, parity-10a P3). A line of the month itself
        // keeps its own date as the default (TC-TRE-012-02).
        val c = Company()
        val october = c.imported(10, listOf(L("2026-10-20", -900, "F1")), opening = 0)
        c.closed(october, -900)
        val november = c.imported(11, listOf(L("2026-11-03", 50)))
        val line = c.lineId(october, -900)
        c.fromLine(november, line, c.fee(""","date":"2026-10-25"""")).expectError(400, "VALIDATION_FAILED")
        assertEquals(0, c.rows("SELECT 1 FROM bank_movement").size)
        c.fromLine(november, line, c.fee()).andExpect(status().isCreated).andExpect(jsonPath("$.date").value("2026-11-01"))
    }

    @Test
    fun `TC-TRE-012-06 a line posts once`() {
        // BR-TRE-016: a line that gave a live movement takes no second posting once its match is removed, neither a movement nor a
        // card settlement; it is matched again with its own movement; the movement's void frees it.
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1_000, "DEP-1")), opening = 0)
        val line = c.lineId(s, 1_000)
        val deposit = """{"kind":"DEPOSITO","concept":"Depósito","counterpartAccountId":"${c.account("111020115")}"}"""
        val first = c.fromLine(s, line, deposit).andExpect(status().isCreated)
        val movement = UUID.fromString(first.read("$.id"))
        val entry = UUID.fromString(first.read("$.entry.id"))
        assertEquals(line, c.rows("SELECT statement_line_id FROM bank_movement WHERE id = ?", movement).single()["statement_line_id"])
        c.removeMatch(s, UUID.fromString(first.read("$.match.id"))).andExpect(status().isOk)
        c
            .fromLine(s, line, deposit)
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("BANK_MOVEMENT"))
            .andExpect(jsonPath("$.params.documentId").value(movement.toString()))
        val settlement =
            """{"statementLineId":"$line","bankAccountId":"${c.bi}","date":"2026-11-10","processor":"VisaNet",""" +
                """"processorReference":"LIQ-1","gross":1000,"fee":0,"concept":"Liquidación"}"""
        c.treasurer
            .post("/api/v1/card-settlements", settlement, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("BANK_MOVEMENT"))
        assertEquals(1, c.rows("SELECT 1 FROM bank_movement").size)
        assertEquals(0, c.rows("SELECT 1 FROM card_settlement").size)
        // Its own movement again (UC-TRE-011), then the movement voided by another person, and the line free.
        val again = c.matched(s, listOf(line), listOf(entry to 1))
        c.removeMatch(s, again).andExpect(status().isOk)
        c.manager
            .post("/api/v1/bank-movements/$movement/void", """{"reason":"Duplicado"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        c.fromLine(s, line, deposit).andExpect(status().isCreated)
    }

    @Test
    fun `TC-TRE-012-09 the line's reference once per bank account and kind`() {
        // E10 (slice 14b, BR-TRE-018): a movement recorded from a line claims its reference as UC-TRE-007's does; the bank's second
        // line with the same slip takes another reference typed by the treasurer.
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1_000, "DEP-9"), L("2026-11-11", 2_000, "dep-9")), opening = 0)
        val deposit = """{"kind":"DEPOSITO","concept":"Depósito","counterpartAccountId":"${c.account("111020115")}"}"""
        val first = c.fromLine(s, c.lineId(s, 1_000), deposit).andExpect(status().isCreated).read<String>("$.id")
        c
            .fromLine(s, c.lineId(s, 2_000), deposit)
            .expectError(409, "TRE_REFERENCE_DUPLICATE")
            .andExpect(jsonPath("$.params.documentType").value("BANK_MOVEMENT"))
            .andExpect(jsonPath("$.params.documentId").value(first))
        assertEquals(1, c.rows("SELECT 1 FROM bank_movement").size)
        val typed = deposit.dropLast(1) + ""","bankReference":"DEP-9B"}"""
        c.fromLine(s, c.lineId(s, 2_000), typed).andExpect(status().isCreated)
    }

    @Test
    fun `TC-TRE-012-07 the database keeps one posting per line`() {
        // BR-TRE-016 behind the application: movements written by hand as the owner. A second live movement of one line meets the
        // unique index, a movement of a line that gave a live settlement the line's live claim (10a-2; the guard before), a line of
        // another sign the guard; a live movement's claim is not released alone; a void cannot change the line.
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1_000, "DEP-1"), L("2026-11-11", 2_000, "DEP-2")), opening = 0)
        val line = c.lineId(s, 1_000)
        val deposit = """{"kind":"DEPOSITO","concept":"Depósito","counterpartAccountId":"${c.account("111020115")}"}"""
        val movement = UUID.fromString(c.fromLine(s, line, deposit).andExpect(status().isCreated).read("$.id"))

        fun forged(
            line: UUID,
            kind: String = "DEPOSITO",
            amount: Long = 1_000,
        ): String? =
            runCatching {
                c.owner(
                    "INSERT INTO bank_movement (id, tenant_id, kind, bank_account_id, counterpart_account_id, movement_date, amount, " +
                        "bank_reference, concept, entry_id, statement_line_id) SELECT '${UUID.randomUUID()}', tenant_id, '$kind', " +
                        "bank_account_id, '${c.account("111020115")}', movement_date, $amount, 'X', 'Forjado', '${UUID.randomUUID()}', " +
                        "'$line' " +
                        "FROM bank_movement WHERE id = '$movement'",
                )
            }.exceptionOrNull()?.message
        assertTrue(forged(line).orEmpty().contains("bank_movement_line_uq"), "a second live movement of one line")
        val other = c.lineId(s, 2_000)
        assertTrue(forged(other, "NOTA_DEBITO_BANCARIA", 2_000).orEmpty().contains("signed amount"), "a line of another sign")
        // A live settlement of the line (10a-2, BR-TRE-016 as one claim per line): the settlement and its claim written as the
        // application writes them, then a movement's claim of the same line: the line's live claim refuses the second at its insert,
        // whatever the two kinds (before 10a-2 the movement's guard refused the movement, by a pairwise check now removed; the
        // claim is written before the movement's row, which a forge reusing an entry would make meet the entry's unique index first).
        val settled =
            runCatching {
                TestTenants.asOwner(c.tenant) { cn ->
                    cn.createStatement().use { st ->
                        st.execute("SET CONSTRAINTS ALL DEFERRED")
                        val settlement = UUID.randomUUID()
                        val moved = UUID.randomUUID()
                        st.execute(
                            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'CARD_RECEIVABLES', " +
                                "'${c.account("112010103")}')",
                        )
                        st.execute(
                            "INSERT INTO card_settlement (id, tenant_id, bank_account_id, settlement_date, processor, " +
                                "processor_reference, " +
                                "gross, fee, net, concept, statement_line_id, receivable_account_id, entry_id) SELECT " +
                                "'$settlement', tenant_id, bank_account_id, movement_date, 'VisaNet', 'L', 2000, 0, 2000, 'C', " +
                                "'$other', '${c.account("112010103")}', entry_id FROM bank_movement WHERE id = '$movement'",
                        )
                        st.execute(
                            "INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, " +
                                "entry_id) SELECT '${UUID.randomUUID()}', tenant_id, '$other', 'CARD_SETTLEMENT', '$settlement', " +
                                "entry_id FROM bank_movement WHERE id = '$movement'",
                        )
                        st.execute(
                            "INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, " +
                                "entry_id) SELECT '${UUID.randomUUID()}', tenant_id, '$other', 'BANK_MOVEMENT', '$moved', entry_id " +
                                "FROM bank_movement WHERE id = '$movement'",
                        )
                    }
                }
            }.exceptionOrNull()?.message
        assertTrue(settled.orEmpty().contains("bank_statement_line_claim_line_uq"), "a movement of a settled line: $settled")
        // The claim released while its movement lives (the agreement both ways: no document recorded from a line without that
        // line's live claim), and a second claim of the movement: refused at commit, and by the document's unique claim.
        val released =
            runCatching {
                c.owner(
                    "UPDATE bank_statement_line_claim SET status = 'LIBERADA', released_at = now(), released_by = '${UUID.randomUUID()}' " +
                        "WHERE document_id = '$movement'",
                )
            }.exceptionOrNull()?.message
        assertTrue(released.orEmpty().contains("holds the line's claim"), "a live movement's claim released: $released")
        val twice =
            runCatching {
                c.owner(
                    "INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, entry_id) " +
                        "SELECT '${UUID.randomUUID()}', tenant_id, '$other', 'BANK_MOVEMENT', id, entry_id FROM bank_movement " +
                        "WHERE id = '$movement'",
                )
            }.exceptionOrNull()?.message
        assertTrue(twice.orEmpty().contains("bank_statement_line_claim_document_uq"), "a second claim of one movement: $twice")
        // A movement recorded from a line with no claim at all (its entry its own and agreeing): refused at commit by the
        // movement's agreement (the claim side never fires, as no claim is written).
        val claimless =
            runCatching {
                TestTenants.asOwner(c.tenant) { cn ->
                    cn.createStatement().use { st ->
                        st.execute("SET CONSTRAINTS ALL DEFERRED")
                        val moved = UUID.randomUUID()
                        val entry = UUID.randomUUID()
                        val last =
                            (
                                c
                                    .rows(
                                        "SELECT last_value FROM number_sequence WHERE type = 'IN' AND year = 2026",
                                    ).single()["last_value"] as Number
                            ).toLong()
                        st.execute("UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'IN' AND year = 2026")
                        st.execute(
                            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, " +
                                "currency, total, line_count, reference, created_at, created_by, updated_at, updated_by, " +
                                "document_type, document_id, document_purpose) SELECT '$entry', tenant_id, " +
                                "'IN-2026-${"%06d".format(last + 1)}', 'IN', 'TREASURY', movement_date, " +
                                "(SELECT id FROM accounting_period WHERE year = 2026 AND month = 11), 'POSTED', 'GTQ', 2000, 2, " +
                                "'F', now(), created_by, now(), created_by, 'BANK_MOVEMENT', '$moved', 'MAIN' FROM bank_movement " +
                                "WHERE id = '$movement'",
                        )
                        st.execute(
                            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                                "VALUES ('${c.tenant}', '$entry', 1, '${c.account("111020101")}', 2000, 0)",
                        )
                        st.execute(
                            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                                "VALUES ('${c.tenant}', '$entry', 2, '${c.account("111020115")}', 0, 2000)",
                        )
                        st.execute(
                            "INSERT INTO bank_movement (id, tenant_id, kind, bank_account_id, counterpart_account_id, movement_date, " +
                                "amount, bank_reference, concept, entry_id, statement_line_id, created_by, updated_by) SELECT '$moved', " +
                                "tenant_id, 'DEPOSITO', bank_account_id, '${c.account("111020115")}', movement_date, 2000, 'X', 'F', " +
                                "'$entry', '$other', created_by, created_by FROM bank_movement WHERE id = '$movement'",
                        )
                    }
                }
            }.exceptionOrNull()?.message
        assertTrue(claimless.orEmpty().contains("holds the line's claim"), "a movement from a line with no claim: $claimless")
        val voider = UUID.randomUUID()
        val changed =
            runCatching {
                c.owner(
                    "UPDATE bank_movement SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$voider', " +
                        "updated_by = '$voider', statement_line_id = '$other', version = version + 1 WHERE id = '$movement'",
                )
            }.exceptionOrNull()?.message
        assertTrue(changed.orEmpty().contains("a void changes only"), "the line frozen: $changed")
    }

    @Test
    fun `TC-TRE-012-05 permissions, replay, tenant isolation`() {
        // A day after November (BR-TRE-015: a document from a line is never dated after today), so the month's whole window is open.
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val a = Company()
        val s = a.imported(11, listOf(L("2026-11-30", -4_500, "ND")), opening = 0)
        val line = a.lineId(s, -4_500)
        val creatorOnly = signedIn(a.tenant, "bank.read", "bank_movement.create")
        val reconcilerOnly = signedIn(a.tenant, "bank.read", "bank.reconcile")
        a
            .fromLine(
                s,
                line,
                a.fee(),
                by = creatorOnly,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        a
            .fromLine(
                s,
                line,
                a.fee(),
                by = reconcilerOnly,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank_movement.create"))
        val key = UUID.randomUUID().toString()
        val first = a.fromLine(s, line, a.fee(), key = key).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, a.fromLine(s, line, a.fee(), key = key).andExpect(status().isCreated).read<String>("$.id"))
        assertEquals(1, a.rows("SELECT 1 FROM bank_movement").size)
        assertEquals(1, a.rows("SELECT 1 FROM bank_match").size)
        val b = Company()
        b.fromLine(s, line, b.fee()).expectError(404, "RESOURCE_NOT_FOUND")
        val sb = b.imported(11, listOf(L("2026-11-30", -4_500, "ND")), opening = 0)
        b.fromLine(sb, line, b.fee()).expectError(404, "RESOURCE_NOT_FOUND")
        assertNotNull(sb)
    }

    private companion object {
        const val RACES = 3
    }
}
