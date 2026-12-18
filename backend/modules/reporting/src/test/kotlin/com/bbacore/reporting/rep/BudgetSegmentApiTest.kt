package com.bbacore.reporting.rep

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-REP-031..039 through the API (V270, T-BUD B2; BR-REP-030..032): the line managers, the segments from their creation to the merge
 * into a new version in force, the floor, and the guards of `rep_budget_segment` broken as the owner role. The year's version in
 * force is written as the owner (`BudgetSeed`), as the other budget tests do.
 */
class BudgetSegmentApiTest : BudgetApiBase() {
    private val manager = arrayOf("budget.read", "budget_segment.prepare")
    private val preparer = arrayOf("budget.read", "budget.prepare", "budget_segment.prepare")
    private val approver = arrayOf("budget.read", "budget.approve")

    private fun twelve(amount: Long) = List(12) { amount }

    private fun Company.cell(
        code: String,
        businessLine: UUID?,
        annual: Long,
        months: List<Long>? = null,
    ): String =
        "{\"accountId\":\"${account(code)}\"" + (businessLine?.let { ",\"businessLineId\":\"$it\"" } ?: "") + ",\"annual\":$annual" +
            (months?.let { ",\"months\":$it" } ?: "") + "}"

    /** The year's version in force with [cells] (account code and business line to twelve months of [amount]). */
    private fun Company.force(vararg cells: Triple<String, UUID?, Long>): UUID =
        BudgetSeed.approvedCells(
            tenant,
            YEAR,
            cells.associate { (code, line, amount) -> BudgetSeed.Cell(account(code), businessLine = line) to twelve(amount) },
        )

    private fun TestClient.createSegment(
        kind: String = "AJUSTE",
        scope: String = "Línea 01",
        year: Int = YEAR,
    ): ResultActions =
        post(
            SEGMENTS,
            "{\"year\":$year,\"kind\":\"$kind\",\"scope\":\"$scope\"}",
            mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
        )

    private fun TestClient.newSegment(
        kind: String = "AJUSTE",
        scope: String = "Línea 01",
    ): UUID = UUID.fromString(created(createSegment(kind, scope)).read<String>("$.id"))

    private fun Company.manage(
        line: UUID,
        user: Person,
    ) = owner(
        "INSERT INTO budget_line_manager (tenant_id, business_line_id, user_id, created_by) VALUES ('$tenant', '$line', '${user.id}', '${user.id}')",
    )

    private fun Company.segmentVersion(id: UUID): Long =
        (TestTenants.query(tenant, "SELECT version FROM budget_segment WHERE id = ?", id).single()["version"] as Number).toLong()

    private fun Company.segmentStatus(id: UUID): String =
        TestTenants.query(tenant, "SELECT status FROM budget_segment WHERE id = ?", id).single()["status"] as String

    private fun Company.save(
        who: Person,
        id: UUID,
        vararg lines: String,
    ): ResultActions =
        who.client.put("$SEGMENTS/$id/lines", lines.joinToString(prefix = "{\"lines\":[", postfix = "]}"), etag(segmentVersion(id)))

    private fun Company.act(
        who: Person,
        id: UUID,
        action: String,
        body: String? = null,
    ): ResultActions = who.client.post("$SEGMENTS/$id/$action", body, mapOf("If-Match" to etag(segmentVersion(id))))

    private fun Company.versionLines(number: Int): Map<String, Long> =
        TestTenants
            .query(
                tenant,
                "SELECT a.code || ':' || coalesce(bl.code, '-') AS cell, l.annual FROM budget_line l " +
                    "JOIN budget_version v ON v.id = l.version_id " +
                    "JOIN account a ON a.id = l.account_id LEFT JOIN business_line bl ON bl.id = l.business_line_id " +
                    "WHERE v.fiscal_year = $YEAR AND v.number = $number",
            ).associate { it["cell"] as String to (it["annual"] as Number).toLong() }

    // ---- UC-REP-031 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-031-01 assign and remove the managers of a business line`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val boss = c.person("budget.read", "budget.configure")
        val a = c.person(*manager)
        val b = c.person(*manager)
        val put = { users: List<UUID> ->
            boss.client.put(MANAGERS, "{\"businessLineId\":\"$line\",\"userIds\":[${users.joinToString { "\"$it\"" }}]}")
        }
        put(listOf(a.id, b.id))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.businessLine.id").value(line.toString()))
            .andExpect(jsonPath("$.managers.length()").value(2))
        assertEquals(2, auditEvents(c.tenant, "budget_line_manager.assign").size)
        put(listOf(b.id)).andExpect(status().isOk).andExpect(jsonPath("$.managers.length()").value(1))
        assertEquals(1, auditEvents(c.tenant, "budget_line_manager.remove").size)
        boss.client
            .get(MANAGERS)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].businessLine.code").value("01"))
            .andExpect(jsonPath("$.items[0].managers[0].id").value(b.id.toString()))
        put(emptyList()).andExpect(status().isOk).andExpect(jsonPath("$.managers.length()").value(0))
    }

    @Test
    fun `TC-REP-047-01 the lines with their managers`() {
        val c = Company()
        val first = TestDimensions.businessLine(c.tenant, "01")
        TestDimensions.businessLine(c.tenant, "02")
        val a = c.person(*manager)
        val b = c.person(*manager)
        c.manage(first, a)
        c.manage(first, b)
        val answer =
            c
                .person("budget.read")
                .client
                .get(MANAGERS)
                .ok()
        assertEquals(listOf("01", "02"), answer.read<List<String>>("$.items[*].businessLine.code"))
        assertEquals(listOf(a.id.toString(), b.id.toString()), answer.read<List<String>>("$.items[0].managers[*].id"))
        assertEquals(0, answer.read<List<Any>>("$.items[1].managers").size)
        c
            .person("budget_segment.prepare")
            .client
            .get(MANAGERS)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("budget.read"))
    }

    @Test
    fun `TC-REP-031-02 refusals`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val inactive = TestDimensions.businessLine(c.tenant, "02", active = false)
        val boss = c.person("budget.read", "budget.configure")
        val body = { l: UUID, users: String -> "{\"businessLineId\":\"$l\",\"userIds\":[$users]}" }
        boss.client
            .put(MANAGERS, body(line, "\"${UUID.randomUUID()}\""))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_MANAGER_INVALID"))
        boss.client
            .put(MANAGERS, body(inactive, ""))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_MANAGER_INVALID"))
        boss.client
            .put(MANAGERS, "{\"businessLineId\":\"$line\"}")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        c
            .person(*preparer)
            .client
            .put(MANAGERS, body(line, ""))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
    }

    // ---- UC-REP-034 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-034-01 create a segment`() {
        val c = Company()
        c.force(Triple(SALARIES, null, 1_000L))
        val u = c.person(*preparer)
        val first = c.person(*manager).client.newSegment()
        val answer = created(u.client.createSegment("AJUSTE", "Presupuesto de personal"))
        assertEquals("BORRADOR", answer.read<String>("$.status"))
        assertEquals(2, answer.read<Int>("$.number"))
        assertEquals(1, answer.read<Int>("$.basedOn.number"))
        assertEquals(listOf(u.id.toString()), answer.read<List<String>>("$.editors[*].id"))
        assertNotNull(answer.andReturn().response.getHeader("ETag"))
        assertNotNull(first)
        val event = auditEvents(c.tenant, "budget_segment.create").last()
        assertTrue(event.after!!.contains("Presupuesto de personal"), event.after)
    }

    @Test
    fun `TC-REP-034-02 refusals`() {
        val c = Company()
        val u = c.person(*preparer)
        u.client
            .createSegment("AJUSTE")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_NO_VERSION_IN_FORCE"))
        created(u.client.createSegment("INICIAL"))
        u.client
            .createSegment("INICIAL", year = 2000)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_YEAR_INVALID"))
        u.client
            .createSegment("OTRO")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        u.client
            .createSegment(
                "INICIAL",
                "",
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        c
            .person("budget.read")
            .client
            .createSegment("INICIAL")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("budget_segment.prepare"))
    }

    // ---- UC-REP-035 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-035-01 a manager changes the cells of a line they manage`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val m = c.person(*manager)
        c.manage(line, m)
        c.force(Triple(SALARIES, line, 1_000L), Triple(COST, line, 500L))
        val id = m.client.newSegment()
        val answer = c.save(m, id, c.cell(SALARIES, line, 18_000)).ok()
        assertEquals(1, answer.read<List<Any>>("$.lines").size)
        assertEquals(12_000, answer.read<Int>("$.lines[0].before.annual"))
        assertEquals(18_000, answer.read<Int>("$.lines[0].after.annual"))
        assertEquals(listOf(m.id.toString()), answer.read<List<String>>("$.editors[*].id"))
        assertEquals(1, auditEvents(c.tenant, "budget_segment.update").size)
        // A save replaces the whole set; the version in force is untouched.
        assertEquals(6_000L + 12_000, c.versionLines(1).values.sum())
        c.save(m, id, c.cell(COST, line, 6_000), c.cell(SALARIES, line, 12_000)).ok()
        assertEquals(2, TestTenants.query(c.tenant, "SELECT 1 FROM budget_segment_line WHERE segment_id = ?", id).size)
    }

    @Test
    fun `TC-REP-035-02 a cell of a line the user does not manage`() {
        val c = Company()
        val mine = TestDimensions.businessLine(c.tenant, "01")
        val other = TestDimensions.businessLine(c.tenant, "02")
        val m = c.person(*manager)
        c.manage(mine, m)
        c.force(Triple(SALARIES, other, 1_000L))
        val id = m.client.newSegment()
        c
            .save(m, id, c.cell(SALARIES, other, 2_000))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_LINE_NOT_MANAGED"))
            .andExpect(jsonPath("$.params.businessLineId").value(other.toString()))
        c
            .save(m, id, c.cell(SALARIES, null, 2_000))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_LINE_NOT_MANAGED"))
        // A holder of budget.prepare edits any cell.
        val u = c.person(*preparer)
        val own = u.client.newSegment()
        c.save(u, own, c.cell(SALARIES, other, 2_000)).ok()
    }

    @Test
    fun `TC-REP-035-09 a manager who sees part of a segment cannot replace its set, the cells they do not see being dropped`() {
        val c = Company()
        val mine = TestDimensions.businessLine(c.tenant, "01")
        val other = TestDimensions.businessLine(c.tenant, "02")
        c.force(Triple(SALARIES, mine, 1_000L), Triple(SALARIES, other, 500L))
        val p = c.person(*preparer)
        val m = c.person(*manager)
        c.manage(mine, m)
        val id = p.client.newSegment()
        c.save(p, id, c.cell(SALARIES, mine, 2_000), c.cell(SALARIES, other, 900)).ok()
        // The page shows the manager only their line's cell (UC-REP-033); a save of that set alone drops the other line's cell, which
        // is not theirs to drop (BR-REP-030): refused, the segment unchanged. An unsettled choice, kept as built and reported.
        c
            .save(m, id, c.cell(SALARIES, mine, 2_500))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_LINE_NOT_MANAGED"))
            .andExpect(jsonPath("$.params.businessLineId").value(other.toString()))
        assertEquals(2, TestTenants.query(c.tenant, "SELECT 1 FROM budget_segment_line WHERE segment_id = ?", id).size)
    }

    @Test
    fun `TC-REP-035-03 no two open segments share a cell`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val v = c.person(*preparer)
        val first = u.client.newSegment()
        c.save(u, first, c.cell(SALARIES, line, 2_000)).ok()
        val second = v.client.newSegment()
        c
            .save(v, second, c.cell(SALARIES, line, 3_000))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_SEGMENT_OVERLAP"))
            .andExpect(jsonPath("$.params.segmentId").value(first.toString()))
        // The same segment may save the same cell again; a discarded segment frees it.
        c.save(u, first, c.cell(SALARIES, line, 2_500)).ok()
        c.act(u, first, "discard").ok()
        c.save(v, second, c.cell(SALARIES, line, 3_000)).ok()
    }

    @Test
    fun `TC-REP-035-04 an initial segment names only cells the version in force does not carry`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val id = u.client.newSegment("INICIAL")
        c
            .save(u, id, c.cell(SALARIES, line, 2_000))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_SEGMENT_CELL_IN_FORCE"))
        val answer = c.save(u, id, c.cell(COST, line, 3_000)).ok()
        assertEquals(0, answer.read<Int>("$.lines[0].before.annual"), "a new cell was zero")
    }

    @Test
    fun `TC-REP-035-05 a closed month cannot change but the cells a segment leaves alone may be closed`() {
        val c = Company()
        c.force(Triple(SALARIES, null, 1_000L), Triple(COST, null, 1_000L))
        val u = c.person(*preparer)
        c.closeMonth(3)
        val id = u.client.newSegment()
        val months = MutableList(12) { 1_000L }.also { it[2] = 2_000 }
        c
            .save(u, id, c.cell(SALARIES, null, months.sum(), months))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_PAST_MONTH_CHANGED"))
            .andExpect(jsonPath("$.params.month").value(3))
        // March kept as it was: the segment only changes January; the closed March of the cell COST, which it does not name, stays.
        val january = MutableList(12) { 1_000L }.also { it[0] = 3_000 }
        c.save(u, id, c.cell(SALARIES, null, january.sum(), january)).ok()
    }

    /** A complete insert of a segment's line (all the NOT NULL columns), so a refusal can only come from a guard. */
    private fun Company.lineInsert(
        segment: UUID,
        account: UUID,
        months: String = "1",
    ): String =
        "INSERT INTO budget_segment_line (tenant_id, segment_id, account_id, ${(1..12).joinToString { "before_m%02d".format(it) }}, " +
            "${(1..12).joinToString { "m%02d".format(it) }}) VALUES ('$tenant', '$segment', '$account', " +
            "${List(12) { "0" }.joinToString()}, ${List(12) { months }.joinToString()})"

    private fun refusedWith(
        message: String?,
        fragment: String,
    ) = assertTrue(message != null && message.contains(fragment), "expected \"$fragment\" in: $message")

    @Test
    fun `TC-REP-035-06 the database refuses what the application would not`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val v1 = c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val id = u.client.newSegment()
        c.save(u, id, c.cell(SALARIES, line, 2_000)).ok()
        // A status cannot jump past its round.
        refusedWith(
            c.attempt("UPDATE budget_segment SET status = 'EN_APROBACION', version = version + 1 WHERE id = '$id'"),
            "submitted only in a new open",
        )
        refusedWith(
            c.attempt("UPDATE budget_segment SET status = 'APROBADA', version = version + 1 WHERE id = '$id'"),
            "BORRADOR cannot go APROBADA",
        )
        // The line's key is frozen, a group account is refused, a duplicate cell too, and the editors are append-only.
        refusedWith(
            c.attempt("UPDATE budget_segment_line SET account_id = '${c.account(COST)}' WHERE segment_id = '$id'"),
            "keeps its segment",
        )
        refusedWith(c.attempt(c.lineInsert(id, c.account(GROUP))), "not a posting account")
        refusedWith(c.attempt(c.lineInsert(id, c.account(COST)), c.lineInsert(id, c.account(COST))), "budget_segment_line_cell_uq")
        refusedWith(c.attempt("DELETE FROM budget_segment_editor WHERE segment_id = '$id'"), "never deleted")
        refusedWith(c.attempt("UPDATE budget_segment_editor SET user_id = '${u.id}' WHERE segment_id = '$id'"), "never deleted")
        // A segment in approval keeps its lines and takes no new editor.
        c.act(u, id, "submit").ok()
        refusedWith(c.attempt("DELETE FROM budget_segment_line WHERE segment_id = '$id'"), "only while it is BORRADOR")
        refusedWith(c.attempt("UPDATE budget_segment_line SET m01 = 1 WHERE segment_id = '$id'"), "only while it is BORRADOR")
        refusedWith(c.attempt(c.lineInsert(id, c.account(COST))), "only while it is BORRADOR")
        refusedWith(
            c.attempt("INSERT INTO budget_segment_editor (tenant_id, segment_id, user_id) VALUES ('${c.tenant}', '$id', '${u.id}')"),
            "only while the segment is BORRADOR",
        )
        // Back in draft only when the round was rejected.
        refusedWith(
            c.attempt("UPDATE budget_segment SET status = 'BORRADOR', version = version + 1 WHERE id = '$id'"),
            "back to BORRADOR only",
        )
        // A segment's version: only from a segment in approval whose round is approved, left in force with its segment APROBADA.
        val made = UUID.randomUUID()
        val insert =
            "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, based_on_id, reason, segment_id, created_by) VALUES " +
                "('$made', '${c.tenant}', $YEAR, 2, '$v1', 'Segmento 1: Línea 01', '$id', '${u.id}')"
        refusedWith(c.attempt(insert), "comes from that segment in approval with its round approved")
        val round =
            c.row(v1, "id").let {
                TestTenants.query(c.tenant, "SELECT current_round_id AS r FROM budget_segment WHERE id = ?", id).single()["r"]
            }
        c.owner(
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', 'APPROVE', " +
                "'${UUID.randomUUID()}', now())",
        )
        val inForce =
            arrayOf(
                insert,
                "UPDATE budget_version SET status = 'REEMPLAZADA', superseded_at = now(), version = version + 1 WHERE id = '$v1'",
                "UPDATE budget_version SET status = 'APROBADA', current_round_id = '$round', version = version + 1 WHERE id = '$made'",
            )
        // The version in force with its segment left in approval: refused at the check, as at commit.
        refusedWith(
            c.attempt(*inForce, "SET CONSTRAINTS budget_version_segment_tg IMMEDIATE"),
            "its segment is not APROBADA with this version merged",
        )
        // The same with the segment approved is whole.
        assertNull(
            c.attempt(
                *inForce,
                "UPDATE budget_segment SET status = 'APROBADA', merged_version_id = '$made', version = version + 1 WHERE id = '$id'",
                "SET CONSTRAINTS budget_version_segment_tg IMMEDIATE",
            ),
        )
        // A segment's version left in the works at the end is refused too.
        refusedWith(c.attempt(insert, "SET CONSTRAINTS budget_version_segment_tg IMMEDIATE"), "is in force at commit")
    }

    @Test
    fun `TC-REP-035-07 two segments saved at once never share a cell`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val v = c.person(*preparer)
        val first = u.client.newSegment()
        val second = v.client.newSegment()
        val start = java.util.concurrent.CountDownLatch(1)
        val pool =
            java.util.concurrent.Executors
                .newFixedThreadPool(2)
        try {
            val answers =
                listOf(u to first, v to second)
                    .map { (who, segment) ->
                        pool.submit<Int> {
                            start.await()
                            c
                                .save(who, segment, c.cell(SALARIES, line, 2_000))
                                .andReturn()
                                .response.status
                        }
                    }.also { start.countDown() }
                    .map { it.get() }
            assertEquals(listOf(200, 409), answers.sorted())
        } finally {
            pool.shutdown()
        }
        assertEquals(
            1,
            TestTenants.query(c.tenant, "SELECT 1 FROM budget_segment_line l JOIN budget_segment g ON g.id = l.segment_id").size,
        )
    }

    // ---- UC-REP-036 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-036-01 an editor sends the segment`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val m = c.person(*manager)
        c.manage(line, m)
        val id = u.client.newSegment()
        c.act(u, id, "submit").andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("REP_BUDGET_EMPTY"))
        c.save(u, id, c.cell(SALARIES, line, 2_000)).ok()
        c.save(m, id, c.cell(SALARIES, line, 2_400)).ok()
        val answer = c.act(m, id, "submit").ok()
        assertEquals("EN_APROBACION", answer.read<String>("$.status"))
        assertEquals(m.id.toString(), answer.read<String>("$.rounds[0].submittedBy"))
        assertEquals(1, answer.read<Int>("$.rounds[0].stepCount"))
        assertEquals(1, auditEvents(c.tenant, "budget_segment.submit").size)
        c
            .save(
                m,
                id,
                c.cell(SALARIES, line, 3_000),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
    }

    @Test
    fun `TC-REP-036-02 only an editor sends it`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val v = c.person(*preparer)
        val id = u.client.newSegment()
        c.save(u, id, c.cell(SALARIES, line, 2_000)).ok()
        c.act(v, id, "submit").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("REP_BUDGET_NOT_EDITOR"))
        c.act(c.person("budget.read"), id, "submit").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
        assertEquals("BORRADOR", c.segmentStatus(id))
    }

    // ---- UC-REP-037 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-037-01 another person approves, and the merge is the new version in force`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val other = TestDimensions.businessLine(c.tenant, "02")
        val m = c.person(*manager)
        val a = c.person(*approver)
        c.manage(line, m)
        val v1 = c.force(Triple(SALARIES, line, 1_000L), Triple(SALARIES, other, 500L), Triple(COST, line, 100L))
        val id = m.client.newSegment()
        c.save(m, id, c.cell(SALARIES, line, 18_000), c.cell(EXPENSE, line, 1_200)).ok()
        c.act(m, id, "submit").ok()
        val answer = c.act(a, id, "approve").ok()
        assertEquals("APROBADA", answer.read<String>("$.status"))
        assertEquals(2, answer.read<Int>("$.mergedVersion.number"))
        assertEquals("REEMPLAZADA", c.row(v1, "status")["status"])
        assertEquals(
            mapOf("612010101:01" to 18_000L, "612010101:02" to 6_000L, "511010101:01" to 1_200L, "612010109:01" to 1_200L),
            c.versionLines(2),
        )
        val list = a.client.get(PATH, "year" to "$YEAR").ok()
        assertEquals(listOf("APROBADA", "REEMPLAZADA"), list.read<List<String>>("$.items[*].status"))
        assertEquals(1, auditEvents(c.tenant, "budget_segment.approve").size)
        // The version made is the segment's and says so in its reason.
        val reason = c.row(UUID.fromString(list.read("$.items[0].id")), "reason")["reason"] as String
        assertTrue(reason.startsWith("Segmento 1:"), reason)
    }

    @Test
    fun `TC-REP-011-06 the original is per cell, and a later segment never moves an earlier cell's original (BR-REP-017)`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val m = c.person(*manager)
        val a = c.person(*approver)
        c.manage(line, m)
        c.force(Triple(SALARIES, line, 1_000L))
        // Segment 1 raises the salaries and adds the expense cell, which version 1 did not carry.
        val first = m.client.newSegment()
        c.save(m, first, c.cell(SALARIES, line, 18_000), c.cell(EXPENSE, line, 1_200)).ok()
        c.act(m, first, "submit").ok()
        c.act(a, first, "approve").ok()
        // Segment 2 changes both again.
        val second = m.client.newSegment(scope = "Línea 01, otra vez")
        c.save(m, second, c.cell(SALARIES, line, 24_000), c.cell(EXPENSE, line, 2_400)).ok()
        c.act(m, second, "submit").ok()
        val answer = c.act(a, second, "approve").ok()
        val v3 = UUID.fromString(answer.read<String>("$.mergedVersion.id"))
        val version = a.client.get("$PATH/$v3").ok()
        // The salaries' original is version 1's (12 x 1,000), the expense's is its first approval's (segment 1's), never version 3's.
        assertEquals(listOf(12_000), version.read<List<Int>>("$.lines[?(@.account.code=='$SALARIES')].original.annual"))
        assertEquals(listOf(1_200), version.read<List<Int>>("$.lines[?(@.account.code=='$EXPENSE')].original.annual"))
        assertEquals(listOf(24_000), version.read<List<Int>>("$.lines[?(@.account.code=='$SALARIES')].annual"))
        // The year's list answers the same per account.
        val list = a.client.get(PATH, "year" to "$YEAR", "accountId" to c.account(EXPENSE).toString()).ok()
        assertEquals(1_200, list.read<Int>("$.account.original.annual"))
        assertEquals(2_400, list.read<Int>("$.account.inForce.annual"))
    }

    @Test
    fun `TC-REP-037-02 the editors and the submitter cannot approve or reject (BR-REP-031)`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer, "budget.approve")
        val e = c.person(*preparer, "budget.approve")
        val a = c.person(*approver)
        val id = u.client.newSegment()
        c.save(u, id, c.cell(SALARIES, line, 2_000)).ok()
        c.save(e, id, c.cell(SALARIES, line, 2_100)).ok()
        c.act(u, id, "submit").ok()
        c
            .act(u, id, "approve")
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c
            .act(e, id, "approve")
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
            .andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.act(e, id, "reject", "{\"reason\":\"No me gusta\"}").andExpect(status().isUnprocessableContent)
        assertEquals("EN_APROBACION", c.segmentStatus(id))
        c.act(a, id, "approve").ok()
        assertEquals("APROBADA", c.segmentStatus(id))
        c.act(a, id, "approve").andExpect(status().isConflict).andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
    }

    @Test
    fun `TC-REP-037-03 the floor (BR-REP-032)`() {
        val c = Company()
        c.force(Triple(SALARIES, null, 100_000L), Triple(EXPENSE, null, 100_000L))
        c.post("2026-03-05", SALARIES, CASH, 300_000)
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val id = u.client.newSegment()
        // March of SALARIES lowered to 90 000 while 300 000 are spent: the floor is the Real.
        val march = MutableList(12) { 100_000L }.also { it[2] = 90_000 }
        // EXPENSE has no actual: its March may go to zero.
        val zero = MutableList(12) { 100_000L }.also { it[2] = 0 }
        c.save(u, id, c.cell(SALARIES, null, march.sum(), march), c.cell(EXPENSE, null, zero.sum(), zero)).ok()
        c.act(u, id, "submit").ok()
        c
            .act(a, id, "approve")
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_BELOW_FLOOR"))
            .andExpect(jsonPath("$.params.accountId").value(c.account(SALARIES).toString()))
            .andExpect(jsonPath("$.params.month").value(3))
            .andExpect(jsonPath("$.params.floor").value(300_000))
            .andExpect(jsonPath("$.params.amount").value(90_000))
        assertEquals("EN_APROBACION", c.segmentStatus(id), "the refusal leaves the round open")
        // The approver returns it; with March raised over the Real it goes through, and a raise below the floor is no lowering.
        c.act(a, id, "reject", "{\"reason\":\"Piso del mes de marzo\"}").ok()
        val raised = MutableList(12) { 100_000L }.also { it[2] = 350_000 }
        c.save(u, id, c.cell(SALARIES, null, raised.sum(), raised)).ok()
        c.act(u, id, "submit").ok()
        c.act(a, id, "approve").ok()
        assertEquals("APROBADA", c.segmentStatus(id))
    }

    @Test
    fun `TC-REP-037-04 a cell that is not what the segment saw`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val v1 = c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val id = u.client.newSegment()
        c.save(u, id, c.cell(SALARIES, line, 2_000)).ok()
        c.act(u, id, "submit").ok()
        // Another version takes the place of the one the segment saw (here, written as the owner).
        BudgetSeed.approvedCells(c.tenant, YEAR, mapOf(BudgetSeed.Cell(c.account(SALARIES), businessLine = line) to twelve(1_500)))
        c
            .act(a, id, "approve")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_BASE_CHANGED"))
            .andExpect(jsonPath("$.params.accountId").value(c.account(SALARIES).toString()))
        assertEquals("REEMPLAZADA", c.row(v1, "status")["status"])
        assertEquals("EN_APROBACION", c.segmentStatus(id))
    }

    @Test
    fun `TC-REP-015-07 a draft whose base is no longer the version in force`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val draft = c.create(u, reason = "Cambio completo")
        u.client.post("$PATH/$draft/submit", null, mapOf("If-Match" to etag(c.version(draft)))).ok()
        // A segment merged meanwhile changes the version in force.
        val id = u.client.newSegment()
        c.save(u, id, c.cell(SALARIES, line, 2_000)).ok()
        val other = c.person(*preparer)
        c.act(other, id, "submit").andExpect(status().isForbidden)
        c.act(u, id, "submit").ok()
        c.act(a, id, "approve").ok()
        a.client
            .post("$PATH/$draft/approve", null, mapOf("If-Match" to etag(c.version(draft))))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_BASE_CHANGED"))
        assertEquals("EN_APROBACION", c.row(draft, "status")["status"])
    }

    @Test
    fun `TC-REP-015-08 a whole draft under the floor`() {
        val c = Company()
        c.force(Triple(SALARIES, null, 100_000L))
        c.post("2026-03-05", SALARIES, CASH, 300_000)
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val draft = c.create(u, reason = "Bajar marzo")
        val march = MutableList(12) { 100_000L }.also { it[2] = 90_000 }
        u.client.put(linesPath(draft), "{\"lines\":[${c.cell(SALARIES, null, march.sum(), march)}]}", etag(c.version(draft))).ok()
        u.client.post("$PATH/$draft/submit", null, mapOf("If-Match" to etag(c.version(draft)))).ok()
        a.client
            .post("$PATH/$draft/approve", null, mapOf("If-Match" to etag(c.version(draft))))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_BELOW_FLOOR"))
            .andExpect(jsonPath("$.params.month").value(3))
            .andExpect(jsonPath("$.params.floor").value(300_000))
        assertEquals("EN_APROBACION", c.row(draft, "status")["status"])
    }

    // ---- UC-REP-038, UC-REP-039 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-038-01 reject returns it to its editors`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val id = u.client.newSegment()
        c.save(u, id, c.cell(SALARIES, line, 2_000)).ok()
        c.act(u, id, "submit").ok()
        c.act(a, id, "reject", "{}").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        val answer = c.act(a, id, "reject", "{\"reason\":\"Falta justificar el aumento\"}").ok()
        assertEquals("BORRADOR", answer.read<String>("$.status"))
        assertEquals("REJECTED", answer.read<String>("$.rounds[0].status"))
        assertEquals("Falta justificar el aumento", answer.read<String>("$.rounds[0].reason"))
        assertEquals(1, auditEvents(c.tenant, "budget_segment.reject").size)
        // Back in draft: the editors save again and send it in a second round.
        c.save(u, id, c.cell(SALARIES, line, 2_200)).ok()
        assertEquals(
            2,
            c
                .act(u, id, "submit")
                .ok()
                .read<List<Any>>("$.rounds")
                .size,
        )
    }

    @Test
    fun `TC-REP-039-01 discard`() {
        val c = Company()
        c.force(Triple(SALARIES, null, 1_000L))
        val u = c.person(*preparer)
        val v = c.person(*preparer)
        val a = c.person(*approver)
        val id = u.client.newSegment()
        c.act(v, id, "discard").andExpect(status().isForbidden).andExpect(jsonPath("$.params.permission").value("budget.approve"))
        assertEquals("DESCARTADA", c.act(u, id, "discard").ok().read<String>("$.status"))
        c.act(u, id, "discard").andExpect(status().isConflict).andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
        val second = v.client.newSegment()
        assertEquals("DESCARTADA", c.act(a, second, "discard").ok().read<String>("$.status"))
        assertEquals(2, auditEvents(c.tenant, "budget_segment.discard").size)
        u.client.post("$SEGMENTS/$id/discard", null, emptyMap()).andExpect(status().isPreconditionRequired)
    }

    // ---- UC-REP-032, UC-REP-033 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-032-01 the list, by status, and only their own for a line manager`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val other = TestDimensions.businessLine(c.tenant, "02")
        val m = c.person("budget_segment.prepare")
        c.manage(line, m)
        c.force(Triple(SALARIES, line, 1_000L), Triple(COST, other, 1_000L))
        val u = c.person(*preparer)
        val mine = m.client.newSegment()
        val theirs = u.client.newSegment()
        c.save(u, theirs, c.cell(COST, other, 1_500)).ok()
        val reader = c.person("budget.read")
        val all = reader.client.get(SEGMENTS, "year" to "$YEAR").ok()
        assertEquals(listOf(2, 1), all.read<List<Int>>("$.items[*].number"), "number descending")
        assertEquals(1, all.read<Int>("$.items[0].lineCount"))
        assertEquals(
            listOf(mine.toString()),
            m.client
                .get(SEGMENTS, "year" to "$YEAR")
                .ok()
                .read<List<String>>("$.items[*].id"),
        )
        c.act(m, mine, "discard").ok()
        assertEquals(
            listOf(theirs.toString()),
            reader.client
                .get(SEGMENTS, "year" to "$YEAR", "status" to "BORRADOR")
                .ok()
                .read<List<String>>("$.items[*].id"),
        )
        reader.client.get(SEGMENTS, "status" to "NO").andExpect(status().isBadRequest)
        reader.client.get(SEGMENTS, "year" to "x").andExpect(status().isBadRequest)
        c
            .person("report.read")
            .client
            .get(SEGMENTS)
            .andExpect(status().isForbidden)
    }

    @Test
    fun `TC-REP-033-02 a line manager sees only the cells of the lines they manage, and a manager of another line nothing`() {
        val c = Company()
        val one = TestDimensions.businessLine(c.tenant, "01")
        val two = TestDimensions.businessLine(c.tenant, "02")
        val three = TestDimensions.businessLine(c.tenant, "03")
        c.force(Triple(SALARIES, one, 1_000L), Triple(SALARIES, two, 500L))
        val p = c.person(*preparer)
        val m = c.person("budget_segment.prepare")
        val other = c.person("budget_segment.prepare")
        c.manage(one, m)
        c.manage(three, other)
        val id = p.client.newSegment()
        c.save(p, id, c.cell(SALARIES, one, 2_000), c.cell(SALARIES, two, 900)).ok()

        // The reader and the preparer who saved it see both cells; the manager of line 01 only line 01's, in the page and the list.
        assertEquals(
            2,
            p.client
                .get("$SEGMENTS/$id")
                .ok()
                .read<List<Any>>("$.lines")
                .size,
        )
        val seen = m.client.get("$SEGMENTS/$id").ok()
        assertEquals(listOf(one.toString()), seen.read<List<String>>("$.lines[*].businessLine.id"))
        // The simulation saved with the segment holds the whole set's parameters: the narrowed manager gets none (BR-REP-031).
        p.client
            .put(
                "$SEGMENTS/$id/lines",
                "{\"lines\":[${c.cell(SALARIES, one, 2_000)},${c.cell(SALARIES, two, 900)}],\"simulation\":{\"year\":2027}}",
                etag(c.segmentVersion(id)),
            ).ok()
        assertEquals(
            2027,
            p.client
                .get("$SEGMENTS/$id")
                .ok()
                .read<Int>("$.simulation.year"),
        )
        assertNull(
            m.client
                .get("$SEGMENTS/$id")
                .ok()
                .read<Any?>("$.simulation"),
        )
        assertEquals(
            1,
            m.client
                .get(SEGMENTS, "year" to "$YEAR")
                .ok()
                .read<Int>("$.items[0].lineCount"),
        )
        assertEquals(
            2,
            p.client
                .get(SEGMENTS, "year" to "$YEAR")
                .ok()
                .read<Int>("$.items[0].lineCount"),
        )

        // A manager of a line the segment does not name sees nothing: the list is empty and the page is not found.
        assertEquals(
            0,
            other.client
                .get(SEGMENTS, "year" to "$YEAR")
                .ok()
                .read<List<Any>>("$.items")
                .size,
        )
        other.client.get("$SEGMENTS/$id").andExpect(status().isNotFound)
    }

    @Test
    fun `TC-REP-035-08 saving, sending or discarding a segment one may not see is not found`() {
        val c = Company()
        val one = TestDimensions.businessLine(c.tenant, "01")
        val three = TestDimensions.businessLine(c.tenant, "03")
        c.force(Triple(SALARIES, one, 1_000L), Triple(SALARIES, three, 500L))
        val p = c.person(*preparer)
        val other = c.person("budget_segment.prepare")
        c.manage(three, other)
        val id = p.client.newSegment()
        c.save(p, id, c.cell(SALARIES, one, 2_000)).ok()
        // The version in the header is wrong on purpose: who may not see the segment learns nothing of it, not even that.
        val stale = etag(c.segmentVersion(id) + 5)
        other.client
            .put("$SEGMENTS/$id/lines", "{\"lines\":[" + c.cell(SALARIES, three, 700) + "]}", stale)
            .andExpect(status().isNotFound)
        other.client.post("$SEGMENTS/$id/submit", null, mapOf("If-Match" to stale)).andExpect(status().isNotFound)
        other.client.post("$SEGMENTS/$id/discard", null, mapOf("If-Match" to stale)).andExpect(status().isNotFound)
        assertEquals("BORRADOR", c.segmentStatus(id))
        assertEquals(1, auditEvents(c.tenant, "budget_segment.update").size, "only the preparer's own save")
    }

    @Test
    fun `TC-REP-033-01 one segment, who may read it, and another company's`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        c.force(Triple(SALARIES, line, 1_000L))
        val u = c.person(*preparer)
        val id = u.client.newSegment()
        c.save(u, id, c.cell(SALARIES, line, 2_000)).ok()
        c.closeMonth(2)
        val answer =
            c
                .person("budget.read")
                .client
                .get("$SEGMENTS/$id")
                .ok()
        assertEquals(listOf(2), answer.read<List<Int>>("$.closedMonths"))
        assertEquals("612010101", answer.read<String>("$.lines[0].account.code"))
        assertNull(answer.read<Any?>("$.mergedVersion"))
        assertNotNull(answer.andReturn().response.getHeader("ETag"))
        // Someone with the permission and no part in it does not see it: it is not found, as another company's is.
        c
            .person("budget_segment.prepare")
            .client
            .get("$SEGMENTS/$id")
            .andExpect(status().isNotFound)
        Company()
            .person("budget.read")
            .client
            .get("$SEGMENTS/$id")
            .andExpect(status().isNotFound)
        c
            .person("budget.read")
            .client
            .get("$SEGMENTS/not-an-id")
            .andExpect(status().isNotFound)
    }

    @Test
    fun `TC-REP-035-10 the simulation saved with the segment`() {
        val c = Company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val m = c.person(*manager)
        c.manage(line, m)
        c.force(Triple(SALARIES, line, 1_000L))
        val id = m.client.newSegment()
        val cell = c.cell(SALARIES, line, 18_000)

        fun put(extra: String) = m.client.put("$SEGMENTS/$id/lines", "{\"lines\":[$cell]$extra}", etag(c.segmentVersion(id)))

        val saved = put(",\"simulation\":{\"year\":2027}").ok()
        assertEquals(2027, saved.read<Int>("$.simulation.year"))
        assertTrue(auditEvents(c.tenant, "budget_segment.update").last().after!!.contains("\"simulation\": \"SET\""))
        assertEquals(2027, put("").ok().read<Int>("$.simulation.year"), "absent keeps")
        assertEquals(
            2027,
            m.client
                .get("$SEGMENTS/$id")
                .ok()
                .read<Int>("$.simulation.year"),
        )
        val cleared = put(",\"simulation\":null").ok()
        assertNull(cleared.read<Any?>("$.simulation"))
        assertTrue(auditEvents(c.tenant, "budget_segment.update").last().after!!.contains("\"simulation\": \"CLEARED\""))

        val before = c.segmentVersion(id)
        put(",\"simulation\":{\"x\":\"${"a".repeat(65_529)}\"}")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("simulation"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value(65_536))
        put(",\"simulation\":[1]")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        put(",\"goal\":1000")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("goal"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        assertEquals(before, c.segmentVersion(id), "a refused save changes nothing")
    }

    private companion object {
        const val SEGMENTS = "/api/v1/budget-segments"
        const val MANAGERS = "/api/v1/budget-line-managers"
    }
}
