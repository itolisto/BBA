package com.bbacore.reporting.rep

import com.bbacore.reporting.rep.BudgetSeed.flat
import com.bbacore.reporting.rep.Dash.Companion.CASH
import com.bbacore.reporting.rep.Dash.Companion.COST
import com.bbacore.reporting.rep.Dash.Companion.DISCOUNT
import com.bbacore.reporting.rep.Dash.Companion.FINANCIAL
import com.bbacore.reporting.rep.Dash.Companion.OTHER_INCOME
import com.bbacore.reporting.rep.Dash.Companion.SALARIES
import com.bbacore.reporting.rep.Dash.Companion.SALES
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Slice 18d's budget beside the actual (BR-REP-021): the board's tile (UC-REP-005 `budget`) and the budget by month (UC-REP-007
 * `budget`). The entries are manual ones posted through the ledger's API; the versions are written by [BudgetSeed].
 */
class BudgetBesideActualApiTest : AbstractApiTest() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)

    private val mapper = ObjectMapper()

    private fun TestClient.read(
        path: String,
        vararg query: Pair<String, String>,
    ): JsonNode = mapper.readTree(get(path, *query).json())

    private fun JsonNode.long(field: String): Long? = get(field)?.takeIf { !it.isNull }?.asLong()

    @Test
    fun `TC-REP-005-09 the tile's figures`() {
        val c = company()
        BudgetSeed.approved(
            c.tenant,
            2026,
            mapOf(c.id(SALES) to flat(120_000), c.id(DISCOUNT) to flat(10_000), c.id(OTHER_INCOME) to flat(50_000)),
        )
        c.post("2026-01-05", CASH, SALES, 300_000)
        c.post("2026-03-05", DISCOUNT, CASH, 5_000)
        c.post("2026-02-05", CASH, OTHER_INCOME, 20_000)
        c.post("2026-11-25", CASH, SALES, 999_000)
        val board = c.client("report.read", "budget.read").read(BOARD)
        val budget = board["budget"]
        val card = board["years"].last()
        assertEquals(295_000L, card.long("netSales"), "the sale after today is not in the card")
        assertEquals(1, budget["versionNumber"].asInt())
        assertEquals(12 * 110_000L, budget.long("annual"), "net sales: the sales lines less the discount's, no other income")
        assertEquals(11 * 110_000L, budget.long("toDate"), "January to November, November whole")
        assertEquals(card.long("netSales"), budget.long("actual"))
        assertEquals(295_000L - 11 * 110_000L, budget.long("variation"))
        assertEquals(2_235L, budget.long("executionBp"), "295 000 / 1 320 000, half away from zero")
        assertTrue(budget["original"].isNull)

        // A month chosen (BR-REP-024, user 2026-12-09): that month's budget alone against that month's net sales.
        val january = c.client("report.read", "budget.read").read(BOARD, "month" to "1")["budget"]
        assertEquals(110_000L, january.long("annual"), "the month's budget: 120 000 less 10 000")
        assertEquals(110_000L, january.long("toDate"))
        assertEquals(300_000L, january.long("actual"))
        assertEquals(190_000L, january.long("variation"))
        assertEquals(27_273L, january.long("executionBp"), "300 000 / 110 000, half away from zero")
        assertEquals(295_000L, board["results"].long("netSales"), "the whole year's results are unchanged")
    }

    @Test
    fun `TC-REP-005-10 a past year, a modification and no version`() {
        clock.setTo(Instant.parse("2027-03-10T18:00:00Z"))
        val c = company()
        LedgerSeed.openYear(c.tenant, 2027)
        BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(SALES) to flat(100_000)))
        BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(SALES) to flat(90_000)))
        BudgetSeed.draft(c.tenant, 2027, mapOf(c.id(SALES) to flat(1_000)))
        c.post("2026-05-05", CASH, SALES, 400_000)
        c.post("2027-02-01", CASH, SALES, 10_000)
        val reader = c.client("report.read", "budget.read")

        val past = reader.read(BOARD, "year" to "2026")["budget"]
        assertEquals(2, past["versionNumber"].asInt())
        assertEquals(12 * 90_000L, past.long("annual"))
        assertEquals(past.long("annual"), past.long("toDate"), "December 31: the whole year")
        assertEquals(400_000L, past.long("actual"))
        assertEquals(12 * 100_000L, past.long("original"))

        val current = reader.read(BOARD, "year" to "2027")["budget"]
        assertEquals(10_000L, current.long("actual"))
        listOf("versionNumber", "annual", "toDate", "variation", "executionBp", "original").forEach {
            assertTrue(current[it].isNull, "$it with a draft only")
        }
        assertTrue(c.client("report.read").read(BOARD, "year" to "2026")["budget"].isNull, "report.read alone")
    }

    @Test
    fun `TC-REP-007-10 the budget by month`() {
        val c = company()
        BudgetSeed.approved(
            c.tenant,
            2026,
            mapOf(
                c.id(SALES) to (1..12).map { it * 1_000L },
                c.id(DISCOUNT) to flat(500),
                c.id(COST) to flat(30_000),
                c.id(SALARIES) to flat(20_000),
                c.id(OTHER_INCOME) to flat(4_000),
                c.id(FINANCIAL) to flat(1_000),
                c.id(FINANCIAL_INCOME) to flat(300),
            ),
        )
        c.post("2026-11-03", CASH, SALES, 50_000)
        c.post("2026-11-16", CASH, SALES, 70_000)
        val reader = c.client("report.read", "budget.read")
        val body = reader.read(MONTHLY, "asOf" to "2026-11-15")
        val months = body["months"]
        assertEquals(11, months.size())
        months.forEachIndexed { i, month ->
            val m = i + 1
            val netSales = m * 1_000L - 500
            assertEquals(netSales, month["budget"].long("netSales"), "month $m")
            assertEquals(netSales - 30_000 - 20_000 + 4_000 + 300 - 1_000, month["budget"].long("result"), "month $m")
        }
        assertEquals(50_000L, months[10].long("netSales"), "the actual stops at the 15th; the budget is November whole")
        assertEquals(months.sumOf { it["budget"].long("netSales")!! }, body["totals"]["budget"].long("netSales"))
        assertEquals(months.sumOf { it["budget"].long("result")!! }, body["totals"]["budget"].long("result"))

        BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(SALES) to flat(7_000)))
        val after = reader.read(MONTHLY, "asOf" to "2026-11-15")
        after["months"].forEach {
            assertEquals(7_000L, it["budget"].long("netSales"))
            assertEquals(7_000L, it["budget"].long("result"))
        }
    }

    @Test
    fun `TC-REP-007-11 no budget`() {
        val c = company()
        c.post("2026-02-05", CASH, SALES, 50_000)
        val draft = BudgetSeed.draft(c.tenant, 2026, mapOf(c.id(SALES) to flat(1_000)))
        val alone = c.client("report.read")
        val both = c.client("report.read", "budget.read")

        fun budgets(body: JsonNode) = body["months"].map { it["budget"] } + body["totals"]["budget"]

        fun actual(body: JsonNode): JsonNode =
            body.deepCopy<JsonNode>().also { copy ->
                copy["months"].forEach { (it as ObjectNode).remove("budget") }
                (copy["totals"] as ObjectNode).remove("budget")
            }
        val answers = mutableListOf(alone.read(MONTHLY), both.read(MONTHLY))
        answers.forEach { body -> assertTrue(budgets(body).all { it.isNull }, "a draft only") }
        c.owner(
            "UPDATE budget_version SET status = 'DESCARTADA', discarded_by = created_by, discarded_at = now(), version = version + 1 WHERE id = '$draft'",
        )
        BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(SALES) to flat(1_000)))
        val withVersion = alone.read(MONTHLY)
        assertTrue(budgets(withVersion).all { it.isNull }, "report.read alone, a version approved")
        val shown = both.read(MONTHLY)
        assertTrue(budgets(shown).none { it.isNull })
        answers += listOf(withVersion, shown)
        answers.forEach { assertEquals(actual(answers.first()), actual(it)) }
    }

    private companion object {
        const val BOARD = "/api/v1/reports/board"
        const val MONTHLY = "/api/v1/reports/monthly-results"

        /** Financial income, under 6130102 (BR-FIN-004). */
        const val FINANCIAL_INCOME = "613010201"
    }
}
