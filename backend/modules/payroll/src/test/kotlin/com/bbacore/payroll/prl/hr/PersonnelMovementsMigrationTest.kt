package com.bbacore.payroll.prl.hr

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID

/**
 * HR-1 stage 1: `V20261219060300__prl_personnel_movements` creates the unique index on a file's IGSS number without ever failing on a
 * database that already holds a number twice (the screen did not check it before). On a scratch database migrated to the version before.
 */
class PersonnelMovementsMigrationTest {
    @Test
    fun `TC-PRL-100-14 two files sharing an IGSS number do not stop the migration, and the index then covers the files created later`() {
        val url = scratch()
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(file(tenant, "EXP-2026-000001", "ACTIVO", "123456789"))
            connection.run(file(tenant, "EXP-2026-000002", "BAJA", "123456789"))
            connection.run(file(tenant, "EXP-2026-000003", "ACTIVO", "555"))
            connection.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            val definition = indexDefinition(connection)
            assertTrue(definition.contains("created_at >="), "the index leaves out the files that existed: $definition")
            // The two old files stay as they were.
            assertEquals(listOf("EXP-2026-000001:123456789", "EXP-2026-000002:123456789"), numbers(connection, tenant, "123456789"))
            // A file created after the migration is held to the number: another one holding it is refused by the index.
            connection.run(file(tenant, "EXP-2026-000004", "ACTIVO", "777"))
            connection.run("SAVEPOINT s")
            assertThrows(SQLException::class.java) { connection.run(file(tenant, "EXP-2026-000005", "ACTIVO", "777")) }
            connection.run("ROLLBACK TO SAVEPOINT s")
            // Withdrawn Altas are outside the index, however many share a number.
            connection.run(file(tenant, "EXP-2026-000006", "ALTA_RETIRADA", "888"))
            connection.run(file(tenant, "EXP-2026-000007", "ALTA_RETIRADA", "888"))
            connection.rollback()
        }
    }

    @Test
    fun `TC-PRL-100-15 with no number twice the index covers every file not withdrawn`() {
        val url = scratch()
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(file(tenant, "EXP-2026-000001", "ACTIVO", "123456789"))
            connection.run(file(tenant, "EXP-2026-000002", "BAJA", null))
            connection.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            assertFalse(indexDefinition(connection).contains("created_at"), "the index covers every file")
            assertEquals(
                listOf("true:true"),
                numbersOf(
                    connection,
                    "SELECT relrowsecurity || ':' || relforcerowsecurity FROM pg_class WHERE relname = 'payroll_employee'",
                ),
                "the migration restores the forced row-level security it lifted for its count",
            )
            connection.run("SAVEPOINT s")
            assertThrows(SQLException::class.java) { connection.run(file(tenant, "EXP-2026-000003", "BAJA", "123456789")) }
            connection.run("ROLLBACK TO SAVEPOINT s")
            connection.run(file(tenant, "EXP-2026-000004", "ALTA_RETIRADA", "123456789"))
            connection.rollback()
        }
    }

    private fun scratch(): String =
        PostgresTestContainer.scratchDatabase("bba_prl_100_14_${UUID.randomUUID().toString().replace("-", "").take(12)}")

    /** A bare file row as the schema before held it; the guards and the foreign keys are not under test here. */
    private fun file(
        tenant: UUID,
        code: String,
        status: String,
        igss: String?,
    ): String {
        val ended = if (status == "BAJA") "DATE '2026-06-30', 'Fin'" else "NULL, NULL"
        return "INSERT INTO payroll_employee (id, tenant_id, employee_id, employee_code, scheme, frequency, position, hire_date, " +
            "termination_date, termination_reason, work_centre, activity, igss_number, branch_id, status, created_by) VALUES " +
            "('${UUID.randomUUID()}', '$tenant', '${UUID.randomUUID()}', '$code', 'SALARIO_FIJO', 'MENSUAL', 'Cargo', DATE '2026-01-01', " +
            "$ended, 'CE1', 'NO_AGRICOLA', ${igss?.let { "'$it'" } ?: "NULL"}, '${UUID.randomUUID()}', '$status', '${UUID.randomUUID()}')"
    }

    private fun indexDefinition(connection: Connection): String =
        connection
            .createStatement()
            .use { st ->
                st.executeQuery("SELECT indexdef FROM pg_indexes WHERE indexname = 'payroll_employee_igss_uq'").use {
                    check(it.next()) { "the index does not exist" }
                    it.getString(1)
                }
            }

    private fun numbers(
        connection: Connection,
        tenant: UUID,
        igss: String,
    ): List<String> =
        connection.createStatement().use { st ->
            st
                .executeQuery(
                    "SELECT employee_code || ':' || igss_number FROM payroll_employee WHERE tenant_id = '$tenant' " +
                        "AND igss_number = '$igss' ORDER BY employee_code",
                ).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private fun numbersOf(
        connection: Connection,
        sql: String,
    ): List<String> =
        connection.createStatement().use { st ->
            st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private companion object {
        /** The migration before this one: the association's disbursement (T-ASOC S4 stage 3). */
        const val BEFORE = "20261219060200"
    }
}
