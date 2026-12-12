package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.TestDimensions
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-SAL-009: recording a receipt (increment 7b-2). */
class ReceiptRecordApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-009-02 a cash receipt of two sales posts its entry (UC-JRN-003, UC-JRN-004)`() {
        val c = company()
        val d = desk(c)
        val cc = """"costCenterId":"${c.cc}""""
        val first = d.sale(1_100_000, extra = cc)
        val second = d.sale(550_000, extra = cc)
        val before = c.balance()
        val year = c.today().year
        val answer =
            d
                .record(d.body(listOf(first to 1_100_000L, second to 300_000L), amount = 1_400_000))
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
        val id = answer.read<String>("$.id")
        answer.andExpect(header().string("Location", "$RECEIPTS/$id"))
        assertEquals("REC-$year-000001", answer.read<String>("$.number"))
        assertEquals("CONTABILIZADO", answer.read<String>("$.status"))
        assertEquals(c.account(Codes.CASH).toString(), answer.read<String>("$.debitAccount.id"))
        assertNull(answer.read<Any?>("$.bankAccount"))
        assertEquals(listOf(0L, 250_000L), answer.read<List<Number>>("$.applications[*].sale.balance").map { it.toLong() })
        val entry = c.entries(id).single()
        assertEquals("POSTED", entry["status"])
        assertEquals("IN", entry["type"])
        assertEquals("SALES", entry["origin"])
        assertEquals("RECEIPT", entry["document_type"])
        assertEquals("MAIN", entry["document_purpose"])
        assertEquals(answer.read<String>("$.number"), entry["reference"])
        assertEquals(c.today().toString(), entry["entry_date"].toString())
        assertEquals(answer.read<String>("$.entry.number"), entry["number"])
        assertEquals(true, (entry["number"] as String).startsWith("IN-$year-"))
        val lines = c.entryLines(entry["id"])
        assertEquals(
            listOf(Triple(Codes.CASH, 1_400_000L, 0L), Triple(Codes.RECEIVABLES, 0L, 1_100_000L), Triple(Codes.RECEIVABLES, 0L, 300_000L)),
            lines.map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        assertEquals(listOf(null, c.b1, c.b1), lines.map { it["branch_id"] })
        assertEquals(listOf(null, c.cc, c.cc), lines.map { it["cost_center_id"] })
        assertEquals(0L, d.saleBalance(first))
        assertEquals(250_000L, d.saleBalance(second))
        assertEquals(before - 1_400_000, c.balance())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        // UC-JRN-003 names the document; UC-JRN-004 refuses to void the entry alone (BR-JRN-014).
        val journal = d.treasurer.get("/api/v1/journal-entries/${entry["id"]}").andExpect(status().isOk)
        assertEquals("RECEIPT", journal.read<String>("$.document.type"))
        assertEquals(id, journal.read<String>("$.document.id"))
        val version = journal.read<Number>("$.version")
        signedIn(c.tenant, "journal.read", "journal.void")
            .post("/api/v1/journal-entries/${entry["id"]}/void", """{"reason":"Prueba"}""", ifMatch(version))
            .expectError(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
            .also {
                assertEquals("RECEIPT", it.read<String>("$.params.documentType"))
                assertEquals(id, it.read<String>("$.params.documentId"))
            }
        assertEquals("POSTED", c.entries(id).single()["status"])
        assertEquals(UUID.fromString(id), c.query("SELECT id FROM receipt WHERE status = 'CONTABILIZADO'").single()["id"])
    }

    @Test
    fun `TC-SAL-009-03 bank forms (UC-TRE-004 E6)`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(1_000_000)
        assertEquals(false, c.query("SELECT has_movements FROM bank_account WHERE id = ?", c.bank).single()["has_movements"])
        listOf("TRANSFERENCIA", "DEPOSITO", "CHEQUE").forEach { form ->
            val answer = d.record(d.body(listOf(sale to 100_000L), form = form, bank = c.bank)).andExpect(status().isCreated)
            assertEquals(c.account(Codes.BANK).toString(), answer.read<String>("$.debitAccount.id"))
            assertEquals(c.bank.toString(), answer.read<String>("$.bankAccount.id"))
            assertEquals(Codes.BANK, c.entryLines(c.entries(answer.read("$.id")).single()["id"]).first()["code"])
            if (form == "TRANSFERENCIA") {
                assertEquals(true, c.query("SELECT has_movements FROM bank_account WHERE id = ?", c.bank).single()["has_movements"])
                // UC-TRE-004 then refuses a change of its ledger account (BR-TRE-002, BR-TRE-008).
                val manager = signedIn(c.tenant, "bank.read", "bank_account.update")
                val version = manager.get("/api/v1/bank-accounts/${c.bank}").read<Number>("$.version")
                manager
                    .patch("/api/v1/bank-accounts/${c.bank}", """{"ledgerAccountId":"${c.account(Codes.OTHER_BANK)}"}""", "\"$version\"")
                    .expectError(409, "TRE_BANK_ACCOUNT_HAS_MOVEMENTS")
            }
        }
        // Two cheques with the same number (cheques of different banks may share one).
        repeat(
            2,
        ) { d.record(d.body(listOf(sale to 1_000L), form = "CHEQUE", bank = c.bank, reference = "000123")).andExpect(status().isCreated) }
        // UC-TRE-005 lists no bank movement for them (BR-TRE-004).
        assertEquals(
            0,
            d.treasurer
                .get("/api/v1/bank-movements", "bankAccountId" to c.bank.toString())
                .read<List<Any>>("$.items")
                .size,
        )

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = d.record(body).expectError(400, "VALIDATION_FAILED").also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused(d.body(listOf(sale to 1_000L), form = "TRANSFERENCIA", bank = c.closedBank), "bankAccountId" to "REFERENCE_INACTIVE")
        refused(d.body(listOf(sale to 1_000L), form = "TRANSFERENCIA", bank = UUID.randomUUID()), "bankAccountId" to "REFERENCE_NOT_FOUND")
        refused(d.body(listOf(sale to 1_000L), form = "EFECTIVO", bank = c.bank), "bankAccountId" to "NOT_ALLOWED_VALUE")
        refused(d.body(listOf(sale to 1_000L), form = "DEPOSITO"), "bankAccountId" to "REQUIRED")
        refused(
            d.body(listOf(sale to 1_000L), form = "CHEQUE", bank = c.bank, reference = null),
            "reference" to "REQUIRED",
        )
        assertEquals(1_000_000L - 302_000L, d.saleBalance(sale))
    }

    @Test
    fun `TC-SAL-009-04 a bank form needs bank-read (E4)`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        d.record(d.body(listOf(sale to 10_000L)), by = d.contador).andExpect(status().isCreated)
        val numbered = c.counter("REC")
        d
            .record(d.body(listOf(sale to 10_000L), form = "TRANSFERENCIA", bank = c.bank), by = d.contador)
            .expectError(403, "AUTH_FORBIDDEN")
            .also { assertEquals("bank.read", it.read<String>("$.params.permission")) }
        assertEquals(numbered, c.counter("REC"))
        assertEquals(false, c.query("SELECT has_movements FROM bank_account WHERE id = ?", c.bank).single()["has_movements"])
        assertEquals(1, d.receiptCount())
    }

    @Test
    fun `TC-SAL-009-05 each sale's own receivables account is credited (BR-SAL-019)`() {
        val c = company()
        val d = desk(c)
        val customer = c.customer(receivables = Codes.RECEIVABLES_SIBLING)
        val first = d.sale(100_000, customer = customer)
        // A sensitive change, approved again: the customer's own receivables account is now another one.
        c.owner(
            "UPDATE customer SET receivables_account_id = '${c.account(Codes.RECEIVABLES_THIRD)}', version = version + 1 " +
                "WHERE id = '$customer'",
        )
        val second = d.sale(50_000, customer = customer)
        val id = d.recorded(d.body(listOf(first to 100_000L, second to 50_000L), customer = customer))
        assertEquals(
            listOf(Codes.CASH, Codes.RECEIVABLES_SIBLING, Codes.RECEIVABLES_THIRD),
            c.entryLines(c.entries(id).single()["id"]).map { it["code"] },
        )
    }

    @Test
    fun `TC-SAL-009-06 the copied values are not refused (BR-JRN-016)`() {
        val c = company()
        val d = desk(c)
        val withCostCenter = d.sale(10_000, extra = """"costCenterId":"${c.cc}"""")
        TestDimensions.setActive(c.tenant, "cost_center", c.cc, false)
        val inactiveCustomer = c.customer(receivables = Codes.RECEIVABLES_SIBLING)
        val onInactive = d.sale(20_000, customer = inactiveCustomer)
        // A balance-sheet account with a balance is inactivated through the screen only at zero (BR-COA-009): the fixture sets its guard aside.
        c.owner(
            "ALTER TABLE account DISABLE TRIGGER account_status_guard_tg",
            "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '${Codes.RECEIVABLES_SIBLING}'",
            "ALTER TABLE account ENABLE TRIGGER account_status_guard_tg",
        )
        val requiringCustomer = c.customer(receivables = Codes.RECEIVABLES_THIRD)
        val onRequiring = d.sale(30_000, customer = requiringCustomer)
        c.owner("UPDATE account SET require_project = true, version = version + 1 WHERE code = '${Codes.RECEIVABLES_THIRD}'")
        listOf(Triple(withCostCenter, c.credit, Codes.RECEIVABLES), Triple(onInactive, inactiveCustomer, Codes.RECEIVABLES_SIBLING))
            .plus(Triple(onRequiring, requiringCustomer, Codes.RECEIVABLES_THIRD))
            .forEach { (sale, customer, code) ->
                val amount = d.saleBalance(sale)
                val id = d.recorded(d.body(listOf(sale to amount), customer = customer))
                val credit = c.entryLines(c.entries(id).single()["id"])[1]
                assertEquals(code, credit["code"])
                assertEquals(amount, credit["credit"])
                if (sale == withCostCenter) assertEquals(c.cc, credit["cost_center_id"])
            }
        // The receipt's own debit line keeps every test: the cash account set to require a cost centre refuses the next one.
        val fourth = d.sale(5_000)
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE code = '${Codes.CASH}'")
        val numbered = c.counter("REC")
        val entries = c.counter("IN")
        d
            .record(d.body(listOf(fourth to 5_000L)))
            .expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .also { assertEquals(1, it.read<Number>("$.params.line").toInt()) }
        assertEquals(numbered, c.counter("REC"))
        assertEquals(entries, c.counter("IN"))
        assertEquals(3, d.receiptCount())
    }

    @Test
    fun `TC-SAL-009-07 which sales can be collected (E3, E6, BR-SAL-011)`() {
        val c = company()
        val d = desk(c)
        val other = c.customer()
        mode(SimulatedMode.UNREACHABLE)
        val pending = c.issued(c.body(listOf(c.line(c.service, 1000, 10_000))))
        mode(SimulatedMode.SUCCEED)
        val voidPending = d.sale(11_000)
        mode(SimulatedMode.UNREACHABLE)
        c.void(voidPending).andExpect(status().isOk)
        mode(SimulatedMode.REJECT)
        val rejected = c.issued(c.body(listOf(c.line(c.service, 1000, 12_000))))
        mode(SimulatedMode.SUCCEED)
        val voided = d.sale(13_000)
        c.void(voided).andExpect(status().isOk)
        val cash = c.issued(c.cash(listOf(c.line(c.service, 1000, 14_000)), customer = c.credit))
        val foreign = d.sale(15_000, customer = other)
        val good = d.sale(16_000)
        val numbered = c.counter("REC")
        listOf(
            pending to ("EMITIDA" to "PENDIENTE"),
            voidPending to ("EMITIDA" to "ANULACION_PENDIENTE"),
            rejected to ("ANULADA" to "RECHAZADO"),
            voided to ("ANULADA" to "ANULADO"),
        ).forEach { (sale, state) ->
            d.record(d.body(listOf(good to 1_000L, sale to 1_000L))).expectError(409, "SAL_SALE_NOT_COLLECTABLE").also {
                assertEquals(2, it.read<Number>("$.params.line").toInt())
                assertEquals(c.sale(sale).read<String>("$.number"), it.read<String>("$.params.sale"))
                assertEquals(state, it.read<String>("$.params.status") to it.read<String>("$.params.felStatus"))
            }
        }
        listOf(cash, foreign).forEach {
            d.record(d.body(listOf(it to 1_000L))).expectError(400, "VALIDATION_FAILED").also { answer ->
                assertEquals(setOf("applications[0].saleId" to "REFERENCE_NOT_ALLOWED"), answer.fieldErrors())
            }
        }
        d.record(d.body(listOf(UUID.randomUUID().toString() to 1_000L))).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("applications[0].saleId" to "REFERENCE_NOT_FOUND"), it.fieldErrors())
        }
        d.record(d.body(listOf(good to 1_000L, good to 1_000L))).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("applications[1].saleId" to "NOT_UNIQUE"), it.fieldErrors())
        }
        assertEquals(numbered, c.counter("REC"))
        assertEquals(0, d.receiptCount())
        // Once the worker certifies the pending sale, the same receipt is recorded.
        runWorkerFor(c)
        assertEquals("CERTIFICADO", TestQuery.fel(c, pending))
        d.record(d.body(listOf(good to 1_000L, pending to 1_000L))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-009-08 partial applications and the balance (E7, A2)`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        val number = c.sale(sale).read<String>("$.number")
        d.record(d.body(listOf(sale to 100_001L))).expectError(422, "SAL_RECEIPT_ABOVE_BALANCE").also {
            assertEquals(1, it.read<Number>("$.params.line").toInt())
            assertEquals(number, it.read<String>("$.params.sale"))
            assertEquals(100_000, it.read<Number>("$.params.balance").toInt())
            assertEquals(100_001, it.read<Number>("$.params.amount").toInt())
        }
        val firstId = d.recorded(d.body(listOf(sale to 60_000L)))

        fun listed(vararg q: Pair<String, String>) =
            c.accountant.get(SALES, "customerId" to c.credit.toString(), *q).read<List<Map<String, Any?>>>("$.items")
        assertEquals(40_000L, listed().single { it["id"] == sale }["balance"].long())
        assertTrue(listed("open" to "true").any { it["id"] == sale })
        val numbered = c.counter("REC")
        d.record(d.body(listOf(sale to 40_001L))).expectError(422, "SAL_RECEIPT_ABOVE_BALANCE").also {
            assertEquals(40_000, it.read<Number>("$.params.balance").toInt())
        }
        assertEquals(numbered, c.counter("REC"))
        val secondId = d.recorded(d.body(listOf(sale to 40_000L)))
        assertEquals(0L, listed().single { it["id"] == sale }["balance"].long())
        assertFalse(listed("open" to "true").any { it["id"] == sale })
        assertEquals(listOf(secondId, firstId), d.treasurer.get("$SALES/$sale").read<List<String>>("$.receipts[*].id"))
        assertEquals(2, d.receiptCount())
    }

    @Test
    fun `TC-SAL-009-09 the amount is applied in full (E5)`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        listOf(50_000L, 30_000L).forEach { amount ->
            d.record(d.body(listOf(sale to 40_000L), amount = amount)).expectError(422, "SAL_RECEIPT_UNAPPLIED").also {
                assertEquals(amount, it.read<Number>("$.params.amount").toLong())
                assertEquals(40_000, it.read<Number>("$.params.applied").toInt())
            }
        }
        assertEquals(0, d.receiptCount())
        assertEquals(100_000L, d.saleBalance(sale))
    }

    @Test
    fun `TC-SAL-009-10 dates, periods and numbers`() {
        // Issued while the clock reads each sale's date; the receipts at 2027-01-05 (Guatemala).
        val c = company(years = listOf(2026, 2027))
        val second = company(years = listOf(2026))
        val november = LocalDate.of(2026, 11, 20)
        clock.setTo(Instant.parse("2026-11-20T18:00:00Z"))
        val novemberSale = c.issue(c.body(listOf(c.line(c.service, 1000, 50_000)), date = november), by = fresh(c)).read<String>("$.id")
        clock.setTo(Instant.parse("2026-12-20T18:00:00Z"))
        val decemberSale =
            c.issue(c.body(listOf(c.line(c.service, 1000, 50_000)), date = LocalDate.of(2026, 12, 20)), by = fresh(c)).read<String>("$.id")
        val secondSale =
            second
                .issue(
                    second.body(listOf(second.line(second.service, 1000, 50_000)), date = LocalDate.of(2026, 12, 20)),
                    by = fresh(second),
                ).read<String>("$.id")
        clock.setTo(Instant.parse("2027-01-05T18:00:00Z"))
        c.closePeriod(2026, 11)
        val d = desk(c)
        val december = d.record(d.body(listOf(decemberSale to 10_000L), date = LocalDate.of(2026, 12, 31))).andExpect(status().isCreated)
        assertEquals("REC-2026-000001", december.read<String>("$.number"))
        assertTrue(december.read<String>("$.entry.number").startsWith("IN-2026-"))
        val january = d.record(d.body(listOf(decemberSale to 10_000L), date = LocalDate.of(2027, 1, 5))).andExpect(status().isCreated)
        assertEquals("REC-2027-000001", january.read<String>("$.number"))
        assertTrue(january.read<String>("$.entry.number").startsWith("IN-2027-"))
        val numbered2026 = c.counter("REC", 2026)
        val numbered2027 = c.counter("REC", 2027)
        val in2026 = c.counter("IN", 2026)
        listOf(
            LocalDate.of(2027, 1, 6) to ("max" to "2027-01-05"),
            LocalDate.of(2025, 12, 31) to ("min" to "2026-01-01"),
            LocalDate.of(2026, 12, 19) to ("min" to "2026-12-20"),
        ).forEach { (date, bound) ->
            d.record(d.body(listOf(decemberSale to 1_000L), date = date)).expectError(400, "VALIDATION_FAILED").also {
                assertEquals(setOf("receiptDate" to "OUT_OF_RANGE"), it.fieldErrors())
                assertEquals(bound.second, it.read<String>("$.fieldErrors[0].params.${bound.first}"))
            }
        }
        // Since slice 13b (BR-JRN-018) a receipt of closed November posts today, in January 2027, and keeps its number of 2026.
        val late = d.record(d.body(listOf(novemberSale to 1_000L), date = november)).andExpect(status().isCreated)
        assertTrue(late.read<String>("$.number").startsWith("REC-2026-"))
        assertTrue(late.read<String>("$.entry.number").startsWith("IN-2027-"))
        // A November sale is collected in December: its receipt posts in December.
        d.record(d.body(listOf(novemberSale to 1_000L), date = LocalDate.of(2026, 12, 31))).andExpect(status().isCreated)
        assertEquals(numbered2026!! + 2, c.counter("REC", 2026))
        assertEquals(numbered2027, c.counter("REC", 2027))
        assertEquals(in2026!! + 1, c.counter("IN", 2026))
        val e = desk(second)
        e
            .record(
                e.body(listOf(secondSale to 1_000L), customer = second.credit, date = LocalDate.of(2027, 1, 5)),
            ).expectError(409, "JRN_PERIOD_MISSING")
        assertNull(second.counter("REC", 2027))
    }

    @Test
    fun `TC-SAL-009-11 invalid body`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(10_000)
        val many = (1..51).map { UUID.randomUUID().toString() to 1L }

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = d.record(body).expectError(400, "VALIDATION_FAILED").also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused(d.body(emptyList(), amount = 1), "applications" to "OUT_OF_RANGE")
        refused(d.body(many), "applications" to "OUT_OF_RANGE")
        refused(
            """{"customerId":"${c.credit}","receiptDate":"${c.today()}","form":"EFECTIVO","branchId":"${c.b1}","amount":1,"applications":[{}]}""",
            "applications[0].saleId" to "REQUIRED",
            "applications[0].amount" to "REQUIRED",
        )
        refused(d.body(listOf(sale to 1L), amount = 0), "amount" to "OUT_OF_RANGE")
        refused(d.body(listOf(sale to 0L), amount = 1), "applications[0].amount" to "OUT_OF_RANGE")
        val other = d.sale(10_000)
        refused(d.body(listOf(sale to 600_000_000_000L, other to 600_000_000_000L), amount = 1), "applications" to "OUT_OF_RANGE")
        refused(d.body(listOf(sale to 1L), form = "TARJETA", reference = null), "form" to "NOT_ALLOWED_VALUE")
        refused(d.body(listOf(sale to 1L), form = "CHEQUE", bank = c.bank, reference = "12#3"), "reference" to "INVALID_FORMAT")
        refused(d.body(listOf(sale to 1L), form = "CHEQUE", bank = c.bank, reference = "1".repeat(41)), "reference" to "TOO_LONG")
        refused(d.body(listOf(sale to 1L), extra = """"notes":"${"n".repeat(501)}""""), "notes" to "TOO_LONG")
        refused(d.body(listOf(sale to 1L), extra = """"currency":"USD""""), "currency" to "NOT_ALLOWED_VALUE")
        refused(d.body(listOf(sale to 1L), extra = """"status":"ANULADO""""), "status" to "UNKNOWN_FIELD")
        refused(d.body(listOf(sale to 1L), extra = """"debitAccountId":"${c.account(Codes.CASH)}""""), "debitAccountId" to "UNKNOWN_FIELD")
        refused(d.body(listOf(sale to 1L), extra = """"number":"REC-1""""), "number" to "UNKNOWN_FIELD")
        refused(
            """{"customerId":"${c.credit}","receiptDate":"${c.today()}","form":"EFECTIVO","branchId":"${c.b1}","amount":1,""" +
                """"applications":[{"saleId":"$sale","amount":1,"lineNo":1}]}""",
            "applications[0].lineNo" to "UNKNOWN_FIELD",
        )
        // Every error in one answer.
        refused(
            """{"receiptDate":"25/11/2026","form":"TARJETA","amount":0,"foo":1,"applications":[]}""",
            "customerId" to "REQUIRED",
            "receiptDate" to "INVALID_FORMAT",
            "form" to "NOT_ALLOWED_VALUE",
            "amount" to "OUT_OF_RANGE",
            "foo" to "UNKNOWN_FIELD",
            "applications" to "OUT_OF_RANGE",
        )
        assertEquals(0, d.receiptCount())
    }

    @Test
    fun `TC-SAL-009-12 the cash account is missing (E8)`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(10_000)
        c.role("CASH", null)
        d.record(d.body(listOf(sale to 1_000L))).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING").also {
            assertEquals("CASH", it.read<String>("$.params.role"))
        }
        assertEquals(0, d.receiptCount())
        d.record(d.body(listOf(sale to 1_000L), form = "DEPOSITO", bank = c.bank)).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-009-13 a customer not active is collected (A4)`() {
        val c = company()
        val d = desk(c)
        val manager = signedIn(c.tenant, "customer.read", "customer.update")
        val reviewer = signedIn(c.tenant, "customer.read", "customer.review")
        val changed = c.customer()
        val rejected = c.customer()
        val changedSale = d.sale(10_000, customer = changed)
        val rejectedSale = d.sale(20_000, customer = rejected)
        listOf(changed, rejected).forEach { customer ->
            val version = manager.get("/api/v1/customers/$customer").read<Number>("$.version")
            manager.patch("/api/v1/customers/$customer", """{"creditLimit":6000000}""", "\"$version\"").andExpect(status().isOk)
        }
        val version = reviewer.get("/api/v1/customers/$rejected").read<Number>("$.version")
        reviewer.post("/api/v1/customers/$rejected/reject", """{"reason":"Datos incompletos"}""", ifMatch(version)).andExpect(status().isOk)
        assertEquals("PENDIENTE_VALIDACION", c.query("SELECT status FROM customer WHERE id = ?", changed).single()["status"])
        assertEquals("RECHAZADO", c.query("SELECT status FROM customer WHERE id = ?", rejected).single()["status"])
        d.record(d.body(listOf(changedSale to 10_000L), customer = changed)).andExpect(status().isCreated)
        d.record(d.body(listOf(rejectedSale to 5_000L), customer = rejected)).andExpect(status().isCreated)
        assertEquals(0L, c.balance(changed))
        assertEquals(15_000L, c.balance(rejected))
    }

    @Test
    fun `TC-SAL-009-14 idempotent replay and audit`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        val body = d.body(listOf(sale to 25_000L))
        val idempotency = key()
        val first = d.record(body, key = idempotency).andExpect(status().isCreated)
        val replay = d.record(body, key = idempotency).andExpect(status().isCreated)
        assertEquals(first.body(), replay.body())
        d.record(d.body(listOf(sale to 26_000L)), key = idempotency).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        d.treasurer.post(RECEIPTS, body).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("Idempotency-Key" to "REQUIRED"), it.fieldErrors())
        }
        assertEquals(1, d.receiptCount())
        assertEquals(1L, c.counter("REC"))
        assertEquals(1, c.entries(first.read("$.id")).size)
        val event = auditEvents(c.tenant, "receipt.record").single()
        assertEquals("INFO", event.severity)
        val after = event.after!!

        fun <T> field(path: String): T = JsonPath.read(after, path)
        assertEquals(first.read<String>("$.number"), field<String>("$.number"))
        assertEquals(c.query("SELECT code FROM customer WHERE id = ?", c.credit).single()["code"], field<String>("$.customer"))
        assertEquals(c.today().toString(), field<String>("$.receiptDate"))
        assertEquals("EFECTIVO", field<String>("$.form"))
        assertTrue(after.contains("\"bankAccount\"") && after.contains("\"reference\""))
        assertEquals(25_000L, field<Number>("$.amount").toLong())
        assertEquals(first.read<String>("$.entry.number"), field<String>("$.entry"))
        assertEquals(c.sale(sale).read<String>("$.number"), field<String>("$.sales[0].sale"))
        assertEquals(25_000L, field<Number>("$.sales[0].amount").toLong())
        assertEquals(1, auditEvents(c.tenant, "journal_entry.post").count { it.after!!.contains("\"RECEIPT\"") })
    }

    @Test
    fun `TC-SAL-009-15 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val da = desk(a)
        val db = desk(b)
        val sale = da.sale(10_000)
        db
            .record(db.body(listOf(sale to 1_000L), customer = a.credit, form = "TRANSFERENCIA", bank = a.bank))
            .expectError(400, "VALIDATION_FAILED")
            .also {
                assertEquals(
                    setOf(
                        "customerId" to "REFERENCE_NOT_FOUND",
                        "applications[0].saleId" to "REFERENCE_NOT_FOUND",
                        "bankAccountId" to "REFERENCE_NOT_FOUND",
                    ),
                    it.fieldErrors(),
                )
            }
        listOf(a.seller, da.finance).forEach {
            da.record(da.body(listOf(sale to 1_000L)), by = it).expectError(403, "AUTH_FORBIDDEN").also { answer ->
                assertEquals(RECEIPT_CREATE, answer.read<String>("$.params.permission"))
            }
        }
        assertEquals(0, da.receiptCount())
        assertEquals(0, db.receiptCount())
    }

    @Test
    fun `TC-SAL-009-22 a transfer's or deposit's reference once per bank account (E13, BR-TRE-018)`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(1_000_000)
        val first = d.recorded(d.body(listOf(sale to 1_000L), form = "TRANSFERENCIA", bank = c.bank, reference = "T-88"))
        val count = d.receiptCount()
        d
            .record(d.body(listOf(sale to 1_000L), form = "TRANSFERENCIA", bank = c.bank, reference = "t-8 8"))
            .expectError(409, "TRE_REFERENCE_DUPLICATE")
            .also {
                assertEquals("RECEIPT", it.read<String>("$.params.documentType"))
                assertEquals(first, it.read<String>("$.params.documentId"))
            }
        assertEquals(count, d.receiptCount())
        d.record(d.body(listOf(sale to 1_000L), form = "DEPOSITO", bank = c.bank, reference = "T-88")).andExpect(status().isCreated)
        // A customer's cheque claims nothing: the number is its drawer bank's.
        repeat(2) {
            d.record(d.body(listOf(sale to 1_000L), form = "CHEQUE", bank = c.bank, reference = "88")).andExpect(status().isCreated)
        }
        d.void(first).andExpect(status().isOk)
        assertNotNull(c.query("SELECT released_at FROM bank_reference WHERE document_id = ?::uuid", first).single()["released_at"])
        d.record(d.body(listOf(sale to 1_000L), form = "TRANSFERENCIA", bank = c.bank, reference = "T-88")).andExpect(status().isCreated)
    }

    /** A new signed-in seller of [company], for a request made after a move of the clock. */
    private fun fresh(company: SalesCompany) = signedIn(company.tenant, SALE_READ, SALE_CREATE, "bank.read", CASH_OPERATE)
}
