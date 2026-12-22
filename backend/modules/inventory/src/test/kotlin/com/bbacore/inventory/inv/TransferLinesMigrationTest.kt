package com.bbacore.inventory.inv

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-INV-044-03: `V20261221200000__inv_transfer_lines` turns every transfer recorded before it into a transfer of one line (its
 * product, its quantity, its value when completed) in every company, keeps the columns the lines replace NULLable and deprecated
 * (their drop waits for the user, B-058), and leaves FORCE on both tables. On a scratch database migrated to the version before,
 * as db/CLAUDE.md asks of a backfill.
 */
class TransferLinesMigrationTest {
    @Test
    fun `TC-INV-044-03 a transfer recorded before the revision becomes a transfer of one line`() {
        val url = PostgresTestContainer.scratchDatabase("bba_inv_044_03_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenants = listOf(UUID.randomUUID(), UUID.randomUUID())
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the application left them; the guards are not what this test checks.
            connection.run("SET LOCAL session_replication_role = replica")
            tenants.forEachIndexed { index, t ->
                val product = UUID.randomUUID()
                connection.run("INSERT INTO tenant (id, name) VALUES ('$t', 'Empresa $index')")
                connection.run(
                    "INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$product', '$t', 'P-1', 'Producto', 'PRODUCTO')",
                )
                val origin = UUID.randomUUID()
                val destination = UUID.randomUUID()
                connection.transfer(t, "TRA-2026-00000${index + 1}", origin, destination, product, 6000, "PENDIENTE", null)
                connection.transfer(t, "TRA-2026-00001${index + 1}", origin, destination, product, 2500, "COMPLETADO", 1260)
            }
            connection.commit()
        }

        PostgresTestContainer.migrate(url, AFTER)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf(
                    "TRA-2026-000001 1 6000 null",
                    "TRA-2026-000002 1 6000 null",
                    "TRA-2026-000011 1 2500 1260",
                    "TRA-2026-000012 1 2500 1260",
                ),
                connection.strings(
                    "SELECT t.number || ' ' || l.line_no || ' ' || l.quantity || ' ' || coalesce(l.value::text, 'null') " +
                        "FROM stock_transfer t JOIN stock_transfer_line l ON l.tenant_id = t.tenant_id AND l.transfer_id = t.id ORDER BY 1",
                ),
                "every transfer has its one line, the completed ones with their value",
            )
            assertEquals(
                listOf("1", "1", "1", "1"),
                connection.strings("SELECT line_count::text FROM stock_transfer ORDER BY number"),
            )
            assertEquals(
                listOf("product_id YES deprecated by UX-31", "quantity YES deprecated by UX-31"),
                connection.strings(
                    "SELECT c.column_name || ' ' || c.is_nullable || ' ' || left(coalesce(col_description('stock_transfer'::regclass, " +
                        "c.ordinal_position), ''), 19) FROM information_schema.columns c WHERE c.table_name = 'stock_transfer' " +
                        "AND c.column_name IN ('product_id', 'quantity') ORDER BY c.column_name",
                ),
                "the columns the lines replace are kept, NULLable and deprecated",
            )
            assertEquals(
                listOf("false", "false"),
                connection.strings(
                    "SELECT has_column_privilege('bba_app', 'stock_transfer', c, 'INSERT')::text " +
                        "FROM unnest(ARRAY['product_id', 'quantity']) c",
                ),
                "the application role writes neither",
            )
            assertEquals(
                listOf("stock_transfer", "stock_transfer_line"),
                connection.strings(
                    "SELECT relname::text FROM pg_class WHERE relname IN ('stock_transfer', 'stock_transfer_line') " +
                        "AND relrowsecurity AND relforcerowsecurity ORDER BY 1",
                ),
                "RLS is enabled and forced on both tables",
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
    private fun Connection.transfer(
        tenant: UUID,
        number: String,
        origin: UUID,
        destination: UUID,
        product: UUID,
        quantity: Long,
        status: String,
        value: Long?,
    ) {
        val round = UUID.randomUUID()
        val id = UUID.randomUUID()
        run(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, status, step_count, opened_at, closed_at) " +
                "VALUES ('$round', '$tenant', 'STOCK_TRANSFER', '$id', 1, '${if (value != null) "APPROVED" else "OPEN"}', 1, now(), " +
                "${if (value != null) "now()" else "NULL"})",
        )
        run(
            "INSERT INTO stock_transfer (id, tenant_id, number, requested_on, origin_branch_id, destination_branch_id, " +
                "product_id, quantity, status, current_round_id, value, completed_on) " +
                "VALUES ('$id', '$tenant', '$number', '2026-03-10', '$origin', '$destination', '$product', $quantity, " +
                "'$status', '$round', ${value ?: "NULL"}, ${if (value != null) "'2026-03-11'" else "NULL"})",
        )
    }

    private companion object {
        const val BEFORE = "20261219062400"
        const val AFTER = "20261221200000"
    }
}
