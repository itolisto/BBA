package com.bbacore.reporting.rep

import com.bbacore.reporting.fin.ReportApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * V338:Q14, ADR-0030: the result classifiers on a company with its own chart (the association's shape, [LedgerSeed.ownChart]):
 * its 5 is EXPENSE, 511 is COST, and every result account names its income-statement section. The sections, the result by
 * dimension, the business-line matrix, the monthly results and the budgeted income statement all cut by the account's own section,
 * and agree with each other (BR-FIN-004, BR-REP-005, BR-REP-020, BR-REP-023). ASTRA's own answers are
 * `AstraStatementsGoldenTest`'s.
 */
class OwnChartStatementsApiTest : ReportApiTest() {
    private val tenant: UUID = TestTenants.create()
    private val ids: Map<String, UUID> = LedgerSeed.ownChart(tenant)
    private val months = arrayOf("from" to "2026-01", "to" to "2026-11")

    private fun reader(): TestClient = client().also { it.signIn(TestUsers.createUser(tenant, "report.read", "budget.read").email) }

    private fun post(
        date: String,
        debit: String,
        credit: String,
        amount: Long,
        businessLine: UUID? = null,
        branch: UUID? = null,
    ) {
        fun line(
            code: String,
            d: Long,
            c: Long,
            dims: Boolean,
        ) = """{"accountId":"${ids.getValue(code)}","description":null,"debit":$d,"credit":$c""" +
            (if (dims) ""","businessLineId":${businessLine?.let { "\"$it\"" }},"branchId":${branch?.let { "\"$it\"" }}""" else "") + "}"
        val body =
            """{"date":"$date","concept":"Asiento de prueba","reference":null,"lines":[""" +
                listOf(
                    line(debit, amount, 0, debit.first() in '4'..'5'),
                    line(credit, 0, amount, credit.first() in '4'..'5'),
                ).joinToString(",") +
                "]}"
        journal
            .post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .andExpect(status().isCreated)
    }

    private val journal: TestClient by lazy {
        client().also { it.signIn(TestUsers.createUser(tenant, "journal.post", "journal.read").email) }
    }

    private fun books() {
        LedgerSeed.openYear(tenant, 2025)
        LedgerSeed.openYear(tenant, 2026)
        val line = TestDimensions.businessLine(tenant, "01")
        val branch = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        post("2026-02-05", "1110101", "31", 500_000)
        post("2026-03-05", "1110101", "41102", 100_000, businessLine = line, branch = branch)
        post("2026-03-06", "1110101", "4110102".let { "41102" }, 20_000, businessLine = line, branch = branch)
        post("2026-04-05", "51101", "1110101", 20_000, businessLine = line, branch = branch)
        post("2026-04-06", "51201", "1110101", 15_000, businessLine = line, branch = branch)
        post("2026-05-05", "51202", "1110101", 8_000, businessLine = line, branch = branch)
        post("2026-05-06", "1110101", "42", 7_000, branch = branch)
        post("2026-06-05", "1110101", "43", 3_000)
        post("2026-06-06", "52", "1110101", 2_000, branch = branch)
        post("2026-07-05", "51201", "21", 5_000)
    }

    private fun section(
        body: String,
        key: String,
    ): Long = (JsonPath.read<List<Any?>>(body, "$.sections[?(@.key=='$key')].amount").single() as Number).toLong()

    @Test
    fun `TC-FIN-004-30 the income statement cuts by the account's own section`() {
        books()
        val body =
            reader()
                .get("/api/v1/reports/income-statement", *months)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString

        assertEquals(120_000, section(body, "GROSS_SALES"))
        assertEquals(0, section(body, "SALES_DISCOUNTS"))
        assertEquals(20_000, section(body, "COST_OF_SALES"), "511 is cost; the rest of family 5 is not")
        assertEquals(28_000, section(body, "OPERATING_EXPENSES"), "family 5 outside 511 and 52 is an operating expense")
        assertEquals(3_000, section(body, "OTHER_INCOME"))
        assertEquals(7_000, section(body, "FINANCIAL_INCOME"))
        assertEquals(2_000, section(body, "FINANCIAL_EXPENSES"))
        assertEquals(80_000, amount(body, "$.result"), "120 - 20 - 28 + 3 + 7 - 2")
        // The V41 named rows are not applied to an account that names its own section: they stay in "the rest".
        assertEquals(
            listOf(0L, 0L, 120_000L),
            read<List<Number>>(body, "$.sections[?(@.key=='GROSS_SALES')].groups[*].amount").map { it.toLong() },
            "goods, services and the rest",
        )
        assertEquals(
            listOf(0L, 28_000L),
            read<List<Number>>(body, "$.sections[?(@.key=='OPERATING_EXPENSES')].groups[*].amount").map { it.toLong() },
            "the 612 row and the rest",
        )
        assertEquals(
            listOf("51201", "51202"),
            read<List<String>>(body, "$.sections[?(@.key=='OPERATING_EXPENSES')].rows[*].code"),
        )
    }

    @Test
    fun `TC-FIN-004-31 the trial balance reports the families the chart names`() {
        books()
        val body =
            reader()
                .get("/api/v1/reports/trial-balance", "from" to "2026-01-01", "to" to "2026-11-30", "level" to "5")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals("EXPENSE", row(body, "rows", "51201")["family"])
        assertEquals("COST", row(body, "rows", "51101")["family"])
        assertEquals("EXPENSE", row(body, "rows", "52")["family"])
        assertEquals("INCOME", row(body, "rows", "41102")["family"])
        assertEquals(amount(body, "$.totals.debit"), amount(body, "$.totals.credit"))
        // The balance sheet's groups match the association's layout: 11 current assets, 21 current liabilities, 3 equity.
        val sheet =
            reader()
                .get(
                    "/api/v1/reports/balance-sheet",
                    "asOf" to "2026-11",
                ).andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(0, amount(sheet, "$.difference"))
        assertEquals(
            listOf("CURRENT_ASSETS", "NON_CURRENT_ASSETS", "CURRENT_LIABILITIES", "NON_CURRENT_LIABILITIES", "EQUITY"),
            read<List<String>>(sheet, "$.groups[*].key"),
        )
    }

    @Test
    fun `TC-REP-002-30 the result by dimension agrees with the income statement on an own chart`() {
        books()
        val statement =
            reader()
                .get("/api/v1/reports/income-statement", *months)
                .andReturn()
                .response.contentAsString
        for (kind in listOf("regions", "branches", "business-lines")) {
            val body =
                reader()
                    .get("/api/v1/reports/results-by-dimension", "kind" to kind, *months)
                    .andReturn()
                    .response.contentAsString
            assertEquals(120_000 + 3_000, amount(body, "$.totals.income"), kind)
            assertEquals(20_000, amount(body, "$.totals.cost"), kind)
            assertEquals(28_000, amount(body, "$.totals.expenses"), kind)
            assertEquals(5_000, amount(body, "$.totals.financial"), kind)
            assertEquals(amount(statement, "$.result"), amount(body, "$.totals.result"), kind)
        }
    }

    @Test
    fun `TC-REP-018-30 the business-line matrix puts an own-chart account by its section`() {
        books()

        fun total(month: Int): String =
            reader()
                .get("/api/v1/reports/business-line-matrix", "year" to "2026", "month" to "$month")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        // March: the sales, with no goods or services split they are other sales, in net sales.
        assertEquals(120_000, amount(total(3), "$.total.netSales"))
        // April: the cost of sales (511) and an operating expense; July: an expense with no business line.
        total(4).let {
            assertEquals(20_000, amount(it, "$.total.otherCosts"))
            assertEquals(20_000, amount(it, "$.total.costOfSales"))
            assertEquals(15_000, amount(it, "$.total.operatingExpenses"))
        }
        assertEquals(5_000, amount(total(7), "$.total.operatingExpenses"))
        // The financial accounts (52) and other income (43) lie below the operating result.
        total(6).let {
            assertEquals(0, amount(it, "$.total.operatingExpenses"))
            assertEquals(0, amount(it, "$.total.netSales"))
        }
    }

    @Test
    fun `TC-REP-007-30 monthly results and the budgeted income statement on an own chart`() {
        books()
        val monthly =
            reader()
                .get(
                    "/api/v1/reports/monthly-results",
                    "asOf" to "2026-07-31",
                ).andExpect(status().isOk)
                .andReturn()
                .response.contentAsString

        fun total(field: String): Long = read<List<Number>>(monthly, "$.months[*].$field").sumOf { it.toLong() }
        assertEquals(120_000, total("netSales"))
        assertEquals(20_000, total("costOfSales"))
        assertEquals(28_000, total("operatingExpenses"))
        assertEquals(3_000, total("otherIncome"))
        assertEquals(5_000, total("financial"))
        val budget = (listOf("41102", "51101", "51201", "51202", "52", "42", "43"))
        TestTenants.asOwner(tenant) {
            it.createStatement().executeUpdate(
                "UPDATE account SET budgetable = true WHERE code IN (${budget.joinToString { c ->
                    "'$c'"
                }})",
            )
        }
        BudgetSeed.approved(tenant, 2026, budget.associate { ids.getValue(it) to BudgetSeed.flat(1_000) })
        val statement =
            reader()
                .get(
                    "/api/v1/reports/budget-income-statement",
                    "year" to "2026",
                ).andExpect(status().isOk)
                .andReturn()
                .response.contentAsString

        fun figure(
            key: String,
            field: String,
        ): Long = (JsonPath.read<List<Any?>>(statement, "$.sections[?(@.key=='$key')].$field").single() as Number).toLong()
        assertEquals(12_000, figure("GROSS_SALES", "budget"))
        assertEquals(120_000, figure("GROSS_SALES", "real"))
        assertEquals(12_000, figure("COST_OF_SALES", "budget"))
        assertEquals(24_000, figure("OPERATING_EXPENSES", "budget"), "51201 and 51202, 12 x 1 000 each")
        assertEquals(28_000, figure("OPERATING_EXPENSES", "real"))
        assertEquals(12_000, figure("FINANCIAL_EXPENSES", "budget"))
        assertEquals(12_000, figure("FINANCIAL_INCOME", "budget"))
        assertEquals(12_000, figure("OTHER_INCOME", "budget"))
    }
}
