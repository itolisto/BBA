package com.bbacore.reporting.rep

import com.bbacore.reporting.rep.BudgetSeed.flat
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * V270, T-BUD B4: UC-REP-046, the budgeted income statement and the annual goal (BR-REP-037; TC-REP-046-02..07). The clock is
 * 2026-11-17; versions are written by [BudgetSeed], or through the API where a goal is needed.
 */
class BudgetIncomeStatementApiTest : BudgetApiBase() {
    private fun TestClient.statement(vararg query: Pair<String, String>): ResultActions = get(STATEMENT, "year" to "2026", *query)

    /** [field] of the section [key]; null when the answer holds null. */
    private fun ResultActions.figure(
        key: String,
        field: String,
    ): Long? = (read<List<Any?>>("$.sections[?(@.key=='$key')].$field").single() as Number?)?.toLong()

    private fun Company.reader(): Person = person("budget.read", "report.read")

    /** UC-REP-013 with [lines] (annual amounts) and, when given, the annual [goal]. */
    private fun Company.putLines(
        who: Person,
        id: UUID,
        goal: Long?,
        vararg lines: Pair<String, Long>,
    ) {
        val body =
            lines.joinToString(prefix = "{\"lines\":[", postfix = "]" + (goal?.let { ",\"goal\":$it" } ?: "") + "}") { (code, annual) ->
                line(code, annual)
            }
        who.client.put(linesPath(id), body, etag(version(id))).ok()
    }

    @Test
    fun `TC-REP-046-02 the sections and the variation`() {
        val c = Company()
        val financialIncome = c.account("613010201")
        BudgetSeed.approved(
            c.tenant,
            YEAR,
            mapOf(
                c.account(SALES) to flat(100_000),
                c.account(DISCOUNT) to flat(200_000 / 12),
                c.account(COST) to flat(50_000),
                c.account(EXPENSE) to flat(250_000 / 12),
                c.account(OTHER_INCOME) to flat(20_000 / 12),
                financialIncome to flat(10_000 / 12),
                c.account(FINANCIAL) to flat(30_000 / 12),
            ),
        )
        c.post("2026-01-10", CASH, SALES, 300_000)
        c.post("2026-02-10", DISCOUNT, CASH, 20_000)
        c.post("2026-03-01", COST, CASH, 50_000)
        c.post("2026-03-02", EXPENSE, CASH, 10_000)
        val answer =
            c
                .reader()
                .client
                .statement()
                .ok()

        assertEquals(YEAR, answer.read<Int>("$.year"))
        assertEquals(true, answer.read<Boolean>("$.preliminary"))
        assertEquals(1, answer.read<Int>("$.version.number"))
        assertEquals("APROBADA", answer.read<String>("$.version.status"))
        assertNull(answer.read<Any?>("$.originalNumber"))
        assertNull(answer.read<Any?>("$.goal"))
        assertEquals(
            listOf(
                "GROSS_SALES",
                "SALES_DISCOUNTS",
                "NET_SALES",
                "COST_OF_SALES",
                "GROSS_PROFIT",
                "OPERATING_EXPENSES",
                "OPERATING_RESULT",
                "OTHER_INCOME",
                "FINANCIAL_INCOME",
                "FINANCIAL_EXPENSES",
                "RESULT_BEFORE_TAX",
            ),
            answer.read<List<String>>("$.sections[*].key"),
        )
        assertEquals(1_200_000L, answer.figure("GROSS_SALES", "budget"))
        assertEquals(1_200_000L - 12 * (200_000 / 12), answer.figure("NET_SALES", "budget"))
        assertEquals(300_000L, answer.figure("GROSS_SALES", "real"))
        assertEquals(280_000L, answer.figure("NET_SALES", "real"))
        assertEquals(230_000L, answer.figure("GROSS_PROFIT", "real"))
        assertEquals(220_000L, answer.figure("OPERATING_RESULT", "real"))
        assertEquals(220_000L, answer.figure("RESULT_BEFORE_TAX", "real"))
        listOf("GROSS_SALES", "NET_SALES", "GROSS_PROFIT", "OPERATING_RESULT", "RESULT_BEFORE_TAX").forEach { key ->
            assertEquals(answer.figure(key, "real")!! - answer.figure(key, "budget")!!, answer.figure(key, "variation"), key)
            assertNull(answer.figure(key, "original"), "the version is the original")
        }
        assertEquals(
            listOf(c.account(SALES).toString()),
            answer.read<List<String>>("$.sections[?(@.key=='GROSS_SALES')].rows[*].accountId"),
        )
        assertEquals(
            listOf<Any>(),
            answer.read<List<Any>>("$.sections[?(@.key=='NET_SALES')].rows[*]"),
            "a computed section has no rows",
        )
    }

    @Test
    fun `TC-REP-046-03 the goal, the surplus and the extra sales`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare", "report.read")
        val id = c.draft(u, SALES to 1_000_000, COST to 700_000, EXPENSE to 200_000)

        fun goal(value: Long): ResultActions {
            c.putLines(u, id, value, SALES to 1_000_000, COST to 700_000, EXPENSE to 200_000)
            return u.client.statement("versionId" to id.toString()).ok()
        }
        goal(200_000).also {
            assertEquals(100_000L, it.read<Number>("$.goal.projected").toLong())
            assertEquals(200_000L, it.read<Number>("$.goal.goal").toLong())
            assertEquals(-100_000L, it.read<Number>("$.goal.difference").toLong())
            assertEquals(3_000L, it.read<Number>("$.goal.grossMarginBp").toLong())
            assertEquals(333_334L, it.read<Number>("$.goal.extraSales").toLong(), "100 000 x 1 000 000 / 300 000, rounded up")
        }
        listOf(100_000L to 0L, 50_000L to 50_000L, -2_000_000L to 2_100_000L, 0L to 100_000L).forEach { (goal, difference) ->
            val answer = goal(goal)
            assertEquals(difference, answer.read<Number>("$.goal.difference").toLong(), "goal $goal")
            assertNull(answer.read<Any?>("$.goal.extraSales"), "goal $goal")
            assertEquals(100_000L, answer.read<Number>("$.goal.projected").toLong())
        }
    }

    @Test
    fun `TC-REP-046-04 a margin that cannot answer`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare", "report.read")
        val id = c.draft(u, SALES to 1_000_000, COST to 1_000_000)
        c.putLines(u, id, 100_000, SALES to 1_000_000, COST to 1_000_000)

        val zero = u.client.statement("versionId" to id.toString()).ok()
        assertEquals(-100_000L, zero.read<Number>("$.goal.difference").toLong())
        assertEquals(0L, zero.read<Number>("$.goal.grossMarginBp").toLong())
        assertNull(zero.read<Any?>("$.goal.extraSales"), "gross profit 0")

        c.save(u, id, SALES to 1_000_000, COST to 1_100_000)
        val negative = u.client.statement("versionId" to id.toString()).ok()
        assertNull(negative.read<Any?>("$.goal.extraSales"), "gross profit below 0")

        c.putLines(u, id, 5_000_000, SALES to 1_000_000, COST to -200_000)
        val above = u.client.statement("versionId" to id.toString()).ok()
        assertNull(above.read<Any?>("$.goal.extraSales"), "gross profit above net sales")

        c.save(u, id, EXPENSE to 100)
        val none = u.client.statement("versionId" to id.toString()).ok()
        assertNull(none.read<Any?>("$.goal.grossMarginBp"), "net sales 0")
        assertNull(none.read<Any?>("$.goal.extraSales"))
    }

    @Test
    fun `TC-REP-046-05 which version`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare", "report.read")
        val first = c.draft(u, SALES to 1_200_000)
        c.inForce(first)
        val second = c.create(u, YEAR, "Ajuste de prueba")
        c.putLines(u, second, 100_000, SALES to 2_400_000)
        c.inForce(second)
        val draft = c.create(u, YEAR, "Otro ajuste")
        c.putLines(u, draft, 500_000, SALES to 3_600_000)

        val inForce = u.client.statement().ok()
        assertEquals(2, inForce.read<Int>("$.version.number"))
        assertEquals(1, inForce.read<Int>("$.originalNumber"))
        assertEquals(100_000L, inForce.read<Number>("$.goal.goal").toLong())
        assertEquals(2_400_000L, inForce.figure("GROSS_SALES", "budget"))
        assertEquals(1_200_000L, inForce.figure("GROSS_SALES", "original"))

        val chosen = u.client.statement("versionId" to draft.toString()).ok()
        assertEquals(3, chosen.read<Int>("$.version.number"))
        assertEquals("BORRADOR", chosen.read<String>("$.version.status"))
        assertEquals(500_000L, chosen.read<Number>("$.goal.goal").toLong())
        assertEquals(3_600_000L, chosen.figure("GROSS_SALES", "budget"))
        assertEquals(1_200_000L, chosen.figure("GROSS_SALES", "original"))

        val original = u.client.statement("versionId" to first.toString()).ok()
        assertEquals(1, original.read<Int>("$.version.number"))
        assertNull(original.read<Any?>("$.originalNumber"))
        assertNull(original.figure("GROSS_SALES", "original"))
        assertNull(original.read<Any?>("$.goal"), "version 1 has no goal")

        val none = u.client.get(STATEMENT, "year" to "2025").ok()
        assertNull(none.read<Any?>("$.version"))
        assertNull(none.read<Any?>("$.goal"))
        assertNull(none.figure("GROSS_SALES", "budget"))
        assertNull(none.figure("GROSS_SALES", "variation"))
        assertEquals(0L, none.figure("GROSS_SALES", "real"))

        u.client
            .get(STATEMENT, "year" to "2025", "versionId" to first.toString())
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value("versionId"))
        u.client
            .statement("versionId" to UUID.randomUUID().toString())
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
        val foreign = Company()
        val foreignDraft = foreign.draft(foreign.person("budget.read", "budget.prepare"), SALES to 1_000)
        u.client
            .statement("versionId" to foreignDraft.toString())
            .andExpect(status().isNotFound)
    }

    @Test
    fun `TC-REP-046-06 filters`() {
        val c = Company()
        val bl1 = TestDimensions.businessLine(c.tenant, "01")
        val bl2 = TestDimensions.businessLine(c.tenant, "02")
        val cc1 = TestDimensions.costCenter(c.tenant, "01")
        val sales = c.account(SALES)
        BudgetSeed.approvedCells(
            c.tenant,
            YEAR,
            mapOf(
                BudgetSeed.Cell(sales, null, bl1) to flat(1_000),
                BudgetSeed.Cell(sales, null, bl2) to flat(2_000),
                BudgetSeed.Cell(sales, null, null) to flat(3_000),
                BudgetSeed.Cell(sales, cc1, null) to flat(500),
            ),
        )
        val u = c.reader()

        fun budget(vararg query: Pair<String, String>) =
            u.client
                .statement(*query)
                .ok()
                .figure("GROSS_SALES", "budget")
        assertEquals(78_000L, budget())
        assertEquals(12_000L, budget("businessLineId" to bl1.toString()))
        assertEquals(24_000L, budget("businessLineId" to bl2.toString()))
        assertEquals(42_000L, budget("businessLineId" to "none"))
        assertEquals(6_000L, budget("costCenterId" to cc1.toString()))
        assertEquals(36_000L, budget("costCenterId" to "none", "businessLineId" to "none"))
        assertEquals(78_000L, 12_000L + 24_000L + 42_000L)
        assertNull(
            u.client
                .statement("businessLineId" to bl1.toString())
                .ok()
                .read<Any?>("$.goal"),
        )
        u.client
            .statement("businessLineId" to UUID.randomUUID().toString())
            .andExpect(status().isNotFound)
        u.client
            .statement("costCenterId" to TestDimensions.costCenter(Company().tenant, "01").toString())
            .andExpect(status().isNotFound)
    }

    @Test
    fun `TC-REP-046-07 permissions, parameters and tenant isolation`() {
        val c = Company()
        c
            .person("budget.read")
            .client
            .statement()
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("report.read"))
        c
            .person("report.read")
            .client
            .statement()
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("budget.read"))
        val u = c.reader()
        listOf("2022", "2032", "x", "").forEach { year ->
            u.client
                .get(STATEMENT, "year" to year)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value("year"))
        }
        u.client
            .get(STATEMENT)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.params.param").value("year"))
        u.client
            .statement("foo" to "1")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.params.param").value("foo"))
        u.client
            .statement("versionId" to "abc")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.params.param").value("versionId"))
    }

    private companion object {
        const val STATEMENT = "/api/v1/reports/budget-income-statement"
    }
}
