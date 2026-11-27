package com.bbacore.integrations.rec

import com.bbacore.integrations.pos.Corrections
import com.bbacore.integrations.sal.Returns
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-TRE-011 A5 with the document chains of `sales` (BR-TRE-011 as revised, the user's decision of 2026-11-27): a match of book items
 * alone is free within one chain, a cash deposit and its corrections or a receipt and its cheque's returns (`treasury.api.BookItemChains`,
 * implemented by `sales`); any other set needs `bank.approve`. The treasurer here holds `bank.reconcile` and not `bank.approve`, as
 * TESORERIA is seeded. The clock is noon of 2026-11-26 in Guatemala, so the month reconciled is November.
 */
class MatchChainApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private inner class Chains(
        val c: SalesCompany = company(),
    ) {
        val k = Corrections(till(c), { permissions -> signedIn(c.tenant, *permissions) })
        val r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }

        /** TESORERIA: bank.reconcile without bank.approve. */
        val treasurer: TestClient get() = k.reconciler

        /** ADMIN as seeded for the reconciliation: bank.reconcile and bank.approve. */
        val approver: TestClient by lazy { signedIn(c.tenant, "bank.read", "bank.reconcile", "bank.approve") }

        private val bankLedger: UUID by lazy {
            c.query("SELECT ledger_account_id FROM bank_account WHERE id = ?", c.bank).single()["ledger_account_id"] as UUID
        }

        /** The entry of [type]'s document [id] and the number of its line on the bank's ledger account. */
        fun bankItem(
            type: String,
            id: Any,
        ): Pair<UUID, Int> {
            val entry = k.entryOf(type, id)["id"] as UUID
            val line =
                c
                    .query("SELECT line_no FROM journal_entry_line WHERE entry_id = ? AND account_id = ?", entry, bankLedger)
                    .single()["line_no"] as Number
            return entry to line.toInt()
        }

        /** A closed session's deposit of [amount] and its shortage of all of it, both items: (deposit's, correction's). */
        fun depositAndShortage(amount: Long = 100_000): Pair<Pair<UUID, Int>, Pair<UUID, Int>> {
            val (session, deposit) = k.closedWithDeposit(amount)
            val correction = k.corrected(session, deposit, k.body("FALTANTE", amount))
            return bankItem("CASH_DEPOSIT", deposit) to bankItem("CASH_DEPOSIT_CORRECTION", correction)
        }

        /** A cheque receipt of [amount] and its return, both items: (receipt's, return's), and the receipt's id. */
        fun chequeAndReturn(amount: Long = 50_000): Triple<Pair<UUID, Int>, Pair<UUID, Int>, String> {
            val receipt = r.cheque(listOf(r.sale(amount) to amount))
            r.returned(receipt)
            val returned = c.query("SELECT id FROM receipt_return WHERE receipt_id = ?::uuid", receipt).single()["id"] as UUID
            return Triple(bankItem("RECEIPT", receipt), bankItem("RECEIPT_RETURN", returned), receipt)
        }

        fun match(
            statement: UUID,
            items: List<Pair<UUID, Int>>,
            by: TestClient = treasurer,
        ): ResultActions =
            by.post(
                "/api/v1/bank-statements/$statement/matches",
                """{"lineIds":[],"items":[${items.joinToString(",") { """{"entryId":"${it.first}","lineNo":${it.second}}""" }}]}""",
                key(),
            )

        fun matchCount(statement: UUID): Int = c.query("SELECT 1 FROM bank_match WHERE statement_id = ?", statement).size

        fun lastAudit(): String = auditEvents(c.tenant, "bank_match.create").last().after!!
    }

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    @Test
    fun `TC-TRE-011-15 a deposit and its corrections are one chain`() {
        val x = Chains()
        val (deposit, shortage) = x.depositAndShortage()
        val s = x.k.statement(listOf(day(26) to 5L))
        // The book items carry the chain's head: the deposit, for itself and its correction.
        val items = x.treasurer.get("/api/v1/bank-statements/$s/book-items").andExpect(status().isOk)
        for (item in listOf(deposit, shortage)) {
            val shown = items.read<List<Map<String, Any?>>>("$.items[?(@.entryId=='${item.first}')]").single()
            assertEquals("CASH_DEPOSIT", (shown["chain"] as Map<*, *>)["type"], shown.toString())
        }
        x
            .match(s, listOf(deposit, shortage))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.total").value(0))
        assertTrue(x.lastAudit().contains("\"bookItemsAlone\": \"CHAIN\""), x.lastAudit())
        // Corrections of one deposit among themselves: an overage and a shortage of the same amount (the deposit left out).
        val (session, second) = x.k.closedWithDeposit(80_000)
        val over = x.k.corrected(session, second, x.k.body("SOBRANTE", 3_000))
        val under = x.k.corrected(session, second, x.k.body("FALTANTE", 3_000))
        x
            .match(s, listOf(x.bankItem("CASH_DEPOSIT_CORRECTION", over), x.bankItem("CASH_DEPOSIT_CORRECTION", under)))
            .andExpect(status().isCreated)
        assertTrue(x.lastAudit().contains("\"bookItemsAlone\": \"CHAIN\""), x.lastAudit())
        // The report lists both matches apart, signed, out of the four groups.
        val report =
            x.treasurer
                .get("/api/v1/reports/bank-reconciliation", "bankAccountId" to x.c.bank.toString(), "year" to "2026", "month" to "11")
                .andExpect(status().isOk)
        assertEquals(2, report.read<List<Any>>("$.offsetMatches").size)
        assertEquals(
            listOf(100_000, -100_000),
            report.read<List<Number>>("$.offsetMatches[0].items[*].amount").map { it.toInt() },
        )
    }

    @Test
    fun `TC-TRE-011-16 a receipt and its return are one chain`() {
        val x = Chains()
        val (receipt, returned, id) = x.chequeAndReturn()
        val s = x.r.statement(listOf(day(26) to 5L))
        val items = x.treasurer.get("/api/v1/bank-statements/$s/book-items").andExpect(status().isOk)
        for (item in listOf(receipt, returned)) {
            val shown = items.read<List<Map<String, Any?>>>("$.items[?(@.entryId=='${item.first}')]").single()
            assertEquals(mapOf("type" to "RECEIPT", "id" to id), shown["chain"], shown.toString())
        }
        x
            .match(s, listOf(receipt, returned))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.total").value(0))
        assertTrue(x.lastAudit().contains("\"bookItemsAlone\": \"CHAIN\""), x.lastAudit())
    }

    @Test
    fun `TC-TRE-011-17 two chains, or a chain and an unrelated item, need bank_approve`() {
        val x = Chains()
        val (deposit, shortage) = x.depositAndShortage(100_000)
        val (receipt, returned, _) = x.chequeAndReturn(50_000)
        val s = x.k.statement(listOf(day(26) to 5L))
        // Each pair is its own chain; the four together are not one.
        val four = listOf(deposit, shortage, receipt, returned)
        x
            .match(s, four)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.approve"))
        // A chain's items and a pair of bank movements that add up to zero: the movements are no chain.
        val inflow = x.r.bookItem(7_000, day(26)) as UUID
        val outflow = x.k.entryOf("BANK_MOVEMENT", debitNote(x, 7_000))["id"] as UUID
        val mixed = listOf(deposit, shortage, inflow to 1, outflow to 1)
        x
            .match(s, mixed)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.approve"))
        assertEquals(0, x.matchCount(s), "nothing written by the refusals")
        // The approver (bank.approve and bank.reconcile) makes it; the audit says so.
        x.match(s, mixed, by = x.approver).andExpect(status().isCreated)
        assertTrue(x.lastAudit().contains("\"bookItemsAlone\": \"APPROVER\""), x.lastAudit())
        // The receipt's chain alone stays free.
        x.match(s, listOf(receipt, returned)).andExpect(status().isCreated)
        assertTrue(x.lastAudit().contains("\"bookItemsAlone\": \"CHAIN\""), x.lastAudit())
    }

    /** A bank debit note of [amount] on the company's bank account, recorded by the treasurer of the returns; its id. */
    private fun debitNote(
        x: Chains,
        amount: Long,
    ): String {
        val body =
            """{"kind":"NOTA_DEBITO_BANCARIA","bankAccountId":"${x.c.bank}","date":"${day(26)}","amount":$amount,""" +
                """"bankReference":"ND-$amount","concept":"Cargo","counterpartAccountId":"${x.c.account("613010103")}"}"""
        return x.r.treasurer
            .post("/api/v1/bank-movements", body, key())
            .andExpect(status().isCreated)
            .read("$.id")
    }
}
