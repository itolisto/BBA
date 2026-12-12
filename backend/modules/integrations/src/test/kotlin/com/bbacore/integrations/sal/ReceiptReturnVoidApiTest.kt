package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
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
 * UC-SAL-012 (increment 10a-2, BR-SAL-022): the void of a returned cheque's record. The clock is noon of 2026-11-26 in Guatemala; the
 * treasurer records the receipts and their returns, the finance manager voids the returns.
 */
class ReceiptReturnVoidApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun returns(c: SalesCompany): Returns = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    @Test
    fun `TC-SAL-012-02 the void undoes the return`() {
        val c = company()
        val r = returns(c)
        val first = r.sale(1_100_000)
        val second = r.sale(550_000)
        val id = r.cheque(listOf(first to 1_100_000L, second to 300_000L))
        r.returned(id)
        val balance = c.balance()
        val stored = r.returnsOf(id).single()
        val answer =
            r
                .voidReturn(id, reason = "El banco reversó la devolución")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"3\""))
                .andExpect(jsonPath("$.status").value("CONTABILIZADO"))
                .andExpect(jsonPath("$.entry.status").value("POSTED"))
                .andExpect(jsonPath("$.returns.length()").value(1))
                .andExpect(jsonPath("$.returns[0].status").value("ANULADA"))
                .andExpect(jsonPath("$.returns[0].voidReason").value("El banco reversó la devolución"))
                .andExpect(jsonPath("$.returns[0].entry.status").value("VOIDED"))
                .andExpect(jsonPath("$.applications[0].sale.balance").value(0))
                .andExpect(jsonPath("$.applications[1].sale.balance").value(250_000))
        assertNull(answer.read<Any?>("$.return"))
        val entry = r.entryOf("RECEIPT_RETURN", stored["id"]!!)
        assertEquals("VOIDED", entry["status"])
        val reversal = c.query("SELECT id, number, entry_date FROM journal_entry WHERE id = ?", entry["reversed_by"]).single()
        assertTrue((reversal["number"] as String).startsWith("RV-2026-"))
        assertEquals(answer.read<String>("$.returns[0].reversal.number"), reversal["number"])
        assertEquals(entry["entry_date"], reversal["entry_date"], "the reversal on the return's date")
        assertEquals(
            r.linesOf(entry["id"]!!).map { listOf(it[0], it[2], it[1]) + it.drop(3) },
            r.linesOf(reversal["id"]!!),
            "the reversal mirrors the return's entry",
        )
        assertEquals("POSTED", r.entryOf("RECEIPT", id)["status"], "the receipt's own entry posted throughout")
        assertEquals("CONTABILIZADO", r.status(id))
        assertEquals(0L, r.saleBalance(first))
        assertEquals(250_000L, r.saleBalance(second))
        assertEquals(balance - 1_400_000, c.balance())
        val event = auditEvents(c.tenant, "receipt.return_void").single()
        assertEquals("INFO", event.severity)
        assertEquals(UUID.fromString(id), event.entityId)
        for (field in listOf(
            "\"reason\": \"El banco reversó la devolución\"",
            "\"reversal\": \"${reversal["number"]}\"",
            "\"return\": \"${stored["id"]}\"",
            "\"status\": \"CONTABILIZADO\"",
        )) {
            assertTrue(event.after!!.contains(field), "$field in ${event.after}")
        }
        assertTrue(auditEvents(c.tenant, "journal_entry.void").any { it.entityId == entry["id"] })
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-012-03 the return's author cannot void it (E1, E6)`() {
        val c = company()
        val r = returns(c)
        val id = r.cheque(listOf(r.sale(100_000) to 100_000L))
        r.returned(id, by = r.admin)
        r
            .voidReturn(id, by = r.admin)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("RECEIPT_RETURN"))
        r
            .voidReturn(id, by = r.treasurer)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("receipt.void"))
        assertEquals("DEVUELTO", r.status(id))
        // As the owner role, the return's guard refuses voided_by equal to created_by.
        val returnId = r.returnsOf(id).single()["id"]

        fun void(voider: String) =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE receipt_return SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = $voider, " +
                    "updated_at = now(), updated_by = $voider, version = version + 1 WHERE id = '$returnId'",
            )
        val refused = void("created_by")
        assertTrue(refused?.contains("whoever recorded a return cannot void it (BR-APR-007)") == true, refused)
        assertNull(void("'${UUID.randomUUID()}'"), "another person's identical void passes the guard")
        r.voidReturn(id).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", r.status(id))
    }

    @Test
    fun `TC-SAL-012-04 a sale collected again since (E7)`() {
        val c = company()
        val r = returns(c)
        r.sale(500_000) // owed besides, so the customer's balance stays above zero when the forged void below lowers it
        val sale = r.sale(100_000)
        val cheque = r.cheque(listOf(sale to 100_000L))
        r.returned(cheque)
        val transfer = r.desk.recorded(r.desk.body(listOf(sale to 100_000L), form = "TRANSFERENCIA", bank = c.bank))
        r
            .voidReturn(cheque)
            .expectError(422, "SAL_RECEIPT_ABOVE_BALANCE")
            .andExpect(jsonPath("$.params.line").value(1))
            .andExpect(jsonPath("$.params.balance").value(0))
            .andExpect(jsonPath("$.params.amount").value(100_000))
        assertEquals("DEVUELTO", r.status(cheque))
        // The database refuses the same, whoever writes it: the receipt applied again above the sale's balance, at commit.
        val stored = r.returnsOf(cheque).single()
        val voider = UUID.randomUUID()
        val held =
            c.ownerError(
                "SELECT 1 FROM receipt WHERE id = '$cheque' FOR NO KEY UPDATE",
                "UPDATE receipt_return SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$voider', " +
                    "updated_at = now(), updated_by = '$voider', version = version + 1 WHERE id = '${stored["id"]}'",
                "UPDATE receipt SET status = 'CONTABILIZADO', version = version + 1 WHERE id = '$cheque'",
                "SET CONSTRAINTS receipt_check_tg IMMEDIATE",
            )
        assertTrue(held.orEmpty().contains("its posted receipts and abonos apply 200000 of a total of 100000"), held)
        r.desk.void(transfer).andExpect(status().isOk)
        r.voidReturn(cheque).andExpect(status().isOk)
        assertEquals(0L, r.saleBalance(sale))
        assertEquals(
            emptyList<Map<String, Any?>>(),
            c.query(
                "SELECT s.id FROM sale s JOIN receipt_application x ON x.sale_id = s.id JOIN receipt t ON t.id = x.receipt_id " +
                    "WHERE t.status = 'CONTABILIZADO' GROUP BY s.id, s.total HAVING sum(x.amount) > s.total",
            ),
        )
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-012-05 a sale voided since (E8, UC-SAL-011 A4)`() {
        val c = company()
        val r = returns(c)
        val voidable = r.sale(100_000)
        val first = r.cheque(listOf(voidable to 100_000L))
        val pending = r.sale(50_000)
        val second = r.cheque(listOf(pending to 50_000L))
        r.returned(first)
        r.returned(second)
        // A sale whose only receipt is returned has no posted receipt: its void is not refused (UC-SAL-004 E6).
        c.void(voidable, version = c.version(voidable)).andExpect(status().isOk)
        assertEquals("ANULADA", c.query("SELECT status FROM sale WHERE id = ?::uuid", voidable).single()["status"])
        mode(SimulatedMode.UNREACHABLE)
        c.void(pending, version = c.version(pending)).andExpect(status().isOk)
        mode(SimulatedMode.SUCCEED)
        assertEquals("ANULACION_PENDIENTE", c.felStatus(pending))
        r
            .voidReturn(first)
            .expectError(409, "SAL_SALE_NOT_COLLECTABLE")
            .andExpect(jsonPath("$.params.line").value(1))
            .andExpect(jsonPath("$.params.status").value("ANULADA"))
            .andExpect(jsonPath("$.params.felStatus").value("ANULADO"))
        r
            .voidReturn(second)
            .expectError(409, "SAL_SALE_NOT_COLLECTABLE")
            .andExpect(jsonPath("$.params.status").value("EMITIDA"))
            .andExpect(jsonPath("$.params.felStatus").value("ANULACION_PENDIENTE"))
        assertEquals(listOf("REGISTRADA", "REGISTRADA"), listOf(first, second).map { r.returnsOf(it).single()["status"] })
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-012-06 the void frees the line (BR-TRE-016, A1)`() {
        val c = company()
        val r = returns(c)
        val id = r.cheque(listOf(r.sale(1_400_000, date = day(22)) to 1_400_000L), date = day(22))
        val s = r.statement(listOf(day(24) to -1_400_000L))
        val line = r.lineId(s, -1_400_000)
        r.returned(id, r.body(line = line))
        val returnId = r.returnsOf(id).single()["id"] as UUID
        r.voidReturn(id).andExpect(status().isOk)
        assertNull(r.liveClaim(line), "the claim released at the void")
        assertEquals(
            "LIBERADA",
            c.query("SELECT status FROM bank_statement_line_claim WHERE document_id = ?", returnId).single()["status"],
        )
        // The match stays and names the voided entry, so the month does not close until it is removed (UC-TRE-023).
        val match = checkNotNull(r.matchOf(line))
        r.close(s, -1_400_000).expectError(409, "TRE_RECONCILIATION_MATCH_VOIDED")
        r.unmatch(s, match).andExpect(status().isOk)
        r.movementFrom(s, line).andExpect(status().isCreated)
        assertEquals("BANK_MOVEMENT", r.liveClaim(line)?.first)
    }

    @Test
    fun `TC-SAL-012-07 reconciled, period closed (E9, E10)`() {
        val c = company()
        val r = returns(c)
        val reconciled = r.cheque(listOf(r.sale(200_000, date = day(22)) to 200_000L), date = day(22))
        val s = r.statement(listOf(day(23) to 200_000L, day(24) to -200_000L))
        r.match(s, listOf(r.lineId(s, 200_000)), listOf(r.entryOf("RECEIPT", reconciled)["id"]!! to 1)).andExpect(status().isCreated)
        r.returned(reconciled, r.body(line = r.lineId(s, -200_000)))
        r.close(s, 0).andExpect(status().isOk)
        val closed = r.cheque(listOf(r.sale(50_000) to 50_000L))
        r.returned(closed)
        val numbered = c.counter("RV")
        r
            .voidReturn(reconciled)
            .expectError(409, "TRE_ENTRY_RECONCILED")
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(11))
        c.closePeriod(2026, 11)
        r.voidReturn(closed).expectError(409, "JRN_PERIOD_CLOSED")
        assertEquals(numbered, c.counter("RV"), "no number taken")
        assertEquals(listOf("DEVUELTO", "DEVUELTO"), listOf(reconciled, closed).map { r.status(it) })
    }

    @Test
    fun `TC-SAL-012-08 states, two at once (E4)`() {
        val c = company()
        val r = returns(c)
        val sale = r.sale(300_000)
        val posted = r.cheque(listOf(sale to 10_000L))
        val voided = r.cheque(listOf(sale to 10_000L))
        r.desk.void(voided).andExpect(status().isOk)
        r
            .voidReturn(posted)
            .expectError(409, "SAL_RECEIPT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("CONTABILIZADO"))
        r.voidReturn(voided).expectError(409, "SAL_RECEIPT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("ANULADO"))
        val returned = r.cheque(listOf(sale to 100_000L))
        r.returned(returned)
        val version = r.version(returned)
        r.finance
        r.finance2
        val balance = c.balance()
        val answers =
            r.desk.concurrently(
                { r.voidReturn(returned, version = version, by = r.finance) },
                { r.voidReturn(returned, version = version, by = r.finance2) },
            )
        val statuses = answers.map { it.httpStatus() }.sorted()
        assertTrue(statuses == listOf(200, 409) || statuses == listOf(200, 412), "statuses $statuses")
        val reversals = c.query("SELECT 1 FROM journal_entry WHERE reversal_of = ?", r.returnsOf(returned).single()["entry_id"])
        assertEquals(1, reversals.size, "one reversal only")
        assertEquals(balance - 100_000, c.balance(), "customer_balance lowered once")
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-012-09 body and versions (E3, E5)`() {
        val c = company()
        val r = returns(c)
        val id = r.cheque(listOf(r.sale(100_000) to 100_000L))
        r.returned(id)
        val path = "$RECEIPTS/$id/return/void"
        r.finance.post(path, "{}", ifMatch(2)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("reason" to "REQUIRED"), it.fieldErrors())
        }
        r.finance.post(path, """{"reason":"${"x".repeat(501)}"}""", ifMatch(2)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("reason" to "TOO_LONG"), it.fieldErrors())
        }
        r.finance.post(path, """{"reason":"Error","status":"ANULADA"}""", ifMatch(2)).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("status" to "UNKNOWN_FIELD"), it.fieldErrors())
        }
        r.voidReturn(id, version = 1).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(2))
        r.voidReturn(id, version = null).expectError(428, "VERSION_REQUIRED")
        assertEquals("DEVUELTO", r.status(id))
        assertEquals("REGISTRADA", r.returnsOf(id).single()["status"])
    }

    @Test
    fun `TC-SAL-012-10 tenant isolation`() {
        val a = company()
        val b = company()
        val ra = returns(a)
        val rb = returns(b)
        val id = ra.cheque(listOf(ra.sale(100_000) to 100_000L))
        ra.returned(id)
        rb.voidReturn(id, version = 2).expectError(404, "RESOURCE_NOT_FOUND")
        // Under forced RLS the application role of each tenant sees its own returns only.
        assertEquals(1L, a.appCount("SELECT count(*) FROM receipt_return"))
        assertEquals(0L, b.appCount("SELECT count(*) FROM receipt_return"))
        assertEquals(0L, b.appCount("SELECT count(*) FROM receipt_return WHERE receipt_id = '$id'"))
        assertEquals("DEVUELTO", ra.status(id))
        assertEquals("REGISTRADA", ra.returnsOf(id).single()["status"])
    }

    @Test
    fun `TC-SAL-012-12 returned again (A2)`() {
        val c = company()
        val r = returns(c)
        val id = r.cheque(listOf(r.sale(100_000) to 100_000L))
        r.returned(id)
        r.voidReturn(id).andExpect(status().isOk)
        r.returned(id, r.body(reason = "Devuelto otra vez"))
        val page =
            r.treasurer
                .get("$RECEIPTS/$id")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("DEVUELTO"))
                .andExpect(jsonPath("$.return.reason").value("Devuelto otra vez"))
                .andExpect(jsonPath("$.returns.length()").value(2))
                .andExpect(jsonPath("$.returns[0].status").value("REGISTRADA"))
                .andExpect(jsonPath("$.returns[1].status").value("ANULADA"))
        assertTrue(page.read<String>("$.returns[1].reversal.number").startsWith("RV-2026-"))
        // One live return at a time: as the owner role a second live one is refused, by the guard and by the index under it.
        val live = r.returnsOf(id).last()
        val second =
            "INSERT INTO receipt_return (id, tenant_id, receipt_id, return_date, amount, credit_account_id, reason, entry_id, " +
                "created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$id', '${c.today()}', 100000, " +
                "'${live["credit_account_id"]}', 'x', " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}')"
        val guarded = c.ownerError(second)
        assertTrue(guarded.orEmpty().contains("only a posted cheque receipt is returned"), guarded)
        val indexed = c.ownerError("ALTER TABLE receipt_return DISABLE TRIGGER receipt_return_guard_tg", second)
        assertTrue(indexed.orEmpty().contains("receipt_return_live_key"), indexed)
        assertEquals(2, r.returnsOf(id).size)
    }
}
