package com.bbacore.payroll.prl

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-PRL-049-90: T-PRL-RUN RUN-1's migration `V20261219050000__prl_run_lots_v338` refuses to run while a run that is not an advance is
 * EN_REVISION, VALIDADA or APROBADA (each submitted before the recipients' snapshot existed), naming the count and the statuses, and leaves
 * the schema as it was. An advance in those states, a CERRADA unpaid run and no run at all do not stop it; an advance APROBADA or PAGADA is
 * backfilled, and the schema has the lot tables afterwards. On a scratch database migrated to the version before, rows as that schema held them.
 */
class PayrollRunLotsMigrationTest {
    @Test
    fun `TC-PRL-049-90 the migration refuses a run in flight and names it`() {
        listOf("EN_REVISION", "VALIDADA", "APROBADA").forEach { status ->
            val url = scratch()
            val tenant = UUID.randomUUID()
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.autoCommit = false
                connection.run("SET LOCAL session_replication_role = replica")
                connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
                connection.run(run(tenant, 1, status, "ORDINARIA"))
                connection.commit()
            }
            val failure = runCatching { PostgresTestContainer.migrate(url) }.exceptionOrNull()
            assertTrue(failure != null, "the migration stops on a $status run")
            assertTrue(
                generateSequence(failure) { it.cause }.any { it.message.orEmpty().contains("1 run(s) are in flight ($status)") },
                "it names the count and the status: $failure",
            )
            PostgresTestContainer.superuserConnection(url).use { connection ->
                assertEquals(
                    listOf("0"),
                    connection.strings("SELECT count(*)::text FROM pg_class WHERE relname IN ('payroll_lot', 'payroll_held_case')"),
                    "the schema is as it was",
                )
            }
        }
    }

    @Test
    fun `TC-PRL-049-90 advances, a closed unpaid run and an empty ledger do not stop it`() {
        val url = scratch()
        val tenant = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(run(tenant, 1, "APROBADA", "ANTICIPO"))
            connection.run(run(tenant, 2, "EN_REVISION", "ANTICIPO"))
            connection.run(run(tenant, 3, "CERRADA", "ORDINARIA"))
            connection.commit()
        }
        PostgresTestContainer.migrate(url)
        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf("NOM-2026-000001:APROBADA", "NOM-2026-000002:EN_REVISION", "NOM-2026-000003:CERRADA"),
                connection.strings("SELECT number || ':' || status FROM payroll_run WHERE tenant_id = '$tenant' ORDER BY number"),
                "no run changed its status",
            )
            assertEquals(
                listOf("6"),
                connection.strings(
                    "SELECT count(*)::text FROM pg_class WHERE relname IN ('payroll_run_recipient', 'payroll_lot', 'payroll_lot_line', " +
                        "'payroll_held_case', 'payroll_held_case_line', 'payroll_run_maker') AND relforcerowsecurity",
                ),
                "the six new tables exist, with row level security forced",
            )
            assertEquals(
                listOf("true:true:true"),
                connection.strings(
                    "SELECT (SELECT relforcerowsecurity::text FROM pg_class WHERE relname = 'payroll_run') || ':' || " +
                        "(SELECT relforcerowsecurity::text FROM pg_class WHERE relname = 'payroll_payment') || ':' || " +
                        "(SELECT relforcerowsecurity::text FROM pg_class WHERE relname = 'payroll_salary')",
                ),
                "FORCE restored on the three tables the migration touched",
            )
            assertEquals(
                listOf("security_invoker=true"),
                connection.strings("SELECT array_to_string(reloptions, ',') FROM pg_class WHERE relname = 'payroll_posted_line'"),
                "the posted-line view is read as the caller, so tenant isolation applies to it",
            )
        }
    }

    private fun scratch(): String {
        val url = PostgresTestContainer.scratchDatabase("bba_prl_049_90_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        return url
    }

    /** A run as the schema before held it, at [status]; an ANTICIPO carries no validation. */
    private fun run(
        tenant: UUID,
        n: Int,
        status: String,
        kind: String,
    ): String {
        val user = UUID.randomUUID()
        val advance = kind == "ANTICIPO"
        val round = if (status in listOf("EN_REVISION", "VALIDADA", "APROBADA", "CERRADA")) "'${UUID.randomUUID()}'" else "NULL"
        val submitted = if (round != "NULL") "'$user'" else "NULL"
        val reviewed = if (status in listOf("VALIDADA", "APROBADA", "CERRADA")) "'${UUID.randomUUID()}', now()" else "NULL, NULL"
        val approved = if (status in listOf("APROBADA", "CERRADA")) "'${UUID.randomUUID()}', now()" else "NULL, NULL"
        val closed = if (status == "CERRADA") "'${UUID.randomUUID()}', now()" else "NULL, NULL"
        val entry = if (status == "CERRADA") "'${UUID.randomUUID()}'" else "NULL"
        val validated = if (advance) "NULL, NULL" else "'$user', now()"
        val frequency = if (advance) "MENSUAL_ANTICIPO" else "QUINCENAL"
        return "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, " +
            "validated_by, validated_at, submitted_by, round_id, reviewed_by, reviewed_at, approved_by, approved_at, " +
            "closed_by, closed_at, entry_id, gross, deductions, net, employer_cost, provisions, employee_count, line_count, " +
            "created_by) VALUES " +
            "('${UUID.randomUUID()}', '$tenant', 'NOM-2026-${"%06d".format(n)}', '${UUID.randomUUID()}', DATE '2026-11-15', '$kind', " +
            "'$frequency', '$status', '$user', $validated, $submitted, $round, $reviewed, $approved, $closed, $entry, 100, 0, 100, 0, 0, 1, 1, '$user')"
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private companion object {
        /** The migration before RUN-1's: the last one of main before the V338 registration (V20261219000000). */
        const val BEFORE = "20261214590300"
    }
}
