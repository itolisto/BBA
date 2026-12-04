package com.bbacore.inventory.inv

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-INV-005-25: slice 12a-2's migration (`V20261203130000__inv_product_flags`) gives every product of every company the flags'
 * defaults, for sale, for purchase and not for consumption, except a service, which is never for purchase (BR-INV-017); on a
 * scratch database migrated to the version before, as db/CLAUDE.md asks of a backfill.
 */
class InventoryFlagsMigrationTest {
    @Test
    fun `TC-INV-005-25 the migration sets the flags of the products that exist`() {
        val url = PostgresTestContainer.scratchDatabase("bba_inv_005_25_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val (t1, t2) = UUID.randomUUID() to UUID.randomUUID()
        val (good, service, otherService) = Triple(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$t1', 'Uno'), ('$t2', 'Dos')")
            connection.product(t1, good, "A", "PRODUCTO")
            connection.product(t1, service, "B", "SERVICIO")
            connection.product(t2, otherService, "A", "SERVICIO")
            connection.commit()
        }

        PostgresTestContainer.migrate(url, AFTER) // later backfills may bump these products' versions

        val flags =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT id, purchasable, sellable, consumable, version FROM product").use { rows ->
                        buildMap {
                            while (rows.next()) {
                                put(
                                    rows.getObject(1, UUID::class.java),
                                    listOf(rows.getBoolean(2), rows.getBoolean(3), rows.getBoolean(4), rows.getLong(5)),
                                )
                            }
                        }
                    }
                }
            }
        assertEquals(listOf(true, true, false, 1L), flags[good])
        assertEquals(listOf(false, true, false, 2L), flags[service])
        assertEquals(listOf(false, true, false, 2L), flags[otherService], "every company is reached")
        val forced =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT relforcerowsecurity FROM pg_class WHERE relname = 'product'").use { rows ->
                        rows.next()
                        rows.getBoolean(1)
                    }
                }
            }
        assertTrue(forced, "FORCE is back on product")

        // `product_service_flags_tg`: a service written without the flags, or with them on, and a good made a service, end with both off.
        val inserted = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false // the price tier's check runs at commit
            connection.run(
                "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, consumable) VALUES ('$inserted', '$t1', 'C', " +
                    "'Producto', 'SERVICIO', true, true)",
            )
            connection.run(
                "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$t1', '$inserted', 0, 1)",
            )
            connection.run("UPDATE product SET kind = 'SERVICIO', version = version + 1 WHERE id = '$good'")
            connection.commit()
            connection.createStatement().use { statement ->
                statement
                    .executeQuery("SELECT bool_or(purchasable OR consumable) FROM product WHERE id IN ('$inserted', '$good')")
                    .use { rows ->
                        rows.next()
                        assertEquals(false, rows.getBoolean(1))
                    }
            }
        }
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.product(
        tenant: UUID,
        id: UUID,
        code: String,
        kind: String,
    ) = run("INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$id', '$tenant', '$code', 'Producto', '$kind')")

    private companion object {
        const val BEFORE = "20261203120000"
        const val AFTER = "20261203130000"
    }
}
