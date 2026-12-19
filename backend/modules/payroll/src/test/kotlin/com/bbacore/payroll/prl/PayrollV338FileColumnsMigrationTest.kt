package com.bbacore.payroll.prl

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID

/**
 * TC-PRL-003-14: `V20261219000100__prl_v338_file_columns` (slice PRL-0 of T-PRL-HR; BR-PRL-070). On a scratch database migrated to the
 * version before, with the files as that schema held them: every existing file, a terminated one included, keeps both contract
 * permissions (`true`) with no row update (the file's guard bars any change to a `BAJA` file, and its version stays), takes the
 * `AUTOMATICO` method and no names or licence status; a file inserted after the migration starts with both permissions off; and the
 * database refuses a lone name, a bad method, a bad licence status and a licence number with the status `NO`.
 */
class PayrollV338FileColumnsMigrationTest {
    @Test
    fun `TC-PRL-003-14 existing files keep both permissions, a new file starts with them off, the database keeps the shape`() {
        val url = PostgresTestContainer.scratchDatabase("bba_prl_003_14_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val active = UUID.randomUUID()
        val ended = UUID.randomUUID()
        val fresh = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { db ->
            db.autoCommit = false
            // The rows as the schema before held them; the guards and the foreign keys are not under test here.
            db.run("SET LOCAL session_replication_role = replica")
            db.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            db.run(file(tenant, active, "G-1", ""))
            db.run(file(tenant, ended, "G-2", ", termination_date, termination_reason", "'BAJA'", ", DATE '2026-05-01', 'Renuncia'"))
            db.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { db ->
            db.autoCommit = false
            db.run("SET LOCAL session_replication_role = replica")
            assertEquals(
                listOf("G-1:true:true:AUTOMATICO:null:null:null:1", "G-2:true:true:AUTOMATICO:null:null:null:1"),
                db.strings(
                    "SELECT employee_code || ':' || overtime_allowed || ':' || productivity_allowed || ':' || isr_method || ':' || " +
                        "coalesce(given_names, 'null') || ':' || coalesce(surnames, 'null') || ':' || " +
                        "coalesce(licence_status, 'null') || ':' || version FROM payroll_employee WHERE tenant_id = '$tenant' ORDER BY employee_code",
                ),
                "an existing file keeps both permissions and its version, a terminated file included",
            )
            // A file written after the migration, naming no new column: both permissions off, the system's projection.
            db.run(file(tenant, fresh, "G-3", ""))
            assertEquals(
                listOf("false:false:AUTOMATICO"),
                db.strings(
                    "SELECT overtime_allowed || ':' || productivity_allowed || ':' || isr_method FROM payroll_employee WHERE id = '$fresh'",
                ),
            )
            db.commit()
            db.autoCommit = true

            fun refused(set: String): String =
                (
                    runCatching {
                        db.run("UPDATE payroll_employee SET $set, version = version + 1 WHERE id = '$fresh'")
                    }.exceptionOrNull() as SQLException?
                )?.message ?: error("not refused: $set")
            assertTrue(refused("given_names = 'Ana'").contains("payroll_employee_names_ck"), "a lone given name")
            assertTrue(refused("surnames = 'Demo'").contains("payroll_employee_names_ck"), "a lone surname")
            assertTrue(refused("given_names = ' Ana', surnames = 'Demo'").contains("payroll_employee_given_names_ck"), "surrounding space")
            val long = refused("given_names = repeat('x', 121), surnames = 'Demo'")
            assertTrue(long.contains("payroll_employee_given_names_ck"), "121 characters")
            assertTrue(refused("isr_method = 'MANUAL'").contains("payroll_employee_isr_method_ck"), "an unknown method")
            assertTrue(refused("licence_status = 'TAL VEZ'").contains("payroll_employee_licence_status_ck"), "an unknown status")
            assertTrue(
                refused("licence_status = 'NO', licence_number = 'L-1'").contains("payroll_employee_licence_status_number_ck"),
                "a licence number with the status NO",
            )
            // What the guards allow.
            db.run(
                "UPDATE payroll_employee SET given_names = 'Ana', surnames = 'Demo', isr_method = 'OPERADOR', licence_status = 'SI', " +
                    "licence_number = 'L-1', overtime_allowed = true, version = version + 1 WHERE id = '$fresh'",
            )
        }
    }

    private fun file(
        tenant: UUID,
        id: UUID,
        code: String,
        extraColumns: String,
        status: String = "'ACTIVO'",
        extraValues: String = "",
    ) = "INSERT INTO payroll_employee (id, tenant_id, employee_id, employee_code, scheme, frequency, position, hire_date, work_centre, " +
        "activity, branch_id, status$extraColumns) VALUES ('$id', '$tenant', '${UUID.randomUUID()}', '$code', 'TURNOS', 'QUINCENAL', " +
        "'Agente de seguridad', DATE '2026-02-01', 'CE1', 'NO_AGRICOLA', '${UUID.randomUUID()}', $status$extraValues)"

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private companion object {
        /** The newest migration before PRL-0's: the budget goal (V20261214590300). */
        const val BEFORE = "20261214590300"
    }
}
