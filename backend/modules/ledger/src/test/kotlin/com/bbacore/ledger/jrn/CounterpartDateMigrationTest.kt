package com.bbacore.ledger.jrn

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-JRN-004-34: slice 12e stage 1b's migration (`V20261207110000__jrn_later_reversal_book_lines`) gives every voided entry its
 * reversal's date and every reversal its original's, in every company, and leaves every other entry without one; then FORCE is back
 * on `journal_entry`, the void-only guard it disabled is enabled again, and the new trigger is in place. On a scratch database
 * migrated to the version before, as db/CLAUDE.md asks of a backfill (db-reviewer 2026-12-07).
 */
class CounterpartDateMigrationTest {
    @Test
    fun `TC-JRN-004-34 the migration gives each pair its counterpart's date`() {
        val url = PostgresTestContainer.scratchDatabase("bba_jrn_004_34_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenants = listOf(UUID.randomUUID(), UUID.randomUUID())
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the application left them; the guards are not what this test checks.
            connection.run("SET LOCAL session_replication_role = replica")
            tenants.forEachIndexed { index, t ->
                val period = UUID.randomUUID()
                connection.run("INSERT INTO tenant (id, name) VALUES ('$t', 'Empresa $index')")
                connection.run("INSERT INTO accounting_period (id, tenant_id, year, month) VALUES ('$period', '$t', 2026, 3)")
                val (original, reversal) = UUID.randomUUID() to UUID.randomUUID()
                // Company 0: a reversal two days later; company 1: one of the same date.
                connection.entry(t, original, "DI-2026-000001", "DI", "MANUAL", period, "2026-03-10", null, "VOIDED", reversal)
                val reversalDate = if (index == 0) "2026-03-12" else "2026-03-10"
                connection.entry(t, reversal, "RV-2026-000001", "RV", "REVERSAL", period, reversalDate, original, "POSTED", null)
                connection.entry(t, UUID.randomUUID(), "DI-2026-000002", "DI", "MANUAL", period, "2026-03-11", null, "POSTED", null)
            }
            connection.commit()
        }

        PostgresTestContainer.migrate(url, AFTER)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf(
                    "Empresa 0 DI-2026-000001 2026-03-12",
                    "Empresa 0 DI-2026-000002 -",
                    "Empresa 0 RV-2026-000001 2026-03-10",
                    "Empresa 1 DI-2026-000001 2026-03-10",
                    "Empresa 1 DI-2026-000002 -",
                    "Empresa 1 RV-2026-000001 2026-03-10",
                ),
                connection.strings(
                    "SELECT t.name || ' ' || e.number || ' ' || coalesce(e.counterpart_date::text, '-') FROM journal_entry e " +
                        "JOIN tenant t ON t.id = e.tenant_id ORDER BY 1",
                ),
                "each voided entry carries its reversal's date and each reversal its original's, in every company; no other entry",
            )
            assertEquals(
                listOf("journal_entry"),
                connection.strings("SELECT relname::text FROM pg_class WHERE relname = 'journal_entry' AND relforcerowsecurity"),
                "FORCE is back on",
            )
            assertEquals(
                listOf("journal_entry_counterpart_date_tg O", "journal_entry_void_only_tg O"),
                connection.strings(
                    "SELECT tgname::text || ' ' || tgenabled::text FROM pg_trigger WHERE tgname IN ('journal_entry_void_only_tg', " +
                        "'journal_entry_counterpart_date_tg') ORDER BY 1",
                ),
                "the void-only guard is enabled again and the new trigger is in place",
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
        date: String,
        reversalOf: UUID?,
        status: String,
        reversedBy: UUID?,
    ) = run(
        "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
            "reference, reversal_of, reversed_by, void_reason, created_at, created_by, updated_at, updated_by, posting_seq) VALUES " +
            "('$id', '$tenant', '$number', '$type', '$origin', '$date', '$period', '$status', 'GTQ', 100, 2, " +
            (if (reversalOf != null) "'DI-2026-000001', '$reversalOf'" else "NULL, NULL") + ", " +
            (if (reversedBy != null) "'$reversedBy', 'error'" else "NULL, NULL") +
            ", now(), gen_random_uuid(), now(), gen_random_uuid(), nextval('journal_entry_posting_seq'))",
    )

    private companion object {
        const val BEFORE = "20261207100200"
        const val AFTER = "20261207110000"
    }
}
