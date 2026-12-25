package com.bbacore.integrations.rec

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.sal.CASH_SESSIONS
import com.bbacore.integrations.sal.RECEIPTS
import com.bbacore.integrations.sal.body
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.long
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
 * The bank reconciliation with the documents of `purchasing` and `sales` (UseCase-TRE.md, "Where these tests live"): TC-TRE-011-02,
 * TC-TRE-011-07, TC-TRE-013-04, TC-TRE-013-09, TC-TRE-013-10, TC-TRE-013-18, TC-TRE-021-01 and TC-TRE-022-02. They run here, the
 * lowest module above both, as the cash sessions' tests do. The clock is fixed at noon of 2026-11-26 in Guatemala, so the month
 * reconciled is November (TC-TRE-013-18 moves it to December).
 */
class ReconciliationDocumentsApiTest : BankDocumentsTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    @Test
    fun `TC-TRE-011-02 each kind of book item`() {
        val b = Bank()
        val c = b.c
        val movement = b.entryOf("BANK_MOVEMENT", b.movement(11_000, b.day(20)))
        val payment = b.payment(22_000, "123456")
        val sale = b.bankSale(33_000, b.c.finalConsumer)
        val receipt = b.receipt(44_000)
        val session = b.till.opened()
        b.till.sold(55_000)
        val deposit = b.till.depositedLegacy(session, 55_000)
        val manual = b.manual(66_000, b.day(21))
        // Stage 2: a card sale at the counter, settled by its processor (UC-TRE-015, matched when recorded).
        val card = b.till.sold(77_000, kind = "CARD")
        val cardTotal =
            c.accountant
                .get("/api/v1/sales/$card")
                .read<Number>("$.total")
                .toLong()
        val s = b.import(listOf(11_000L, -22_000L, 33_000L, 44_000L, 55_000L, 66_000L, cardTotal).map { b.day(26) to it })
        val entries =
            listOf(
                11_000L to movement,
                -22_000L to b.entryOf("SUPPLIER_PAYMENT", payment),
                33_000L to b.entryOf("SALE", sale),
                44_000L to b.entryOf("RECEIPT", receipt),
                55_000L to b.entryOf("CASH_DEPOSIT", deposit),
                66_000L to manual,
            )
        entries.forEach { (amount, entry) -> b.matched(s, amount, entry) }
        b.reconciler
            .post(
                "/api/v1/card-settlements",
                """{"statementLineId":"${b.lineId(s, cardTotal)}","bankAccountId":"${c.bank}","date":"${b.day(26)}",""" +
                    """"processor":"VisaNet","processorReference":"LIQ-1","gross":$cardTotal,"fee":0,"concept":"Liquidación"}""",
                key(),
            ).andExpect(status().isCreated)
        assertEquals(0, c.query("SELECT 1 FROM bank_statement_line WHERE statement_id = ? AND status = 'PENDIENTE'", s).size)
        val items = b.reconciler.get("/api/v1/bank-statements/$s/book-items", "matched" to "true")
        val byAmount = items.read<List<Map<String, Any?>>>("$.items").associateBy { (it["amount"] as Number).toLong() }
        assertEquals("BANK_MOVEMENT", (byAmount.getValue(11_000)["document"] as Map<*, *>)["type"])
        assertEquals("SUPPLIER_PAYMENT", (byAmount.getValue(-22_000)["document"] as Map<*, *>)["type"])
        assertEquals("123456", byAmount.getValue(-22_000)["bankReference"])
        assertEquals("Distribuidora La Fe, S.A.", byAmount.getValue(-22_000)["party"])
        assertEquals("SALE", (byAmount.getValue(33_000)["document"] as Map<*, *>)["type"])
        // Slice 15b (BR-POS-011): a bank-received sale shows its transfer's reference.
        assertEquals("TRF-15B", byAmount.getValue(33_000)["bankReference"])
        assertEquals("RECEIPT", (byAmount.getValue(44_000)["document"] as Map<*, *>)["type"])
        assertTrue((byAmount.getValue(44_000)["bankReference"] as String).startsWith("TRF-"))
        assertEquals("CASH_DEPOSIT", (byAmount.getValue(55_000)["document"] as Map<*, *>)["type"])
        assertTrue((byAmount.getValue(55_000)["bankReference"] as String).startsWith("BOL-"))
        assertEquals(null, byAmount.getValue(66_000)["document"])
        assertEquals("CARD_SETTLEMENT", (byAmount.getValue(cardTotal)["document"] as Map<*, *>)["type"])
        assertTrue(byAmount.values.all { it["match"] != null })
        assertEquals(7, auditEvents(c.tenant, "bank_match.create").size)
    }

    @Test
    fun `TC-TRE-021-01 what is a book item`() {
        val b = Bank()
        val c = b.c
        b.movement(1_000, b.day(3))
        val voided = b.movement(2_000, b.day(4))
        b.approver.post("/api/v1/bank-movements/$voided/void", """{"reason":"Error"}""", ifMatch(1)).andExpect(status().isOk)
        b.payment(3_000, "777001")
        b.receipt(4_000)
        val session = b.till.opened()
        b.till.sold(5_000)
        b.till.depositedLegacy(session, 5_000)
        b.manual(6_000, b.day(5))
        b.movement(7_000, LocalDate.of(2026, 12, 1)) // after the month end
        b.manual(8_000, b.day(6)).also { /* the other side, 311010101, is another account's line */ }
        val s = b.import(listOf(b.day(26) to 1L))
        val items = b.reconciler.get("/api/v1/bank-statements/$s/book-items", "size" to "50").read<List<Map<String, Any?>>>("$.items")
        assertEquals(
            listOf(1_000L, -3_000L, 4_000L, 5_000L, 6_000L, 8_000L).sorted(),
            items.map { (it["amount"] as Number).toLong() }.sorted(),
        )
        val payment = items.single { (it["amount"] as Number).toLong() == -3_000L }
        assertEquals("777001", payment["bankReference"])
        assertEquals("Distribuidora La Fe, S.A.", payment["party"])
        assertTrue((items.single { (it["amount"] as Number).toLong() == 4_000L }["party"] as String).isNotBlank())
        assertEquals(null, items.single { (it["amount"] as Number).toLong() == 6_000L }["document"])
        assertTrue(c.query("SELECT 1 FROM journal_entry WHERE status = 'VOIDED'").isNotEmpty())
    }

    @Test
    fun `TC-TRE-022-02 what is proposed`() {
        val b = Bank()
        b.payment(849_600, "123", date = b.day(2))
        b.receipt(100_000)
        b.movement(50_000, b.day(1))
        b.movement(50_000, LocalDate.of(2026, 6, 1))
        b.movement(70_000, b.day(28))
        val s =
            b.import(
                listOf(b.day(5) to -849_600L, b.day(26) to 100_000L, b.day(26) to 100_000L, b.day(20) to 50_000L, b.day(20) to 70_000L),
                references = listOf("000123", null, null, null, null),
            )
        val before = b.statementVersion(s)
        val answer = b.reconciler.get("/api/v1/bank-statements/$s/suggestions").andExpect(status().isOk)
        val pairs = answer.read<List<Map<String, Any?>>>("$.items")
        assertEquals(2, pairs.size, answer.body())
        val cheque = pairs.single { ((it["line"] as Map<*, *>)["amount"] as Number).toLong() == -849_600L }
        assertEquals("REFERENCE", cheque["reason"])
        assertEquals(-3, (cheque["days"] as Number).toInt())
        val dated = pairs.single { ((it["line"] as Map<*, *>)["amount"] as Number).toLong() == 50_000L }
        assertEquals("DATE", dated["reason"])
        assertEquals("2026-11-01", (dated["item"] as Map<*, *>)["date"])
        assertEquals(before, b.statementVersion(s), "nothing written")
        // A matched line or item is never proposed.
        b.match(s, b.lineId(s, -849_600), UUID.fromString((cheque["item"] as Map<*, *>)["entryId"] as String)).andExpect(status().isCreated)
        assertEquals(
            1,
            b.reconciler
                .get("/api/v1/bank-statements/$s/suggestions")
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-TRE-011-07 a match and a void at once`() {
        repeat(RACES) {
            val b = Bank()
            val payment = b.payment(10_000, "5550$it")
            val entry = b.entryOf("SUPPLIER_PAYMENT", payment)
            val s = b.import(listOf(b.day(26) to -10_000L))
            val line = b.lineId(s, -10_000)
            val version = b.paymentVersion(payment)
            val (matched, voided) =
                b.desk.concurrently(
                    { b.match(s, line, entry) },
                    {
                        b.payApprover.post("/api/v1/supplier-payments/$payment/void", """{"reason":"Pagado por error"}""", ifMatch(version))
                    },
                )
            val m = matched.andReturn().response.status
            val v = voided.andReturn().response.status
            assertEquals(200, v, voided.body())
            if (m == 201) {
                assertEquals(1, b.c.query("SELECT 1 FROM bank_match WHERE status = 'ACTIVA'").size)
            } else {
                assertEquals(422, m, matched.body())
                assertEquals("VOIDED", matched.read<String>("$.params.reason"))
            }
        }
    }

    @Test
    fun `TC-TRE-013-04 a voided match and a pending sale`() {
        val b = Bank()
        val payment = b.payment(10_000, "880001")
        mode(SimulatedMode.UNREACHABLE)
        val sale = b.bankSale(20_000, b.c.finalConsumer)
        mode(SimulatedMode.SUCCEED)
        assertEquals("PENDIENTE", b.c.felStatus(sale))
        val s = b.import(listOf(b.day(26) to -10_000L, b.day(26) to 20_000L))
        val paid = b.matched(s, -10_000, b.entryOf("SUPPLIER_PAYMENT", payment))
        b.matched(s, 20_000, b.entryOf("SALE", sale))
        b.payApprover
            .post("/api/v1/supplier-payments/$payment/void", """{"reason":"Error"}""", ifMatch(b.paymentVersion(payment)))
            .andExpect(status().isOk)
        val number = b.c.query("SELECT number FROM journal_entry WHERE id = ?", b.entryOf("SUPPLIER_PAYMENT", payment)).single()["number"]
        b.close(s, 10_000).expectError(409, "TRE_RECONCILIATION_MATCH_VOIDED").andExpect(jsonPath("$.params.entries[0]").value(number))
        b.reconciler
            .deleteWith("/api/v1/bank-statements/$s/matches/$paid", """{"reason":"Pago anulado"}""", ifMatch(1))
            .andExpect(status().isOk)
        b.close(s, 10_000).expectError(409, "TRE_RECONCILIATION_DOCUMENT_PENDING").andExpect(jsonPath("$.params.holder").value("SALE"))
        runWorkerFor(b.c)
        assertEquals("CERTIFICADO", b.c.felStatus(sale))
        b.close(s, 10_000).andExpect(status().isOk)
    }

    @Test
    fun `TC-TRE-013-09 every module's void is refused while its item is reconciled`() {
        val b = Bank()
        val c = b.c
        val payment = b.payment(10_000, "990001")
        val receipt = b.receipt(20_000)
        val open = b.till.opened()
        b.till.sold(30_000)
        val openDeposit = b.till.depositedLegacy(open, 30_000)
        val closing = b.till.opened(by = b.till.cashier2)
        b.till.sold(40_000, by = b.till.cashier2)
        b.till.close(closing, counted = 40_000, by = b.till.cashier2).andExpect(status().isOk)
        val afterClose = b.till.depositedLegacy(closing, 40_000, by = b.till.cashier2)
        val manual = b.manual(50_000, b.day(25))
        val entries =
            mapOf(
                "payment" to b.entryOf("SUPPLIER_PAYMENT", payment),
                "receipt" to b.entryOf("RECEIPT", receipt),
                "openDeposit" to b.entryOf("CASH_DEPOSIT", openDeposit),
                "afterClose" to b.entryOf("CASH_DEPOSIT", afterClose),
                "manual" to manual,
            )
        val amounts =
            mapOf(
                "payment" to -10_000L,
                "receipt" to 20_000L,
                "openDeposit" to 30_000L,
                "afterClose" to 40_000L,
                "manual" to 50_000L,
            )
        val s = b.import(amounts.values.map { b.day(26) to it })
        entries.forEach { (name, entry) -> b.matched(s, amounts.getValue(name), entry) }
        b.close(s, 130_000).andExpect(status().isOk)

        fun voids(): Map<String, () -> ResultActions> =
            mapOf(
                "payment" to {
                    b.payApprover.post(
                        "/api/v1/supplier-payments/$payment/void",
                        """{"reason":"Error"}""",
                        ifMatch(b.paymentVersion(payment)),
                    )
                },
                "receipt" to { b.desk.void(receipt) },
                "openDeposit" to { b.till.voidDeposit(open, openDeposit) },
                "afterClose" to { b.till.voidDeposit(closing, afterClose) },
                "manual" to {
                    b.journalVoider.post("/api/v1/journal-entries/$manual/void", """{"reason":"Error"}""", ifMatch(1))
                },
            )
        val aj = { c.query("SELECT last_value FROM number_sequence WHERE type = 'RV'").singleOrNull()?.get("last_value") }
        val counter = aj()
        // Every path is tried before any assertion, so a broken hold shows each path that lets its void through.
        val answers =
            voids().mapValues { (_, void) ->
                val answer = void()
                listOf(
                    answer.andReturn().response.status,
                    runCatching { answer.read<String>("$.code") }.getOrNull(),
                    runCatching { answer.read<String>("$.params.bankAccountId") }.getOrNull(),
                    runCatching { answer.read<String>("$.params.statementId") }.getOrNull(),
                    runCatching { answer.read<Int>("$.params.year") }.getOrNull(),
                    runCatching { answer.read<Int>("$.params.month") }.getOrNull(),
                )
            }
        // The bank account and the statement only for a voider with bank.read (the treasurer voids the deposits); the month to all
        // (the fix round of 10a, security review INFO-2).
        val refused = listOf(409, "TRE_ENTRY_RECONCILED", c.bank.toString(), s.toString(), 2026, 11)
        val monthOnly = listOf(409, "TRE_ENTRY_RECONCILED", null, null, 2026, 11)
        assertEquals(
            answers.keys.associateWith { if (it == "openDeposit" || it == "afterClose") refused else monthOnly },
            answers,
        )
        entries.forEach { (name, entry) ->
            assertEquals("POSTED", c.query("SELECT status FROM journal_entry WHERE id = ?", entry).single()["status"], name)
        }
        assertEquals(counter, aj(), "no RV number taken")
        assertEquals("CONTABILIZADO", c.query("SELECT status FROM supplier_payment WHERE id = ?::uuid", payment).single()["status"])
        b.reopen(s).andExpect(status().isOk)
        voids().forEach { (name, void) -> void().andExpect(status().isOk).also { assertTrue(true, name) } }
        assertEquals(
            5,
            c
                .query(
                    "SELECT 1 FROM journal_entry e JOIN bank_match_item i ON i.entry_id = e.id WHERE e.status = 'VOIDED' AND i.active",
                ).size,
        )
        b.close(s, 130_000).expectError(409, "TRE_RECONCILIATION_MATCH_VOIDED")
    }

    @Test
    fun `TC-TRE-013-10 a reconciled sale is refused before the certifier`() {
        val b = Bank()
        val c = b.c
        val sale = b.bankSale(25_000, b.c.finalConsumer)
        val s = b.import(listOf(b.day(26) to 25_000L))
        b.matched(s, 25_000, b.entryOf("SALE", sale))
        b.close(s, 25_000).andExpect(status().isOk)
        val version = c.version(sale)
        certifier.reset()
        c.void(sale).expectError(409, "TRE_ENTRY_RECONCILED").andExpect(jsonPath("$.params.month").value(11))
        assertEquals(0, certifier.findCount)
        assertEquals(0, certifier.cancelCount)
        assertEquals("CERTIFICADO", c.felStatus(sale))
        assertEquals(version, c.version(sale))
        assertEquals(0, c.query("SELECT 1 FROM sale_fel_outbox WHERE sale_id = ?::uuid AND action = 'CANCEL'", sale).size)
        assertEquals(0, auditEvents(c.tenant, "sale.void_request").size)
        b.reopen(s).andExpect(status().isOk)
        c.void(sale).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-002-09 a deposit's reconciliation on its session's page`() {
        val b = Bank()
        val session = b.till.opened()
        b.till.sold(90_000)
        b.till.depositedLegacy(session, 30_000)
        b.till.depositedLegacy(session, 40_000)

        fun reconciliation(by: TestClient): Map<Int, Any?> =
            b.till
                .session(session, by)
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.cashDeposits")
                .associate { (it["amount"] as Number).toInt() to it["reconciliation"] }
        assertEquals(mapOf(30_000 to null, 40_000 to null), reconciliation(b.till.auditor), "not matched yet")
        val s = b.import(listOf(b.day(26) to 30_000L, b.day(26) to 40_000L))
        val deposit = b.entryOf("CASH_DEPOSIT", b.till.session(session).read<String>("$.cashDeposits[0].id"))
        b.matched(s, 30_000, deposit)
        assertEquals(mapOf("year" to 2026, "month" to 11, "statementStatus" to "ABIERTO"), reconciliation(b.till.auditor)[30_000])
        assertEquals(null, reconciliation(b.till.auditor)[40_000])
        // Shown to whoever sees the deposit, also without bank.read (no bank detail: the month and whether it is closed).
        assertEquals(mapOf("year" to 2026, "month" to 11, "statementStatus" to "ABIERTO"), reconciliation(b.till.accountant)[30_000])
        b.close(s, 70_000).andExpect(status().isOk)
        assertEquals(mapOf("year" to 2026, "month" to 11, "statementStatus" to "CERRADO"), reconciliation(b.till.cashier)[30_000])
        assertEquals(null, reconciliation(b.till.cashier)[40_000])
    }

    @Test
    fun `TC-TRE-013-18 a reconciled document of every module is voided across its closed month, its reversal today's book item`() {
        // Slice 13b (BR-JRN-019; BR-TRE-013 as revised by conflict #14, the user 2026-12-08): the closed month keeps each document
        // as it matched it; the reversal is dated today and is an unmatched book item of the next reconciliation. A sale's void is
        // refused instead: its month is closed (BR-JRN-019).
        val b = Bank()
        val c = b.c
        val payment = b.payment(10_000, "990101")
        val receipt = b.receipt(20_000)
        val closing = b.till.opened(by = b.till.cashier2)
        b.till.sold(40_000, by = b.till.cashier2)
        b.till.close(closing, counted = 40_000, by = b.till.cashier2).andExpect(status().isOk)
        val deposit = b.till.depositedLegacy(closing, 40_000, by = b.till.cashier2)
        val movement = b.movement(50_000, b.day(20))
        val sale = b.bankSale(60_000, c.customer(limit = 0)) // a named customer, so its window outlasts November
        b.till.opened()
        val card = b.till.sold(77_000, kind = "CARD")
        val cardTotal = c.query("SELECT total FROM sale WHERE id = ?::uuid", card).single()["total"].long()
        val amounts = listOf(-10_000L, 20_000L, 40_000L, 50_000L, 60_000L, cardTotal)
        val november = b.import(amounts.map { b.day(26) to it })
        val entries =
            linkedMapOf(
                "SUPPLIER_PAYMENT" to b.entryOf("SUPPLIER_PAYMENT", payment),
                "RECEIPT" to b.entryOf("RECEIPT", receipt),
                "CASH_DEPOSIT" to b.entryOf("CASH_DEPOSIT", deposit),
                "BANK_MOVEMENT" to b.entryOf("BANK_MOVEMENT", movement),
                "SALE" to b.entryOf("SALE", sale),
            )
        entries.values.zip(amounts).forEach { (entry, amount) -> b.matched(november, amount, entry) }
        val settlement =
            b.reconciler
                .post(
                    "/api/v1/card-settlements",
                    """{"statementLineId":"${b.lineId(november, cardTotal)}","bankAccountId":"${c.bank}","date":"${b.day(26)}",""" +
                        """"processor":"VisaNet","processorReference":"LIQ-18","gross":$cardTotal,"fee":0,"concept":"Liquidación"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        entries["CARD_SETTLEMENT"] = b.entryOf("CARD_SETTLEMENT", settlement)
        b.close(november, amounts.sum()).andExpect(status().isOk)

        // December: November is closed, and the people sign in again (the clock moved past their sessions).
        clock.setTo(Instant.parse("2026-12-03T18:00:00Z"))
        c.closePeriod(2026, 11)
        val voider =
            signedIn(
                c.tenant,
                "payment.read",
                "payment.void",
                "receipt.read",
                "receipt.void",
                "cash.read",
                "cash.operate",
                "bank.read",
                "bank_movement.void",
                "sale.read",
                "sale.void",
            )

        fun version(
            table: String,
            id: Any,
        ): Long = c.query("SELECT version FROM $table WHERE id = ?::uuid", id.toString()).single()["version"].long()
        val reason = """{"reason":"Error"}"""
        val voids =
            mapOf(
                "SUPPLIER_PAYMENT" to {
                    voider.post("/api/v1/supplier-payments/$payment/void", reason, ifMatch(version("supplier_payment", payment)))
                },
                "RECEIPT" to { voider.post("$RECEIPTS/$receipt/void", reason, ifMatch(version("receipt", receipt))) },
                "CASH_DEPOSIT" to {
                    voider.post("$CASH_SESSIONS/$closing/deposits/$deposit/void", reason, ifMatch(version("cash_deposit", deposit)))
                },
                "BANK_MOVEMENT" to {
                    voider.post("/api/v1/bank-movements/$movement/void", reason, ifMatch(version("bank_movement", movement)))
                },
                "CARD_SETTLEMENT" to {
                    voider.post("/api/v1/card-settlements/$settlement/void", reason, ifMatch(version("card_settlement", settlement)))
                },
            )
        // Every path is tried before any assertion, so a hold that still refuses shows each path it stops.
        val answers = voids.mapValues { (_, void) -> void().let { it.andReturn().response.status to it.body() } }
        assertEquals(voids.keys.associateWith { 200 }, answers.mapValues { it.value.first }, answers.toString())
        // The sale's window runs to December 31 (V344:R-76), but its entries reverse on its date and November is closed
        // (BR-JRN-019): refused before the certifier is asked.
        certifier.reset()
        voider
            .post("/api/v1/sales/$sale/void", reason, ifMatch(version("sale", sale)) + key())
            .expectError(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.month").value(11))
        assertEquals(0, certifier.cancelCalls.get())
        assertEquals("CERTIFICADO", c.query("SELECT fel_status FROM sale WHERE id = ?::uuid", sale).single()["fel_status"])

        // Each entry voided by a reversal of today; November's matches and its close stay as they were.
        val reversals =
            entries.filterKeys { it != "SALE" }.mapValues { (type, entry) ->
                val row =
                    c
                        .query(
                            "SELECT e.status, r.id, r.entry_date FROM journal_entry e JOIN journal_entry r ON r.id = e.reversed_by " +
                                "WHERE e.id = ?",
                            entry,
                        ).single()
                assertEquals("VOIDED", row["status"], type)
                assertEquals(LocalDate.of(2026, 12, 3).toString(), row["entry_date"].toString(), type)
                row["id"] as UUID
            }
        assertEquals("CERRADO", c.query("SELECT status FROM bank_statement WHERE id = ?", november).single()["status"])
        assertEquals(
            6,
            c.query("SELECT 1 FROM bank_match WHERE statement_id = ? AND status = 'ACTIVA'", november).size,
            "the closed month keeps its matches",
        )

        // December's statement: each reversal is an unmatched book item, naming its original.
        val d = Bank(c, b.supplier)
        val december = d.import(listOf(LocalDate.of(2026, 12, 3) to 1L), opening = null, month = 12)
        val items = d.reconciler.get("/api/v1/bank-statements/$december/book-items", "matched" to "false", "size" to "50")
        val listed = items.read<List<Map<String, Any?>>>("$.items")
        assertEquals(reversals.values.map { it.toString() }.toSet(), listed.map { it["entryId"] }.toSet())
        assertEquals(
            reversals.entries.associate { (type, reversal) -> reversal.toString() to entries.getValue(type).toString() },
            listed.associate { it["entryId"] to it["counterpartEntryId"] },
        )
    }

    private companion object {
        const val RACES = 4
    }
}
