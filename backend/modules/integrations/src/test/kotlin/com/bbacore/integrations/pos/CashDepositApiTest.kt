package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.Codes
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.httpStatus
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-POS-004 (a session's deposit) and UC-POS-006 (its void), with the 7d change of UC-TRE-007 (no bank movement against cash). */
class CashDepositApiTest : SaleTestBase() {
    private fun SalesCompany.deposits() = query("SELECT count(*) AS n FROM cash_deposit").single()["n"] as Long

    private fun SalesCompany.entryOfDeposit(deposit: String) =
        query("SELECT * FROM journal_entry WHERE document_id = ?::uuid AND document_type = 'CASH_DEPOSIT'", deposit).single()

    private fun SalesCompany.hasMovements(bank: UUID) =
        query("SELECT has_movements FROM bank_account WHERE id = ?", bank).single()["has_movements"] as Boolean

    /**
     * An open session of [by] at [branch] whose expected cash is [expected]: float 0 and one cash sale of it, since only the documents'
     * cash is deposited (BR-POS-002, M1 (a) of the 7d fix round).
     */
    private fun PosDesk.drawer(
        expected: Long,
        by: com.bbacore.testsupport.TestClient = cashier,
        branch: UUID = c.b1,
    ): String = opened(by, branch).also { sold(expected, by, branch) }

    @Test
    fun `TC-POS-004-02 the deposit posts to transit and leaves the bank account unmarked`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(500_000)
        assertEquals(false, c.hasMovements(c.bank))
        val answer =
            t
                .deposit(id, 300_000, slip = "BOL-778812")
                .andExpect(status().isCreated)
                .andExpect(header().string("Location", "/api/v1/cash-sessions/$id"))
        assertEquals(200_000, answer.read<Number>("$.expectedCash").toInt())
        assertEquals(300_000, answer.read<Number>("$.deposits").toInt())
        val deposit = answer.read<String>("$.cashDeposits[0].id")
        val entry = c.entryOfDeposit(deposit)
        assertEquals("IN", entry["type"])
        assertEquals("SALES", entry["origin"])
        assertEquals("MAIN", entry["document_purpose"])
        assertEquals("BOL-778812", entry["reference"])
        assertEquals("POSTED", entry["status"])
        assertEquals(c.today(), (entry["entry_date"] as java.sql.Date).toLocalDate())
        assertTrue((entry["number"] as String).startsWith("IN-${c.today().year}-"))
        val lines = c.entryLines(entry["id"])
        assertEquals(
            listOf(Triple(PosDesk.TRANSIT, 300_000L, 0L), Triple(Codes.CASH, 0L, 300_000L)),
            lines.map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        assertTrue(lines.all { it["branch_id"] == c.b1 && it["cost_center_id"] == null })
        // Slice 14e (BR-POS-015): in transit until its confirmation, which marks the bank it credits (BR-TRE-008); no bank movement.
        assertEquals(false, c.hasMovements(c.bank))
        assertEquals("EN_TRANSITO", answer.read("$.cashDeposits[0].status"))
        assertEquals(true, answer.read("$.cashDeposits[0].inTransit"))
        assertEquals(0, answer.read<Number>("$.cashDeposits[0].ageDays").toInt())
        assertEquals(emptyList<Any>(), answer.read<List<Any>>("$.cashDeposits[0].confirmations"))
        val manager = signedIn(c.tenant, "bank.read", "bank_account.update")
        assertEquals(0, manager.get("/api/v1/bank-movements").read<List<Any>>("$.items").size)
        val event = auditEvents(c.tenant, "cash_deposit.record").single()
        assertEquals("INFO", event.severity)
        assertEquals("cash_deposit", event.entityType)
        val after = event.after!!
        listOf(
            "\"amount\": 300000",
            "\"slipReference\": \"BOL-778812\"",
            "\"bankAccount\": \"BI Monetaria\"",
            "\"entry\": \"IN-",
            "EN_TRANSITO",
        ).forEach { assertTrue(after.contains(it), "$it in $after") }
    }

    @Test
    fun `TC-POS-004-03 above the document cash`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(100_000)
        t
            .deposit(id, 100_001)
            .expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED")
            .andExpect(jsonPath("$.params.available").value(100_000))
            .andExpect(jsonPath("$.params.amount").value(100_001))
        assertNull(c.counter("IN"), "a refusal takes no IN number")
        t.deposit(id, 100_000).andExpect(status().isCreated).also { assertEquals(0, it.read<Number>("$.expectedCash").toInt()) }
        t.deposit(id, 1).expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED").andExpect(jsonPath("$.params.available").value(0))
        // Two deposits of 60 000 at once on a new session of 100 000: one passes, the other sees what is left.
        val other = t.drawer(100_000, branch = c.b2)
        val race = t.concurrently({ t.deposit(other, 60_000) }, { t.deposit(other, 60_000) })
        assertEquals(listOf(201, 422), race.map { it.httpStatus() }.sorted())
        race.single { it.httpStatus() == 422 }.andExpect(jsonPath("$.params.available").value(40_000))
        assertEquals(2L, c.deposits())
        assertEquals(2L, c.counter("IN"))
    }

    @Test
    fun `TC-POS-004-04 not the cashier's, closed`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(100_000)
        t.deposit(id, 1_000, by = t.cashier2).expectError(404, "RESOURCE_NOT_FOUND")
        t.deposit(id, 1_000, by = t.accountant).expectError(403, "POS_SESSION_NOT_OWN").andExpect(jsonPath("$.params.cashier").exists())
        val closed = t.opened(t.cashier, branch = c.b2)
        t.close(closed, counted = 0).andExpect(status().isOk)
        // A closed session takes only what remains to deposit (A3): this one closed at 0, so nothing.
        t.deposit(closed, 1_000).expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED").andExpect(jsonPath("$.params.available").value(0))
        assertEquals(0L, c.deposits())
    }

    @Test
    fun `TC-POS-004-05 body and bank account`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(100_000)

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = t.deposit(id, 0, body = body).expectError(400, "VALIDATION_FAILED").also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused("{}", "bankAccountId" to "REQUIRED", "amount" to "REQUIRED", "slipReference" to "REQUIRED")
        refused("""{"bankAccountId":"${c.bank}","amount":0,"slipReference":"B-1"}""", "amount" to "OUT_OF_RANGE")
        refused("""{"bankAccountId":"${c.bank}","amount":1,"slipReference":"B#1"}""", "slipReference" to "INVALID_FORMAT")
        refused("""{"bankAccountId":"${c.bank}","amount":1,"slipReference":"${"1".repeat(31)}"}""", "slipReference" to "TOO_LONG")
        refused(
            """{"bankAccountId":"${c.bank}","amount":1,"slipReference":"B-1","depositDate":"${c.today()}"}""",
            "depositDate" to "UNKNOWN_FIELD",
        )
        refused("""{"bankAccountId":"${UUID.randomUUID()}","amount":1,"slipReference":"B-1"}""", "bankAccountId" to "REFERENCE_NOT_FOUND")
        refused("""{"bankAccountId":"${c.closedBank}","amount":1,"slipReference":"B-1"}""", "bankAccountId" to "REFERENCE_INACTIVE")
        assertEquals(0L, c.deposits())
    }

    @Test
    fun `TC-POS-004-06 the posting is refused`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(100_000)
        c.role("CASH", null)
        t.deposit(id, 1_000).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING").andExpect(jsonPath("$.params.role").value("CASH"))
        c.role("CASH", Codes.CASH)
        c.closePeriod(c.today().year, c.today().monthValue)
        t.deposit(id, 1_000).expectError(409, "JRN_PERIOD_CLOSED")
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
                "WHERE year = ${c.today().year} AND month = ${c.today().monthValue}",
        )
        c.role("CASH_IN_TRANSIT", null)
        t.deposit(id, 1_000).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING").andExpect(jsonPath("$.params.role").value("CASH_IN_TRANSIT"))
        c.role("CASH_IN_TRANSIT", PosDesk.TRANSIT)
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE code = '${PosDesk.TRANSIT}'")
        t.deposit(id, 1_000).expectError(422, "JRN_LINE_DIMENSION_REQUIRED").andExpect(jsonPath("$.params.line").value(1))
        assertEquals(0L, c.deposits())
        assertNull(c.counter("IN"))
        assertEquals(false, c.hasMovements(c.bank), "no hasMovements by a refusal")
    }

    @Test
    fun `TC-POS-004-07 idempotent replay and audit`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(100_000)
        val k = key()
        val body = """{"bankAccountId":"${c.bank}","amount":1000,"slipReference":"B-1"}"""
        t.deposit(id, 0, key = k, body = body).andExpect(status().isCreated)
        t.deposit(id, 0, key = k, body = body).andExpect(status().isCreated)
        t.deposit(id, 0, key = k, body = body.replace("1000", "2000")).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        t
            .deposit(id, 0, key = emptyMap(), body = body)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"))
        assertEquals(1L, c.deposits())
        assertEquals(1L, c.counter("IN"))
        assertEquals(1, auditEvents(c.tenant, "cash_deposit.record").size)
    }

    @Test
    fun `TC-POS-004-08 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val ta = till(a)
        val tb = till(b)
        val id = ta.drawer(100_000)
        ta.deposit(id, 1_000, by = tb.cashier).expectError(404, "RESOURCE_NOT_FOUND")
        val own = tb.drawer(100_000)
        assertEquals(
            setOf("bankAccountId" to "REFERENCE_NOT_FOUND"),
            tb.deposit(own, 1_000, bank = a.bank).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        val treasurer = signedIn(a.tenant, "cash.read", "bank.read")
        ta
            .deposit(
                id,
                1_000,
                by = treasurer,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.operate"))
        assertEquals(0L, a.deposits())
        assertEquals(0L, b.deposits())
    }

    @Test
    fun `TC-POS-004-09 the database keeps the deposit and its entry`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(500_000)
        val deposit = t.deposited(id, 100_000)
        val entry = c.entryOfDeposit(deposit)["id"]
        val cashier = c.idOf(t.cashier)

        fun refused(
            vararg sql: String,
            expect: String? = null,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, sql.joinToString("; "))
            expect?.let { assertTrue(message!!.contains(it), "'$it' in $message") }
        }

        fun forged(
            amount: Long = 1_000,
            session: String = id,
            createdBy: UUID = cashier,
            credit: String = "credit_account_id",
            bank: String = "bank_account_id",
        ) = "INSERT INTO cash_deposit (id, tenant_id, cash_session_id, bank_account_id, debit_account_id, credit_account_id, " +
            "deposit_date, amount, slip_reference, entry_id, created_by) SELECT '${UUID.randomUUID()}', tenant_id, '$session', " +
            "$bank, debit_account_id, $credit, deposit_date, $amount, 'X-1', '${UUID.randomUUID()}', '$createdBy' " +
            "FROM cash_deposit WHERE id = '$deposit'"
        refused(forged(amount = 400_001), expect = "above the document cash")
        refused(forged(createdBy = UUID.randomUUID()), expect = "cashier of an open session")
        refused(forged(credit = "debit_account_id"), expect = "CASH role")
        listOf("amount = 1", "bank_account_id = '${c.closedBank}'", "slip_reference = 'Y-1'").forEach {
            refused("UPDATE cash_deposit SET $it, version = version + 1 WHERE id = '$deposit'", expect = "BR-POS-002")
        }
        refused("DELETE FROM cash_deposit WHERE id = '$deposit'")
        // A deposit written by hand with its entry, as the application writes it, but for one fault each: refused at commit.
        val cash = c.account(Codes.CASH)
        val transit = c.account(PosDesk.TRANSIT)

        fun full(
            debitAccount: UUID = transit,
            line1: UUID = debitAccount,
            creditAccount: UUID = cash,
            entryTotal: Long = 1_000,
            date: java.time.LocalDate = c.today(),
            branch: UUID = c.b1,
        ): Array<String> {
            val forged = UUID.randomUUID()
            val forgedEntry = UUID.randomUUID()
            val last = c.counter("IN") ?: 0
            return arrayOf(
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'IN' AND year = ${date.year}",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) VALUES ('$forgedEntry', '${c.tenant}', 'IN-${date.year}-${"%06d".format(last + 1)}', 'IN', " +
                    "'SALES', '$date', (SELECT id FROM accounting_period WHERE year = ${date.year} AND month = ${date.monthValue}), " +
                    "'POSTED', 'GTQ', $entryTotal, 2, 'X-1', now(), '$cashier', now(), '$cashier', 'CASH_DEPOSIT', '$forged', 'MAIN')",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) " +
                    "VALUES ('${c.tenant}', '$forgedEntry', 1, '$line1', $entryTotal, 0, '$branch')",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) " +
                    "VALUES ('${c.tenant}', '$forgedEntry', 2, '$creditAccount', 0, $entryTotal, '$branch')",
                "INSERT INTO cash_deposit (id, tenant_id, cash_session_id, bank_account_id, debit_account_id, credit_account_id, " +
                    "deposit_date, amount, slip_reference, entry_id, created_by) VALUES ('$forged', '${c.tenant}', '$id', '${c.bank}', " +
                    "'$debitAccount', '$cash', '${c.today()}', 1000, 'X-1', '$forgedEntry', '$cashier')",
                "SET CONSTRAINTS cash_deposit_check_tg IMMEDIATE",
            )
        }
        // Slice 14e (BR-POS-015): the debit is the transit role's account, its entry's line 1 on it.
        refused(*full(debitAccount = c.account(Codes.BANK)), expect = "the CASH_IN_TRANSIT role names")
        refused(*full(line1 = c.account(Codes.OTHER_BANK)), expect = "line 1")
        refused(*full(creditAccount = c.account(PosDesk.DIFFERENCE)), expect = "line 2")
        refused(*full(entryTotal = 2_000), expect = "its entry must be its own")
        refused(*full(branch = c.b2), expect = "session's branch")
        // The entry voided alone by SQL is refused at commit (BR-JRN-014).
        refused(
            "BEGIN; UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', version = version + 1 WHERE id = '$entry'; COMMIT",
        )
        // An entry inserted naming a deposit that does not name it back (the deposit's own is unique: journal_entry_document_uq).
        refused(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'IN' AND year = ${c.today().year}",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose) VALUES " +
                "('${UUID.randomUUID()}', '${c.tenant}', 'IN-${c.today().year}-${"%06d".format((c.counter("IN") ?: 0) + 1)}', 'IN', " +
                "'SALES', '${c.today()}', " +
                "(SELECT id FROM accounting_period WHERE year = ${c.today().year} AND month = ${c.today().monthValue}), 'POSTED', " +
                "'GTQ', 1000, 2, 'X', now(), '$cashier', now(), '$cashier', 'CASH_DEPOSIT', '${UUID.randomUUID()}', 'MAIN')",
            expect = "that deposit's entry",
        )
        // On a closed session, above what remains to deposit (it closed at 0: nothing; UC-POS-004 A3).
        val other = t.opened(t.cashier, branch = c.b2)
        t.close(other, counted = 0).andExpect(status().isOk)
        refused(forged(session = other), expect = "above what remains to deposit")

        // Slice 14e (BR-POS-015): inserted EN_TRANSITO in transit; naming an active GTQ bank account; CONFIRMADO only with a live
        // confirmation; EN_TRANSITO and CONFIRMADO change nothing else.
        fun withColumn(
            column: String,
            value: String,
        ) = forged().replace("created_by) SELECT", "created_by, $column) SELECT").replace("'$cashier' FROM", "'$cashier', $value FROM")
        refused(withColumn("status", "'PENDIENTE_CONCILIACION'"), expect = "inserted EN_TRANSITO, in transit")
        refused(withColumn("in_transit", "false"), expect = "inserted EN_TRANSITO, in transit")
        refused(forged(bank = "'${c.closedBank}'"), expect = "names an active bank account in GTQ")
        refused(
            "UPDATE cash_deposit SET status = 'CONFIRMADO', version = version + 1 WHERE id = '$deposit'",
            expect = "CONFIRMADO exactly while a live confirmation names it",
        )
        refused(
            "UPDATE cash_deposit SET status = 'CONFIRMADO', slip_reference = 'Z-1', version = version + 1 WHERE id = '$deposit'",
            expect = "changes only its status",
        )
        refused(
            "UPDATE cash_deposit SET status = 'CONFIRMADO', version = version + 2 WHERE id = '$deposit'",
            expect = "version goes up by one",
        )
        refused(
            "UPDATE cash_deposit SET in_transit = false, status = 'PENDIENTE_CONCILIACION', version = version + 1 WHERE id = '$deposit'",
            expect = "is not a change of BR-POS-002",
        )
        assertEquals(false, c.hasMovements(c.bank), "a deposit in transit marks no bank account")
        assertEquals(1L, c.deposits())
        assertEquals("POSTED", c.entryOfDeposit(deposit)["status"])
    }

    @Test
    fun `TC-POS-004-10 the journal does not void it`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(100_000)
        val deposit = t.deposited(id, 10_000)
        val entry = c.entryOfDeposit(deposit)["id"]
        val journal = signedIn(c.tenant, "journal.read", "journal.void")
        val read = journal.get("/api/v1/journal-entries/$entry").andExpect(status().isOk)
        assertEquals("CASH_DEPOSIT", read.read("$.document.type"))
        journal
            .post("/api/v1/journal-entries/$entry/void", """{"reason":"Prueba"}""", ifMatch(read.read<Number>("$.version")))
            .expectError(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
            .andExpect(jsonPath("$.params.documentType").value("CASH_DEPOSIT"))
        assertEquals("POSTED", c.entryOfDeposit(deposit)["status"])
        assertEquals("EN_TRANSITO", t.session(id).read<List<String>>("$.cashDeposits[*].status").single())
    }

    @Test
    fun `TC-POS-004-11 a bank movement may not use the cash account`() {
        val c = company()
        val treasurer = signedIn(c.tenant, "bank.read", "bank_movement.create", "account.read", "dimension.read")
        val counted = c.query("SELECT count(*) AS n FROM bank_movement").single()["n"]

        fun body(
            kind: String,
            other: String,
        ) = """{"kind":"$kind","bankAccountId":"${c.bank}","date":"${c.today()}","amount":1000,""" +
            """"bankReference":"B-${(1..99_999).random()}",""" +
            """"concept":"Prueba","counterpartAccountId":"${c.account(other)}"}"""
        for (kind in listOf("DEPOSITO", "NOTA_DEBITO_BANCARIA")) {
            assertEquals(
                setOf("counterpartAccountId" to "REFERENCE_NOT_ALLOWED"),
                treasurer
                    .post("/api/v1/bank-movements", body(kind, Codes.CASH), key())
                    .expectError(400, "VALIDATION_FAILED")
                    .fieldErrors(),
            )
        }
        assertEquals(counted, c.query("SELECT count(*) AS n FROM bank_movement").single()["n"], "nothing saved by the refusals")
        val inTransit = "111020115"
        val created = treasurer.post("/api/v1/bank-movements", body("DEPOSITO", inTransit), key()).andExpect(status().isCreated)
        // As the owner role, the movement's guard refuses the cash account as its other side too (BR-TRE-005 as revised).
        val movement = created.read<String>("$.id")
        val message =
            c.ownerError(
                "INSERT INTO bank_movement (id, tenant_id, kind, bank_account_id, counterpart_account_id, movement_date, amount, " +
                    "bank_reference, concept, entry_id) SELECT '${UUID.randomUUID()}', tenant_id, kind, bank_account_id, " +
                    "'${c.account(Codes.CASH)}', movement_date, amount, 'B-2', concept, entry_id FROM bank_movement WHERE id = '$movement'",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("BR-TRE-005"), message)
    }

    // ---- UC-POS-006 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-POS-004-15 a slip once per bank account (E11, BR-TRE-018)`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(500_000)
        val first = t.deposit(id, 10_000, slip = "B-1").andExpect(status().isCreated).read<String>("$.cashDeposits[0].id")
        t
            .deposit(id, 10_000, slip = "b-1")
            .expectError(409, "TRE_REFERENCE_DUPLICATE")
            .also {
                assertEquals("CASH_DEPOSIT", it.read<String>("$.params.documentType"))
                assertEquals(first, it.read<String>("$.params.documentId"))
            }
        assertEquals(1L, c.deposits())
        t.voidDeposit(id, first, by = t.accountant).andExpect(status().isOk)
        t.deposit(id, 10_000, slip = "B-1").andExpect(status().isCreated)
    }

    @Test
    fun `TC-POS-006-02 the void reverses the entry and restores the expected cash`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(500_000)
        val deposit = t.deposited(id, 300_000)
        assertEquals(200_000L, t.expected(id))
        val answer = t.voidDeposit(id, deposit, by = t.accountant).andExpect(status().isOk)
        assertEquals(500_000, answer.read<Number>("$.expectedCash").toInt())
        assertEquals("ANULADO", answer.read("$.cashDeposits[0].status"))
        assertEquals(2, answer.read<Number>("$.cashDeposits[0].version").toInt())
        assertEquals("Se registró en la cuenta equivocada", answer.read("$.cashDeposits[0].voidReason"))
        assertEquals(c.idOf(t.accountant).toString(), answer.read("$.cashDeposits[0].voidedBy.id"))
        assertTrue(answer.read<String>("$.cashDeposits[0].reversal.number").startsWith("RV-"))
        val entry = c.entryOfDeposit(deposit)
        assertEquals("VOIDED", entry["status"])
        val reversal = c.query("SELECT entry_date, total FROM journal_entry WHERE id = ?", entry["reversed_by"]).single()
        assertEquals(entry["entry_date"], reversal["entry_date"])
        assertEquals(300_000L, reversal["total"])
        assertEquals(false, c.hasMovements(c.bank))
        val event = auditEvents(c.tenant, "cash_deposit.void").single()
        assertEquals("INFO", event.severity)
        assertTrue(event.before!!.contains("EN_TRANSITO") && event.after!!.contains("ANULADO"))
        assertEquals(1, auditEvents(c.tenant, "journal_entry.void").size)
        // A close afterwards freezes the deposits without it.
        val closed = t.close(id, counted = 500_000).andExpect(status().isOk)
        assertEquals(0, closed.read<Number>("$.deposits").toInt())
    }

    @Test
    fun `TC-POS-006-03 the author cannot void it`() {
        val c = company()
        val t = till(c)
        val admin = signedIn(c.tenant, "cash.read", "cash.operate", "bank.read", "sale.create", "sale.read", "customer.read")
        val id = t.drawer(100_000, by = admin)
        val deposit = t.deposited(id, 10_000, by = admin)
        t
            .voidDeposit(id, deposit, by = admin)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("CASH_DEPOSIT"))
        assertEquals(90_000L, t.expected(id))
        assertNull(c.counter("RV"), "no RV number taken")
        assertEquals("POSTED", c.entryOfDeposit(deposit)["status"])
        val message =
            c.ownerError(
                "UPDATE cash_deposit SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = created_by, " +
                    "version = version + 1 WHERE id = '$deposit'",
            )
        assertTrue(message!!.contains("BR-APR-007"), message)
        t.voidDeposit(id, deposit, by = t.treasurer).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-006-04 who may void another person's deposit`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(100_000)
        val deposit = t.deposited(id, 10_000)
        t.voidDeposit(id, deposit, by = t.cashier2, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        t.voidDeposit(id, deposit, by = t.ventas, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        t
            .voidDeposit(id, deposit, by = t.auditor, version = 1)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.operate"))
        assertEquals(90_000L, t.expected(id))
        t.voidDeposit(id, deposit, by = t.treasurer).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-006-05 closed session, already voided, two at once`() {
        val c = company()
        val t = till(c)
        val closed = t.drawer(100_000)
        val kept = t.deposited(closed, 10_000)
        t.close(closed, counted = 90_000).andExpect(status().isOk)
        t
            .voidDeposit(closed, kept, version = 1)
            .expectError(409, "POS_SESSION_NOT_OPEN")
            .andExpect(jsonPath("$.params.status").value("CERRADA"))
        val id = t.drawer(100_000, branch = c.b2)
        val voided = t.deposited(id, 10_000)
        t.voidDeposit(id, voided).andExpect(status().isOk)
        t
            .voidDeposit(id, voided, version = 2)
            .expectError(409, "POS_DEPOSIT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("ANULADO"))
        val twice = t.deposited(id, 10_000)
        val race = t.concurrently({ t.voidDeposit(id, twice, version = 1) }, { t.voidDeposit(id, twice, by = t.accountant, version = 1) })
        assertEquals(200, race.minOf { it.httpStatus() })
        assertTrue(race.maxOf { it.httpStatus() } in setOf(409, 412))
        assertEquals(2L, c.query("SELECT count(*) AS n FROM journal_entry WHERE type = 'RV'").single()["n"], "one reversal each")
    }

    @Test
    fun `TC-POS-006-06 body, versions and period`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(100_000)
        val deposit = t.deposited(id, 10_000)

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = t.treasurer
            .post("/api/v1/cash-sessions/$id/deposits/$deposit/void", body, ifMatch(1))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused("{}", "reason" to "REQUIRED")
        refused("""{"reason":"   "}""", "reason" to "REQUIRED")
        refused("""{"reason":"${"r".repeat(501)}"}""", "reason" to "TOO_LONG")
        refused("""{"reason":"x","status":"ANULADO"}""", "status" to "UNKNOWN_FIELD")
        t.voidDeposit(id, deposit, version = 0).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        t.treasurer.post("/api/v1/cash-sessions/$id/deposits/$deposit/void", """{"reason":"x"}""").expectError(428, "VERSION_REQUIRED")
        // A deposit of a month closed since, its session still open across the close.
        c.closePeriod(c.today().year, c.today().monthValue)
        t.voidDeposit(id, deposit).expectError(409, "JRN_PERIOD_CLOSED").andExpect(jsonPath("$.params.year").value(c.today().year))
        assertEquals("EN_TRANSITO", t.session(id).read<List<String>>("$.cashDeposits[*].status").single())
        assertNull(c.counter("RV"))
    }

    @Test
    fun `TC-POS-006-07 tenant isolation`() {
        val a = company()
        val b = company()
        val ta = till(a)
        val tb = till(b)
        val id = ta.drawer(100_000)
        val deposit = ta.deposited(id, 10_000)
        ta.voidDeposit(id, deposit, by = tb.treasurer, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        val own = tb.drawer(100_000)
        ta.voidDeposit(own, deposit, by = tb.treasurer, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("EN_TRANSITO", ta.session(id).read<List<String>>("$.cashDeposits[*].status").single())
        // As the application role with B bound, RLS alone shows none of A's deposits.
        assertEquals(1L, a.appCount("SELECT count(*) FROM cash_deposit"))
        assertEquals(0L, b.appCount("SELECT count(*) FROM cash_deposit"))
        assertEquals(0L, b.appCount("SELECT count(*) FROM cash_deposit WHERE id = '$deposit'"))
    }

    @Test
    fun `TC-POS-006-08 the database keeps the void`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(100_000)
        val deposit = t.deposited(id, 10_000)
        val voided = t.deposited(id, 5_000)
        t.voidDeposit(id, voided).andExpect(status().isOk)
        val user = UUID.randomUUID()

        fun refused(
            sql: String,
            expect: String? = null,
        ) {
            val message = c.ownerError(sql)
            assertNotNull(message, sql)
            expect?.let { assertTrue(message!!.contains(it), "'$it' in $message") }
        }
        refused("UPDATE cash_deposit SET status = 'ANULADO', version = version + 1 WHERE id = '$deposit'")
        refused(
            "UPDATE cash_deposit SET status = 'EN_TRANSITO', void_reason = NULL, voided_at = NULL, voided_by = NULL, " +
                "version = version + 1 WHERE id = '$voided'",
            expect = "is not a change of BR-POS-002",
        )
        // ANULADO while its entry stays POSTED: refused at commit by the agreement check.
        refused(
            "UPDATE cash_deposit SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$user', " +
                "version = version + 1 WHERE id = '$deposit'",
            expect = "voided once it is",
        )
        // On a closed session: the deposit's void is refused even by SQL.
        t.close(id, counted = t.expected(id)).andExpect(status().isOk)
        refused(
            "UPDATE cash_deposit SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$user', " +
                "version = version + 1 WHERE id = '$deposit'",
            expect = "only while its session is open",
        )
        assertEquals("EN_TRANSITO", c.query("SELECT status FROM cash_deposit WHERE id = ?::uuid", deposit).single()["status"])
    }

    @Test
    fun `TC-POS-006-09 at once - a void, a deposit and the close`() {
        val c = company()
        val t = till(c)
        repeat(2) { round ->
            val id = t.drawer(100_000, branch = if (round == 0) c.b1 else c.b2)
            val deposit = t.deposited(id, 50_000)
            val race =
                if (round == 0) {
                    t.concurrently(
                        { t.voidDeposit(id, deposit, version = 1) },
                        { t.close(id, counted = 50_000, expected = 50_000, version = 1) },
                    )
                } else {
                    t.concurrently({ t.voidDeposit(id, deposit, version = 1) }, { t.deposit(id, 100_000) })
                }
            val (void, other) = race.map { it.httpStatus() }
            if (round == 0) {
                assertTrue((void == 200 && other == 409) || (void == 409 && other == 200), "void $void, close $other")
            } else {
                assertTrue((void == 200 && other == 201) || (void == 200 && other == 422), "void $void, deposit $other")
            }
            // The figures equal the live documents after each round.
            val totals = c.query("SELECT * FROM cash_session_totals(?, ?::uuid)", c.tenant, id).single()
            val session = t.session(id)
            assertEquals(totals["deposits"], session.read<Number>("$.deposits").toLong())
        }
    }

    @Test
    fun `TC-POS-004-12 the float is not deposited`() {
        val c = company()
        val t = till(c)
        val id = t.opened(float = 50_000)
        t.sold(20_000)
        val credit = t.creditSale(100_000)
        t.received(credit, 10_000)
        t
            .deposit(id, 30_001)
            .expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED")
            .andExpect(jsonPath("$.params.available").value(30_000))
            .andExpect(jsonPath("$.params.expected").doesNotExist())
        t.deposit(id, 30_000).andExpect(status().isCreated).also { assertEquals(50_000, it.read<Number>("$.expectedCash").toInt()) }
        t.deposit(id, 1).expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED").andExpect(jsonPath("$.params.available").value(0))
        assertEquals(1L, c.deposits())
        // The database refuses a deposit taken from a float alone.
        val floatOnly = t.opened(t.cashier, branch = c.b2, float = 10_000)
        val cashier = c.idOf(t.cashier)
        val message =
            c.ownerError(
                "INSERT INTO cash_deposit (id, tenant_id, cash_session_id, bank_account_id, debit_account_id, credit_account_id, " +
                    "deposit_date, amount, slip_reference, entry_id, created_by) SELECT '${UUID.randomUUID()}', tenant_id, '$floatOnly', " +
                    "bank_account_id, debit_account_id, credit_account_id, deposit_date, 1, 'X-2', '${UUID.randomUUID()}', '$cashier' " +
                    "FROM cash_deposit LIMIT 1",
            )
        assertTrue(message!!.contains("above the document cash"), message)
    }

    @Test
    fun `TC-POS-004-13 a deposit from a closed session`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        c.role("CASH_OVERAGE", PosDesk.OVERAGE) // slice 15b stage 4: the overage's role (BR-POS-013)

        fun closedWith(
            by: com.bbacore.testsupport.TestClient,
            branch: UUID,
            counted: Long,
        ): String {
            val id = t.opened(by, branch, float = 10_000)
            t.sold(50_000, by, branch)
            t.close(id, counted = counted, notes = "Conteo", by = by).andExpect(status().isOk)
            return id
        }
        val balanced = closedWith(t.cashier, c.b1, 60_000)
        assertEquals(50_000, t.session(balanced).read<Number>("$.toDeposit").toInt())
        val frozen = t.session(balanced)
        t.deposit(balanced, 50_001).expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED").andExpect(jsonPath("$.params.available").value(50_000))
        t.deposit(balanced, 30_000).andExpect(status().isCreated).also {
            assertEquals(20_000, it.read<Number>("$.toDeposit").toInt())
            assertEquals(listOf(true), it.read<List<Boolean>>("$.cashDeposits[*].afterClose"))
        }
        t.deposit(balanced, 20_000, by = t.treasurer).andExpect(status().isCreated)
        t
            .deposit(
                balanced,
                1,
                by = t.treasurer,
            ).expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED")
            .andExpect(jsonPath("$.params.available").value(0))
        t.deposit(balanced, 1, by = t.cashier2).expectError(404, "RESOURCE_NOT_FOUND")
        t
            .deposit(
                balanced,
                1,
                by = t.auditor,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.operate"))
        val after = t.session(balanced)
        assertEquals(0, after.read<Number>("$.toDeposit").toInt())
        listOf("$.deposits", "$.expectedCash", "$.countedCash", "$.version").forEach {
            assertEquals(frozen.read<Number>(it).toLong(), after.read<Number>(it).toLong(), "$it stays as the close froze it")
        }
        val deposits = c.query("SELECT entry_id FROM cash_deposit WHERE cash_session_id = ?::uuid ORDER BY created_at", balanced)
        deposits.forEach { d ->
            val lines = c.entryLines(d["entry_id"])
            assertEquals(listOf(PosDesk.TRANSIT, Codes.CASH), lines.map { it["code"] })
            assertEquals("IN", c.query("SELECT type FROM journal_entry WHERE id = ?", d["entry_id"]).single()["type"])
        }
        // A shortage is taken away, an overage added; never the float.
        val short = closedWith(t.cashier2, c.b1, 58_000)
        t
            .deposit(
                short,
                48_001,
                by = t.cashier2,
            ).expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED")
            .andExpect(jsonPath("$.params.available").value(48_000))
        val over = closedWith(t.cashier, c.b2, 63_000)
        t.deposit(over, 53_001).expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED").andExpect(jsonPath("$.params.available").value(53_000))
        // A session in review takes none.
        val review = t.opened(t.accountant)
        t.sold(50_000, by = t.accountant)
        t.close(review, counted = 30_000, notes = "Faltante grande", by = t.accountant).andExpect(status().isOk)
        t
            .deposit(
                review,
                1,
                by = t.accountant,
            ).expectError(409, "POS_SESSION_NOT_OPEN")
            .andExpect(jsonPath("$.params.status").value("EN_REVISION"))
        // The database: no more than the remainder, whoever inserts it.
        val message =
            c.ownerError(
                "INSERT INTO cash_deposit (id, tenant_id, cash_session_id, bank_account_id, debit_account_id, credit_account_id, " +
                    "deposit_date, amount, slip_reference, entry_id, created_by) SELECT '${UUID.randomUUID()}', tenant_id, '$over', " +
                    "bank_account_id, debit_account_id, credit_account_id, deposit_date, 53001, 'X-3', '${UUID.randomUUID()}', " +
                    "created_by " +
                    "FROM cash_deposit LIMIT 1",
            )
        assertTrue(message!!.contains("above what remains to deposit"), message)
    }

    @Test
    fun `TC-POS-006-10 a deposit made after the close`() {
        val c = company()
        val t = till(c)
        val id = t.drawer(50_000)
        val before = t.deposited(id, 10_000)
        t.close(id, counted = 40_000).andExpect(status().isOk)
        val after = t.deposited(id, 15_000)
        assertEquals(25_000, t.session(id).read<Number>("$.toDeposit").toInt())
        t.voidDeposit(id, before).expectError(409, "POS_SESSION_NOT_OPEN").andExpect(jsonPath("$.params.status").value("CERRADA"))
        t
            .voidDeposit(id, after, by = t.cashier)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("CASH_DEPOSIT"))
        val frozen = t.session(id)
        t.voidDeposit(id, after).andExpect(status().isOk).also {
            assertEquals(40_000, it.read<Number>("$.toDeposit").toInt())
            assertEquals(listOf("ANULADO"), it.read<List<String>>("$.cashDeposits[?(@.id == '$after')].status"))
        }
        assertEquals("VOIDED", c.entryOfDeposit(after)["status"])
        val now = t.session(id)
        listOf("$.deposits", "$.expectedCash", "$.version").forEach {
            assertEquals(frozen.read<Number>(it).toLong(), now.read<Number>(it).toLong(), it)
        }
        val message =
            c.ownerError(
                "UPDATE cash_deposit SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                    "version = version + 1 WHERE id = '$before'",
            )
        assertTrue(message!!.contains("voided only while its session is open"), message)
    }
}
