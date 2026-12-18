package com.bbacore.reporting.rep

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID

/**
 * TC-REP-013-11 (the database's side): `V20261214590300__rep_budget_goal` adds `goal` and `simulation` to the budget versions and
 * `simulation` to the segments, null on every row already stored; a draft's save may change them, no other transition may, and the
 * checks bound the goal and the simulation. On a scratch database migrated to the version before, as db/CLAUDE.md asks.
 */
class BudgetGoalMigrationTest {
    @Test
    fun `TC-REP-013-11 the migration adds the goal and the simulation, changed only with a draft's save`() {
        val url = PostgresTestContainer.scratchDatabase("bba_rep_013_11_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val draft = UUID.randomUUID()
        val inForce = UUID.randomUUID()
        val segment = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(
                "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, created_by) VALUES ('$draft', '$tenant', 2026, 1, " +
                    "'${UUID.randomUUID()}')",
            )
            connection.run(
                "INSERT INTO budget_segment (id, tenant_id, fiscal_year, number, kind, scope, created_by) VALUES ('$segment', " +
                    "'$tenant', 2026, 1, 'INICIAL', 'Alcance', '${UUID.randomUUID()}')",
            )
            // A version in force as an earlier migration left it; its own triggers and foreign keys are not what this test checks.
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run(
                "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, status, current_round_id, created_by) VALUES " +
                    "('$inForce', '$tenant', 2025, 1, 'APROBADA', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            )
            connection.commit()
        }

        PostgresTestContainer.migrate(url, AFTER)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(listOf(null, null), connection.versionColumns(draft))
            assertNull(connection.segmentSimulation(segment))

            // A draft's save sets both; the goal bounds are accepted.
            connection.run(
                "UPDATE budget_version SET goal = 250000000, simulation = '{\"spread\": \"MONTHLY\"}', version = 2 WHERE id = '$draft'",
            )
            assertEquals(listOf("250000000", "{\"spread\": \"MONTHLY\"}"), connection.versionColumns(draft))
            connection.run("UPDATE budget_version SET goal = 3000000000000, version = 3 WHERE id = '$draft'")
            connection.run("UPDATE budget_version SET goal = -3000000000000, simulation = NULL, version = 4 WHERE id = '$draft'")
            assertEquals(listOf("-3000000000000", null), connection.versionColumns(draft))

            // The checks: a goal beyond its bound, a simulation that is not an object.
            assertRefused(connection, "UPDATE budget_version SET goal = 3000000000001, version = 5 WHERE id = '$draft'")
            assertRefused(connection, "UPDATE budget_version SET simulation = '[1]', version = 5 WHERE id = '$draft'")
            assertRefused(connection, "UPDATE budget_segment SET simulation = '[1]', version = 2 WHERE id = '$segment'")

            // The segment's save sets its simulation.
            connection.run("UPDATE budget_segment SET simulation = '{\"rate\": 500}', version = 2 WHERE id = '$segment'")
            assertEquals("{\"rate\": 500}", connection.segmentSimulation(segment))

            // The guard: a version past its draft keeps its goal and simulation.
            assertRefused(connection, "UPDATE budget_version SET goal = 1, version = 2 WHERE id = '$inForce'")
            assertRefused(connection, "UPDATE budget_version SET simulation = '{}', version = 2 WHERE id = '$inForce'")
            assertEquals(listOf(null, null), connection.versionColumns(inForce))
        }
    }

    private fun assertRefused(
        connection: Connection,
        sql: String,
    ) {
        assertThrows(SQLException::class.java) { connection.run(sql) }
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.versionColumns(id: UUID): List<String?> =
        createStatement().use { statement ->
            statement.executeQuery("SELECT goal::text, simulation::text FROM budget_version WHERE id = '$id'").use { rows ->
                check(rows.next())
                listOf(rows.getString(1), rows.getString(2))
            }
        }

    private fun Connection.segmentSimulation(id: UUID): String? =
        createStatement().use { statement ->
            statement.executeQuery("SELECT simulation::text FROM budget_segment WHERE id = '$id'").use { rows ->
                check(rows.next())
                rows.getString(1)
            }
        }

    private companion object {
        const val BEFORE = "20261214590200"
        const val AFTER = "20261214590300"
    }
}
