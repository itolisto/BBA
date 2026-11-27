package com.bbacore.treasury.rec

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * UC-TRE-011 A5 (increment 10a-2, BR-TRE-011 as revised): two or more book items of the statement's bank account whose amounts add up
 * to zero matched together with no statement line. Free within one document chain (here: the lines of one entry, TC-TRE-011-14);
 * anything else needs `bank.approve` (the user's decision of 2026-11-27). The items here are treasury's own (a deposit and the debit
 * note that undoes it, which no module chains) and manual entries; the chains of `sales` (a cash deposit and its correction, a receipt
 * and its return) are tested in `integrations` (`MatchChainApiTest`, TC-TRE-011-15 to TC-TRE-011-17; TC-POS-010-16).
 */
class MatchBookItemsApiTest : ReconciliationTestBase() {
    private val list = "/api/v1/bank-statements"

    @Test
    fun `TC-TRE-011-11 book items alone whose total is zero`() {
        clock.setTo(Instant.parse("2026-11-27T18:00:00Z"))
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-20", -4_500, "COM")), opening = 0)
        val deposit = c.movement(100_000, "2026-11-10", reference = "DEP-1")
        val undone = c.movement(-100_000, "2026-11-12", reference = "ND-1")
        val version = c.version(s)
        val pair = listOf(c.entryOf(deposit) to 1, c.entryOf(undone) to 1)
        // Two bank movements are no chain: the treasurer (bank.reconcile, no bank.approve) is refused, nothing written.
        c
            .match(s, emptyList(), pair)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.approve"))
        assertEquals(version, c.version(s))
        assertEquals(0, c.rows("SELECT 1 FROM bank_match WHERE statement_id = ?", s).size)
        // A holder of bank.approve and bank.reconcile (ADMIN, as seeded) makes it.
        val created =
            c
                .match(s, emptyList(), pair, by = c.other)
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.status").value("ACTIVA"))
                .andExpect(jsonPath("$.lines.length()").value(0))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.total").value(0))
        val match = UUID.fromString(created.read("$.id"))
        assertEquals(version + 1, c.version(s))
        val stored = c.rows("SELECT line_count, item_count, total FROM bank_match WHERE id = ?", match).single()
        assertEquals(listOf(0L, 2L, 0L), listOf("line_count", "item_count", "total").map { (stored[it] as Number).toLong() })
        val event = auditEvents(c.tenant, "bank_match.create").single()
        assertTrue(event.after!!.contains("\"lines\": []") && event.after!!.contains("\"total\": 0"), event.after)
        assertTrue(event.after!!.contains("\"bookItemsAlone\": \"APPROVER\""), event.after)
        // No longer pending (UC-TRE-021) nor outstanding in the draft report (UC-TRE-014), where it is listed apart.
        c.auditor
            .get("$list/$s/book-items", "matched" to "false")
            .andExpect(jsonPath("$.items.length()").value(0))
        c.auditor
            .get("$list/$s/book-items", "matched" to "true")
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[0].match.id").value(match.toString()))
        val report =
            c.auditor
                .get("/api/v1/reports/bank-reconciliation", "bankAccountId" to c.bi.toString(), "year" to "2026", "month" to "11")
                .andExpect(status().isOk)
        val totals = report.read<List<Map<String, Any?>>>("$.groups").associate { it["code"] to (it["total"] as Number).toLong() }
        assertEquals(0L, totals["DEPOSITOS_EN_TRANSITO"])
        assertEquals(0L, totals["CHEQUES_EN_CIRCULACION"])
        assertEquals(listOf(match.toString()), report.read<List<String>>("$.offsetMatches[*].matchId"))
        assertEquals(listOf(100_000, -100_000), report.read<List<Number>>("$.offsetMatches[0].items[*].amount").map { it.toInt() })
        // The month closes with the figures it has without the two items: the book balance 0, only the fee outstanding.
        c
            .close(s, -4_500)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bookBalance").value(0))
            .andExpect(jsonPath("$.outstanding.bookDebits").value(0))
            .andExpect(jsonPath("$.outstanding.bookCredits").value(0))
            .andExpect(jsonPath("$.outstanding.bankDebits").value(4_500))
            .andExpect(jsonPath("$.difference").value(0))
        assertEquals(
            listOf("BANK"),
            c.rows("SELECT kind FROM bank_statement_outstanding WHERE statement_id = ? ORDER BY kind", s).map { it["kind"] },
        )
        // The closed month's report lists the match apart too (derived from the statement's matches, frozen with it), and its CSV.
        val closed =
            c.auditor
                .get("/api/v1/reports/bank-reconciliation", "bankAccountId" to c.bi.toString(), "year" to "2026", "month" to "11")
                .andExpect(jsonPath("$.final").value(true))
        assertEquals(listOf(match.toString()), closed.read<List<String>>("$.offsetMatches[*].matchId"))
        val csv =
            c.auditor
                .getWith(
                    "/api/v1/reports/bank-reconciliation",
                    mapOf("Accept" to "text/csv"),
                    "bankAccountId" to c.bi.toString(),
                    "year" to "2026",
                    "month" to "11",
                ).andExpect(status().isOk)
                .andReturn()
                .response
                .getContentAsString(Charsets.UTF_8)
        assertTrue(csv.contains("Partidas compensadas sin línea del banco") && csv.contains("-1000.00"), csv)
        // Once closed, its items are reconciled (BR-TRE-013): the deposit's void is refused.
        c.manager
            .post("/api/v1/bank-movements/$deposit/void", """{"reason":"Error"}""", mapOf("If-Match" to "\"1\""))
            .expectError(409, "TRE_ENTRY_RECONCILED")
    }

    @Test
    fun `TC-TRE-011-12 book items alone, what is refused`() {
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-20", 5)), opening = 0)
        val deposit = c.entryOf(c.movement(100_000, "2026-11-10"))
        val note = c.entryOf(c.movement(-100_000, "2026-11-12"))
        val almost = c.entryOf(c.movement(-99_999, "2026-11-13"))
        val otherBank = c.entryOf(c.movement(-100_000, "2026-11-13", bank = c.bac))
        val december = c.entryOf(c.movement(-100_000, "2026-12-01"))
        val version = c.version(s)
        // Each refusal below comes before the chain's check (UC-TRE-011 A5: after the items are held and balanced), so the treasurer
        // without bank.approve meets it.
        c
            .match(s, emptyList(), listOf(deposit to 1))
            .expectError(422, "TRE_MATCH_SHAPE_INVALID")
            .andExpect(jsonPath("$.params.lines").value(0))
            .andExpect(jsonPath("$.params.items").value(1))
        c
            .match(s, emptyList(), listOf(deposit to 1, almost to 1))
            .expectError(422, "TRE_MATCH_UNBALANCED")
            .andExpect(jsonPath("$.params.linesTotal").value(0))
            .andExpect(jsonPath("$.params.itemsTotal").value(1))
        c
            .match(s, emptyList(), listOf(deposit to 1, otherBank to 1))
            .expectError(422, "TRE_MATCH_ITEM_INVALID")
            .andExpect(jsonPath("$.params.reason").value("NOT_BANK_ACCOUNT"))
        c
            .match(s, emptyList(), listOf(deposit to 1, december to 1))
            .expectError(422, "TRE_MATCH_ITEM_INVALID")
            .andExpect(jsonPath("$.params.reason").value("AFTER_MONTH"))
        assertEquals(version, c.version(s), "nothing written by the refusals")
        c.matched(s, emptyList(), listOf(deposit to 1, note to 1), by = c.other)
        c
            .match(s, emptyList(), listOf(deposit to 1, almost to 1))
            .expectError(422, "TRE_MATCH_ITEM_INVALID")
            .andExpect(jsonPath("$.params.reason").value("MATCHED"))
        // A statement whose previous month is open takes no such match either.
        c.imported(10, listOf(L("2026-10-10", 1)), opening = 0, bank = c.bac)
        val bacNovember = c.imported(11, listOf(L("2026-11-10", 2)), bank = c.bac)
        val bacIn = c.entryOf(c.movement(7_000, "2026-11-14", bank = c.bac))
        c
            .match(bacNovember, emptyList(), listOf(bacIn to 1, otherBank to 1))
            .expectError(409, "TRE_STATEMENT_PREVIOUS_OPEN")
            .andExpect(jsonPath("$.params.month").value(10))
        // The suggestions never propose a match without a line: each pairs one line with one item.
        val suggested = c.treasurer.get("$list/$s/suggestions").andExpect(status().isOk)
        assertTrue(suggested.read<List<Any?>>("$.items[*].line").none { it == null }, suggested.body())
    }

    @Test
    fun `TC-TRE-011-13 book items alone, removal, reopening and the database`() {
        clock.setTo(Instant.parse("2026-11-27T18:00:00Z"))
        val c = Company()
        // In an open statement: removed (UC-TRE-023), its items pending again.
        val open = c.imported(11, listOf(L("2026-11-20", 3)), opening = 0, bank = c.bac)
        val a = c.entryOf(c.movement(50_000, "2026-11-10", bank = c.bac))
        val b = c.entryOf(c.movement(-50_000, "2026-11-11", bank = c.bac))
        val removable = c.matched(open, emptyList(), listOf(a to 1, b to 1), by = c.other)
        c.removeMatch(open, removable).andExpect(status().isOk).andExpect(jsonPath("$.status").value("DESHECHA"))
        assertEquals(0, c.rows("SELECT 1 FROM bank_match_item WHERE match_id = ? AND active", removable).size)
        // In a closed statement: kept ACTIVA across a reopening and a second close, its items never outstanding.
        val s = c.imported(11, listOf(L("2026-11-20", 9)), opening = 0)
        val d = c.entryOf(c.movement(80_000, "2026-11-10"))
        val n = c.entryOf(c.movement(-80_000, "2026-11-12"))
        val kept = c.matched(s, emptyList(), listOf(d to 1, n to 1), by = c.other)
        c.closed(s, 9)
        c.reopen(s).andExpect(status().isOk)
        assertEquals("ACTIVA", c.rows("SELECT status FROM bank_match WHERE id = ?", kept).single()["status"])
        c.closed(s, 9)
        assertEquals(
            0,
            c.rows("SELECT 1 FROM bank_statement_outstanding WHERE statement_id = ? AND kind = 'BOOK'", s).size,
            "the two items are matched, so neither is frozen as outstanding",
        )

        // The database keeps the shape (as the owner role, in the open statement).
        val user = UUID.randomUUID()

        fun forged(
            lines: Int,
            items: List<Pair<UUID, Long>>,
            total: Long,
        ): String? {
            val id = UUID.randomUUID()
            return TestTenants.ownerAttempt(
                c.tenant,
                "INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count, created_by, updated_by) " +
                    "VALUES ('$id', '${c.tenant}', '$open', $total, $lines, ${items.size}, '$user', '$user')",
                *items
                    .map { (entry, amount) ->
                        "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) VALUES " +
                            "('${UUID.randomUUID()}', '${c.tenant}', '$id', '$entry', 1, $amount, " +
                            "(SELECT entry_date FROM journal_entry WHERE id = '$entry'))"
                    }.toTypedArray(),
                // ownerAttempt rolls back: the match's commit-time check is run here.
                "SET CONSTRAINTS bank_match_check_tg IMMEDIATE",
            )
        }
        assertTrue(forged(0, listOf(a to 50_000), 50_000).orEmpty().contains("bank_match_shape_ck"), "no line and one item")
        assertTrue(
            forged(0, listOf(a to 50_000, b to -50_000), 7).orEmpty().contains("bank_match_shape_ck"),
            "no line and a total other than zero",
        )
        val third = c.entryOf(c.movement(-50_000, "2026-11-12", bank = c.bac))
        c.matched(open, emptyList(), listOf(a to 1, b to 1), by = c.other)
        assertTrue(
            forged(0, listOf(a to 50_000, third to -50_000), 0).orEmpty().contains("bank_match_item_line_uq"),
            "a second live match of one of its items",
        )
        // A match of no line whose items do not add up to zero: its rows pass, its commit-time check refuses it.
        val fourth = c.entryOf(c.movement(49_999, "2026-11-13", bank = c.bac))
        assertTrue(
            forged(0, listOf(fourth to 49_999, third to -50_000), 0).orEmpty().contains("add up to its total"),
            "items that do not add up to zero",
        )
    }

    @Test
    fun `TC-TRE-011-14 one entry's cancelling lines are free, a manual entry is no chain`() {
        // I6 (the user's decision of 2026-11-27): two lines of one entry on the bank's account that cancel out are one chain, so the
        // treasurer matches them without bank.approve.
        clock.setTo(Instant.parse("2026-11-27T18:00:00Z"))
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-20", 7)), opening = 0)
        val bank = c.account("111020101")
        val partners = c.account("311010101")
        val body =
            """{"date":"2026-11-10","concept":"Reclasificación","lines":[""" +
                """{"accountId":"$bank","debit":30000,"credit":0},{"accountId":"$partners","debit":0,"credit":30000},""" +
                """{"accountId":"$bank","debit":0,"credit":30000},{"accountId":"$partners","debit":30000,"credit":0}]}"""
        val posted =
            c.accountant
                .post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
        val entry = UUID.fromString(posted.read("$.id"))
        // The book items carry no chain of a document: their chain is their own entry.
        val items = c.treasurer.get("$list/$s/book-items").andExpect(status().isOk)
        assertTrue(items.read<List<Any?>>("$.items[*].chain").all { it == null }, items.body())
        c
            .match(s, emptyList(), listOf(entry to 1, entry to 3))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.total").value(0))
            .andExpect(jsonPath("$.items.length()").value(2))
        assertTrue(auditEvents(c.tenant, "bank_match.create").single().after!!.contains("\"bookItemsAlone\": \"CHAIN\""))
        // A deposit and the manual entry that undoes it, naming it in its reference: no durable link ties them (a free text), so they
        // are no chain (narrowed from the user's option): the treasurer is refused, an approver matches them.
        val deposit = c.entryOf(c.movement(20_000, "2026-11-11", reference = "DEP-77"))
        val undo = c.manual(-20_000, "2026-11-12")
        c
            .match(s, emptyList(), listOf(deposit to 1, undo to 1))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.approve"))
        c.match(s, emptyList(), listOf(deposit to 1, undo to 1), by = c.other).andExpect(status().isCreated)
        assertTrue(auditEvents(c.tenant, "bank_match.create").last().after!!.contains("\"bookItemsAlone\": \"APPROVER\""))
    }
}
