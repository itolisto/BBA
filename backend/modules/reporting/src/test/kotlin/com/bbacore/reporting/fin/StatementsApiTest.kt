package com.bbacore.reporting.fin

import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath

/** UC-FIN-001 (trial balance) and UC-FIN-004..006 (the three statements), all from the stored balances. */
class StatementsApiTest : ReportApiTest() {
    private val year = arrayOf("from" to "2026-01", "to" to "2026-12")
    private val days = arrayOf("from" to "2026-01-01", "to" to "2026-12-31")

    // ---- UC-FIN-001 -------------------------------------------------------------------------------------------------

    @Test
    fun `TC-FIN-001-02 movements and closing, TC-FIN-001-03 opening`() {
        val w = World()
        w.books()

        val body = w.json("trial-balance", "from" to "2026-03-01", "to" to "2026-04-30", "level" to "6")
        val cash = row(body, "rows", CASH)
        // Cash opens with 2025's 600.00 and February's capital; March and April move it.
        assertEquals(1_060_000, (cash["openingDebit"] as Number).toLong())
        assertEquals(530_000, (cash["debit"] as Number).toLong())
        assertEquals(220_000, (cash["credit"] as Number).toLong())
        assertEquals(1_370_000, (cash["closingDebit"] as Number).toLong())
        assertEquals(0, (cash["closingCredit"] as Number).toLong())
        val suppliers = row(body, "rows", SUPPLIERS)
        assertEquals(80_000, (suppliers["closingCredit"] as Number).toLong())
        assertEquals(amount(body, "$.totals.debit"), amount(body, "$.totals.credit"))
        assertEquals(listOf(true, true, true), listOf("opening", "period", "closing").map { read<Boolean>(body, "$.balanced.$it") })

        val march = w.json("trial-balance", "from" to "2026-03-01", "to" to "2026-03-31", "level" to "6")
        assertEquals(1_060_000, (row(march, "rows", CASH)["openingDebit"] as Number).toLong())
        assertEquals(1_000_000, (row(march, "rows", CAPITAL)["openingCredit"] as Number).toLong())
    }

    @Test
    fun `TC-FIN-001-04 the year reset`() {
        val w = World()
        w.books()

        val body = w.json("trial-balance", "from" to "2026-01-01", "to" to "2026-03-31", "level" to "6")

        // Sales open 2026 at zero, though 2025 sold 1 000.00; cash carries 2025's 600.00.
        val sales = row(body, "rows", SALES)
        assertEquals(0, (sales["openingCredit"] as Number).toLong())
        assertEquals(500_000, (sales["credit"] as Number).toLong())
        assertEquals(60_000, (row(body, "rows", CASH)["openingDebit"] as Number).toLong())
        // 2025's result, 600.00, is one creditor row of the opening and of the closing: the opening still balances.
        assertEquals(60_000, amount(body, "$.priorYearsResult.openingCredit"))
        assertEquals(60_000, amount(body, "$.priorYearsResult.closingCredit"))
        assertTrue(read<Boolean>(body, "$.balanced.opening") && read<Boolean>(body, "$.balanced.closing"))
        assertEquals(amount(body, "$.totals.openingDebit"), amount(body, "$.totals.openingCredit"))
    }

    @Test
    fun `TC-FIN-001-05 levels`() {
        val w = World()
        w.books()

        val three = w.json("trial-balance", *days, "level" to "3")
        val six = w.json("trial-balance", *days, "level" to "6")

        // 411010101 (sales) and 411010501 (its discount) are one row at level 3, two at level 6.
        val group = row(three, "rows", "411")
        assertEquals(500_000, (group["credit"] as Number).toLong())
        assertEquals(20_000, (group["debit"] as Number).toLong())
        assertEquals(3, (group["level"] as Number).toInt())
        assertEquals(500_000, (row(six, "rows", SALES)["credit"] as Number).toLong())
        assertEquals(20_000, (row(six, "rows", DISCOUNT)["debit"] as Number).toLong())
        // Movements are the same at every level. Closing sides are not: at level 3 the discount (a debtor balance) nets into
        // the sales row, so both closing totals are lower by the same amount and each level still balances.
        for (total in listOf("debit", "credit")) {
            assertEquals(amount(three, "$.totals.$total"), amount(six, "$.totals.$total"), total)
        }
        assertEquals(20_000, amount(six, "$.totals.closingDebit") - amount(three, "$.totals.closingDebit"))
        for (body in listOf(three, six)) {
            assertEquals(amount(body, "$.totals.closingDebit"), amount(body, "$.totals.closingCredit"))
        }
        // The default level is 4.
        assertEquals(4, read<Int>(w.json("trial-balance", *days), "$.level"))
    }

    @Test
    fun `TC-FIN-001-06 voided entries count`() {
        val w = World()
        val entry = w.post("2026-03-10", CASH, SALES, 7_000)
        w.void(entry)

        val body = w.json("trial-balance", "from" to "2026-03-01", "to" to "2026-03-31", "level" to "6")

        // The original and its reversal are both in the movements; the closing nets to zero (BR-FIN-001).
        val cash = row(body, "rows", CASH)
        assertEquals(
            listOf(7_000L, 7_000L, 0L, 0L),
            listOf("debit", "credit", "closingDebit", "closingCredit").map {
                (cash[it] as Number).toLong()
            },
        )
    }

    @Test
    fun `TC-FIN-001-07 invalid parameters`() {
        val w = World()

        for ((query, param) in listOf(
            listOf("from" to "2026-13-01", "to" to "2026-12-31") to "from",
            listOf("from" to "2026-02-30", "to" to "2026-12-31") to "from",
            listOf("from" to "2026-03", "to" to "2026-03-31") to "from",
            listOf("from" to "2026-05-01", "to" to "2026-03-31") to "from",
            listOf("from" to "2025-11-01", "to" to "2026-02-28") to "to",
            listOf("from" to "2026-01-01", "to" to "2026-03-31", "level" to "7") to "level",
            listOf("to" to "2026-03-31") to "from",
            listOf("from" to "2026-01-01", "to" to "2026-03-31", "page" to "2") to "page",
        )) {
            w
                .get(
                    "trial-balance",
                    *query.toTypedArray(),
                ).expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(param))
        }
    }

    @Test
    fun `TC-FIN-001-16 accounts ALL adds the accounts with nothing`() {
        val w = World()
        w.books()
        val idle = "111010102"
        val inactive = "421010103"
        TestTenants.asOwner(w.tenant) { connection ->
            connection.prepareStatement("UPDATE account SET status = 'INACTIVE' WHERE code = ?").use {
                it.setString(1, inactive)
                it.executeUpdate()
            }
        }

        for (level in listOf("4", "6")) {
            val few = w.json("trial-balance", *days, "level" to level)
            val all = w.json("trial-balance", *days, "level" to level, "accounts" to "ALL")
            val fewCodes = read<List<String>>(few, "$.rows[*].code")
            val allCodes = read<List<String>>(all, "$.rows[*].code")
            assertTrue(allCodes.containsAll(fewCodes) && allCodes.size > fewCodes.size, "level $level")
            assertEquals(allCodes.sorted(), allCodes)
            // Every added row is a zero row; the totals and the three checks are the default's.
            val added = allCodes - fewCodes.toSet()
            added.forEach { code ->
                val zero = row(all, "rows", code)
                listOf("openingDebit", "openingCredit", "debit", "credit", "closingDebit", "closingCredit").forEach {
                    assertEquals(0L, (zero[it] as Number).toLong(), "$code $it")
                }
            }
            listOf("openingDebit", "openingCredit", "debit", "credit", "closingDebit", "closingCredit").forEach {
                assertEquals(amount(few, "$.totals.$it"), amount(all, "$.totals.$it"), it)
            }
            assertEquals(read<Any>(few, "$.balanced"), read<Any>(all, "$.balanced"))
        }
        val six = w.json("trial-balance", *days, "level" to "6", "accounts" to "ALL")
        assertEquals("ACTIVE", row(six, "rows", idle)["accountStatus"])
        assertEquals("INACTIVE", row(six, "rows", inactive)["accountStatus"])
        // A group with only idle descendants is a zero row at level 4; the default leaves it out.
        val four = w.json("trial-balance", *days, "level" to "4", "accounts" to "ALL")
        assertEquals(0L, (row(four, "rows", "51102")["debit"] as Number).toLong())
        assertTrue(
            read<List<String>>(w.json("trial-balance", *days, "level" to "4", "accounts" to "WITH_ACTIVITY"), "$.rows[*].code").none {
                it ==
                    "51102"
            },
        )

        // Under a branch filter: the same rows, with the filtered (here zero) figures.
        val branch = TestDimensions.branch(w.tenant, TestDimensions.region(w.tenant, "01"), "0101", "ASTRA Zona 12")
        val filtered = w.json("trial-balance", *days, "level" to "6", "accounts" to "ALL", "branchId" to branch.toString())
        assertEquals(read<List<String>>(six, "$.rows[*].code"), read<List<String>>(filtered, "$.rows[*].code"))
        assertEquals(0L, amount(filtered, "$.totals.debit"))
        assertTrue(read<Boolean>(filtered, "$.filtered"))

        // The CSV carries the rows and the parameter.
        val csv = w.csv("trial-balance", *days, "level" to "6", "accounts" to "ALL")
        assertTrue(csv.contains("\"$idle\",\"") && csv.contains("\"$inactive\",\""), csv)
        assertTrue(w.exports().single().contains("ALL"))
        assertEquals(
            read<Int>(six, "$.rows.length()") + 3,
            csv.trim().split("\r\n").size,
        )

        w
            .get(
                "trial-balance",
                *days,
                "accounts" to "ACTIVE",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("accounts"))
    }

    @Test
    fun `TC-FIN-001-08 CSV`() {
        val w = World()
        w.books()

        val csv = w.csv("trial-balance", *days, "level" to "6")
        val lines = csv.trim().split("\r\n")

        assertEquals(
            "\"Código\",\"Cuenta\",\"Inicial deudor\",\"Inicial acreedor\",\"Debe\",\"Haber\",\"Cierre deudor\",\"Cierre acreedor\",\"Final deudor\",\"Final acreedor\"",
            lines.first(),
        )
        // Cash in 2026: opens with 600.00, debits 15 300.00, credits 2 300.00, closes at 13 600.00.
        assertTrue(lines.any { it.startsWith("\"$CASH\",\"Caja Tienda\",600.00,0.00,15300.00,2300.00,0.00,0.00,13600.00,0.00") }, csv)
        assertTrue(lines.last().startsWith("\"\",\"Totales\","), lines.last())
        val export = w.exports().single()
        assertTrue(export.contains("trial-balance") && export.contains("2026-01") && export.contains("csv"), export)
    }

    @Test
    fun `TC-FIN-001-09 no permission, TC-FIN-001-10 tenant isolation`() {
        val a = World()
        val b = World()
        a.books()
        b.post("2026-03-10", CASH, SALES, 1_000)

        World(
            "journal.read",
        ).get("trial-balance", *days).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("report.read"))
        val body = b.json("trial-balance", *days, "level" to "6")
        assertEquals(1_000, (row(body, "rows", CASH)["debit"] as Number).toLong())
        assertEquals(1_000, amount(body, "$.totals.debit"))
    }

    // ---- UC-FIN-004 -------------------------------------------------------------------------------------------------

    private fun section(
        body: String,
        key: String,
    ): Long = (read<List<Number>>(body, "$.sections[?(@.key=='$key')].amount").single()).toLong()

    @Test
    fun `TC-FIN-004-02 sections, TC-FIN-004-03 the result is income less costs and expenses`() {
        val w = World()
        w.books()

        val body = w.json("income-statement", *year)

        assertEquals(500_000, section(body, "GROSS_SALES"))
        assertEquals(20_000, section(body, "SALES_DISCOUNTS"))
        assertEquals(480_000, section(body, "NET_SALES"))
        assertEquals(200_000, section(body, "COST_OF_SALES"))
        assertEquals(280_000, section(body, "GROSS_PROFIT"))
        assertEquals(80_000, section(body, "OPERATING_EXPENSES"))
        assertEquals(200_000, section(body, "OPERATING_RESULT"))
        assertEquals(30_000, section(body, "OTHER_INCOME"))
        assertEquals(0, section(body, "FINANCIAL_INCOME"))
        assertEquals(10_000, section(body, "FINANCIAL_EXPENSES"))
        assertEquals(220_000, section(body, "RESULT_BEFORE_TAX"))
        assertEquals(220_000, amount(body, "$.result"))
        assertTrue(read<Boolean>(body, "$.preliminary"))
        // The same figure the balance sheet shows as the result of the year.
        assertEquals(amount(body, "$.result"), amount(w.json("balance-sheet", "asOf" to "2026-12"), "$.yearResult"))
        // A detail row of a section, at level 5.
        assertEquals(1, read<List<Any>>(body, "$.sections[?(@.key=='SALES_DISCOUNTS')].rows[?(@.code=='4110105')]").size)
    }

    @Test
    fun `TC-FIN-004-02 financial income is its own section though its accounts are in family 6`() {
        val w = World()
        w.post("2026-03-05", CASH, "613010201", 7_000)
        w.post("2026-03-06", SALARIES, CASH, 2_000)

        val body = w.json("income-statement", *year)

        // 6130102 holds creditor accounts inside the expense family: income of 70.00, not a negative operating expense.
        assertEquals(7_000, section(body, "FINANCIAL_INCOME"))
        assertEquals(2_000, section(body, "OPERATING_EXPENSES"))
        assertEquals(-2_000, section(body, "OPERATING_RESULT"))
        assertEquals(5_000, amount(body, "$.result"))
        assertEquals(5_000, amount(w.json("balance-sheet", "asOf" to "2026-12"), "$.yearResult"))
    }

    @Test
    fun `TC-FIN-004-04 only the range, TC-FIN-004-05 invalid parameters permission and tenant, TC-FIN-004-06 CSV`() {
        val w = World()
        val other = World()
        w.books()

        // April and May only: other income 300.00, salaries 800.00, financial expense 100.00.
        val body = w.json("income-statement", "from" to "2026-04", "to" to "2026-05")
        assertEquals(0, section(body, "GROSS_SALES"))
        assertEquals(-60_000, amount(body, "$.result"))
        w.get("income-statement", "from" to "2025-12", "to" to "2026-02").expectError(400, "QUERY_PARAM_INVALID")
        World("journal.read").get("income-statement", *year).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(0, amount(other.json("income-statement", *year), "$.result"))

        val csv = w.csv("income-statement", *year)
        assertTrue(csv.contains("\"Ventas netas\",\"\",\"\",4800.00") && csv.contains("\"Resultado antes de ISR\",\"\",\"\",2200.00"), csv)
        assertTrue(w.exports().single().contains("income-statement"))
    }

    // ---- UC-FIN-005 -------------------------------------------------------------------------------------------------

    private fun group(
        body: String,
        key: String,
    ): Long = (read<List<Number>>(body, "$.groups[?(@.key=='$key')].amount").single()).toLong()

    @Test
    fun `TC-FIN-005-07 level of the detail rows`() {
        val w = World()
        w.books()
        val rows = { level: String ->
            read<List<String>>(
                w.json("balance-sheet", "asOf" to "2026-05", "level" to level),
                "$.groups[?(@.key=='CURRENT_ASSETS')].rows[*].code",
            )
        }

        // Each level shows the accounts of that level, deeper ones added into them; the groups and totals never change.
        assertEquals(listOf("11"), rows("2"))
        assertEquals(listOf("111"), rows("3"))
        assertEquals(listOf("111010101"), rows("6"))
        for (level in listOf("1", "3", "6")) {
            val body = w.json("balance-sheet", "asOf" to "2026-05", "level" to level)
            assertEquals(1_360_000, group(body, "CURRENT_ASSETS"))
            assertEquals(0, amount(body, "$.difference"))
        }
        for (bad in listOf("0", "7", "x")) {
            w
                .get("balance-sheet", "asOf" to "2026-05", "level" to bad)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value("level"))
        }
        assertTrue(w.csv("balance-sheet", "asOf" to "2026-05", "level" to "6").contains("111010101"))
    }

    @Test
    fun `TC-FIN-005-02 groups and balance, TC-FIN-005-03 prior years, TC-FIN-005-04 as of a month`() {
        val w = World()
        w.books()

        val body = w.json("balance-sheet", "asOf" to "2026-05")

        // Cash: 600.00 from 2025 and 13 000.00 net in 2026.
        assertEquals(1_360_000, group(body, "CURRENT_ASSETS"))
        assertEquals(0, group(body, "NON_CURRENT_ASSETS"))
        assertEquals(80_000, group(body, "CURRENT_LIABILITIES"))
        assertEquals(1_000_000, group(body, "EQUITY"))
        assertEquals(220_000, amount(body, "$.yearResult"))
        // 2025 made 600.00: it is equity now, with no closing entry posted.
        assertEquals(60_000, amount(body, "$.priorYearsResult"))
        assertEquals(1_360_000, amount(body, "$.totalAssets"))
        assertEquals(1_360_000, amount(body, "$.totalLiabilitiesAndEquity"))
        assertEquals(0, amount(body, "$.difference"))
        assertTrue(read<Boolean>(body, "$.balanced") && read<Boolean>(body, "$.preliminary"))
        // Detail rows at level 4 by default, as in the prototype (cash 111010101 under 11101).
        assertEquals(4, read<Int>(body, "$.level"))
        assertEquals(1, read<List<Any>>(body, "$.groups[?(@.key=='CURRENT_ASSETS')].rows[?(@.code=='11101')]").size)

        // As of March, April's and May's entries are not there yet.
        val march = w.json("balance-sheet", "asOf" to "2026-03")
        assertEquals(0, group(march, "CURRENT_LIABILITIES"))
        assertEquals(280_000, amount(march, "$.yearResult"))
        assertTrue(read<Boolean>(march, "$.balanced"))
        // As of December 2025: the year's own result, nothing prior.
        val last = w.json("balance-sheet", "asOf" to "2025-12")
        assertEquals(60_000, amount(last, "$.yearResult"))
        assertEquals(0, amount(last, "$.priorYearsResult"))
    }

    @Test
    fun `TC-FIN-005-05 invalid parameters permission and tenant, TC-FIN-005-06 CSV`() {
        val w = World()
        val other = World()
        w.books()

        w.get("balance-sheet", "asOf" to "2026").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("asOf"))
        w.get("balance-sheet").expectError(400, "QUERY_PARAM_INVALID")
        World("journal.read").get("balance-sheet", "asOf" to "2026-05").expectError(403, "AUTH_FORBIDDEN")
        assertEquals(0, amount(other.json("balance-sheet", "asOf" to "2026-05"), "$.totalAssets"))

        val csv = w.csv("balance-sheet", "asOf" to "2026-05")
        assertTrue(csv.contains("\"Activo corriente\",\"\",\"\",13600.00") && csv.contains("\"Diferencia\",\"\",\"\",0.00"), csv)
        assertTrue(w.exports().single().contains("balance-sheet"))
    }

    // ---- UC-FIN-006 -------------------------------------------------------------------------------------------------

    @Test
    fun `TC-FIN-006-02 the four parts, TC-FIN-006-03 agrees with the balance sheet`() {
        val w = World()
        w.books()

        val body = w.json("equity-changes", "from" to "2026-02", "to" to "2026-03")

        // Opens with 2025's result; February's capital is the movement; March's sale less discount and cost is the result.
        assertEquals(60_000, amount(body, "$.openingEquity"))
        assertEquals(listOf(1_000_000), read<List<Number>>(body, "$.movements[?(@.code=='311')].amount").map { it.toInt() })
        assertEquals(280_000, amount(body, "$.periodResult"))
        assertEquals(1_340_000, amount(body, "$.closingEquity"))
        val sheet = w.json("balance-sheet", "asOf" to "2026-03")
        assertEquals(
            amount(body, "$.closingEquity"),
            group(sheet, "EQUITY") + amount(sheet, "$.yearResult") + amount(sheet, "$.priorYearsResult"),
        )
    }

    @Test
    fun `TC-FIN-006-04 invalid parameters permission and tenant, TC-FIN-006-05 CSV`() {
        val w = World()
        val other = World()
        w.books()

        w.get("equity-changes", "from" to "2025-12", "to" to "2026-02").expectError(400, "QUERY_PARAM_INVALID")
        World("journal.read").get("equity-changes", *year).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(0, amount(other.json("equity-changes", *year), "$.closingEquity"))

        val csv = w.csv("equity-changes", *year)
        assertTrue(csv.contains("\"Patrimonio inicial\",\"\",\"\",600.00") && csv.contains("\"Patrimonio final\",\"\",\"\",12800.00"), csv)
        assertTrue(w.exports().single().contains("equity-changes"))
    }
}
