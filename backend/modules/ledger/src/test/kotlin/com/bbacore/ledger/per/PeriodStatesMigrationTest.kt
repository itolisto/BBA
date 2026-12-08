package com.bbacore.ledger.per

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-PER-002-14: slice 13a's migration (`V20261208100100__per_period_states`) makes the open months after the current one with no
 * entry `FUTURE`, in every company, and leaves the others as they were; then FORCE is back on `accounting_period` and
 * `journal_entry` and the period's guard is enabled again. On a scratch database migrated to the version before (db/CLAUDE.md).
 */
class PeriodStatesMigrationTest {
    @Test
    fun `TC-PER-002-14 the years opened before 13a follow BR-PER-006`() {
        val url = PostgresTestContainer.scratchDatabase("bba_per_002_14_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenants = listOf(UUID.randomUUID(), UUID.randomUUID())
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the application left them; the guards are not what this test checks.
            connection.run("SET LOCAL session_replication_role = replica")
            tenants.forEachIndexed { index, t ->
                connection.run("INSERT INTO tenant (id, name) VALUES ('$t', 'Empresa $index')")
                // A past month, open; three months far ahead: one with an entry, one closed, one empty.
                connection.run("INSERT INTO accounting_period (tenant_id, year, month) VALUES ('$t', 2020, 1)")
                val withEntry = UUID.randomUUID()
                connection.run("INSERT INTO accounting_period (id, tenant_id, year, month) VALUES ('$withEntry', '$t', 2098, 2)")
                connection.run(
                    "INSERT INTO accounting_period (tenant_id, year, month, status, closed_at, closed_by) " +
                        "VALUES ('$t', 2098, 3, 'CLOSED', now(), gen_random_uuid())",
                )
                connection.run("INSERT INTO accounting_period (tenant_id, year, month) VALUES ('$t', 2098, 4)")
                connection.run(
                    "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                        "line_count, created_at, created_by, updated_at, updated_by, posting_seq) VALUES (gen_random_uuid(), '$t', " +
                        "'DI-2098-000001', 'DI', 'MANUAL', '2098-02-10', '$withEntry', 'POSTED', 'GTQ', 100, 2, now(), " +
                        "gen_random_uuid(), now(), gen_random_uuid(), nextval('journal_entry_posting_seq'))",
                )
            }
            connection.commit()
        }

        PostgresTestContainer.migrate(url, AFTER)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                (0..1).flatMap { listOf("Empresa $it 2020-1 OPEN 1", "Empresa $it 2098-2 OPEN 1", "Empresa $it 2098-3 CLOSED 1") } +
                    (0..1).map { "Empresa $it 2098-4 FUTURE 2" },
                connection
                    .strings(
                        "SELECT t.name || ' ' || p.year || '-' || p.month || ' ' || p.status || ' ' || p.version " +
                            "FROM accounting_period p JOIN tenant t ON t.id = p.tenant_id ORDER BY p.status <> 'FUTURE' DESC, 1",
                    ),
                "only the empty open month ahead of the calendar is FUTURE, a version higher, in every company",
            )
            assertEquals(
                listOf("accounting_period", "journal_entry"),
                connection.strings(
                    "SELECT relname::text FROM pg_class WHERE relname IN ('accounting_period', 'journal_entry') AND relforcerowsecurity " +
                        "ORDER BY 1",
                ),
                "FORCE is back on",
            )
            assertEquals(
                listOf("accounting_period_guard_tg O"),
                connection.strings(
                    "SELECT tgname::text || ' ' || tgenabled::text FROM pg_trigger WHERE tgname = 'accounting_period_guard_tg'",
                ),
                "the guard is enabled again",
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

    private companion object {
        const val BEFORE = "20261208100000"
        const val AFTER = "20261208100100"
    }
}
