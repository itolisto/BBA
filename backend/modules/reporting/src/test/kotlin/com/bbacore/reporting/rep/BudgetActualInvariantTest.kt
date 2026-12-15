package com.bbacore.reporting.rep

import com.bbacore.reporting.fin.ReportApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * BR-REP-020 and BR-FIN-018 through the budget's own reader (slice B1): for every account of the families 4 to 6 and every month, the
 * actual UC-REP-016 shows, its cells (with "Sin asignar") added up in the account's own direction, equals the movement the stored
 * balances `account_period_balance` hold, closing lines apart. The books carry a void on its own day, a void reversed in a later month
 * (BR-JRN-019) and, in the second case, a closed year. The clock is at 2026-11-17 and 2025 and 2026 are open (ReportApiTest).
 */
class BudgetActualInvariantTest : ReportApiTest() {
    private val mapper = ObjectMapper()

    private val perms =
        arrayOf(
            "report.read",
            "budget.read",
            "journal.post",
            "journal.void",
            "journal.read",
            "year_close.post",
            "period.read",
            "period.close",
        )

    private fun World.dimensionedBooks() {
        val cc1 = TestDimensions.costCenter(tenant, "01")
        val cc2 = TestDimensions.costCenter(tenant, "02")
        val retail = TestDimensions.businessLine(tenant, "01")
        val services = TestDimensions.businessLine(tenant, "02")
        result("2025-03-05", Line(SALES, credit = 100_000, costCenter = cc1, businessLine = retail))
        result("2025-03-06", Line(SALES, credit = 50_000, businessLine = services))
        val voided = result("2025-03-07", Line(SALES, credit = 20_000))
        result("2025-04-05", Line(SALARIES, debit = 40_000, costCenter = cc1))
        result("2025-04-06", Line(SALARIES, debit = 30_000, costCenter = cc2, businessLine = retail))
        result("2025-04-07", Line(SALARIES, debit = 5_000))
        result("2025-04-08", Line(DISCOUNT, debit = 3_000, costCenter = cc2))
        result("2025-06-09", Line(FINANCIAL, debit = 1_100))
        val later = result("2025-05-10", Line(SALES, credit = 70_000, costCenter = cc1, businessLine = retail))
        void(voided)
        void(later, reversalDate = "2025-07-15")
    }

    /** UC-REP-016's actual of 2025 by account and month, the cells of each account added up, from `CELLS`. */
    private fun World.reported(): Pair<Map<Pair<Int, String>, Long>, List<JsonNode>> {
        val rows = mutableListOf<JsonNode>()
        val sums = mutableMapOf<Pair<Int, String>, Long>()
        for (m in 1..12) {
            val body =
                mapper.readTree(
                    json("budget-execution", "year" to "2025", "view" to "CELLS", "fromMonth" to "$m", "toMonth" to "$m"),
                )
            body["rows"].forEach { row ->
                rows.add(row)
                val key = m to row["account"]["code"].asText()
                sums[key] = (sums[key] ?: 0L) + row["figures"]["actual"].asLong()
            }
        }
        return sums.filterValues { it != 0L } to rows
    }

    /** The stored balances of 2025's operations in each result account's own direction, by month and code. */
    private fun World.stored(): Map<Pair<Int, String>, Long> =
        TestTenants
            .query(
                tenant,
                "SELECT p.month, a.code, b.debit, b.credit FROM account_period_balance b " +
                    "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                    "JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id WHERE p.year = 2025 AND a.code >= '4'",
            ).associate {
                val code = it["code"] as String
                val net = (it["debit"] as Number).toLong() - (it["credit"] as Number).toLong()
                ((it["month"] as Number).toInt() to code) to if (budgetCreditSide(code)) -net else net
            }.filterValues { it != 0L }

    @Test
    fun `TC-REP-016-14 the cells of every account and month sum to the stored balances, a void and a reversal included`() {
        val w = World(*perms)
        w.dimensionedBooks()

        val (reported, rows) = w.reported()
        assertTrue(reported.isNotEmpty())
        assertEquals(w.stored(), reported, "account by account and month by month")
        assertTrue(rows.any { it["costCenter"].isNull && it["businessLine"].isNull }, "the cells with no dimension are in the sum")
        assertTrue(rows.any { !it["costCenter"].isNull && !it["businessLine"].isNull }, "so are the cells with both")
        assertTrue(rows.any { !it["costCenter"].isNull && it["businessLine"].isNull }, "and the cells with one")
        // The sale of May 10 and its reversal of July 15 are two cells in two months, netting to zero over the year.
        assertEquals(70_000L, reported[5 to SALES])
        assertEquals(-70_000L, reported[7 to SALES])
    }

    @Test
    fun `TC-REP-016-14 a year close leaves the actual equal to the stored operations, the closing lines apart`() {
        val w = World(*perms)
        w.dimensionedBooks()
        val before = w.reported().first

        closeYear(w, 2025)
        val (after, _) = w.reported()
        assertEquals(w.stored(), after, "the closing lines never reach debit and credit (BR-FIN-015)")
        assertEquals(before, after, "the same actual before and after the closing entry")
        assertEquals(0, TestTenants.query(w.tenant, "SELECT * FROM account_period_balance_drift()").size)
        assertTrue(
            TestTenants
                .query(w.tenant, "SELECT 1 AS one FROM account_period_balance WHERE closing_debit <> 0 OR closing_credit <> 0")
                .isNotEmpty(),
            "the closing entry is in the stored closing columns",
        )
    }
}
