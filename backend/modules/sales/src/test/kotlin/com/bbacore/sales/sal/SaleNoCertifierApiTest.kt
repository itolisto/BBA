package com.bbacore.sales.sal

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * BR-INT-006: with no certifier configured no sale is issued or voided. A `sales` test context has none: the simulated certifier is in
 * `integrations`, above this module, and the setting alone activates nothing. The FEL paths are tested there (`integrations.sal`).
 */
class SaleNoCertifierApiTest : AbstractApiTest() {
    @Test
    fun `TC-SAL-003-20 production fails closed - no certifier, nothing saved, no number taken`() {
        val tenant = TestTenants.create()
        val seller = signedIn(tenant, "sale.create", "sale.read")
        val body =
            """{"customerId":"${UUID.randomUUID()}","saleDate":"2026-11-24","branchId":"${UUID.randomUUID()}","condition":"CONTADO",""" +
                """"lines":[{"productId":"${UUID.randomUUID()}","quantity":1000}]}"""
        seller
            .post("/api/v1/sales", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .andExpect(status().`is`(503))
            .andExpect(jsonPath("$.code").value("SAL_CERTIFIER_NOT_CONFIGURED"))
            .also { assertNull(it.andReturn().response.getHeader("Retry-After")) }
        val finance = signedIn(tenant, "sale.void", "sale.read")
        finance
            .post(
                "/api/v1/sales/${UUID.randomUUID()}/void",
                """{"reason":"x"}""",
                mapOf(
                    "If-Match" to "\"1\"",
                    "Idempotency-Key" to UUID.randomUUID().toString(),
                ),
            ).andExpect(status().`is`(503))
            .andExpect(jsonPath("$.code").value("SAL_CERTIFIER_NOT_CONFIGURED"))
        val counts =
            TestTenants
                .query(
                    tenant,
                    "SELECT (SELECT count(*) FROM sale) AS sales, (SELECT count(*) FROM number_sequence WHERE type = 'VTA') AS numbers",
                ).single()
        assertEquals(listOf(0L, 0L), listOf(counts["sales"], counts["numbers"]))
    }
}
