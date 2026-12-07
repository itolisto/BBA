package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_READ
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-POS-011 (increment 10a-2, BR-POS-009, BR-APR-007): the void of a deposit correction. Clock: noon of 2026-11-26 in Guatemala. */
class CashCorrectionVoidApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun corrections(): Corrections {
        val c = company()
        return Corrections(till(c), { permissions -> signedIn(c.tenant, *permissions) })
    }

    @Test
    fun `TC-POS-011-02 the void reverses the entry`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val id = k.corrected(session, deposit, k.body("FALTANTE", 10_000))
        assertEquals(90_000L, k.credited(session, deposit))
        k.voidCorrection(session, deposit, id, reason = "El banco reversó su nota").andExpect(status().isOk)
        val entry = k.entryOf("CASH_DEPOSIT_CORRECTION", id)
        assertEquals("VOIDED", entry["status"])
        val reversal =
            k.c
                .query(
                    "SELECT id, number, entry_date FROM journal_entry WHERE reversal_of = ?::uuid",
                    entry["id"].toString(),
                ).single()
        assertTrue((reversal["number"] as String).startsWith("RV-2026-"))
        assertEquals(entry["entry_date"], reversal["entry_date"])
        assertEquals(
            k.linesOf(entry["id"]!!).map { listOf(it[0], it[2], it[1]) },
            k.linesOf(reversal["id"]!!).map { listOf(it[0], it[1], it[2]) },
        )
        val shown = k.corrections(session, deposit).single()
        assertEquals(
            listOf("ANULADA", 2, "El banco reversó su nota"),
            listOf(shown["status"], (shown["version"] as Number).toInt(), shown["voidReason"]),
        )
        assertEquals(k.c.idOf(k.till.accountant).toString(), (shown["voidedBy"] as Map<*, *>)["id"])
        assertEquals(reversal["number"], (shown["reversal"] as Map<*, *>)["number"])
        assertEquals(100_000L, k.credited(session, deposit))
        val event = auditEvents(k.c.tenant, "cash_deposit_correction.void").single()
        assertEquals("CRITICAL", event.severity)
        assertTrue(
            event.after!!.contains("\"reversal\": \"${reversal["number"]}\"") && event.after!!.contains("\"kind\": \"FALTANTE\""),
            event.after,
        )
        assertTrue(auditEvents(k.c.tenant, "journal_entry.void").isNotEmpty())
    }

    @Test
    fun `TC-POS-011-03 its author and the cashier cannot void it`() {
        val k = corrections()
        val c = k.c
        val admin = signedIn(c.tenant, *ADMIN)
        val admin2 = signedIn(c.tenant, *ADMIN)
        val (session, deposit) = k.closedWithDeposit()
        val own = k.corrected(session, deposit, k.body("FALTANTE", 1_000), by = admin)
        val (session2, deposit2) = k.closedWithDeposit(by = admin2)
        val treasurers = k.corrected(session2, deposit2, k.body("FALTANTE", 1_000))
        val numbers = c.counter("RV")
        k
            .voidCorrection(
                session,
                deposit,
                own,
                by = admin,
            ).expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("CASH_DEPOSIT_CORRECTION"))
        k
            .voidCorrection(
                session2,
                deposit2,
                treasurers,
                by = admin2,
            ).expectError(422, "POS_CORRECTION_SAME_PERSON")
            .andExpect(jsonPath("$.params.role").value("CASHIER"))
        assertEquals(numbers, c.counter("RV"), "no RV number taken")
        // The database refuses both too (the correction's guard).
        val voider = c.idOf(admin)
        val author =
            c.ownerError(
                "UPDATE cash_deposit_correction SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$voider', " +
                    "updated_at = now(), updated_by = '$voider', version = version + 1 WHERE id = '$own'",
            )
        assertTrue(author.orEmpty().contains("whoever recorded a correction cannot void it"), author)
        val cashier = c.idOf(admin2)
        val sameCashier =
            c.ownerError(
                "UPDATE cash_deposit_correction SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$cashier', " +
                    "updated_at = now(), updated_by = '$cashier', version = version + 1 WHERE id = '$treasurers'",
            )
        assertTrue(sameCashier.orEmpty().contains("cashier does not void"), sameCashier)
        k.voidCorrection(session, deposit, own).andExpect(status().isOk)
        k.voidCorrection(session2, deposit2, treasurers).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-011-04 who may void`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val id = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
        k.voidCorrection(session, deposit, id, by = k.till.cashier2, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        k
            .voidCorrection(
                session,
                deposit,
                id,
                by = signedIn(k.c.tenant, CASH_READ),
                version = 1,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.operate"))
        assertEquals("REGISTRADA", k.corrections(session, deposit).single()["status"])
    }

    @Test
    fun `TC-POS-011-05 already voided, two at once`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val done = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
        k.voidCorrection(session, deposit, done).andExpect(status().isOk)
        k
            .voidCorrection(
                session,
                deposit,
                done,
                version = 2,
            ).expectError(409, "POS_CORRECTION_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("ANULADA"))
        repeat(RACES) {
            val live = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
            val answers =
                k.till
                    .concurrently(
                        { k.voidCorrection(session, deposit, live, version = 1) },
                        { k.voidCorrection(session, deposit, live, by = k.reconciler, version = 1) },
                    ).map { it.andReturn().response.status }
            assertTrue(answers.count { it == 200 } == 1 && answers.count { it == 409 || it == 412 } == 1, "$answers")
            val entry = k.entryOf("CASH_DEPOSIT_CORRECTION", live)["id"]
            assertEquals(
                1,
                k.c.query("SELECT 1 FROM journal_entry WHERE reversal_of = ?::uuid", entry.toString()).size,
                "one reversal only",
            )
        }
    }

    @Test
    fun `TC-POS-011-06 the void frees the line`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val b = k.statement(listOf(LocalDate.of(2026, 11, 26) to 100_000L), bank = k.other)
        val line = k.lineId(b, 100_000)
        val id = k.corrected(session, deposit, k.body("OTRA_CUENTA", line = line), by = k.reconciler)
        k.voidCorrection(session, deposit, id).andExpect(status().isOk)
        assertEquals(null, k.liveClaim(line), "the claim released at the void")
        assertEquals(
            "LIBERADA",
            k.c.query("SELECT status FROM bank_statement_line_claim WHERE document_id = ?::uuid", id).single()["status"],
        )
        // The match stays (A1): the month does not close, the line takes no posting until it is removed.
        k.movementFromLine(b, line).expectError(409, "TRE_LINE_STATUS_INVALID").andExpect(jsonPath("$.params.reason").value("MATCHED"))
        k.close(b, 100_000).expectError(409, "TRE_RECONCILIATION_MATCH_VOIDED")
        k.unmatch(b, checkNotNull(k.matchOf(line))).andExpect(status().isOk)
        k.movementFromLine(b, line).andExpect(status().isCreated)
    }

    @Test
    fun `TC-POS-011-07 an overage relied on`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit(50_000)
        val overage = k.corrected(session, deposit, k.body("SOBRANTE", 10_000))
        val moved = k.corrected(session, deposit, k.body("OTRA_CUENTA", 60_000, target = k.other))
        assertEquals(0L, k.credited(session, deposit))
        k
            .voidCorrection(session, deposit, overage)
            .expectError(422, "POS_CORRECTION_ABOVE_DEPOSIT")
            .andExpect(jsonPath("$.params.available").value(0))
            .andExpect(jsonPath("$.params.amount").value(10_000))
            .andExpect(jsonPath("$.params.kind").value("SOBRANTE"))
        k.voidCorrection(session, deposit, moved).andExpect(status().isOk)
        assertEquals(60_000L, k.credited(session, deposit))
        k.voidCorrection(session, deposit, overage).andExpect(status().isOk)
        assertEquals(50_000L, k.credited(session, deposit))
    }

    @Test
    fun `TC-POS-011-08 reconciled, period closed`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val reconciled = k.corrected(session, deposit, k.body("FALTANTE", 10_000))
        val s = k.statement(listOf(LocalDate.of(2026, 11, 26) to -10_000L))
        k
            .match(
                s,
                listOf(k.lineId(s, -10_000)),
                listOf(k.entryOf("CASH_DEPOSIT_CORRECTION", reconciled)["id"]!! to 1),
            ).andExpect(status().isCreated)
        k.close(s, -10_000).andExpect(status().isOk)
        val numbers = k.c.counter("RV")
        k
            .voidCorrection(session, deposit, reconciled, by = k.reconciler)
            .expectError(409, "TRE_ENTRY_RECONCILED")
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(11))
            .andExpect(jsonPath("$.params.statementId").value(s.toString()))
        k
            .voidCorrection(
                session,
                deposit,
                reconciled,
            ).expectError(409, "TRE_ENTRY_RECONCILED")
            .andExpect(jsonPath("$.params.statementId").doesNotExist())
        // Another correction dated in a month closed since.
        val dated = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
        k.c.closePeriod(2026, 11)
        k.voidCorrection(session, deposit, dated).expectError(409, "JRN_PERIOD_CLOSED")
        assertEquals(numbers, k.c.counter("RV"), "no number taken")
    }

    @Test
    fun `TC-POS-011-09 body and versions`() {
        val k = corrections()
        val (session, deposit) = k.closedWithDeposit()
        val id = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
        val path = "/api/v1/cash-sessions/$session/deposits/$deposit/corrections/$id/void"
        val by = k.till.accountant
        assertEquals(
            setOf("reason" to "REQUIRED"),
            by.post(path, "{}", mapOf("If-Match" to "\"1\"")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("reason" to "INVALID_FORMAT"),
            by.post(path, """{"reason":"a\nb"}""", mapOf("If-Match" to "\"1\"")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("reason" to "TOO_LONG"),
            by
                .post(
                    path,
                    """{"reason":"${"x".repeat(501)}"}""",
                    mapOf("If-Match" to "\"1\""),
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertTrue(("foo" to "UNKNOWN_FIELD") in by.post(path, """{"reason":"x","foo":1}""", mapOf("If-Match" to "\"1\"")).fieldErrors())
        by
            .post(
                path,
                """{"reason":"x"}""",
                mapOf("If-Match" to "\"0\""),
            ).expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        by.post(path, """{"reason":"x"}""").expectError(428, "VERSION_REQUIRED")
        assertEquals("REGISTRADA", k.corrections(session, deposit).single()["status"])
    }

    @Test
    fun `TC-POS-011-10 tenant isolation`() {
        val a = corrections()
        val b = corrections()
        val (session, deposit) = a.closedWithDeposit()
        val id = a.corrected(session, deposit, a.body("FALTANTE", 1_000))
        val (sessionB, depositB) = b.closedWithDeposit()
        b.voidCorrection(session, deposit, id, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        b.voidCorrection(sessionB, depositB, id, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("REGISTRADA", a.corrections(session, deposit).single()["status"])
    }

    @Test
    fun `TC-POS-011-11 the database keeps the void`() {
        val k = corrections()
        val c = k.c
        val (session, deposit) = k.closedWithDeposit(50_000)
        val live = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
        val voided = k.corrected(session, deposit, k.body("FALTANTE", 1_000))
        k.voidCorrection(session, deposit, voided).andExpect(status().isOk)
        val user = c.idOf(k.reconciler)

        fun refused(
            sql: String,
            expect: String,
        ) {
            val message = c.ownerError(sql)
            assertTrue(message.orEmpty().contains(expect), "expected «$expect», got: $message")
        }
        refused(
            "UPDATE cash_deposit_correction SET status = 'ANULADA', version = version + 1 WHERE id = '$live'",
            expect = "a void is recorded for its updater",
        )
        refused(
            "UPDATE cash_deposit_correction SET status = 'REGISTRADA', version = version + 1 WHERE id = '$voided'",
            expect = "is not a change",
        )
        // Its entry left POSTED while ANULADA: the agreement at commit.
        refused(
            "UPDATE cash_deposit_correction SET status = 'ANULADA', void_reason = 'x', voided_at = " +
                "now(), voided_by = '$user', updated_at = now(), " +
                "updated_by = '$user', version = version + 1 WHERE id = '$live'",
            expect = "posted while registered and voided once annulled",
        )
        // An overage's void that leaves credited below zero.
        val overage = k.corrected(session, deposit, k.body("SOBRANTE", 5_000))
        k.corrected(session, deposit, k.body("FALTANTE", 53_000))
        refused(
            "UPDATE cash_deposit_correction SET status = 'ANULADA', void_reason = 'x', voided_at = " +
                "now(), voided_by = '$user', updated_at = now(), " +
                "updated_by = '$user', version = version + 1 WHERE id = '$overage'",
            expect = "the void of an overage would leave the deposit crediting",
        )
        // A correction from a line voided but its claim left ACTIVA: the agreement refuses it at commit.
        val (session2, deposit2) = k.closedWithDeposit()
        val line = k.lineId(k.statement(listOf(LocalDate.of(2026, 11, 26) to 100_000L), bank = k.other), 100_000)
        val claimed = k.corrected(session2, deposit2, k.body("OTRA_CUENTA", line = line), by = k.reconciler)
        val voider = c.idOf(k.till.accountant)
        val entry = k.entryOf("CASH_DEPOSIT_CORRECTION", claimed)["id"] as UUID
        val reversal = UUID.randomUUID()
        val message =
            c.ownerError(
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', 'RV', 2026, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, " +
                    "period_id, status, currency, total, line_count, " +
                    "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                    "'RV-2026-${"%06d".format(
                        (c.counter("RV") ?: 0L) + 1,
                    )}', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, " +
                    "line_count, number, id, now(), '$voider', now(), '$voider' FROM journal_entry WHERE id = '$entry'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                    "business_line_id, project_id) SELECT tenant_id, '$reversal', line_no, account_id, " +
                    "credit, debit, branch_id, cost_center_id, " +
                    "business_line_id, project_id FROM journal_entry_line WHERE entry_id = '$entry'",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', updated_by = '$voider', " +
                    "version = version + 1 WHERE id = '$entry'",
                "UPDATE cash_deposit_correction SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$voider', " +
                    "updated_at = now(), updated_by = '$voider', version = version + 1 WHERE id = '$claimed'",
            )
        assertTrue(message.orEmpty().contains("holds the line's claim while registered and releases it once annulled"), message)
        assertEquals("CASH_DEPOSIT_CORRECTION" to UUID.fromString(claimed), k.liveClaim(line))
    }

    private companion object {
        const val RACES = 3
        val ADMIN = CAJERO + arrayOf(CASH_READ, "bank.read")
    }
}
