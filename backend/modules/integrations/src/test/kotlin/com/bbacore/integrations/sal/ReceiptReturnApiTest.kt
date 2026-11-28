package com.bbacore.integrations.sal

import com.bbacore.integrations.pos.Corrections
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-SAL-011 (increment 10a-2, BR-SAL-022): a returned cheque. The clock is noon of 2026-11-26 in Guatemala unless a test moves it (a
 * fresh [Returns] signs its people in again then); the receipts are cheques into the company's BI account unless stated.
 */
class ReceiptReturnApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun returns(c: SalesCompany): Returns = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun at(day: LocalDate) = clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    @Test
    fun `TC-SAL-011-02 the return posts and reopens the sales`() {
        val c = company()
        var r = returns(c)
        val dimensions = """"costCenterId":"${c.cc}""""
        val first = r.sale(1_100_000, extra = dimensions)
        val second = r.sale(550_000, extra = dimensions)
        val id = r.cheque(listOf(first to 1_100_000L, second to 300_000L), cheque = "004512")
        val number = c.query("SELECT number FROM receipt WHERE id = ?::uuid", id).single()["number"]
        val receiptEntry = r.entryOf("RECEIPT", id)
        val receiptLines = r.linesOf(receiptEntry["id"]!!)
        val dueDates = listOf(first, second).map { r.treasurer.get("$SALES/$it").read<String>("$.dueDate") }
        val balance = c.balance()
        at(day(28))
        r = returns(c)
        val answer =
            r
                .returnOf(id)
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.status").value("DEVUELTO"))
                .andExpect(jsonPath("$.entry.status").value("POSTED"))
                .andExpect(jsonPath("$.return.status").value("REGISTRADA"))
                .andExpect(jsonPath("$.return.returnDate").value("2026-11-28"))
                .andExpect(jsonPath("$.applications[0].sale.balance").value(1_100_000))
                .andExpect(jsonPath("$.applications[1].sale.balance").value(550_000))
        assertEquals(dueDates, listOf(0, 1).map { answer.read<String>("$.applications[$it].sale.dueDate") }, "the due dates unchanged")
        val stored = r.returnsOf(id).single()
        val entry = r.entryOf("RECEIPT_RETURN", stored["id"]!!)
        assertEquals(answer.read<String>("$.return.entry.number"), entry["number"])
        assertTrue((entry["number"] as String).startsWith("EG-2026-"))
        assertEquals(
            listOf("EG", "SALES", LocalDate.of(2026, 11, 28), "POSTED", "MAIN", number, 1_400_000L),
            listOf(
                entry["type"],
                entry["origin"],
                (entry["entry_date"] as java.sql.Date).toLocalDate(),
                entry["status"],
                entry["document_purpose"],
                entry["reference"],
                entry["total"].long(),
            ),
        )
        assertTrue((entry["concept"] as String).startsWith("Cheque devuelto $number · "))
        val lines = r.linesOf(entry["id"]!!)
        assertEquals(listOf(c.account(Codes.BANK), 0L, 1_400_000L, null, null, null, null), lines[0], "line 1 credits the bank")
        assertEquals(3, lines.size)
        listOf(1, 2).forEach { n ->
            val copied = receiptLines[n]
            assertEquals(listOf(copied[0], copied[2], copied[1]) + copied.drop(3), lines[n], "line ${n + 1} mirrors the receipt's")
        }
        assertEquals(c.cc, lines[1][4])
        assertEquals("POSTED", r.entryOf("RECEIPT", id)["status"], "the receipt's own entry stays posted")
        assertEquals("DEVUELTO", r.status(id))
        assertEquals(balance + 1_400_000, c.balance())
        assertEquals(1_100_000L, r.saleBalance(first))
        assertEquals(550_000L, r.saleBalance(second))
        val event = auditEvents(c.tenant, "receipt.return").single()
        assertEquals("INFO", event.severity)
        assertEquals(UUID.fromString(id), event.entityId)
        for (field in listOf(
            "\"number\": \"$number\"",
            "\"cheque\": \"004512\"",
            "\"amount\": 1400000",
            "\"returnDate\": \"2026-11-28\"",
            "\"entry\": \"${entry["number"]}\"",
            "\"return\": \"${stored["id"]}\"",
            "\"reason\": \"El banco devolvió el cheque por fondos insuficientes\"",
            "\"amount\": 1100000",
            "\"amount\": 300000",
        )) {
            assertTrue(event.after!!.contains(field), "$field in ${event.after}")
        }
        assertTrue(auditEvents(c.tenant, "journal_entry.post").any { it.entityId == entry["id"] })
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-011-03 only a posted cheque (E4, E5)`() {
        val c = company()
        val r = returns(c)
        val d = r.desk
        val sale = r.sale(500_000)
        val cash = d.recorded(d.body(listOf(sale to 10_000L)))
        val transfer = d.recorded(d.body(listOf(sale to 10_000L), form = "TRANSFERENCIA", bank = c.bank))
        val deposit = d.recorded(d.body(listOf(sale to 10_000L), form = "DEPOSITO", bank = c.bank))
        val voided = r.cheque(listOf(sale to 10_000L))
        d.void(voided).andExpect(status().isOk)
        val returned = r.cheque(listOf(sale to 10_000L))
        r.returned(returned)
        val numbered = r.egCounter()
        val count = r.returnCount()
        for ((id, form) in listOf(cash to "EFECTIVO", transfer to "TRANSFERENCIA", deposit to "DEPOSITO")) {
            r.returnOf(id).expectError(422, "SAL_RETURN_NOT_CHEQUE").andExpect(jsonPath("$.params.form").value(form))
        }
        r.returnOf(voided).expectError(409, "SAL_RECEIPT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("ANULADO"))
        r.returnOf(returned).expectError(409, "SAL_RECEIPT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("DEVUELTO"))
        assertEquals(numbered, r.egCounter(), "no number taken")
        assertEquals(count, r.returnCount(), "nothing saved")
        assertEquals(listOf("CONTABILIZADO", "CONTABILIZADO", "CONTABILIZADO"), listOf(cash, transfer, deposit).map { r.status(it) })
    }

    @Test
    fun `TC-SAL-011-04 dates and periods (E3, E9)`() {
        val c = company()
        var r = returns(c)
        val first = r.cheque(listOf(r.sale(100_000) to 100_000L))
        val second = r.cheque(listOf(r.sale(100_000) to 100_000L))
        at(LocalDate.of(2026, 12, 2))
        c.closePeriod(2026, 11)
        r = returns(c)
        r.returned(first).andExpect(jsonPath("$.return.returnDate").value("2026-12-02"))
        assertEquals(LocalDate.of(2026, 12, 2), (r.returnsOf(first).single()["return_date"] as java.sql.Date).toLocalDate())
        r.returnOf(second, r.body(date = LocalDate.of(2026, 12, 2))).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("date" to "NOT_ALLOWED_VALUE"), it.fieldErrors())
        }
        val numbered = r.egCounter()
        c.closePeriod(2026, 12)
        r.returnOf(second).expectError(409, "JRN_PERIOD_CLOSED")
        assertEquals(numbered, r.egCounter(), "the refused ones took no EG number")
        assertEquals("CONTABILIZADO", r.status(second))
    }

    @Test
    fun `TC-SAL-011-05 the copied lines are not refused (BR-JRN-016)`() {
        val c = company()
        val r = returns(c)
        val withCostCenter = r.sale(10_000, extra = """"costCenterId":"${c.cc}"""")
        val sibling = c.customer(receivables = Codes.RECEIVABLES_SIBLING)
        val onSibling = r.sale(20_000, customer = sibling)
        val third = c.customer(receivables = Codes.RECEIVABLES_THIRD)
        val onThird = r.sale(30_000, customer = third)
        val plain = r.sale(5_000)
        val receipts =
            listOf(
                r.cheque(listOf(withCostCenter to 10_000L)),
                r.cheque(listOf(onSibling to 20_000L), customer = sibling),
                r.cheque(listOf(onThird to 30_000L), customer = third),
            )
        val fourth = r.cheque(listOf(plain to 5_000L))
        TestDimensions.setActive(c.tenant, "cost_center", c.cc, false)
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '${Codes.RECEIVABLES_SIBLING}'")
        c.owner("UPDATE account SET require_project = true, version = version + 1 WHERE code = '${Codes.RECEIVABLES_THIRD}'")
        receipts.zip(listOf(Codes.RECEIVABLES, Codes.RECEIVABLES_SIBLING, Codes.RECEIVABLES_THIRD)).forEach { (id, code) ->
            r.returned(id)
            val debit = r.linesOf(r.entryOf("RECEIPT_RETURN", r.returnsOf(id).single()["id"]!!)["id"]!!)[1]
            val credit = r.linesOf(r.entryOf("RECEIPT", id)["id"]!!)[1]
            assertEquals(c.account(code), debit[0])
            assertEquals(listOf(credit[0], credit[2], credit[1]) + credit.drop(3), debit, "the receipt's line, copied")
        }
        // The return's own credit line keeps every test: the bank's ledger account set to require a cost centre refuses the next one.
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE code = '${Codes.BANK}'")
        val numbered = r.egCounter()
        r
            .returnOf(fourth)
            .expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .also { assertEquals(1, it.read<Number>("$.params.line").toInt()) }
        assertEquals(numbered, r.egCounter())
        assertEquals("CONTABILIZADO", r.status(fourth))
        assertEquals(3L, r.returnCount())
    }

    @Test
    fun `TC-SAL-011-06 from the bank's debit line (A1, E7, E8)`() {
        val c = company()
        val r = returns(c)
        val a = r.cheque(listOf(r.sale(1_400_000, date = day(22)) to 1_400_000L), date = day(22))
        val b = r.cheque(listOf(r.sale(1_400_000, date = day(22)) to 1_400_000L), date = day(22))
        val s = r.statement(listOf(day(24) to -1_400_000L, day(24) to -1_399_999L))
        val other = c.bankAccount(Codes.OTHER_BANK, "BAC Monetaria", true)
        val o = r.statement(listOf(day(24) to -1_400_000L), bank = other)
        val line = r.lineId(s, -1_400_000)
        val version = r.statementVersion(s)
        r
            .returnOf(b, r.body(line = r.lineId(s, -1_399_999)))
            .expectError(422, "TRE_LINE_AMOUNT_MISMATCH")
            .andExpect(jsonPath("$.params.kind").value("RECEIPT_RETURN"))
            .andExpect(jsonPath("$.params.lineAmount").value(-1_399_999))
            .andExpect(jsonPath("$.params.amount").value(1_400_000))
        r
            .returnOf(b, r.body(line = r.lineId(o, -1_400_000)))
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("OTHER_ACCOUNT"))
        r.returnOf(b, r.body(line = line, date = day(23))).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("date" to "OUT_OF_RANGE"), it.fieldErrors())
            it.andExpect(jsonPath("$.fieldErrors[0].params.min").value("2026-11-24"))
            it.andExpect(jsonPath("$.fieldErrors[0].params.max").value("2026-11-26"))
        }
        // The window's end is today, not the month's end (a return is never dated after the day it is recorded).
        r.returnOf(b, r.body(line = line, date = day(27))).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("date" to "OUT_OF_RANGE"), it.fieldErrors())
            it.andExpect(jsonPath("$.fieldErrors[0].params.max").value("2026-11-26"))
        }
        r.returnOf(b, r.body(line = UUID.randomUUID())).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("statementLineId" to "REFERENCE_NOT_FOUND"), it.fieldErrors())
        }
        r
            .returnOf(b, r.body(line = line), by = r.finance)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        r
            .returnOf(b, r.body(line = line), by = r.accountant)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("receipt.return"))
        assertEquals(0L, r.returnCount(), "nothing recorded by the refusals")
        assertEquals(version, r.statementVersion(s))
        r.returned(a, r.body(line = line)).andExpect(jsonPath("$.return.returnDate").value("2026-11-24"))
        val stored = r.returnsOf(a).single()
        assertEquals(line, stored["statement_line_id"])
        val entry = r.entryOf("RECEIPT_RETURN", stored["id"]!!)["id"]
        val match = checkNotNull(r.matchOf(line))
        assertEquals(
            listOf(entry to 1),
            c.query("SELECT entry_id, line_no FROM bank_match_item WHERE match_id = ? AND active", match).map {
                it["entry_id"] to it["line_no"]
            },
        )
        assertEquals("CONCILIADA", c.query("SELECT status FROM bank_statement_line WHERE id = ?", line).single()["status"])
        assertEquals("RECEIPT_RETURN" to stored["id"], r.liveClaim(line))
        assertEquals(version + 1, r.statementVersion(s))
        assertEquals(1, auditEvents(c.tenant, "bank_match.create").size)
        // The finance manager (no bank.reconcile) records the return without the line; the treasurer matches it later (UC-TRE-011).
        r.returned(b, by = r.finance).andExpect(jsonPath("$.return.returnDate").value("2026-11-26"))
        assertNull(r.returnsOf(b).single()["statement_line_id"])
    }

    @Test
    fun `TC-SAL-011-06 never dated after today`() {
        // BR-TRE-015 (the user's decision of 2026-11-27): treasury's window ends at the earlier of the month's end and today (the
        // clock's noon of the 26th); a line dated after today has an empty window, its default date refused too.
        val c = company()
        val r = returns(c)
        val a = r.cheque(listOf(r.sale(1_400_000, date = day(22)) to 1_400_000L), date = day(22))
        val b = r.cheque(listOf(r.sale(1_300_000, date = day(22)) to 1_300_000L), date = day(22))
        val s = r.statement(listOf(day(24) to -1_400_000L, day(28) to -1_300_000L))
        val line = r.lineId(s, -1_400_000)
        r.returnOf(a, r.body(line = line, date = day(27))).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("date" to "OUT_OF_RANGE"), it.fieldErrors())
            it.andExpect(jsonPath("$.fieldErrors[0].params.min").value("2026-11-24"))
            it.andExpect(jsonPath("$.fieldErrors[0].params.max").value("2026-11-26"))
        }
        r.returnOf(b, r.body(line = r.lineId(s, -1_300_000))).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("date" to "OUT_OF_RANGE"), it.fieldErrors())
        }
        assertEquals(0L, r.returnCount(), "nothing recorded by the refusals")
        r.returned(a, r.body(line = line, date = day(26))).andExpect(jsonPath("$.return.returnDate").value("2026-11-26"))
    }

    @Test
    fun `TC-SAL-011-07 one posting per line, both ways (BR-TRE-016)`() {
        val c = company()
        val r = returns(c)
        val k = Corrections(till(c), { permissions -> signedIn(c.tenant, *permissions) })
        val (session, deposit) = k.closedWithDeposit()
        val first = r.cheque(listOf(r.sale(1_400_000, date = day(22)) to 1_400_000L), date = day(22))
        val second = r.cheque(listOf(r.sale(1_400_000, date = day(22)) to 1_400_000L), date = day(22))
        val s = r.statement(listOf(day(24) to -1_400_000L, day(25) to -1_400_000L))
        val lines = c.query("SELECT id FROM bank_statement_line WHERE statement_id = ? AND amount = -1400000 ORDER BY line_date", s)
        val moved = lines[0]["id"] as UUID
        val returnedFrom = lines[1]["id"] as UUID
        // A line a bank movement was recorded from, its match removed: no return from it.
        val movement = r.movementFrom(s, moved).also { check(it.httpStatus() == 201) { it.body() } }
        r.unmatch(s, UUID.fromString(movement.read("$.match.id"))).andExpect(status().isOk)
        r
            .returnOf(first, r.body(line = moved))
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("BANK_MOVEMENT"))
        // A line a return was recorded from, its match removed: no bank movement, card settlement nor deposit correction from it.
        r.returned(second, r.body(line = returnedFrom))
        val id = r.returnsOf(second).single()["id"].toString()
        r.unmatch(s, checkNotNull(r.matchOf(returnedFrom))).andExpect(status().isOk)
        r
            .movementFrom(s, returnedFrom)
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("RECEIPT_RETURN"))
            .andExpect(jsonPath("$.params.documentId").value(id))
        r.treasurer
            .post(
                "/api/v1/card-settlements",
                """{"statementLineId":"$returnedFrom","bankAccountId":"${c.bank}","date":"2026-11-26","processor":"VisaNet",""" +
                    """"processorReference":"LIQ-1","gross":1400000,"fee":0,"concept":"Liquidación"}""",
                key(),
            ).expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("RECEIPT_RETURN"))
            .andExpect(jsonPath("$.params.documentId").value(id))
        k
            .correct(session, deposit, k.body("FALTANTE", line = returnedFrom), by = k.reconciler)
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("RECEIPT_RETURN"))
            .andExpect(jsonPath("$.params.documentId").value(id))
        // The line matched again with its own return's line 1 (UC-TRE-011).
        r.match(s, listOf(returnedFrom), listOf(r.entryOf("RECEIPT_RETURN", id)["id"]!! to 1)).andExpect(status().isCreated)
        assertEquals(1, c.query("SELECT 1 FROM bank_movement").size, "nothing else written")
        assertEquals(0, c.query("SELECT 1 FROM card_settlement").size)
        assertEquals(0, c.query("SELECT 1 FROM cash_deposit_correction").size)
        assertEquals("CONTABILIZADO", r.status(first))
    }

    @Test
    fun `TC-SAL-011-08 a reconciled receipt is returned, a returned one is not voided (A2, UC-SAL-010 E3)`() {
        val c = company()
        var r = returns(c)
        val id = r.cheque(listOf(r.sale(250_000, date = day(22)) to 250_000L), date = day(22))
        val receiptEntry = r.entryOf("RECEIPT", id)["id"]!!
        val november = r.statement(listOf(day(24) to 250_000L))
        r.match(november, listOf(r.lineId(november, 250_000)), listOf(receiptEntry to 1)).andExpect(status().isCreated)
        r.close(november, 250_000).andExpect(status().isOk)
        val frozen = r.report(11).andExpect(status().isOk).read<Any>("$.groups")
        at(LocalDate.of(2026, 12, 4))
        r = returns(c)
        r.returned(id).andExpect(jsonPath("$.return.returnDate").value("2026-12-04"))
        r.desk
            .void(id, version = r.version(id))
            .expectError(409, "SAL_RECEIPT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("DEVUELTO"))
        assertEquals("POSTED", r.entryOf("RECEIPT", id)["status"], "the receipt's entry is not voided")
        assertEquals(frozen, r.report(11).andExpect(status().isOk).read<Any>("$.groups"), "November's frozen figures unchanged")
        // December: the return is a cheque out of the bank not yet cleared until its bank line is matched.
        r.statement(listOf(LocalDate.of(2026, 12, 3) to 1L), month = 12, opening = null)
        val groups = r.report(12).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.groups")
        val outstanding = groups.single { it["code"] == "CHEQUES_EN_CIRCULACION" }
        assertEquals(250_000L, outstanding["total"].long())
    }

    @Test
    fun `TC-SAL-011-09 the aging at a date (UC-SAL-006, BR-SAL-021)`() {
        val c = company()
        val d0 = LocalDate.of(2026, 11, 15)
        at(d0.minusDays(5))
        var r = returns(c)
        val sale = r.sale(100_000)
        val id = r.cheque(listOf(sale to 100_000L))
        at(d0.plusDays(2))
        r = returns(c)
        r.returned(id)
        at(d0.plusDays(8))
        r = returns(c)
        r.voidReturn(id).andExpect(status().isOk)
        at(d0.plusDays(10))
        r = returns(c)

        fun total(asOf: LocalDate): Long =
            r.treasurer
                .get(RECEIVABLES, "asOf" to asOf.toString(), "customerId" to c.credit.toString())
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.items")
                .sumOf { it["total"].long() }
        assertEquals(0L, total(d0), "collected at D")
        assertEquals(100_000L, total(d0.plusDays(3)), "returned at D + 3")
        val row =
            r.treasurer
                .get(RECEIVABLES, "asOf" to d0.plusDays(3).toString(), "customerId" to c.credit.toString())
                .read<Map<String, Any?>>("$.items[0]")
        assertEquals(100_000L, row["current"].long(), "aged from the sale's own due date (D - 5 + 30), current at D + 3")
        assertEquals(0L, total(d0.plusDays(10)), "collected again at D + 10, the return voided")
    }

    @Test
    fun `TC-SAL-011-10 lists, pages and the counter`() {
        val c = company()
        val r = returns(c)
        val first = r.sale(100_000)
        val second = r.sale(80_000)
        val returned = r.cheque(listOf(first to 100_000L, second to 30_000L))
        val other = r.sale(60_000)
        val posted = r.cheque(listOf(other to 20_000L))
        val voided = r.cheque(listOf(other to 10_000L))
        r.desk.void(voided).andExpect(status().isOk)
        r.returned(returned)
        val listed =
            r.treasurer
                .get(RECEIPTS, "status" to "DEVUELTO")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(returned))
                .andExpect(jsonPath("$.items[0].return.status").value("REGISTRADA"))
        assertNull(listed.read<Any?>("$.items[0].returns"), "every return only on the receipt's page")
        val page = r.treasurer.get("$RECEIPTS/$posted").andExpect(status().isOk)
        assertNull(page.read<Any?>("$.return"))
        assertEquals(0, page.read<List<Any>>("$.returns").size)
        r.treasurer
            .get("$RECEIPTS/$returned")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DEVUELTO"))
            .andExpect(jsonPath("$.return.status").value("REGISTRADA"))
            .andExpect(jsonPath("$.returns.length()").value(1))
            .andExpect(jsonPath("$.returns[0].status").value("REGISTRADA"))
        assertTrue(r.openSales().containsAll(listOf(first, second)), "both sales open again")
        r.treasurer
            .get("$SALES/$first")
            .andExpect(jsonPath("$.balance").value(100_000))
            .andExpect(jsonPath("$.receipts[?(@.id == '$returned')].status").value("DEVUELTO"))
        r.treasurer.get("$SALES/$second").andExpect(jsonPath("$.balance").value(80_000))
        val owed = 100_000L + 80_000 + 60_000 - 20_000
        assertEquals(owed, c.balance(), "the live credit sales less the posted receipts")
        r.treasurer.get("/api/v1/customers/${c.credit}").andExpect(jsonPath("$.receivablesBalance").value(owed))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-011-11 versions and keys (E6, E10)`() {
        val c = company()
        val r = returns(c)
        val id = r.cheque(listOf(r.sale(100_000) to 100_000L))
        r.returnOf(id, version = 0).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        r.returnOf(id, version = null).expectError(428, "VERSION_REQUIRED")
        r.treasurer
            .post("$RECEIPTS/$id/return", r.body(), ifMatch(1))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"))
        r.returnOf(id, r.body(extra = """"amount":1""")).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("amount" to "UNKNOWN_FIELD"), it.fieldErrors())
        }
        r.returnOf(id, """{"reason":"  "}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("reason" to "REQUIRED"), it.fieldErrors())
        }
        r
            .returnOf(
                id,
                r.body(reason = "x".repeat(501), line = null, extra = """"statementLineId":"abc""""),
            ).expectError(400, "VALIDATION_FAILED")
            .also {
                assertEquals(setOf("reason" to "TOO_LONG", "statementLineId" to "INVALID_FORMAT"), it.fieldErrors())
            }
        val same = key()
        val once = r.returnOf(id, key = same, version = 1).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        val twice = r.returnOf(id, key = same, version = 1).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals(once.body(), twice.body(), "the stored answer")
        assertEquals(1L, r.returnCount(), "one return")
        assertEquals(1L, r.egCounter(), "one entry, one number")
        r.returnOf(id, r.body(reason = "Otro motivo"), key = same, version = 1).expectError(422, "IDEMPOTENCY_KEY_REUSED")
    }

    @Test
    fun `TC-SAL-011-12 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val ra = returns(a)
        val rb = returns(b)
        val id = ra.cheque(listOf(ra.sale(100_000) to 100_000L))
        rb.returnOf(id, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        rb.returnOf("abc", version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        ra
            .returnOf(id, by = ra.accountant)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("receipt.return"))
        ra
            .returnOf(id, by = a.seller)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("receipt.return"))
        assertEquals("CONTABILIZADO", ra.status(id))
        assertEquals(0L, ra.returnCount())
        assertEquals(0L, rb.returnCount())
    }

    @Test
    fun `TC-SAL-011-15 the journal does not void it (UC-JRN-003, UC-JRN-004)`() {
        val c = company()
        val r = returns(c)
        val id = r.cheque(listOf(r.sale(100_000) to 100_000L))
        r.returned(id)
        val stored = r.returnsOf(id).single()
        val entry = stored["entry_id"]
        val journal = signedIn(c.tenant, "journal.read", "journal.void")
        journal
            .get("/api/v1/journal-entries/$entry")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.document.type").value("RECEIPT_RETURN"))
            .andExpect(jsonPath("$.document.id").value(stored["id"].toString()))
        journal
            .post("/api/v1/journal-entries/$entry/void", """{"reason":"Error"}""", ifMatch(1))
            .expectError(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
            .andExpect(jsonPath("$.params.documentType").value("RECEIPT_RETURN"))
        assertEquals("POSTED", r.entryOf("RECEIPT_RETURN", stored["id"]!!)["status"])
        assertEquals("REGISTRADA", r.returnsOf(id).single()["status"])
    }

    @Test
    fun `TC-SAL-011-16 what each reader sees (UC-SAL-008, UC-TRE-021)`() {
        val c = company()
        val r = returns(c)
        val id = r.cheque(listOf(r.sale(1_400_000, date = day(22)) to 1_400_000L), date = day(22), cheque = "004512")
        val s = r.statement(listOf(day(24) to -1_400_000L))
        r.returned(id, r.body(line = r.lineId(s, -1_400_000)))
        r.treasurer
            .get("$RECEIPTS/$id")
            .andExpect(jsonPath("$.return.statementLine.statementId").value(s.toString()))
            .andExpect(jsonPath("$.return.statementLine.month").value(11))
            .andExpect(jsonPath("$.return.reconciliation.month").value(11))
            .andExpect(jsonPath("$.return.reconciliation.statementStatus").value("ABIERTO"))
            .andExpect(jsonPath("$.bankAccount.id").value(c.bank.toString()))
        val seen = r.accountant.get("$RECEIPTS/$id").andExpect(status().isOk)
        val shown = seen.read<Map<String, Any?>>("$.return")
        assertFalse(shown.containsKey("statementLine"), "no statementLine key without bank.read")
        assertFalse(seen.read<Map<String, Any?>>("$").containsKey("bankAccount"))
        assertEquals(11, (shown["reconciliation"] as Map<*, *>)["month"])
        val items =
            r.treasurer
                .get("/api/v1/bank-statements/$s/book-items", "matched" to "true")
                .read<List<Map<String, Any?>>>("$.items")
        val item = items.single { (it["amount"] as Number).toLong() == -1_400_000L }
        assertEquals("RECEIPT_RETURN", (item["document"] as Map<*, *>)["type"])
        assertEquals(r.returnsOf(id).single()["id"].toString(), (item["document"] as Map<*, *>)["id"])
        assertEquals("004512", item["bankReference"])
        assertEquals(c.query("SELECT legal_name FROM customer WHERE id = ?", c.credit).single()["legal_name"], item["party"])
    }

    @Test
    fun `TC-SAL-011-17 a stopped customer owes again (A3)`() {
        val c = company()
        val r = returns(c)
        val customer = c.customer()
        val sale = r.sale(75_000, customer = customer)
        val id = r.cheque(listOf(sale to 75_000L), customer = customer)
        assertEquals(0L, c.balance(customer))
        val blocker = signedIn(c.tenant, "customer.read", "customer.block")
        blocker
            .post(
                "/api/v1/customers/$customer/stop",
                """{"status":"INACTIVO","reason":"Sin operaciones"}""",
                ifMatch(customerVersion(c, customer)),
            ).andExpect(status().isOk)
        r.returned(id)
        assertEquals(75_000L, c.balance(customer), "owed again while INACTIVO")
        assertEquals("INACTIVO", c.query("SELECT status FROM customer WHERE id = ?", customer).single()["status"])
        blocker
            .post("/api/v1/customers/$customer/reactivate", null, ifMatch(customerVersion(c, customer)))
            .andExpect(status().isOk)
        r.cheque(listOf(sale to 75_000L), customer = customer)
        assertEquals(0L, c.balance(customer))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    private fun customerVersion(
        c: SalesCompany,
        customer: UUID,
    ): Long = c.query("SELECT version FROM customer WHERE id = ?", customer).single()["version"].long()
}
