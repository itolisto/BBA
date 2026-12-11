package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_SESSIONS
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.httpStatus
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 15b stage 1 (BR-POS-010, D1): the cash terminals (UC-POS-012..014), an opening on a terminal (UC-POS-003 E7, E8), a session
 * in review freeing its terminal and its cashier's branch (UC-POS-003, D1), and a rejection that would reopen a session on a taken
 * terminal or beside its cashier's other open session (UC-POS-007 E10).
 */
class CashTerminalApiTest : SaleTestBase() {
    private val path = "/api/v1/cash-terminals"

    private fun SalesCompany.terminalRow(id: Any) = query("SELECT * FROM cash_terminal WHERE id = ?::uuid", id.toString()).single()

    private fun TestClient.create(
        branch: UUID,
        code: String,
        name: String = "Caja $code",
        key: Map<String, String> = key(),
        body: String = """{"branchId":"$branch","code":"$code","name":"$name"}""",
    ): ResultActions = post(path, body, key)

    private fun TestClient.created(
        branch: UUID,
        code: String,
    ): String = create(branch, code).andExpect(status().isCreated).read("$.id")

    private fun TestClient.change(
        id: String,
        body: String,
        version: Long,
    ): ResultActions = patch("$path/$id", body, "\"$version\"")

    private fun PosDesk.review(
        id: String,
        decision: String,
        by: TestClient = treasurer,
    ): ResultActions =
        by.post(
            "$CASH_SESSIONS/$id/review",
            // BR-POS-013 (slice 15b stage 4): a confirmed shortage names its bearer.
            """{"decision":"$decision","reason":"Recontado"${if (decision == "CONFIRM") ""","bearer":"COMPANY"""" else ""}}""",
            ifMatch(version(id)) + key(),
        )

    /** A session of [by] on [terminal] at b1 with one cash sale, counted 15 000 short: in review (the default limit is 10 000). */
    private fun PosDesk.inReview(
        by: TestClient,
        terminal: UUID,
    ): String {
        val id = open(by, terminal = terminal).andExpect(status().isCreated).read<String>("$.id")
        sold(40_000, by)
        close(id, counted = 25_000, notes = "Faltante grande", by = by).andExpect(status().isOk).also {
            assertEquals("EN_REVISION", it.read("$.status"))
        }
        return id
    }

    @Test
    fun `TC-POS-013-01 create a terminal, its audit and the refusals`() {
        val c = company()
        val admin = signedIn(c.tenant, "cash.configure", "cash.read")
        val k = key()
        val made =
            admin
                .create(
                    c.b1,
                    "CAJA-01",
                    "Caja principal",
                    key = k,
                ).andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
        val id = made.read<String>("$.id")
        assertEquals("$path/$id", made.andReturn().response.getHeader("Location"))
        assertEquals("ACTIVA", made.read("$.status"))
        assertEquals("0101", made.read("$.branch.code"))
        assertEquals(false, made.read("$.busy"))
        assertNull(made.read<Any?>("$.openSession"))
        // E6: the same key and body replay the answer; another body is refused.
        assertEquals(id, admin.create(c.b1, "CAJA-01", "Caja principal", key = k).andExpect(status().isCreated).read("$.id"))
        admin.create(c.b1, "CAJA-02", key = k).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        val event = auditEvents(c.tenant, "cash_terminal.create").single()
        assertEquals("INFO", event.severity)
        listOf(
            "\"code\": \"CAJA-01\"",
            "\"branch\": \"0101\"",
            "\"status\": \"ACTIVA\"",
        ).forEach { assertTrue(event.after!!.contains(it), it) }
        // E5: the code is the branch's; the same code at another branch is another terminal.
        admin
            .create(c.b1, "CAJA-01")
            .expectError(409, "POS_TERMINAL_CODE_TAKEN")
            .andExpect(jsonPath("$.params.code").value("CAJA-01"))
            .andExpect(jsonPath("$.params.branch").value("0101"))
        admin.create(c.b2, "CAJA-01").andExpect(status().isCreated)

        // E3: every fault of the body in one answer.
        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = admin
            .create(
                c.b1,
                "X",
                body = body,
            ).expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused("""{}""", "branchId" to "REQUIRED", "code" to "REQUIRED", "name" to "REQUIRED")
        refused("""{"branchId":"${c.b1}","code":"caja 1","name":"Caja"}""", "code" to "INVALID_FORMAT")
        refused("""{"branchId":"${c.b1}","code":"${"A".repeat(21)}","name":"Caja"}""", "code" to "TOO_LONG")
        refused("""{"branchId":"${c.b1}","code":"C1","name":"${"n".repeat(61)}"}""", "name" to "TOO_LONG")
        refused("""{"branchId":"${c.b1}","code":"C1","name":"Caja","status":"INACTIVA"}""", "status" to "UNKNOWN_FIELD")
        // E4: the branch.
        val inactive = TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "02"), "0201", active = false)
        assertEquals(
            setOf("branchId" to "REFERENCE_INACTIVE"),
            admin.create(inactive, "C1").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("branchId" to "REFERENCE_NOT_FOUND"),
            admin.create(UUID.randomUUID(), "C1").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // E1: cash.configure only.
        signedIn(c.tenant, "cash.read", "cash.operate")
            .create(c.b1, "C9")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.configure"))
        assertEquals(2L, c.query("SELECT count(*) AS n FROM cash_terminal").single()["n"])
    }

    @Test
    fun `TC-POS-012-01 list the terminals, their order, filters and who sees the open session`() {
        val c = company()
        val t = till(c)
        val admin = signedIn(c.tenant, "cash.configure")
        val b1a = admin.created(c.b1, "A")
        val b2a = admin.created(c.b2, "A")
        val b1b = admin.created(c.b1, "B")
        admin.change(b1b, """{"status":"INACTIVA"}""", 1).andExpect(status().isOk)
        val held = t.open(t.cashier, terminal = UUID.fromString(b1a)).andExpect(status().isCreated).read<String>("$.id")
        // The default order: the code, the id breaking the tie.
        val all = admin.get(path).andExpect(status().isOk)
        assertEquals(listOf(b1a, b2a).sorted() + b1b, all.read<List<String>>("$.items[*].id"))
        assertEquals(listOf("A", "A", "B"), all.read<List<String>>("$.items[*].code"))
        assertEquals(
            listOf(b1b) + listOf(b1a, b2a).sortedDescending(),
            admin.get(path, "sort" to "-code").read<List<String>>("$.items[*].id"),
        )
        admin.get(path, "sort" to "branch").expectError(400, "SORT_FIELD_INVALID")
        admin.get(path, "free" to "maybe").expectError(400, "QUERY_PARAM_INVALID")
        // The filters.
        assertEquals(listOf(b1a, b1b), admin.get(path, "branchId" to c.b1.toString()).read<List<String>>("$.items[*].id"))
        assertEquals(listOf(b1b), admin.get(path, "status" to "INACTIVA").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(b1a), admin.get(path, "free" to "false").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(b1b),
            admin.get(path, "free" to "true", "branchId" to c.b1.toString()).read<List<String>>("$.items[*].id"),
        )
        // The open session is named for cash.configure and cash.read; a cashier sees only that the terminal is taken.
        val busy = admin.get(path, "free" to "false")
        assertEquals(true, busy.read<Boolean>("$.items[0].busy"))
        assertEquals(held, busy.read("$.items[0].openSession.id"))
        assertEquals(c.idOf(t.cashier).toString(), busy.read("$.items[0].openSession.cashier.id"))
        val seen = t.cashier2.get(path, "branchId" to c.b1.toString(), "free" to "false")
        assertEquals(true, seen.read<Boolean>("$.items[0].busy"))
        assertNull(seen.read<Any?>("$.items[0].openSession"))
        // E1: none of the three codes; another company's terminals are not listed.
        t.commercial.get(path).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(emptyList<String>(), signedIn(company().tenant, "cash.configure").get(path).read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-POS-014-01 change a terminal, and no deactivation while a session holds it`() {
        val c = company()
        val t = till(c)
        val admin = signedIn(c.tenant, "cash.configure")
        val id = admin.created(c.b1, "CAJA-01")
        // A1: nothing changes, nothing is written.
        admin.change(id, """{"name":"Caja CAJA-01"}""", 1).andExpect(status().isOk).andExpect(header().string("ETag", "\"1\""))
        val renamed = admin.change(id, """{"name":"Caja de entrada"}""", 1).andExpect(status().isOk)
        assertEquals("Caja de entrada", renamed.read("$.name"))
        assertEquals(2, renamed.read<Number>("$.version").toInt())
        val event = auditEvents(c.tenant, "cash_terminal.update").single()
        assertTrue(event.before!!.contains("\"name\": \"Caja CAJA-01\"") && event.after!!.contains("\"name\": \"Caja de entrada\""))
        // E3: a stale version; E4: the code and the branch are not changed, a status is one of two.
        admin.change(id, """{"name":"Otra"}""", 1).expectError(412, "VERSION_CONFLICT")
        assertEquals(
            setOf("code" to "UNKNOWN_FIELD", "branchId" to "UNKNOWN_FIELD", "status" to "INVALID_FORMAT"),
            admin
                .change(
                    id,
                    """{"code":"X","branchId":"${c.b2}","status":"CERRADA"}""",
                    2,
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        admin.change(UUID.randomUUID().toString(), """{"name":"Otra"}""", 1).expectError(404, "RESOURCE_NOT_FOUND")
        // E5: a session open on it, then one in review, keep it active.
        val session = t.open(t.cashier, terminal = UUID.fromString(id)).andExpect(status().isCreated).read<String>("$.id")
        admin
            .change(id, """{"status":"INACTIVA"}""", 2)
            .expectError(409, "POS_TERMINAL_IN_USE")
            .andExpect(jsonPath("$.params.sessionId").value(session))
        t.sold(40_000)
        t
            .close(
                session,
                counted = 25_000,
                notes = "Faltante",
            ).andExpect(status().isOk)
            .also { assertEquals("EN_REVISION", it.read("$.status")) }
        admin.change(id, """{"status":"INACTIVA"}""", 2).expectError(409, "POS_TERMINAL_IN_USE")
        // Once the review confirms it, the terminal is free and is deactivated; then reactivated.
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        t.review(session, "CONFIRM").andExpect(status().isOk)
        admin.change(id, """{"status":"INACTIVA"}""", 2).andExpect(status().isOk).also { assertEquals("INACTIVA", it.read("$.status")) }
        admin.change(id, """{"status":"ACTIVA"}""", 3).andExpect(status().isOk)
        // E1.
        signedIn(c.tenant, "cash.read", "cash.operate").change(id, """{"name":"Otra"}""", 4).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-POS-012-05 the database keeps the terminal`() {
        val c = company()
        val t = till(c)
        val id = c.newTerminal(c.b1, "DB-1")

        fun refused(
            sql: String,
            expect: String? = null,
        ) {
            val error = c.ownerError(sql)
            assertTrue(error != null, "refused: $sql")
            if (expect != null) assertTrue(error!!.contains(expect), "$expect in $error")
        }
        refused(
            "INSERT INTO cash_terminal (id, tenant_id, branch_id, code, name, status, created_by) VALUES ('${UUID.randomUUID()}', " +
                "'${c.tenant}', '${c.b1}', 'DB-2', 'Caja', 'INACTIVA', '${UUID.randomUUID()}')",
            expect = "BR-POS-010",
        )
        refused(
            "INSERT INTO cash_terminal (id, tenant_id, branch_id, code, name, created_by) VALUES ('${UUID.randomUUID()}', " +
                "'${c.tenant}', '${c.b1}', 'db 2', 'Caja', '${UUID.randomUUID()}')",
            expect = "cash_terminal_code_ck",
        )
        refused(
            "INSERT INTO cash_terminal (id, tenant_id, branch_id, code, name, created_by) VALUES ('${UUID.randomUUID()}', " +
                "'${c.tenant}', '${c.b1}', 'DB-1', 'Caja', '${UUID.randomUUID()}')",
            expect = "cash_terminal_branch_code_uq",
        )
        refused("UPDATE cash_terminal SET code = 'DB-9', version = version + 1 WHERE id = '$id'", expect = "BR-POS-010")
        refused("UPDATE cash_terminal SET branch_id = '${c.b2}', version = version + 1 WHERE id = '$id'", expect = "BR-POS-010")
        refused("UPDATE cash_terminal SET name = 'Otra' WHERE id = '$id'", expect = "version goes up by one")
        refused("DELETE FROM cash_terminal WHERE id = '$id'")
        refused("TRUNCATE cash_terminal")
        // A session holds it: its deactivation is refused by the guard too.
        t.open(t.cashier, terminal = id).andExpect(status().isCreated)
        refused("UPDATE cash_terminal SET status = 'INACTIVA', version = version + 1 WHERE id = '$id'", expect = "a session holds it")
        assertEquals("ACTIVA", c.terminalRow(id)["status"])
    }

    @Test
    fun `TC-POS-003-16 an opening names a free active terminal of its branch`() {
        val c = company()
        val t = till(c)
        val year = c.today().year
        val admin = signedIn(c.tenant, "cash.configure")
        val one = UUID.fromString(admin.created(c.b1, "CAJA-01"))
        val other = UUID.fromString(admin.created(c.b2, "CAJA-01"))
        val off = UUID.fromString(admin.created(c.b1, "CAJA-09"))
        admin.change(off.toString(), """{"status":"INACTIVA"}""", 1).andExpect(status().isOk)
        // E7: an unknown terminal, an inactive one, one of another branch.
        assertEquals(
            setOf("terminalId" to "REFERENCE_NOT_FOUND"),
            t.open(t.cashier, terminal = UUID.randomUUID()).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        t
            .open(
                t.cashier,
                terminal = off,
            ).expectError(422, "POS_TERMINAL_UNAVAILABLE")
            .andExpect(jsonPath("$.params.reason").value("INACTIVE"))
        t
            .open(
                t.cashier,
                terminal = other,
            ).expectError(422, "POS_TERMINAL_UNAVAILABLE")
            .andExpect(jsonPath("$.params.reason").value("OTHER_BRANCH"))
        // The session shows its terminal; the list filters by it; the audit names it.
        val opened = t.open(t.cashier, terminal = one).andExpect(status().isCreated)
        val first = opened.read<String>("$.id")
        assertEquals(one.toString(), opened.read("$.terminal.id"))
        assertEquals("CAJA-01", opened.read("$.terminal.code"))
        assertEquals("Caja CAJA-01", opened.read("$.terminal.name"))
        assertTrue(auditEvents(c.tenant, "cash_session.open").single().after!!.contains("\"terminal\": \"CAJA-01\""))
        assertEquals(listOf(first), t.auditor.get(CASH_SESSIONS, "terminalId" to one.toString()).read<List<String>>("$.items[*].id"))
        assertEquals(
            emptyList<String>(),
            t.auditor.get(CASH_SESSIONS, "terminalId" to other.toString()).read<List<String>>("$.items[*].id"),
        )
        t.auditor.get(CASH_SESSIONS, "terminalId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        // E8: another cashier on the taken terminal; two openings at once on one free terminal.
        t
            .open(t.cashier2, terminal = one)
            .expectError(409, "POS_TERMINAL_BUSY")
            .andExpect(jsonPath("$.params.terminal").value("CAJA-01"))
            .andExpect(jsonPath("$.params.session").value("CAJ-$year-000001"))
        val two = UUID.fromString(admin.created(c.b1, "CAJA-02"))
        val race = t.concurrently({ t.open(t.cashier2, terminal = two) }, { t.open(t.accountant, terminal = two) })
        assertEquals(listOf(201, 409), race.map { it.httpStatus() }.sorted())
        race.single { it.httpStatus() == 409 }.expectError(409, "POS_TERMINAL_BUSY")
        // The refused openings kept no number.
        assertEquals(
            listOf("CAJ-$year-000001", "CAJ-$year-000002"),
            c.query("SELECT number FROM cash_session ORDER BY number").map {
                it["number"]
            },
        )
        // The database: a session names an active terminal of its branch, at most one ABIERTA session per terminal, frozen.
        val user = c.idOf(t.cashier)

        fun insert(
            terminal: UUID?,
            branch: UUID = c.b1,
            cashier: UUID = UUID.randomUUID(),
        ) = "INSERT INTO cash_session (id, tenant_id, number, branch_id, terminal_id, cashier_id, opening_date, opened_at, " +
            "opening_float, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', " +
            "'CAJ-$year-${(900_000..999_999).random()}', '$branch', ${terminal?.let {
                "'$it'"
            } ?: "NULL"}, '$cashier', '${c.today()}', now(), 0, '$cashier')"
        assertTrue(c.ownerError(insert(null))!!.contains("BR-POS-010"))
        assertTrue(c.ownerError(insert(off))!!.contains("BR-POS-010"))
        assertTrue(c.ownerError(insert(other))!!.contains("BR-POS-010"))
        assertTrue(c.ownerError(insert(one))!!.contains("cash_session_terminal_open_key"))
        assertTrue(
            c
                .ownerError(
                    "UPDATE cash_session SET terminal_id = '$two', version = version + 1, updated_by = '$user' WHERE id = '$first'",
                )!!
                .contains("BR-POS-001"),
        )
    }

    @Test
    fun `TC-POS-003-17 a session in review frees its terminal and its cashier's branch`() {
        val c = company()
        val t = till(c)
        val term = c.newTerminal(c.b1, "CAJA-01")
        val waiting = t.inReview(t.cashier, term)
        // D1: the same cashier opens again at the branch, on the same terminal.
        val next = t.open(t.cashier, terminal = term).andExpect(status().isCreated).read<String>("$.id")
        assertEquals("ABIERTA", c.query("SELECT status FROM cash_session WHERE id = ?::uuid", next).single()["status"])
        assertEquals("EN_REVISION", c.query("SELECT status FROM cash_session WHERE id = ?::uuid", waiting).single()["status"])
        // The cashier's documents go to the open session.
        t.sold(10_000)
        assertEquals(10_000, t.session(next).read<Number>("$.cashSales").toInt())
    }

    @Test
    fun `TC-POS-007-10 a rejection does not reopen a session on a taken terminal or beside its cashier's open one`() {
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
        val year = c.today().year
        val term = c.newTerminal(c.b1, "CAJA-01")
        val spare = c.newTerminal(c.b1, "CAJA-02")
        val waiting = t.inReview(t.cashier, term)
        // Another cashier took the terminal: POS_TERMINAL_BUSY.
        val taker = t.open(t.cashier2, terminal = term).andExpect(status().isCreated).read<String>("$.id")
        t
            .review(waiting, "REJECT")
            .expectError(409, "POS_TERMINAL_BUSY")
            .andExpect(jsonPath("$.params.terminal").value("CAJA-01"))
            .andExpect(jsonPath("$.params.session").value("CAJ-$year-000002"))
        t.close(taker, counted = 0, by = t.cashier2).andExpect(status().isOk)
        // The cashier opened on another terminal at the branch: POS_SESSION_ALREADY_OPEN.
        val mine = t.open(t.cashier, terminal = spare).andExpect(status().isCreated).read<String>("$.id")
        t
            .review(waiting, "REJECT")
            .expectError(409, "POS_SESSION_ALREADY_OPEN")
            .andExpect(jsonPath("$.params.sessionId").value(mine))
        assertEquals("EN_REVISION", c.query("SELECT status FROM cash_session WHERE id = ?::uuid", waiting).single()["status"])
        // A confirmation is never held by either; once the other session closes, a rejection reopens it.
        t.close(mine, counted = 0).andExpect(status().isOk)
        t.review(waiting, "REJECT").andExpect(status().isOk).also { assertEquals("ABIERTA", it.read("$.status")) }
        assertEquals(term.toString(), t.session(waiting).read("$.terminal.id"))
    }
}
