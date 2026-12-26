package com.bbacore.integrations.rec

import com.bbacore.integrations.pos.Corrections
import com.bbacore.integrations.sal.CASH_SESSIONS
import com.bbacore.integrations.sal.RECEIPTS
import com.bbacore.integrations.sal.Returns
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.body
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.long
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 13b (ADR-0023 amendment 1, accepted by the user 2026-12-08): every module's document across a closed month, here where the
 * documents of `purchasing`, `sales` and `treasury` meet. TC-JRN-001-55: a document dated in a closed month posts today and keeps its
 * own date (BR-JRN-018); one recorded from a bank statement line stays in its month and is refused once it closes (point 1).
 * TC-JRN-004-38: a document's void whose month is closed is reversed today (BR-JRN-019), a sale's refused (a-12: only by a credit
 * note, its window ending with its month). The reconciled ones: TC-TRE-013-18. A
 * depreciation run and an opening load of stock are tested in their modules (TC-AST-009-02, TC-INV-022-07); a cash deposit, and a
 * return or a correction recorded without a line, are dated today and cannot be late.
 *
 * The documents are recorded on 2026-11-26; then the clock moves to 2026-12-03, November is closed, and new people sign in (the
 * clock moved past the first ones' sessions).
 */
class ClosedMonthDocumentsApiTest : BankDocumentsTestBase() {
    private val december3: LocalDate = LocalDate.of(2026, 12, 3)

    @BeforeEach
    fun inNovember() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun toDecember(c: SalesCompany) {
        clock.setTo(Instant.parse("2026-12-03T18:00:00Z"))
        c.closePeriod(2026, 11)
    }

    private fun returns(c: SalesCompany) = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun corrections(b: Bank) = Corrections(b.till, { permissions -> signedIn(b.c.tenant, *permissions) })

    /** Each live or voided entry of [document]: purpose to (entry date, document date, status, reversal's date). */
    private fun SalesCompany.entriesOf(document: Any): Map<String, List<String?>> =
        query(
            "SELECT e.document_purpose, e.entry_date, e.document_date, e.status, r.entry_date AS reversal_date FROM journal_entry e " +
                "LEFT JOIN journal_entry r ON r.id = e.reversed_by WHERE e.document_id = ?::uuid ORDER BY e.document_purpose",
            document.toString(),
        ).associate {
            (it["document_purpose"] as String) to
                listOf(it["entry_date"], it["document_date"], it["status"], it["reversal_date"]).map { v -> v?.toString() }
        }

    private fun SalesCompany.version(
        table: String,
        id: Any,
    ): Long = query("SELECT version FROM $table WHERE id = ?::uuid", id.toString()).single()["version"].long()

    @Test
    fun `TC-JRN-001-55 a document of a closed month posts today, one from a statement line is refused`() {
        val b = Bank()
        val c = b.c
        // November: a cheque to return and a closed session's deposit to correct, each later from a line of November's statement;
        // a card sale to settle from its payout line.
        val r = returns(c)
        val cheque = r.cheque(listOf(r.sale(12_000) to 12_000L))
        val k = corrections(b)
        val (session, deposit) = k.closedWithDeposit()
        b.till.opened()
        val card = b.till.sold(7_000, kind = "CARD")
        val cardTotal = c.query("SELECT total FROM sale WHERE id = ?::uuid", card).single()["total"].long()
        val november = b.import(listOf(b.day(26) to -12_000L, b.day(26) to 90_000L, b.day(26) to 5_000L, b.day(26) to cardTotal))
        toDecember(c)

        // Late: each posts on December 3 and keeps its own date; numbered in its own year (2026 either way).
        val d = Bank(c, b.supplier)
        val movement = d.movement(11_000, b.day(20))
        val payment = d.payment(22_000, "770001", date = b.day(20), invoiceDate = b.day(10))
        val invoice = c.query("SELECT invoice_id FROM supplier_payment_line WHERE payment_id = ?::uuid", payment).single()["invoice_id"]
        val seller = signedIn(c.tenant, "sale.read", "sale.create", "stock_cost.read", "journal.read", "bank.read")
        val sale = c.issue(c.body(date = b.day(30)), by = seller).andExpect(status().isCreated).read<String>("$.id")
        val receipt = d.desk.recorded(d.desk.body(listOf(sale to 1_000L), date = b.day(30), form = "TRANSFERENCIA", bank = c.bank))
        val dec3 = december3.toString()
        assertEquals(mapOf("MAIN" to listOf(dec3, "2026-11-20", "POSTED", null)), c.entriesOf(movement), "BANK_MOVEMENT")
        assertEquals(mapOf("MAIN" to listOf(dec3, "2026-11-10", "POSTED", null)), c.entriesOf(invoice!!), "SUPPLIER_INVOICE")
        assertEquals(mapOf("MAIN" to listOf(dec3, "2026-11-20", "POSTED", null)), c.entriesOf(payment), "SUPPLIER_PAYMENT")
        assertEquals(
            mapOf("COST" to listOf(dec3, "2026-11-30", "POSTED", null), "MAIN" to listOf(dec3, "2026-11-30", "POSTED", null)),
            c.entriesOf(sale),
            "SALE",
        )
        assertEquals(mapOf("MAIN" to listOf(dec3, "2026-11-30", "POSTED", null)), c.entriesOf(receipt), "RECEIPT")
        assertEquals("2026-11-30", c.query("SELECT sale_date FROM sale WHERE id = ?::uuid", sale).single()["sale_date"].toString())

        // From a line of closed November: refused, nothing recorded, the line still free.
        fun line(amount: Long): UUID =
            c
                .query("SELECT id FROM bank_statement_line WHERE statement_id = ? AND amount = ?", november, amount)
                .single()["id"] as UUID
        val r2 = returns(c)
        val k2 = corrections(d)
        val refusals =
            mapOf(
                "BANK_MOVEMENT" to
                    d.reconciler.post(
                        "/api/v1/bank-statements/$november/lines/${line(5_000)}/movement",
                        """{"kind":"DEPOSITO","concept":"Depósito","bankReference":"DEP-L","counterpartAccountId":"${c.account(
                            "111020115",
                        )}"}""",
                        key(),
                    ),
                "CARD_SETTLEMENT" to
                    d.reconciler.post(
                        "/api/v1/card-settlements",
                        """{"statementLineId":"${line(cardTotal)}","bankAccountId":"${c.bank}","date":"${b.day(26)}",""" +
                            """"processor":"VisaNet","processorReference":"LIQ-55","gross":$cardTotal,"fee":0,"concept":"Liquidación"}""",
                        key(),
                    ),
                "RECEIPT_RETURN" to r2.returnOf(cheque, r2.body(line = line(-12_000))),
                "CASH_DEPOSIT_CORRECTION" to k2.correct(session, deposit, k2.body("FALTANTE", line = line(90_000)), by = k2.reconciler),
            )
        val refused = listOf(409, "JRN_PERIOD_CLOSED", 11)
        assertEquals(
            refusals.keys.associateWith { refused },
            refusals.mapValues { (_, it) ->
                listOf(
                    it.andReturn().response.status,
                    runCatching { it.read<String>("$.code") }.getOrNull(),
                    runCatching { it.read<Int>("$.params.month") }.getOrNull(),
                )
            },
        )
        val claims =
            "SELECT 1 FROM bank_statement_line_claim l JOIN bank_statement_line s ON s.id = l.statement_line_id WHERE s.statement_id = ?"
        assertEquals(0, c.query(claims, november).size, "no line claimed")
    }

    @Test
    fun `TC-JRN-004-38 a document's void across its closed month is reversed today`() {
        val b = Bank()
        val c = b.c
        val invoice = b.invoice(30_000, b.day(20))
        val sale = c.issued(c.body()) // a credit sale of goods: its MAIN and COST entries
        val r = returns(c)
        val returned = r.cheque(listOf(r.sale(11_000) to 11_000L))
        r.returned(returned)
        val fromLine = r.cheque(listOf(r.sale(12_000) to 12_000L))
        val k = corrections(b)
        val (session1, deposit1) = k.closedWithDeposit()
        val shortage = k.corrected(session1, deposit1, k.body("FALTANTE", 1_000))
        val (session2, deposit2) = k.closedWithDeposit()
        val november = b.import(listOf(b.day(26) to -12_000L, b.day(26) to 90_000L))

        fun line(amount: Long): UUID =
            c
                .query("SELECT id FROM bank_statement_line WHERE statement_id = ? AND amount = ?", november, amount)
                .single()["id"] as UUID
        r.returnOf(fromLine, r.body(line = line(-12_000))).andExpect(status().isOk)
        val lineShortage = k.corrected(session2, deposit2, k.body("FALTANTE", line = line(90_000)), by = k.reconciler)
        // November's reconciliation closed: the two from a line are matched in a closed month (conflict #14), the rest outstanding.
        b.close(november, 78_000).andExpect(status().isOk)
        toDecember(c)

        val voider =
            signedIn(
                c.tenant,
                "sale.read",
                "sale.void",
                "supplier_invoice.read",
                "supplier_invoice.void",
                "receipt.read",
                "receipt.void",
                "cash.read",
                "cash.operate",
                "bank.read",
            )
        val reason = """{"reason":"Error"}"""

        fun void(
            path: String,
            table: String,
            id: Any,
        ): () -> org.springframework.test.web.servlet.ResultActions = { voider.post(path, reason, ifMatch(c.version(table, id)) + key()) }
        val returnOf = { receipt: String -> r.returnsOf(receipt).single()["id"]!! }
        val corrections = "$CASH_SESSIONS/$session1/deposits/$deposit1/corrections"
        val lineCorrections = "$CASH_SESSIONS/$session2/deposits/$deposit2/corrections"
        val documents =
            linkedMapOf(
                "SUPPLIER_INVOICE" to (invoice to void("/api/v1/supplier-invoices/$invoice/void", "supplier_invoice", invoice)),
                "RECEIPT_RETURN" to (returnOf(returned) to void("$RECEIPTS/$returned/return/void", "receipt", returned)),
                "RECEIPT_RETURN from a line" to (returnOf(fromLine) to void("$RECEIPTS/$fromLine/return/void", "receipt", fromLine)),
                "CASH_DEPOSIT_CORRECTION" to (shortage to void("$corrections/$shortage/void", "cash_deposit_correction", shortage)),
                "CASH_DEPOSIT_CORRECTION from a line" to
                    (lineShortage to void("$lineCorrections/$lineShortage/void", "cash_deposit_correction", lineShortage)),
            )
        // Every path is tried before any assertion, so a refusal shows each path it stops.
        val answers = documents.mapValues { (_, it) -> it.second().let { a -> a.andReturn().response.status to a.body() } }
        assertEquals(documents.keys.associateWith { 200 }, answers.mapValues { it.value.first }, answers.toString())
        // A sale of a closed month is not voided (BR-JRN-019): its window runs to December 31 (V344:R-76), but November is closed,
        // so it stays certified and posted and only a credit note corrects it.
        val saleVoid =
            voider.post(
                "/api/v1/sales/$sale/void",
                """{"reason":"Error","goodsOutcome":"NO_SALIO"}""",
                ifMatch(c.version("sale", sale)) + key(),
            )
        assertEquals(
            listOf(409, "JRN_PERIOD_CLOSED", 11),
            listOf(saleVoid.andReturn().response.status, saleVoid.read<String>("$.code"), saleVoid.read<Int>("$.params.month")),
        )
        assertEquals("CERTIFICADO", c.query("SELECT fel_status FROM sale WHERE id = ?::uuid", sale).single()["fel_status"])
        assertEquals(setOf("COST", "MAIN"), c.entriesOf(sale).filterValues { it[2] == "POSTED" && it[3] == null }.keys)

        // Each entry keeps its November date and is reversed on December 3.
        documents.forEach { (name, it) ->
            val entries = c.entriesOf(it.first)
            assertEquals(setOf("MAIN"), entries.keys, name)
            entries.forEach { (purpose, row) ->
                assertEquals(listOf("VOIDED", december3.toString()), row.drop(2), "$name $purpose")
                assertEquals(true, LocalDate.parse(row[0]!!) < LocalDate.of(2026, 12, 1), "$name $purpose")
            }
        }
        // A line's claim is released; the closed statement keeps its matches with the voided entries (BR-TRE-013, conflict #14).
        assertEquals(
            listOf("LIBERADA", "LIBERADA"),
            c
                .query(
                    "SELECT l.status FROM bank_statement_line_claim l JOIN bank_statement_line s ON s.id = l.statement_line_id " +
                        "WHERE s.statement_id = ? ORDER BY l.document_type",
                    november,
                ).map { it["status"] },
        )
        assertEquals("CERRADO", c.query("SELECT status FROM bank_statement WHERE id = ?", november).single()["status"])
        assertEquals(2, c.query("SELECT 1 FROM bank_match WHERE statement_id = ? AND status = 'ACTIVA'", november).size)
    }
}
