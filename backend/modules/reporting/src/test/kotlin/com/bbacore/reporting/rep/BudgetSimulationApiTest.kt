package com.bbacore.reporting.rep

import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * V270, T-BUD B4: UC-REP-045, the simulation (TC-REP-045-02..11). The arithmetic is [BudgetSimulatorTest]'s; here the wire: the body
 * read by hand, the refusals and their params, the line manager, the company's own accounts, and that nothing is stored.
 */
class BudgetSimulationApiTest : BudgetApiBase() {
    private fun Company.row(
        code: String,
        months: List<Long>,
        costCenter: UUID? = null,
        businessLine: UUID? = null,
    ): String =
        "{\"accountId\":\"${account(code)}\",\"costCenterId\":${costCenter?.let { "\"$it\"" }}," +
            "\"businessLineId\":${businessLine?.let { "\"$it\"" }},\"months\":$months}"

    private fun Company.cell(code: String): String = "{\"accountId\":\"${account(code)}\"}"

    private fun body(
        rows: String,
        extra: String = "",
        year: Int = 2027,
    ): String = "{\"year\":$year,\"rows\":[$rows]" + (if (extra.isEmpty()) "" else ",$extra") + "}"

    private fun Person.simulate(body: String): ResultActions = client.post(SIMULATIONS, body)

    private fun flat(amount: Long) = List(12) { amount }

    private fun ResultActions.months(index: Int = 0): List<Long> = read<List<Number>>("$.items[$index].months").map { it.toLong() }

    @Test
    fun `TC-REP-045-02 the manual's trial, and nothing is stored`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val rows = c.row(SALARIES, flat(100_000))
        val percent = "\"adjustment\":{\"kind\":\"PERCENT\",\"value\":500}"
        val versions = TestTenants.query(c.tenant, "SELECT count(*) AS n FROM budget_version").single()["n"]
        val events = auditEvents(c.tenant, "budget_version.update").size

        val plain = u.simulate(body(rows, percent)).ok()
        assertEquals(flat(105_000), plain.months())
        assertEquals(1_260_000L, plain.read<Number>("$.items[0].annual").toLong())
        assertEquals(1_200_000L, plain.read<Number>("$.items[0].base").toLong())
        assertEquals(60_000L, plain.read<Number>("$.totals.change").toLong())
        assertEquals(2027, plain.read<Int>("$.year"))

        val override = "\"overrides\":[{\"cell\":${c.cell(SALARIES)},\"month\":8,\"amount\":120000}]"
        assertEquals(
            1_275_000L,
            u
                .simulate(body(rows, "$percent,$override"))
                .ok()
                .read<Number>("$.items[0].annual")
                .toLong(),
        )
        val zero = "\"overrides\":[{\"cell\":${c.cell(SALARIES)},\"month\":8,\"amount\":0}]"
        val zeroed = u.simulate(body(rows, "$percent,$zero")).ok()
        assertEquals(1_155_000L, zeroed.read<Number>("$.items[0].annual").toLong())
        assertEquals(-45_000L, zeroed.read<Number>("$.totals.change").toLong())
        assertEquals(
            1_260_000L,
            u
                .simulate(body(rows, percent))
                .ok()
                .read<Number>("$.items[0].annual")
                .toLong(),
            "repeated, the same",
        )

        assertEquals(versions, TestTenants.query(c.tenant, "SELECT count(*) AS n FROM budget_version").single()["n"])
        assertEquals(events, auditEvents(c.tenant, "budget_version.update").size)
    }

    @Test
    fun `TC-REP-045-03 rates out of range`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val rows = c.row(SALARIES, listOf(1_001L, 1_010L, -1_001L, -1_010L) + List(8) { 0L })

        fun percent(value: Long) = "\"adjustment\":{\"kind\":\"PERCENT\",\"value\":$value}"

        assertEquals(
            listOf(1_051L, 1_061L, -1_051L, -1_061L),
            u
                .simulate(body(rows, percent(500)))
                .ok()
                .months()
                .take(4),
        )
        assertEquals(
            listOf(951L, 960L, -951L, -960L),
            u
                .simulate(body(rows, percent(-500)))
                .ok()
                .months()
                .take(4),
        )
        assertEquals(List(12) { 0L }, u.simulate(body(rows, percent(-10_000))).ok().months())
        assertEquals(11_011L, u.simulate(body(rows, percent(100_000))).ok().months()[0])
        listOf(100_001L, -10_001L).forEach { value ->
            u
                .simulate(body(rows, percent(value)))
                .andExpect(status().isUnprocessableContent)
                .andExpect(jsonPath("$.code").value("REP_BUDGET_SIMULATION_INVALID"))
                .andExpect(jsonPath("$.params.reason").value("RATE_RANGE"))
        }
    }

    @Test
    fun `TC-REP-045-05 group rates and the limit of twenty`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val rows = (1..21).joinToString(",") { n -> c.row(SALES, flat(1_000), costCenter = c.costCenter(n)) }
        val adjustment = "\"adjustment\":{\"kind\":\"PERCENT\",\"value\":500,\"months\":[1,2,3,4,5,6]}"

        fun group(
            n: Int,
            rate: Long = 1_000,
        ) = "{\"cells\":[{\"accountId\":\"${c.account(SALES)}\",\"costCenterId\":\"${c.costCenter(n)}\"}],\"rate\":$rate}"

        val one = u.simulate(body(rows, "$adjustment,\"groups\":[${group(1)}]")).ok()
        assertEquals(List(6) { 1_100L } + List(6) { 1_000L }, one.months(0))
        assertEquals(List(6) { 1_050L } + List(6) { 1_000L }, one.months(1))
        u.simulate(body(rows, "$adjustment,\"groups\":[${(1..20).joinToString(",") { group(it) }}]")).ok()
        u
            .simulate(body(rows, "$adjustment,\"groups\":[${(1..21).joinToString(",") { group(it) }}]"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.fieldErrors[0].field").value("groups"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value(20))
        u
            .simulate(body(rows, "\"groups\":[${group(1)},${group(1, 500)}]"))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_SIMULATION_INVALID"))
            .andExpect(jsonPath("$.params.reason").value("GROUP_OVERLAP"))
            .andExpect(jsonPath("$.params.index").value(1))
            .andExpect(jsonPath("$.params.accountId").value(c.account(SALES).toString()))
        u
            .simulate(body(rows, "\"groups\":[{\"cells\":[],\"rate\":100}]"))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.reason").value("EMPTY"))
            .andExpect(jsonPath("$.params.index").value(0))
    }

    private val costCenters = HashMap<Pair<UUID, Int>, UUID>()

    private fun Company.costCenter(n: Int): UUID = costCenters.getOrPut(tenant to n) { TestDimensions.costCenter(tenant, "%02d".format(n)) }

    @Test
    fun `TC-REP-045-07 final overrides and a cell that is not a row`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val rows = c.row(SALES, flat(1_000))

        fun override(
            month: Int,
            amount: Long,
        ) = "{\"cell\":${c.cell(SALES)},\"month\":$month,\"amount\":$amount}"

        u.simulate(body(rows, "\"overrides\":[${override(1, 5)},${override(2, -30_000_000_000)}]")).ok()
        u
            .simulate(body(rows, "\"overrides\":[${override(1, 5)},${override(1, 6)}]"))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.reason").value("OVERRIDE_DUPLICATE"))
            .andExpect(jsonPath("$.params.index").value(1))
            .andExpect(jsonPath("$.params.month").value(1))
        u
            .simulate(body(rows, "\"overrides\":[${override(1, 30_000_000_001)}]"))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.reason").value("AMOUNT_RANGE"))
        u
            .simulate(body(rows, "\"overrides\":[{\"cell\":${c.cell(COST)},\"month\":1,\"amount\":1}]"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.fieldErrors[0].field").value("overrides[0].cell"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
    }

    @Test
    fun `TC-REP-045-08 the even spread only over the whole year`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val rows = c.row(SALES, List(11) { 90_909L } + 4L)
        val even = "\"spread\":\"EVEN\""

        val plain = u.simulate(body(rows, "$even,\"adjustment\":{\"kind\":\"PERCENT\",\"value\":0}")).ok()
        assertEquals(List(11) { 83_333L } + 83_340L, plain.months())
        val plus5 = u.simulate(body(rows, "$even,\"adjustment\":{\"kind\":\"PERCENT\",\"value\":500}")).ok()
        assertEquals(List(11) { 87_500L } + 87_503L, plus5.months())
        u
            .simulate(body(rows, "$even,\"adjustment\":{\"kind\":\"PERCENT\",\"value\":0,\"months\":[1,2,3,4,5,6,7,8,9,10,11]}"))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.reason").value("EVEN_NEEDS_YEAR"))
        val fixed = u.simulate(body(rows, "$even,\"adjustment\":{\"kind\":\"FIXED\",\"value\":120}")).ok()
        assertEquals(List(11) { 83_453L } + 83_460L, fixed.months())
    }

    @Test
    fun `TC-REP-045-09 the monthly limit`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val near = c.row(SALES, List(11) { 0L } + 29_999_999_999L)
        u
            .simulate(
                body(near, "\"adjustment\":{\"kind\":\"PERCENT\",\"value\":1}"),
            ).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.reason").value("AMOUNT_RANGE"))
            .andExpect(jsonPath("$.params.month").value(12))
            .andExpect(jsonPath("$.params.accountId").value(c.account(SALES).toString()))
        val zero = c.row(COST, flat(0))
        u.simulate(body(zero, "\"adjustment\":{\"kind\":\"FIXED\",\"value\":30000000000}")).ok()
        u.simulate(body(zero, "\"adjustment\":{\"kind\":\"FIXED\",\"value\":-30000000000}")).ok()
        u
            .simulate(body(zero, "\"adjustment\":{\"kind\":\"FIXED\",\"value\":30000000001}"))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.reason").value("AMOUNT_RANGE"))
        u
            .simulate(body(c.row(COST, List(11) { 0L } + 30_000_000_001L)))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("rows[0].months[11]"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
    }

    @Test
    fun `TC-REP-045-10 nothing to simulate, too many rows, a body that is not one`() {
        val c = Company()
        val u = c.person("budget.prepare")
        u
            .simulate(body(""))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_SIMULATION_INVALID"))
            .andExpect(jsonPath("$.params.reason").value("EMPTY"))
        val filler = "{\"accountId\":\"${UUID.randomUUID()}\",\"months\":${flat(0)}}"
        u
            .simulate(body(List(2_001) { filler }.joinToString(",")))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_TOO_MANY_LINES"))
            .andExpect(jsonPath("$.params.max").value(2_000))
        u
            .simulate(
                body(c.row(SALES, flat(100)), "\"exceptions\":[{\"accountId\":\"${c.account(COST)}\",\"kind\":\"FIXED\",\"value\":5}]"),
            ).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.reason").value("EMPTY"))
            .andExpect(jsonPath("$.params.index").value(0))
        u
            .simulate("[]")
            .andExpect(status().isBadRequest)
        u
            .simulate(body(c.row(SALES, flat(100)), "\"surprise\":1"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("surprise"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
    }

    @Test
    fun `TC-REP-045-11 permissions, line manager, tenant isolation, the year`() {
        val c = Company()
        val line1 = TestDimensions.businessLine(c.tenant, "01")
        val line2 = TestDimensions.businessLine(c.tenant, "02")
        val manager = c.person("budget_segment.prepare")
        c.owner(
            "INSERT INTO budget_line_manager (tenant_id, business_line_id, user_id, created_by) " +
                "VALUES ('${c.tenant}', '$line1', '${manager.id}', '${manager.id}')",
        )
        val nobody = c.person("budget.read")
        nobody
            .simulate(body(c.row(SALES, flat(100))))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("budget.prepare"))

        manager.simulate(body(c.row(SALES, flat(100), businessLine = line1))).ok()
        manager
            .simulate(body(c.row(SALES, flat(100), businessLine = line2)))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_LINE_NOT_MANAGED"))
            .andExpect(jsonPath("$.params.businessLineId").value(line2.toString()))
        manager
            .simulate(body(c.row(SALES, flat(100))))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_LINE_NOT_MANAGED"))

        val u = c.person("budget.prepare")
        val other = Company()
        val foreign = "{\"accountId\":\"${other.account(SALES)}\",\"costCenterId\":null,\"businessLineId\":null,\"months\":${flat(1)}}"
        repeat(2) {
            u
                .simulate(body(foreign))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("rows[0].accountId"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        }
        u
            .simulate(body("{\"accountId\":\"${UUID.randomUUID()}\",\"months\":${flat(1)}}"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("rows[0].accountId"))
        u
            .simulate(body(c.row(SALES, flat(100)), year = 2022))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("year"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        assertTrue(auditEvents(c.tenant, "budget_version.create").isEmpty())
    }

    private fun ResultActions.result(field: String): List<Long> = read<List<Number>>("$.resultBeforeTax.$field").map { it.toLong() }

    @Test
    fun `TC-REP-045-12 the effect on the result before tax equals the signed change of the rows`() {
        val c = Company()
        // The base year is 2026: a sale in January (+110 000), a cost in February (-22 000); December is not closed, so each cell's
        // December is the average of its eleven months (BR-REP-036): +10 000 for the sale, -2 000 for the cost.
        c.post("2026-01-15", CASH, SALES, 110_000)
        c.post("2026-02-10", COST, CASH, 22_000)
        val u = c.person("budget.prepare")
        val rows = c.row(SALES, flat(1_000)) + "," + c.row(SALARIES, flat(100))
        val percent = "\"adjustment\":{\"kind\":\"PERCENT\",\"value\":500}"

        val answer = u.simulate(body(rows, percent)).ok()
        val base = answer.result("base")
        assertEquals(110_000L, base[0])
        assertEquals(-22_000L, base[1])
        assertEquals(8_000L, base[11], "December: the sale's average less the cost's")
        assertEquals(0L, base[5])
        // The sale (a credit section) adds its +50 a month, the salaries (a debit section) subtract their +5.
        val projected = answer.result("projected")
        assertEquals(base.map { it + 45L }, projected)
        assertEquals(45L * 12, projected.sum() - base.sum(), "the footer's variation is the rows' signed change")
        // Nothing is stored.
        assertTrue(auditEvents(c.tenant, "budget_version.create").isEmpty())

        // Once December of the base year is closed, its real figure is the base.
        c.owner(
            "ALTER TABLE accounting_period DISABLE TRIGGER USER",
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2026 AND month = 12",
            "ALTER TABLE accounting_period ENABLE TRIGGER USER",
        )
        assertEquals(0L, u.simulate(body(rows, percent)).ok().result("base")[11])
    }

    @Test
    fun `TC-REP-045-13 the financial income adds to the result and the financial expense subtracts from it`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val income = c.row("613010201", flat(1_000))
        val expense = c.row(FINANCIAL, flat(1_000))

        fun fixed(value: Long) = "\"adjustment\":{\"kind\":\"FIXED\",\"value\":$value}"

        val incomeOnly = u.simulate(body(income, fixed(100))).ok()
        assertEquals(List(12) { 100L }, incomeOnly.result("projected").zip(incomeOnly.result("base")) { p, b -> p - b })
        val expenseOnly = u.simulate(body(expense, fixed(100))).ok()
        assertEquals(List(12) { -100L }, expenseOnly.result("projected").zip(expenseOnly.result("base")) { p, b -> p - b })
        // A cut by the section of the code: 6130102's family is 6, but it is a credit section.
        val both = u.simulate(body("$income,$expense", fixed(100))).ok()
        assertEquals(List(12) { 0L }, both.result("projected").zip(both.result("base")) { p, b -> p - b })
    }

    @Test
    fun `TC-REP-045-14 the result is read for a scope, and a line manager is limited to their lines`() {
        val c = Company()
        c.post("2026-01-15", CASH, SALES, 110_000)
        val line1 = TestDimensions.businessLine(c.tenant, "01")
        val line2 = TestDimensions.businessLine(c.tenant, "02")
        val u = c.person("budget.prepare")
        val rows = c.row(SALES, flat(1_000), businessLine = line1)

        // The posted line carries no business line: the company's base has it, line 01's does not.
        assertEquals(110_000L, u.simulate(body(rows)).ok().result("base")[0])
        val scoped = u.simulate(body(rows, "\"scope\":{\"businessLineId\":\"$line1\"}")).ok()
        assertEquals(List(12) { 0L }, scoped.result("base"))
        // Another company's cost centre or an unknown line is the same refusal as a row's.
        val foreign = TestDimensions.costCenter(Company().tenant, "01")
        u
            .simulate(body(rows, "\"scope\":{\"costCenterId\":\"$foreign\"}"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("scope.costCenterId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        u
            .simulate(body(rows, "\"scope\":{\"extra\":1}"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))

        val manager = c.person("budget_segment.prepare")
        c.owner(
            "INSERT INTO budget_line_manager (tenant_id, business_line_id, user_id, created_by) " +
                "VALUES ('${c.tenant}', '$line1', '${manager.id}', '${manager.id}')",
        )
        // Their lines only: the company's cells with no line are not theirs, and a line they do not manage is refused.
        assertEquals(List(12) { 0L }, manager.simulate(body(rows)).ok().result("base"))
        manager.simulate(body(rows, "\"scope\":{\"businessLineId\":\"$line1\"}")).ok()
        manager
            .simulate(body(rows, "\"scope\":{\"businessLineId\":\"$line2\"}"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_LINE_NOT_MANAGED"))
            .andExpect(jsonPath("$.params.businessLineId").value(line2.toString()))
    }

    private companion object {
        const val SIMULATIONS = "/api/v1/budget-simulations"
    }
}
