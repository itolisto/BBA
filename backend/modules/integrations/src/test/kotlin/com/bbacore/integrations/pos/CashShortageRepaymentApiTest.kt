package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_OPERATE
import com.bbacore.integrations.sal.CASH_READ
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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-POS-017..020 (slice 15b stage 5, D5; BR-POS-014): what a cashier owes for the shortages a reviewer put on them, the cashier's
 * repayment into the recorder's own open session, its void and the cashiers' balances. Clock: noon of 2026-11-26 in Guatemala.
 */
class CashShortageRepaymentApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun desk(): PosDesk {
        val c = company()
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        c.role("CASH_SHORTAGE_RECEIVABLE", PosDesk.SHORTAGE)
        return till(c)
    }

    /**
     * A closed session of [by] at [branch] whose shortage of [short] a reviewer ([reviewer]) put on [bearer] (BR-POS-013): one cash
     * sale of 40 000 counted [short] below, above the default limit (Q100.00), so it waits for the review.
     */
    private fun PosDesk.shortage(
        short: Long = 15_000,
        by: TestClient = cashier,
        branch: UUID = c.b1,
        bearer: String = "CASHIER",
        reviewer: TestClient = treasurer,
    ): String {
        val id = opened(by, branch)
        sold(40_000, by, branch)
        close(id, counted = 40_000 - short, notes = "Faltante", by = by).andExpect(status().isOk).also {
            assertEquals("EN_REVISION", it.read("$.status"))
        }
        reviewer
            .post(
                "$CASH_SESSIONS/$id/review",
                """{"decision":"CONFIRM","reason":"Recontado","bearer":"$bearer"}""",
                ifMatch(version(id)) + key(),
            ).andExpect(status().isOk)
        return id
    }

    private fun PosDesk.repay(
        cashier: UUID,
        session: String,
        amount: Long,
        by: TestClient = accountant,
        key: Map<String, String> = key(),
        extra: String = "",
        body: String = """{"cashierId":"$cashier","sessionId":"$session","amount":$amount$extra}""",
    ): ResultActions = by.post(REPAYMENTS, body, key)

    private fun PosDesk.repaid(
        cashier: UUID,
        session: String,
        amount: Long,
        by: TestClient = accountant,
    ): String = repay(cashier, session, amount, by).andExpect(status().isCreated).read("$.id")

    private fun PosDesk.repayment(id: String): Map<String, Any?> =
        accountant.get(REPAYMENTS, "size" to "200").read<List<Map<String, Any?>>>("$.items[?(@.id=='$id')]").single()

    private fun PosDesk.voidRepayment(
        id: String,
        by: TestClient,
        version: Long = (repayment(id)["version"] as Number).toLong(),
        reason: String = "Se registró al cajero equivocado",
    ): ResultActions = by.post("$REPAYMENTS/$id/void", """{"reason":"$reason"}""", ifMatch(version))

    /** What [cashier] owes now, by UC-POS-020 (every row, owing or not). */
    private fun PosDesk.owed(cashier: UUID): Long =
        auditor
            .get(BALANCES, "cashierId" to cashier.toString(), "owing" to "false")
            .andExpect(status().isOk)
            .read<List<Number>>("$.items[*].balance")
            .singleOrNull()
            ?.toLong() ?: 0L

    private fun SalesCompany.repaymentRow(id: String) = query("SELECT * FROM cash_shortage_repayment WHERE id = ?::uuid", id).single()

    private fun SalesCompany.repaymentEntry(id: String) =
        query("SELECT * FROM journal_entry WHERE document_id = ?::uuid AND document_type = 'CASH_SHORTAGE_REPAYMENT'", id).single()

    @Test
    fun `TC-POS-017-01 a repayment posts and is counted in the recorder's session`() {
        val t = desk()
        val c = t.c
        t.shortage()
        val debtor = c.idOf(t.cashier)
        assertEquals(15_000L, t.owed(debtor))
        val session = t.opened(t.accountant, float = 5_000)
        val answer =
            t
                .repay(debtor, session, 6_000, extra = ""","reason":"Primer abono"""")
                .andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        assertTrue(answer.read<String>("$.number").startsWith("RF-2026-"))
        assertEquals("REGISTRADO", answer.read("$.status"))
        assertEquals(debtor.toString(), answer.read("$.cashier.id"))
        assertEquals(session, answer.read("$.session.id"))
        assertEquals("Primer abono", answer.read("$.reason"))
        // BR-POS-014: one entry IN, Dr cash, Cr the cashier's receivable, with the session's branch.
        val entry = c.repaymentEntry(id)
        assertEquals(listOf("IN", "POSTED", "SALES", 6_000L), listOf(entry["type"], entry["status"], entry["origin"], entry["total"]))
        assertEquals(answer.read<String>("$.number"), entry["reference"])
        assertEquals(
            listOf(Triple(Codes.CASH, 6_000L, 0L), Triple(PosDesk.SHORTAGE, 0L, 6_000L)),
            c.entryLines(entry["id"]).map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        assertTrue(c.entryLines(entry["id"]).all { it["branch_id"] == c.b1 })
        // The cashier owes the rest; the recorder's session counts the cash, and a deposit can take it (BR-POS-002).
        assertEquals(9_000L, t.owed(debtor))
        t.session(session).andExpect(status().isOk).also {
            assertEquals(6_000L, it.read<Number>("$.shortageRepayments").toLong())
            assertEquals(11_000L, it.read<Number>("$.expectedCash").toLong())
        }
        t.deposit(session, 6_001, by = t.accountant).expectError(422, "POS_DEPOSIT_ABOVE_EXPECTED")
        t.deposit(session, 6_000, by = t.accountant).andExpect(status().isCreated)
        val event = auditEvents(c.tenant, "cash_shortage_repayment.record").single()
        assertEquals("CRITICAL", event.severity)
        assertTrue(event.after!!.contains("\"owedBefore\": 15000"), event.after)
    }

    @Test
    fun `TC-POS-017-02 not above what the cashier owes`() {
        val t = desk()
        val c = t.c
        val session = t.opened(t.accountant)
        val debtor = c.idOf(t.cashier)
        // Nothing owed: refused, 0 included.
        t
            .repay(debtor, session, 1)
            .expectError(422, "POS_REPAYMENT_ABOVE_OWED")
            .andExpect(jsonPath("$.params.owed").value(0))
            .andExpect(jsonPath("$.params.amount").value(1))
        // A shortage the company bears, or one within the limit, is owed by no one.
        t.shortage(bearer = "COMPANY")
        val small = t.opened(t.cashier2)
        t.sold(10_000, t.cashier2)
        t.close(small, counted = 9_000, notes = "Faltante pequeño", by = t.cashier2).andExpect(status().isOk)
        t.repay(debtor, session, 1).expectError(422, "POS_REPAYMENT_ABOVE_OWED")
        t.repay(c.idOf(t.cashier2), session, 1).expectError(422, "POS_REPAYMENT_ABOVE_OWED")
        // One cent above what is owed.
        t.shortage(short = 12_000, branch = c.b2)
        t
            .repay(debtor, session, 12_001)
            .expectError(422, "POS_REPAYMENT_ABOVE_OWED")
            .andExpect(jsonPath("$.params.owed").value(12_000))
        t.repaid(debtor, session, 12_000)
        assertEquals(0L, t.owed(debtor))
        // The refusals took no number.
        assertEquals(1L, c.counter("RF", 2026))
    }

    @Test
    fun `TC-POS-017-03 the recorder is a second person with cash read`() {
        val t = desk()
        val c = t.c
        // The accountant bears a shortage of their own and cannot repay it into their own session.
        t.shortage(by = t.accountant)
        val accountant = c.idOf(t.accountant)
        val session = t.opened(t.accountant, branch = c.b2)
        t
            .repay(accountant, session, 1_000)
            .expectError(422, "POS_REPAYMENT_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("DEBTOR"))
        // cash.operate without cash.read: 403; cash.read without cash.operate: 403 at the endpoint.
        val cashierSession = t.opened(t.cashier2)
        t
            .repay(accountant, cashierSession, 1_000, by = t.cashier2)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(CASH_READ))
        t.repay(accountant, cashierSession, 1_000, by = t.auditor).expectError(403, "AUTH_FORBIDDEN")
        // The treasurer, a second person, records it.
        val treasurerSession = t.opened(t.treasurer)
        t.repaid(accountant, treasurerSession, 1_000, by = t.treasurer)
    }

    @Test
    fun `TC-POS-017-04 the recorder's own open session`() {
        val t = desk()
        val c = t.c
        t.shortage()
        val debtor = c.idOf(t.cashier)
        // Another person's open session.
        val other = t.opened(t.cashier2)
        t
            .repay(debtor, other, 1_000)
            .expectError(409, "POS_SESSION_REQUIRED")
            .andExpect(jsonPath("$.params.branch").exists())
        // One's own closed session.
        val closed = t.opened(t.accountant)
        t.close(closed, counted = 0, by = t.accountant).andExpect(status().isOk)
        t.repay(debtor, closed, 1_000).expectError(409, "POS_SESSION_REQUIRED")
        // One's own session in review.
        val review = t.opened(t.accountant)
        t.sold(30_000, t.accountant)
        t.close(review, counted = 10_000, notes = "Faltante", by = t.accountant).andExpect(status().isOk)
        t.repay(debtor, review, 1_000).expectError(409, "POS_SESSION_REQUIRED")
        // Unknown references and a bad body: field errors, all at once.
        t
            .repay(UUID.randomUUID(), UUID.randomUUID().toString(), 1_000)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("cashierId" to "REFERENCE_NOT_FOUND"), it.fieldErrors()) }
        val open = t.opened(t.accountant, branch = c.b2)
        t
            .repay(debtor, UUID.randomUUID().toString(), 1_000)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("sessionId" to "REFERENCE_NOT_FOUND"), it.fieldErrors()) }
        t
            .repay(debtor, open, 0, body = """{"cashierId":"x","amount":0,"reason":"${"r".repeat(501)}","other":1}""")
            .expectError(400, "VALIDATION_FAILED")
            .also {
                assertEquals(
                    setOf(
                        "cashierId" to "INVALID_FORMAT",
                        "sessionId" to "REQUIRED",
                        "amount" to "OUT_OF_RANGE",
                        "reason" to "TOO_LONG",
                        "other" to "UNKNOWN_FIELD",
                    ),
                    it.fieldErrors(),
                )
            }
        // The control: the recorder's own open session at the other branch takes it.
        t.repaid(debtor, open, 1_000)
    }

    @Test
    fun `TC-POS-017-05 the receivable's role is named`() {
        val t = desk()
        val c = t.c
        t.shortage()
        val session = t.opened(t.accountant)
        c.role("CASH_SHORTAGE_RECEIVABLE", null)
        t
            .repay(c.idOf(t.cashier), session, 1_000)
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CASH_SHORTAGE_RECEIVABLE"))
        assertNull(c.counter("RF", 2026))
    }

    @Test
    fun `TC-POS-017-06 two repayments at once do not pass the debt`() {
        val t = desk()
        val c = t.c
        t.shortage()
        val debtor = c.idOf(t.cashier)
        val first = t.opened(t.accountant)
        val second = t.opened(t.treasurer)
        val answers =
            t.concurrently(
                { t.repay(debtor, first, 10_000) },
                { t.repay(debtor, second, 10_000, by = t.treasurer) },
            )
        assertEquals(listOf(201, 422), answers.map { it.httpStatus() }.sorted())
        assertEquals(5_000L, t.owed(debtor))
    }

    @Test
    fun `TC-POS-017-07 a replayed key answers the same repayment`() {
        val t = desk()
        val c = t.c
        t.shortage()
        val debtor = c.idOf(t.cashier)
        val session = t.opened(t.accountant)
        val sameKey = key()
        val first = t.repay(debtor, session, 2_000, key = sameKey).andExpect(status().isCreated).read<String>("$.id")
        val again = t.repay(debtor, session, 2_000, key = sameKey).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, again)
        assertEquals(1L, c.counter("RF", 2026))
        assertEquals(13_000L, t.owed(debtor))
        t.repay(debtor, session, 3_000, key = sameKey).expectError(422, "IDEMPOTENCY_KEY_REUSED")
    }

    @Test
    fun `TC-POS-017-08 the database keeps a repayment's rules`() {
        val t = desk()
        val c = t.c
        t.shortage()
        val debtor = c.idOf(t.cashier)
        val recorder = c.idOf(t.accountant)
        val session = t.opened(t.accountant)
        val id = t.repaid(debtor, session, 4_000)
        val row = c.repaymentRow(id)
        val cash = c.account(Codes.CASH)
        val receivable = c.account(PosDesk.SHORTAGE)

        fun refused(
            sql: String,
            expect: String,
        ) {
            val message = c.ownerError(sql)
            assertNotNull(message, sql)
            assertTrue(message!!.contains(expect), "'$expect' in $message")
        }

        fun insert(
            amount: Long = 1_000,
            author: UUID = recorder,
            debtorId: UUID = debtor,
            sessionId: String = session,
            debit: UUID = cash,
            entry: Any? = row["entry_id"],
        ) = "INSERT INTO cash_shortage_repayment (id, tenant_id, number, debtor_id, cash_session_id, repayment_date, amount, " +
            "debit_account_id, credit_account_id, entry_id, created_by, updated_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', " +
            "'RF-2026-999999', '$debtorId', '$sessionId', '${c.today()}', $amount, '$debit', '$receivable', '$entry', '$author', '$author')"
        // Above what the cashier owes (11 000 left).
        refused(insert(amount = 11_001), "above what the cashier owes")
        // The debtor as its author; a session that is not the author's; the wrong accounts.
        refused(insert(author = debtor), "recorder's open session")
        val other = t.opened(t.cashier2)
        refused(insert(sessionId = other), "recorder's open session")
        refused(insert(debit = c.account(PosDesk.DIFFERENCE)), "CASH_SHORTAGE_RECEIVABLE role's")
        // The debtor into their own open session (db-reviewer W2: past the session's clause, the debtor's own).
        val debtorSession = t.opened(t.cashier)
        refused(insert(author = debtor, sessionId = debtorSession), "the debtor does not record their own repayment")
        // The recorder's own session, closed.
        val closed = t.opened(t.accountant, branch = c.b2)
        t.close(closed, counted = 0, by = t.accountant).andExpect(status().isOk)
        refused(insert(sessionId = closed), "recorder's open session")
        // An entry that is another document's.
        val sale = t.sold(1_000, t.accountant)
        val saleEntry =
            c
                .query(
                    "SELECT id FROM journal_entry WHERE document_id = ?::uuid AND document_purpose = 'MAIN'",
                    sale,
                ).single()["id"]
        refused(insert(entry = saleEntry), "its entry must be its own")
        // A registered repayment changes only by its void, its own columns only, never by its author or its debtor.
        refused("UPDATE cash_shortage_repayment SET amount = 3000, version = version + 1 WHERE id = '$id'", "not a change of BR-POS-014")
        refused(
            "UPDATE cash_shortage_repayment SET status = 'ANULADO', amount = 3000, void_reason = 'x', voided_at = now(), " +
                "updated_at = now(), voided_by = '${UUID.randomUUID()}', updated_by = voided_by, version = version + 1 WHERE id = '$id'",
            "its own columns",
        )

        fun voidAs(who: UUID) =
            "UPDATE cash_shortage_repayment SET status = 'ANULADO', void_reason = 'x', voided_at = '$AT', updated_at = '$AT', " +
                "voided_by = '$who', updated_by = '$who', version = version + 1 WHERE id = '$id'"
        refused(voidAs(debtor), "its author or its debtor")
        refused(voidAs(recorder), "its author or its debtor")
        // A void of the row alone leaves its entry posted: refused at commit.
        refused(voidAs(UUID.randomUUID()), "its entry must be its own")
        // Its entry voided alone, with a well-formed reversal, the repayment still registered: refused at commit by the agreement
        // (`journal_entry_cash_shortage_repayment_tg`; advisor at 15b's merge, db-reviewer W2).
        val entry = row["entry_id"]
        val year = c.today().year
        val rv = (c.counter("RV", year) ?: 0) + 1
        val reversal = UUID.randomUUID()
        val alone =
            c.ownerError(
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', 'RV', $year, $rv) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                    "'RV-$year-${"%06d".format(
                        rv,
                    )}', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, " +
                    "id, now(), '$recorder', now(), '$recorder' FROM journal_entry WHERE id = '$entry'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) SELECT tenant_id, " +
                    "'$reversal', line_no, account_id, credit, debit, branch_id FROM journal_entry_line WHERE entry_id = '$entry'",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1 " +
                    "WHERE id = '$entry'",
            )
        assertNotNull(alone)
        assertTrue(alone!!.contains("its entry must be its own"), "the agreement in $alone")
        refused("DELETE FROM cash_shortage_repayment WHERE id = '$id'", "")
        refused("TRUNCATE cash_shortage_repayment", "")
        // The session's frozen figures: open, it holds no repayment of its own; the close freezes the live sum (TC-POS-005).
        refused("UPDATE cash_session SET shortage_repayments = 1 WHERE id = '$session'", "")
    }

    @Test
    fun `TC-POS-017-10 a session holding a repayment through review, rejection and a second close`() {
        val t = desk()
        val c = t.c
        t.shortage()
        val debtor = c.idOf(t.cashier)
        // The treasurer's session takes the whole repayment, then closes 11 000 short: above the limit, it waits for review.
        val session = t.opened(t.treasurer)
        t.repaid(debtor, session, 15_000, by = t.treasurer)

        fun review(decision: String) =
            t.accountant.post(
                "$CASH_SESSIONS/$session/review",
                if (decision == "REJECT") {
                    """{"decision":"REJECT","reason":"Contar de nuevo"}"""
                } else {
                    """{"decision":"CONFIRM","reason":"Recontado","bearer":"COMPANY"}"""
                },
                ifMatch(t.version(session)) + key(),
            )

        fun column() = c.query("SELECT shortage_repayments FROM cash_session WHERE id = ?::uuid", session).single()["shortage_repayments"]
        t.close(session, counted = 4_000, notes = "Faltante", by = t.treasurer).andExpect(status().isOk).also {
            assertEquals("EN_REVISION", it.read("$.status"))
            assertEquals(15_000L, it.read<Number>("$.shortageRepayments").toLong())
        }
        assertEquals(15_000L, column())
        // Rejected: open again, the column back to 0 (an open session stores none), the live figure read again.
        review("REJECT").andExpect(status().isOk).also { assertEquals("ABIERTA", it.read("$.status")) }
        assertEquals(0L, column())
        t.session(session).andExpect(status().isOk).also {
            assertEquals(15_000L, it.read<Number>("$.shortageRepayments").toLong())
            assertEquals(15_000L, it.read<Number>("$.expectedCash").toLong())
        }
        // The database: a close that freezes another figure than the live repayments is refused (BR-POS-014).
        val message =
            c.ownerError(
                "UPDATE cash_session SET status = 'CERRADA', cash_sales = 0, cash_receipts = 0, card_sales = 0, deposits = 0, " +
                    "shortage_repayments = 0, expected_cash = 0, counted_cash = 0, difference = 0, close_notes = NULL, " +
                    "closed_at = now(), closed_by = cashier_id, updated_by = cashier_id, close_date = opening_date, " +
                    "version = version + 1 WHERE id = '$session'",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("freezes the totals") && message.contains("BR-POS-014"), message)
        // Closed short again and confirmed on the company: closed with the repayment frozen.
        t.close(session, counted = 4_000, notes = "Faltante otra vez", by = t.treasurer).andExpect(status().isOk)
        review("CONFIRM").andExpect(status().isOk).also {
            assertEquals("CERRADA", it.read("$.status"))
            assertEquals(15_000L, it.read<Number>("$.shortageRepayments").toLong())
            assertEquals(-11_000L, it.read<Number>("$.difference").toLong())
        }
        assertEquals(15_000L, column())
        assertEquals(0L, t.owed(debtor))
    }

    @Test
    fun `TC-POS-018-01 the list, its order and who sees it`() {
        val t = desk()
        val c = t.c
        t.shortage()
        t.shortage(by = t.cashier2, branch = c.b2)
        val one = c.idOf(t.cashier)
        val two = c.idOf(t.cashier2)
        val session = t.opened(t.accountant)
        val a = t.repaid(one, session, 1_000)
        val b = t.repaid(two, session, 3_000)
        val d = t.repaid(one, session, 2_000)
        // Default: date descending, then number descending (all of one date: a tie on the date).
        assertEquals(
            listOf(d, b, a),
            t.auditor
                .get(REPAYMENTS)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(listOf(a, d, b), t.auditor.get(REPAYMENTS, "sort" to "amount").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(d, a), t.auditor.get(REPAYMENTS, "cashierId" to one.toString()).read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(d, b, a),
            t.auditor.get(REPAYMENTS, "sessionId" to session, "status" to "REGISTRADO").read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            emptyList<String>(),
            t.auditor.get(REPAYMENTS, "from" to c.today().plusDays(1).toString()).read<List<String>>("$.items[*].id"),
        )
        t.auditor.get(REPAYMENTS, "sort" to "cashier").expectError(400, "SORT_FIELD_INVALID")
        t.auditor.get(REPAYMENTS, "status" to "PAGADO").expectError(400, "QUERY_PARAM_INVALID")
        t
            .auditor
            .get(REPAYMENTS, "from" to "2026-11-27", "to" to "2026-11-26")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("from"))
        // cash.operate alone: the repayments the caller owes (or recorded).
        assertEquals(
            listOf(d, a),
            t.cashier
                .get(REPAYMENTS)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(listOf(b), t.cashier2.get(REPAYMENTS).read<List<String>>("$.items[*].id"))
        t.commercial.get(REPAYMENTS).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-POS-019-01 the void reverses the entry and the cashier owes it again`() {
        val t = desk()
        val c = t.c
        t.shortage()
        val debtor = c.idOf(t.cashier)
        val session = t.opened(t.accountant)
        val id = t.repaid(debtor, session, 5_000)
        assertEquals(5_000L, t.expected(session))
        // Its author and its debtor do not void it.
        t
            .voidRepayment(id, by = t.accountant)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("CASH_SHORTAGE_REPAYMENT"))
        t.voidRepayment(id, by = t.cashier).expectError(403, "AUTH_FORBIDDEN")
        // A stale version, a missing reason.
        t.voidRepayment(id, by = t.treasurer, version = 7).expectError(412, "VERSION_CONFLICT")
        t
            .voidRepayment(id, by = t.treasurer, reason = "")
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("reason" to "REQUIRED"), it.fieldErrors()) }
        val answer = t.voidRepayment(id, by = t.treasurer).andExpect(status().isOk)
        assertEquals("ANULADO", answer.read("$.status"))
        assertEquals(2, answer.read<Number>("$.version").toInt())
        assertEquals(c.idOf(t.treasurer).toString(), answer.read("$.voidedBy.id"))
        val entry = c.repaymentEntry(id)
        assertEquals("VOIDED", entry["status"])
        val reversal = c.query("SELECT number, entry_date FROM journal_entry WHERE reversal_of = ?::uuid", entry["id"].toString()).single()
        assertEquals(reversal["number"], answer.read("$.reversal.number"))
        assertEquals(entry["entry_date"], reversal["entry_date"])
        // Owed again; out of the open session's expected cash.
        assertEquals(15_000L, t.owed(debtor))
        assertEquals(0L, t.expected(session))
        // Already voided.
        t
            .voidRepayment(id, by = t.treasurer)
            .expectError(409, "POS_REPAYMENT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("ANULADO"))
        assertEquals("CRITICAL", auditEvents(c.tenant, "cash_shortage_repayment.void").single().severity)
    }

    @Test
    fun `TC-POS-019-02 the debtor does not void it, and a closed session keeps its figures`() {
        val t = desk()
        val c = t.c
        // The accountant owes; the treasurer records into their session; the debtor cannot void it.
        t.shortage(by = t.accountant)
        val accountant = c.idOf(t.accountant)
        val session = t.opened(t.treasurer)
        val id = t.repaid(accountant, session, 4_000, by = t.treasurer)
        t
            .voidRepayment(id, by = t.accountant)
            .expectError(422, "POS_REPAYMENT_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("DEBTOR"))
        // The treasurer's session closes with the repayment frozen in it (TC-POS-005: the close freezes shortage_repayments).
        t.close(session, counted = 4_000, by = t.treasurer).andExpect(status().isOk).also {
            assertEquals("CERRADA", it.read("$.status"))
            assertEquals(4_000L, it.read<Number>("$.shortageRepayments").toLong())
            assertEquals(4_000L, it.read<Number>("$.expectedCash").toLong())
        }
        assertEquals(
            4_000L,
            c.query("SELECT shortage_repayments FROM cash_session WHERE id = ?::uuid", session).single()["shortage_repayments"],
        )
        // Voided after the close by a third person: the cashier owes it again, the closed session's figures stay.
        val third = signedIn(c.tenant, CASH_READ, CASH_OPERATE)
        t.voidRepayment(id, by = third).andExpect(status().isOk)
        assertEquals(15_000L, t.owed(accountant))
        t.session(session).andExpect(status().isOk).also {
            assertEquals(4_000L, it.read<Number>("$.shortageRepayments").toLong())
            assertEquals(4_000L, it.read<Number>("$.expectedCash").toLong())
        }
    }

    @Test
    fun `TC-POS-019-03 a void across a closed month is dated today`() {
        val t = desk()
        val c = t.c
        t.shortage()
        val debtor = c.idOf(t.cashier)
        val session = t.opened(t.accountant)
        val id = t.repaid(debtor, session, 5_000)
        val recorded = c.today()
        clock.advance(Duration.ofDays(10))
        c.closePeriod(recorded.year, recorded.monthValue)
        val voider = signedIn(c.tenant, CASH_READ, CASH_OPERATE)
        t.voidRepayment(id, by = voider, version = 1).andExpect(status().isOk)
        val entry = c.repaymentEntry(id)
        val reversal = c.query("SELECT entry_date FROM journal_entry WHERE reversal_of = ?::uuid", entry["id"].toString()).single()
        assertEquals(LocalDate.of(2026, 12, 6), (reversal["entry_date"] as java.sql.Date).toLocalDate())
        assertEquals(recorded, (entry["entry_date"] as java.sql.Date).toLocalDate())
    }

    @Test
    fun `TC-POS-020-01 what each cashier owes`() {
        val t = desk()
        val c = t.c
        t.shortage()
        t.shortage(short = 20_000, by = t.cashier2, branch = c.b2)
        t.shortage(short = 11_000, by = t.cashier, branch = c.b2, bearer = "COMPANY")
        val one = c.idOf(t.cashier)
        val two = c.idOf(t.cashier2)
        val session = t.opened(t.accountant)
        val partial = t.repaid(one, session, 5_000)

        fun rows(
            by: TestClient = t.auditor,
            vararg query: Pair<String, String>,
        ) = by.get(BALANCES, *query).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.items")
        // Default: those who owe, by balance descending. A shortage the company bears is not the cashier's.
        assertEquals(
            listOf(listOf(two.toString(), 1, 20_000, 0, 20_000), listOf(one.toString(), 1, 15_000, 5_000, 10_000)),
            rows().map {
                listOf(
                    (it["cashier"] as Map<*, *>)["id"],
                    it["shortageCount"],
                    it["shortages"],
                    it["repayments"],
                    it["balance"],
                )
            },
        )
        // Repaid in full, the cashier leaves the default list and stays with owing=false.
        t.repaid(one, session, 10_000)
        assertEquals(listOf(two.toString()), rows().map { (it["cashier"] as Map<*, *>)["id"] })
        assertEquals(2, rows(t.auditor, "owing" to "false").size)
        // The void of a repayment raises the balance again.
        t.voidRepayment(partial, by = t.treasurer).andExpect(status().isOk)
        assertEquals(5_000L, t.owed(one))
        // Sorted by name; an invalid sort and an invalid flag.
        assertEquals(2, rows(t.auditor, "sort" to "cashierName").size)
        t.auditor.get(BALANCES, "sort" to "shortages").expectError(400, "SORT_FIELD_INVALID")
        t.auditor.get(BALANCES, "owing" to "yes").expectError(400, "QUERY_PARAM_INVALID")
        // cash.operate alone: one's own row only; another's asked for answers nothing; another tenant's cashier nothing.
        assertEquals(listOf(two.toString()), rows(t.cashier2).map { (it["cashier"] as Map<*, *>)["id"] })
        assertEquals(emptyList<Any>(), rows(t.cashier2, "cashierId" to one.toString()))
        val stranger = company()
        val outsider = signedIn(stranger.tenant, CASH_READ, CASH_OPERATE)
        assertEquals(emptyList<Any>(), rows(t.auditor, "cashierId" to stranger.idOf(outsider).toString()))
        t.commercial.get(BALANCES).expectError(403, "AUTH_FORBIDDEN")
    }

    private companion object {
        const val REPAYMENTS = "/api/v1/cash-shortage-repayments"
        const val BALANCES = "/api/v1/cash-shortages"
        const val AT = "2026-11-26T18:00:00Z"
    }
}
