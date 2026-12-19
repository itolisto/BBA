package com.bbacore.payroll.prl

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-PRL-049-10: T-PRL P1's migration `V20261214510100__prl_run_flow_v270` moves the runs the one-step approval posted to the new flow:
 * an APROBADA run that holds its entry becomes CERRADA with its closer and time taken from its approver (the entry is the same, no
 * second one is written), the PAGADA and ANULADA runs that hold an entry get the same stamps, a draft or a discarded run is left
 * alone, and each payment gets its transfer split and the run's number as its reference. The migration refuses to run while a run is
 * EN_APROBACION. On a scratch database migrated to the version before, with the rows as that schema held them.
 */
class PayrollRunFlowMigrationTest {
    @Test
    fun `TC-PRL-049-10 the backfill moves an approved run with its entry to closed, without a second entry`() {
        val url = PostgresTestContainer.scratchDatabase("bba_prl_049_10_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val approver = UUID.randomUUID()
        val entries = (1..3).map { UUID.randomUUID() }
        val ids = (1..5).map { UUID.randomUUID() }
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the schema before held them; the guards and the foreign keys are not under test here.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(run(ids[0], tenant, 1, "APROBADA", approver, entries[0]))
            connection.run(run(ids[1], tenant, 2, "PAGADA", approver, entries[1]))
            connection.run(run(ids[2], tenant, 3, "ANULADA", approver, entries[2]))
            connection.run(run(ids[3], tenant, 4, "BORRADOR", null, null))
            connection.run(run(ids[4], tenant, 5, "DESCARTADA", null, null))
            val bank = UUID.randomUUID()
            // The later migration gives the paid run the bank of its payment: the account is a real row (its ledger account is not under test).
            connection.run(
                "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active, " +
                    "currency) VALUES ('$bank', '$tenant', 'Cuenta demo', 'Banco', 'MONETARIA', '0001', '${UUID.randomUUID()}', true, 'GTQ')",
            )
            connection.run(
                "INSERT INTO payroll_payment (id, tenant_id, run_id, bank_account_id, payment_date, amount, status, entry_id, " +
                    "created_by) VALUES ('${UUID.randomUUID()}', '$tenant', '${ids[1]}', '$bank', DATE '2026-12-01', 100, " +
                    "'PAGADO', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            )
            connection.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf(
                    "NOM-2026-000001:CERRADA:true:true:${entries[0]}",
                    "NOM-2026-000002:PAGADA:true:true:${entries[1]}",
                    "NOM-2026-000003:ANULADA:true:true:${entries[2]}",
                    "NOM-2026-000004:BORRADOR:false:false:null",
                    "NOM-2026-000005:DESCARTADA:false:false:null",
                ),
                connection.strings(
                    "SELECT number || ':' || status || ':' || coalesce((closed_by = approved_by)::text, 'false') || ':' || " +
                        "coalesce((closed_at = approved_at)::text, 'false') || ':' || coalesce(entry_id::text, 'null') " +
                        "FROM payroll_run WHERE tenant_id = '$tenant' ORDER BY number",
                ),
                "an approved run with its entry is closed, the same entry, the closer its approver at the same time",
            )
            assertEquals(
                listOf("0"),
                connection.strings("SELECT count(*)::text FROM journal_entry WHERE tenant_id = '$tenant'"),
                "no entry was written by the migration",
            )
            assertEquals(
                listOf("1"),
                connection.strings(
                    "SELECT version::text FROM payroll_run WHERE tenant_id = '$tenant' AND number = 'NOM-2026-000001'",
                ),
                "the version untouched",
            )
            assertEquals(
                listOf("100:100:NOM-2026-000002"),
                connection.strings(
                    "SELECT amount || ':' || transfer_amount || ':' || transfer_reference FROM payroll_payment WHERE tenant_id = '$tenant'",
                ),
                "the earlier payment went whole by transfer, with the run's number as its reference",
            )
            assertEquals(
                listOf("true:true:O:O:O:O:O"),
                connection.strings(
                    "SELECT (SELECT relforcerowsecurity::text FROM pg_class WHERE relname = 'payroll_run') || ':' || " +
                        "(SELECT relforcerowsecurity::text FROM pg_class WHERE relname = 'payroll_payment') || ':' || " +
                        listOf(
                            "payroll_run" to "payroll_run_guard_tg",
                            "payroll_run" to "payroll_run_check_tg",
                            "payroll_run" to "payroll_run_contribution_tg",
                            "payroll_payment" to "payroll_payment_guard_tg",
                            "payroll_payment" to "payroll_payment_check_tg",
                        ).joinToString(" || ':' || ") { (table, name) -> triggers(table, name) },
                ),
                "FORCE and the five triggers restored",
            )
            // An approved run is closed by a closer who is not its approver: the guard that was off for the backfill is on again.
            connection.autoCommit = false
            val refused =
                runCatching {
                    connection.run("SET LOCAL session_replication_role = origin")
                    connection.run(
                        "SELECT set_config('app.tenant_id', '$tenant', true)",
                    )
                    connection.run("UPDATE payroll_run SET closed_by = prepared_by, version = version + 1 WHERE number = 'NOM-2026-000001'")
                }.exceptionOrNull()
            assertTrue(refused?.message.orEmpty().contains("NOM-2026-000001"), "the guard is back on: $refused")
            connection.rollback()
        }
    }

    @Test
    fun `TC-PRL-049-10 the migration refuses to run while a run is awaiting its approval`() {
        val url = PostgresTestContainer.scratchDatabase("bba_prl_049_11_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(run(UUID.randomUUID(), tenant, 1, "EN_APROBACION", null, null))
            connection.commit()
        }
        val failure = runCatching { PostgresTestContainer.migrate(url) }.exceptionOrNull()
        assertTrue(failure != null, "the migration stops")
        assertTrue(generateSequence(failure) { it.cause }.any { it.message.orEmpty().contains("is still EN_APROBACION") }, "$failure")
    }

    /** A run as the schema before held it: [status] with its stamps, [approver] when it was approved, [entry] when it posted. */
    private fun run(
        id: UUID,
        tenant: UUID,
        n: Int,
        status: String,
        approver: UUID?,
        entry: UUID?,
    ): String {
        val user = UUID.randomUUID()
        val round = if (status in listOf("EN_APROBACION", "APROBADA", "PAGADA", "ANULADA")) "'${UUID.randomUUID()}'" else "NULL"
        val submitted = if (round != "NULL") "'$user'" else "NULL"
        val approved = if (approver != null) "'$approver', now()" else "NULL, NULL"
        val voided = if (status == "ANULADA") "'Error', now(), '${UUID.randomUUID()}'" else "NULL, NULL, NULL"
        return "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, " +
            "validated_by, validated_at, submitted_by, round_id, approved_by, approved_at, entry_id, void_reason, voided_at, voided_by, " +
            "gross, deductions, net, employer_cost, provisions, employee_count, line_count, created_by) VALUES ('$id', '$tenant', " +
            "'NOM-2026-${"%06d".format(
                n,
            )}', '${UUID.randomUUID()}', DATE '2026-11-30', 'ORDINARIA', 'QUINCENAL', '$status', '$user', '$user', now(), " +
            "$submitted, $round, $approved, ${entry?.let { "'$it'" } ?: "NULL"}, $voided, 100, 0, 100, 0, 0, 1, 1, '$user')"
    }

    private fun triggers(
        table: String,
        name: String,
    ) = "(SELECT tgenabled::text FROM pg_trigger WHERE tgrelid = '$table'::regclass AND tgname = '$name')"

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private companion object {
        /** The migration before T-PRL P1's run flow: the approval's two steps (V20261214510000) are applied, the run's flow (V20261214510100) is not. */
        const val BEFORE = "20261214510000"
    }
}
