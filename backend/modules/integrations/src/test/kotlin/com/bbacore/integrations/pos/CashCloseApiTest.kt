package com.bbacore.integrations.pos

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.sal.Codes
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.httpStatus
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-POS-005: closing a cash session, its difference and its entry; and the voids of what a session counted (BR-POS-005). */
class CashCloseApiTest : SaleTestBase() {
    private fun SalesCompany.closeEntry(session: String) =
        query("SELECT * FROM journal_entry WHERE document_id = ?::uuid AND document_type = 'CASH_SESSION'", session).singleOrNull()

    private fun SalesCompany.status(session: String) =
        query("SELECT status FROM cash_session WHERE id = ?::uuid", session).single()["status"] as String

    @Test
    fun `TC-POS-005-02 a balanced close`() {
        val c = company()
        val t = till(c)
        val id = t.opened(float = 50_000)
        t.sold(20_000)
        t.deposited(id, 10_000) // the float is not deposited (M1 (a) of the fix round)
        val answer =
            t
                .close(id, counted = 60_000, expected = 60_000)
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("CERRADA", answer.read("$.status"))
        assertEquals(50_000, answer.read<Number>("$.openingFloat").toInt())
        assertEquals(20_000, answer.read<Number>("$.cashSales").toInt())
        assertEquals(10_000, answer.read<Number>("$.deposits").toInt())
        assertEquals(60_000, answer.read<Number>("$.expectedCash").toInt())
        assertEquals(0, answer.read<Number>("$.difference").toInt())
        assertNull(answer.read<Any?>("$.closeEntry"))
        // A closed session still deposits what remains, the count above the float (UC-POS-004 A3).
        assertEquals(10_000, answer.read<Number>("$.toDeposit").toInt())
        assertEquals(1, answer.read<List<Any>>("$.depositAccounts").size)
        val event = auditEvents(c.tenant, "cash_session.close").single()
        assertEquals("INFO", event.severity)
        assertTrue(event.after!!.contains("\"expectedCash\": 60000") && event.after!!.contains("\"difference\": 0"), event.after)
        assertNull(c.closeEntry(id), "no system account read: CASH_DIFFERENCE is unnamed in this company")
    }

    @Test
    fun `TC-POS-005-03 a shortage and an overage post`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val short = t.opened(float = 40_000)
        val over = t.opened(t.cashier2, float = 40_000)
        val year = c.today().year
        val first = t.close(short, counted = 35_000, notes = "Faltante").andExpect(status().isOk)
        assertEquals(-5_000, first.read<Number>("$.difference").toInt())
        val eg = c.closeEntry(short)!!
        assertEquals("EG", eg["type"])
        assertEquals("MAIN", eg["document_purpose"])
        assertEquals(first.read<String>("$.number"), eg["reference"])
        assertTrue((eg["number"] as String).startsWith("EG-$year-"))
        assertEquals(
            listOf(Triple(Codes.CASH, 0L, 5_000L), Triple(PosDesk.DIFFERENCE, 5_000L, 0L)),
            c.entryLines(eg["id"]).map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        assertTrue(c.entryLines(eg["id"]).all { it["branch_id"] == c.b1 })
        // BR-POS-013 (slice 15b stage 4): a shortage within the limit is the company's.
        assertEquals("COMPANY", first.read("$.shortageBearer"))
        // An overage credits CASH_OVERAGE, which the close requires (E6) and the shortage did not read.
        t
            .close(over, counted = 41_000, notes = "Sobrante", by = t.cashier2)
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CASH_OVERAGE"))
        c.role("CASH_OVERAGE", PosDesk.OVERAGE)
        val second = t.close(over, counted = 41_000, notes = "Sobrante", by = t.cashier2).andExpect(status().isOk)
        assertEquals(1_000, second.read<Number>("$.difference").toInt())
        assertNull(second.read<Any?>("$.shortageBearer"))
        val inEntry = c.closeEntry(over)!!
        assertEquals("IN", inEntry["type"])
        assertEquals(
            listOf(Triple(Codes.CASH, 1_000L, 0L), Triple(PosDesk.OVERAGE, 0L, 1_000L)),
            c.entryLines(inEntry["id"]).map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        assertEquals(listOf("CRITICAL", "CRITICAL"), auditEvents(c.tenant, "cash_session.close").map { it.severity })
        assertTrue(auditEvents(c.tenant, "cash_session.close").first().after!!.contains("\"shortageBearer\": \"COMPANY\""))
    }

    @Test
    fun `TC-POS-005-04 the expected cash changed`() {
        val c = company()
        val t = till(c)
        val id = t.opened(float = 40_000)
        t.sold(1_000) // in another tab, after the page read 40 000
        t
            .close(
                id,
                counted = 40_000,
                expected = 40_000,
            ).expectError(409, "POS_EXPECTED_CHANGED")
            .andExpect(jsonPath("$.params.expected").value(41_000))
        assertEquals("ABIERTA", c.status(id))
        t.close(id, counted = 41_000, expected = 41_000).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-005-05 held while a sale is pending`() {
        val c = company()
        val t = till(c)
        val id = t.opened()
        mode(SimulatedMode.UNREACHABLE)
        val pending = t.sold(10_000)
        mode(SimulatedMode.SUCCEED)
        assertEquals("PENDIENTE", c.felStatus(pending))
        t.close(id, counted = 10_000).expectError(409, "POS_SALES_PENDING_CERTIFICATION").andExpect(jsonPath("$.params.count").value(1))
        assertEquals(1, t.session(id).read<Number>("$.pendingCertification").toInt())
        runWorkerFor(c)
        assertEquals("CERTIFICADO", c.felStatus(pending))
        t.close(id, counted = 10_000).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-005-06 the difference account is missing, its dimensions`() {
        val c = company()
        val t = till(c)
        val id = t.opened(float = 40_000)
        c.role("CASH_DIFFERENCE", null)
        t
            .close(id, counted = 39_000, notes = "Faltante")
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CASH_DIFFERENCE"))
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE code = '${PosDesk.DIFFERENCE}'")
        t
            .close(
                id,
                counted = 39_000,
                notes = "Faltante",
            ).expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .andExpect(jsonPath("$.params.line").value(2))
        val inactive = TestDimensions.costCenter(c.tenant, "98", active = false)
        assertEquals(
            setOf("costCenterId" to "REFERENCE_INACTIVE"),
            t
                .close(id, counted = 39_000, notes = "Faltante", extra = """"costCenterId":"$inactive"""")
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertNull(c.counter("EG"), "the refusals took no number")
        t.close(id, counted = 39_000, notes = "Faltante", extra = """"costCenterId":"${c.cc}"""").andExpect(status().isOk)
        val lines = c.entryLines(c.closeEntry(id)!!["id"])
        assertTrue(lines.all { it["branch_id"] == c.b1 && it["cost_center_id"] == c.cc })
        // A session closed at its expected cash while the role is unnamed.
        c.role("CASH_DIFFERENCE", null)
        val other = t.opened(t.cashier2, float = 5_000)
        t.close(other, counted = 5_000, by = t.cashier2).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-005-07 body, notes, versions, key`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val id = t.opened(float = 10_000)

        fun post(
            body: String,
            headers: Map<String, String> = ifMatch(1) + key(),
        ) = t.cashier.post("/api/v1/cash-sessions/$id/close", body, headers)

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = post(body).expectError(400, "VALIDATION_FAILED").also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused("""{"expectedCash":10000}""", "countedCash" to "REQUIRED")
        refused("""{"countedCash":-1,"expectedCash":10000}""", "countedCash" to "OUT_OF_RANGE")
        refused("""{"countedCash":9000,"expectedCash":10000}""", "notes" to "REQUIRED")
        refused("""{"countedCash":9000,"expectedCash":10000,"notes":"${"n".repeat(501)}"}""", "notes" to "TOO_LONG")
        refused("""{"countedCash":10000,"expectedCash":10000,"difference":0}""", "difference" to "UNKNOWN_FIELD")
        post("""{"countedCash":10000,"expectedCash":10000}""", ifMatch(0) + key())
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        post("""{"countedCash":10000,"expectedCash":10000}""", key()).expectError(428, "VERSION_REQUIRED")
        post("""{"countedCash":10000,"expectedCash":10000}""", ifMatch(1))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"))
        val k = key()
        post("""{"countedCash":9500,"expectedCash":10000,"notes":"Faltante"}""", ifMatch(1) + k).andExpect(status().isOk)
        post("""{"countedCash":9500,"expectedCash":10000,"notes":"Faltante"}""", ifMatch(1) + k).andExpect(status().isOk)
        assertEquals(1L, c.query("SELECT count(*) AS n FROM journal_entry WHERE document_type = 'CASH_SESSION'").single()["n"])
        assertEquals(1, auditEvents(c.tenant, "cash_session.close").size)
    }

    @Test
    fun `TC-POS-005-08 a counted document voided while open`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        c.role("CASH_OVERAGE", PosDesk.OVERAGE) // slice 15b stage 4: the overage's role (BR-POS-013)
        val credit = t.creditSale(100_000)
        val id = t.opened()
        val ten = t.sold(10_000)
        t.sold(20_000)
        val receipt = t.received(credit, 5_000)
        mode(SimulatedMode.REJECT)
        val rejected = t.sale(15_000).andExpect(status().isCreated).read<String>("$.id")
        mode(SimulatedMode.SUCCEED)
        assertEquals("RECHAZADO", c.felStatus(rejected))
        assertEquals(35_000L, t.expected(id), "the rejected sale is not counted")
        t.deposited(id, 30_000)
        c.void(ten, by = t.finance).andExpect(status().isOk)
        val version = t.finance.get("/api/v1/receipts/$receipt").read<Number>("$.version")
        t.finance.post("/api/v1/receipts/$receipt/void", """{"reason":"Cliente equivocado"}""", ifMatch(version)).andExpect(status().isOk)
        assertEquals(-10_000L, t.expected(id), "20 000 less the 30 000 deposited (BR-POS-005)")
        val closed = t.close(id, counted = 0, notes = "Devolución pagada desde fuera de la caja").andExpect(status().isOk)
        assertEquals(10_000, closed.read<Number>("$.difference").toInt())
        assertEquals("IN", c.closeEntry(id)!!["type"])
    }

    @Test
    fun `TC-POS-005-09 a counted document voided after the close`() {
        val c = company()
        val t = till(c)
        // A cashier who may also void sales (as ADMIN), so the refusal is the author's, not the permission's.
        val boss = signedIn(c.tenant, "cash.operate", "cash.read", "sale.create", "sale.read", "sale.void")
        val id = t.opened(boss)
        val sale = t.sold(10_000, by = boss)
        val closed = t.close(id, counted = 10_000, by = boss).andExpect(status().isOk)
        val before = c.query("SELECT version, cash_sales, expected_cash FROM cash_session WHERE id = ?::uuid", id).single()
        c.void(sale, by = boss).expectError(422, "JRN_VOID_BY_AUTHOR")
        c.void(sale, by = t.finance).andExpect(status().isOk)
        assertEquals(before, c.query("SELECT version, cash_sales, expected_cash FROM cash_session WHERE id = ?::uuid", id).single())
        assertNull(c.closeEntry(id))
        assertEquals(closed.read<Number>("$.cashSales"), t.session(id).read<Number>("$.cashSales"))
        assertEquals(listOf(true), t.session(id).read<List<Boolean>>("$.sales[*].voidedAfterClose"))
        val reversal = c.entries(sale).single { it["document_purpose"] == "MAIN" }["reversed_by"]
        val lines = c.entryLines(reversal)
        assertEquals(Triple(Codes.CASH, 0L, 10_000L), lines.first().let { Triple(it["code"], it["debit"], it["credit"]) })
    }

    @Test
    fun `TC-POS-005-10 not the cashier's, closed, tenant isolation, no permission`() {
        val a = company()
        val b = company()
        val t = till(a)
        val u = till(b)
        val id = t.opened()
        t.close(id, counted = 0, by = t.cashier2).expectError(404, "RESOURCE_NOT_FOUND")
        t.close(id, counted = 0, by = t.accountant).expectError(403, "POS_SESSION_NOT_OWN")
        t.close(id, counted = 0, by = u.cashier).expectError(404, "RESOURCE_NOT_FOUND")
        t
            .close(
                id,
                counted = 0,
                by = t.auditor,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.operate"))
        val race =
            t.concurrently(
                { t.close(id, counted = 0, expected = 0, version = 1) },
                { t.close(id, counted = 0, expected = 0, version = 1) },
            )
        assertEquals(200, race.minOf { it.httpStatus() })
        assertTrue(race.maxOf { it.httpStatus() } in setOf(409, 412))
        t
            .close(
                id,
                counted = 0,
                expected = 0,
                version = 2,
            ).expectError(409, "POS_SESSION_NOT_OPEN")
            .andExpect(jsonPath("$.params.status").value("CERRADA"))
        assertEquals(1, auditEvents(a.tenant, "cash_session.close").size)
    }

    @Test
    fun `TC-POS-005-11 the journal does not void the close's entry`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val id = t.opened(float = 10_000)
        t.close(id, counted = 9_000, notes = "Faltante").andExpect(status().isOk)
        val entry = c.closeEntry(id)!!["id"]
        val journal = signedIn(c.tenant, "journal.read", "journal.void")
        val read = journal.get("/api/v1/journal-entries/$entry").andExpect(status().isOk)
        assertEquals("CASH_SESSION", read.read("$.document.type"))
        journal
            .post("/api/v1/journal-entries/$entry/void", """{"reason":"Prueba"}""", ifMatch(read.read<Number>("$.version")))
            .expectError(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
            .andExpect(jsonPath("$.params.documentType").value("CASH_SESSION"))
        assertEquals("POSTED", c.closeEntry(id)!!["status"])
    }

    @Test
    fun `TC-POS-005-12 the database keeps the session`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val open = t.opened(float = 10_000)
        t.sold(5_000)
        val credit = t.creditSale(10_000)
        val receipt = t.received(credit, 1_000)
        val closed = t.opened(t.cashier, branch = c.b2, float = 1_000)
        t.close(closed, counted = 1_000).andExpect(status().isOk)
        val cashier = c.idOf(t.cashier)

        fun refused(
            vararg sql: String,
            expect: String? = null,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, sql.joinToString("; "))
            expect?.let { assertTrue(message!!.contains(it), "'$it' in $message") }
        }

        fun closing(
            sets: Map<String, String>,
            id: String = open,
        ): String {
            val columns =
                linkedMapOf(
                    "status" to "'CERRADA'",
                    "cash_sales" to "5000",
                    "cash_receipts" to "1000",
                    "card_sales" to "0",
                    "deposits" to "0",
                    "expected_cash" to "16000",
                    "counted_cash" to "16000",
                    "difference" to "0",
                    "closed_at" to "now()",
                    "closed_by" to "cashier_id",
                    "close_date" to "opening_date",
                    "version" to "version + 1",
                ) + sets
            return "UPDATE cash_session SET ${columns.entries.joinToString(", ") { "${it.key} = ${it.value}" }} WHERE id = '$id'"
        }
        // A second open session of the cashier at the branch; a session inserted CERRADA.
        refused(
            "INSERT INTO cash_session (id, tenant_id, number, branch_id, terminal_id, cashier_id, opening_date, opened_at, " +
                "opening_float, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'CAJ-${c.today().year}-900001', '${c.b1}', " +
                "'${c.newTerminal(c.b1)}', '$cashier', '${c.today()}', now(), 0, '$cashier')",
            expect = "cash_session_open_key",
        )
        refused(
            "INSERT INTO cash_session (id, tenant_id, number, branch_id, cashier_id, opening_date, opened_at, opening_float, status, " +
                "created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'CAJ-${c.today().year}-900002', '${c.b2}', '$cashier', " +
                "'${c.today()}', now(), 0, 'CERRADA', '$cashier')",
        )
        // Closes that break the figures, the formula, the notes, the entry or the closer.
        refused(
            closing(mapOf("cash_sales" to "4000", "expected_cash" to "15000", "counted_cash" to "15000")),
            expect = "freezes the totals",
        )
        refused(closing(mapOf("expected_cash" to "16001")))
        refused(closing(mapOf("difference" to "1")))
        refused(
            closing(
                mapOf(
                    "counted_cash" to "15000",
                    "difference" to "-1000",
                    "shortage_bearer" to "'COMPANY'",
                    "close_entry_id" to "(SELECT entry_id FROM sale LIMIT 1)",
                ),
            ),
            expect = "cash_session_notes_ck",
        )
        refused(
            closing(mapOf("counted_cash" to "15000", "difference" to "-1000", "close_notes" to "'x'", "shortage_bearer" to "'COMPANY'")),
            expect = "cash_session_entry_ck",
        )
        refused(closing(mapOf("close_entry_id" to "(SELECT entry_id FROM sale LIMIT 1)")), expect = "cash_session_entry_ck")
        refused(closing(mapOf("closed_by" to "'${UUID.randomUUID()}'")), expect = "(BR-POS-008)")
        // A close naming an entry that is not its own (a sale's), refused at commit by the agreement check.
        refused(
            closing(
                mapOf(
                    "counted_cash" to "15000",
                    "difference" to "-1000",
                    "close_notes" to "'x'",
                    "shortage_bearer" to "'COMPANY'",
                    "close_entry_id" to "(SELECT entry_id FROM sale ORDER BY created_at LIMIT 1)",
                ),
            ),
            expect = "its close entry must be its own",
        )
        // An entry inserted naming a session that does not name it back (the journal's side).
        refused(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'EG' AND year = ${c.today().year}",
            "INSERT INTO number_sequence (tenant_id, type, year, last_value) SELECT '${c.tenant}', 'EG', ${c.today().year}, 1 " +
                "WHERE NOT EXISTS (SELECT 1 FROM number_sequence WHERE type = 'EG' AND year = ${c.today().year})",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose) SELECT " +
                "'${UUID.randomUUID()}', '${c.tenant}', 'EG-${c.today().year}-' || lpad(last_value::text, 6, '0'), 'EG', 'SALES', " +
                "'${c.today()}', (SELECT id FROM accounting_period WHERE year = ${c.today().year} AND month = ${c.today().monthValue}), " +
                "'POSTED', 'GTQ', 1000, 2, 'X', now(), '$cashier', now(), '$cashier', 'CASH_SESSION', '$open', 'MAIN' " +
                "FROM number_sequence WHERE type = 'EG' AND year = ${c.today().year}",
            expect = "that session's close entry",
        )
        // A close with a sale still pending certification (UC-POS-005 E5 in the database too; db-reviewer 2026-11-26, W5).
        mode(SimulatedMode.UNREACHABLE)
        val pending = t.opened(t.cashier2)
        t.sold(2_000, by = t.cashier2)
        mode(SimulatedMode.SUCCEED)
        refused(
            closing(
                mapOf("cash_sales" to "2000", "cash_receipts" to "0", "expected_cash" to "2000", "counted_cash" to "2000"),
                id = pending,
            ),
            expect = "pending certification",
        )
        // A close with its entry written by hand, for one fault each, refused at commit by the close entry's check.
        val year = c.today().year

        fun forgedClose(
            type: String,
            line2: String,
        ): Array<String> {
            val forgedEntry = UUID.randomUUID()
            return arrayOf(
                if (c.counter(type) == null) {
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', '$type', $year, 1)"
                } else {
                    "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = '$type' AND year = $year"
                },
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) " +
                    "SELECT '$forgedEntry', '${c.tenant}', '$type-$year-' || lpad(last_value::text, 6, '0'), '$type', 'SALES', " +
                    "'${c.today()}', (SELECT id FROM accounting_period WHERE year = $year AND month = ${c.today().monthValue}), " +
                    "'POSTED', 'GTQ', 1000, 2, (SELECT number FROM cash_session WHERE id = '$open'), now(), '$cashier', now(), " +
                    "'$cashier', 'CASH_SESSION', '$open', 'MAIN' FROM number_sequence WHERE type = '$type' AND year = $year",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) VALUES " +
                    "('${c.tenant}', '$forgedEntry', 1, '${c.account(Codes.CASH)}', 0, 1000, '${c.b1}'), " +
                    "('${c.tenant}', '$forgedEntry', 2, '${c.account(line2)}', 1000, 0, '${c.b1}')",
                closing(
                    mapOf(
                        "counted_cash" to "15000",
                        "difference" to "-1000",
                        "close_notes" to "'x'",
                        "shortage_bearer" to "'COMPANY'",
                        "close_entry_id" to "'$forgedEntry'",
                    ),
                ),
            )
        }
        // An entry of the wrong type for the difference's sign (an overage's IN for a shortage).
        refused(*forgedClose("IN", PosDesk.DIFFERENCE), expect = "the difference's sign")
        // Line 2 on another account than the CASH_DIFFERENCE role's.
        refused(*forgedClose("EG", Codes.SALES), expect = "line 1 and the CASH_DIFFERENCE account on line 2")
        // Checked against unnamed roles (db-reviewer 2026-11-26, B1): with CASH_DIFFERENCE unnamed, any account is refused.
        c.role("CASH_DIFFERENCE", null)
        refused(*forgedClose("EG", Codes.SALES), expect = "two different accounts")
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        // The close entry voided alone by SQL is refused (the journal's own guard answers first: a void needs its reversal).
        val shortage = t.opened(t.accountant, branch = c.b2, float = 1_000)
        t.close(shortage, counted = 500, notes = "Faltante", by = t.accountant).andExpect(status().isOk)
        refused(
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', version = version + 1 " +
                "WHERE id = (SELECT close_entry_id FROM cash_session WHERE id = '$shortage')",
        )
        // A close that changes a column other than its own.
        refused(closing(mapOf("branch_id" to "'${c.b2}'")), expect = "a close changes only its own columns")
        // A closed session changed or reopened; a delete.
        refused("UPDATE cash_session SET close_notes = 'otra', version = version + 1 WHERE id = '$closed'", expect = "BR-POS-001")
        refused(
            "UPDATE cash_session SET status = 'ABIERTA', version = version + 1 WHERE id = '$closed'",
            expect = "BR-POS-001",
        )
        refused("DELETE FROM cash_session WHERE id = '$open'")
        // A sale or a receipt inserted into the closed session.
        val sale = t.sold(1_000)
        val message =
            c.ownerError(
                "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, " +
                    "receiver_id_kind, receiver_name, sale_date, due_date, stock_date, " +
                    "branch_id, condition, received_in, cash_session_id, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, " +
                    "total, base_total, vat_total, goods_base, services_base, line_count, entry_id, created_by) SELECT " +
                    "'${UUID.randomUUID()}', tenant_id, 'VTA-${c.today().year}-990001', customer_id, receiver_nit, " +
                    "receiver_id_kind, receiver_name, " +
                    "sale_date, due_date, stock_date, '${c.b2}', condition, received_in, '$closed', debit_account_id, vat_exempt, " +
                    "vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base, services_base, line_count, " +
                    "'${UUID.randomUUID()}', created_by FROM sale WHERE id = '$sale'",
            )
        assertTrue(message!!.contains("BR-POS-004"), message)
        val receiptMessage =
            c.ownerError(
                "INSERT INTO receipt (id, tenant_id, number, customer_id, receipt_date, form, debit_account_id, amount, " +
                    "application_count, entry_id, cash_session_id, created_by) SELECT '${UUID.randomUUID()}', tenant_id, " +
                    "'REC-${c.today().year}-990001', " +
                    "customer_id, receipt_date, form, debit_account_id, amount, application_count, '${UUID.randomUUID()}', '$closed', " +
                    "created_by FROM receipt WHERE id = '$receipt'",
            )
        assertTrue(receiptMessage!!.contains("BR-POS-004"), receiptMessage)
        assertEquals("ABIERTA", c.status(open))
    }

    @Test
    fun `TC-POS-005-13 at once - sales, receipts, voids, a deposit and the close`() {
        val c = company()
        val t = till(c)
        val credit = t.creditSale(100_000)
        // A cash sale and the close at once.
        val first = t.opened(float = 10_000)
        run {
            val race = t.concurrently({ t.sale(1_000) }, { t.close(first, counted = 10_000, expected = 10_000, version = 1) })
            val (sale, close) = race.map { it.httpStatus() }
            assertTrue(
                (sale == 201 && close == 409) || (close == 200 && sale == 409),
                "sale $sale, close $close: ${race[1].andReturn().response.contentAsString}",
            )
        }
        // A sale's void reversal and a deposit of the whole expected cash at once.
        val second = t.opened(t.cashier2, float = 0)
        val sold = t.sold(20_000, by = t.cashier2)
        run {
            val race = t.concurrently({ c.void(sold, by = t.finance) }, { t.deposit(second, 20_000, by = t.cashier2) })
            val (void, deposit) = race.map { it.httpStatus() }
            assertEquals(200, void)
            assertTrue(deposit == 201 || deposit == 422, "deposit $deposit")
        }
        // A cash receipt and the close at once.
        val third = t.opened(t.accountant, float = 0)
        run {
            val race =
                t.concurrently({
                    t.receipt(credit, 1_000, by = t.accountant)
                }, { t.close(third, counted = 0, expected = 0, version = 1, by = t.accountant) })
            val (receipt, close) = race.map { it.httpStatus() }
            assertTrue((receipt == 201 && close == 409) || (close == 200 && receipt == 409), "receipt $receipt, close $close")
        }
        // The database's half (cash_session_document_lock): annulling a counted receipt waits for a holder of its session FOR NO KEY
        // UPDATE (a deposit or a close), whoever writes it; with a short lock_timeout the wait ends in 55P03.
        val till = t.opened(t.treasurer)
        val counted = t.receipt(credit, 500, by = t.treasurer).andExpect(status().isCreated).read<String>("$.id")
        PostgresTestContainer.ownerConnection().use { holder ->
            holder.autoCommit = false
            holder.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, c.tenant.toString())
                it.execute()
            }
            holder.createStatement().use { it.execute("SELECT id FROM cash_session WHERE id = '$till' FOR NO KEY UPDATE") }
            try {
                PostgresTestContainer.ownerConnection().use { writer ->
                    writer.autoCommit = false
                    try {
                        writer.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                            it.setString(1, c.tenant.toString())
                            it.execute()
                        }
                        writer.createStatement().use { it.execute("SET LOCAL lock_timeout = '300ms'") }
                        val state =
                            runCatching {
                                writer.createStatement().use {
                                    it.execute(
                                        "UPDATE receipt SET status = 'ANULADO', void_reason = 'x', voided_at = now(), " +
                                            "voided_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$counted'",
                                    )
                                }
                            }.exceptionOrNull()?.let { (it as java.sql.SQLException).sqlState }
                        assertEquals("55P03", state, "the annulment waits for the session")
                    } finally {
                        writer.rollback()
                    }
                }
            } finally {
                holder.rollback()
            }
        }
        // Two cash sales of one cashier in two tabs: both pass.
        val fourth = t.opened(t.cashier, branch = c.b2)
        val race = t.concurrently({ t.sale(1_000, branch = c.b2) }, { t.sale(2_000, branch = c.b2) })
        assertEquals(listOf(201, 201), race.map { it.httpStatus() })
        assertEquals(3_000L, t.expected(fourth))
        // After each round the figures equal the live documents.
        listOf(first, second, third, fourth).forEach { id ->
            val totals = c.query("SELECT * FROM cash_session_totals(?, ?::uuid)", c.tenant, id).single()
            val row = c.query("SELECT status, cash_sales, cash_receipts, deposits FROM cash_session WHERE id = ?::uuid", id).single()
            if (row["status"] == "CERRADA") {
                assertEquals(totals["cash_sales"], row["cash_sales"])
                assertEquals(totals["cash_receipts"], row["cash_receipts"])
                assertEquals(totals["deposits"], row["deposits"])
            }
        }
    }

    @Test
    fun `TC-POS-005-15 a pending cancellation holds the close`() {
        val c = company()
        val t = till(c)
        val id = t.opened()
        t.sold(30_000)
        val voided = t.sold(10_000)
        mode(SimulatedMode.UNREACHABLE)
        c.void(voided).andExpect(status().isOk).also { assertEquals("ANULACION_PENDIENTE", it.read<String>("$.felStatus")) }
        mode(SimulatedMode.SUCCEED)
        t.close(id, counted = 40_000).expectError(409, "POS_SALES_PENDING_CERTIFICATION").andExpect(jsonPath("$.params.count").value(1))
        assertEquals(1, t.session(id).read<Number>("$.pendingCertification").toInt())
        // As the owner, the guard refuses the close while the sale's cancellation is pending.
        val message =
            c.ownerError(
                "UPDATE cash_session SET status = 'CERRADA', cash_sales = 40000, cash_receipts = 0, card_sales = 0, deposits = 0, " +
                    "expected_cash = 40000, counted_cash = 40000, difference = 0, closed_at = now(), closed_by = cashier_id, " +
                    "close_date = opening_date, version = version + 1 WHERE id = '$id'",
            )
        assertTrue(message!!.contains("pending certification or cancellation"), message)
        runWorkerFor(c)
        assertEquals("ANULADO", c.felStatus(voided))
        t.close(id, counted = 30_000).andExpect(status().isOk).also { assertEquals(30_000, it.read<Number>("$.cashSales").toInt()) }
    }

    @Test
    fun `TC-POS-005-18 the database keeps the shortage's bearer and the difference's account`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        c.role("CASH_OVERAGE", PosDesk.OVERAGE)
        c.role("CASH_SHORTAGE_RECEIVABLE", PosDesk.SHORTAGE)
        val over = t.opened(float = 10_000)
        val short = t.opened(t.cashier2, float = 10_000)

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, sql.joinToString("; "))
            assertTrue(message!!.contains(expect), "'$expect' in $message")
        }

        // A close by SQL of a session with no document, on a float of 10 000, counted [counted].
        fun closing(
            id: String,
            counted: Long,
            bearer: String?,
            entry: UUID?,
        ) = "UPDATE cash_session SET status = 'CERRADA', cash_sales = 0, cash_receipts = 0, card_sales = 0, deposits = 0, " +
            "expected_cash = 10000, counted_cash = $counted, difference = $counted - 10000, " +
            "close_notes = ${if (counted == 10_000L) "NULL" else "'x'"}, closed_at = now(), closed_by = cashier_id, " +
            "close_date = opening_date, close_entry_id = ${entry?.let { "'$it'" } ?: "NULL"}, " +
            "shortage_bearer = ${bearer?.let { "'$it'" } ?: "NULL"}, version = version + 1 WHERE id = '$id'"

        fun closed(
            id: String,
            counted: Long,
            bearer: String?,
            line2: String,
        ): Array<String> {
            val shortage = counted < 10_000
            val (entry, sql) =
                c.forgedCloseEntry(id, if (shortage) "EG" else "IN", kotlin.math.abs(counted - 10_000), line2, shortage)
            return sql + closing(id, counted, bearer, entry)
        }
        // BR-POS-013 (D4): a shortage closed within the limit is the company's, never the cashier's nor no one's.
        refused(*closed(short, 9_000, "CASHIER", PosDesk.SHORTAGE), expect = "borne by the company (BR-POS-013)")
        refused(*closed(short, 9_000, null, PosDesk.DIFFERENCE), expect = "borne by the company (BR-POS-013)")
        // No bearer on an overage or a balanced close.
        refused(*closed(over, 10_500, "COMPANY", PosDesk.OVERAGE), expect = "cash_session_shortage_bearer_ck")
        refused(closing(over, 10_000, "COMPANY", null), expect = "cash_session_shortage_bearer_ck")
        // Line 2 on the account of the difference's role: CASH_OVERAGE for an overage, CASH_DIFFERENCE for the company's shortage.
        refused(*closed(over, 10_500, null, PosDesk.DIFFERENCE), expect = "the CASH_OVERAGE account on line 2")
        refused(*closed(short, 9_000, "COMPANY", PosDesk.SHORTAGE), expect = "the CASH_DIFFERENCE account on line 2")
        // Checked against an unnamed role: with CASH_OVERAGE unnamed, any account is refused.
        c.role("CASH_OVERAGE", null)
        refused(*closed(over, 10_500, null, PosDesk.OVERAGE), expect = "needs the CASH and CASH_OVERAGE roles")
        c.role("CASH_OVERAGE", PosDesk.OVERAGE)
        // The controls: each close as the application writes it passes.
        assertNull(c.ownerError(*closed(over, 10_500, null, PosDesk.OVERAGE)))
        assertNull(c.ownerError(*closed(short, 9_000, "COMPANY", PosDesk.DIFFERENCE)))
        assertEquals("COMPANY", c.query("SELECT shortage_bearer FROM cash_session WHERE id = ?::uuid", short).single()["shortage_bearer"])
        // A closed session's bearer never changes.
        refused(
            "UPDATE cash_session SET shortage_bearer = 'CASHIER', version = version + 1 WHERE id = '$short'",
            expect = "BR-POS-001",
        )
    }
}
