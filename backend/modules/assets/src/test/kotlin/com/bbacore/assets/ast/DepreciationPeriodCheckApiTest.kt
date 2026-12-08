package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 19a stage 5, built at slice 13a's merge: the close check `AST_DEPRECIATION_MISSING` (BR-AST-010, BR-PER-008 check 6) through
 * `ledger.api.PeriodCloseChecks`, on the clock of 2026-06-15.
 */
class DepreciationPeriodCheckApiTest : AbstractApiTest() {
    @BeforeEach
    fun midJune() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
    }

    @Test
    fun `TC-AST-008-04 a month does not close while an asset waits for its depreciation, TC-PER-006-03 its line of the checks`() {
        val c = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }
        val periods = LedgerSeed.openYear(c.tenant, 2026)
        // Waits from April; a pending-free company, so the asset is the only thing that holds a month.
        c.asset("COMP", acquired = LocalDate.of(2026, 4, 2), cost = 1_200_000, start = "2026-04")
        // Not waiting in any month: fully depreciated at its load.
        c.asset("MOB", acquired = LocalDate.of(2020, 1, 10), cost = 100_000, accumulated = 100_000, through = "2024-12", start = "2020-01")
        val closer = signedIn(c.tenant, "period.read", "period.close")

        fun close(month: Int) = closer.post("/api/v1/periods/${periods.getValue(month)}/close", null, mapOf("If-Match" to "\"1\""))

        // March: before the asset's first month, nothing waits (a month with no depreciable asset holds nothing).
        close(3).andExpect(status().isOk)

        close(4)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("PER_DOCUMENTS_PENDING"))
            .andExpect(jsonPath("$.params.check").value("AST_DEPRECIATION_MISSING"))
            .andExpect(jsonPath("$.params.holder").value("ASSET"))
            .andExpect(jsonPath("$.params.count").value(1))
        assertEquals("OPEN", status(c.tenant, periods.getValue(4)))

        // UC-PER-006: the line with its count for a reader of the assets; without `fixed_asset.read` the count is not shown.
        val line =
            JsonPath
                .read<List<Map<String, Any?>>>(
                    signedIn(c.tenant, "period.read", ASSET_READ)
                        .get("/api/v1/periods/${periods.getValue(4)}/checks")
                        .andExpect(status().isOk)
                        .andReturn()
                        .response.contentAsString,
                    "$.items[?(@.code == 'AST_DEPRECIATION_MISSING')]",
                ).single()
        assertEquals(
            listOf(false, 1, "BLOCKING", "ASSET", ASSET_READ),
            listOf(line["passed"], line["count"], line["severity"], line["holder"], line["readCode"]),
        )
        val hidden =
            JsonPath
                .read<List<Map<String, Any?>>>(
                    signedIn(c.tenant, "period.read")
                        .get("/api/v1/periods/${periods.getValue(4)}/checks")
                        .andReturn()
                        .response.contentAsString,
                    "$.items[?(@.code == 'AST_DEPRECIATION_MISSING')]",
                ).single()
        assertEquals(listOf(false, null), listOf(hidden["passed"], hidden["count"]))

        // Generated, the month closes.
        signedIn(c.tenant, ASSET_READ, DEP_POST)
            .post("/api/v1/depreciation-runs", """{"year":2026,"month":4}""", key())
            .andExpect(status().isCreated)
        close(4).andExpect(status().isOk)
        assertEquals("CLOSED", status(c.tenant, periods.getValue(4)))
    }

    private fun status(
        tenant: UUID,
        period: UUID,
    ): Any? = TestTenants.query(tenant, "SELECT status FROM accounting_period WHERE id = ?", period).single()["status"]
}
