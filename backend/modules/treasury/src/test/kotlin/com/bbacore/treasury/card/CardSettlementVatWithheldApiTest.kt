package com.bbacore.treasury.card

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 14f stage 2 (BR-TRE-014 as revised, BR-SAL-035; c-50 a provisional): the IVA a card processor withholds from a payout,
 * debited to the account the role VAT_WITHHELD_RECEIVED names, after the commission.
 */
class CardSettlementVatWithheldApiTest : CardTestBase() {
    private fun lines(
        k: Card,
        entry: UUID,
    ): List<List<Any?>> =
        k.c
            .rows("SELECT line_no, account_id, debit, credit FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no", entry)
            .map { listOf(it["line_no"], it["account_id"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) }

    @Test
    fun `TC-TRE-015-11 a settlement with the IVA withheld`() {
        val k = Card()
        val c = k.c
        k.sales(2_000_000, "2026-11-02")
        // 15 % of the IVA inside Q12,500.00 (133 929 cents) is 20 089; the bank received the gross less the fee less it.
        val s = c.imported(11, listOf(L("2026-11-04", 1_186_161, "LIQ-0040"), L("2026-11-04", 49_000, "LIQ-0041")), opening = 0)
        // E6: the role names no account yet.
        k
            .settle(k.body(c.lineId(s, 1_186_161), 1_250_000, 43_750, extra = ""","vatWithheld":20089"""))
            .expectError(422, "TRE_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("VAT_WITHHELD_RECEIVED"))
        val vat = c.account("112020106")
        k.role("VAT_WITHHELD_RECEIVED", vat)
        val result =
            k
                .settle(k.body(c.lineId(s, 1_186_161), 1_250_000, 43_750, extra = ""","vatWithheld":20089"""))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.net").value(1_186_161))
                .andExpect(jsonPath("$.vatWithheld").value(20_089))
        val id = UUID.fromString(result.read("$.id"))
        assertEquals(
            listOf(
                listOf(1, c.account("111020101"), 1_186_161L, 0L),
                listOf(2, k.feeAccount, 43_750L, 0L),
                listOf(3, vat, 20_089L, 0L),
                listOf(4, k.receivable, 0L, 1_250_000L),
            ),
            lines(k, k.entryOf(id)),
        )
        assertEquals(
            listOf(20_089L, vat),
            c.rows("SELECT vat_withheld, vat_withheld_account_id FROM card_settlement WHERE id = ?", id).single().let {
                listOf((it["vat_withheld"] as Number).toLong(), it["vat_withheld_account_id"])
            },
        )
        val created = auditEvents(c.tenant, "card_settlement.create").single()
        assertTrue(created.after!!.contains("\"vatWithheld\": 20089"), created.after)
        k.get(id).andExpect(jsonPath("$.vatWithheld").value(20_089))
        // No commission: the withholding is line 2. A null withholding is 0 (the third line's settlement below).
        val second = k.settled(c.lineId(s, 49_000), 50_000, 0, extra = ""","vatWithheld":1000""")
        assertEquals(
            listOf(listOf(1, c.account("111020101"), 49_000L, 0L), listOf(2, vat, 1_000L, 0L), listOf(3, k.receivable, 0L, 50_000L)),
            lines(k, k.entryOf(second)),
        )
        assertEquals(2_000_000L - 1_300_000L, k.receivableBalance(), "the receivable falls by the gross")
    }

    @Test
    fun `TC-TRE-015-12 what the withholding refuses (E2, E10)`() {
        val k = Card()
        val c = k.c
        k.sales(1_000_000, "2026-11-02")
        k.role("VAT_WITHHELD_RECEIVED", c.account("112020106"))
        val s = c.imported(11, listOf(L("2026-11-04", 10_000, "LIQ-0050")), opening = 0)
        val line = c.lineId(s, 10_000)
        k
            .settle(k.body(line, 10_000, 500, extra = ""","vatWithheld":9500"""))
            .expectError(422, "TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH")
            .andExpect(jsonPath("$.params.max").value(9_499))
            .andExpect(jsonPath("$.params.vatWithheld").value(9_500))
        k
            .settle(k.body(line, 10_000, 0, extra = ""","vatWithheld":-1"""))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("vatWithheld"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        k
            .settle(k.body(line, 10_000, 0, extra = ""","vatWithheld":"x""""))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        // The net must still be the payout line's amount (E8).
        k
            .settle(k.body(line, 10_000, 0, extra = ""","vatWithheld":100"""))
            .expectError(422, "TRE_LINE_AMOUNT_MISMATCH")
            .andExpect(jsonPath("$.params.amount").value(9_900))
        assertEquals(0, c.rows("SELECT 1 FROM card_settlement").size, "nothing saved by the refusals")
        // A null withholding is none.
        k
            .settle(k.body(line, 10_000, 0, extra = ""","vatWithheld":null"""))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.vatWithheld").value(0))
    }

    @Test
    fun `TC-TRE-018-06 a void mirrors the withholding`() {
        val k = Card()
        val c = k.c
        k.sales(100_000, "2026-11-02")
        k.role("VAT_WITHHELD_RECEIVED", c.account("112020106"))
        val s = c.imported(11, listOf(L("2026-11-04", 95_000, "LIQ-0060")), opening = 0)
        val id = k.settled(c.lineId(s, 95_000), 100_000, 3_000, extra = ""","vatWithheld":2000""")
        val balance = k.receivableBalance()
        k.void(id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADA"))
        val entry = k.entryOf(id)
        val reversal = c.rows("SELECT id FROM journal_entry WHERE reversal_of = ?", entry).single()["id"] as UUID
        assertEquals(lines(k, entry).map { listOf(it[0], it[1], it[3], it[2]) }, lines(k, reversal), "the reversal mirrors the four lines")
        assertEquals(balance + 100_000, k.receivableBalance())
    }
}
