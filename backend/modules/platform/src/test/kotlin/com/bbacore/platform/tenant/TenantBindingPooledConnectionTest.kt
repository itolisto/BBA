package com.bbacore.platform.tenant

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractIntegrationTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.TestPropertySource

/**
 * The binding is the `SET LOCAL` form: it ends with the transaction and never stays on a pooled connection.
 * The pool holds one connection here, so "the next user of the connection" is certain to get the same one;
 * each test also compares the backend process id to prove it.
 */
@TestPropertySource(properties = ["spring.datasource.hikari.maximum-pool-size=1"])
class TenantBindingPooledConnectionTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var tenantTransaction: TenantTransaction

    @Autowired
    private lateinit var jdbc: JdbcClient

    private data class ConnectionState(
        val backendPid: Int,
        val tenantSetting: String,
        val visibleTenants: Int,
    )

    private fun connectionState(): ConnectionState =
        jdbc
            .sql(
                "SELECT pg_backend_pid(), coalesce(current_setting('app.tenant_id', true), ''), " +
                    "(SELECT count(*) FROM tenant)",
            ).query { row, _ -> ConnectionState(row.getInt(1), row.getString(2), row.getInt(3)) }
            .single()

    @Test
    fun `after a commit the same connection carries no tenant`() {
        val tenant = TestTenants.create()

        val during = tenantTransaction.execute(tenant) { connectionState() }
        val after = connectionState()

        assertEquals(ConnectionState(during.backendPid, tenant.toString(), 1), during)
        assertEquals(ConnectionState(during.backendPid, "", 0), after)
    }

    @Test
    fun `after a rollback the same connection carries no tenant`() {
        val tenant = TestTenants.create()
        var during: ConnectionState? = null

        assertThrows(IllegalStateException::class.java) {
            tenantTransaction.execute(tenant) {
                during = connectionState()
                error("boom")
            }
        }
        val after = connectionState()

        val inside = checkNotNull(during)
        assertEquals(tenant.toString(), inside.tenantSetting)
        assertEquals(ConnectionState(inside.backendPid, "", 0), after)
    }

    @Test
    fun `the next tenant on the same connection sees only its own rows`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()

        val first = tenantTransaction.execute(tenantA) { connectionState() }
        val second = tenantTransaction.execute(tenantB) { connectionState() }

        assertEquals(first.backendPid, second.backendPid)
        assertEquals(tenantB.toString(), second.tenantSetting)
        assertEquals(1, second.visibleTenants)
    }
}
