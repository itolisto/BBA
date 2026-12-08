package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * BR-AST-002 over an asset's whole life (UC-AST-007): its months, each the quota rounded half up and the last capped at what remains,
 * add up exactly, in cents, to what it had left to depreciate, for an invoice asset and for an opening asset with depreciation
 * counted before the system. Every month from January 2026 is generated in order until both are done (2026 to 2029 open).
 */
class DepreciationLifetimeApiTest : AbstractApiTest() {
    @Test
    fun `TC-AST-007-09 an asset's months sum exactly to its depreciable base over its life`() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
        val k = InvoiceCompany { tenant, perms -> signedIn(tenant, *perms) }
        (2027..2029).forEach { LedgerSeed.openYear(k.tenant, it) }
        // An invoice laptop of Q1,000.01 IVA included (its base does not divide by its quota), completed to start in June 2026.
        val invoice = k.invoice(listOf(k.assetLine(1, 100_001)), LocalDate.of(2026, 6, 10))
        val bought = k.assetsOf(invoice).single()["id"] as UUID
        val computers = k.c.classes.getValue("COMP")
        k.c.admin
            .post(
                "/api/v1/fixed-assets/$bought/complete",
                """{"classId":"$computers","branchId":"${k.c.b1}","costCenterId":"${k.c.cc06}","startMonth":"2026-06"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
        // An opening computer of Q1,000.01 with Q500.00 depreciated through December 2025.
        val opened =
            k.c.asset(
                "COMP",
                acquired = LocalDate.of(2023, 1, 5),
                cost = 100_001,
                accumulated = 50_000,
                code = "AF-2025-000001",
                through = "2025-12",
                start = "2023-01",
            )

        // Three and a half years on: a fresh session (the earlier ones have expired with the clock), every month generated in order.
        clock.setTo(Instant.parse("2029-12-15T18:00:00Z"))
        val generator = signedIn(k.tenant, ASSET_READ, "depreciation.post")
        val reader = signedIn(k.tenant, ASSET_READ)
        var month = YearMonth.of(2026, 1)
        var runs = 0
        while (month <= YearMonth.of(2029, 12)) {
            val answer = generator.post("/api/v1/depreciation-runs", """{"year":${month.year},"month":${month.monthValue}}""", key())
            if (answer.andReturn().response.status == 201) {
                runs++
            } else {
                answer.andExpect(status().isConflict).andExpect(jsonPath("$.code").value("AST_NOTHING_TO_DEPRECIATE"))
            }
            month = month.plusMonths(1)
        }
        assertTrue(runs >= 37, "runs: $runs")

        fun lines(asset: UUID) =
            TestTenants
                .query(
                    k.tenant,
                    "SELECT year, month, amount FROM depreciation_line WHERE asset_id = ? AND live ORDER BY year, month",
                    asset,
                ).map { YearMonth.of(it["year"] as Int, it["month"] as Int) to it["amount"] as Long }

        fun row(asset: UUID) = k.c.row(asset, "cost, opening_accumulated, rate_bp")

        for ((asset, first) in listOf(bought to YearMonth.of(2026, 6), opened to YearMonth.of(2026, 1))) {
            val months = lines(asset)
            val r = row(asset)
            val cost = r["cost"] as Long
            val opening = r["opening_accumulated"] as Long
            val quota = (cost * (r["rate_bp"] as Int) + 60_000) / 120_000
            // Consecutive months from the first; each the quota but the last, which takes the remaining cents.
            assertEquals(first, months.first().first)
            assertEquals(months.indices.map { first.plusMonths(it.toLong()) }, months.map { it.first })
            assertTrue(months.dropLast(1).all { it.second == quota }, months.toString())
            assertTrue(months.last().second in 1..quota, months.toString())
            assertEquals(cost - opening, months.sumOf { it.second }, "asset $asset: $months")
            reader
                .get("/api/v1/fixed-assets/$asset")
                .andExpect(jsonPath("$.accumulated").value(cost.toInt()))
                .andExpect(jsonPath("$.bookValue").value(0))
                .andExpect(jsonPath("$.firstMonth").doesNotExist())
        }
        assertEquals(k.lineBase(invoice, 1), row(bought)["cost"])
    }
}
