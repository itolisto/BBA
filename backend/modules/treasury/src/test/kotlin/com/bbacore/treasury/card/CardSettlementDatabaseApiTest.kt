package com.bbacore.treasury.card

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * TC-TRE-015-08: the database keeps a settlement and its entry (BR-TRE-014, BR-TRE-015, BR-APR-007, BR-JRN-014), whoever writes
 * them: the checks, the guard, the deferred agreement on both sides, no delete. Each break is a settlement written by hand as the
 * owner role, as the application writes it, with one thing changed; the forge itself passes.
 */
class CardSettlementDatabaseApiTest : CardTestBase() {
    @Test
    fun `TC-TRE-015-08 and TC-TRE-015-13 the database keeps the settlement, its withholding and its entry`() {
        val k = Card()
        val c = k.c
        val t = c.tenant
        val user = UUID.randomUUID()
        k.sales(10_000_000, "2026-11-02")
        val s = c.imported(11, (1..12).map { L("2026-11-04", 1_000L * it, "P$it") }, opening = 0)
        val recorded = k.settled(c.lineId(s, 12_000), 12_000, 0)

        fun counter(type: String): Long =
            (
                c
                    .rows(
                        "SELECT last_value FROM number_sequence WHERE type = ? AND year = 2026",
                        type,
                    ).single()["last_value"] as Number
            ).toLong()

        fun value(v: Any?) = v?.let { "'$it'" } ?: "NULL"

        /**
         * A settlement of [line] (pending, its amount the net) written as the application writes it: its entry IN, its row, its
         * match. [net] replaces the row's net, [receivable] its receivable account, [bankLine] line 1's account, [entryOf] puts the
         * row on another entry, [match] leaves the match out.
         */
        fun forge(
            line: UUID,
            gross: Long,
            fee: Long,
            withheld: Long = 0,
            net: Long = gross - fee - withheld,
            withheldAccount: UUID? = c.account("112020106").takeIf { withheld > 0 },
            withheldLine: UUID? = withheldAccount,
            receivable: UUID = k.receivable,
            bankLine: UUID = c.account("111020101"),
            entryOf: UUID? = null,
            match: Boolean = true,
            savepoint: Boolean = false,
            claim: Boolean = true,
        ): Array<String> {
            val settlement = UUID.randomUUID()
            val entry = UUID.randomUUID()
            val matchId = UUID.randomUUID()
            val amount = (c.rows("SELECT amount FROM bank_statement_line WHERE id = ?", line).single()["amount"] as Number).toLong()
            val lines =
                listOfNotNull(
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                        "VALUES ('$t', '$entry', 1, '$bankLine', $net, 0)",
                    if (fee > 0) {
                        "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                            "VALUES ('$t', '$entry', 2, '${k.feeAccount}', $fee, 0)"
                    } else {
                        null
                    },
                    // Slice 14f: the IVA the processor withheld, after the commission.
                    if (withheld > 0) {
                        "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                            "VALUES ('$t', '$entry', ${if (fee > 0) 3 else 2}, '$withheldLine', $withheld, 0)"
                    } else {
                        null
                    },
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                        "VALUES ('$t', '$entry', ${2 + (if (fee > 0) 1 else 0) + (if (withheld > 0) 1 else 0)}, " +
                        "'${k.receivable}', 0, $gross)",
                )
            val number = "IN-2026-${"%06d".format(counter("IN") + 1)}"
            return listOfNotNull(
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'IN' AND year = 2026",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) " +
                    "VALUES ('$entry', '$t', '$number', 'IN', 'TREASURY', '2026-11-04', " +
                    "(SELECT id FROM accounting_period WHERE year = 2026 AND month = 11), 'POSTED', 'GTQ', $gross, ${lines.size}, " +
                    "'LIQ-F', now(), '$user', now(), '$user', 'CARD_SETTLEMENT', '$settlement', 'MAIN')",
                *lines.toTypedArray(),
                "INSERT INTO card_settlement (id, tenant_id, bank_account_id, settlement_date, processor, processor_reference, gross, " +
                    "fee, net, concept, statement_line_id, receivable_account_id, fee_account_id, vat_withheld, vat_withheld_account_id, " +
                    "entry_id, created_by, updated_by) " +
                    "VALUES ('$settlement', '$t', '${c.bi}', '2026-11-04', 'VisaNet', 'LIQ-F', $gross, $fee, $net, 'Liquidación', " +
                    "'$line', '$receivable', ${value(k.feeAccount.takeIf { fee > 0 })}, $withheld, ${value(withheldAccount)}, " +
                    "'${entryOf ?: entry}', '$user', '$user')",
                // The match's and the line's own guards refuse a match of another (sub)transaction first; with them off (in this
                // transaction only), the settlement's own xmin test is what refuses it.
                if (savepoint) "ALTER TABLE bank_match DISABLE TRIGGER USER" else null,
                if (savepoint) "ALTER TABLE bank_statement_line DISABLE TRIGGER USER" else null,
                if (savepoint) "ALTER TABLE bank_match_item DISABLE TRIGGER USER" else null,
                if (savepoint) "SAVEPOINT earlier" else null,
                if (match) {
                    "INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count, created_by, updated_by) " +
                        "VALUES ('$matchId', '$t', '$s', $amount, 1, 1, '$user', '$user')"
                } else {
                    null
                },
                if (match) {
                    "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) " +
                        "VALUES ('${UUID.randomUUID()}', '$t', '$matchId', '$entry', 1, $amount, '2026-11-04')"
                } else {
                    null
                },
                if (match) "UPDATE bank_statement_line SET status = 'CONCILIADA', match_id = '$matchId' WHERE id = '$line'" else null,
                if (savepoint) "RELEASE SAVEPOINT earlier" else null,
                // Restored in the same transaction, whatever the outcome (a refusal rolls the whole forge back, the ALTERs with it).
                if (savepoint) "ALTER TABLE bank_match ENABLE TRIGGER USER" else null,
                if (savepoint) "ALTER TABLE bank_statement_line ENABLE TRIGGER USER" else null,
                if (savepoint) "ALTER TABLE bank_match_item ENABLE TRIGGER USER" else null,
                // BR-TRE-016 (10a-2): the payout line's claim, as StatementPostings writes it.
                if (claim) {
                    "INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, entry_id) " +
                        "VALUES ('${UUID.randomUUID()}', '$t', '$line', 'CARD_SETTLEMENT', '$settlement', '${entryOf ?: entry}')"
                } else {
                    null
                },
                // The settlement's own check first, so each break names its own cause.
                "SET CONSTRAINTS card_settlement_check_tg IMMEDIATE",
            ).toTypedArray()
        }

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val error = k.owner(*sql)
            assertTrue(error.orEmpty().contains(expect), "expected «$expect», got: $error")
        }

        // The forge is what the application writes: it passes and is kept.
        assertNull(k.owner(*forge(c.lineId(s, 11_000), 11_500, 500)))

        // The checks and the insert guard.
        refused(
            "INSERT INTO card_settlement (id, tenant_id, bank_account_id, settlement_date, processor, processor_reference, gross, fee, " +
                "net, concept, receivable_account_id, entry_id) VALUES ('${UUID.randomUUID()}', '$t', '${c.bi}', '2026-11-04', 'V', " +
                "'R', 10, 0, 10, 'C', '${k.receivable}', '${k.entryOf(recorded)}')",
            expect = "BR-TRE-015", // a settlement without its payout line: the guard, before the NOT NULL
        )
        refused(*forge(c.lineId(s, 10_000), 10_001, 0, net = 10_000), expect = "card_settlement_net_ck")
        refused(*forge(c.lineId(s, 10_000), 10_002, 1), expect = "whose amount is its net (BR-TRE-015)")
        refused(*forge(c.lineId(s, 10_000), 10_000, 0, receivable = c.account("311010101")), expect = "CARD_RECEIVABLES names")
        refused(
            "UPDATE bank_account SET active = false, version = version + 1 WHERE id = '${c.bi}'",
            *forge(c.lineId(s, 10_000), 10_000, 0),
            expect = "active bank account in GTQ",
        )
        // The deferred agreement: its entry its own, line 1 the bank's, matched when recorded.
        refused(*forge(c.lineId(s, 10_000), 10_000, 0, entryOf = c.entryOf(c.movement(3, "2026-11-04"))), expect = "must be its own")
        refused(*forge(c.lineId(s, 10_000), 10_000, 0, bankLine = c.account("111020104")), expect = "debits the net to the bank on line 1")
        refused(*forge(c.lineId(s, 10_000), 10_000, 0, match = false), expect = "matched with its payout line when it is recorded")
        // The match written in another (sub)transaction than the settlement: its xmin is not the settlement's transaction, so it is
        // not the match "made when it is recorded" (the xmin test; owed from 10a stage 2).
        refused(*forge(c.lineId(s, 10_000), 10_000, 0, savepoint = true), expect = "matched with its payout line when it is recorded")
        // A second live settlement of one line.
        refused(*forge(c.lineId(s, 12_000), 12_000, 0), expect = "card_settlement_line_uq")
        // BR-TRE-016: a line that gave a live bank movement (UC-TRE-012) takes no settlement, whoever writes it: since 10a-2 the
        // line's live claim refuses the settlement's at its insert (before, the settlement's guard, by a pairwise check now removed).
        // The movement's match removed first, so the line is pending again and the whole forge reaches the claim.
        val moved = c.lineId(s, 9_000)
        val movedMatch =
            c.treasurer
                .post(
                    "/api/v1/bank-statements/$s/lines/$moved/movement",
                    """{"kind":"DEPOSITO","concept":"Depósito","counterpartAccountId":"${c.account("111020115")}"}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
                .read<String>("$.match.id")
        c.removeMatch(s, UUID.fromString(movedMatch)).andExpect(status().isOk)
        refused(*forge(moved, 9_000, 0), expect = "bank_statement_line_claim_line_uq")
        // A settlement without its line's claim: its agreement refuses it at commit (no document recorded from a line without it).
        refused(*forge(c.lineId(s, 10_000), 10_000, 0, claim = false), expect = "holds its payout line's claim")

        // TC-TRE-015-13 (slice 14f, BR-TRE-014 as revised): the IVA the processor withheld. With no role named, the guard refuses it.
        refused(*forge(c.lineId(s, 8_000), 8_600, 300, withheld = 300), expect = "the account VAT_WITHHELD_RECEIVED names")
        k.role("VAT_WITHHELD_RECEIVED", c.account("112020106"))
        refused(
            *forge(c.lineId(s, 8_000), 8_600, 300, withheld = 300, withheldAccount = c.account("112020101")),
            expect = "the account VAT_WITHHELD_RECEIVED names",
        )
        refused(
            *forge(c.lineId(s, 8_000), 8_600, 300, withheld = 300, withheldAccount = null, withheldLine = c.account("112020106")),
            expect = "card_settlement_vat_withheld_account_ck",
        )
        refused(*forge(c.lineId(s, 10_000), 10_300, 0, withheld = 200, net = 10_000), expect = "card_settlement_net_ck")
        refused(*forge(c.lineId(s, 10_000), 10_000, 0, withheld = 10_000, net = 10_000), expect = "card_settlement_amounts_ck")
        refused(
            *forge(c.lineId(s, 8_000), 8_600, 300, withheld = 300, withheldLine = c.account("112020101")),
            expect = "then the IVA withheld to VAT_WITHHELD_RECEIVED",
        )
        // As the application writes them, with and without a commission, they pass.
        assertNull(k.owner(*forge(c.lineId(s, 8_000), 8_600, 300, withheld = 300)))
        assertNull(k.owner(*forge(c.lineId(s, 7_000), 7_100, 0, withheld = 100)))

        // The update guard: only a void changes it, not by its recorder; no delete.
        refused("UPDATE card_settlement SET gross = gross + 1, version = version + 1 WHERE id = '$recorded'", expect = "the only change is")
        refused(
            "UPDATE card_settlement SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$user', " +
                "updated_at = now(), " +
                "updated_by = '$user', gross = gross + 1, version = version + 1 WHERE id = '$recorded'",
            expect = "a void changes only",
        )
        refused(
            "UPDATE card_settlement SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$user', " +
                "updated_at = now(), updated_by = '$user', vat_withheld = 1, version = version + 1 WHERE id = '$recorded'",
            expect = "a void changes only",
        )
        assertTrue(k.owner("DELETE FROM card_settlement WHERE id = '$recorded'") != null, "no delete")

        // Its entry voided alone (the ledger's void written by hand, the settlement left REGISTRADA): the journal's side refuses it.
        val entry = k.entryOf(recorded)
        val reversal = UUID.randomUUID()

        fun reversalOf(date: String? = null): Array<String> =
            arrayOf(
                if (c.rows("SELECT 1 FROM number_sequence WHERE type = 'RV' AND year = 2026").isEmpty()) {
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'RV', 2026, 1)"
                } else {
                    "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'RV' AND year = 2026"
                },
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, " +
                    "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                    "'RV-2026-${"%06d".format(
                        (
                            c
                                .rows("SELECT last_value FROM number_sequence WHERE type = 'RV' AND year = 2026")
                                .singleOrNull()
                                ?.get("last_value") as Number?
                        )?.toLong()?.plus(1) ?: 1,
                    )}', 'RV', 'REVERSAL', ${date?.let { "DATE '$it'" } ?: "entry_date"}, " +
                    (
                        date?.let { "(SELECT p.id FROM accounting_period p WHERE p.tenant_id = '$t' AND p.year = 2026 AND p.month = 12)" }
                            ?: "period_id"
                    ) +
                    ", 'POSTED', 'GTQ', total, line_count, number, id, now(), '$user', now(), '$user' FROM journal_entry " +
                    "WHERE id = '$entry'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, '$reversal', " +
                    "line_no, account_id, credit, debit FROM journal_entry_line WHERE entry_id = '$entry'",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1 " +
                    "WHERE id = '$entry'",
            )
        refused(*reversalOf(), expect = "posted while registered and voided once annulled")
        // Voided with it but its match left live (the void removes it, UC-TRE-018).
        refused(
            *reversalOf(),
            "UPDATE card_settlement SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$user', " +
                "updated_at = now(), " +
                "updated_by = '$user', version = version + 1 WHERE id = '$recorded'",
            expect = "its void removes the match",
        )
        // Slice 13b (conflict #14): a reversal dated after the month keeps the match only in a CERRADO statement of a month before
        // it. Here November is closed and the reversal dated in December, but the statement is still open: refused as before.
        refused(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '$user', version = version + 1 " +
                "WHERE year = 2026 AND month = 11",
            *reversalOf("2026-12-03"),
            "UPDATE card_settlement SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$user', " +
                "updated_at = now(), updated_by = '$user', version = version + 1 WHERE id = '$recorded'",
            expect = "its void removes the match",
        )
        assertEquals("REGISTRADA", c.rows("SELECT status FROM card_settlement WHERE id = ?", recorded).single()["status"])
    }

    @Test
    fun `TC-TRE-015-08 the migration's backfill gives the claims the application writes`() {
        // V20261127120100__tre_statement_line_claim gives every movement recorded from a line and every settlement its claim from
        // the documents' own columns. Its two SELECTs, run here over documents the application recorded (a live and a voided one of
        // each kind), answer exactly the claims the application wrote for them (the migration ran over an empty database here).
        val k = Card()
        val c = k.c
        k.sales(100_000, "2026-11-02")
        val s =
            c.imported(
                11,
                listOf(L("2026-11-04", 9_000), L("2026-11-04", 8_000), L("2026-11-04", 7_000), L("2026-11-04", 6_000)),
                opening = 0,
            )
        val live = k.settled(c.lineId(s, 9_000), 9_000, 0)
        val voided = k.settled(c.lineId(s, 8_000), 8_000, 0)
        k.void(voided).andExpect(status().isOk)
        val counterpart = c.account("111020115")
        for (amount in listOf(7_000L, 6_000L)) {
            // One reference per deposit: the registry refuses a second live DEP-B on the account (BR-TRE-018).
            val deposit =
                """{"kind":"DEPOSITO","concept":"Depósito","bankReference":"DEP-B$amount","counterpartAccountId":"$counterpart"}"""
            c.treasurer
                .post(
                    "/api/v1/bank-statements/$s/lines/${c.lineId(s, amount)}/movement",
                    deposit,
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
        }
        val undone = c.rows("SELECT id FROM bank_movement WHERE amount = 6000").single()["id"] as UUID
        c.manager
            .post("/api/v1/bank-movements/$undone/void", """{"reason":"Duplicado"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        val columns = "statement_line_id, document_type, document_id, entry_id, status, released_at IS NOT NULL AS released"
        val backfill =
            c.rows(
                "SELECT $columns FROM (" +
                    "SELECT m.statement_line_id, 'BANK_MOVEMENT' AS document_type, m.id AS document_id, m.entry_id, " +
                    "CASE m.status WHEN 'REGISTRADO' THEN 'ACTIVA' ELSE 'LIBERADA' END AS status, " +
                    "CASE m.status WHEN 'REGISTRADO' THEN NULL ELSE m.voided_at END AS released_at " +
                    "FROM bank_movement m WHERE m.statement_line_id IS NOT NULL " +
                    "UNION ALL SELECT x.statement_line_id, 'CARD_SETTLEMENT', x.id, x.entry_id, " +
                    "CASE x.status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END, " +
                    "CASE x.status WHEN 'REGISTRADA' THEN NULL ELSE x.voided_at END FROM card_settlement x) b " +
                    "ORDER BY document_id",
            )
        val written = c.rows("SELECT $columns FROM bank_statement_line_claim ORDER BY document_id")
        assertEquals(4, written.size)
        assertEquals(written, backfill)
        assertEquals(setOf(live, voided), written.filter { it["document_type"] == "CARD_SETTLEMENT" }.map { it["document_id"] }.toSet())
    }
}
