package com.bbacore.treasury.card

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * UC-TRE-018: Void a card settlement (BR-TRE-014, BR-TRE-013, BR-APR-007). Since the caller's decision of 2026-11-26 the void also
 * removes the live match of its entry's bank line in an open statement (departure recorded in UC-TRE-018), so the line is pending
 * again and the month can close with it outstanding.
 */
class CardSettlementVoidApiTest : CardTestBase() {
    /** A settlement of [gross] less [fee] recorded by the treasurer from a November payout line; answers it and its statement. */
    private fun Card.recorded(
        gross: Long = 1_250_000,
        fee: Long = 43_750,
        by: TestClient = c.treasurer,
    ): Pair<UUID, UUID> {
        sales(gross, "2026-11-02")
        val s = c.imported(11, listOf(L("2026-11-04", gross - fee, "LIQ-1")), opening = 0)
        return settled(c.lineId(s, gross - fee), gross, fee, by = by) to s
    }

    private fun counter(
        c: Company,
        type: String,
    ): Long? =
        c
            .rows("SELECT last_value FROM number_sequence WHERE type = ? AND year = 2026", type)
            .singleOrNull()
            ?.get("last_value")
            ?.let { (it as Number).toLong() }

    @Test
    fun `TC-TRE-018-02 void and its reversal`() {
        val k = Card()
        val c = k.c
        val (id, s) = k.recorded()
        val balance = k.receivableBalance()
        val statementVersion = c.version(s)
        val line = c.lines(s).single()["id"] as UUID
        k
            .void(id, version = 1)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("ANULADA"))
            .andExpect(jsonPath("$.voidReason").value("Registrada por error"))
            .andExpect(jsonPath("$.entry.status").value("VOIDED"))
            .andExpect(jsonPath("$.reversal.number").exists())
            .andExpect(jsonPath("$.voidedBy").exists())
            .andExpect(jsonPath("$.match").value(null as Any?))
        val entry = k.entryOf(id)
        val reversal = c.rows("SELECT id, type, entry_date::text AS d FROM journal_entry WHERE reversal_of = ?", entry).single()
        assertEquals("RV", reversal["type"])
        assertEquals("2026-11-04", reversal["d"])
        assertEquals(
            c.rows("SELECT line_no, account_id, debit, credit FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no", entry).map {
                listOf(it["line_no"], it["account_id"], it["credit"], it["debit"])
            },
            c
                .rows(
                    "SELECT line_no, account_id, debit, credit FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no",
                    reversal["id"],
                ).map {
                    listOf(it["line_no"], it["account_id"], it["debit"], it["credit"])
                },
            "the reversal mirrors the three lines",
        )
        assertEquals(balance + 1_250_000, k.receivableBalance())
        // The void removed its match (the caller's decision): the line is pending again, the statement's version one higher.
        assertEquals("PENDIENTE", c.rows("SELECT status FROM bank_statement_line WHERE id = ?", line).single()["status"])
        assertEquals(0, c.rows("SELECT 1 FROM bank_match_item WHERE entry_id = ? AND active", entry).size)
        assertEquals(statementVersion + 1, c.version(s))
        val removed = auditEvents(c.tenant, "bank_match.remove").single()
        assertTrue(removed.after!!.contains("Registrada por error"), removed.after)
        val voided = auditEvents(c.tenant, "card_settlement.void").single()
        assertTrue(voided.after!!.contains("RV-2026-"), voided.after)
        assertTrue(auditEvents(c.tenant, "journal_entry.void").any { it.entityId == entry })
        assertTrue(auditEvents(c.tenant, "journal_entry.post").any { it.entityId == reversal["id"] })
        // A corrected settlement can be recorded from the line again (one live settlement per line).
        k.sales(1_250_000, "2026-11-02")
        k.settled(line, 1_250_000, 43_750)
    }

    @Test
    fun `TC-TRE-018-03 the recorder, the state, the period`() {
        val k = Card()
        val c = k.c
        val (mine, _) = k.recorded(by = k.admin)
        k
            .void(mine, by = k.admin)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("CARD_SETTLEMENT"))
        val aj = counter(c, "RV")
        k.void(mine).andExpect(status().isOk)
        assertEquals((aj ?: 0) + 1, counter(c, "RV"), "one reversal number")
        k
            .void(mine)
            .expectError(409, "TRE_CARD_SETTLEMENT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("ANULADA"))
        // In a closed period (slice 13b, BR-JRN-019): refused only while the current month (November) is closed too; then reversed
        // today in November, the entry staying in October.
        val bac = Card()
        bac.sales(10_000, "2026-10-02")
        val october = bac.c.imported(10, listOf(L("2026-10-05", 10_000)), opening = 0)
        val old = bac.settled(bac.c.lineId(october, 10_000), 10_000, 0, date = "2026-10-05")

        fun close(month: Int) =
            bac.c.owner(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                    "version = version + 1 WHERE id = '${bac.c.periods.getValue(month)}'",
            )
        close(10)
        close(11)
        val before = counter(bac.c, "RV")
        bac.void(old).expectError(409, "JRN_PERIOD_CLOSED").andExpect(jsonPath("$.params.month").value(11))
        assertEquals(before, counter(bac.c, "RV"), "no number taken")
        assertEquals("REGISTRADA", bac.c.rows("SELECT status FROM card_settlement WHERE id = ?", old).single()["status"])
        bac.c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
                "WHERE id = '${bac.c.periods.getValue(11)}'",
        )
        bac.void(old).andExpect(status().isOk)
        val reversal =
            bac.c
                .rows("SELECT entry_date::text AS d FROM journal_entry WHERE reversal_of = ?", bac.entryOf(old))
                .single()["d"]
        assertEquals("2026-11-26", reversal)
        // Two voids at once: one voids it, the other finds it voided or its version gone; one reversal.
        val twice = Card()
        val (id, _) = twice.recorded()
        val second = signedIn(twice.tenant, "bank.read", "bank_movement.void")
        val codes = race({ twice.void(id, version = 1) }, { twice.void(id, version = 1, by = second) })
        assertEquals(200, codes.min(), codes.toString())
        assertTrue(codes.max() in setOf(409, 412), codes.toString())
        assertEquals(1, twice.c.rows("SELECT 1 FROM journal_entry WHERE reversal_of = ?", twice.entryOf(id)).size)
        // The database refuses a void by its recorder too (the settlement's guard).
        val (third, _) = k.recordedAgain()
        val refused =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE card_settlement SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = created_by, " +
                    "updated_at = now(), updated_by = created_by, version = version + 1 WHERE id = '$third'",
            )
        assertTrue(refused.orEmpty().contains("BR-APR-007"), refused)
    }

    /** Another settlement of the same company, from a line appended to its November statement. */
    private fun Card.recordedAgain(): Pair<UUID, UUID> {
        sales(5_000, "2026-11-02")
        val s = c.rows("SELECT id FROM bank_statement WHERE month = 11 AND bank_account_id = ?", c.bi).single()["id"] as UUID
        c.import(c.importBody(11, listOf(L("2026-11-06", 5_000, "LIQ-2")))).andExpect(status().isOk)
        return settled(c.lineId(s, 5_000), 5_000, 0, date = "2026-11-06") to s
    }

    @Test
    fun `TC-TRE-018-04 reconciled`() {
        val k = Card()
        val c = k.c
        val (id, s) = k.recorded()
        c.closed(s, 1_206_250)
        val entry = k.entryOf(id)
        val aj = counter(c, "RV")
        k
            .void(id)
            .expectError(409, "TRE_ENTRY_RECONCILED")
            .andExpect(jsonPath("$.params.bankAccountId").value(c.bi.toString()))
            .andExpect(jsonPath("$.params.statementId").value(s.toString()))
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(11))
        // A voider without bank.read is told the month only (the user's rule "bank detail only with bank.read", fix round of 10a).
        k
            .void(id, by = signedIn(c.tenant, "bank_movement.void"))
            .expectError(409, "TRE_ENTRY_RECONCILED")
            .andExpect(jsonPath("$.params.bankAccountId").doesNotExist())
            .andExpect(jsonPath("$.params.statementId").doesNotExist())
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(11))
        assertEquals(aj, counter(c, "RV"), "no number taken")
        assertEquals("REGISTRADA", c.rows("SELECT status FROM card_settlement WHERE id = ?", id).single()["status"])
        assertEquals("POSTED", c.rows("SELECT status FROM journal_entry WHERE id = ?", entry).single()["status"])
        assertEquals(1, c.rows("SELECT 1 FROM bank_match_item WHERE entry_id = ? AND active", entry).size, "the match stays")
        // Reopened by another person: the void proceeds and removes the match; November then closes with the payout outstanding.
        c.reopen(s).andExpect(status().isOk)
        k.void(id).andExpect(status().isOk)
        assertEquals(0, c.rows("SELECT 1 FROM bank_match_item WHERE entry_id = ? AND active", entry).size)
        c
            .close(s, 1_206_250)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.outstanding.bankCredits").value(1_206_250))
            .andExpect(jsonPath("$.bookBalance").value(0))
    }

    @Test
    fun `TC-TRE-018-05 body, versions, isolation, permission`() {
        val a = Card()
        val b = Card()
        val (id, _) = a.recorded()
        a
            .void(
                id,
                reason = null,
            ).expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(listOf("reason" to "REQUIRED"), it.fieldErrors()) }
        a.void(id, reason = "x".repeat(501)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("reason" to "TOO_LONG"), it.fieldErrors())
        }
        a.void(id, version = 2).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        a.void(id, version = null).expectError(428, "VERSION_REQUIRED")
        b.void(id, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        a
            .void(id, by = a.c.treasurer)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank_movement.void"))
        assertEquals(1L, a.version(id))
    }

    @Test
    fun `TC-TRE-018-02 a void after the roles were pointed elsewhere`() {
        // The entry is compared with the accounts the roles named at the record (stored on the settlement), not with today's.
        val k = Card()
        val c = k.c
        val (id, _) = k.recorded()
        k.role("CARD_FEES", k.companyAccount("613010109", "Otras comisiones por tarjetas"))
        k.role("CARD_RECEIVABLES", c.account("112010102"))
        k.void(id).andExpect(status().isOk)
    }

    @Test
    fun `TC-TRE-018-03 a void and the close at once`() {
        repeat(4) {
            val k = Card()
            val c = k.c
            val (id, s) = k.recorded()
            val version = c.version(s)
            val codes = race({ c.close(s, 1_206_250, version = version) }, { k.void(id, version = 1) })
            val (close, void) = codes
            // The close first: the void meets the closed reconciliation. The void first: it removed the match (the statement's
            // version moved), so the close is stale.
            assertTrue((close == 200 && void == 409) || (void == 200 && close == 412), "close $close, void $void")
            val closed = c.status(s) == "CERRADO"
            val voided = c.rows("SELECT status FROM card_settlement WHERE id = ?", id).single()["status"] == "ANULADA"
            assertTrue(closed != voided, "never both")
            if (void == 409) assertTrue(c.rows("SELECT 1 FROM card_settlement WHERE id = ? AND status = 'REGISTRADA'", id).size == 1)
        }
    }

    @Test
    fun `TC-TRE-018-03 a void and the removal of its match at once`() {
        repeat(4) {
            val k = Card()
            val c = k.c
            val (id, s) = k.recorded()
            val match = c.rows("SELECT match_id FROM bank_statement_line WHERE statement_id = ?", s).single()["match_id"] as UUID
            val (removal, void) = race({ c.removeMatch(s, match) }, { k.void(id, version = 1) })
            assertEquals(200, void, "the void tolerates a match removed meanwhile")
            assertTrue(removal in setOf(200, 409), "removal $removal")
            assertEquals(0, c.rows("SELECT 1 FROM bank_match_item WHERE entry_id = ? AND active", k.entryOf(id)).size)
        }
    }

    @Test
    fun `TC-TRE-015-05 a settlement and the removal of its line's match at once`() {
        repeat(4) {
            val k = Card()
            val c = k.c
            k.sales(50_000, "2026-11-02")
            val s = c.imported(11, listOf(L("2026-11-04", 7_000, "LIQ-9")), opening = 0)
            val line = c.lineId(s, 7_000)
            val match = c.matched(s, listOf(line), listOf(c.entryOf(c.movement(7_000, "2026-11-04")) to 1))
            val (removal, settlement) = race({ c.removeMatch(s, match) }, { k.settle(k.body(line, 7_000, 0)) })
            assertEquals(200, removal)
            assertTrue(settlement in setOf(201, 409), "settlement $settlement")
            val live = c.rows("SELECT 1 FROM card_settlement WHERE statement_line_id = ?", line).size
            assertEquals(if (settlement == 201) 1 else 0, live)
        }
    }

    /** Two requests at the same moment; answers their statuses in the order given. */
    private fun race(
        first: () -> ResultActions,
        second: () -> ResultActions,
    ): List<Int> {
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val tasks =
            listOf(first, second).map { call ->
                pool.submit<Int> {
                    start.await()
                    call().andReturn().response.status
                }
            }
        start.countDown()
        val codes = tasks.map { it.get(60, TimeUnit.SECONDS) }
        pool.shutdown()
        return codes
    }
}
