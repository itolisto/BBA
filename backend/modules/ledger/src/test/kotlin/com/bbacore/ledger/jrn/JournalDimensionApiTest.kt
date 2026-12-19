package com.bbacore.ledger.jrn

import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** BR-JRN-013 in UC-JRN-001, UC-JRN-003 and UC-JRN-004: lines carry dimensions (ADR-0015). */
class JournalDimensionApiTest : JournalApiTest() {
    /** One value of each kind in the tenant of [w]. */
    private inner class Values(
        w: World,
    ) {
        val region: UUID = TestDimensions.region(w.tenant, "01")
        val branch: UUID = TestDimensions.branch(w.tenant, region, "0101", "ASTRA Zona 12")
        val costCenter: UUID = TestDimensions.costCenter(w.tenant, "03", "Operaciones")
        val businessLine: UUID = TestDimensions.businessLine(w.tenant, "05", "Abarrotes")
        val project: UUID = TestDimensions.project(w.tenant, "001", "Apertura")
    }

    private fun dimLine(
        account: UUID,
        debit: Long,
        credit: Long,
        vararg dimensions: Pair<String, UUID?>,
    ): String =
        line(account, debit, credit).removeSuffix("}") +
            dimensions.joinToString("") { (field, id) -> ",\"$field\":${id?.let { "\"$it\"" }}" } +
            "}"

    @Test
    fun `TC-JRN-001-35 dimensions stored and answered, TC-JRN-003 lines show them`() {
        val w = World()
        val v = Values(w)
        val all =
            arrayOf(
                "branchId" to v.branch,
                "costCenterId" to v.costCenter,
                "businessLineId" to v.businessLine,
                "projectId" to v.project,
            )

        val id: String =
            w
                .post(entry("2026-03-10", null, dimLine(w.suppliers, 500, 0, *all), dimLine(w.cash, 0, 500, "branchId" to v.branch)))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.lines[0].branch.code").value("0101"))
                .andExpect(jsonPath("$.lines[0].branch.name").value("ASTRA Zona 12"))
                .andExpect(jsonPath("$.lines[0].costCenter.code").value("03"))
                .andExpect(jsonPath("$.lines[0].businessLine.id").value(v.businessLine.toString()))
                .andExpect(jsonPath("$.lines[0].project.code").value("001"))
                .andExpect(jsonPath("$.lines[1].branch.code").value("0101"))
                .andExpect(jsonPath("$.lines[1].costCenter").value(null as Any?))
                .andExpect(jsonPath("$.lines[1].project").value(null as Any?))
                .read("$.id")
        val stored = w.rows("SELECT branch_id, cost_center_id, business_line_id, project_id FROM journal_entry_line ORDER BY line_no")
        assertEquals(listOf(v.branch, v.costCenter, v.businessLine, v.project), stored[0].values.toList())
        assertEquals(listOf(v.branch, null, null, null), stored[1].values.toList())
        w.client.get("/api/v1/journal-entries/$id").andExpect(jsonPath("$.lines[0].costCenter.name").value("Operaciones"))
    }

    @Test
    fun `TC-JRN-001-18 an account that requires a dimension`() {
        val w = World()
        val v = Values(w)
        w.owner("UPDATE account SET require_cost_center = true, require_project = true WHERE code = '211010101'")

        w
            .post(entry("2026-03-10", null, line(w.suppliers, 5, 0), line(w.cash, 0, 5)))
            .expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .andExpect(jsonPath("$.params.line").value(1))
            .andExpect(jsonPath("$.params.account").value("211010101"))
            .andExpect(jsonPath("$.params.dimension").value("COST_CENTER"))
        w
            .post(entry("2026-03-10", null, dimLine(w.suppliers, 5, 0, "costCenterId" to v.costCenter), line(w.cash, 0, 5)))
            .expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .andExpect(jsonPath("$.params.dimension").value("PROJECT"))
        assertEquals(0, w.entries().size)
        w
            .post(
                entry(
                    "2026-03-10",
                    null,
                    dimLine(w.suppliers, 5, 0, "costCenterId" to v.costCenter, "projectId" to v.project),
                    line(w.cash, 0, 5),
                ),
            ).andExpect(status().isCreated)
    }

    @Test
    fun `TC-COA-005-23 an entry on an account created with a required cost centre`() {
        val w = World("journal.post", "journal.read", "account.read", "account.create", "account.update")
        val v = Values(w)
        val parent = w.accounts.getValue("1110101")
        val account: String =
            w.client
                .post(
                    "/api/v1/accounts",
                    """{"parentId":"$parent","code":"111010103","name":"Caja Sucursal Norte","requireCostCenter":true,""" +
                        """"defaultCostCenterId":"${v.costCenter}"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        w
            .post(entry("2026-03-10", null, line(UUID.fromString(account), 5, 0), line(w.cash, 0, 5)))
            .expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .andExpect(jsonPath("$.params.account").value("111010103"))
            .andExpect(jsonPath("$.params.dimension").value("COST_CENTER"))
        assertEquals(0, w.entries().size)
        w
            .post(entry("2026-03-10", null, dimLine(UUID.fromString(account), 5, 0, "costCenterId" to v.costCenter), line(w.cash, 0, 5)))
            .andExpect(status().isCreated)
    }

    @Test
    fun `TC-JRN-001-36 unknown dimension values`() {
        val w = World()
        val v = Values(w)
        val foreign = TestDimensions.costCenter(World().tenant, "03")

        val bodies =
            listOf(v.businessLine, foreign, UUID.randomUUID()).map { id ->
                w
                    .post(entry("2026-03-10", null, line(w.suppliers, 5, 0), dimLine(w.cash, 0, 5, "costCenterId" to id)))
                    .expectError(400, "VALIDATION_FAILED")
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("lines[1].costCenterId"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
                    .body()
                    .substringBefore("traceId")
            }
        assertEquals(1, bodies.distinct().size, "the same body in every case")
        w
            .post(entry("2026-03-10", null, line(w.suppliers, 5, 0), dimLine(w.cash, 0, 5, "projectId" to null, "branchId" to v.branch)))
            .andExpect(status().isCreated)
        assertEquals(1, w.entries().size)
    }

    @Test
    fun `TC-JRN-001-37 inactive dimension value`() {
        val w = World()
        val v = Values(w)
        TestDimensions.setActive(w.tenant, "project", v.project, false)
        TestDimensions.setActive(w.tenant, "branch", v.branch, false)

        w
            .post(entry("2026-03-10", null, dimLine(w.suppliers, 5, 0, "projectId" to v.project), line(w.cash, 0, 5)))
            .expectError(422, "JRN_LINE_DIMENSION_INACTIVE")
            .andExpect(jsonPath("$.params.line").value(1))
            .andExpect(jsonPath("$.params.dimension").value("PROJECT"))
            .andExpect(jsonPath("$.params.code").value("001"))
        w
            .post(entry("2026-03-10", null, dimLine(w.suppliers, 5, 0, "branchId" to v.branch), line(w.cash, 0, 5)))
            .expectError(422, "JRN_LINE_DIMENSION_INACTIVE")
            .andExpect(jsonPath("$.params.dimension").value("BRANCH"))
            .andExpect(jsonPath("$.params.code").value("0101"))
        assertEquals(0, w.entries().size)
    }

    @Test
    fun `TC-JRN-001-38 the database keeps the dimension rules`() {
        val w = World()
        val v = Values(w)
        val entry = UUID.fromString(w.post().andExpect(status().isCreated).read("$.id"))
        w.owner("UPDATE account SET require_cost_center = true WHERE code = '211010101'")
        TestDimensions.setActive(w.tenant, "business_line", v.businessLine, false)

        val required =
            runCatching {
                w.owner(
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                        "VALUES ('${w.tenant}', '$entry', 9, '${w.suppliers}', 1, 0)",
                )
            }
        assertTrue(required.exceptionOrNull()!!.message!!.contains("carries the dimensions its account requires"), "a required cost centre")
        val inactive =
            runCatching {
                w.owner(
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, business_line_id) " +
                        "VALUES ('${w.tenant}', '$entry', 9, '${w.cash}', 1, 0, '${v.businessLine}')",
                )
            }
        assertTrue(inactive.exceptionOrNull()!!.message!!.contains("active dimension values only"), "an inactive business line")
        val wrongKind =
            runCatching {
                w.owner(
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, cost_center_id) " +
                        "VALUES ('${w.tenant}', '$entry', 9, '${w.cash}', 1, 0, '${v.project}')",
                )
            }
        assertTrue(wrongKind.exceptionOrNull()!!.message!!.contains("journal_entry_line_cost_center_fk"), "a project's id as a cost centre")
        assertEquals(2, w.rows("SELECT 1 FROM journal_entry_line").size)
    }

    @Test
    fun `TC-JRN-001-40 an inactivation waits for the posting`() {
        val w = World()
        val v = Values(w)
        val body = entry("2026-03-10", null, dimLine(w.suppliers, 5, 0, "costCenterId" to v.costCenter), line(w.cash, 0, 5))
        val pool = Executors.newFixedThreadPool(2)
        try {
            PostgresTestContainer.ownerConnection().use { holding ->
                holding.autoCommit = false
                holding.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, w.tenant.toString())
                    it.execute()
                }
                // The period row held, so the posting stops at its period lock (UC-JRN-001 step 8), after it has read its accounts
                // and its dimension values locked shared (step 6).
                holding.createStatement().execute("SELECT 1 FROM accounting_period WHERE id = '${w.periods.getValue(3)}' FOR UPDATE")
                val posting =
                    pool.submit<Pair<Int, String>> {
                        w
                            .post(body)
                            .andReturn()
                            .response
                            .let { it.status to it.contentAsString }
                    }
                Thread.sleep(HOLD_MILLIS)
                assertTrue(!posting.isDone, "the posting waits at the period")
                val inactivation =
                    pool.submit<Int> {
                        TestTenants.asOwner(w.tenant) {
                            it.createStatement().executeUpdate(
                                "UPDATE cost_center SET active = false, version = version + 1 WHERE id = '${v.costCenter}'",
                            )
                        }
                    }
                Thread.sleep(HOLD_MILLIS)
                assertTrue(!inactivation.isDone, "the inactivation waits for the posting, which holds the value shared")
                holding.rollback()
                val (code, answer) = posting.get(30, TimeUnit.SECONDS)
                assertEquals(201, code, answer)
                assertEquals(1, inactivation.get(30, TimeUnit.SECONDS))
            }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(v.costCenter, w.rows("SELECT cost_center_id FROM journal_entry_line WHERE line_no = 1").single()["cost_center_id"])
        w.post(body).expectError(422, "JRN_LINE_DIMENSION_INACTIVE")
    }

    @Test
    fun `TC-JRN-001-41 the database locks the values a direct insert carries`() {
        val w = World()
        val v = Values(w)
        val entry = UUID.randomUUID()
        PostgresTestContainer.ownerConnection().use { inserting ->
            inserting.autoCommit = false
            inserting.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, w.tenant.toString())
                it.execute()
            }
            // A direct-SQL posting, not through JournalService (which locks the values itself): only the guard locks here.
            inserting.createStatement().use { statement ->
                statement.executeUpdate(
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${w.tenant}', 'DI', 2026, 1)",
                )
                statement.executeUpdate(
                    "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                        "line_count, created_at, created_by, updated_at, updated_by) VALUES ('$entry', '${w.tenant}', 'DI-2026-000001', " +
                        "'DI', 'MANUAL', '2026-03-10', '${w.periods.getValue(
                            3,
                        )}', 'POSTED', 'GTQ', 5, 2, now(), '$entry', now(), '$entry')",
                )
                statement.executeUpdate(
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                        "business_line_id, project_id) VALUES " +
                        "('${w.tenant}', '$entry', 1, '${w.suppliers}', 5, 0, '${v.branch}', '${v.costCenter}', '${v.businessLine}', " +
                        "'${v.project}'), ('${w.tenant}', '$entry', 2, '${w.cash}', 0, 5, NULL, NULL, NULL, NULL)",
                )
            }
            // NO KEY UPDATE conflicts with the guard's SHARE lock and not with the foreign keys' KEY SHARE: it tells them apart.
            for ((table, id) in listOf(
                "branch" to v.branch,
                "cost_center" to v.costCenter,
                "business_line" to v.businessLine,
                "project" to v.project,
            )) {
                val probe =
                    runCatching {
                        TestTenants.asOwner(w.tenant) {
                            it.createStatement().execute("SELECT 1 FROM $table WHERE id = '$id' FOR NO KEY UPDATE NOWAIT")
                        }
                    }
                assertTrue(probe.exceptionOrNull() is SQLException, "the guard holds $table shared")
            }
            inserting.rollback()
        }
    }

    @Test
    fun `TC-JRN-004-19 a reversal keeps the dimensions`() {
        val w = World()
        val v = Values(w)
        val all =
            arrayOf(
                "branchId" to v.branch,
                "costCenterId" to v.costCenter,
                "businessLineId" to v.businessLine,
                "projectId" to v.project,
            )
        val id: String =
            w
                .post(
                    entry("2026-03-10", null, dimLine(w.suppliers, 500, 0, *all), dimLine(w.cash, 0, 500, *all)),
                ).andExpect(status().isCreated)
                .read("$.id")
        for ((table, value) in listOf(
            "branch" to v.branch,
            "cost_center" to v.costCenter,
            "business_line" to v.businessLine,
            "project" to v.project,
        )) {
            TestDimensions.setActive(w.tenant, table, value, false)
        }
        w.owner(
            "UPDATE account SET require_cost_center = true, require_business_line = true, require_project = true WHERE code IN ('211010101', '111010101')",
        )

        val reversal: String = w.void(id).andExpect(status().isOk).read("$.reversedBy")
        val lines =
            w.rows(
                "SELECT entry_id, line_no, branch_id, cost_center_id, business_line_id, project_id FROM journal_entry_line ORDER BY entry_id, line_no",
            )
        val original = lines.filter { it["entry_id"].toString() == id }.map { it.values.drop(2) }
        val reversed = lines.filter { it["entry_id"].toString() == reversal }.map { it.values.drop(2) }
        assertEquals(original, reversed)
        assertEquals(listOf(v.branch, v.costCenter, v.businessLine, v.project), reversed[0])
    }

    @Test
    fun `TC-JRN-004-20 the database mirrors the dimensions`() {
        val w = World()
        val v = Values(w)
        val other = TestDimensions.costCenter(w.tenant, "04")
        val id: String =
            w
                .post(
                    entry("2026-03-10", null, dimLine(w.suppliers, 500, 0, "costCenterId" to v.costCenter), line(w.cash, 0, 500)),
                ).andExpect(status().isCreated)
                .read("$.id")
        val reversal = UUID.randomUUID()
        val refused =
            runCatching {
                TestTenants.asOwner(w.tenant) { connection ->
                    connection.createStatement().use { statement ->
                        // The next RV number, taken as the application takes it (the database refuses any other).
                        statement.executeUpdate(
                            "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${w.tenant}', 'RV', 2026, 1) " +
                                "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                        )
                        statement.executeUpdate(
                            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, " +
                                "total, line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by) " +
                                "SELECT '$reversal', tenant_id, 'RV-2026-000001', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', " +
                                "'GTQ', total, line_count, number, id, now(), created_by, now(), created_by FROM journal_entry " +
                                "WHERE id = '$id'",
                        )
                        statement.executeUpdate(
                            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, description, debit, credit, " +
                                "cost_center_id) SELECT tenant_id, '$reversal', line_no, account_id, description, credit, debit, " +
                                "CASE WHEN line_no = 1 THEN '$other'::uuid END FROM journal_entry_line WHERE entry_id = '$id'",
                        )
                        statement.executeUpdate(
                            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1, updated_by = gen_random_uuid() WHERE id = '$id'",
                        )
                    }
                }
            }
        assertTrue(refused.exceptionOrNull() is SQLException, refused.exceptionOrNull()?.message ?: "accepted")
        assertTrue(refused.exceptionOrNull()!!.message!!.contains("mirror"), refused.exceptionOrNull()!!.message)
        assertEquals("POSTED", w.rows("SELECT status FROM journal_entry WHERE id = '$id'::uuid").single()["status"])
    }

    private companion object {
        const val HOLD_MILLIS = 500L
    }
}
