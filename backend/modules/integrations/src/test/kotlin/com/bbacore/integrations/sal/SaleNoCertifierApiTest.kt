package com.bbacore.integrations.sal

import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.context.TestPropertySource

/**
 * BR-INT-006 where the simulated certifier is on the classpath: with `bba.fel.certifier` unset it is not active, and the issue and the
 * void refuse. (The `sales` module's own test has no certifier class at all; this one proves the setting is the gate.)
 */
@TestPropertySource(properties = ["bba.fel.certifier="])
class SaleNoCertifierApiTest : AbstractApiTest() {
    @Test
    fun `TC-SAL-003-20 with the setting unset the simulated certifier is not used, nothing saved`() {
        val c = SalesCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })
        c
            .issue(c.body())
            .expectError(503, "SAL_CERTIFIER_NOT_CONFIGURED")
            .also { assertNull(it.andReturn().response.getHeader("Retry-After")) }
        c
            .void(
                java.util.UUID
                    .randomUUID()
                    .toString(),
                version = 1,
            ).expectError(503, "SAL_CERTIFIER_NOT_CONFIGURED")
        assertEquals(0L, c.saleCount())
        assertNull(c.counter("VTA"))
    }
}
