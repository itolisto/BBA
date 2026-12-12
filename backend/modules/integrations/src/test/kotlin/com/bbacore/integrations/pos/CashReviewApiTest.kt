package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_SESSIONS
import com.bbacore.integrations.sal.Codes
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.httpStatus
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.util.UUID

/**
 * The fix round of 7d (2026-11-26): a close above the company's limit waits for review (UC-POS-005 A6, BR-POS-007), its review
 * (UC-POS-007), and a supervisor's close of an orphaned session (UC-POS-005 A5, BR-POS-008).
 */
class CashReviewApiTest : SaleTestBase() {
    private fun SalesCompany.closeEntry(session: String) =
        query("SELECT * FROM journal_entry WHERE document_id = ?::uuid AND document_type = 'CASH_SESSION'", session).singleOrNull()

    private fun SalesCompany.row(session: String) = query("SELECT * FROM cash_session WHERE id = ?::uuid", session).single()

    /** The company's limit, written as the owner (UC-POS-009 has its own tests). */
    private fun SalesCompany.limit(cents: Long) =
        owner(
            "INSERT INTO cash_setting (id, tenant_id, difference_limit, created_by) VALUES ('${UUID.randomUUID()}', '$tenant', $cents, " +
                "'${UUID.randomUUID()}') ON CONFLICT (tenant_id) DO UPDATE SET difference_limit = EXCLUDED.difference_limit, " +
                "version = cash_setting.version + 1",
        )

    private fun PosDesk.review(
        id: String,
        decision: String = "CONFIRM",
        by: TestClient = treasurer,
        reason: String = "Recontado con el cajero",
        version: Long? = null,
        key: Map<String, String> = key(),
        // BR-POS-013 (slice 15b stage 4): a confirmed shortage names its bearer; an overage's confirmation passes null.
        bearer: String? = if (decision == "CONFIRM") "COMPANY" else null,
        body: String = """{"decision":"$decision","reason":"$reason"${bearer?.let { ""","bearer":"$it"""" } ?: ""}}""",
    ): ResultActions = by.post("$CASH_SESSIONS/$id/review", body, ifMatch(version ?: version(id)) + key)

    /** A session of [by] at [branch] with one cash sale of [sale], counted [short] below the expected cash: in review above 10 000. */
    private fun PosDesk.inReview(
        sale: Long = 40_000,
        short: Long = 15_000,
        by: TestClient = cashier,
        branch: UUID = c.b1,
    ): String {
        val id = opened(by, branch)
        sold(sale, by, branch)
        close(id, counted = sale - short, notes = "Faltante grande", by = by).andExpect(status().isOk).also {
            assertEquals("EN_REVISION", it.read("$.status"))
        }
        return id
    }

    @Test
    fun `TC-POS-005-14 above the limit, TC-PER-006-03 the cash sessions' lines`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        // At the default limit (Q100.00): -10 000 posts at once, -10 001 waits.
        val atLimit = t.opened()
        t.sold(40_000)
        t.close(atLimit, counted = 30_000, notes = "Faltante").andExpect(status().isOk).also {
            assertEquals("CERRADA", it.read("$.status"))
        }
        assertEquals("EG", c.closeEntry(atLimit)!!["type"])
        val above = t.opened(t.cashier2)
        t.sold(40_000, by = t.cashier2)
        val kept = t.deposited(above, 10_000, by = t.cashier2)
        val waiting = t.close(above, counted = 19_999, notes = "Faltante", by = t.cashier2).andExpect(status().isOk)
        assertEquals("EN_REVISION", waiting.read("$.status"))
        assertNull(waiting.read<Any?>("$.closeEntry"))
        assertEquals(-10_001, waiting.read<Number>("$.difference").toInt())
        assertEquals(19_999, waiting.read<Number>("$.countedCash").toInt())
        assertEquals(40_000, waiting.read<Number>("$.cashSales").toInt())
        assertNull(c.closeEntry(above), "nothing posts while in review")
        val event = auditEvents(c.tenant, "cash_session.close").last()
        assertEquals("CRITICAL", event.severity)
        listOf("\"status\": \"EN_REVISION\"", "\"limit\": 10000", "\"difference\": -10001").forEach {
            assertTrue(event.after!!.contains(it), "$it in ${event.after}")
        }
        // With the limit at 5 000, an overage of 5 001 waits too; no system account is read for it.
        c.limit(5_000)
        c.role("CASH_DIFFERENCE", null)
        val over = t.opened(t.cashier, branch = c.b2)
        t.sold(40_000, branch = c.b2)
        t.close(over, counted = 45_001, notes = "Sobrante", by = t.cashier).andExpect(status().isOk).also {
            assertEquals("EN_REVISION", it.read("$.status"))
        }
        // Nothing counts in a session in review.
        val sale = t.creditSale(10_000)
        t
            .deposit(
                above,
                1,
                by = t.cashier2,
            ).expectError(409, "POS_SESSION_NOT_OPEN")
            .andExpect(jsonPath("$.params.status").value("EN_REVISION"))
        t.close(above, counted = 0, notes = "x", by = t.cashier2).expectError(409, "POS_SESSION_NOT_OPEN")
        t.voidDeposit(above, kept).expectError(409, "POS_SESSION_NOT_OPEN").andExpect(jsonPath("$.params.status").value("EN_REVISION"))
        t.sale(1_000, by = t.cashier2).expectError(409, "POS_SESSION_REQUIRED")
        t.receipt(sale, 1_000, by = t.cashier2).expectError(409, "POS_SESSION_REQUIRED")
        // Since slice 15b (D1) its cashier may open another session at the branch while it waits: TC-POS-003-17.
        // The period of the close date cannot close while the session waits (BR-PER-005, holder CASH_SESSION).
        val today = c.today()
        val period = c.periods.getValue(today.year).getValue(today.monthValue)
        val version =
            c.closer
                .get("/api/v1/periods", "year" to today.year.toString())
                .read<List<Number>>("$.items[?(@.id == '$period')].version")
                .single()
        c.closer
            .post("/api/v1/periods/$period/close", null, ifMatch(version))
            .expectError(409, "PER_DOCUMENTS_PENDING")
            // Since slice 13a the first failing check answers (UC-PER-006's order: severity, holder, code). Since slice 14e the
            // session's deposits are in transit, not book items of a bank account (BR-POS-015), so no reconciliation is owed and the
            // session's own check comes first.
            .andExpect(jsonPath("$.params.check").value("POS_CLOSES_IN_REVIEW"))
            .andExpect(jsonPath("$.params.holder").value("CASH_SESSION"))
        // TC-PER-006-03: the cash sessions' lines of the period's checks, with their counts for a reader of the sessions.
        val lines =
            signedIn(c.tenant, "period.read", "cash.read")
                .get("/api/v1/periods/$period/checks")
                .read<List<Map<String, Any?>>>("$.items[?(@.holder == 'CASH_SESSION')]")
        assertEquals(listOf("POS_CLOSES_IN_REVIEW" to 2, "POS_SESSIONS_OPEN" to 0), lines.map { it["code"] to it["count"] })
        // A6: a close above the limit holds today's period, so it is refused when that period is closed (Postings.checkPeriod).
        val late = t.opened(t.cashier2, branch = c.b2)
        t.sold(40_000, by = t.cashier2, branch = c.b2)
        val expected = t.expected(late)
        c.closePeriod(today.year, today.monthValue)
        t
            .close(late, counted = 20_000, expected = expected, notes = "Faltante", by = t.cashier2)
            .expectError(409, "JRN_PERIOD_CLOSED")
        assertEquals("ABIERTA", c.row(late)["status"])
    }

    @Test
    fun `TC-POS-005-16 a supervisor closes an orphaned session`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val id = t.opened()
        t.sold(40_000)
        val cashier = c.idOf(t.cashier)
        // While the cashier is an active user holding cash.operate, only they close it.
        t.close(id, counted = 40_000, by = t.treasurer).expectError(403, "POS_SESSION_NOT_OWN")
        assertEquals(false, t.session(id, t.treasurer).read<Boolean>("$.cashierOrphaned"))
        c.owner("UPDATE app_user SET active = false, version = version + 1 WHERE id = '$cashier'")
        assertEquals(true, t.session(id, t.treasurer).read<Boolean>("$.cashierOrphaned"))
        t.close(id, counted = 40_000, by = t.cashier2).expectError(404, "RESOURCE_NOT_FOUND")
        val closed =
            t
                .close(
                    id,
                    counted = 39_000,
                    notes = "Faltante al cerrar por el supervisor",
                    by = t.treasurer,
                ).andExpect(status().isOk)
        assertEquals("CERRADA", closed.read("$.status"))
        assertEquals(c.idOf(t.treasurer).toString(), closed.read("$.closedBy.id"))
        assertEquals("EG", c.closeEntry(id)!!["type"])
        // Another orphaned session (its cashier's profile without cash.operate), closed above the limit: a third person reviews it.
        val other = t.opened(t.cashier2)
        t.sold(40_000, by = t.cashier2)
        val plain = signedIn(c.tenant, "sale.read")
        c.owner(
            "UPDATE app_user SET profile_id = (SELECT profile_id FROM app_user WHERE id = '${c.idOf(plain)}'), version = version + 1 " +
                "WHERE id = '${c.idOf(t.cashier2)}'",
        )
        t.close(other, counted = 20_000, notes = "Faltante grande", by = t.treasurer).andExpect(status().isOk).also {
            assertEquals("EN_REVISION", it.read("$.status"))
        }
        t.review(other, by = t.treasurer).expectError(422, "POS_REVIEW_SAME_PERSON").andExpect(jsonPath("$.params.role").value("COUNTER"))
        t.review(other, by = t.accountant).andExpect(status().isOk).also { assertEquals("CERRADA", it.read("$.status")) }
        // The database: who counts is the cashier while the cashier can (an active session of a cashier who operates).
        c.owner("UPDATE app_user SET active = true, version = version + 1 WHERE id = '$cashier'")
        val third = t.opened(signedIn(c.tenant, *CAJERO), branch = c.b2)
        val supervisor = UUID.randomUUID()
        val message =
            c.ownerError(
                "UPDATE cash_session SET status = 'CERRADA', cash_sales = 0, cash_receipts = 0, card_sales = 0, deposits = 0, " +
                    "expected_cash = 0, counted_cash = 0, difference = 0, closed_at = now(), closed_by = '$supervisor', " +
                    "updated_by = '$supervisor', close_date = opening_date, version = version + 1 WHERE id = '$third'",
            )
        assertTrue(message!!.contains("while the cashier can (BR-POS-008)"), message)
    }

    @Test
    fun `TC-POS-007-02 confirm posts on the count's date`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        // The count is made today; the review a day later, by a treasurer signed in then (the clock moved first).
        val countDate = c.today()
        val id = t.inReview(sale = 40_000, short = 15_000)
        val cashierName = t.session(id, t.cashier).read<String>("$.cashier.name")
        clock.advance(Duration.ofDays(1))
        assertEquals(2L, t.session(id, t.treasurer).read<Number>("$.version").toLong())
        val frozen = c.row(id)
        val answer =
            t
                .review(id, version = 2, reason = "Recontado: faltan Q150.00")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"3\""))
        assertEquals("CERRADA", answer.read("$.status"))
        assertEquals(c.idOf(t.treasurer).toString(), answer.read("$.reviewedBy.id"))
        assertEquals("Recontado: faltan Q150.00", answer.read("$.reviewReason"))
        assertNotNull(answer.read<String?>("$.reviewedAt"))
        val after = c.row(id)
        listOf(
            "cash_sales",
            "cash_receipts",
            "card_sales",
            "deposits",
            "expected_cash",
            "counted_cash",
            "difference",
            "closed_at",
            "closed_by",
            "close_date",
            "close_notes",
        ).forEach { assertEquals(frozen[it], after[it], it) }
        val entry = c.closeEntry(id)!!
        assertEquals("EG", entry["type"])
        assertEquals(countDate, (entry["entry_date"] as java.sql.Date).toLocalDate(), "dated the count's date, not today")
        assertEquals("POSTED", entry["status"])
        assertTrue((entry["concept"] as String).contains(cashierName))
        assertEquals(
            listOf(Triple(Codes.CASH, 0L, 15_000L), Triple(PosDesk.DIFFERENCE, 15_000L, 0L)),
            c.entryLines(entry["id"]).map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        assertEquals(answer.read<String>("$.closeEntry.number"), entry["number"])
        val event = auditEvents(c.tenant, "cash_session.review").single()
        assertEquals("CRITICAL", event.severity)
        listOf("\"decision\": \"CONFIRM\"", "\"reason\": \"Recontado: faltan Q150.00\"", "\"entry\": \"EG-").forEach {
            assertTrue(event.after!!.contains(it), "$it in ${event.after}")
        }
        // An overage confirmed posts IN (people signed in after the clock moved).
        val late = signedIn(c.tenant, *CAJERO)
        val over = t.opened(late)
        t.sold(10_000, by = late)
        t.close(over, counted = 30_000, expected = 10_000, notes = "Sobrante", by = late, version = 1).andExpect(status().isOk)
        // BR-POS-013 (slice 15b stage 4): an overage names no bearer and credits CASH_OVERAGE.
        c.role("CASH_OVERAGE", PosDesk.OVERAGE)
        t.review(over, by = t.accountant, version = 2, bearer = null).andExpect(status().isOk)
        assertEquals("IN", c.closeEntry(over)!!["type"])
        assertEquals(PosDesk.OVERAGE, c.entryLines(c.closeEntry(over)!!["id"])[1]["code"])
    }

    @Test
    fun `TC-POS-007-03 reject reopens it`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val id = t.inReview()
        val rejected = t.review(id, decision = "REJECT", by = t.accountant, reason = "Contar de nuevo").andExpect(status().isOk)
        assertEquals("ABIERTA", rejected.read("$.status"))
        assertEquals(3, rejected.read<Number>("$.version").toInt())
        listOf("countedCash", "difference", "closeNotes", "closedAt", "closedBy", "closeDate", "closeEntry", "reviewedBy").forEach {
            assertNull(rejected.read<Any?>("$.$it"), it)
        }
        assertNull(c.closeEntry(id))
        val event = auditEvents(c.tenant, "cash_session.review").single()
        assertEquals("CRITICAL", event.severity)
        listOf("\"decision\": \"REJECT\"", "\"countedCash\": 25000", "\"difference\": -15000").forEach {
            assertTrue((event.after + event.before).contains(it), "$it in the event")
        }
        // Open again: it counts a new sale, and is closed within the limit.
        t.sold(5_000)
        assertEquals(45_000L, t.expected(id))
        t.close(id, counted = 45_000).andExpect(status().isOk).also { assertEquals("CERRADA", it.read("$.status")) }
    }

    @Test
    fun `TC-POS-007-04 who may review`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val id = t.inReview()
        t.review(id, by = t.cashier).expectError(422, "POS_REVIEW_SAME_PERSON").andExpect(jsonPath("$.params.role").value("CASHIER"))
        t.review(id, by = t.cashier2).expectError(404, "RESOURCE_NOT_FOUND")
        t
            .review(
                id,
                by = t.auditor,
                version = 2,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.operate"))
        val admin = signedIn(c.tenant, "cash.read", "cash.operate", "sale.create", "sale.read", "customer.read")
        val own = t.inReview(by = admin, branch = c.b2)
        t.review(own, by = admin).expectError(422, "POS_REVIEW_SAME_PERSON").andExpect(jsonPath("$.params.role").value("CASHIER"))
        assertEquals("EN_REVISION", c.row(id)["status"])
        t.review(id).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-007-05 body, status, versions, key, tenant`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val id = t.inReview()

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = t
            .review(
                id,
                body = body,
                version = 2,
            ).expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused("""{"reason":"x"}""", "decision" to "REQUIRED")
        refused("""{"decision":"MAYBE","reason":"x"}""", "decision" to "NOT_ALLOWED_VALUE")
        refused("""{"decision":"CONFIRM"}""", "reason" to "REQUIRED")
        refused("""{"decision":"CONFIRM","reason":"   "}""", "reason" to "REQUIRED")
        refused("""{"decision":"CONFIRM","reason":"${"x".repeat(501)}"}""", "reason" to "TOO_LONG")
        refused("""{"decision":"CONFIRM","reason":"x","entryId":"y"}""", "entryId" to "UNKNOWN_FIELD")
        t.review(id, version = 1).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(2))
        t.treasurer
            .post("$CASH_SESSIONS/$id/review", """{"decision":"CONFIRM","reason":"x"}""", key())
            .expectError(428, "VERSION_REQUIRED")
        t.treasurer
            .post("$CASH_SESSIONS/$id/review", """{"decision":"CONFIRM","reason":"x"}""", ifMatch(2))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertTrue(it.fieldErrors().any { e -> e.first == "Idempotency-Key" }) }
        assertNull(c.counter("EG"), "no number taken by a refusal")
        val replay = key()
        t.review(id, version = 2, key = replay).andExpect(status().isOk)
        t.review(id, version = 2, key = replay).andExpect(status().isOk).also { assertEquals("CERRADA", it.read("$.status")) }
        assertEquals(1L, c.counter("EG"), "one entry")
        t.review(id, version = 3).expectError(409, "POS_SESSION_NOT_IN_REVIEW").andExpect(jsonPath("$.params.status").value("CERRADA"))
        val open = t.opened(t.cashier2)
        t.review(open, version = 1).expectError(409, "POS_SESSION_NOT_IN_REVIEW").andExpect(jsonPath("$.params.status").value("ABIERTA"))
        // Tenant isolation: A's session is not found in B.
        val other = company()
        val treasurerOfB = till(other).treasurer
        t.review(id, by = treasurerOfB, version = 3).expectError(404, "RESOURCE_NOT_FOUND")
        t.review(UUID.randomUUID().toString(), version = 1).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-POS-007-06 the confirmation's posting is refused`() {
        val c = company()
        val t = till(c)
        val id = t.inReview()
        c.role("CASH_DIFFERENCE", null)
        t.review(id).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING").andExpect(jsonPath("$.params.role").value("CASH_DIFFERENCE"))
        assertEquals("EN_REVISION", c.row(id)["status"])
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE code = '${PosDesk.DIFFERENCE}'")
        t.review(id).expectError(422, "JRN_LINE_DIMENSION_REQUIRED").andExpect(jsonPath("$.params.line").value(2))
        assertEquals("EN_REVISION", c.row(id)["status"])
        assertNull(c.counter("EG"), "no number taken")
        t.review(id, decision = "REJECT").andExpect(status().isOk).also { assertEquals("ABIERTA", it.read("$.status")) }
        // A value the count named, deactivated since: the ledger's own code, not a field error of a body that names none.
        c.owner("UPDATE account SET require_cost_center = false, version = version + 1 WHERE code = '${PosDesk.DIFFERENCE}'")
        t.sold(1, by = t.cashier)
        t
            .close(id, counted = 25_000, notes = "Faltante", extra = """"costCenterId":"${c.cc}"""")
            .andExpect(status().isOk)
            .also { assertEquals("EN_REVISION", it.read("$.status")) }
        c.owner("UPDATE cost_center SET active = false, version = version + 1 WHERE id = '${c.cc}'")
        t.review(id).expectError(422, "JRN_LINE_DIMENSION_INACTIVE")
        assertEquals("EN_REVISION", c.row(id)["status"])
    }

    @Test
    fun `TC-POS-007-07 a void while in review`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        // Confirmed: the void after the count stays in the frozen figures.
        val first = t.opened()
        t.sold(30_000)
        val voided = t.sold(20_000)
        t.close(first, counted = 30_000, notes = "Faltante").andExpect(status().isOk)
        c.void(voided).andExpect(status().isOk)
        runWorkerFor(c)
        t.review(first).andExpect(status().isOk)
        val confirmed = t.session(first)
        assertEquals(50_000, confirmed.read<Number>("$.cashSales").toInt())
        assertEquals(listOf(true), confirmed.read<List<Boolean>>("$.sales[?(@.id == '$voided')].voidedAfterClose"))
        // Rejected: the figures are live again without it.
        val second = t.opened(t.cashier2)
        t.sold(30_000, by = t.cashier2)
        val gone = t.sold(20_000, by = t.cashier2)
        t.close(second, counted = 30_000, notes = "Faltante", by = t.cashier2).andExpect(status().isOk)
        c.void(gone).andExpect(status().isOk)
        runWorkerFor(c)
        t.review(second, decision = "REJECT").andExpect(status().isOk)
        assertEquals(30_000, t.session(second).read<Number>("$.cashSales").toInt())
    }

    @Test
    fun `TC-POS-007-08 the database keeps the review`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val review = t.inReview()
        val cashier = c.idOf(t.cashier)
        val open = t.opened(t.cashier2)
        t.sold(40_000, by = t.cashier2)

        fun refused(
            sql: String,
            expect: String? = null,
        ) {
            val message = c.ownerError(sql)
            assertNotNull(message, sql)
            expect?.let { assertTrue(message!!.contains(it), "'$it' in $message") }
        }

        fun count(
            status: String,
            counted: Long,
            extra: String = "",
        ) = "UPDATE cash_session SET status = '$status', cash_sales = 40000, cash_receipts = 0, card_sales = 0, deposits = 0, " +
            "expected_cash = 40000, counted_cash = $counted, difference = $counted - 40000, close_notes = 'x', closed_at = now(), " +
            "closed_by = cashier_id, close_date = opening_date, version = version + 1$extra WHERE id = '$open'"
        // The limit decides the state: a close above it cannot be CERRADA, one within it cannot wait.
        refused(count("CERRADA", 20_000), expect = "BR-POS-007")
        refused(count("EN_REVISION", 39_000), expect = "BR-POS-007")
        // db-reviewer I1: the close is written by who counted it.
        refused(count("CERRADA", 40_000, extra = ", updated_by = '${UUID.randomUUID()}'"), expect = "written by who counted")
        refused(
            count("CERRADA", 40_000, extra = ", reviewed_by = '${UUID.randomUUID()}', reviewed_at = now(), review_reason = 'x'"),
            expect = "BR-POS-007",
        )
        val entry = "(SELECT entry_id FROM sale ORDER BY created_at LIMIT 1)"

        fun confirm(
            by: String,
            extra: String = "",
        ) = "UPDATE cash_session SET status = 'CERRADA', close_entry_id = $entry, reviewed_by = $by, reviewed_at = now(), " +
            "review_reason = 'x', updated_by = $by, version = version + 1$extra WHERE id = '$review'"
        refused(confirm("cashier_id"), expect = "does not review it (BR-POS-007)")
        refused(confirm("closed_by"), expect = "does not review it (BR-POS-007)")
        val someone = "'${UUID.randomUUID()}'"
        refused(confirm(someone, extra = ", counted_cash = 30000, difference = -10000"), expect = "keeping the count")
        refused(confirm(someone).replace("review_reason = 'x'", "review_reason = NULL"), expect = "cash_session_review_ck")
        // db-reviewer W1: a rejection by the cashier (or who counted) is refused too.
        refused(
            "UPDATE cash_session SET status = 'ABIERTA', version = version + 1 WHERE id = '$review'",
            expect = "does not review it",
        )
        refused(
            "UPDATE cash_session SET status = 'CERRADA', reviewed_by = '${UUID.randomUUID()}', reviewed_at = now(), " +
                "version = version + 1 WHERE id = '$review'",
        )
        refused(
            "UPDATE cash_session SET status = 'CERRADA', close_entry_id = $entry, version = version + 1 WHERE id = '$review'",
            expect = "BR-POS-007",
        )
        refused(
            "UPDATE cash_session SET status = 'ABIERTA', updated_by = $someone, version = version + 1 WHERE id = '$review'",
            expect = "cash_session_close_ck",
        )
        // A closed session never goes back; a session is opened on a terminal (slice 15b: one in review no longer keeps its cashier
        // from opening another at the branch, D1, TC-POS-003-17).
        val closed = t.opened(t.cashier, branch = c.b2)
        t.close(closed, counted = 0).andExpect(status().isOk)
        refused("UPDATE cash_session SET status = 'EN_REVISION', version = version + 1 WHERE id = '$closed'", expect = "BR-POS-001")
        refused(
            "INSERT INTO cash_session (id, tenant_id, number, branch_id, cashier_id, opening_date, opened_at, opening_float, created_by) " +
                "VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'CAJ-${c.today().year}-900009', '${c.b1}', '$cashier', '${c.today()}', " +
                "now(), 0, '$cashier')",
            expect = "BR-POS-010",
        )
        assertEquals("EN_REVISION", c.row(review)["status"])
    }

    @Test
    fun `TC-POS-007-09 at once`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val id = t.inReview()
        val race =
            t.concurrently(
                { t.review(id, decision = "CONFIRM", version = 2) },
                { t.review(id, decision = "REJECT", by = t.accountant, version = 2) },
            )
        val codes = race.map { it.httpStatus() }.sorted()
        assertEquals(200, codes.first())
        assertTrue(codes.last() == 409 || codes.last() == 412, "$codes")
        assertTrue((c.counter("EG") ?: 0L) <= 1L, "one entry at most")
        // A review and a void of a counted sale at once: both pass, in either order.
        val second = t.opened(t.cashier2)
        val sale = t.sold(40_000, by = t.cashier2)
        t.close(second, counted = 25_000, notes = "Faltante", by = t.cashier2).andExpect(status().isOk)
        val both = t.concurrently({ t.review(second, version = 2) }, { c.void(sale) })
        assertEquals(listOf(200, 200), both.map { it.httpStatus() })
    }

    @Test
    fun `TC-POS-007-11 the shortage's bearer`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val id = t.inReview()

        fun refused(
            bearer: String?,
            decision: String = "CONFIRM",
            code: String,
        ) = t
            .review(id, decision = decision, bearer = bearer, version = 2)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("bearer" to code), it.fieldErrors()) }
        // E8 (BR-POS-013): a shortage's confirmation names its bearer, of the two values; a rejection names none.
        refused(null, code = "REQUIRED")
        refused("SUPERVISOR", code = "NOT_ALLOWED_VALUE")
        refused("COMPANY", decision = "REJECT", code = "NOT_ALLOWED_VALUE")
        // The cashier's shortage debits CASH_SHORTAGE_RECEIVABLE, which only that confirmation reads (E6).
        t
            .review(id, bearer = "CASHIER", version = 2)
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CASH_SHORTAGE_RECEIVABLE"))
        c.role("CASH_SHORTAGE_RECEIVABLE", PosDesk.SHORTAGE)
        val answer = t.review(id, bearer = "CASHIER", version = 2).andExpect(status().isOk)
        assertEquals("CERRADA", answer.read("$.status"))
        assertEquals("CASHIER", answer.read("$.shortageBearer"))
        assertEquals(
            listOf(Triple(Codes.CASH, 0L, 15_000L), Triple(PosDesk.SHORTAGE, 15_000L, 0L)),
            c.entryLines(c.closeEntry(id)!!["id"]).map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        val event = auditEvents(c.tenant, "cash_session.review").single()
        assertEquals("CRITICAL", event.severity)
        assertTrue(event.after!!.contains("\"shortageBearer\": \"CASHIER\""), event.after)
        // The company's shortage debits CASH_DIFFERENCE.
        val second = t.inReview(by = t.cashier2)
        t.review(second, bearer = "COMPANY").andExpect(status().isOk).also { assertEquals("COMPANY", it.read("$.shortageBearer")) }
        assertEquals(PosDesk.DIFFERENCE, c.entryLines(c.closeEntry(second)!!["id"])[1]["code"])
        // An overage names no bearer.
        c.role("CASH_OVERAGE", PosDesk.OVERAGE)
        val over = t.opened(t.cashier, branch = c.b2)
        t.sold(10_000, branch = c.b2)
        t
            .close(
                over,
                counted = 30_000,
                notes = "Sobrante",
            ).andExpect(status().isOk)
            .also { assertEquals("EN_REVISION", it.read("$.status")) }
        t
            .review(over, bearer = "COMPANY")
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("bearer" to "NOT_ALLOWED_VALUE"), it.fieldErrors()) }
        t.review(over, bearer = null).andExpect(status().isOk).also { assertNull(it.read<Any?>("$.shortageBearer")) }

        // UC-POS-001: the sessions by bearer.
        fun bearing(value: String) = t.auditor.get(CASH_SESSIONS, "shortageBearer" to value)
        assertEquals(listOf(id), bearing("CASHIER").andExpect(status().isOk).read<List<String>>("$.items[*].id"))
        assertEquals(listOf(second), bearing("COMPANY").andExpect(status().isOk).read<List<String>>("$.items[*].id"))
        bearing("SUPERVISOR").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("shortageBearer"))
    }

    @Test
    fun `TC-POS-007-12 the database keeps a confirmed shortage's bearer`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        c.role("CASH_SHORTAGE_RECEIVABLE", PosDesk.SHORTAGE)
        val review = t.inReview()
        val someone = "'${UUID.randomUUID()}'"

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, sql.joinToString("; "))
            assertTrue(message!!.contains(expect), "'$expect' in $message")
        }

        fun confirmed(
            bearer: String?,
            line2: String,
        ): Array<String> {
            val (entry, sql) = c.forgedCloseEntry(review, "EG", 15_000, line2, shortage = true)
            return sql +
                (
                    "UPDATE cash_session SET status = 'CERRADA', close_entry_id = '$entry', reviewed_by = $someone, reviewed_at = now(), " +
                        "review_reason = 'x', shortage_bearer = ${bearer?.let { "'$it'" } ?: "NULL"}, updated_by = $someone, " +
                        "version = version + 1 WHERE id = '$review'"
                )
        }
        // BR-POS-013: a confirmed shortage has its bearer, and line 2 on that bearer's role.
        refused(*confirmed(null, PosDesk.DIFFERENCE), expect = "cash_session_shortage_bearer_ck")
        refused(*confirmed("CASHIER", PosDesk.DIFFERENCE), expect = "the CASH_SHORTAGE_RECEIVABLE account on line 2")
        refused(*confirmed("COMPANY", PosDesk.SHORTAGE), expect = "the CASH_DIFFERENCE account on line 2")
        c.role("CASH_SHORTAGE_RECEIVABLE", null)
        refused(*confirmed("CASHIER", PosDesk.SHORTAGE), expect = "needs the CASH and CASH_SHORTAGE_RECEIVABLE roles")
        c.role("CASH_SHORTAGE_RECEIVABLE", PosDesk.SHORTAGE)
        // No bearer on a count waiting for review.
        val open = t.opened(t.cashier2)
        t.sold(40_000, by = t.cashier2)
        refused(
            "UPDATE cash_session SET status = 'EN_REVISION', cash_sales = 40000, cash_receipts = 0, card_sales = 0, deposits = 0, " +
                "expected_cash = 40000, counted_cash = 20000, difference = -20000, close_notes = 'x', closed_at = now(), " +
                "closed_by = cashier_id, close_date = opening_date, shortage_bearer = 'COMPANY', version = version + 1 WHERE id = '$open'",
            expect = "cash_session_shortage_bearer_ck",
        )
        // The control: the cashier's confirmation as the application writes it passes; its bearer never changes after.
        assertNull(c.ownerError(*confirmed("CASHIER", PosDesk.SHORTAGE)))
        assertEquals("CASHIER", c.row(review)["shortage_bearer"])
        refused(
            "UPDATE cash_session SET shortage_bearer = 'COMPANY', updated_by = $someone, version = version + 1 WHERE id = '$review'",
            expect = "BR-POS-001",
        )
    }
}
