package com.bbacore.integrations.sal

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID

/**
 * TC-SAL-003-54: T-AR's migration `V20261208220000__sal_sale_receiver_id_kind` gives the sales issued before it their receiver's
 * kind: `CF` for the consumer final's, `NIT` for every other; it restores FORCE and the two triggers it disables; and the restated
 * `sale_receiver_nit_ck` pairs each kind with its shape. On a scratch database migrated to the version before.
 */
class SaleReceiverMigrationTest {
    @Test
    fun `TC-SAL-003-54 the backfill of the receiver's kind`() {
        val url = PostgresTestContainer.scratchDatabase("bba_sal_003_54_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val other = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the schema before held them; the guards and the foreign keys are not under test here.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(sale(tenant, "VTA-2026-000001", "CF", "Consumidor Final", kind = null))
            connection.run(sale(tenant, "VTA-2026-000002", "56781234", "Cliente, S.A.", kind = null))
            // Another company's sale: the backfill reaches every company (FORCE lifted).
            connection.run("INSERT INTO tenant (id, name) VALUES ('$other', 'Dos')")
            connection.run(sale(other, "VTA-2026-000001", "CF", "Consumidor Final", kind = null))
            connection.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf("VTA-2026-000001:CF:1", "VTA-2026-000002:NIT:1"),
                connection.strings(
                    "SELECT number || ':' || receiver_id_kind || ':' || version FROM sale WHERE tenant_id = '$tenant' ORDER BY number",
                ),
                "the kinds, the version untouched",
            )
            assertEquals(
                listOf("CF"),
                connection.strings("SELECT receiver_id_kind FROM sale WHERE tenant_id = '$other'"),
                "another company",
            )
            assertEquals(
                listOf("true O O"),
                connection.strings(
                    "SELECT c.relforcerowsecurity::text || ' ' || g.tgenabled::text || ' ' || k.tgenabled::text FROM pg_class c " +
                        "JOIN pg_trigger g ON g.tgrelid = c.oid AND g.tgname = 'sale_guard_tg' " +
                        "JOIN pg_trigger k ON k.tgrelid = c.oid AND k.tgname = 'sale_check_tg' WHERE c.relname = 'sale'",
                ),
                "FORCE and both triggers restored",
            )
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")

            fun refused(
                number: String,
                nit: String,
                kind: String?,
            ): String? {
                connection.run("SAVEPOINT s")
                val state = runCatching { connection.run(sale(tenant, number, nit, "Receptor", kind)) }.exceptionOrNull()
                connection.run("ROLLBACK TO SAVEPOINT s")
                val error = state as SQLException? ?: return null
                // The check named, so another constraint cannot answer for it.
                val named = error.sqlState == "23514" && error.message!!.contains("sale_receiver_nit_ck")
                return if (named) "23514 sale_receiver_nit_ck" else error.sqlState
            }
            assertEquals(null, refused("VTA-2026-000003", "0101234567890", "CUI"), "a CUI starting with 0")
            assertEquals(null, refused("VTA-2026-000004", "1234567K", "NIT"), "a NIT")
            assertEquals("23514 sale_receiver_nit_ck", refused("VTA-2026-000005", "0101234567890", "NIT"), "a CUI as a NIT")
            assertEquals("23514 sale_receiver_nit_ck", refused("VTA-2026-000006", "123456789", "CUI"), "a CUI of 9 digits")
            assertEquals("23514 sale_receiver_nit_ck", refused("VTA-2026-000007", "CF", "NIT"), "CF as a NIT")
            assertEquals("23514 sale_receiver_nit_ck", refused("VTA-2026-000008", "56781234", "CF"), "a NIT as CF")
            assertEquals("23514 sale_receiver_nit_ck", refused("VTA-2026-000009", "56781234", "DPI"), "another kind")
            assertEquals("23502", refused("VTA-2026-000010", "56781234", null), "no kind: the column has no default")
            connection.rollback()
        }
    }

    private fun sale(
        tenant: UUID,
        number: String,
        nit: String,
        name: String,
        kind: String?,
    ): String {
        val ids = (1..5).map { UUID.randomUUID() }
        val kindColumn = if (kind == null) "" else "receiver_id_kind, "
        val kindValue = if (kind == null) "" else "'$kind', "
        return "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, ${kindColumn}receiver_name, sale_date, due_date, " +
            "stock_date, branch_id, condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, " +
            "vat_total, goods_base, services_base, line_count, entry_id, created_by) VALUES ('${ids[0]}', '$tenant', '$number', " +
            "'${ids[1]}', '$nit', $kindValue'$name', DATE '2026-11-30', DATE '2026-12-30', DATE '2026-11-30', '${ids[2]}', " +
            "'CREDITO', '${ids[3]}', false, 1200, 1120, 0, 1120, 1000, 120, 1000, 0, 1, '${ids[4]}', '${ids[4]}')"
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private companion object {
        /** The migration before T-AR's receiver kind: T-AR's customer segments. */
        const val BEFORE = "20261208210100"
    }
}
