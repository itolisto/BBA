package com.bbacore.platform.idempotency

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** No JSON body over 1 MB (security review of 2026-11-18): refused before the body is parsed, whoever sends it. */
class RequestLimitsApiTest : AbstractApiTest() {
    @org.springframework.beans.factory.annotation.Autowired private lateinit var probe: IdempotencyProbe

    @Test
    fun `a body over 1 MB is refused with 413 and never reaches the endpoint`() {
        probe.reset()
        val client = signedIn(TestTenants.create())
        val big = """{"n":"${"x".repeat(1_100_000)}"}"""

        client
            .post("/api/v1/probe-idempotent/a", big, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .andExpect(status().isPayloadTooLarge)
            .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"))
        assertEquals(0, probe.runs.get())

        // Just under the limit is fine.
        client
            .post(
                "/api/v1/probe-idempotent/a",
                """{"n":"${"x".repeat(1_000_000)}"}""",
                mapOf(
                    "Idempotency-Key" to UUID.randomUUID().toString(),
                ),
            ).andExpect(status().isCreated)
    }
}
