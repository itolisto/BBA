package com.bbacore.reporting.rep

import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * V270, T-BUD B4: UC-REP-044, the base of a budget year (TC-REP-044-01..06): last year's actual by cell, December an average of
 * the eleven months until it is closed (BR-REP-036). The clock is 2026-11-17, so the base year is 2025.
 */
class BudgetBaseApiTest : BudgetApiBase() {
    private val base = "/api/v1/budget-years/2026/base"

    private fun Company.baseYear() {
        LedgerSeed.openYear(tenant, 2025)
    }

    private fun Company.closeDecember2025() =
        owner(
            "ALTER TABLE accounting_period DISABLE TRIGGER USER",
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2025 AND month = 12",
            "ALTER TABLE accounting_period ENABLE TRIGGER USER",
        )

    @Test
    fun `TC-REP-044-01 the base in the account's own direction, December averaged until it closes`() {
        val c = Company()
        c.baseYear()
        c.post("2025-01-15", CASH, SALES, 110_000)
        c.post("2025-12-10", CASH, SALES, 5_000)
        c.post("2025-02-10", COST, CASH, 22_000)
        val u = c.person("budget.prepare")

        val average = u.client.get(base).ok()
        assertEquals(2025, average.read<Int>("$.baseYear"))
        assertEquals("AVERAGE", average.read<String>("$.decemberBasis"))
        assertEquals(listOf(4, 5, 6), average.read<List<Int>>("$.families"))
        assertEquals(listOf(SALES, COST), average.read<List<String>>("$.items[*].accountId").map { id -> codeOf(c, id) }, "by code")
        val sales = average.read<List<Number>>("$.items[0].months").map { it.toLong() }
        assertEquals(110_000L, sales[0])
        assertEquals(10_000L, sales[11], "December is the eleven months' average (110 000 / 11)")
        assertEquals(120_000L, average.read<Number>("$.items[0].annual").toLong())
        assertEquals(true, average.read<Boolean>("$.items[0].creditSide"))
        assertEquals(false, average.read<Boolean>("$.items[1].creditSide"))
        assertEquals(24_000L, average.read<Number>("$.items[1].annual").toLong(), "debit less credit, February plus its December")

        c.closeDecember2025()
        val actual = u.client.get(base).ok()
        assertEquals("ACTUAL", actual.read<String>("$.decemberBasis"))
        assertEquals(5_000L, actual.read<List<Number>>("$.items[0].months").map { it.toLong() }[11])
        assertEquals(115_000L, actual.read<Number>("$.items[0].annual").toLong())
    }

    private fun codeOf(
        c: Company,
        id: String,
    ): String =
        c.accounts.entries
            .first { it.value.toString() == id }
            .key

    @Test
    fun `TC-REP-044-02 a year without actual has no items, and cells that net to zero are left out`() {
        val c = Company()
        c.baseYear()
        val u = c.person("budget.prepare")
        u.client
            .get(base)
            .ok()
            .andExpect(jsonPath("$.items.length()").value(0))
        c.post("2025-03-03", CASH, SALES, 9_000)
        c.post("2025-03-04", SALES, CASH, 9_000)
        u.client
            .get(base)
            .ok()
            .andExpect(jsonPath("$.items.length()").value(0))
    }

    @Test
    fun `TC-REP-044-03 families and the cost centre and business line filters`() {
        val c = Company()
        c.baseYear()
        c.post("2025-01-15", CASH, SALES, 100_000)
        c.post("2025-01-16", COST, CASH, 40_000)
        val cc = TestDimensions.costCenter(c.tenant, "01")
        val bl = TestDimensions.businessLine(c.tenant, "01")
        val u = c.person("budget.prepare")

        assertEquals(
            1,
            u.client
                .get(base, "families" to "4")
                .ok()
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            1,
            u.client
                .get(base, "families" to "5")
                .ok()
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            2,
            u.client
                .get(base, "costCenterId" to "none")
                .ok()
                .read<List<Any>>("$.items")
                .size,
            "the cells \"Sin asignar\"",
        )
        u.client
            .get(base, "costCenterId" to cc.toString())
            .ok()
            .andExpect(jsonPath("$.items.length()").value(0))
        u.client
            .get(base, "businessLineId" to bl.toString(), "costCenterId" to "none")
            .ok()
            .andExpect(jsonPath("$.items.length()").value(0))
    }

    @Test
    fun `TC-REP-044-04 parameters and another company's dimension`() {
        val c = Company()
        c.baseYear()
        val u = c.person("budget.prepare")
        listOf(
            "/api/v1/budget-years/x/base" to "year",
            "/api/v1/budget-years/1999/base" to "year",
            "/api/v1/budget-years/2040/base" to "year",
        ).forEach { (path, param) ->
            u.client
                .get(path)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(param))
        }
        listOf("families" to "7", "families" to "4,4", "costCenterId" to "nope", "foo" to "1").forEach { (name, value) ->
            u.client
                .get(base, name to value)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(name))
        }
        val other = Company()
        val foreign = TestDimensions.costCenter(other.tenant, "01")
        u.client
            .get(base, "costCenterId" to foreign.toString())
            .andExpect(status().isNotFound)
        u.client
            .get(base, "businessLineId" to UUID.randomUUID().toString())
            .andExpect(status().isNotFound)
    }

    @Test
    fun `TC-REP-044-05 permission`() {
        val c = Company()
        c.baseYear()
        c
            .person("budget.read", "report.read")
            .client
            .get(base)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("budget.prepare"))
        c
            .person("budget.prepare")
            .client
            .get(base)
            .ok()
        c
            .person()
            .client
            .get(base)
            .andExpect(status().isForbidden)
    }

    @Test
    fun `TC-REP-044-06 a line manager is answered only for their business lines`() {
        val c = Company()
        c.baseYear()
        val manager = c.person("budget_segment.prepare")
        manager.client
            .get(base)
            .ok()
            .andExpect(jsonPath("$.items.length()").value(0))
        val foreign = TestDimensions.businessLine(c.tenant, "09")
        manager.client
            .get(base, "businessLineId" to foreign.toString())
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_LINE_NOT_MANAGED"))
            .andExpect(jsonPath("$.params.businessLineId").value(foreign.toString()))
        manager.client
            .get(base, "businessLineId" to "none")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_LINE_NOT_MANAGED"))
        // A manager of one line is answered nothing of the "Sin asignar" cells the year's actual has, whereas a preparer sees them.
        c.post("2025-01-15", CASH, SALES, 100_000)
        val line = TestDimensions.businessLine(c.tenant, "01")
        val mine = c.person("budget_segment.prepare")
        c.owner(
            "INSERT INTO budget_line_manager (tenant_id, business_line_id, user_id, created_by) " +
                "VALUES ('${c.tenant}', '$line', '${mine.id}', '${mine.id}')",
        )
        mine.client
            .get(base)
            .ok()
            .andExpect(jsonPath("$.items.length()").value(0))
        c
            .person("budget.prepare")
            .client
            .get(base)
            .ok()
            .andExpect(jsonPath("$.items.length()").value(1))
    }
}
