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
import java.util.UUID

/**
 * UC-POS-010 (increment 10a-2, BR-POS-009): a correction of a closed session's deposit. The clock is noon of 2026-11-26 in Guatemala
 * unless a test moves it; the deposits are of 100 000 cents into the company's BI account unless stated.
 */
class CashCorrectionApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun corrections(difference: Boolean = true): Corrections {
        val c = company()
        return Corrections(till(c), { permissions -> signedIn(c.tenant, *permissions) }, difference)
    }

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    @Test
    fun `TC-POS-010-02 a shortage posts and freezes nothing`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val before = k.till.session(session).andExpect(status().isOk)
        clock.setTo(Instant.parse("2026-11-27T18:00:00Z"))
        val later = Corrections(till(k.c), { permissions -> signedIn(k.c.tenant, *permissions) }, difference = false)
        val answer =
            later
                .correct(session, deposit, k.body("FALTANTE", amount = 10_000))
                .andExpect(status().isCreated)
                .andExpect(header().string("Location", "/api/v1/cash-sessions/$session"))
                .andExpect(header().string("ETag", "\"${before.read<Number>("$.version")}\""))
        val id = answer.read<List<String>>(k.depositPath(deposit) + ".corrections[0].id").single()
        val entry = k.entryOf("CASH_DEPOSIT_CORRECTION", id)
        assertTrue((entry["number"] as String).startsWith("EG-2026-"))
        assertEquals(
            listOf(
                "EG",
                "SALES",
                LocalDate.of(2026, 11, 27),
                "POSTED",
                "MAIN",
            ),
            listOf(
                entry["type"],
                entry["origin"],
                entry["entry_date"].let {
                    (it as java.sql.Date).toLocalDate()
                },
                entry["status"],
                entry["document_purpose"],
            ),
        )
        val slip = later.deposit(session, deposit)["slipReference"]
        assertEquals(slip, entry["reference"])
        assertEquals(
            listOf(listOf(Codes.BANK, 0L, 10_000L, k.c.b1, null), listOf(PosDesk.DIFFERENCE, 10_000L, 0L, k.c.b1, null)),
            k.linesOf(entry["id"]!!),
        )
        val shown = later.deposit(session, deposit)
        assertEquals(90_000L, (shown["credited"] as Number).toLong())
        assertEquals("PENDIENTE_CONCILIACION", shown["status"])
        assertEquals(1, (shown["version"] as Number).toInt())
        val after = later.till.session(session)
        for (figure in listOf("$.cashSales", "$.deposits", "$.expectedCash", "$.countedCash", "$.toDeposit", "$.version")) {
            assertEquals(before.read<Any?>(figure), after.read<Any?>(figure), figure)
        }
        val event = auditEvents(k.c.tenant, "cash_deposit_correction.record").single()
        assertEquals("CRITICAL", event.severity)
        for (field in listOf(
            "\"kind\": \"FALTANTE\"",
            "\"amount\": 10000",
            "\"slipReference\": \"$slip\"",
            "\"entry\": \"${entry["number"]}\"",
        )) {
            assertTrue(event.after!!.contains(field), "$field in ${event.after}")
        }
        assertTrue(auditEvents(k.c.tenant, "journal_entry.post").any { it.entityId == entry["id"] })
    }

    @Test
    fun `TC-POS-010-03 another bank account`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val inactive = k.c.closedBank
        k.correct(session, deposit, k.body("OTRA_CUENTA", 100_000, target = k.c.bank)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("targetBankAccountId" to "REFERENCE_NOT_ALLOWED"), it.fieldErrors())
        }
        k.correct(session, deposit, k.body("OTRA_CUENTA", 100_000, target = inactive)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("targetBankAccountId" to "REFERENCE_INACTIVE"), it.fieldErrors())
        }
        k.correct(session, deposit, k.body("OTRA_CUENTA", 100_000, target = UUID.randomUUID())).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("targetBankAccountId" to "REFERENCE_NOT_FOUND"), it.fieldErrors())
        }
        k.correct(session, deposit, k.body("OTRA_CUENTA", 100_000)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("targetBankAccountId" to "REQUIRED"), it.fieldErrors())
        }
        k
            .correct(session, deposit, k.body("OTRA_CUENTA", 100_000, target = k.other), by = k.till.accountant)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
        val id = k.corrected(session, deposit, k.body("OTRA_CUENTA", 100_000, target = k.other))
        val entry = k.entryOf("CASH_DEPOSIT_CORRECTION", id)
        assertEquals("TB", entry["type"])
        assertEquals(
            listOf(listOf(Codes.OTHER_BANK, 100_000L, 0L, k.c.b1, null), listOf(Codes.BANK, 0L, 100_000L, k.c.b1, null)),
            k.linesOf(entry["id"]!!),
        )
        assertEquals(true, k.c.query("SELECT has_movements FROM bank_account WHERE id = ?", k.other).single()["has_movements"])
        assertEquals(0L, k.credited(session, deposit))
        assertEquals("INFO", auditEvents(k.c.tenant, "cash_deposit_correction.record").single().severity)
        // The accountant (no bank.read) sees the correction without the other bank account.
        val seen = k.corrections(session, deposit, by = k.till.accountant).single()
        assertFalse(seen.containsKey("targetBankAccount"))
        assertEquals(
            k.other.toString(),
            (k.corrections(session, deposit, by = k.till.treasurer).single()["targetBankAccount"] as Map<*, *>)["id"],
        )
        // UC-TRE-004: the other account now keeps its ledger account (has_movements).
        val changed =
            signedIn(k.c.tenant, "bank.read", "bank_account.update", "account.read").patch(
                "/api/v1/bank-accounts/${k.other}",
                """{"ledgerAccountId":"${k.c.account("111020104")}"}""",
                "\"${k.c.query("SELECT version FROM bank_account WHERE id = ?", k.other).single()["version"]}\"",
            )
        assertEquals(409, changed.andReturn().response.status, changed.andReturn().response.contentAsString)
    }

    @Test
    fun `TC-POS-010-04 an overage and its bound`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit(50_000)
        val first = k.corrected(session, deposit, k.body("SOBRANTE", 30_000))
        val entry = k.entryOf("CASH_DEPOSIT_CORRECTION", first)
        assertEquals("IN", entry["type"])
        assertEquals(
            listOf(listOf(Codes.BANK, 30_000L, 0L, k.c.b1, null), listOf(PosDesk.DIFFERENCE, 0L, 30_000L, k.c.b1, null)),
            k.linesOf(entry["id"]!!),
        )
        assertEquals(80_000L, k.credited(session, deposit))
        k
            .correct(session, deposit, k.body("SOBRANTE", 20_001))
            .expectError(422, "POS_CORRECTION_ABOVE_DEPOSIT")
            .andExpect(jsonPath("$.params.available").value(20_000))
            .andExpect(jsonPath("$.params.amount").value(20_001))
            .andExpect(jsonPath("$.params.kind").value("SOBRANTE"))
        k.correct(session, deposit, k.body("SOBRANTE", 20_000)).andExpect(status().isCreated)
        assertEquals(100_000L, k.credited(session, deposit))
    }

    @Test
    fun `TC-POS-010-05 credited never below zero`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        k.correct(session, deposit, k.body("OTRA_CUENTA", 90_000, target = k.other)).andExpect(status().isCreated)
        val numbers = k.c.counter("EG")
        k
            .correct(session, deposit, k.body("FALTANTE", 10_001))
            .expectError(422, "POS_CORRECTION_ABOVE_DEPOSIT")
            .andExpect(jsonPath("$.params.available").value(10_000))
        assertEquals(numbers, k.c.counter("EG"), "the refusal took no number")
        k.correct(session, deposit, k.body("FALTANTE", 10_000)).andExpect(status().isCreated)
        assertEquals(0L, k.credited(session, deposit))
        k
            .correct(session, deposit, k.body("OTRA_CUENTA", 1, target = k.other))
            .expectError(422, "POS_CORRECTION_ABOVE_DEPOSIT")
            .andExpect(jsonPath("$.params.available").value(0))
    }

    @Test
    fun `TC-POS-010-06 who may correct`() {
        val k = corrections()
        val c = k.c
        val (session, deposit) = k.closedWithDeposit()
        val body = k.body("FALTANTE", 1_000)
        k
            .correct(
                session,
                deposit,
                body,
                by = k.till.cashier,
            ).expectError(422, "POS_CORRECTION_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("CASHIER"))
        k.correct(session, deposit, body, by = k.till.cashier2).expectError(404, "RESOURCE_NOT_FOUND")
        k
            .correct(
                session,
                deposit,
                body,
                by = signedIn(c.tenant, CASH_READ),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(CASH_OPERATE))
        // An administrator who opened and closed their own session: refused; another administrator corrects it.
        val admin = signedIn(c.tenant, *ADMIN)
        val admin2 = signedIn(c.tenant, *ADMIN)
        val (own, ownDeposit) = k.closedWithDeposit(by = admin)
        k.correct(own, ownDeposit, body, by = admin).expectError(422, "POS_CORRECTION_SAME_PERSON")
        k.correct(own, ownDeposit, body, by = admin2).andExpect(status().isCreated)
        // An orphaned cashier's session closed by a supervisor: the cashier is still the cashier once given cash.read again.
        val d = signedIn(c.tenant, *CAJERO)
        val orphan = k.till.opened(d)
        k.till.sold(60_000, by = d)
        val orphanDeposit = k.till.depositedLegacy(orphan, 60_000, by = d)
        val plain = signedIn(c.tenant, "sale.read")
        c.owner(
            "UPDATE app_user SET profile_id = (SELECT profile_id FROM app_user WHERE id = '${c.idOf(
                plain,
            )}'), version = version + 1 WHERE id = '${c.idOf(d)}'",
        )
        k.till.close(orphan, counted = 0, by = k.till.treasurer).andExpect(status().isOk)
        c.owner(
            "UPDATE app_user SET profile_id = (SELECT profile_id FROM app_user WHERE id = '${c.idOf(
                admin,
            )}'), version = version + 1 WHERE id = '${c.idOf(d)}'",
        )
        k
            .correct(
                orphan,
                orphanDeposit,
                body,
                by = d,
            ).expectError(422, "POS_CORRECTION_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("CASHIER"))
        k.correct(orphan, orphanDeposit, body, by = k.till.treasurer).andExpect(status().isCreated)
        assertEquals(2, c.query("SELECT 1 FROM cash_deposit_correction").size, "nothing saved by the refusals")
        // The database refuses a correction whose author is the session's cashier.
        val message = c.ownerError(*forgedCorrection(k, session, deposit, author = c.idOf(k.till.cashier)))
        assertTrue(message.orEmpty().contains("cashier does not correct"), message)
    }

    @Test
    fun `TC-POS-001-09 a deposit correction's session`() {
        // The journal entry of a CASH_DEPOSIT_CORRECTION links to its session through this filter, as a deposit's does (P14).
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val correction = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
        val other = corrections()
        val (otherSession, otherDeposit) = other.closedWithDeposit()
        val otherCorrection = other.corrected(otherSession, otherDeposit, other.body("FALTANTE", 1_000))

        fun ids(
            by: com.bbacore.testsupport.TestClient,
            value: String,
        ) = by
            .get(com.bbacore.integrations.sal.CASH_SESSIONS, "correctionId" to value)
            .andExpect(status().isOk)
            .read<List<String>>("$.items[*].id")
        assertEquals(listOf(session), ids(k.till.accountant, correction))
        assertEquals(emptyList<String>(), ids(k.till.accountant, UUID.randomUUID().toString()))
        assertEquals(emptyList<String>(), ids(k.till.accountant, otherCorrection), "another tenant's")
        k.till.accountant
            .get(com.bbacore.integrations.sal.CASH_SESSIONS, "correctionId" to "abc")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("correctionId"))
        // A user with cash.operate and without cash.read: only their own sessions, so not the cashier's.
        assertEquals(emptyList<String>(), ids(k.till.cashier2, correction))
    }

    @Test
    fun `TC-POS-010-23 the deposit's author does not correct it`() {
        // The security review's H1, the user's decision of 2026-11-27: one person (a TESORERIA-like supervisor, not the session's
        // cashier) records an after-close deposit of the safe's remainder, then a shortage of all of it: refused.
        val k = corrections()
        val c = k.c
        val (session, _) = k.closedWithDeposit(sold = 150_000)
        val treasurer = k.till.treasurer
        val after = k.till.depositedLegacy(session, 50_000, by = treasurer)
        val before = c.query("SELECT 1 FROM journal_entry WHERE document_type = 'CASH_DEPOSIT_CORRECTION'").size
        k
            .correct(session, after, k.body("FALTANTE", 50_000), by = treasurer)
            .expectError(422, "POS_CORRECTION_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("DEPOSIT_AUTHOR"))
        // From a statement line too (UC-POS-010 A1), with bank.reconcile: still the deposit's author.
        val author =
            signedIn(c.tenant, CASH_READ, CASH_OPERATE, "bank.read", "bank.reconcile", "bank_movement.create", "journal.read")
        val (second, _) = k.closedWithDeposit(sold = 150_000)
        val own = k.till.depositedLegacy(second, 50_000, by = author)
        val line = k.lineId(k.statement(listOf(day(26) to 40_000L)), 40_000)
        k
            .correct(second, own, k.body("FALTANTE", line = line), by = author)
            .expectError(422, "POS_CORRECTION_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("DEPOSIT_AUTHOR"))
        assertEquals(before, c.query("SELECT 1 FROM journal_entry WHERE document_type = 'CASH_DEPOSIT_CORRECTION'").size)
        assertEquals(0, c.query("SELECT 1 FROM cash_deposit_correction").size, "nothing saved by the refusals")
        assertEquals("PENDIENTE", c.query("SELECT status FROM bank_statement_line WHERE id = ?", line).single()["status"])
        // Another person corrects it.
        k.correct(session, after, k.body("FALTANTE", 50_000), by = k.till.accountant).andExpect(status().isCreated)
        // The database refuses it too: a correction whose created_by recorded the deposit, and one dated before its deposit.
        val forged = c.ownerError(*forgedCorrection(k, second, own, author = c.idOf(author)))
        assertTrue(forged.orEmpty().contains("whoever recorded a deposit does not correct it"), forged)
        val early = c.ownerError(*forgedCorrection(k, second, own, date = "2026-11-25"))
        assertTrue(early.orEmpty().contains("never dated before its deposit"), early)
        // The same forge by another person on the deposit's day passes (as the application writes it).
        assertNull(c.ownerError(*forgedCorrection(k, second, own)))
    }

    @Test
    fun `TC-POS-010-07 states of the session and the deposit`() {
        val k = corrections()
        val body = k.body("FALTANTE", 1_000)
        val open = k.till.opened()
        k.till.sold(10_000)
        val openDeposit = k.till.depositedLegacy(open, 5_000)
        k
            .correct(
                open,
                openDeposit,
                body,
            ).expectError(409, "POS_SESSION_NOT_CLOSED")
            .andExpect(jsonPath("$.params.status").value("ABIERTA"))
        // A session in review.
        val review = k.till.opened(k.till.cashier2)
        k.till.sold(500_000, by = k.till.cashier2)
        val reviewDeposit = k.till.depositedLegacy(review, 100_000, by = k.till.cashier2)
        k.till.close(review, counted = 0, notes = "Faltante grande", by = k.till.cashier2).andExpect(status().isOk)
        k
            .correct(
                review,
                reviewDeposit,
                body,
            ).expectError(409, "POS_SESSION_NOT_CLOSED")
            .andExpect(jsonPath("$.params.status").value("EN_REVISION"))
        // A closed session: a voided after-close deposit and a live one.
        val closed = k.till.opened(k.till.accountant)
        k.till.sold(200_000, by = k.till.accountant)
        k.till.close(closed, counted = 200_000, by = k.till.accountant).andExpect(status().isOk)
        val voided = k.till.depositedLegacy(closed, 50_000, by = k.till.accountant)
        k.till.voidDeposit(closed, voided).andExpect(status().isOk)
        val live = k.till.depositedLegacy(closed, 50_000, by = k.till.accountant)
        k
            .correct(
                closed,
                voided,
                body,
            ).expectError(409, "POS_DEPOSIT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("ANULADO"))
        val toDeposit =
            k.till
                .session(closed)
                .read<Number>("$.toDeposit")
                .toLong()
        val correction = k.corrected(closed, live, body)
        assertEquals(
            toDeposit,
            k.till
                .session(closed)
                .read<Number>("$.toDeposit")
                .toLong(),
            "the correction changes no toDeposit",
        )
        // UC-POS-006 E11: the deposit with a live correction is not voided; once the correction is voided, it is.
        k.till
            .voidDeposit(closed, live)
            .expectError(409, "POS_DEPOSIT_HAS_CORRECTIONS")
            .andExpect(jsonPath("$.params.count").value(1))
        k.voidCorrection(closed, live, correction, by = k.reconciler).andExpect(status().isOk)
        k.till.voidDeposit(closed, live).andExpect(status().isOk)
        assertEquals(
            toDeposit + 50_000,
            k.till
                .session(closed)
                .read<Number>("$.toDeposit")
                .toLong(),
        )
    }

    @Test
    fun `TC-POS-010-08 invalid body`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()

        fun refused(body: String): Set<Pair<String, String>> =
            k.correct(session, deposit, body).expectError(400, "VALIDATION_FAILED").fieldErrors()
        assertTrue(("kind" to "REQUIRED") in refused("""{"reason":"x","amount":1}"""))
        assertTrue(("kind" to "NOT_ALLOWED_VALUE") in refused("""{"kind":"OTRO","reason":"x","amount":1}"""))
        assertTrue(("reason" to "REQUIRED") in refused("""{"kind":"FALTANTE","amount":1}"""))
        assertTrue(("reason" to "REQUIRED") in refused("""{"kind":"FALTANTE","amount":1,"reason":"   "}"""))
        assertTrue(("reason" to "TOO_LONG") in refused("""{"kind":"FALTANTE","amount":1,"reason":"${"x".repeat(501)}"}"""))
        assertTrue(("amount" to "REQUIRED") in refused("""{"kind":"FALTANTE","reason":"x"}"""))
        // One line, as the database keeps it (cash_deposit_correction_reason_ck refuses control characters).
        assertTrue(("reason" to "INVALID_FORMAT") in refused("""{"kind":"FALTANTE","amount":1,"reason":"a\nb"}"""))
        assertTrue(("amount" to "OUT_OF_RANGE") in refused("""{"kind":"FALTANTE","reason":"x","amount":0}"""))
        assertTrue(("targetBankAccountId" to "NOT_ALLOWED_VALUE") in refused(k.body("FALTANTE", 1, target = k.other)))
        assertTrue(("date" to "NOT_ALLOWED_VALUE") in refused(k.body("FALTANTE", 1, date = day(26))))
        assertTrue(("status" to "UNKNOWN_FIELD") in refused(k.body("FALTANTE", 1, extra = """"status":"ANULADA"""")))
        assertTrue(("foo" to "UNKNOWN_FIELD") in refused(k.body("FALTANTE", 1, extra = """"foo":1""")))
        // Every error of a body in one answer.
        assertEquals(setOf("kind" to "REQUIRED", "reason" to "REQUIRED", "amount" to "REQUIRED"), refused("{}"))
        assertTrue(k.c.query("SELECT 1 FROM cash_deposit_correction").isEmpty())
    }

    @Test
    fun `TC-POS-010-09 the posting is refused`() {
        val k = corrections(difference = false)
        val (session, deposit) = k.closedWithDeposit()
        k
            .correct(
                session,
                deposit,
                k.body("FALTANTE", 1_000),
            ).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CASH_DIFFERENCE"))
        k.c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        k.c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE code = '${PosDesk.DIFFERENCE}'")
        k
            .correct(
                session,
                deposit,
                k.body("FALTANTE", 1_000),
            ).expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .andExpect(jsonPath("$.params.line").value(2))
        k
            .correct(session, deposit, k.body("FALTANTE", 1_000, extra = """"costCenterId":"${k.c.cc}""""))
            .andExpect(status().isCreated)
        k.c.closePeriod(2026, 11)
        k
            .correct(
                session,
                deposit,
                k.body("FALTANTE", 1_000, extra = """"costCenterId":"${k.c.cc}""""),
            ).expectError(409, "JRN_PERIOD_CLOSED")
        assertEquals(1, k.c.query("SELECT 1 FROM cash_deposit_correction").size, "no correction, number or match by a refusal")
    }

    @Test
    fun `TC-POS-010-10 from a statement line`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val (session2, deposit2) = k.closedWithDeposit()
        val (session3, deposit3) = k.closedWithDeposit()
        val a = k.statement(listOf(day(26) to 90_000L, day(26) to 100_000L, day(26) to 130_000L, day(26) to 60_000L))
        val b = k.statement(listOf(day(26) to 100_000L), bank = k.other)
        val version = k.statementVersion(a)
        // A shortage from the +90 000 line: a match of the line with the deposit's line 1 and the correction's line 1.
        val line90 = k.lineId(a, 90_000)
        val shortage =
            k
                .correct(session, deposit, k.body("FALTANTE", line = line90), by = k.reconciler)
                .andExpect(status().isCreated)
                .read<List<Map<String, Any?>>>(k.depositPath(deposit) + ".corrections[0]")
                .single()
        assertEquals(10_000, (shortage["amount"] as Number).toInt())
        assertEquals("2026-11-26", shortage["correctionDate"])
        assertEquals(version + 1, k.statementVersion(a))
        val match = k.c.query("SELECT total, line_count, item_count FROM bank_match WHERE id = ?", k.matchOf(line90)).single()
        assertEquals(listOf(90_000L, 1L, 2L), listOf("total", "line_count", "item_count").map { (match[it] as Number).toLong() })
        assertEquals("CONCILIADA", k.c.query("SELECT status FROM bank_statement_line WHERE id = ?", line90).single()["status"])
        assertEquals("CASH_DEPOSIT_CORRECTION" to UUID.fromString(shortage["id"] as String), k.liveClaim(line90))
        assertTrue(auditEvents(k.c.tenant, "bank_match.create").isNotEmpty())
        // E11: a second amount correction of the deposit from a line.
        k
            .correct(
                session,
                deposit,
                k.body("SOBRANTE", line = k.lineId(a, 130_000)),
                by = k.reconciler,
            ).expectError(409, "POS_DEPOSIT_HAS_CORRECTIONS")
        // From B's line, another deposit moved whole.
        val bLine = k.lineId(b, 100_000)
        k.correct(session2, deposit2, k.body("OTRA_CUENTA", line = bLine), by = k.reconciler).andExpect(status().isCreated)
        assertEquals(
            100_000L,
            (k.c.query("SELECT total FROM bank_match WHERE id = ?", k.matchOf(bLine)).single()["total"] as Number).toLong(),
        )
        // Lines that do not fit the kind.
        k
            .correct(session3, deposit3, k.body("SOBRANTE", line = k.lineId(a, 60_000)), by = k.reconciler)
            .expectError(422, "TRE_LINE_AMOUNT_MISMATCH")
            .andExpect(jsonPath("$.params.kind").value("SOBRANTE"))
        k
            .correct(
                session3,
                deposit3,
                k.body("FALTANTE", line = k.lineId(a, 100_000)),
                by = k.reconciler,
            ).expectError(422, "TRE_LINE_AMOUNT_MISMATCH")
        k
            .correct(
                session3,
                deposit3,
                k.body("OTRA_CUENTA", line = k.lineId(a, 60_000)),
                by = k.reconciler,
            ).expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("OTHER_ACCOUNT"))
        // E12: the date's window (from the later of the line's date, the month's first day and the deposit's date).
        val line60 = k.lineId(a, 60_000)
        k
            .correct(
                session3,
                deposit3,
                k.body("FALTANTE", line = line60, date = day(25)),
                by = k.reconciler,
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].params.min").value("2026-11-26"))
        k
            .correct(
                session3,
                deposit3,
                k.body("FALTANTE", line = line60, date = LocalDate.of(2026, 12, 1)),
                by = k.reconciler,
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("date"))
        // E4: from a line without bank.reconcile.
        k
            .correct(
                session3,
                deposit3,
                k.body("FALTANTE", line = line60),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.reconcile"))
        // The deposit's own item in a live match: TRE_MATCH_ITEM_INVALID MATCHED.
        val depositEntry = k.entryOf("CASH_DEPOSIT", deposit3)["id"]!!
        k.match(a, listOf(k.lineId(a, 100_000)), listOf(depositEntry to 1)).andExpect(status().isCreated)
        k
            .correct(
                session3,
                deposit3,
                k.body("FALTANTE", line = line60),
                by = k.reconciler,
            ).expectError(422, "TRE_MATCH_ITEM_INVALID")
            .andExpect(jsonPath("$.params.reason").value("MATCHED"))
        // A statement whose previous month is open takes no correction from its line (a third bank account, October left open).
        val gt = k.c.bankAccount("111020104", "G&T Monetaria", true)
        k.statement(listOf(LocalDate.of(2026, 10, 10) to 1L), bank = gt, month = 10)
        val gtNovember = k.statement(listOf(day(26) to 100_000L), bank = gt, opening = null)
        k
            .correct(
                session3,
                deposit3,
                k.body("OTRA_CUENTA", line = k.lineId(gtNovember, 100_000)),
                by = k.reconciler,
            ).expectError(409, "TRE_STATEMENT_PREVIOUS_OPEN")
    }

    @Test
    fun `TC-POS-010-10 never dated after today`() {
        // BR-TRE-015 (the user's decision of 2026-11-27): the line's window ends at the earlier of the month's end and today (the
        // clock's noon of the 26th, the deposits' day); a line dated after today has an empty window, its default date refused too.
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val (session2, deposit2) = k.closedWithDeposit()
        val a = k.statement(listOf(day(26) to 90_000L, day(28) to 95_000L))
        val line = k.lineId(a, 90_000)
        k
            .correct(session, deposit, k.body("FALTANTE", line = line, date = day(27)), by = k.reconciler)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("date" to "OUT_OF_RANGE"), it.fieldErrors()) }
            .andExpect(jsonPath("$.fieldErrors[0].params.min").value("2026-11-26"))
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value("2026-11-26"))
        k
            .correct(session2, deposit2, k.body("FALTANTE", line = k.lineId(a, 95_000)), by = k.reconciler)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("date" to "OUT_OF_RANGE"), it.fieldErrors()) }
        assertEquals(0, k.c.query("SELECT 1 FROM cash_deposit_correction").size, "nothing recorded by the refusals")
        val shortage =
            k
                .correct(session, deposit, k.body("FALTANTE", line = line, date = day(26)), by = k.reconciler)
                .andExpect(status().isCreated)
                .read<List<Map<String, Any?>>>(k.depositPath(deposit) + ".corrections[0]")
                .single()
        assertEquals("2026-11-26", shortage["correctionDate"])
    }

    @Test
    fun `TC-POS-010-11 one posting per line, both ways`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val (session2, deposit2) = k.closedWithDeposit()
        val a = k.statement(listOf(day(26) to 7_000L, day(26) to 90_000L))
        // A line from which a bank movement was recorded, its match removed: no correction from it.
        val moved = k.lineId(a, 7_000)
        val movement = k.movementFromLine(a, moved).andExpect(status().isCreated)
        k.unmatch(a, UUID.fromString(movement.read("$.match.id"))).andExpect(status().isOk)
        k
            .correct(session2, deposit2, k.body("FALTANTE", line = moved), by = k.reconciler)
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("BANK_MOVEMENT"))
        // A line from which a correction was recorded, its match removed: no bank movement nor card settlement from it.
        val corrected = k.lineId(a, 90_000)
        val id = k.corrected(session, deposit, k.body("FALTANTE", line = corrected), by = k.reconciler)
        k.unmatch(a, checkNotNull(k.matchOf(corrected))).andExpect(status().isOk)
        k
            .movementFromLine(a, corrected)
            .expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("CASH_DEPOSIT_CORRECTION"))
            .andExpect(jsonPath("$.params.documentId").value(id))
        k.c.role("CARD_RECEIVABLES", PosDesk.CARD)
        val settler = signedIn(k.c.tenant, "bank.read", "bank.reconcile", "bank_movement.create")
        settler
            .post(
                "/api/v1/card-settlements",
                """{"statementLineId":"$corrected","bankAccountId":"${k.c.bank}","date":"2026-11-26","processor":"VisaNet",""" +
                    """"processorReference":"LIQ-1","gross":90000,"fee":0,"concept":"Liquidación"}""",
                key(),
            ).expectError(409, "TRE_LINE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
            .andExpect(jsonPath("$.params.documentType").value("CASH_DEPOSIT_CORRECTION"))
        // The line matched again with its own correction (and the deposit), UC-TRE-011.
        val entry = k.entryOf("CASH_DEPOSIT_CORRECTION", id)["id"]!!
        k.match(a, listOf(corrected), listOf(k.entryOf("CASH_DEPOSIT", deposit)["id"]!! to 1, entry to 1)).andExpect(status().isCreated)
        // As the owner role a second live claim of the line is refused by its unique index.
        val message =
            k.c.ownerError(
                "INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, entry_id) " +
                    "VALUES ('${UUID.randomUUID()}', '${k.c.tenant}', '$corrected', 'BANK_MOVEMENT', '${UUID.randomUUID()}', '$entry')",
            )
        assertTrue(message.orEmpty().contains("bank_statement_line_claim_line_uq"), message)
        assertEquals(1, k.c.query("SELECT 1 FROM bank_movement").size, "nothing else written")
    }

    @Test
    fun `TC-POS-010-12 idempotent replay and audit`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val same = key()
        val first = k.correct(session, deposit, k.body("FALTANTE", 1_000), key = same).andExpect(status().isCreated)
        val again = k.correct(session, deposit, k.body("FALTANTE", 1_000), key = same).andExpect(status().isCreated)
        assertEquals(first.read<Any>("$.cashDeposits"), again.read<Any>("$.cashDeposits"))
        k.correct(session, deposit, k.body("FALTANTE", 2_000), key = same).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        k.till.treasurer
            .post("/api/v1/cash-sessions/$session/deposits/$deposit/corrections", k.body("FALTANTE", 1_000), emptyMap())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"))
        assertEquals(1, k.c.query("SELECT 1 FROM cash_deposit_correction").size)
        assertEquals(1, k.c.query("SELECT 1 FROM journal_entry WHERE document_type = 'CASH_DEPOSIT_CORRECTION'").size)
        assertEquals(1, auditEvents(k.c.tenant, "cash_deposit_correction.record").size)
    }

    @Test
    fun `TC-POS-010-13 tenant isolation`() {
        val a = corrections()
        val b = corrections()
        val (session, deposit) = a.closedWithDeposit()
        val (sessionB, depositB) = b.closedWithDeposit()
        val line = a.lineId(a.statement(listOf(day(26) to 90_000L)), 90_000)
        b.correct(session, deposit, b.body("FALTANTE", 1_000)).expectError(404, "RESOURCE_NOT_FOUND")
        b.correct(sessionB, deposit, b.body("FALTANTE", 1_000)).expectError(404, "RESOURCE_NOT_FOUND")
        b.correct(sessionB, depositB, b.body("OTRA_CUENTA", 1_000, target = a.other)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("targetBankAccountId" to "REFERENCE_NOT_FOUND"), it.fieldErrors())
        }
        b.correct(sessionB, depositB, b.body("FALTANTE", line = line), by = b.reconciler).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("statementLineId" to "REFERENCE_NOT_FOUND"), it.fieldErrors())
        }
        assertTrue(a.c.query("SELECT 1 FROM cash_deposit_correction").isEmpty())
        assertTrue(b.c.query("SELECT 1 FROM cash_deposit_correction").isEmpty())
    }

    @Test
    fun `TC-POS-010-14 at once`() {
        repeat(RACES) {
            val k = corrections()
            val (session, deposit) = k.closedWithDeposit(sold = 150_000)
            // Two shortages of 60 000 at once by two people.
            val two =
                k.till.concurrently(
                    { k.correct(session, deposit, k.body("FALTANTE", 60_000)) },
                    { k.correct(session, deposit, k.body("FALTANTE", 60_000), by = k.reconciler) },
                )
            assertEquals(setOf(201, 422), two.map { it.andReturn().response.status }.toSet())
            two.single { it.andReturn().response.status == 422 }.andExpect(jsonPath("$.params.available").value(40_000))
            assertEquals(40_000L, k.credited(session, deposit))
            // A correction of an after-close deposit and its void (UC-POS-006) at once.
            val after = k.till.depositedLegacy(session, 1, by = k.till.cashier)
            val raced =
                k.till.concurrently(
                    { k.correct(session, after, k.body("FALTANTE", 1)) },
                    { k.till.voidDeposit(session, after, by = k.till.accountant) },
                )
            val (correction, void) = raced.map { it.andReturn().response.status }
            assertTrue(
                (
                    correction == 201 &&
                        void == 409 &&
                        raced[1].andReturn().response.contentAsString.contains(
                            "POS_DEPOSIT_HAS_CORRECTIONS",
                        )
                ) ||
                    (
                        void == 200 &&
                            correction == 409 &&
                            raced[0]
                                .andReturn()
                                .response.contentAsString
                                .contains("POS_DEPOSIT_STATUS_INVALID")
                    ),
                "correction $correction, void $void",
            )
            // A correction and the void of an earlier correction of the same deposit, at once: both pass, credited exact.
            val earlier = k.corrected(session, deposit, k.body("FALTANTE", 10_000))
            val both =
                k.till.concurrently(
                    { k.correct(session, deposit, k.body("SOBRANTE", 5_000)) },
                    { k.voidCorrection(session, deposit, earlier) },
                )
            assertEquals(listOf(201, 200), both.map { it.andReturn().response.status })
            assertEquals(45_000L, k.credited(session, deposit))
        }
    }

    @Test
    fun `TC-POS-010-15 the database keeps the correction`() {
        val k = corrections()
        val c = k.c
        val (session, deposit) = k.closedWithDeposit(sold = 150_000)
        val recorded = k.corrected(session, deposit, k.body("FALTANTE", 10_000))
        val treasurer = c.idOf(k.till.treasurer)

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertTrue(message.orEmpty().contains(expect), "expected «$expect», got: $message")
        }
        // At once, by the guard.
        refused(*forgedCorrection(k, session, deposit, amount = 90_001), expect = "above what the deposit still credits")
        refused(*forgedCorrection(k, session, deposit, kind = "SOBRANTE", amount = 100_001), expect = "overages above its amount")
        val open = k.till.opened(k.till.cashier2)
        k.till.sold(10_000, by = k.till.cashier2)
        val openDeposit = k.till.depositedLegacy(open, 5_000, by = k.till.cashier2)
        refused(*forgedCorrection(k, open, openDeposit), expect = "only a live deposit of a closed session")
        refused(*forgedCorrection(k, session, deposit, author = c.idOf(k.till.cashier)), expect = "cashier does not correct")
        refused(*forgedCorrection(k, session, deposit, kind = "OTRA_CUENTA", target = c.bank), expect = "OTRA_CUENTA debits another")
        refused(
            "UPDATE cash_deposit_correction SET amount = amount + 1, version = version + 1 WHERE id = '$recorded'",
            expect = "is not a change",
        )
        refused(
            "UPDATE cash_deposit_correction SET status = 'ANULADA', void_reason = 'x', voided_at " +
                "= now(), voided_by = '${UUID.randomUUID()}', " +
                "updated_at = now(), updated_by = voided_by, correction_date = correction_date + 1, version = version + 1 WHERE id = '$recorded'",
            expect = "a void changes only its own columns",
        )
        assertTrue(c.ownerError("DELETE FROM cash_deposit_correction WHERE id = '$recorded'") != null, "no delete")
        // At commit, by the agreement: the entry voided alone; an entry that is not the kind's; an entry naming it that it does not name.
        val entry = k.entryOf("CASH_DEPOSIT_CORRECTION", recorded)["id"]!!
        refused(*voidedAlone(k, entry as UUID), expect = "posted while registered and voided once annulled")
        refused(*forgedCorrection(k, session, deposit, entryType = "IN"), expect = "its entry must be its own")
        refused(*forgedCorrection(k, session, deposit, swapLines = true), expect = "puts the bank its statement shows on line 1")
        refused(
            *forgedCorrection(k, session, deposit, orphanEntry = true),
            expect = "an entry of a deposit correction is that correction's entry",
        )
        // The deposit's guard: an after-close deposit with a live correction is not voided.
        val after = k.till.depositedLegacy(session, 1, by = k.till.cashier)
        k.corrected(session, after, k.body("FALTANTE", 1))
        refused(
            "UPDATE cash_deposit SET status = 'ANULADO', void_reason = 'x', voided_at = now(), " +
                "voided_by = '$treasurer', updated_by = '$treasurer', " +
                "version = version + 1 WHERE id = '$after'",
            expect = "with live corrections is not voided",
        )
        // A claim of a line naming no correction recorded from it (BR-TRE-016, the claim's side, sales' trigger): refused at commit.
        val line = k.lineId(k.statement(listOf(day(26) to 3L)), 3)
        refused(
            "INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, entry_id) VALUES " +
                "('${UUID.randomUUID()}', '${c.tenant}', '$line', 'CASH_DEPOSIT_CORRECTION', '${UUID.randomUUID()}', '$entry')",
            expect = "it names a deposit correction recorded from its line",
        )
        // The forge itself, as the application writes it, passes.
        assertNull(c.ownerError(*forgedCorrection(k, session, deposit, amount = 1)))
    }

    @Test
    fun `TC-POS-010-16 the reconciliation`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val depositEntry = k.entryOf("CASH_DEPOSIT", deposit)["id"]!!
        // November: the deposit matched and the month closed.
        val november = k.statement(listOf(day(26) to 100_000L))
        k.match(november, listOf(k.lineId(november, 100_000)), listOf(depositEntry to 1)).andExpect(status().isCreated)
        k.close(november, 100_000).andExpect(status().isOk)
        // December: a shortage recorded without a line (not refused by the closed month, A4).
        clock.setTo(Instant.parse("2026-12-02T18:00:00Z"))
        val dec = Corrections(till(k.c), { permissions -> signedIn(k.c.tenant, *permissions) }, difference = false)
        val id = dec.corrected(session, deposit, dec.body("FALTANTE", 10_000))
        val december =
            dec.statement(
                listOf(LocalDate.of(2026, 12, 2) to 5L, LocalDate.of(2026, 12, 2) to -10_000L),
                month = 12,
                opening = null,
            )
        val entry = dec.entryOf("CASH_DEPOSIT_CORRECTION", id)["id"]!!
        val items = dec.reconciler.get("/api/v1/bank-statements/$december/book-items").andExpect(status().isOk)
        val item = items.read<List<Map<String, Any?>>>("$.items[?(@.entryId=='$entry')]").single()
        assertEquals(mapOf("type" to "CASH_DEPOSIT_CORRECTION", "id" to id), item["document"])
        assertEquals(dec.deposit(session, deposit)["slipReference"], item["bankReference"])
        val report =
            dec.reconciler.get(
                "/api/v1/reports/bank-reconciliation",
                "bankAccountId" to k.c.bank.toString(),
                "year" to "2026",
                "month" to "12",
            )
        val credits = report.read<List<Number>>("$.groups[?(@.code=='CHEQUES_EN_CIRCULACION')].items[*].amount").map { it.toLong() }
        assertTrue(credits.contains(10_000L) || credits.contains(-10_000L), "the shortage is outstanding as a credit: $credits")
        assertEquals(mapOf("year" to 2026, "month" to 11, "statementStatus" to "CERRADO"), dec.deposit(session, deposit)["reconciliation"])
        assertNull(dec.corrections(session, deposit).single()["reconciliation"])
        // Matched with the bank's line of December: this month, open.
        dec.match(december, listOf(dec.lineId(december, -10_000)), listOf(entry to 1)).andExpect(status().isCreated)
        assertEquals(
            mapOf("year" to 2026, "month" to 12, "statementStatus" to "ABIERTO"),
            dec.corrections(session, deposit).single()["reconciliation"],
        )
    }

    @Test
    fun `TC-POS-010-16 a deposit never credited and its shortage matched together`() {
        // UC-TRE-011 A5 with the documents of 10a-2 (its treasury tests are TC-TRE-011-11..13): both items this month's.
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val id = k.corrected(session, deposit, k.body("FALTANTE", 100_000))
        val s = k.statement(listOf(day(26) to 5L))
        k
            .match(
                s,
                emptyList(),
                listOf(
                    k.entryOf("CASH_DEPOSIT", deposit)["id"]!! to 1,
                    k.entryOf("CASH_DEPOSIT_CORRECTION", id)["id"]!! to 1,
                ),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.total").value(0))
        val month = mapOf("year" to 2026, "month" to 11, "statementStatus" to "ABIERTO")
        assertEquals(month, k.deposit(session, deposit)["reconciliation"])
        assertEquals(month, k.corrections(session, deposit).single()["reconciliation"])
        k.close(s, 5).andExpect(status().isOk)
        k.voidCorrection(session, deposit, id).expectError(409, "TRE_ENTRY_RECONCILED")
    }

    @Test
    fun `TC-POS-010-17 the journal does not void it`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val id = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
        val entry = k.entryOf("CASH_DEPOSIT_CORRECTION", id)["id"]!!
        val journal = signedIn(k.c.tenant, "journal.read", "journal.void")
        journal
            .get(
                "/api/v1/journal-entries/$entry",
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.document.type").value("CASH_DEPOSIT_CORRECTION"))
        journal
            .post("/api/v1/journal-entries/$entry/void", """{"reason":"x"}""", ifMatch(1))
            .expectError(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
            .andExpect(jsonPath("$.params.documentType").value("CASH_DEPOSIT_CORRECTION"))
        assertEquals("POSTED", k.entryOf("CASH_DEPOSIT_CORRECTION", id)["status"])
    }

    @Test
    fun `TC-POS-010-18 what the session's page shows`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val line = k.lineId(k.statement(listOf(day(26) to 40_000L), bank = k.other), 40_000)
        k.corrected(session, deposit, k.body("OTRA_CUENTA", line = line), by = k.reconciler)
        val voided = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
        k.voidCorrection(session, deposit, voided).andExpect(status().isOk)
        for (reader in listOf(k.till.cashier, k.till.accountant, k.till.treasurer)) {
            val shown = k.deposit(session, deposit, by = reader)
            assertEquals(60_000L, (shown["credited"] as Number).toLong())
            @Suppress("UNCHECKED_CAST")
            val list = shown["corrections"] as List<Map<String, Any?>>
            assertEquals(listOf(voided), list.take(1).map { it["id"] }, "newest first")
            assertEquals("ANULADA", list[0]["status"])
            assertTrue(list[0]["reversal"] != null && list[0]["voidReason"] != null && list[0]["voidedBy"] != null)
            assertTrue(list.all { it.containsKey("reconciliation") })
            val bank = reader === k.till.treasurer
            assertEquals(bank, list[1].containsKey("targetBankAccount"))
            assertEquals(bank, list[1]["statementLine"] != null)
        }
        // The security review's L1: a correction's other bank account is named only for bank.read, also when it is the bank account of
        // another deposit of the same session, which the cashier sees on that deposit.
        val both = k.till.opened()
        k.till.sold(100_000)
        val first = k.till.depositedLegacy(both, 60_000)
        val second = k.till.depositedLegacy(both, 40_000, bank = k.other)
        k.till.close(both, counted = 0).andExpect(status().isOk)
        k.corrected(both, first, k.body("OTRA_CUENTA", 60_000, target = k.other))
        for (reader in listOf(k.till.cashier, k.till.accountant, k.till.treasurer)) {
            val bank = reader === k.till.treasurer
            val moved = k.corrections(both, first, by = reader).single()
            assertEquals(bank, moved.containsKey("targetBankAccount"), "the other account named for bank.read only: $moved")
            if (bank) assertEquals(k.other.toString(), (moved["targetBankAccount"] as Map<*, *>)["id"])
        }
        @Suppress("UNCHECKED_CAST")
        val cashierSees = k.deposit(both, second, by = k.till.cashier)["bankAccount"] as Map<String, Any?>
        assertEquals(k.other.toString(), cashierSees["id"], "the cashier still sees their own deposit's bank account")
    }

    @Test
    fun `TC-POS-010-22 a correction from a line and the statement's writers at once`() {
        // Lock order (UseCase-POS.md, "Deposit corrections", "Lock order", as built): a correction from a line takes the line's
        // statement after the session, the deposit and the bank accounts, in treasury's order; a match, a match's removal and the
        // close take the same statement first. Each pair serialises on the statement: no deadlock (a lock wait past the timeout
        // would answer 503), and each answer is one of the two orders'.
        repeat(RACES) {
            val k = corrections()
            val (session, deposit) = k.closedWithDeposit()
            val s = k.statement(listOf(day(26) to 90_000L, day(26) to 5L, day(26) to 7L))
            val bookItem = { amount: Long ->
                val body =
                    """{"kind":"DEPOSITO","bankAccountId":"${k.c.bank}","date":"2026-11-26","amount":$amount,""" +
                        """"bankReference":"M-$amount","concept":"Movimiento","counterpartAccountId":"${k.c.account("111020115")}"}"""
                val id =
                    k.reconciler
                        .post("/api/v1/bank-movements", body, key())
                        .andExpect(status().isCreated)
                        .read<String>("$.id")
                k.entryOf("BANK_MOVEMENT", id)["id"]!!
            }
            val five = bookItem(5)
            val seven = bookItem(7)
            val removable =
                UUID.fromString(
                    k.match(s, listOf(k.lineId(s, 7)), listOf(seven to 1)).andExpect(status().isCreated).read("$.id"),
                )
            val line = k.lineId(s, 90_000)
            val withMatch =
                k.till
                    .concurrently(
                        { k.correct(session, deposit, k.body("FALTANTE", line = line), by = k.reconciler) },
                        { k.match(s, listOf(k.lineId(s, 5)), listOf(five to 1)) },
                    ).map { it.andReturn().response.status }
            assertEquals(listOf(201, 201), withMatch, "a correction from a line and a match of the same statement")
            val (session2, deposit2) = k.closedWithDeposit()
            val other = k.statement(listOf(day(26) to 100_000L), bank = k.other)
            val otherLine = k.lineId(other, 100_000)
            val withRemoval =
                k.till
                    .concurrently(
                        { k.correct(session2, deposit2, k.body("OTRA_CUENTA", line = otherLine), by = k.reconciler) },
                        { k.unmatch(s, removable) },
                    ).map { it.andReturn().response.status }
            assertEquals(listOf(201, 200), withRemoval, "a correction from a line and a match's removal")
            // A correction from a line and the close of its statement: either the close first (the correction finds it closed) or the
            // correction first (the close's version is stale).
            val (session3, deposit3) = k.closedWithDeposit()
            val third = k.statement(listOf(day(26) to 95_000L), bank = k.c.bankAccount("111020104", "G&T Monetaria", true))
            val thirdLine = k.lineId(third, 95_000)
            val version = k.statementVersion(third)
            val raced =
                k.till.concurrently(
                    { k.correct(session3, deposit3, k.body("OTRA_CUENTA", line = thirdLine), by = k.reconciler) },
                    {
                        k.reconciler.post(
                            "/api/v1/bank-statements/$third/close",
                            """{"closingBalance":95000}""",
                            mapOf("If-Match" to "\"$version\""),
                        )
                    },
                )
            val (correction, close) = raced.map { it.andReturn().response.status }
            assertTrue((correction == 201 && close == 412) || (close == 200 && correction == 409), "correction $correction, close $close")
            // A correction's void (its claim released) and a new posting from its line, the match removed first.
            k.unmatch(other, checkNotNull(k.matchOf(otherLine))).andExpect(status().isOk)
            val claimed = k.corrections(session2, deposit2).single()["id"] as String
            val freed =
                k.till.concurrently(
                    { k.voidCorrection(session2, deposit2, claimed) },
                    { k.movementFromLine(other, otherLine) },
                )
            val (void, posting) = freed.map { it.andReturn().response.status }
            assertEquals(200, void)
            assertTrue(
                posting == 201 ||
                    (
                        posting == 409 &&
                            freed[1]
                                .andReturn()
                                .response.contentAsString
                                .contains("\"POSTED\"")
                    ),
                "posting $posting",
            )
            assertEquals(if (posting == 201) "BANK_MOVEMENT" else null, k.liveClaim(otherLine)?.first)
        }
    }

    /**
     * A correction of [deposit] written by hand as the owner role, as the application writes it: its entry (the next number of its
     * type, its two lines), its row; with one thing changed by the parameters. Its own deferred checks run at the end.
     */
    @Suppress("LongParameterList")
    private fun forgedCorrection(
        k: Corrections,
        session: String,
        deposit: String,
        kind: String = "FALTANTE",
        amount: Long = 1_000,
        author: UUID = k.c.idOf(k.till.treasurer),
        target: UUID? = null,
        entryType: String? = null,
        swapLines: Boolean = false,
        orphanEntry: Boolean = false,
        date: String = "2026-11-26",
    ): Array<String> {
        val c = k.c
        val t = c.tenant
        val id = UUID.randomUUID()
        val entry = UUID.randomUUID()
        val d = c.query("SELECT debit_account_id, slip_reference FROM cash_deposit WHERE id = ?::uuid", deposit).single()
        val bank = d["debit_account_id"] as UUID
        val slip = d["slip_reference"] as String
        val difference = c.account(PosDesk.DIFFERENCE)
        val targetLedger =
            target?.let {
                c.query("SELECT ledger_account_id FROM bank_account WHERE id = ?", it).single()["ledger_account_id"] as UUID
            }
        val (debit, credit) =
            when (kind) {
                "OTRA_CUENTA" -> checkNotNull(targetLedger) to bank
                "FALTANTE" -> difference to bank
                else -> bank to difference
            }
        val type = entryType ?: mapOf("OTRA_CUENTA" to "TB", "FALTANTE" to "EG", "SOBRANTE" to "IN").getValue(kind)
        val number = "$type-2026-${"%06d".format((c.counter(type) ?: 0L) + 1)}"
        // Line 1 is the bank the statement shows: the credit for a shortage, the debit otherwise.
        val first = if (kind == "FALTANTE") Triple(credit, 0L, amount) else Triple(debit, amount, 0L)
        val second = if (kind == "FALTANTE") Triple(debit, amount, 0L) else Triple(credit, 0L, amount)
        val lines = if (swapLines) listOf(second, first) else listOf(first, second)
        return arrayOf(
            if (c.counter(type) == null) {
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', '$type', 2026, 1)"
            } else {
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = '$type' AND year = 2026"
            },
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, created_at, created_by, updated_at, updated_by, document_type, " +
                "document_id, document_purpose) VALUES ('$entry', " +
                "'$t', '$number', '$type', 'SALES', '$date', (SELECT id FROM accounting_period WHERE year = 2026 AND month = 11), " +
                "'POSTED', 'GTQ', $amount, 2, '$slip', now(), '$author', now(), '$author', 'CASH_DEPOSIT_CORRECTION', " +
                "'${if (orphanEntry) UUID.randomUUID() else id}', 'MAIN')",
            *lines
                .mapIndexed { i, (account, dr, cr) ->
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, " +
                        "credit, branch_id) VALUES ('$t', '$entry', " +
                        "${i + 1}, '$account', $dr, $cr, '${c.b1}')"
                }.toTypedArray(),
            "INSERT INTO cash_deposit_correction (id, tenant_id, cash_deposit_id, cash_session_id, kind, amount, target_bank_account_id, " +
                "debit_account_id, credit_account_id, correction_date, reason, entry_id, created_by, updated_by) VALUES ('$id', '$t', " +
                "'$deposit', '$session', '$kind', $amount, ${target?.let { "'$it'" } ?: "NULL"}, '$debit', '$credit', '$date', " +
                "'Forjada', '$entry', '$author', '$author')",
            "SET CONSTRAINTS ALL IMMEDIATE",
        )
    }

    /** The ledger's void of [entry] written by hand (its reversal and its state), its correction left REGISTRADA. */
    private fun voidedAlone(
        k: Corrections,
        entry: UUID,
    ): Array<String> {
        val c = k.c
        val reversal = UUID.randomUUID()
        val user = UUID.randomUUID()
        val next = (c.counter("RV") ?: 0L) + 1
        return arrayOf(
            "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', 'RV', 2026, 1) " +
                "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                "'RV-2026-${"%06d".format(
                    next,
                )}', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, id, " +
                "now(), '$user', now(), '$user' FROM journal_entry WHERE id = '$entry'",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                "business_line_id, project_id) SELECT tenant_id, '$reversal', line_no, account_id, " +
                "credit, debit, branch_id, cost_center_id, " +
                "business_line_id, project_id FROM journal_entry_line WHERE entry_id = '$entry'",
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', updated_by = '$user', " +
                "version = version + 1 WHERE id = '$entry'",
            "SET CONSTRAINTS ALL IMMEDIATE",
        )
    }

    private companion object {
        const val RACES = 3

        /** ADMIN's codes that matter here: a cashier's, cash.read and bank.read. */
        val ADMIN = CAJERO + arrayOf(CASH_READ, "bank.read")
    }
}
