package com.bbacore.ledger.jrn

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-JRN-001-54: slice 13b's migration (`V20261209100000__jrn_posting_date`) gives every document's entry, posted or voided, its own
 * date as its document's date, in every company, and leaves manual entries and reversals without one; then FORCE is back on
 * `journal_entry` and the void-only guard it disabled is enabled again. On a scratch database migrated to the version before, as
 * db/CLAUDE.md asks of a backfill (db-reviewer 2026-12-08, W1).
 */
class PostingDateMigrationTest {
    @Test
    fun `TC-JRN-001-54 the migration gives each document's entry its own date as the document's`() {
        val url = PostgresTestContainer.scratchDatabase("bba_jrn_001_54_${UUID.randomUUID().toString().replace("-", "").take(12)}")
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
                val (voided, reversal) = UUID.randomUUID() to UUID.randomUUID()
                connection.entry(
                    t,
                    UUID.randomUUID(),
                    "IN-2026-000001",
                    "IN",
                    "TREASURY",
                    period,
                    "2026-03-0${index + 2}",
                    null,
                    "POSTED",
                    null,
                    true,
                )
                connection.entry(t, voided, "IN-2026-000002", "IN", "TREASURY", period, "2026-03-11", null, "VOIDED", reversal, true)
                connection.entry(t, reversal, "RV-2026-000001", "RV", "REVERSAL", period, "2026-03-11", voided, "POSTED", null, false)
                connection.entry(t, UUID.randomUUID(), "DI-2026-000001", "DI", "MANUAL", period, "2026-03-12", null, "POSTED", null, false)
            }
            connection.commit()
        }

        PostgresTestContainer.migrate(url, AFTER)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf(
                    "Empresa 0 DI-2026-000001 -",
                    "Empresa 0 IN-2026-000001 2026-03-02",
                    "Empresa 0 IN-2026-000002 2026-03-11",
                    "Empresa 0 RV-2026-000001 -",
                    "Empresa 1 DI-2026-000001 -",
                    "Empresa 1 IN-2026-000001 2026-03-03",
                    "Empresa 1 IN-2026-000002 2026-03-11",
                    "Empresa 1 RV-2026-000001 -",
                ),
                connection.strings(
                    "SELECT t.name || ' ' || e.number || ' ' || coalesce(e.document_date::text, '-') FROM journal_entry e " +
                        "JOIN tenant t ON t.id = e.tenant_id ORDER BY 1",
                ),
                "each document's entry, posted or voided, carries its own date in every company; no manual entry or reversal",
            )
            assertEquals(
                listOf("journal_entry"),
                connection.strings("SELECT relname::text FROM pg_class WHERE relname = 'journal_entry' AND relforcerowsecurity"),
                "FORCE is back on",
            )
            assertEquals(
                listOf("journal_entry_void_only_tg O"),
                connection.strings(
                    "SELECT tgname::text || ' ' || tgenabled::text FROM pg_trigger WHERE tgname = 'journal_entry_void_only_tg'",
                ),
                "the void-only guard is enabled again",
            )
            assertEquals(
                listOf("journal_entry_document_date_ck true"),
                connection.strings(
                    "SELECT conname::text || ' ' || convalidated::text FROM pg_constraint WHERE conname = 'journal_entry_document_date_ck'",
                ),
                "the check is validated",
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
        document: Boolean,
    ) = run(
        "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
            "reference, reversal_of, reversed_by, void_reason, document_type, document_id, document_purpose, created_at, created_by, " +
            "updated_at, updated_by, posting_seq) VALUES " +
            "('$id', '$tenant', '$number', '$type', '$origin', '$date', '$period', '$status', 'GTQ', 100, 2, " +
            (if (reversalOf != null) "'IN-2026-000002', '$reversalOf'" else "NULL, NULL") + ", " +
            (if (reversedBy != null) "'$reversedBy', 'error'" else "NULL, NULL") + ", " +
            (if (document) "'BANK_MOVEMENT', gen_random_uuid(), 'MAIN'" else "NULL, NULL, NULL") +
            ", now(), gen_random_uuid(), now(), gen_random_uuid(), nextval('journal_entry_posting_seq'))",
    )

    private companion object {
        const val BEFORE = "20261209000100"
        const val AFTER = "20261209100000"
    }
}
