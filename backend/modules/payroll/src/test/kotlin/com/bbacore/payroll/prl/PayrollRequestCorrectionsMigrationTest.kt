package com.bbacore.payroll.prl

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-PRL-051-15: HR-3 stage B's migration `V20261219046100__prl_request_corrections` gives every change pending before it the value in
 * force it would have seen (`previous_amount`: the salary for SUELDO, the concept of the kind for the others, null for a kind with none
 * and for a change already decided), in every company; it restores FORCE ROW LEVEL SECURITY on the three tables it lifts it from and
 * enables the guard it disables. On a scratch database migrated to the version before.
 */
class PayrollRequestCorrectionsMigrationTest {
    @Test
    fun `TC-PRL-051-15 the backfill of the value a pending change saw`() {
        val url = PostgresTestContainer.scratchDatabase("bba_prl_051_15_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val other = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the schema before held them; the guards and the foreign keys are not under test here.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$other', 'Dos')")
            seed(connection, tenant)
            // Another company's pending salary change: the backfill reaches every company (FORCE lifted).
            val file = UUID.randomUUID()
            connection.run(salary(other, file, "2026-01-01", 300_000, "INGRESO"))
            connection.run(change(other, file, "SUELDO", "PENDIENTE", amount = 350_000, from = "2026-12-01"))
            connection.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf(
                    "BONO_EXTRA:PENDIENTE:-",
                    "COMISION:PENDIENTE:10000",
                    "COTIZACION_INCENTIVO:PENDIENTE:-",
                    "CUOTA_ASOCIACION:PENDIENTE:2500",
                    "INCENTIVO_PRODUCTIVIDAD:PENDIENTE:7500",
                    "PRESTAMO:PENDIENTE:-",
                    "SUELDO:APROBADO:-",
                    "SUELDO:PENDIENTE:450000",
                ),
                connection.strings(
                    "SELECT kind || ':' || status || ':' || coalesce(previous_amount::text, '-') FROM payroll_pay_change " +
                        "WHERE tenant_id = '$tenant' ORDER BY kind, status",
                ),
                "the latest value in force before the date, for a pending change of a kind that has one; nothing else",
            )
            assertEquals(
                listOf("300000:1:1"),
                connection.strings(
                    "SELECT previous_amount::text || ':' || revision || ':' || version FROM payroll_pay_change WHERE tenant_id = '$other'",
                ),
                "another company: its salary in force, the revision and the version untouched",
            )
            assertEquals(
                listOf("payroll_pay_change:true", "payroll_pay_concept:true", "payroll_salary:true"),
                connection.strings(
                    "SELECT relname || ':' || relforcerowsecurity::text FROM pg_class WHERE relname IN " +
                        "('payroll_pay_change', 'payroll_salary', 'payroll_pay_concept') ORDER BY relname",
                ),
                "FORCE restored on the three tables",
            )
            assertEquals(
                listOf("O"),
                connection.strings(
                    "SELECT g.tgenabled::text FROM pg_trigger g JOIN pg_class c ON c.oid = g.tgrelid " +
                        "WHERE c.relname = 'payroll_pay_change' AND g.tgname = 'payroll_pay_change_guard_tg'",
                ),
                "the guard is enabled again",
            )
        }
    }

    /** One company: a file per case, each with the salary or concept in force that its change would have seen. */
    private fun seed(
        connection: Connection,
        tenant: UUID,
    ) {
        val salaried = UUID.randomUUID()
        connection.run(salary(tenant, salaried, "2026-01-01", 400_228, "INGRESO"))
        connection.run(salary(tenant, salaried, "2026-06-01", 450_000, "CAMBIO"))
        // A later salary the change does not see, and one change decided already (no value kept).
        connection.run(salary(tenant, salaried, "2026-12-16", 480_000, "CAMBIO"))
        connection.run(change(tenant, salaried, "SUELDO", "PENDIENTE", amount = 500_000, from = "2026-12-01"))
        val decided = UUID.randomUUID()
        connection.run(salary(tenant, decided, "2026-01-01", 400_228, "INGRESO"))
        connection.run(change(tenant, decided, "SUELDO", "APROBADO", amount = 420_000, from = "2026-12-01"))
        for ((kind, amount) in listOf("COMISION" to 10_000, "INCENTIVO_PRODUCTIVIDAD" to 7_500, "CUOTA_ASOCIACION" to 2_500)) {
            val file = UUID.randomUUID()
            connection.run(concept(tenant, file, kind, "2026-03-01", amount))
            connection.run(change(tenant, file, kind, "PENDIENTE", amount = amount + 1_000, from = "2026-12-01"))
        }
        val none = UUID.randomUUID()
        connection.run(change(tenant, none, "BONO_EXTRA", "PENDIENTE", amount = 5_000, from = "2026-12-01"))
        val incentive = UUID.randomUUID()
        connection.run(change(tenant, incentive, "COTIZACION_INCENTIVO", "PENDIENTE", amount = 0, from = "2026-12-01"))
        val loan = UUID.randomUUID()
        connection.run(change(tenant, loan, "PRESTAMO", "PENDIENTE", amount = 10_000, from = "2026-12-01"))
    }

    private fun salary(
        tenant: UUID,
        file: UUID,
        from: String,
        amount: Long,
        kind: String,
    ): String {
        val reason = if (kind == "INGRESO") "NULL" else "'Ajuste'"
        return "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason, " +
            "created_by) VALUES " +
            "('${UUID.randomUUID()}', '$tenant', '$file', DATE '$from', $amount, '$kind', $reason, " +
            "'${UUID.randomUUID()}')"
    }

    private fun concept(
        tenant: UUID,
        file: UUID,
        kind: String,
        from: String,
        amount: Int,
    ): String =
        "INSERT INTO payroll_pay_concept (id, tenant_id, payroll_employee_id, kind, valid_from, amount, change_id, created_by) VALUES " +
            "('${UUID.randomUUID()}', '$tenant', '$file', '$kind', DATE '$from', $amount, '${UUID.randomUUID()}', '${UUID.randomUUID()}')"

    /** A change as the schema before held it, by a proposer and (when decided) another resolver. */
    private fun change(
        tenant: UUID,
        file: UUID,
        kind: String,
        status: String,
        amount: Int,
        from: String,
    ): String {
        val proposer = UUID.randomUUID()
        val decided = status != "PENDIENTE"
        val extra =
            when (kind) {
                "INCENTIVO_PRODUCTIVIDAD" -> "'Convenio demo', 'Indicador demo'"
                else -> "NULL, NULL"
            }
        val principal = if (kind == "PRESTAMO") "120000" else "NULL"
        val optIn = if (kind == "COTIZACION_INCENTIVO") "true" else "NULL"
        val resolver = if (decided) "'${UUID.randomUUID()}'" else "NULL"
        return "INSERT INTO payroll_pay_change (id, tenant_id, payroll_employee_id, kind, amount, principal, opt_in, effective_from, " +
            "support, agreement, indicator, status, round_id, proposed_by, resolved_by, resolved_at, created_by, updated_by) VALUES " +
            "('${UUID.randomUUID()}', '$tenant', '$file', '$kind', $amount, $principal, $optIn, DATE '$from', 'Acta demo', $extra, " +
            "'$status', '${UUID.randomUUID()}', '$proposer', $resolver, ${if (decided) "now()" else "NULL"}, '$proposer', $resolver)"
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private companion object {
        /** The migration before this one: HR-3 stage A's file changes. */
        const val BEFORE = "20261219046000"
    }
}
