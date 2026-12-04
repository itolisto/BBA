package com.bbacore.inventory.inv

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-INV-005-18: slice 12b's migration (`V20261203100000__inv_product_inventory_fixed`) fixes every product that already moved on
 * the account the INVENTORY role names in its company, where its stock was posted (BR-INV-015), overwriting an own account slice
 * 12a let it name; a product that never moved, a service, and a company whose role names none are left as they are. On a scratch
 * database migrated to the version before, as db/CLAUDE.md asks of a backfill.
 */
class InventoryFixedMigrationTest {
    @Test
    fun `TC-INV-005-18 the migration fixes the products that already moved on the role's account`() {
        val url = PostgresTestContainer.scratchDatabase("bba_inv_005_18_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val (t1, t2, t3) = Triple(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        val (role1, own1, role2) = Triple(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        val moved = UUID.randomUUID()
        val movedOwn = UUID.randomUUID() // named its own account in slice 12a, after its stock was posted on the role's
        val still = UUID.randomUUID()
        val service = UUID.randomUUID()
        val other = UUID.randomUUID() // the second company's
        val roleless = UUID.randomUUID() // a company whose role names no account
        val (t4, own4) = UUID.randomUUID() to UUID.randomUUID()
        val cleared = UUID.randomUUID() // a company whose role row was cleared to no account, the product naming its own
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the earlier migrations left them; their own triggers and foreign keys are not what this test checks.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$t1', 'Uno'), ('$t2', 'Dos'), ('$t3', 'Tres'), ('$t4', 'Cuatro')")
            connection.account(t4, own4, "113020101")
            connection.run("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$t4', 'INVENTORY', NULL)")
            connection.product(t4, cleared, "A", "PRODUCTO", own4, moves = true)
            connection.account(t1, role1, "113010201")
            connection.account(t1, own1, "113020101")
            connection.account(t2, role2, "113010201")
            connection.run(
                "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$t1', 'INVENTORY', '$role1'), ('$t2', 'INVENTORY', '$role2')",
            )
            connection.product(t1, moved, "A", "PRODUCTO", null, moves = true)
            connection.product(t1, movedOwn, "B", "PRODUCTO", own1, moves = true)
            connection.product(t1, still, "C", "PRODUCTO", null, moves = false)
            connection.product(t1, service, "D", "SERVICIO", null, moves = false)
            connection.product(t2, other, "A", "PRODUCTO", null, moves = true)
            connection.product(t3, roleless, "A", "PRODUCTO", null, moves = true)
            connection.commit()
        }

        PostgresTestContainer.migrate(url, AFTER) // later backfills bump other products' versions (slice 12a-2's flags)

        val fixed =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT id, inventory_account_id, version FROM product").use { rows ->
                        buildMap {
                            while (rows.next()) {
                                put(rows.getObject(1, UUID::class.java), rows.getObject(2, UUID::class.java) to rows.getLong(3))
                            }
                        }
                    }
                }
            }
        assertEquals(role1 to 2L, fixed[moved])
        assertEquals(role1 to 2L, fixed[movedOwn], "its stock was posted on the role's account")
        assertEquals(null to 1L, fixed[still])
        assertEquals(null to 1L, fixed[service])
        assertEquals(role2 to 2L, fixed[other], "every company is reached, each with its own role")
        assertEquals(null to 1L, fixed[roleless])
        assertEquals(own4 to 1L, fixed[cleared], "a role cleared to no account erases nothing (db-reviewer B1)")
        // FORCE is back on the three tables the migration lifted it on, and the guard it disabled is enabled again.
        val forced =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery(
                            "SELECT relname FROM pg_class WHERE relname IN ('product', 'stock_movement', 'system_account') " +
                                "AND relforcerowsecurity ORDER BY relname",
                        ).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
                }
            }
        assertEquals(listOf("product", "stock_movement", "system_account"), forced)
        val enabled =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT tgenabled FROM pg_trigger WHERE tgname = 'product_account_guard_tg'").use { rows ->
                        rows.next()
                        rows.getString(1)
                    }
                }
            }
        assertEquals("O", enabled)
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.account(
        tenant: UUID,
        id: UUID,
        code: String,
    ) = run(
        "INSERT INTO account (id, tenant_id, code, name, parent_id, role) VALUES ('$id', '$tenant', '$code', 'Inventario $code', " +
            "'${UUID.randomUUID()}', 'POSTING')",
    )

    private fun Connection.product(
        tenant: UUID,
        id: UUID,
        code: String,
        kind: String,
        own: UUID?,
        moves: Boolean,
    ) {
        run(
            "INSERT INTO product (id, tenant_id, code, name, kind, inventory_account_id) VALUES ('$id', '$tenant', '$code', 'Producto', " +
                "'$kind', ${own?.let { "'$it'" } ?: "NULL"})",
        )
        if (moves) {
            run(
                "INSERT INTO stock_movement (tenant_id, product_id, branch_id, sequence, movement_date, kind, quantity_in, value_in, " +
                    "balance_quantity, balance_value) VALUES ('$tenant', '$id', '${UUID.randomUUID()}', 1, '2026-11-02', 'APERTURA', " +
                    "1000, 100, 1000, 100)",
            )
        }
    }

    private companion object {
        const val BEFORE = "20261202120000"
        const val AFTER = "20261203100000"
    }
}
