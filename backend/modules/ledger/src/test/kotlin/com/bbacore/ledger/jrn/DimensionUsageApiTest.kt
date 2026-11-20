package com.bbacore.ledger.jrn

import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The parts of UC-DIM-001 and UC-DIM-004 that need the ledger: how many lines carry a value, a value in use, an account's
 * default (`ledger` answers them through `org.api.DimensionUsage`, implemented by `LedgerDimensionUsage`).
 */
class DimensionUsageApiTest : JournalApiTest() {
    private val dimensions = arrayOf("dimension.read", "dimension.delete")

    private fun withCostCenter(
        w: World,
        costCenter: UUID,
    ) = entry(
        "2026-03-10",
        null,
        line(w.suppliers, 5, 0).removeSuffix("}") + ",\"costCenterId\":\"$costCenter\"}",
        line(w.cash, 0, 5).removeSuffix("}") + ",\"costCenterId\":\"$costCenter\"}",
    )

    @Test
    fun `TC-DIM-001-05 usage, TC-DIM-004-03 used by lines`() {
        val w = World()
        val used = TestDimensions.costCenter(w.tenant, "03")
        TestDimensions.costCenter(w.tenant, "04")
        val first: String = w.post(withCostCenter(w, used)).andExpect(status().isCreated).read("$.id")
        w.post(entry("2026-03-10", null, line(w.suppliers, 5, 0).removeSuffix("}") + ",\"costCenterId\":\"$used\"}", line(w.cash, 0, 5)))
        w.void(first).andExpect(status().isOk)
        val client = w.other(*dimensions)

        // Two lines of the first entry, their two mirrored by the reversal, and one of the second.
        client
            .get("/api/v1/dimensions/cost-centers")
            .andExpect(jsonPath("$.items[0].code").value("03"))
            .andExpect(jsonPath("$.items[0].lineCount").value(5))
            .andExpect(jsonPath("$.items[1].lineCount").value(0))
        client.delete("/api/v1/dimensions/cost-centers/$used", "\"1\"").expectError(409, "DIM_VALUE_IN_USE")
        assertEquals(1, w.rows("SELECT 1 FROM cost_center WHERE id = ?", used).size)
        assertEquals(0, auditEvents(w.tenant, "dimension.delete").size)
    }

    @Test
    fun `TC-DIM-004-05 an account's default`() {
        val w = World()
        val project = TestDimensions.project(w.tenant, "001")
        w.owner("UPDATE account SET default_project_id = '$project' WHERE code IN ('511010101', '411010101')")

        w
            .other(*dimensions)
            .delete("/api/v1/dimensions/projects/$project", "\"1\"")
            .expectError(409, "DIM_VALUE_IS_ACCOUNT_DEFAULT")
            .andExpect(jsonPath("$.params.account").value("411010101"))
        assertEquals(1, w.rows("SELECT 1 FROM project").size)
    }

    @Test
    fun `TC-DIM-004-07 a posting between the check and the delete`() {
        val w = World()
        val costCenter = TestDimensions.costCenter(w.tenant, "03")
        val client = w.other(*dimensions)
        val pool = Executors.newSingleThreadExecutor()
        val entry = UUID.randomUUID()
        PostgresTestContainer.ownerConnection().use { posting ->
            posting.autoCommit = false
            posting.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, w.tenant.toString())
                it.execute()
            }
            // A posting in progress, written as the application writes one, not committed yet: its lines' foreign keys hold the
            // value shared until it commits.
            posting.createStatement().use { statement ->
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
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, cost_center_id) VALUES " +
                        "('${w.tenant}', '$entry', 1, '${w.suppliers}', 5, 0, '$costCenter'), " +
                        "('${w.tenant}', '$entry', 2, '${w.cash}', 0, 5, '$costCenter')",
                )
            }
            val deleting =
                pool.submit<Pair<Int, String>> {
                    client
                        .delete("/api/v1/dimensions/cost-centers/$costCenter", "\"1\"")
                        .andReturn()
                        .response
                        .let { it.status to it.contentAsString }
                }
            Thread.sleep(HOLD_MILLIS)
            assertTrue(!deleting.isDone, "the delete waits behind the posting")
            posting.commit()
            val (code, body) = deleting.get(30, TimeUnit.SECONDS)
            assertEquals(409, code)
            assertTrue(body.contains("DIM_VALUE_IN_USE"), body)
        }
        pool.shutdown()
        assertEquals(
            listOf(costCenter, costCenter),
            w.rows("SELECT cost_center_id FROM journal_entry_line ORDER BY line_no").map {
                it["cost_center_id"]
            },
        )
    }

    private companion object {
        const val HOLD_MILLIS = 500L
    }
}
