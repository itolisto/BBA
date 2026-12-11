package com.bbacore.integrations.pos

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID

/**
 * TC-POS-005-19: slice 15b stage 4's migration `V20261210140400__pos_cash_shortage_bearer` gives the sessions closed with a shortage
 * before it their bearer, the company (they posted it to CASH_DIFFERENCE), in every company and nothing else; it restores FORCE and
 * the two triggers it disables; and `cash_session_shortage_bearer_ck` holds the bearer to a closed shortage. On a scratch database
 * migrated to the version before.
 */
class CashShortageBearerMigrationTest {
    @Test
    fun `TC-POS-005-19 the backfill of the shortage's bearer`() {
        val url = PostgresTestContainer.scratchDatabase("bba_pos_005_19_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val other = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the schema before held them; the guards and the foreign keys are not under test here.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(session(tenant, "CAJ-2026-000001", "CERRADA", difference = -1_000))
            connection.run(session(tenant, "CAJ-2026-000002", "CERRADA", difference = 500))
            connection.run(session(tenant, "CAJ-2026-000003", "CERRADA", difference = 0))
            connection.run(session(tenant, "CAJ-2026-000004", "EN_REVISION", difference = -20_000))
            connection.run(session(tenant, "CAJ-2026-000005", "ABIERTA", difference = null))
            // Another company's closed shortage: the backfill reaches every company (FORCE lifted).
            connection.run("INSERT INTO tenant (id, name) VALUES ('$other', 'Dos')")
            connection.run(session(other, "CAJ-2026-000001", "CERRADA", difference = -300))
            connection.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf(
                    "CAJ-2026-000001:COMPANY:2",
                    "CAJ-2026-000002:-:2",
                    "CAJ-2026-000003:-:2",
                    "CAJ-2026-000004:-:2",
                    "CAJ-2026-000005:-:1",
                ),
                connection.strings(
                    "SELECT number || ':' || coalesce(shortage_bearer, '-') || ':' || version FROM cash_session " +
                        "WHERE tenant_id = '$tenant' ORDER BY number",
                ),
                "the company bears the closed shortage alone, the version untouched",
            )
            assertEquals(
                listOf("COMPANY"),
                connection.strings("SELECT shortage_bearer FROM cash_session WHERE tenant_id = '$other'"),
                "another company",
            )
            assertEquals(
                listOf("true O O"),
                connection.strings(
                    "SELECT c.relforcerowsecurity::text || ' ' || g.tgenabled::text || ' ' || k.tgenabled::text FROM pg_class c " +
                        "JOIN pg_trigger g ON g.tgrelid = c.oid AND g.tgname = 'cash_session_guard_tg' " +
                        "JOIN pg_trigger k ON k.tgrelid = c.oid AND k.tgname = 'cash_session_check_tg' WHERE c.relname = 'cash_session'",
                ),
                "FORCE and both triggers restored",
            )
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")

            fun refused(
                number: String,
                bearer: String?,
            ): String? {
                connection.run("SAVEPOINT s")
                val value = bearer?.let { "'$it'" } ?: "NULL"
                val state =
                    runCatching {
                        connection.run(
                            "UPDATE cash_session SET shortage_bearer = $value WHERE tenant_id = '$tenant' AND number = '$number'",
                        )
                    }.exceptionOrNull()
                connection.run("ROLLBACK TO SAVEPOINT s")
                val error = state as SQLException? ?: return null
                // The check named, so another constraint cannot answer for it.
                val named = error.sqlState == "23514" && error.message!!.contains("cash_session_shortage_bearer")
                return if (named) "23514 ${if (error.message!!.contains("_value_ck")) "value" else "bearer"}" else error.sqlState
            }
            assertEquals(null, refused("CAJ-2026-000001", "CASHIER"), "a closed shortage, the cashier's")
            assertEquals("23514 bearer", refused("CAJ-2026-000001", null), "a closed shortage with no bearer")
            assertEquals("23514 bearer", refused("CAJ-2026-000002", "COMPANY"), "an overage")
            assertEquals("23514 bearer", refused("CAJ-2026-000003", "COMPANY"), "a balanced close")
            assertEquals("23514 bearer", refused("CAJ-2026-000004", "CASHIER"), "a shortage in review")
            assertEquals("23514 bearer", refused("CAJ-2026-000005", "COMPANY"), "an open session")
            assertEquals("23514 value", refused("CAJ-2026-000001", "SUPERVISOR"), "another bearer")
            connection.rollback()
        }
    }

    /** A session as the schema before held it; [difference] null for an open one, the count from it on a float of 50 000. */
    private fun session(
        tenant: UUID,
        number: String,
        status: String,
        difference: Long?,
    ): String {
        val ids = (1..4).map { UUID.randomUUID() }
        val cashier = ids[1]
        if (difference == null) {
            return "INSERT INTO cash_session (id, tenant_id, number, branch_id, cashier_id, opening_date, opened_at, opening_float, " +
                "created_by) VALUES ('${ids[0]}', '$tenant', '$number', '${ids[2]}', '$cashier', DATE '2026-12-01', now(), 50000, " +
                "'$cashier')"
        }
        val entry = if (status == "CERRADA" && difference != 0L) "'${ids[3]}'" else "NULL"
        val notes = if (difference != 0L) "'Diferencia'" else "NULL"
        return "INSERT INTO cash_session (id, tenant_id, number, branch_id, cashier_id, opening_date, opened_at, opening_float, status, " +
            "cash_sales, cash_receipts, card_sales, deposits, expected_cash, counted_cash, difference, close_notes, closed_at, " +
            "closed_by, close_date, close_entry_id, created_by, updated_by, version) VALUES ('${ids[0]}', '$tenant', '$number', " +
            "'${ids[2]}', '$cashier', DATE '2026-12-01', now(), 50000, '$status', 0, 0, 0, 0, 50000, ${50_000 + difference}, " +
            "$difference, $notes, now(), '$cashier', DATE '2026-12-01', $entry, '$cashier', '$cashier', 2)"
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private companion object {
        /** The migration before the bearer: the roles CASH_SHORTAGE_RECEIVABLE and CASH_OVERAGE. */
        const val BEFORE = "20261210140300"
    }
}
