package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-AST-010: the asset book at a date against the ledger (BR-AST-012). */
class FixedAssetBookApiTest : AbstractApiTest() {
    private val path = "/api/v1/fixed-assets/book"

    @BeforeEach
    fun midYear() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
    }

    private fun company() = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }

    /** Two COMP assets, one MOB asset, and a manual entry of 2026-03-10 debiting COMP's asset account and crediting its accumulated. */
    private fun AssetCompany.fill() {
        LedgerSeed.openYear(tenant, 2026)
        asset("COMP", "Servidor", LocalDate.of(2024, 6, 20), 4_200_000, 2_099_790, "2025-12", "2024-07")
        asset("COMP", "Laptop", LocalDate.of(2025, 2, 10), 1_250_000, 381_909, "2025-12", "2025-02")
        asset("MOB", "Escritorios", LocalDate.of(2025, 1, 10), 1_850_000, 369_996, "2025-12", "2025-01")
        val accountant = signedIn(tenant, "journal.post", "journal.read")
        val body =
            """{"date":"2026-03-10","concept":"Saldos iniciales de activos","lines":[""" +
                """{"accountId":"${chart.getValue("121010103")}","debit":5000000,"credit":0},""" +
                """{"accountId":"${chart.getValue("121010187")}","debit":0,"credit":2400000},""" +
                """{"accountId":"${chart.getValue("311010101")}","debit":0,"credit":2600000}]}"""
        accountant
            .post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .andExpect(status().isCreated)
    }

    @Test
    fun `TC-AST-010-02 body and the ledger`() {
        val c = company()
        c.fill()
        c.admin
            .get(path, "date" to "2026-06-15")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.date").value("2026-06-15"))
            .andExpect(jsonPath("$.classes[*].class.code", contains("CAM", "COMP", "HERR", "INM", "LAV", "MOB", "MOTO", "OTR", "VEH")))
            .andExpect(jsonPath("$.classes[1].assets[*].code", contains("AF-2026-000001", "AF-2026-000002")))
            .andExpect(jsonPath("$.classes[1].assets[0].bookValue").value(2_100_210))
            .andExpect(jsonPath("$.classes[1].assets[1].rateBp").value(3333))
            .andExpect(jsonPath("$.classes[1].cost").value(5_450_000))
            .andExpect(jsonPath("$.classes[1].accumulated").value(2_481_699))
            .andExpect(jsonPath("$.classes[1].bookValue").value(2_968_301))
            .andExpect(jsonPath("$.classes[1].assetAccount.code").value("121010103"))
            .andExpect(jsonPath("$.classes[1].assetBalance").value(5_000_000))
            .andExpect(jsonPath("$.classes[1].accumulatedAccount.code").value("121010187"))
            .andExpect(jsonPath("$.classes[1].accumulatedBalance").value(2_400_000))
            .andExpect(jsonPath("$.classes[1].costDifference").value(450_000))
            .andExpect(jsonPath("$.classes[1].accumulatedDifference").value(81_699))
            .andExpect(jsonPath("$.classes[5].class.code").value("MOB"))
            .andExpect(jsonPath("$.classes[5].assetBalance").value(0))
            .andExpect(jsonPath("$.classes[5].costDifference").value(1_850_000))
            .andExpect(jsonPath("$.classes[5].accumulatedDifference").value(369_996))
            .andExpect(jsonPath("$.classes[0].assets", hasSize<Any>(0)))
            .andExpect(jsonPath("$.totals.cost").value(7_300_000))
            .andExpect(jsonPath("$.totals.accumulated").value(2_851_695))
            .andExpect(jsonPath("$.totals.bookValue").value(4_448_305))
            .andExpect(jsonPath("$.totals.assetBalance").value(5_000_000))
            .andExpect(jsonPath("$.totals.accumulatedBalance").value(2_400_000))
            .andExpect(jsonPath("$.totals.costDifference").value(2_300_000))
            .andExpect(jsonPath("$.totals.accumulatedDifference").value(451_695))
    }

    @Test
    fun `TC-AST-010-03 the date`() {
        val c = company()
        c.fill()
        c.asset("COMP", "Monitor", LocalDate.of(2026, 4, 1), 300_000, start = "2026-04")
        val voided = c.asset("COMP", "Duplicado", LocalDate.of(2025, 3, 1), 500_000)
        c.owner(
            "UPDATE fixed_asset SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '$voided'",
        )
        c.admin
            .get(path, "date" to "2026-03-01")
            .andExpect(jsonPath("$.classes[1].assets[*].description", contains("Servidor", "Laptop")))
            .andExpect(jsonPath("$.classes[1].assetBalance").value(0))
        c.admin
            .get(path, "date" to "2026-04-01")
            .andExpect(jsonPath("$.classes[1].assets[*].description", contains("Servidor", "Laptop", "Monitor")))
            .andExpect(jsonPath("$.classes[1].assetBalance").value(5_000_000))
        // Without a date, today in Guatemala: 05:00 UTC on 1 January is still 31 December there.
        clock.setTo(Instant.parse("2027-01-01T05:00:00Z"))
        signedIn(c.tenant, ASSET_READ) // a new session: the first one ended past its limits
            .get(path)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.date").value("2026-12-31"))
    }

    @Test
    fun `TC-AST-010-04 CSV and audit`() {
        val c = company()
        c.fill()
        val result =
            c.admin
                .getWith(path, mapOf("Accept" to "text/csv"), "date" to "2026-06-15")
                .andExpect(status().isOk)
                .andExpect(
                    header().string("Content-Disposition", org.hamcrest.Matchers.containsString("libro-activos-fijos-2026-06-15.csv")),
                )
        val text = String(result.andReturn().response.contentAsByteArray, Charsets.UTF_8)
        assertTrue(text.contains("AF-2026-000001"), text)
        assertTrue(text.contains("Subtotal"), text)
        assertTrue(text.contains("Según contabilidad"), text)
        assertTrue(text.contains("54500.00"), text)
        assertTrue(text.contains("Total diferencia"), text)
        val events = auditEvents(c.tenant, "report.export")
        assertEquals(1, events.size)
        assertTrue(events[0].after!!.contains("FIXED_ASSET_BOOK") && events[0].after!!.contains("2026-06-15"), events[0].after)
    }

    @Test
    fun `TC-AST-010-05 invalid parameters`() {
        val c = company()
        listOf(
            arrayOf("date" to "07/12/2026") to "date",
            arrayOf("date" to "2026-12-07", "date" to "2026-12-08") to "date",
            arrayOf("date" to "2026-02-30") to "date",
            arrayOf("classId" to "x") to "classId",
        ).forEach { (query, param) ->
            c.admin
                .get(path, *query)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(param))
        }
    }

    @Test
    fun `TC-AST-010-06 no permission and tenant isolation`() {
        val a = company()
        a.fill()
        val b = company()
        signedIn(a.tenant, "account.read")
            .get(path)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value(ASSET_READ))
        b.admin
            .get(path, "date" to "2026-06-15")
            .andExpect(jsonPath("$.totals.cost").value(0))
            .andExpect(jsonPath("$.totals.assetBalance").value(0))
    }
}
