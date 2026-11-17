package com.bbacore.app

import com.bbacore.testsupport.AbstractIntegrationTest
import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate

/** The whole application starts against a database built from `../db` and connects as the application role. */
@SpringBootTest(classes = [BbaApplication::class])
class ApplicationSmokeTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `the application connects as the non-owner role without BYPASSRLS`() {
        assertEquals("bba_app", jdbc.queryForObject("SELECT current_user", String::class.java))
        val privileged =
            jdbc.queryForObject(
                "SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname = current_user",
                Boolean::class.java,
            )
        assertFalse(privileged!!)
    }

    @Test
    fun `a query outside a bound transaction sees no tenant rows`() {
        insertTenantAsOwner("0193a5c2-7d10-7001-8a00-0000000000aa")

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM tenant", Int::class.java))
    }

    // RLS is forced, so the owner too inserts a tenant only with that tenant bound.
    private fun insertTenantAsOwner(id: String) {
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                statement.execute("SET LOCAL app.tenant_id = '$id'")
                statement.execute("INSERT INTO tenant (id, name) VALUES ('$id', 'Smoke') ON CONFLICT (id) DO NOTHING")
            }
            connection.commit()
        }
    }
}
