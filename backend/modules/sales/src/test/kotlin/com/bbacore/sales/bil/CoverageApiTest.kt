package com.bbacore.sales.bil

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-BIL-012: the coverage by contract and post over a range of one month (BR-BIL-001). */
class CoverageApiTest : BillingTestBase() {
    @Test
    fun `TC-BIL-012-01 the coverage`() {
        val s = Standard()
        val q1 =
            s.c.reader
                .get(COVERAGE, "from" to "2026-11-01", "to" to "2026-11-15")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.pendingDays").value(0))
                .andExpect(jsonPath("$.contracts.length()").value(1))
                .andExpect(jsonPath("$.contracts[0].contract.reference").value("CT-1"))
                .andExpect(jsonPath("$.contracts[0].posts.length()").value(2))
                .andExpect(jsonPath("$.contracts[0].posts[0].line.number").value(1))
                .andExpect(jsonPath("$.contracts[0].posts[0].contractedHours").value(180_000))
                .andExpect(jsonPath("$.contracts[0].posts[0].verifiedHours").value(190_000))
                .andExpect(jsonPath("$.contracts[0].posts[0].reliefHours").value(20_000))
                .andExpect(jsonPath("$.contracts[0].posts[0].coverage").value(10_556))
        assertEquals(340_000, q1.read<Int>("$.contracts[0].totals.verifiedHours"))
        assertEquals(360_000, q1.read<Int>("$.contracts[0].totals.contractedHours"))
        s.c.reader
            .get(COVERAGE, "from" to "2026-11-01", "to" to "2026-11-30")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.pendingDays").value(15))
            .andExpect(jsonPath("$.contracts[0].posts[0].contractedHours").value(360_000))
            .andExpect(jsonPath("$.contracts[0].posts[0].verifiedHours").value(190_000))
        // The default range: the current month up to today; one end alone takes its month.
        s.c.reader
            .get(COVERAGE)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.from").value("2026-12-01"))
            .andExpect(jsonPath("$.to").value("2026-12-01"))
        s.c.reader
            .get(COVERAGE, "from" to "2026-11-16")
            .andExpect(jsonPath("$.to").value("2026-11-30"))
        s.c.reader
            .get(
                COVERAGE,
                "customerId" to
                    s.c
                        .customer()
                        .id
                        .toString(),
                "from" to "2026-11-01",
            ).andExpect(jsonPath("$.contracts.length()").value(0))
    }

    @Test
    fun `TC-BIL-012-02 range, permission, tenancy`() {
        val b = Standard()
        val a = company()
        a.reader.get(COVERAGE, "from" to "2026-10-20", "to" to "2026-11-05").expectError(400, "QUERY_PARAM_INVALID")
        a.reader.get(COVERAGE, "from" to "2026-11-10", "to" to "2026-11-05").expectError(400, "QUERY_PARAM_INVALID")
        a.reader.get(COVERAGE, "from" to "2025-12-01").expectError(400, "QUERY_PARAM_INVALID")
        a.reader.get(COVERAGE, "page" to "1").expectError(400, "QUERY_PARAM_INVALID")
        a.reader.get(COVERAGE, "customerId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        a.client("sale.read").get(COVERAGE).andExpect(status().isForbidden)
        a.reader
            .get(COVERAGE, "from" to "2026-11-01", "to" to "2026-11-15")
            .andExpect(jsonPath("$.contracts.length()").value(0))
        b.c.reader
            .get(COVERAGE, "from" to "2026-11-01", "to" to "2026-11-15")
            .andExpect(jsonPath("$.contracts.length()").value(1))
    }
}
