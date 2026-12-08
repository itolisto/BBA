package com.bbacore.partners.cli

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID

/**
 * TC-CLI-003-16: T-AR's migration (`V20261208210100__cli_customer_segment`) types the customers that exist before it in one UPDATE:
 * the consumer final PUBLICO, an associate SOCIO, every other customer ANTERIOR, whatever its status (one under review included),
 * the version up by one on the rows it changes; then the associate flag is gone and a new row must name its segment. On a scratch
 * database migrated to the version before.
 */
class CustomerSegmentMigrationTest {
    @Test
    fun `TC-CLI-003-16 the backfill of the segments`() {
        val url = PostgresTestContainer.scratchDatabase("bba_cli_003_16_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val user = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the schema before held them; the guards are not under test here.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            connection.run(
                "INSERT INTO customer (tenant_id, code, status, final_consumer, legal_name, nit, customer_type) " +
                    "VALUES ('$tenant', 'CLI-2026-000001', 'ACTIVO', true, 'Consumidor Final', 'CF', 'CONSUMIDOR_FINAL')",
            )
            connection.customer(tenant, "CLI-2026-000002", "ACTIVO", "1002", associate = true, credit = false, user)
            connection.customer(tenant, "CLI-2026-000003", "ACTIVO", "1003", associate = false, credit = true, user)
            connection.customer(tenant, "CLI-2026-000004", "PENDIENTE_VALIDACION", "1004", associate = false, credit = false, user)
            connection.customer(tenant, "CLI-2026-000005", "PENDIENTE_APROBACION", "1005", associate = true, credit = true, user)
            connection.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            assertEquals(
                listOf(
                    "CLI-2026-000001:PUBLICO:NIT:2",
                    "CLI-2026-000002:SOCIO:NIT:2",
                    "CLI-2026-000003:ANTERIOR:NIT:1",
                    "CLI-2026-000004:ANTERIOR:NIT:1",
                    "CLI-2026-000005:SOCIO:NIT:2",
                ),
                connection.strings(
                    "SELECT code || ':' || segment || ':' || id_kind || ':' || version FROM customer WHERE tenant_id = '$tenant' " +
                        "ORDER BY code",
                ),
            )
            assertEquals(
                listOf<String>(),
                connection.strings(
                    "SELECT column_name::text FROM information_schema.columns WHERE table_name = 'customer' AND column_name = 'associate'",
                ),
                "the associate flag is gone",
            )
            // The backfill's lifts are restored: RLS forced again and the guard enabled.
            assertEquals(
                listOf("true O"),
                connection.strings(
                    "SELECT c.relforcerowsecurity::text || ' ' || t.tgenabled::text FROM pg_class c " +
                        "JOIN pg_trigger t ON t.tgrelid = c.oid AND t.tgname = 'customer_guard_tg' WHERE c.relname = 'customer'",
                ),
                "FORCE and the guard restored",
            )
            connection.autoCommit = false
            // The guards apart, so the column's own NOT NULL is what refuses.
            connection.run("SET LOCAL session_replication_role = replica")
            val refused =
                runCatching {
                    connection.run(
                        "INSERT INTO customer (tenant_id, code, status, legal_name, nit, customer_type) " +
                            "VALUES ('$tenant', 'CLI-2026-000006', 'PENDIENTE_VALIDACION', 'x', '1006', 'EMPRESA')",
                    )
                }.exceptionOrNull() as SQLException?
            assertEquals("23502", refused?.sqlState, "a new row names its segment")
            assertTrue(refused?.message?.contains("segment") == true, refused?.message)
            connection.rollback()
        }
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        }

    private fun Connection.customer(
        tenant: UUID,
        code: String,
        status: String,
        nit: String,
        associate: Boolean,
        credit: Boolean,
        user: UUID,
    ) = run(
        "INSERT INTO customer (tenant_id, code, status, current_round_id, legal_name, nit, customer_type, associate, credit_enabled, " +
            "credit_limit, credit_days, created_by, updated_by) VALUES ('$tenant', '$code', '$status', '${UUID.randomUUID()}', " +
            "'Cliente $code', '$nit', 'EMPRESA', $associate, $credit, ${if (credit) 100000 else 0}, ${if (credit) 30 else 0}, " +
            "'$user', '$user')",
    )

    private companion object {
        const val BEFORE = "20261208160000"
    }
}
