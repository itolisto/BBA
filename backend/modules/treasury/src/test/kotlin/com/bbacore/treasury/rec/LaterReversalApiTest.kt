package com.bbacore.treasury.rec

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * Slice 12e stage 1b (ADR-0021; user decision 2026-12-07, conflict #13): the reconciliation when a manual entry's reversal is dated
 * after it. A voided entry whose reversal is later, and that reversal, are book items (BR-TRE-011 as revised); the entry and its own
 * reversal alone are one chain; a match of a month before the reversal stays valid, a match of the reversal's own month is removed
 * first (BR-TRE-013 as revised). A void on the entry's own date (every document's) behaves as before.
 */
class LaterReversalApiTest : ReconciliationTestBase() {
    private val list = "/api/v1/bank-statements"

    private fun Company.voidEntry(
        entry: UUID,
        reversalDate: String?,
    ): ResultActions =
        journalVoider.post(
            "/api/v1/journal-entries/$entry/void",
            reversalDate?.let { """{"reason":"Error","reversalDate":"$it"}""" } ?: """{"reason":"Error"}""",
            mapOf("If-Match" to "\"1\""),
        )

    private fun Company.reversalOf(entry: UUID): UUID =
        rows("SELECT reversed_by FROM journal_entry WHERE id = ?", entry).single()["reversed_by"] as UUID

    private fun Company.pending(statement: UUID): ResultActions = auditor.get("$list/$statement/book-items", "matched" to "false")

    private fun ResultActions.entries(): Set<String> = read<List<String>>("$.items[*].entryId").toSet()

    private fun Company.report(month: Int): ResultActions =
        auditor
            .get("/api/v1/reports/bank-reconciliation", "bankAccountId" to bi.toString(), "year" to "2026", "month" to "$month")
            .andExpect(status().isOk)

    @Test
    fun `TC-TRE-011-18 an entry and its own reversal are one chain, nothing more`() {
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-25", 7)), opening = 0)
        // A voided entry whose reversal is later: both are book items, each naming the other.
        val a = c.manual(30_000, "2026-11-10")
        c.voidEntry(a, "2026-11-20").andExpect(status().isOk)
        val r = c.reversalOf(a)
        val items = c.pending(s).andExpect(status().isOk)
        assertEquals(setOf(a.toString(), r.toString()), items.entries())
        assertEquals(listOf("VOIDED"), items.read<List<String>>("$.items[?(@.entryId == '$a')].entryStatus"))
        assertEquals(listOf(r.toString()), items.read<List<String>>("$.items[?(@.entryId == '$a')].counterpartEntryId"))
        assertEquals(listOf(a.toString()), items.read<List<String>>("$.items[?(@.entryId == '$r')].counterpartEntryId"))
        // A void on the entry's own date: the pair cancels out on that date, neither is an item, neither is matched.
        val sameDay = c.manual(5_000, "2026-11-14")
        c.voidEntry(sameDay, null).andExpect(status().isOk)
        val sameDayReversal = c.reversalOf(sameDay)
        assertEquals(setOf(a.toString(), r.toString()), c.pending(s).entries())
        c
            .match(s, emptyList(), listOf(sameDay to 1, sameDayReversal to 1), by = c.other)
            .expectError(422, "TRE_MATCH_ITEM_INVALID")
            .andExpect(jsonPath("$.params.reason").value("VOIDED"))
        // The pair is free: the treasurer (bank.reconcile, no bank.approve) matches it.
        c
            .match(s, emptyList(), listOf(a to 1, r to 1))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.total").value(0))
        assertTrue(auditEvents(c.tenant, "bank_match.create").single().after!!.contains("\"bookItemsAlone\": \"CHAIN\""))

        // Two reversals of two entries are not one another's pair: bank.approve.
        val b = c.manual(40_000, "2026-11-11")
        val d = c.manual(-40_000, "2026-11-12")
        c.voidEntry(b, "2026-11-21").andExpect(status().isOk)
        c.voidEntry(d, "2026-11-22").andExpect(status().isOk)
        val reversals = listOf(c.reversalOf(b) to 1, c.reversalOf(d) to 1)
        c
            .match(s, emptyList(), reversals)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.approve"))
        // A voided entry whose reversal is in the month is matched only with that reversal.
        c
            .match(s, emptyList(), listOf(b to 1, d to 1), by = c.other)
            .expectError(422, "TRE_MATCH_ITEM_INVALID")
            .andExpect(jsonPath("$.params.reason").value("VOIDED"))

        // Three items: a line of an entry, a line of its own reversal, and a third entry. More than the pair: bank.approve.
        val bank = c.account("111020101")
        val partners = c.account("311010101")
        val split =
            UUID.fromString(
                c.accountant
                    .post(
                        "/api/v1/journal-entries",
                        """{"date":"2026-11-15","concept":"Dos depósitos","lines":[""" +
                            """{"accountId":"$bank","debit":20000,"credit":0},{"accountId":"$bank","debit":10000,"credit":0},""" +
                            """{"accountId":"$partners","debit":0,"credit":30000}]}""",
                        mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                    ).andExpect(status().isCreated)
                    .read("$.id"),
            )
        c.voidEntry(split, "2026-11-23").andExpect(status().isOk)
        val third = c.manual(-10_000, "2026-11-13")
        val three = listOf(split to 1, c.reversalOf(split) to 2, third to 1)
        c
            .match(s, emptyList(), three)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.approve"))
        c.match(s, emptyList(), three, by = c.other).andExpect(status().isCreated)
        assertTrue(auditEvents(c.tenant, "bank_match.create").last().after!!.contains("\"bookItemsAlone\": \"APPROVER\""))
    }

    @Test
    fun `TC-TRE-013-14 a month between an entry and its later reversal ties, and the pair matches in the reversal's month`() {
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        val a = c.manual(30_000, "2026-10-15")
        c.voidEntry(a, "2026-12-05").andExpect(status().isOk)
        val r = c.reversalOf(a)
        // November: the account's balance holds the October entry (its reversal is in December), and so do the book items.
        val november = c.imported(11, listOf(L("2026-11-20", 1_000)), opening = 0)
        c.matched(november, listOf(c.lineId(november, 1_000)), listOf(c.entryOf(c.movement(1_000, "2026-11-20")) to 1))
        assertEquals(setOf(a.toString()), c.pending(november).entries())
        c
            .close(november, 1_000)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bookBalance").value(31_000))
            .andExpect(jsonPath("$.outstanding.bookDebits").value(30_000))
            .andExpect(jsonPath("$.outstanding.bookCredits").value(0))
            .andExpect(jsonPath("$.difference").value(0))
        // December: the entry and its reversal are both outstanding, matched together freely; the month ties at the balance 2 000.
        val december = c.imported(12, listOf(L("2026-12-10", 2_000)))
        c.matched(december, listOf(c.lineId(december, 2_000)), listOf(c.entryOf(c.movement(2_000, "2026-12-10")) to 1))
        assertEquals(setOf(a.toString(), r.toString()), c.pending(december).entries())
        c.match(december, emptyList(), listOf(a to 1, r to 1)).andExpect(status().isCreated)
        c
            .close(december, 3_000)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bookBalance").value(3_000))
            .andExpect(jsonPath("$.outstanding.bookDebits").value(0))
            .andExpect(jsonPath("$.outstanding.bookCredits").value(0))
            .andExpect(jsonPath("$.difference").value(0))
    }

    @Test
    fun `TC-TRE-013-15 a closed month that held the entry outstanding is unchanged by its later void`() {
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        val a = c.manual(30_000, "2026-11-05")
        val november = c.imported(11, listOf(L("2026-11-20", 1_000)), opening = 0)
        c.matched(november, listOf(c.lineId(november, 1_000)), listOf(c.entryOf(c.movement(1_000, "2026-11-20")) to 1))
        c.closed(november, 1_000)

        fun figures(): List<Any?> {
            val report = c.report(11)
            val groups = report.read<List<Map<String, Any?>>>("$.groups").map { it["code"] to (it["total"] as Number).toLong() }
            return listOf(report.read<Number>("$.bookBalance").toLong(), groups, report.read<List<String>>("$..entryId").sorted())
        }
        val before = figures()
        val outstanding = "SELECT kind, entry_id, line_no, amount FROM bank_statement_outstanding WHERE statement_id = ? ORDER BY 1, 2, 3"
        val frozen = c.rows(outstanding, november)
        assertEquals(listOf(a), frozen.filter { it["kind"] == "BOOK" }.map { it["entry_id"] })

        // An outstanding item is not reconciled: its void with a December reversal goes through (BR-TRE-013 holds matches only).
        c.voidEntry(a, "2026-12-02").andExpect(status().isOk)
        assertEquals(before, figures())
        assertEquals(frozen, c.rows(outstanding, november))
        // Reopened and closed again, the month still ties with the same figures: the entry is still its book item.
        c.reopen(november).andExpect(status().isOk)
        assertEquals(setOf(a.toString()), c.pending(november).entries())
        c
            .close(november, 1_000)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bookBalance").value(31_000))
            .andExpect(jsonPath("$.outstanding.bookDebits").value(30_000))
            .andExpect(jsonPath("$.difference").value(0))
        assertEquals(before, figures())
    }

    @Test
    fun `TC-TRE-013-16 a match of an open month stays when the reversal falls in a later month, not in the same month`() {
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        // A later month: the match stays, November closes, the reversal is December's outstanding item.
        val a = c.manual(30_000, "2026-11-10")
        val november = c.imported(11, listOf(L("2026-11-12", 30_000)), opening = 0)
        c.matched(november, listOf(c.lineId(november, 30_000)), listOf(a to 1))
        c.voidEntry(a, "2026-12-03").andExpect(status().isOk)
        val r = c.reversalOf(a)
        c
            .close(november, 30_000)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bookBalance").value(30_000))
            .andExpect(jsonPath("$.difference").value(0))
        val december = c.imported(12, listOf(L("2026-12-10", 2_000)))
        c.matched(december, listOf(c.lineId(december, 2_000)), listOf(c.entryOf(c.movement(2_000, "2026-12-10")) to 1))
        val items = c.pending(december)
        assertEquals(setOf(r.toString()), items.entries())
        assertEquals(listOf(-30_000), items.read<List<Number>>("$.items[*].amount").map { it.toInt() })
        c
            .close(december, 32_000)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bookBalance").value(2_000))
            .andExpect(jsonPath("$.outstanding.bookCredits").value(30_000))
            .andExpect(jsonPath("$.difference").value(0))

        // The same month: the close is refused until the match is removed (BR-TRE-013, as before); then the pair matches freely.
        val b = c.manual(20_000, "2026-11-10", bankLedger = "111020102")
        val bac = c.imported(11, listOf(L("2026-11-12", 20_000)), opening = 0, bank = c.bac)
        val match = c.matched(bac, listOf(c.lineId(bac, 20_000)), listOf(b to 1))
        c.voidEntry(b, "2026-11-20").andExpect(status().isOk)
        c
            .close(bac, 20_000)
            .expectError(409, "TRE_RECONCILIATION_MATCH_VOIDED")
            .andExpect(jsonPath("$.params.entries[0]").isNotEmpty)
        // Nor may the voided entry be matched again alone in its reversal's month.
        c.removeMatch(bac, match).andExpect(status().isOk)
        c
            .match(bac, listOf(c.lineId(bac, 20_000)), listOf(b to 1))
            .expectError(422, "TRE_MATCH_ITEM_INVALID")
            .andExpect(jsonPath("$.params.reason").value("VOIDED"))
        c.match(bac, emptyList(), listOf(b to 1, c.reversalOf(b) to 1)).andExpect(status().isCreated)
        c
            .close(bac, 20_000)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bookBalance").value(0))
            .andExpect(jsonPath("$.outstanding.bankCredits").value(20_000))
            .andExpect(jsonPath("$.difference").value(0))
    }

    @Test
    fun `TC-TRE-013-17 a closed month's match holds a void only when the reversal would fall in that month`() {
        clock.setTo(Instant.parse("2026-12-15T18:00:00Z"))
        val c = Company()
        val a = c.manual(30_000, "2026-11-10")
        val november = c.imported(11, listOf(L("2026-11-12", 30_000)), opening = 0)
        val match = c.matched(november, listOf(c.lineId(november, 30_000)), listOf(a to 1))
        c.closed(november, 30_000)

        // The database first, as the owner role (each attempt rolls back): the void as the ledger writes it.
        fun voidSql(date: String): Array<String> {
            val reversal = UUID.randomUUID()
            val user = UUID.randomUUID()
            return arrayOf(
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', 'RV', $YEAR, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', " +
                    "tenant_id, 'RV-$YEAR-000001', 'RV', 'REVERSAL', DATE '$date', (SELECT p.id FROM accounting_period p WHERE " +
                    "p.year = $YEAR AND p.month = extract(month FROM DATE '$date')), 'POSTED', 'GTQ', total, line_count, number, id, " +
                    "now(), '$user', now(), '$user' FROM journal_entry WHERE id = '$a'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, " +
                    "'$reversal', line_no, account_id, credit, debit FROM journal_entry_line WHERE entry_id = '$a'",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', updated_by = '$user', " +
                    "version = version + 1 WHERE id = '$a'",
            )
        }
        val inMonth = TestTenants.ownerAttempt(c.tenant, *voidSql("2026-11-20"))
        assertTrue(inMonth.orEmpty().contains("BR-TRE-013"), inMonth)
        assertNull(TestTenants.ownerAttempt(c.tenant, *voidSql("2026-12-03")), "a reversal after the closed month passes")

        // The application: on its own date, or later in November, refused; in December, voided.
        c.voidEntry(a, null).expectError(409, "TRE_ENTRY_RECONCILED").andExpect(jsonPath("$.params.month").value(11))
        c.voidEntry(a, "2026-11-25").expectError(409, "TRE_ENTRY_RECONCILED")
        assertEquals("POSTED", c.rows("SELECT status FROM journal_entry WHERE id = ?", a).single()["status"])
        c.voidEntry(a, "2026-12-03").andExpect(status().isOk)
        assertEquals("CERRADO", c.status(november))
        assertEquals("ACTIVA", c.rows("SELECT status FROM bank_match WHERE id = ?", match).single()["status"])
        // The match stays valid: November reopens and closes again with it (the close's check, BR-TRE-012, and the database's).
        c.reopen(november).andExpect(status().isOk)
        c
            .close(november, 30_000)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bookBalance").value(30_000))
            .andExpect(jsonPath("$.difference").value(0))
    }
}
