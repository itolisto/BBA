package com.bbacore.testsupport

import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * Base class of every test that needs the database. It starts [TestApplication] with the `test` profile and
 * points the datasource at the shared container, as the application role, and the file store at the shared stand-in.
 *
 * Tests commit for real (no test-managed transaction), so that the tenant binding and RLS behave as in
 * production. Each test creates its own tenants ([TestTenants]) and never counts rows across tenants.
 */
@SpringBootTest(classes = [TestApplication::class])
@ActiveProfiles("test")
abstract class AbstractIntegrationTest {
    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun datasourceProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { PostgresTestContainer.jdbcUrl }
            registry.add("spring.datasource.username") { PostgresTestContainer.APP_USER }
            registry.add("spring.datasource.password") { PostgresTestContainer.APP_PASSWORD }
            registry.add("bba.storage.endpoint") { StorageTestContainer.endpoint }
            registry.add("bba.storage.access-key") { StorageTestContainer.ACCESS_KEY }
            registry.add("bba.storage.secret-key") { StorageTestContainer.SECRET_KEY }
        }
    }
}
