package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_OPERATE
import com.bbacore.integrations.sal.CASH_READ
import com.bbacore.integrations.sal.Codes
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-POS-021..023 (slice 14e, BR-POS-015, BR-POS-016): a cash deposit in transit, its confirmation from a bank statement's line or as
 * never credited, the confirmation's void and the company's deposits. The clock is noon of 2026-11-26 in Guatemala unless a test moves
 * it; the deposits are of 100 000 cents into the company's BI account unless stated, made by the cashier and confirmed by the
 * reconciler (bank.reconcile).
 */
class CashDepositConfirmationApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    /** A company's till with the three difference roles named (BR-POS-016). */
    private fun desk(): Corrections {
        val c = company()
        val k = Corrections(till(c), { permissions -> signedIn(c.tenant, *permissions) })
        c.role("CASH_OVERAGE", PosDesk.OVERAGE)
        c.role("CASH_SHORTAGE_RECEIVABLE", PosDesk.SHORTAGE)
        return k
    }

    /** A session of [by] with a cash sale of [amount] and its deposit in transit, closed balanced: (session, deposit). */
    private fun Corrections.inTransit(
        amount: Long = 100_000,
        by: TestClient = till.cashier,
        branch: UUID = c.b1,
        close: Boolean = true,
    ): Pair<String, String> {
        val session = till.opened(by, branch)
        till.sold(amount, by, branch)
        val deposit = till.deposited(session, amount, by = by)
        if (close) till.close(session, counted = 0, by = by).andExpect(status().isOk)
        return session to deposit
    }

    private fun Corrections.confirm(
        deposit: String,
        body: String,
        by: TestClient = reconciler,
        key: Map<String, String> = key(),
    ): ResultActions = by.post("$DEPOSITS/$deposit/confirmations", body, key)

    private fun confirmation(
        kind: String,
        line: UUID? = null,
        date: LocalDate? = null,
        bearer: String? = null,
        reason: String? = null,
        extra: String = "",
    ): String =
        """{"kind":"$kind"""" + (line?.let { ""","statementLineId":"$it"""" } ?: "") + (date?.let { ""","date":"$it"""" } ?: "") +
            (bearer?.let { ""","shortageBearer":"$it"""" } ?: "") + (reason?.let { ""","reason":"$it"""" } ?: "") +
            (if (extra.isEmpty()) "" else ",$extra") + "}"

    /** The deposit's live confirmation's id, after [confirm] answered 201. */
    private fun Corrections.confirmed(
        deposit: String,
        body: String,
        by: TestClient = reconciler,
    ): String = confirm(deposit, body, by).andExpect(status().isCreated).read("$.confirmation.id")

    private fun Corrections.row(confirmation: String): Map<String, Any?> =
        c.query("SELECT * FROM cash_deposit_confirmation WHERE id = ?::uuid", confirmation).single()

    private fun Corrections.voidConfirmation(
        confirmation: String,
        by: TestClient = till.voider,
        version: Long = (row(confirmation)["version"] as Number).toLong(),
        reason: String = "Confirmada con la línea equivocada",
    ): ResultActions = by.post("$CONFIRMATIONS/$confirmation/void", """{"reason":"$reason"}""", ifMatch(version))

    private fun Corrections.owed(cashier: UUID): Long =
        (c.query("SELECT cash_shortage_owed(?, ?) AS n", c.tenant, cashier).single()["n"] as Number).toLong()

    private fun Corrections.depositStatus(deposit: String): String =
        c.query("SELECT status FROM cash_deposit WHERE id = ?::uuid", deposit).single()["status"] as String

    // ---- UC-POS-021 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-POS-021-01 credited in full from a statement line, matched in the same act`() {
        val k = desk()
        val (session, deposit) = k.inTransit()
        val statement = k.statement(listOf(day(26) to 100_000L))
        val line = k.lineId(statement, 100_000)
        val answer =
            k
                .confirm(deposit, confirmation("ACREDITADO", line))
                .andExpect(status().isCreated)
                .andExpect(header().string("Location", "$DEPOSITS?status=CONFIRMADO"))
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("CONFIRMADO", answer.read("$.status"))
        answer.andExpect(jsonPath("$.ageDays").doesNotExist())
        assertEquals("ACREDITADO", answer.read("$.confirmation.kind"))
        assertEquals(100_000, answer.read<Number>("$.confirmation.creditedAmount").toInt())
        assertEquals(0, answer.read<Number>("$.confirmation.difference").toInt())
        assertEquals("2026-11-26", answer.read("$.confirmation.confirmationDate"))
        assertEquals("BI Monetaria", answer.read("$.confirmation.bankAccount.name"))
        assertEquals(statement.toString(), answer.read("$.confirmation.statementLine.statementId"))
        assertEquals("ABIERTO", answer.read("$.confirmation.reconciliation.statementStatus"))
        // One entry TB: Dr the bank, Cr transit, with the session's branch (BR-POS-015).
        val id = answer.read<String>("$.confirmation.id")
        val entry = k.entryOf("CASH_DEPOSIT_CONFIRMATION", id)
        assertEquals(
            listOf("TB", "SALES", "POSTED", day(26)),
            listOf(entry["type"], entry["origin"], entry["status"], (entry["entry_date"] as java.sql.Date).toLocalDate()),
        )
        assertTrue((entry["number"] as String).startsWith("TB-2026-"))
        assertEquals(
            listOf(listOf(Codes.BANK, 100_000L, 0L, k.c.b1, null), listOf(PosDesk.TRANSIT, 0L, 100_000L, k.c.b1, null)),
            k.linesOf(entry["id"]!!),
        )
        assertEquals(entry["reference"], k.deposit(session, deposit)["slipReference"])
        // The line is matched with line 1 and claimed by the confirmation (BR-TRE-015, BR-TRE-016).
        assertNotNull(k.matchOf(line))
        assertEquals("CASH_DEPOSIT_CONFIRMATION" to UUID.fromString(id), k.liveClaim(line))
        val event = auditEvents(k.c.tenant, "cash_deposit.confirm").single()
        assertEquals("INFO", event.severity)
        assertTrue(event.after!!.contains("CONFIRMADO") && event.after!!.contains("ACREDITADO"), event.after)
        // The session's page shows it (UC-POS-002 as revised); the reconciliation's book item shows the slip (UC-TRE-021).
        val shown = k.deposit(session, deposit)
        assertEquals("CONFIRMADO", shown["status"])
        assertEquals(1, (shown["confirmations"] as List<*>).size)
        assertEquals(
            0,
            k.reconciler
                .get(DEPOSITS)
                .read<List<Any>>("$.items")
                .size,
            "the default list is the deposits in transit",
        )
        assertEquals(
            1,
            k.reconciler
                .get(DEPOSITS, "status" to "CONFIRMADO")
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-POS-021-02 a shortage on the cashier, a shortage on the company, an overage`() {
        val k = desk()
        val cashier = k.c.idOf(k.till.cashier)
        val (_, short) = k.inTransit()
        val (_, over) = k.inTransit(branch = k.c.b2)
        val (_, lost) = k.inTransit(by = k.till.cashier2)
        val statement = k.statement(listOf(day(26) to 90_000L, day(26) to 105_000L))
        // A shortage put on the cashier: Dr the bank 90 000, Dr the cashier's receivable 10 000, Cr transit 100 000; then owed.
        val shortId =
            k.confirmed(
                short,
                confirmation("ACREDITADO", k.lineId(statement, 90_000), bearer = "CASHIER", reason = "Faltó un billete"),
            )
        assertEquals(
            listOf(Codes.BANK to (90_000L to 0L), PosDesk.SHORTAGE to (10_000L to 0L), PosDesk.TRANSIT to (0L to 100_000L)),
            k.linesOf(k.entryOf("CASH_DEPOSIT_CONFIRMATION", shortId)["id"]!!).map { it[0] to (it[1] to it[2]) },
        )
        assertEquals(10_000L, k.owed(cashier))
        // An overage: Cr CASH_OVERAGE 5 000; no bearer.
        val overId = k.confirmed(over, confirmation("ACREDITADO", k.lineId(statement, 105_000), reason = "Sobró"))
        assertEquals(
            listOf(Codes.BANK to (105_000L to 0L), PosDesk.OVERAGE to (0L to 5_000L), PosDesk.TRANSIT to (0L to 100_000L)),
            k.linesOf(k.entryOf("CASH_DEPOSIT_CONFIRMATION", overId)["id"]!!).map { it[0] to (it[1] to it[2]) },
        )
        // Never credited, the company bears it: EG, Dr CASH_DIFFERENCE, Cr transit, dated today; no line, no claim.
        val lostId = k.confirmed(lost, confirmation("NO_ACREDITADO", bearer = "COMPANY", reason = "El banco no lo registró"))
        val lostEntry = k.entryOf("CASH_DEPOSIT_CONFIRMATION", lostId)
        assertEquals("EG", lostEntry["type"])
        assertEquals(
            listOf(PosDesk.DIFFERENCE to (100_000L to 0L), PosDesk.TRANSIT to (0L to 100_000L)),
            k.linesOf(lostEntry["id"]!!).map { it[0] to (it[1] to it[2]) },
        )
        assertEquals(listOf("CRITICAL", "CRITICAL", "CRITICAL"), auditEvents(k.c.tenant, "cash_deposit.confirm").map { it.severity })
        assertEquals(0L, k.c.query("SELECT count(*) AS n FROM bank_statement_line_claim WHERE document_id = ?::uuid", lostId).single()["n"])
    }

    @Test
    fun `TC-POS-021-03 who confirms`() {
        val k = desk()
        val (_, deposit) = k.inTransit()
        val line = k.lineId(k.statement(listOf(day(26) to 100_000L)), 100_000)
        val body = confirmation("ACREDITADO", line)
        // E1: bank.reconcile, checked first.
        k
            .confirm(
                deposit,
                body,
                by = k.till.treasurer,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        // E4: never the session's cashier, even holding bank.reconcile; never the deposit's author.
        val cashierReconciler = signedIn(k.c.tenant, *CAJERO, "bank.reconcile")
        val (_, own) = k.inTransit(by = cashierReconciler, branch = k.c.b2)
        k
            .confirm(
                own,
                body,
                by = cashierReconciler,
            ).expectError(422, "POS_CONFIRMATION_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("CASHIER"))
        // A closed session's deposit by another person (BR-POS-002): its author does not confirm it either.
        val depositor = signedIn(k.c.tenant, CASH_READ, CASH_OPERATE, "bank.read", "bank.reconcile")
        val closed = k.till.opened(k.till.cashier2)
        k.till.sold(50_000, by = k.till.cashier2)
        k.till.close(closed, counted = 50_000, by = k.till.cashier2).andExpect(status().isOk)
        val after = k.till.deposited(closed, 10_000, by = depositor)
        k
            .confirm(after, confirmation("NO_ACREDITADO", bearer = "COMPANY", reason = "x"), by = depositor)
            .expectError(422, "POS_CONFIRMATION_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("DEPOSITOR"))
        // E2: another tenant's or no deposit.
        val other = desk()
        other.confirm(deposit, body).expectError(404, "RESOURCE_NOT_FOUND")
        k.confirm(UUID.randomUUID().toString(), body).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("EN_TRANSITO", k.depositStatus(deposit))
        assertEquals(0L, k.c.query("SELECT count(*) AS n FROM cash_deposit_confirmation").single()["n"])
    }

    @Test
    fun `TC-POS-021-04 the body`() {
        val k = desk()
        val (_, deposit) = k.inTransit()
        val statement = k.statement(listOf(day(26) to 90_000L, day(26) to 100_000L))
        val short = k.lineId(statement, 90_000)
        val full = k.lineId(statement, 100_000)

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = k.confirm(deposit, body).expectError(400, "VALIDATION_FAILED").also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused("{}", "kind" to "REQUIRED")
        refused(confirmation("OTRO"), "kind" to "NOT_ALLOWED_VALUE")
        refused(confirmation("ACREDITADO"), "statementLineId" to "REQUIRED")
        refused(
            confirmation("NO_ACREDITADO", line = full, date = day(26)),
            "statementLineId" to "NOT_ALLOWED_VALUE",
            "date" to "NOT_ALLOWED_VALUE",
        )
        refused(confirmation("ACREDITADO", full, bearer = "NADIE"), "shortageBearer" to "NOT_ALLOWED_VALUE")
        refused(confirmation("ACREDITADO", full, extra = """"amount":1"""), "amount" to "UNKNOWN_FIELD")
        // Against the line's amount: the bearer exactly for a shortage, a reason for any difference; the date in the window.
        refused(confirmation("ACREDITADO", short), "shortageBearer" to "REQUIRED", "reason" to "REQUIRED")
        refused(confirmation("ACREDITADO", full, bearer = "CASHIER"), "shortageBearer" to "NOT_ALLOWED_VALUE")
        refused(confirmation("NO_ACREDITADO"), "shortageBearer" to "REQUIRED", "reason" to "REQUIRED")
        refused(confirmation("ACREDITADO", full, date = day(25)), "date" to "OUT_OF_RANGE")
        refused(confirmation("ACREDITADO", UUID.randomUUID()), "statementLineId" to "REFERENCE_NOT_FOUND")
        refused(
            confirmation("ACREDITADO", full, extra = """"costCenterId":"${UUID.randomUUID()}""""),
            "costCenterId" to "REFERENCE_NOT_FOUND",
        )
        assertEquals("EN_TRANSITO", k.depositStatus(deposit))
        assertNull(k.c.counter("TB"), "a refusal takes no TB number")
    }

    @Test
    fun `TC-POS-021-05 what is confirmed and from which line`() {
        val k = desk()
        val (_, deposit) = k.inTransit()
        val statement = k.statement(listOf(day(26) to 100_000L, day(26) to -5_000L, day(26) to 100_001L))
        val line = k.lineId(statement, 100_000)
        // E8: a debit line (below zero) is not a deposit's credit.
        k.confirm(deposit, confirmation("ACREDITADO", k.lineId(statement, -5_000))).expectError(422, "TRE_LINE_AMOUNT_MISMATCH")
        k.confirmed(deposit, confirmation("ACREDITADO", line))
        // E5: once confirmed, not again; E8: a matched line is taken.
        k
            .confirm(deposit, confirmation("ACREDITADO", k.lineId(statement, 100_001), reason = "x"))
            .expectError(409, "POS_DEPOSIT_NOT_IN_TRANSIT")
            .andExpect(jsonPath("$.params.status").value("CONFIRMADO"))
        val (_, second) = k.inTransit(branch = k.c.b2)
        k.confirm(second, confirmation("ACREDITADO", line)).expectError(409, "TRE_LINE_STATUS_INVALID")
        // E5: a deposit of before 14e is corrected, never confirmed (BR-POS-009 as revised).
        val (_, legacy) = k.closedWithDeposit()
        k
            .confirm(legacy, confirmation("NO_ACREDITADO", bearer = "COMPANY", reason = "x"))
            .expectError(409, "POS_DEPOSIT_NOT_IN_TRANSIT")
            .andExpect(jsonPath("$.params.status").value("PENDIENTE_CONCILIACION"))
        // E10: the difference's role named.
        k.c.role("CASH_DIFFERENCE", null)
        k
            .confirm(second, confirmation("NO_ACREDITADO", bearer = "COMPANY", reason = "x"))
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CASH_DIFFERENCE"))
        // A corrected deposit in transit is refused by the corrections (BR-POS-009 as revised).
        val (session, closedInTransit) = k.inTransit(by = k.till.cashier2)
        k.correct(session, closedInTransit, k.body("FALTANTE", amount = 1_000)).expectError(409, "POS_DEPOSIT_IN_TRANSIT")
    }

    @Test
    fun `TC-POS-021-06 a session in review waits, a replayed key answers the same`() {
        val k = desk()
        val session = k.till.opened()
        k.till.sold(140_000)
        val deposit = k.till.deposited(session, 100_000)
        // Counted 15 000 short of the expected 40 000, above the review limit: EN_REVISION.
        k.till.close(session, counted = 25_000, notes = "Faltante").andExpect(status().isOk).also {
            assertEquals("EN_REVISION", it.read("$.status"))
        }
        val body = confirmation("NO_ACREDITADO", bearer = "COMPANY", reason = "No llegó")
        k.confirm(deposit, body).expectError(409, "POS_SESSION_NOT_CLOSED").andExpect(jsonPath("$.params.status").value("EN_REVISION"))
        val (_, other) = k.inTransit(branch = k.c.b2)
        val key = key()
        val first = k.confirm(other, body, key = key).andExpect(status().isCreated).read<String>("$.confirmation.id")
        assertEquals(first, k.confirm(other, body, key = key).andExpect(status().isCreated).read<String>("$.confirmation.id"))
        k.confirm(other, body.replace("No llegó", "Otro"), key = key).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, auditEvents(k.c.tenant, "cash_deposit.confirm").size)
    }

    // ---- UC-POS-022 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-POS-022-01 the void reverses the entry, frees the line and puts the deposit back in transit`() {
        val k = desk()
        val (_, deposit) = k.inTransit()
        val line = k.lineId(k.statement(listOf(day(26) to 100_000L)), 100_000)
        val id = k.confirmed(deposit, confirmation("ACREDITADO", line))
        val voider = k.till.voider
        val answer = k.voidConfirmation(id, by = voider).andExpect(status().isOk)
        assertEquals("EN_TRANSITO", answer.read("$.status"))
        answer.andExpect(jsonPath("$.confirmation").doesNotExist())
        assertEquals("ANULADA", k.row(id)["status"])
        val entry = k.entryOf("CASH_DEPOSIT_CONFIRMATION", id)
        assertEquals("VOIDED", entry["status"])
        assertNull(k.liveClaim(line), "the line's claim released (BR-TRE-016)")
        val event = auditEvents(k.c.tenant, "cash_deposit.confirm_void").single()
        assertTrue(event.after!!.contains("EN_TRANSITO") && event.after!!.contains("RV-"), event.after)
        // Confirmed again, never credited this time.
        k.confirmed(deposit, confirmation("NO_ACREDITADO", bearer = "COMPANY", reason = "No llegó"))
        assertEquals("CONFIRMADO", k.depositStatus(deposit))
        // The deposit's own void waits for its confirmation's (BR-POS-015).
        val (session, open) = k.inTransit(close = false, branch = k.c.b2)
        k.confirmed(open, confirmation("NO_ACREDITADO", bearer = "COMPANY", reason = "No llegó"))
        k.till.voidDeposit(session, open).expectError(409, "POS_DEPOSIT_CONFIRMED")
    }

    @Test
    fun `TC-POS-022-02 who voids, and what holds it`() {
        val k = desk()
        val cashier = k.c.idOf(k.till.cashier)
        val (_, deposit) = k.inTransit()
        val statement = k.statement(listOf(day(26) to 90_000L))
        val id = k.confirmed(deposit, confirmation("ACREDITADO", k.lineId(statement, 90_000), bearer = "CASHIER", reason = "Faltó"))
        // E1, E4: bank.reconcile; never its author (BR-APR-007); never the cashier who owes it.
        k.voidConfirmation(id, by = k.till.accountant).expectError(403, "AUTH_FORBIDDEN")
        k
            .voidConfirmation(
                id,
                by = k.reconciler,
            ).expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("CASH_DEPOSIT_CONFIRMATION"))
        val cashierReconciler = signedIn(k.c.tenant, *CAJERO, "bank.reconcile")
        val (_, own) = k.inTransit(by = cashierReconciler, branch = k.c.b2)
        val ownId = k.confirmed(own, confirmation("NO_ACREDITADO", bearer = "COMPANY", reason = "x"))
        k
            .voidConfirmation(
                ownId,
                by = cashierReconciler,
            ).expectError(422, "POS_CONFIRMATION_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("CASHIER"))
        // E8: If-Match.
        k.voidConfirmation(id, version = 0).expectError(412, "VERSION_CONFLICT")
        // E6 (BR-POS-014): repaid, the shortage put on the cashier is not voided.
        assertEquals(10_000L, k.owed(cashier))
        val recorder = k.till.opened(k.till.accountant, branch = k.c.b2)
        k.till.accountant
            .post("/api/v1/cash-shortage-repayments", """{"cashierId":"$cashier","sessionId":"$recorder","amount":10000}""", key())
            .andExpect(status().isCreated)
        k
            .voidConfirmation(id)
            .expectError(409, "POS_CONFIRMATION_SHORTAGE_REPAID")
            .andExpect(jsonPath("$.params.owed").value(0))
            .andExpect(jsonPath("$.params.shortage").value(10_000))
        // E7 (BR-TRE-013): matched in a closed month's reconciliation, its void is refused.
        k.close(statement, 90_000).andExpect(status().isOk)
        val (_, again) = k.inTransit(by = k.till.cashier2)
        val nov = k.statement(listOf(day(26) to 100_000L), bank = k.other)
        val matched = k.confirmed(again, confirmation("ACREDITADO", k.lineId(nov, 100_000)))
        k.close(nov, 100_000).andExpect(status().isOk)
        k.voidConfirmation(matched).expectError(409, "TRE_ENTRY_RECONCILED")
        // E5: twice.
        k.voidConfirmation(ownId).andExpect(status().isOk)
        k
            .voidConfirmation(
                ownId,
            ).expectError(409, "POS_CONFIRMATION_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("ANULADA"))
    }

    // ---- UC-POS-023 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-POS-023-01 the deposits in transit, oldest first, with their age`() {
        val k = desk()
        val (_, older) = k.inTransit()
        clock.setTo(Instant.parse("2026-11-28T18:00:00Z"))
        val later = Corrections(till(k.c), { permissions -> signedIn(k.c.tenant, *permissions) }, difference = false)
        val (_, newer) = later.inTransit(branch = k.c.b2)
        val (_, done) = later.inTransit(by = later.till.cashier2)
        later.confirmed(done, confirmation("NO_ACREDITADO", bearer = "COMPANY", reason = "x"))
        val list = later.reconciler.get(DEPOSITS).andExpect(status().isOk)
        assertEquals(listOf(older, newer), list.read<List<String>>("$.items[*].id"))
        assertEquals(listOf(2, 0), list.read<List<Number>>("$.items[*].ageDays").map { it.toInt() })
        assertEquals("BI Monetaria", list.read("$.items[0].bankAccount.name"))
        assertEquals(listOf(newer, older), later.reconciler.get(DEPOSITS, "sort" to "-depositDate").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(older), later.reconciler.get(DEPOSITS, "minAgeDays" to "1").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(newer), later.reconciler.get(DEPOSITS, "branchId" to k.c.b2.toString()).read<List<String>>("$.items[*].id"))
        assertEquals(listOf(older), later.reconciler.get(DEPOSITS, "to" to "2026-11-27").read<List<String>>("$.items[*].id"))
        assertEquals(
            3,
            later.reconciler
                .get(DEPOSITS, "status" to "EN_TRANSITO", "status" to "CONFIRMADO")
                .read<List<Any>>("$.items")
                .size,
        )
        val page = later.reconciler.get(DEPOSITS, "size" to "1").andExpect(jsonPath("$.page.hasNext").value(true))
        assertEquals(listOf(older), page.read<List<String>>("$.items[*].id"))
        later.reconciler.get(DEPOSITS, "sort" to "slipReference").expectError(400, "SORT_FIELD_INVALID")
        later.reconciler.get(DEPOSITS, "status" to "OTRO").expectError(400, "QUERY_PARAM_INVALID")
        later.reconciler.get(DEPOSITS, "minAgeDays" to "-1").expectError(400, "QUERY_PARAM_INVALID")
        later.reconciler.get(DEPOSITS, "from" to "2026-11-28", "to" to "2026-11-27").expectError(400, "QUERY_PARAM_INVALID")
        // cash.read alone sees them, without the bank accounts unless bank.read; neither code, refused (E1).
        val reader = signedIn(k.c.tenant, CASH_READ)
        assertTrue(!reader.get(DEPOSITS).read<Map<String, Any?>>("$.items[0]").containsKey("bankAccount"))
        signedIn(k.c.tenant, "bank.read").get(DEPOSITS).expectError(403, "AUTH_FORBIDDEN")
        // Another tenant sees none of them.
        assertEquals(
            0,
            desk()
                .reconciler
                .get(DEPOSITS)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-POS-021-07 and TC-PER-006-07 the period close warns of the deposits in transit with the oldest's age`() {
        val k = desk()
        k.inTransit()
        clock.setTo(Instant.parse("2026-11-28T18:00:00Z"))
        val later = Corrections(till(k.c), { permissions -> signedIn(k.c.tenant, *permissions) }, difference = false)
        later.inTransit(branch = k.c.b2)
        val period = k.c.query("SELECT id FROM accounting_period WHERE year = 2026 AND month = 11").single()["id"]
        val reader = signedIn(k.c.tenant, "period.read", CASH_READ)
        val check = reader.get("/api/v1/periods/$period/checks").andExpect(status().isOk)
        val warning = check.read<List<Map<String, Any?>>>("$.items[?(@.code=='POS_DEPOSITS_IN_TRANSIT')]").single()
        assertEquals("WARNING", warning["severity"])
        assertEquals(2, (warning["count"] as Number).toInt())
        assertEquals(4, (warning["oldestDays"] as Number).toInt(), "26 to the 30th")
        val blind = signedIn(k.c.tenant, "period.read").get("/api/v1/periods/$period/checks")
        assertEquals(listOf(null), blind.read<List<Any?>>("$.items[?(@.code=='POS_DEPOSITS_IN_TRANSIT')].oldestDays"))
    }

    // ---- the database ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-POS-021-08 the database keeps a confirmation's rules`() {
        val k = desk()
        val c = k.c
        val (closedSession, deposit) = k.inTransit()
        val statement = k.statement(listOf(day(26) to 100_000L, day(26) to 50_000L))
        val id = k.confirmed(deposit, confirmation("ACREDITADO", k.lineId(statement, 100_000)))
        val line = k.lineId(statement, 100_000)
        val (_, pending) = k.inTransit(amount = 50_000, by = k.till.cashier2)
        val cashier2 = c.idOf(k.till.cashier2)
        val reconciler = c.idOf(k.reconciler)
        val entry = k.entryOf("CASH_DEPOSIT_CONFIRMATION", id)["id"]

        fun refused(
            vararg sql: String,
            expect: String?,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, sql.joinToString("; "))
            expect?.let { assertTrue(message!!.contains(it), "'$it' in $message") }
        }

        // The insert (cash_deposit_confirmation_guard), each clause on its own: a NO_ACREDITADO of [pending] by the reconciler.
        fun insert(
            deposit: String = pending,
            cashierId: UUID = cashier2,
            createdBy: UUID = reconciler,
            difference: Long = -50_000,
            date: String = "2026-11-26",
            account: String = PosDesk.DIFFERENCE,
            status: String = "REGISTRADA",
        ) = "INSERT INTO cash_deposit_confirmation (id, tenant_id, cash_deposit_id, " +
            "cashier_id, kind, confirmation_date, credited_amount, " +
            "difference, shortage_bearer, difference_account_id, reason, " +
            "entry_id, created_by, status) VALUES ('${UUID.randomUUID()}', " +
            "'${c.tenant}', '$deposit', '$cashierId', 'NO_ACREDITADO', '$date', 0, $difference, 'COMPANY', '${c.account(account)}', " +
            "'x', '$entry', '$createdBy', '$status')"
        refused(insert(status = "ANULADA"), expect = "inserted REGISTRADA at version 1")
        refused(insert(deposit = deposit), expect = "only a deposit in transit")
        refused(insert(cashierId = reconciler), expect = "names its deposit's session's cashier")
        refused(insert(createdBy = cashier2), expect = "neither the deposit's author nor its session's cashier")
        refused(insert(difference = -1), expect = "credited amount less the deposit's")
        refused(insert(date = "2026-11-25"), expect = "not dated before its deposit")
        refused(insert(account = PosDesk.OVERAGE), expect = "the CASH_DIFFERENCE role names")
        refused(
            "INSERT INTO cash_deposit_confirmation (id, tenant_id, cash_deposit_id, " +
                "cashier_id, kind, statement_line_id, bank_account_id, " +
                "bank_ledger_account_id, confirmation_date, credited_amount, difference, entry_id, created_by) VALUES " +
                "('${UUID.randomUUID()}', '${c.tenant}', '$pending', '$cashier2', 'ACREDITADO', '$line', '${c.closedBank}', " +
                "'${c.account(Codes.CLOSED_BANK)}', '2026-11-26', 50000, 0, '$entry', '$reconciler')",
            expect = "credited on an active bank account in GTQ",
        )
        // A session in review takes none (UC-POS-021 E6).
        val accountant = c.idOf(k.till.accountant)
        val review = k.till.opened(k.till.accountant, branch = c.b2)
        k.till.sold(140_000, by = k.till.accountant, branch = c.b2)
        val inReview = k.till.deposited(review, 100_000, by = k.till.accountant)
        k.till.close(review, counted = 25_000, notes = "Faltante", by = k.till.accountant).andExpect(status().isOk)
        refused(insert(deposit = inReview, cashierId = accountant, difference = -100_000), expect = "not in review")
        // The void (UPDATE): only REGISTRADA to ANULADA, its own columns, for its updater, by neither its author nor the cashier.
        val cashier = c.idOf(k.till.cashier)
        val other = UUID.randomUUID()

        fun void(
            by: UUID = other,
            updater: UUID = by,
            extra: String = "",
        ) = "UPDATE cash_deposit_confirmation SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$by', " +
            "updated_at = now(), updated_by = '$updater', version = version + 1$extra WHERE id = '$id'"
        refused(
            "UPDATE cash_deposit_confirmation SET reason = 'y', version = version + 1 WHERE id = '$id'",
            expect = "REGISTRADA to REGISTRADA is not a change of BR-POS-015",
        )
        refused(void(extra = ", reason = 'y'"), expect = "a void changes only its own columns")
        refused(void(updater = UUID.randomUUID()), expect = "a void is recorded for its updater")
        refused(void(by = reconciler), expect = "its author or the session's cashier does not void it")
        refused(void(by = cashier), expect = "its author or the session's cashier does not void it")
        refused("DELETE FROM cash_deposit_confirmation WHERE id = '$id'", expect = null)

        // The agreement (deferred), from the live confirmation with its guard disabled for one statement.
        // The deferred checks are run before the guard is enabled again (a table with pending trigger events is not altered).
        fun broken(vararg change: String) =
            arrayOf("ALTER TABLE cash_deposit_confirmation DISABLE TRIGGER cash_deposit_confirmation_guard_tg") + change +
                arrayOf(
                    "SET CONSTRAINTS ALL IMMEDIATE",
                    "ALTER TABLE cash_deposit_confirmation ENABLE TRIGGER cash_deposit_confirmation_guard_tg",
                )
        refused(
            *broken("UPDATE cash_deposit_confirmation SET confirmation_date = '2026-11-27' WHERE id = '$id'"),
            expect = "its entry must be its own",
        )
        refused(
            *broken("UPDATE cash_deposit_confirmation SET bank_ledger_account_id = '${c.account(Codes.OTHER_BANK)}' WHERE id = '$id'"),
            expect = "its entry debits the bank the credited amount",
        )
        refused(
            *broken("UPDATE cash_deposit_confirmation SET bank_account_id = '${k.other}' WHERE id = '$id'"),
            expect = "marked as having movements",
        )
        refused(
            *broken(
                "UPDATE cash_deposit_confirmation SET updated_at = now() WHERE id = '$id'",
                "ALTER TABLE cash_deposit DISABLE TRIGGER cash_deposit_guard_tg",
                "UPDATE cash_deposit SET status = 'EN_TRANSITO' WHERE id = '$deposit'",
            ),
            expect = "its deposit is CONFIRMADO exactly while a live confirmation names it",
        )
        // The deposit's side: CONFIRMADO exactly while a live confirmation names it.
        refused(
            "ALTER TABLE cash_deposit DISABLE TRIGGER cash_deposit_guard_tg",
            "UPDATE cash_deposit SET status = 'EN_TRANSITO' WHERE id = '$deposit'",
            "SET CONSTRAINTS ALL IMMEDIATE",
            expect = "CONFIRMADO exactly while a live confirmation names it",
        )
        // The line's claim (BR-TRE-016), from either side.
        refused(
            "ALTER TABLE bank_statement_line_claim DISABLE TRIGGER bank_statement_line_claim_guard_tg",
            "UPDATE bank_statement_line_claim SET status = 'LIBERADA', " +
                "released_at = now(), released_by = '$other' WHERE document_id = '$id'",
            "SET CONSTRAINTS bank_statement_line_claim_confirmation_tg IMMEDIATE",
            expect = "holds the line's claim while registered",
        )
        val depositEntry = c.query("SELECT entry_id FROM cash_deposit WHERE id = ?::uuid", deposit).single()["entry_id"]
        refused(
            "ALTER TABLE bank_statement_line_claim DISABLE TRIGGER bank_statement_line_claim_guard_tg",
            "UPDATE bank_statement_line_claim SET entry_id = '$depositEntry' WHERE document_id = '$id'",
            "SET CONSTRAINTS bank_statement_line_claim_confirmation_tg IMMEDIATE",
            expect = "it names a deposit confirmation credited from its line",
        )
        // The journal's side: the entry voided alone, and an entry naming a confirmation that does not name it back.
        refused(
            "BEGIN; UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', version = version + 1 WHERE id = '$entry'; COMMIT",
            expect = null,
        )
        val year = 2026

        fun nextTb() = "TB-$year-${"%06d".format((c.counter("TB") ?: 0) + 1)}"
        refused(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'TB' AND year = $year",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose) VALUES " +
                "('${UUID.randomUUID()}', '${c.tenant}', '${nextTb()}', 'TB', 'SALES', '2026-11-26', (SELECT id FROM accounting_period " +
                "WHERE year = $year AND month = 11), 'POSTED', 'GTQ', 1000, 2, 'X', now(), '$reconciler', now(), '$reconciler', " +
                "'CASH_DEPOSIT_CONFIRMATION', '${UUID.randomUUID()}', 'MAIN')",
            expect = "is that confirmation's entry",
        )
        // Recorded from a line, it is matched with it in its own transaction (BR-TRE-015): forged without the match.
        val pendingRow = c.query("SELECT amount, debit_account_id, slip_reference FROM cash_deposit WHERE id = ?::uuid", pending).single()
        val forged = UUID.randomUUID()
        val forgedEntry = UUID.randomUUID()
        val second = k.lineId(statement, 50_000)
        refused(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'TB' AND year = $year",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, " +
                "entry_date, document_date, period_id, status, currency, total, " +
                "line_count, reference, created_at, created_by, updated_at, " +
                "updated_by, document_type, document_id, document_purpose) VALUES " +
                "('$forgedEntry', '${c.tenant}', '${nextTb()}', 'TB', 'SALES', " +
                "'2026-11-26', '2026-11-26', (SELECT id FROM accounting_period " +
                "WHERE year = $year AND month = 11), 'POSTED', 'GTQ', 50000, 2, '${pendingRow["slip_reference"]}', now(), '$reconciler', " +
                "now(), '$reconciler', 'CASH_DEPOSIT_CONFIRMATION', '$forged', 'MAIN')",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) VALUES " +
                "('${c.tenant}', '$forgedEntry', 1, '${c.account(Codes.BANK)}', 50000, 0, '${c.b1}'), " +
                "('${c.tenant}', '$forgedEntry', 2, '${pendingRow["debit_account_id"]}', 0, 50000, '${c.b1}')",
            "INSERT INTO cash_deposit_confirmation (id, tenant_id, cash_deposit_id, " +
                "cashier_id, kind, statement_line_id, bank_account_id, " +
                "bank_ledger_account_id, confirmation_date, credited_amount, difference, entry_id, created_by) VALUES ('$forged', " +
                "'${c.tenant}', '$pending', '$cashier2', 'ACREDITADO', '$second', '${c.bank}', '${c.account(Codes.BANK)}', '2026-11-26', " +
                "50000, 0, '$forgedEntry', '$reconciler')",
            "UPDATE cash_deposit SET status = 'CONFIRMADO', version = version + 1 WHERE id = '$pending'",
            "SET CONSTRAINTS cash_deposit_confirmation_check_tg IMMEDIATE",
            expect = "it is matched with it when it is recorded",
        )
        assertEquals("REGISTRADA", k.row(id)["status"])
        assertEquals("EN_TRANSITO", k.depositStatus(pending))
        assertEquals(
            closedSession,
            c.query("SELECT cash_session_id::text AS s FROM cash_deposit WHERE id = ?::uuid", deposit).single()["s"],
        )
        // The confirmation's side of "CONFIRMADO exactly while a live confirmation names it": once voided, a write of the
        // confirmation that leaves its deposit CONFIRMADO is refused by the confirmation's own agreement, which runs first.
        k.voidConfirmation(id).andExpect(status().isOk)
        assertEquals("EN_TRANSITO", k.depositStatus(deposit))
        refused(
            *broken(
                "UPDATE cash_deposit_confirmation SET updated_at = now() WHERE id = '$id'",
                "ALTER TABLE cash_deposit DISABLE TRIGGER cash_deposit_guard_tg",
                "UPDATE cash_deposit SET status = 'CONFIRMADO' WHERE id = '$deposit'",
            ),
            expect = "its deposit is CONFIRMADO exactly while a live confirmation names it",
        )
        assertEquals("EN_TRANSITO", k.depositStatus(deposit))
    }

    @Test
    fun `TC-POS-022-03 the database keeps a repaid shortage's confirmation`() {
        val k = desk()
        val c = k.c
        val cashier = c.idOf(k.till.cashier)
        val (_, deposit) = k.inTransit()
        val id = k.confirmed(deposit, confirmation("NO_ACREDITADO", bearer = "CASHIER", reason = "No llegó"))
        assertEquals(100_000L, k.owed(cashier))
        // "Faltantes de cajeros" (UC-POS-020) counts the confirmation's shortage as the bound does (db-reviewer 2026-12-11, F2).
        val owing =
            k.till.voider
                .get("/api/v1/cash-shortages")
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.items")
        assertEquals(
            listOf(listOf(cashier.toString(), 1, 100_000, 0, 100_000)),
            owing.map {
                listOf((it["cashier"] as Map<*, *>)["id"], it["shortageCount"], it["shortages"], it["repayments"], it["balance"])
            },
        )
        val recorder = k.till.opened(k.till.accountant, branch = c.b2)
        k.till.accountant
            .post("/api/v1/cash-shortage-repayments", """{"cashierId":"$cashier","sessionId":"$recorder","amount":100000}""", key())
            .andExpect(status().isCreated)
        assertEquals(0L, k.owed(cashier))
        val other = UUID.randomUUID()
        val message =
            c.ownerError(
                "UPDATE cash_deposit_confirmation SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$other', " +
                    "updated_at = now(), updated_by = '$other', version = version + 1 WHERE id = '$id'",
            )
        assertTrue(message!!.contains("would leave the cashier owing"), message)
    }

    private companion object {
        const val DEPOSITS = "/api/v1/cash-deposits"
        const val CONFIRMATIONS = "/api/v1/cash-deposit-confirmations"
    }
}
