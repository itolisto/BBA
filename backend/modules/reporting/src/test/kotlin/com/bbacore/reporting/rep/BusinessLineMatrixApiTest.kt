package com.bbacore.reporting.rep

import com.bbacore.reporting.fin.ReportApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-REP-018, the business-line matrix (BR-REP-023, BR-REP-024), on entries posted through the ledger's API with a business line on
 * their lines, compared with UC-FIN-004 for the same range; with it UC-REP-002's `netSales` (BR-REP-005 as revised) and UC-REP-007's
 * operating figures (slice 18b). The clock is at 2026-11-17 and 2025 and 2026 are open (ReportApiTest).
 */
class BusinessLineMatrixApiTest : ReportApiTest() {
    private val report = "business-line-matrix"

    private data class Line(
        val code: String,
        val debit: Long = 0,
        val credit: Long = 0,
        val businessLine: UUID? = null,
    )

    /** The accounts a test adds to a company's chart, by company and code. */
    private val added = mutableMapOf<Pair<UUID, String>, UUID>()

    private fun World.account(code: String): UUID = added[tenant to code] ?: id(code)

    /**
     * A company posting account 511030101 under new groups 51103 and 5110301, as UC-COA-005 would add them: the V41 chart has no
     * family-5 account outside 51101 and 51102, so BR-REP-023's "other costs" needs one.
     */
    private fun World.otherCostAccount() {
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { st ->
                listOf("51103" to "511", "5110301" to "51103").forEach { (code, parent) ->
                    st.execute(
                        "INSERT INTO account (tenant_id, code, name, parent_id, role) SELECT tenant_id, '$code', 'Otros costos', id, " +
                            "'GROUP' FROM account WHERE tenant_id = '$tenant' AND code = '$parent'",
                    )
                }
                st.execute(
                    "INSERT INTO account (tenant_id, code, name, parent_id, role) SELECT tenant_id, '$OTHER_COST', 'Otros costos', id, " +
                        "'POSTING' FROM account WHERE tenant_id = '$tenant' AND code = '5110301'",
                )
            }
        }
        val id = TestTenants.query(tenant, "SELECT id FROM account WHERE code = ?", OTHER_COST).single()["id"] as UUID
        added[tenant to OTHER_COST] = id
    }

    /** A result line on [line]'s account against cash, with its business line; the entry's id. */
    private fun World.result(
        date: String,
        line: Line,
    ): UUID {
        fun ref(id: UUID?) = id?.let { "\"$it\"" } ?: "null"
        val amount = line.debit + line.credit
        val body =
            """{"date":"$date","concept":"Asiento por línea","reference":null,"lines":[""" +
                """{"accountId":"${account(line.code)}","description":null,"debit":${line.debit},"credit":${line.credit},""" +
                """"businessLineId":${ref(line.businessLine)}},""" +
                """{"accountId":"${id(CASH)}","description":null,"debit":${line.credit},"credit":${line.debit}}]}"""
        check(amount > 0)
        val answer =
            client
                .post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read<String>(answer, "$.id"))
    }

    private fun columns(body: String): List<Map<String, Any?>> = read(body, "$.columns")

    private fun code(column: Map<String, Any?>): String? = (column["line"] as Map<*, *>?)?.get("code") as String?

    private fun figures(
        body: String,
        code: String?,
    ): Map<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        return columns(body).single { code(it) == code }["figures"] as Map<String, Any?>
    }

    private fun Map<String, Any?>.cents(field: String): Long? = (this[field] as Number?)?.toLong()

    private fun section(
        statement: String,
        key: String,
    ): Long = JsonPath.read<List<Number>>(statement, "$.sections[?(@.key=='$key')].amount").single().toLong()

    /** Lines 01 and 02, and TC-REP-018-02's entries: every row of BR-REP-023. */
    private inner class Fixture(
        val w: World,
    ) {
        val one = TestDimensions.businessLine(w.tenant, "01")
        val two = TestDimensions.businessLine(w.tenant, "02")

        init {
            w.otherCostAccount()
            w.result("2026-03-08", Line(OTHER_COST, debit = 1_500, businessLine = one))
            w.result("2026-03-05", Line(SALES, credit = 100_000, businessLine = one))
            w.result("2026-03-05", Line(SERVICES, credit = 50_000, businessLine = one))
            w.result("2026-03-06", Line(SERVICES_DISCOUNT, debit = 5_000, businessLine = one))
            w.result("2026-03-06", Line(DISCOUNT, debit = 2_000, businessLine = one))
            w.result("2026-03-07", Line(COST, debit = 40_000, businessLine = one))
            w.result("2026-03-07", Line(SERVICES_COST, debit = 20_000, businessLine = one))
            w.result("2026-04-05", Line(SALARIES, debit = 15_000, businessLine = two))
            w.result("2026-04-06", Line(FINANCIAL, debit = 3_000, businessLine = two))
            w.result("2026-04-07", Line(OTHER_INCOME, credit = 7_000, businessLine = two))
            w.void(w.result("2026-04-08", Line(SALARIES, debit = 9_000, businessLine = two)))
            w.result("2026-05-05", Line(SALES, credit = 10_000))
        }
    }

    @Test
    fun `TC-REP-018-02 the rows and the lines`() {
        val w = World()
        Fixture(w)
        val body = w.json(report)
        assertEquals(listOf("01", "02", null), columns(body).map(::code), "the active lines by code, then Sin línea asignada")

        val one = figures(body, "01")
        assertEquals(
            listOf(100_000L, 50_000L, 7_000L, 143_000L, 40_000L, 20_000L, 1_500L, 61_500L, 81_500L, 0L, 81_500L),
            ROWS.map { one.cents(it) },
            "the discounts in row 3 only; the company's cost account under 51103 in other costs",
        )
        assertEquals(5_699L, one.cents("operatingMarginBp"), "81 500 / 143 000, half away from zero")
        val two = figures(body, "02")
        assertEquals(0L, two.cents("netSales"), "other income is below the operating result")
        assertEquals(15_000L, two.cents("operatingExpenses"), "the financial expense is nowhere; the voided entry nets to zero")
        assertEquals(-15_000L, two.cents("operatingResult"))
        assertNull(two.cents("operatingMarginBp"))
        val none = figures(body, null)
        assertEquals(10_000L, none.cents("goodsSales"), "a line with no business line, under Sin línea asignada")
        for (column in columns(body)) {
            @Suppress("UNCHECKED_CAST")
            val f = column["figures"] as Map<String, Any?>
            assertEquals(
                f.cents("goodsSales")!! + f.cents("servicesSales")!! - f.cents("returnsAndDiscounts")!!,
                f.cents("netSales"),
                "(1) + (2) - (3) = (4)",
            )
        }
        assertEquals(9_346L, one.cents("salesShareBp"))
        assertEquals(0L, two.cents("salesShareBp"))
        assertEquals(654L, none.cents("salesShareBp"))
    }

    @Test
    fun `TC-REP-018-03 the total equals the income statement`() {
        val w = World()
        Fixture(w)
        for ((query, range) in listOf(
            arrayOf("month" to "3") to ("2026-03" to "2026-03"),
            emptyArray<Pair<String, String>>() to ("2026-01" to "2026-11"),
        )) {
            val body = w.json(report, *query)
            val statement = w.json("income-statement", "from" to range.first, "to" to range.second)

            @Suppress("UNCHECKED_CAST")
            val total = read<Map<String, Any?>>(body, "$.total")
            for ((field, key) in listOf(
                "netSales" to "NET_SALES",
                "costOfSales" to "COST_OF_SALES",
                "grossProfit" to "GROSS_PROFIT",
                "operatingExpenses" to "OPERATING_EXPENSES",
                "operatingResult" to "OPERATING_RESULT",
            )) {
                assertEquals(section(statement, key), total.cents(field), "$field over $range")
                assertEquals(
                    columns(body).sumOf {
                        @Suppress("UNCHECKED_CAST")
                        (it["figures"] as Map<String, Any?>).cents(field)!!
                    },
                    total.cents(field),
                    "the columns add up to the total: $field",
                )
            }
            // The table by business line of the boards is the matrix cut to five columns.
            val board = w.json("management", *query)
            assertEquals(total.cents("netSales"), amount(board, "$.byLine.total.netSales"))
            assertEquals(total.cents("operatingResult"), amount(board, "$.byLine.total.operatingResult"))
            assertEquals(
                columns(body).map(::code),
                read<List<Map<String, Any?>>>(board, "$.byLine.rows").map { (it["line"] as Map<*, *>?)?.get("code") as String? },
            )
        }
    }

    @Test
    fun `TC-REP-018-04 margins and shares`() {
        val w = World()
        val one = TestDimensions.businessLine(w.tenant, "01")
        val two = TestDimensions.businessLine(w.tenant, "02")
        val three = TestDimensions.businessLine(w.tenant, "03")
        w.result("2026-03-05", Line(SALES, credit = 20_000, businessLine = one))
        w.result("2026-03-06", Line(SALES, credit = 10_000, businessLine = two))
        w.result("2026-04-05", Line(SALES, credit = 1_000, businessLine = three))
        w.result("2026-04-06", Line(DISCOUNT, debit = 3_000, businessLine = three))

        val march = w.json(report, "month" to "3")
        assertEquals(6_667L, figures(march, "01").cents("salesShareBp"))
        assertEquals(3_333L, figures(march, "02").cents("salesShareBp"))
        assertEquals(0L, figures(march, null).cents("salesShareBp"))
        val april = w.json(report, "month" to "4")
        assertEquals(-2_000L, figures(april, "03").cents("netSales"))
        assertNull(figures(april, "03").cents("operatingMarginBp"), "net sales below zero")
        assertNull(figures(april, "03").cents("salesShareBp"), "the company's net sales below zero")
        val june = w.json(report, "month" to "6")
        columns(june).forEach {
            @Suppress("UNCHECKED_CAST")
            val f = it["figures"] as Map<String, Any?>
            assertNull(f["operatingMarginBp"])
            assertNull(f["salesShareBp"])
        }
    }

    @Test
    fun `TC-REP-018-05 the accounts`() {
        val w = World()
        Fixture(w)
        val body = w.json(report, "accounts" to "true")
        val accounts = read<List<Map<String, Any?>>>(body, "$.accounts")
        assertEquals(
            listOf(SALES, DISCOUNT, SERVICES, SERVICES_DISCOUNT, COST, SERVICES_COST, OTHER_COST, SALARIES),
            accounts.map { it["code"] },
            "by code; other income and the financial expense are below the operating result",
        )
        assertEquals(
            listOf(
                "GOODS_SALES",
                "RETURNS_AND_DISCOUNTS",
                "SERVICES_SALES",
                "RETURNS_AND_DISCOUNTS",
                "PRODUCT_COST",
                "SERVICE_COST",
                "OTHER_COSTS",
                "OPERATING_EXPENSES",
            ),
            accounts.map { it["row"] },
        )
        for (account in accounts) {
            val amounts = (account["amounts"] as List<*>).map { (it as Number).toLong() }
            assertEquals(columns(body).size, amounts.size)
            assertEquals(amounts.sum(), (account["total"] as Number).toLong())
        }
        val returns = accounts.filter { it["row"] == "RETURNS_AND_DISCOUNTS" }.sumOf { (it["total"] as Number).toLong() }
        assertEquals(read<Map<String, Any?>>(body, "$.total").cents("returnsAndDiscounts"), returns)
        assertNull(read<Any?>(w.json(report, "accounts" to "false"), "$.accounts"))
        assertNull(read<Any?>(w.json(report), "$.accounts"))
    }

    @Test
    fun `TC-REP-018-06 which columns`() {
        val w = World()
        TestDimensions.businessLine(w.tenant, "03")
        val inactive = TestDimensions.businessLine(w.tenant, "04")
        val gone = TestDimensions.businessLine(w.tenant, "05")
        w.result("2026-03-05", Line(SALES, credit = 1_000, businessLine = inactive))
        TestDimensions.setActive(w.tenant, "business_line", inactive, false)
        TestDimensions.setActive(w.tenant, "business_line", gone, false)
        val body = w.json(report)
        assertEquals(listOf("03", "04", null), columns(body).map(::code))
        assertEquals(false, (columns(body)[1]["line"] as Map<*, *>)["active"])
        assertEquals(0L, figures(body, "03").cents("netSales"))
    }

    @Test
    fun `TC-REP-018-07 CSV`() {
        val w = World()
        Fixture(w)
        val text = w.csv(report, "month" to "3", "accounts" to "true")
        val lines = text.trimEnd().lines()
        assertEquals("\"Concepto\",\"01 Línea 01\",\"02 Línea 02\",\"Sin línea asignada\",\"Total\"", lines[0])
        assertEquals("\"Ventas netas\",1430.00,0.00,0.00,1430.00", lines[4])
        assertEquals("\"Margen operativo\",56.99,,,56.99", lines[12])
        assertEquals(1 + 13 + 7, lines.size, "the header, the 13 rows and March's seven accounts")
        assertTrue(lines.any { it.startsWith("\"411020101 ") })
        val export = w.exports().single()
        assertTrue(export.contains("business-line-matrix") && export.contains("\"month\": 3"), export)
        assertFalse(w.csv(report).contains("\"411010101 "), "no accounts unless asked")
    }

    @Test
    fun `TC-REP-018-08 parameters, permission and tenant isolation`() {
        val a = World()
        val b = World()
        TestDimensions.businessLine(a.tenant, "77")
        TestDimensions.businessLine(b.tenant, "01")
        a.result("2026-03-05", Line(SALES, credit = 99_900))
        b.result("2026-03-05", Line(SALES, credit = 12_300))
        b.get(report, "accounts" to "yes").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("accounts"))
        b.get(report, "month" to "13").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("month"))
        val body = b.json(report)
        assertEquals(listOf("01", null), columns(body).map(::code), "A's business lines never appear")
        assertEquals(12_300L, read<Map<String, Any?>>(body, "$.total").cents("netSales"))
        World("journal.read").get(report).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("report.read"))
    }

    // ---- UC-REP-002 and UC-REP-007 as revised (slice 18b) ----------------------------------------------------------

    @Test
    fun `TC-REP-002-11 net sales by value equal the income statement's`() {
        val w = World()
        Fixture(w)
        val body = w.json("results-by-dimension", "kind" to "business-lines", "from" to "2026-01", "to" to "2026-11")
        val statement = w.json("income-statement", "from" to "2026-01", "to" to "2026-11")
        assertEquals(section(statement, "NET_SALES"), amount(body, "$.totals.netSales"))
        val rows = read<List<Map<String, Any?>>>(body, "$.rows")
        assertEquals(143_000L, rows.single { (it["value"] as Map<*, *>?)?.get("code") == "01" }.cents("netSales"))
        assertEquals(
            0L,
            rows.single { (it["value"] as Map<*, *>?)?.get("code") == "02" }.cents("netSales"),
            "other income is not net sales",
        )
        assertEquals(7_000L, rows.single { (it["value"] as Map<*, *>?)?.get("code") == "02" }.cents("income"), "but it is income")
    }

    @Test
    fun `TC-REP-007-12 each month's gross profit and operating result`() {
        val w = World()
        Fixture(w)
        val body = w.json("monthly-results", "asOf" to "2026-04-30")
        val march = read<Map<String, Any?>>(body, "$.months[2]")
        assertEquals(81_500L, march.cents("grossProfit"))
        assertEquals(81_500L, march.cents("operatingResult"))
        val april = read<Map<String, Any?>>(body, "$.months[3]")
        assertEquals(0L, april.cents("grossProfit"))
        assertEquals(-15_000L, april.cents("operatingResult"))
        val statement = w.json("income-statement", "from" to "2026-01", "to" to "2026-04")
        assertEquals(section(statement, "GROSS_PROFIT"), amount(body, "$.totals.grossProfit"))
        assertEquals(section(statement, "OPERATING_RESULT"), amount(body, "$.totals.operatingResult"))
    }

    private companion object {
        const val SERVICES = "411020101"
        const val SERVICES_DISCOUNT = "411020501"
        const val SERVICES_COST = "511020301"
        const val OTHER_COST = "511030101"
        val ROWS =
            listOf(
                "goodsSales",
                "servicesSales",
                "returnsAndDiscounts",
                "netSales",
                "productCost",
                "serviceCost",
                "otherCosts",
                "costOfSales",
                "grossProfit",
                "operatingExpenses",
                "operatingResult",
            )
    }
}
