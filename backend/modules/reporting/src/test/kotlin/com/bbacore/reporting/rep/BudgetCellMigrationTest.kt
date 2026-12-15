package com.bbacore.reporting.rep

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-REP-013-10: `V20261214500000__rep_budget_cells` turns the budget lines already stored into cells: each keeps its months, gets an
 * id of its own and no cost centre or business line ("Sin asignar"), and its annual amount, now generated, equals the sum of its
 * months. On a scratch database migrated to the version before, as db/CLAUDE.md asks of a rewrite of stored rows.
 */
class BudgetCellMigrationTest {
    @Test
    fun `TC-REP-013-10 the migration turns the stored lines into cells`() {
        val url = PostgresTestContainer.scratchDatabase("bba_rep_013_10_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val version = UUID.randomUUID()
        val (first, second) = UUID.randomUUID() to UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the earlier migrations left them; their own triggers and foreign keys are not what this test checks.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(
                "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, created_by) VALUES ('$version', '$tenant', 2026, 1, " +
                    "'${UUID.randomUUID()}')",
            )
            connection.line(tenant, version, first, "100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 101", 1_201)
            connection.line(tenant, version, second, "0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 5", 5)
            connection.commit()
        }

        PostgresTestContainer.migrate(url, AFTER)

        val lines =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery(
                            "SELECT account_id, annual, m12, cost_center_id IS NULL AND business_line_id IS NULL, id IS NOT NULL " +
                                "FROM budget_line ORDER BY annual DESC",
                        ).use { rows ->
                            buildList {
                                while (rows.next()) {
                                    add(
                                        listOf(rows.getObject(1), rows.getLong(2), rows.getLong(3), rows.getBoolean(4), rows.getBoolean(5)),
                                    )
                                }
                            }
                        }
                }
            }
        assertEquals(listOf(listOf(first, 1_201L, 101L, true, true), listOf(second, 5L, 5L, true, true)), lines)
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.line(
        tenant: UUID,
        version: UUID,
        account: UUID,
        months: String,
        annual: Long,
    ) = run(
        "INSERT INTO budget_line (tenant_id, version_id, account_id, annual, m01, m02, m03, m04, m05, m06, m07, m08, m09, m10, m11, m12) " +
            "VALUES ('$tenant', '$version', '$account', $annual, $months)",
    )

    private companion object {
        const val BEFORE = "20261214400100"
        const val AFTER = "20261214500000"
    }
}
