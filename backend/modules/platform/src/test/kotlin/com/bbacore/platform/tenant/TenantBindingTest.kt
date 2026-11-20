package com.bbacore.platform.tenant

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractIntegrationTest
import com.bbacore.testsupport.TestTenants
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.UUID

/**
 * The tenant binding, proven before any feature is built on it (ADR-0004). The application connects as
 * `bba_app`, the non-owner role without BYPASSRLS, so these tests exercise RLS as production does.
 */
class TenantBindingTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var tenantTransaction: TenantTransaction

    @Autowired
    private lateinit var jdbc: JdbcClient

    @Autowired
    private lateinit var entityManager: EntityManager

    private fun visibleTenants(): List<UUID> =
        jdbc.sql("SELECT id FROM tenant ORDER BY id").query { row, _ -> row.getObject(1, UUID::class.java) }.list()

    @Test
    fun `a query outside a bound transaction sees no tenant rows`() {
        TestTenants.create()

        assertEquals(emptyList<UUID>(), visibleTenants())
    }

    @Test
    fun `a bound transaction sees its own tenant and no other`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()

        assertEquals(listOf(tenantA), tenantTransaction.execute(tenantA) { visibleTenants() })
        assertEquals(listOf(tenantB), tenantTransaction.execute(tenantB) { visibleTenants() })
    }

    @Test
    fun `a tenant cannot read another tenant's rows by id`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()

        val found =
            tenantTransaction.execute(tenantA) {
                jdbc
                    .sql("SELECT count(*) FROM tenant WHERE id = :id")
                    .param("id", tenantB)
                    .query(Int::class.java)
                    .single()
            }

        assertEquals(0, found)
    }

    @Test
    fun `a tenant cannot write a row for another tenant`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()

        val failure =
            assertThrows(DataAccessException::class.java) {
                tenantTransaction.execute(tenantA) {
                    jdbc
                        .sql(
                            "INSERT INTO audit_event (tenant_id, actor_type, action, entity_type) " +
                                "VALUES (:tenant, 'SYSTEM', 'test.write', 'test')",
                        ).param("tenant", tenantB)
                        .update()
                }
            }

        val cause = failure.mostSpecificCause.message ?: ""
        assertTrue(cause.contains("row-level security"), cause)
        val written =
            TestTenants.asOwner(tenantB) { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT count(*) FROM audit_event WHERE action = 'test.write'").use {
                        it.next()
                        it.getInt(1)
                    }
                }
            }
        assertEquals(0, written)
    }

    @Test
    fun `JPA and JdbcClient share one connection and one tenant inside a transaction`() {
        val tenant = TestTenants.create()

        tenantTransaction.execute(tenant) {
            val viaJdbc =
                jdbc
                    .sql("SELECT pg_backend_pid() || ':' || current_setting('app.tenant_id', true)")
                    .query(String::class.java)
                    .single()
            val viaJpa =
                entityManager
                    .createNativeQuery("SELECT pg_backend_pid() || ':' || current_setting('app.tenant_id', true)")
                    .singleResult as String

            assertEquals(viaJdbc, viaJpa)
            assertTrue(viaJdbc.endsWith(":$tenant"), viaJdbc)
        }
    }

    @Test
    fun `a nested call works on the other tenant and gives the first one back`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()

        tenantTransaction.execute(tenantA) {
            assertEquals(listOf(tenantA), visibleTenants())
            val inner = tenantTransaction.execute(tenantB) { visibleTenants() }
            assertEquals(listOf(tenantB), inner)
            assertEquals(tenantA, TenantContext.currentOrNull())
            assertEquals(listOf(tenantA), visibleTenants())
        }

        assertNull(TenantContext.currentOrNull())
    }

    @Test
    fun `the thread's tenant is cleared when the work fails`() {
        val tenant = TestTenants.create()

        assertThrows(IllegalStateException::class.java) {
            tenantTransaction.execute(tenant) { error("boom") }
        }

        assertNull(TenantContext.currentOrNull())
        assertEquals(emptyList<UUID>(), visibleTenants())
    }

    private fun storeKey(tenant: UUID): UUID {
        val key = UUID.randomUUID()
        jdbc
            .sql(
                "INSERT INTO idempotency_key (tenant_id, user_id, key, request_hash, response_status, response_body, created_at) " +
                    "VALUES (:tenant, :user, :key, :hash, 201, '{}', now())",
            ).param("tenant", tenant)
            .param("user", UUID.randomUUID())
            .param("key", key)
            .param("hash", ByteArray(32))
            .update()
        return key
    }

    private fun keyExists(
        tenant: UUID,
        key: UUID,
    ) = TestTenants.query(tenant, "SELECT 1 FROM idempotency_key WHERE key = ?", key).isNotEmpty()

    @Test
    fun `one transaction across tenants binds each step to its own tenant and nothing outside the steps`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()

        val seen =
            TenantContext.runAs(UUID.randomUUID()) {
                // A request's own tenant does not leak into the transaction.
                tenantTransaction.executeAcross { steps ->
                    listOf(
                        visibleTenants(),
                        steps.within(tenantA) { visibleTenants() },
                        visibleTenants(),
                        steps.within(tenantB) { visibleTenants() },
                    )
                }
            }

        assertEquals(listOf(emptyList(), listOf(tenantA), emptyList(), listOf(tenantB)), seen)
        assertNull(TenantContext.currentOrNull())
    }

    @Test
    fun `a failure in one tenant's step undoes the steps of the others`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        var keyA: UUID? = null

        assertThrows(IllegalStateException::class.java) {
            tenantTransaction.executeAcross { steps ->
                keyA = steps.within(tenantA) { storeKey(tenantA) }
                steps.within(tenantB) { error("the second company fails") }
            }
        }

        assertTrue(!keyExists(tenantA, checkNotNull(keyA)))
        val kept = tenantTransaction.executeAcross { steps -> steps.within(tenantA) { storeKey(tenantA) } }
        assertTrue(keyExists(tenantA, kept))
    }

    @Test
    fun `a step cannot write another tenant's row`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()

        assertThrows(DataAccessException::class.java) {
            tenantTransaction.executeAcross { steps -> steps.within(tenantA) { storeKey(tenantB) } }
        }
    }
}
