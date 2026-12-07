package com.bbacore.ledger.jrn

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-JRN-004-28: slice 12e's D1 migration (`V20261207100100__jrn_reversal_class`) renames every reversal of every company from `AJ`
 * to `RV` (its type, its number, the number its lines copy) and moves the `AJ` counters to `RV` with their last value, leaving manual
 * entries and other counters as they were; then FORCE is back on the three tables and the three triggers it disabled are enabled
 * again. On a scratch database migrated to the version before, as db/CLAUDE.md asks of a backfill.
 */
class ReversalClassMigrationTest {
    @Test
    fun `TC-JRN-004-28 the migration renames every reversal and its counter to RV`() {
        val url = PostgresTestContainer.scratchDatabase("bba_jrn_004_28_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenants = listOf(UUID.randomUUID(), UUID.randomUUID())
        val originals = tenants.associateWith { UUID.randomUUID() }
        val reversals = tenants.associateWith { UUID.randomUUID() }
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the application left them before 12e; the guards are not what this test checks.
            connection.run("SET LOCAL session_replication_role = replica")
            tenants.forEachIndexed { index, t ->
                val period = UUID.randomUUID()
                val (debit, credit) = UUID.randomUUID() to UUID.randomUUID()
                connection.run("INSERT INTO tenant (id, name) VALUES ('$t', 'Empresa $index')")
                connection.run(
                    "INSERT INTO accounting_period (id, tenant_id, year, month) VALUES ('$period', '$t', 2026, 3)",
                )
                listOf(debit to "111010101", credit to "211010101").forEach { (id, code) ->
                    connection.run(
                        "INSERT INTO account (id, tenant_id, code, name, parent_id, role) VALUES ('$id', '$t', '$code', 'Cuenta', " +
                            "'${UUID.randomUUID()}', 'POSTING')",
                    )
                }
                val original = originals.getValue(t)
                val reversal = reversals.getValue(t)
                connection.entry(t, original, "DI-2026-000001", "DI", "MANUAL", period, null, "VOIDED", reversal)
                connection.entry(t, reversal, "AJ-2026-00000${index + 4}", "AJ", "REVERSAL", period, original, "POSTED", null)
                connection.line(t, original, 1, debit, 100, 0, "DI-2026-000001", period)
                connection.line(t, original, 2, credit, 0, 100, "DI-2026-000001", period)
                connection.line(t, reversal, 1, debit, 0, 100, "AJ-2026-00000${index + 4}", period)
                connection.line(t, reversal, 2, credit, 100, 0, "AJ-2026-00000${index + 4}", period)
                connection.run(
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'DI', 2026, 1), " +
                        "('$t', 'AJ', 2026, ${index + 4}), ('$t', 'AJ', 2025, 9)",
                )
            }
            connection.commit()
        }

        PostgresTestContainer.migrate(url, AFTER)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf(
                    "DI-2026-000001 DI MANUAL",
                    "DI-2026-000001 DI MANUAL",
                    "RV-2026-000004 RV REVERSAL",
                    "RV-2026-000005 RV REVERSAL",
                ),
                connection.strings("SELECT number || ' ' || type || ' ' || origin FROM journal_entry ORDER BY 1"),
                "every company's reversal is renamed; the manual entries are not",
            )
            assertEquals(
                listOf("DI-2026-000001", "DI-2026-000001", "DI-2026-000001", "DI-2026-000001", "RV-2026-000004", "RV-2026-000004") +
                    listOf("RV-2026-000005", "RV-2026-000005"),
                connection.strings("SELECT entry_number FROM journal_entry_line ORDER BY 1"),
                "the lines copy their entry's new number",
            )
            assertEquals(
                listOf("DI 2026 1", "DI 2026 1", "RV 2025 9", "RV 2025 9", "RV 2026 4", "RV 2026 5"),
                connection.strings("SELECT type || ' ' || year || ' ' || last_value FROM number_sequence ORDER BY 1"),
                "the AJ counters become RV with their last value",
            )
            assertEquals(
                listOf("journal_entry", "journal_entry_line", "number_sequence"),
                connection.strings(
                    "SELECT relname::text FROM pg_class WHERE relname IN ('journal_entry', 'journal_entry_line', 'number_sequence') " +
                        "AND relforcerowsecurity ORDER BY 1",
                ),
                "FORCE is back on the three tables",
            )
            assertEquals(
                listOf("journal_entry_line_append_only_tg O", "journal_entry_void_only_tg O", "number_sequence_step_tg O"),
                connection.strings(
                    "SELECT tgname::text || ' ' || tgenabled::text FROM pg_trigger WHERE tgname IN ('journal_entry_void_only_tg', " +
                        "'journal_entry_line_append_only_tg', 'number_sequence_step_tg') ORDER BY 1",
                ),
                "the three triggers are enabled again",
            )
            assertEquals(
                listOf("(type = 'RV'::text)"),
                connection.strings(
                    "SELECT pg_get_expr(i.indpred, i.indrelid) FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid " +
                        "WHERE c.relname = 'journal_entry_reversal_idx'",
                ),
                "the reversals' index serves type RV",
            )
        }
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        }

    @Suppress("LongParameterList")
    private fun Connection.entry(
        tenant: UUID,
        id: UUID,
        number: String,
        type: String,
        origin: String,
        period: UUID,
        reversalOf: UUID?,
        status: String,
        reversedBy: UUID?,
    ) = run(
        "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
            "reference, reversal_of, reversed_by, void_reason, created_at, created_by, updated_at, updated_by, posting_seq) VALUES " +
            "('$id', '$tenant', '$number', '$type', '$origin', '2026-03-10', '$period', '$status', 'GTQ', 100, 2, " +
            (if (reversalOf != null) "'DI-2026-000001', '$reversalOf'" else "NULL, NULL") + ", " +
            (if (reversedBy != null) "'$reversedBy', 'error'" else "NULL, NULL") +
            ", now(), gen_random_uuid(), now(), gen_random_uuid(), nextval('journal_entry_posting_seq'))",
    )

    @Suppress("LongParameterList")
    private fun Connection.line(
        tenant: UUID,
        entry: UUID,
        lineNo: Int,
        account: UUID,
        debit: Long,
        credit: Long,
        number: String,
        period: UUID,
    ) = run(
        "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id, entry_number, " +
            "posting_seq) VALUES ('$tenant', '$entry', $lineNo, '$account', $debit, $credit, '2026-03-10', '$period', '$number', 1)",
    )

    private companion object {
        const val BEFORE = "20261207100000"
        const val AFTER = "20261207100100"
    }
}
