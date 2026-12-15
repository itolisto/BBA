package com.bbacore.reporting.fin

import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 18g: the books and statements by dimension (BR-FIN-016) and the income statement's named rows (BR-FIN-017), on entries posted
 * through the ledger's API with dimensions on their lines. The clock is at 2026-11-17 and 2025 and 2026 are open (ReportApiTest).
 */
class DimensionBooksApiTest : ReportApiTest() {
    private val ytd = arrayOf("from" to "2026-01", "to" to "2026-11")

    /** Two regions, three branches, a cost centre and two business lines, and the lines every test reads. */
    private inner class Org(
        val w: World,
    ) {
        val r1 = TestDimensions.region(w.tenant, "01")
        val r2 = TestDimensions.region(w.tenant, "02")
        val b0101 = TestDimensions.branch(w.tenant, r1, "0101")
        val b0102 = TestDimensions.branch(w.tenant, r1, "0102")
        val b0201 = TestDimensions.branch(w.tenant, r2, "0201")
        val cc = TestDimensions.costCenter(w.tenant, "01")
        val retail = TestDimensions.businessLine(w.tenant, "01")
        val services = TestDimensions.businessLine(w.tenant, "02")

        /**
         * Sales of goods 1 000.00 on 0101 (retail), 500.00 on 0102 (retail) and 200.00 on 0201 (services), a sale with no dimension of
         * 100.00 (March); a cost of products of 400.00 on 0101 and an expense of 612 of 150.00 on 0201 with the cost centre (April).
         */
        fun lines() {
            w.result("2026-03-05", Line(SALES, credit = 100_000, branch = b0101, businessLine = retail))
            w.result("2026-03-06", Line(SALES, credit = 50_000, branch = b0102, businessLine = retail))
            w.result("2026-03-07", Line(SALES, credit = 20_000, branch = b0201, businessLine = services))
            w.result("2026-03-08", Line(SALES, credit = 10_000))
            w.result("2026-04-05", Line(COST, debit = 40_000, branch = b0101, businessLine = retail))
            w.result("2026-04-06", Line(SALARIES, debit = 15_000, branch = b0201, costCenter = cc))
        }
    }

    private fun section(
        body: String,
        key: String,
    ): Long = read<List<Number>>(body, "$.sections[?(@.key=='$key')].amount").single().toLong()

    private fun groups(
        body: String,
        key: String,
    ): Map<String, Long> =
        read<List<List<Map<String, Any?>>>>(body, "$.sections[?(@.key=='$key')].groups")
            .single()
            .associate { it["key"] as String to (it["amount"] as Number).toLong() }

    @Test
    fun `TC-FIN-004-11 the income statement by branch, region and business line equals the result by dimension`() {
        val w = World()
        val org = Org(w)
        org.lines()
        val unfiltered = w.json("income-statement", *ytd)
        assertFalse(unfiltered.contains("\"filtered\""), "an unfiltered answer does not say it is filtered")
        assertEquals(180_000L - 40_000L - 15_000L, amount(unfiltered, "$.result"))

        val byBranch = w.json("income-statement", *ytd, "branchId" to org.b0101.toString())
        assertTrue(read<Boolean>(byBranch, "$.filtered"))
        assertEquals(60_000L, amount(byBranch, "$.result"), "1 000 less the cost of 400 of branch 0101")
        val resultsByBranch = w.json("results-by-dimension", "kind" to "branches", *ytd)
        val row = read<List<Map<String, Any?>>>(resultsByBranch, "$.rows").single { (it["value"] as Map<*, *>?)?.get("code") == "0101" }
        assertEquals((row["result"] as Number).toLong(), amount(byBranch, "$.result"), "UC-REP-002's row for the same branch")

        val byRegion = w.json("income-statement", *ytd, "regionId" to org.r1.toString())
        assertEquals(100_000L + 50_000L - 40_000L, amount(byRegion, "$.result"), "the region's two branches")
        val byLine = w.json("income-statement", *ytd, "businessLineId" to org.services.toString())
        assertEquals(20_000L, amount(byLine, "$.result"))
        val byCentre = w.json("income-statement", *ytd, "costCenterId" to org.cc.toString())
        assertEquals(-15_000L, amount(byCentre, "$.result"))
        val both = w.json("income-statement", *ytd, "regionId" to org.r1.toString(), "businessLineId" to org.retail.toString())
        assertEquals(110_000L, amount(both, "$.result"), "the filters are ANDed")
        val none = w.json("income-statement", *ytd, "branchId" to org.b0102.toString(), "costCenterId" to org.cc.toString())
        assertEquals(0L, amount(none, "$.result"))
        // The filters are the same on the comparative column.
        val compared =
            w.json(
                "income-statement",
                "from" to "2026-04",
                "to" to "2026-04",
                "compareFrom" to "2026-03",
                "compareTo" to "2026-03",
                "branchId" to org.b0101.toString(),
            )
        assertEquals(-40_000L, amount(compared, "$.result"))
        assertEquals(100_000L, amount(compared, "$.comparative.result.amount"))
    }

    @Test
    fun `TC-FIN-004-12 the named rows add up to their section`() {
        val w = World()
        val org = Org(w)
        org.lines()
        // A service cost (51102) and an expense outside 612 (a bank commission under 613) in the first test's books: the V41 chart has
        // no sales or cost account outside 41101, 41102, 51101 and 51102, so those two "rest" rows stay out.
        w.result("2026-05-05", Line("511020201", debit = 3_000))
        w.result("2026-05-06", Line("613010102", debit = 2_000))
        val body = w.json("income-statement", *ytd)

        val sales = groups(body, "GROSS_SALES")
        assertEquals(180_000L, sales["GOODS_SALES"], "41101: the four sales of goods")
        assertEquals(0L, sales["SERVICE_INCOME"], "a named row shows even at zero")
        assertFalse(sales.containsKey("OTHER_SALES"), "the rest is left out when it is zero")
        assertEquals(section(body, "GROSS_SALES"), sales.values.sum())
        val costs = groups(body, "COST_OF_SALES")
        assertEquals(40_000L, costs["PRODUCT_COSTS"])
        assertEquals(3_000L, costs["SERVICE_COSTS"])
        assertFalse(costs.containsKey("OTHER_COSTS"))
        assertEquals(section(body, "COST_OF_SALES"), costs.values.sum())
        val expenses = groups(body, "OPERATING_EXPENSES")
        assertEquals(15_000L, expenses["OPERATING_612"])
        assertFalse(expenses.containsKey("OTHER_EXPENSES"), "V41 has only 612 and the financial 613 in family 6, so the rest stays out")
        assertEquals(2_000L, section(body, "FINANCIAL_EXPENSES"), "the financial expense is its own section, not a named row")
        assertEquals(section(body, "OPERATING_EXPENSES"), expenses.values.sum())
        // The sections' totals are BR-FIN-004's, unchanged by the named rows.
        assertEquals(180_000L - 40_000L - 3_000L - 15_000L - 2_000L, amount(body, "$.result"))
    }

    @Test
    fun `TC-FIN-004-13 a filter naming another company's value is 404 and one that is not an id is refused`() {
        val w = World()
        val other = World()
        val foreign = TestDimensions.branch(other.tenant, TestDimensions.region(other.tenant, "01"), "0101")
        w.get("income-statement", *ytd, "branchId" to foreign.toString()).andExpect(status().isNotFound)
        w.get("income-statement", *ytd, "branchId" to "no").andExpect(status().isBadRequest)
        w.get("income-statement", *ytd, "projectId" to UUID.randomUUID().toString()).andExpect(status().isBadRequest)
        w.get("equity-changes", *ytd, "costCenterId" to UUID.randomUUID().toString()).andExpect(status().isNotFound)
    }

    @Test
    fun `TC-FIN-003-11 the general ledger of an account by branch, with its branch and business line`() {
        val w = World()
        val org = Org(w)
        org.lines()
        val account = w.id(SALES).toString()
        val whole = w.json("general-ledger", "accountId" to account, "from" to "2026-03-01", "to" to "2026-03-31")
        assertEquals(4, read<List<Any?>>(whole, "$.items").size)
        assertFalse(whole.contains("\"filtered\""))
        val first = read<List<Map<String, Any?>>>(whole, "$.items")
        assertEquals(mapOf("code" to "0101", "name" to "Sucursal 0101"), first[0]["branch"])
        assertEquals("01", (first[0]["businessLine"] as Map<*, *>)["code"])
        assertNull(first[3]["branch"], "a line with no branch carries none")

        val filtered =
            w.json(
                "general-ledger",
                "accountId" to account,
                "from" to "2026-03-01",
                "to" to "2026-03-31",
                "branchId" to org.b0102.toString(),
            )
        assertTrue(read<Boolean>(filtered, "$.filtered"))
        assertEquals(1, read<List<Any?>>(filtered, "$.items").size)
        assertEquals(50_000L, amount(filtered, "$.totals.credit"))
        // "Saldo anterior" is the matching lines' (BR-FIN-016): April's ledger of branch 0102 opens at March's sale of that branch.
        val april =
            w.json(
                "general-ledger",
                "accountId" to account,
                "from" to "2026-04-01",
                "to" to "2026-04-30",
                "branchId" to org.b0102.toString(),
            )
        assertEquals(-50_000L, amount(april, "$.opening"))
        val aprilAll = w.json("general-ledger", "accountId" to account, "from" to "2026-04-01", "to" to "2026-04-30")
        assertEquals(-180_000L, amount(aprilAll, "$.opening"), "unfiltered is as before")
        val csv =
            w.csv(
                "general-ledger",
                "accountId" to account,
                "from" to "2026-03-01",
                "to" to "2026-03-31",
                "branchId" to org.b0102.toString(),
            )
        assertTrue(csv.contains("\"Sucursal\",\"Línea de negocio\""), csv)
        assertTrue(csv.contains("0102 · Sucursal 0102"), csv)
    }

    @Test
    fun `TC-FIN-010-12 the general ledger of every account by dimension`() {
        val w = World()
        val org = Org(w)
        org.lines()
        val whole = w.json("general-ledger-book", "from" to "2026-03-01", "to" to "2026-04-30")
        val filtered = w.json("general-ledger-book", "from" to "2026-03-01", "to" to "2026-04-30", "branchId" to org.b0201.toString())
        assertTrue(read<Boolean>(filtered, "$.filtered"))
        assertFalse(whole.contains("\"filtered\""))
        val codes = read<List<String>>(filtered, "$.items[*].account.code")
        assertEquals(listOf("411010101", "612010101"), codes, "only accounts with lines of the branch")
        val sales = read<List<Map<String, Any?>>>(filtered, "$.items").single { (it["account"] as Map<*, *>)["code"] == SALES }
        assertEquals(20_000L, ((sales["totals"] as Map<*, *>)["credit"] as Number).toLong())
        assertEquals("0201", ((sales["lines"] as List<*>)[0] as Map<*, *>).let { (it["branch"] as Map<*, *>)["code"] })
        // A cursor made without the filter is refused with it (the scope names the filter).
        val page = w.json("general-ledger-book", "from" to "2026-03-01", "to" to "2026-04-30", "size" to "2")
        val cursor = read<String?>(page, "$.page.nextCursor")
        if (cursor != null) {
            w
                .get(
                    "general-ledger-book",
                    "from" to "2026-03-01",
                    "to" to "2026-04-30",
                    "size" to "2",
                    "cursor" to cursor,
                    "branchId" to org.b0201.toString(),
                ).andExpect(status().isBadRequest)
        }
        val csv = w.csv("general-ledger-book", "from" to "2026-03-01", "to" to "2026-04-30", "branchId" to org.b0201.toString())
        assertTrue(csv.lines().first().contains("Sucursal"), csv.lines().first())
    }

    @Test
    fun `TC-FIN-006-06 the changes in equity by dimension`() {
        val w = World()
        val org = Org(w)
        org.lines()
        // Capital with a dimension (equity rarely carries one) and a withdrawal without.
        w.entry("2026-02-05", Line(CASH, debit = 500_000), Line(CAPITAL, credit = 500_000, branch = org.b0101))
        w.entry("2026-02-06", Line(CASH, debit = 100_000), Line(CAPITAL, credit = 100_000))
        val whole = w.json("equity-changes", *ytd)
        val byBranch = w.json("equity-changes", *ytd, "branchId" to org.b0101.toString())
        assertTrue(read<Boolean>(byBranch, "$.filtered"))
        assertFalse(whole.contains("\"filtered\""))
        assertEquals(60_000L, amount(byBranch, "$.periodResult"), "the branch's result, as the income statement's")
        assertEquals(500_000L, amount(byBranch, "$.movements[0].amount"), "only the capital line of the branch")
        assertEquals(500_000L + 60_000L, amount(byBranch, "$.closingEquity"))
        val byRegion = w.json("equity-changes", *ytd, "regionId" to org.r1.toString())
        assertEquals(110_000L, amount(byRegion, "$.periodResult"))
    }

    /**
     * A year closed with dimensioned result lines (2025): 1 000.00 and 300.00 of sales on two branches of one region and a cost of
     * 400.00 on the first, then 2026's capital on the first and a sale of 200.00. The closing entry zeroes each result account by
     * dimension and puts the profit on the year result account in a line with no dimension (`YearClose`).
     */
    private inner class ClosedYear {
        val w = World("report.read", "journal.post", "journal.void", "journal.read", "year_close.post")
        val region = TestDimensions.region(w.tenant, "01")
        val b1 = TestDimensions.branch(w.tenant, region, "0101")
        val b2 = TestDimensions.branch(w.tenant, region, "0102")

        init {
            w.result("2025-03-05", Line(SALES, credit = 100_000, branch = b1))
            w.result("2025-03-06", Line(SALES, credit = 30_000, branch = b2))
            w.result("2025-04-05", Line(COST, debit = 40_000, branch = b1))
            w.entry("2026-02-05", Line(CASH, debit = 500_000), Line(CAPITAL, credit = 500_000, branch = b1))
            w.result("2026-03-05", Line(SALES, credit = 20_000, branch = b1))
        }
    }

    @Test
    fun `TC-FIN-006-07 the changes in equity by dimension answer the same after the year's closing entry`() {
        val s = ClosedYear()
        val w = s.w
        val byBranch = arrayOf("branchId" to s.b1.toString())
        val byRegion = arrayOf("regionId" to s.region.toString())
        val before = w.json("equity-changes", *ytd, *byBranch)
        assertEquals(60_000L, amount(before, "$.openingEquity"), "the branch's 2025 result: 1 000.00 less 400.00")
        val regionBefore = w.json("equity-changes", *ytd, *byRegion)
        assertEquals(90_000L, amount(regionBefore, "$.openingEquity"))
        val unfiltered = w.json("equity-changes", *ytd)

        closeYear(w, 2025)

        val figures = listOf("openingEquity", "periodResult", "closingEquity")
        val after = w.json("equity-changes", *ytd, *byBranch)
        assertEquals(
            figures.map { amount(before, "$.$it") },
            figures.map { amount(after, "$.$it") },
            "a closed year loses nothing under a filter",
        )
        val regionAfter = w.json("equity-changes", *ytd, *byRegion)
        assertEquals(figures.map { amount(regionBefore, "$.$it") }, figures.map { amount(regionAfter, "$.$it") })
        val unfilteredAfter = w.json("equity-changes", *ytd)
        assertEquals(
            figures.map { amount(unfiltered, "$.$it") },
            figures.map { amount(unfilteredAfter, "$.$it") },
            "unfiltered is unchanged",
        )
    }

    private fun cell(
        json: String,
        path: String,
    ): Long = read<List<Number>>(json, path).single().toLong()

    private val tbYear = arrayOf("from" to "2026-01-01", "to" to "2026-11-30", "level" to "6")

    @Test
    fun `TC-FIN-001-14 the trial balance by dimension, filtered alike, after a closed year and for another company's value`() {
        val w = World()
        val org = Org(w)
        org.lines()
        val whole = w.json("trial-balance", *tbYear)
        assertFalse(whole.contains("\"filtered\""), "an unfiltered answer does not say it is filtered")
        assertEquals(amount(whole, "$.totals.debit"), amount(whole, "$.totals.credit"))
        assertTrue(read<Boolean>(whole, "$.balanced.period"))

        val byBranch = w.json("trial-balance", *tbYear, "branchId" to org.b0101.toString())
        assertTrue(read<Boolean>(byBranch, "$.filtered"))
        assertEquals(100_000L, cell(byBranch, "$.rows[?(@.code=='$SALES')].credit"))
        assertEquals(100_000L, cell(byBranch, "$.rows[?(@.code=='$SALES')].closingCredit"))
        assertEquals(40_000L, cell(byBranch, "$.rows[?(@.code=='$COST')].debit"))
        assertTrue(read<List<Any?>>(byBranch, "$.rows[?(@.code=='$CASH')]").isEmpty(), "the cash lines carry no branch")
        assertEquals(40_000L, amount(byBranch, "$.totals.debit"))
        assertEquals(100_000L, amount(byBranch, "$.totals.credit"))
        assertFalse(read<Boolean>(byBranch, "$.balanced.period"), "answered, and the other dimensions' lines are absent by design")
        val byRegion = w.json("trial-balance", *tbYear, "regionId" to org.r1.toString())
        assertEquals(150_000L, cell(byRegion, "$.rows[?(@.code=='$SALES')].credit"), "a region keeps its branches' lines")
        val both = w.json("trial-balance", *tbYear, "regionId" to org.r1.toString(), "businessLineId" to org.services.toString())
        assertTrue(read<List<Any?>>(both, "$.rows").isEmpty(), "the filters are ANDed")
        // The filtered trial balance's movement is the filtered income statement's result.
        val income = w.json("income-statement", *ytd, "branchId" to org.b0101.toString())
        assertEquals(amount(income, "$.result"), amount(byBranch, "$.totals.credit") - amount(byBranch, "$.totals.debit"))
        // A 2026 month cut by dates answers the lines of the days, filtered alike.
        val days = w.json("trial-balance", "from" to "2026-03-06", "to" to "2026-04-05", "level" to "6", "branchId" to org.b0101.toString())
        assertEquals(40_000L, amount(days, "$.totals.debit"))
        assertEquals(100_000L, cell(days, "$.rows[?(@.code=='$SALES')].openingCredit"), "the 5th of March is in the opening")

        val other = World()
        val foreign = TestDimensions.costCenter(other.tenant, "01")
        w.get("trial-balance", *tbYear, "costCenterId" to foreign.toString()).andExpect(status().isNotFound)
        w.get("trial-balance", *tbYear, "costCenterId" to "no").andExpect(status().isBadRequest)
        val csv = w.csv("trial-balance", *tbYear, "branchId" to org.b0101.toString())
        assertTrue(csv.contains("411010101"), csv)
        assertFalse(csv.contains("111010101"), "the cash lines carry no branch")
        assertTrue(
            w.exports().any { it.contains("branchId") && it.contains(org.b0101.toString()) },
            "the filter is in the export's audit event",
        )
    }

    @Test
    fun `TC-FIN-001-14 the trial balance by dimension of a closed year keeps its result and leaves the Cierre columns empty`() {
        val s = ClosedYear()
        val w = s.w
        val byBranch = arrayOf("branchId" to s.b1.toString())
        val before = w.json("trial-balance", *tbYear, *byBranch)
        assertEquals(60_000L, amount(before, "$.priorYearsResult.openingCredit"), "the branch's 2025 result")
        val unfilteredBefore = w.json("trial-balance", *tbYear)

        closeYear(w, 2025)

        val after = w.json("trial-balance", *tbYear, *byBranch)
        assertEquals(60_000L, amount(after, "$.priorYearsResult.openingCredit"), "the closing entry loses nothing under a filter")
        assertEquals(amount(before, "$.totals.openingCredit"), amount(after, "$.totals.openingCredit"))
        assertEquals(amount(before, "$.totals.closingCredit"), amount(after, "$.totals.closingCredit"))
        // The closed year itself: its movement, no Cierre column.
        val year = w.json("trial-balance", "from" to "2025-01-01", "to" to "2025-12-31", "level" to "6", *byBranch)
        assertEquals(100_000L, cell(year, "$.rows[?(@.code=='$SALES')].credit"))
        assertEquals(0L, amount(year, "$.totals.closingEntryDebit"))
        assertEquals(0L, amount(year, "$.totals.closingEntryCredit"))
        assertEquals(100_000L, cell(year, "$.rows[?(@.code=='$SALES')].closingCredit"), "operations alone, as the income statement")
        // Unfiltered: the closing counts as before, the year result account opens 2026 with the profit.
        val unfilteredAfter = w.json("trial-balance", *tbYear)
        assertEquals(amount(unfilteredBefore, "$.totals.openingCredit"), amount(unfilteredAfter, "$.totals.openingCredit"))
        assertEquals(0L, amount(unfilteredAfter, "$.priorYearsResult.openingCredit"))
        assertEquals(90_000L, cell(unfilteredAfter, "$.rows[?(@.code=='$YEAR_RESULT')].openingCredit"))
    }

    @Test
    fun `TC-FIN-002-11 the journal book by dimension lists the entries with a matching line and only those lines`() {
        val w = World()
        val org = Org(w)
        org.lines()
        val sale = w.entry("2026-03-09", Line(SALES, credit = 7_000, branch = org.b0102), Line(CASH, debit = 7_000))
        w.void(sale)
        val range = arrayOf("from" to "2026-03-01", "to" to "2026-04-30")
        val whole = w.json("journal-book", *range, "size" to "200")
        assertFalse(whole.contains("\"filtered\""))
        assertEquals(amount(whole, "$.totals.debit"), amount(whole, "$.totals.credit"))

        val byBranch = w.json("journal-book", *range, "branchId" to org.b0101.toString())
        assertTrue(read<Boolean>(byBranch, "$.filtered"))
        assertEquals(
            listOf(100_000L, 40_000L),
            read<List<Number>>(byBranch, "$.items[*].total").map { it.toLong() },
            "the entries' own totals",
        )
        assertEquals(
            listOf(1, 1),
            read<List<List<Any?>>>(byBranch, "$.items[*].lines").map { it.size },
            "only the matching line of each entry",
        )
        assertEquals(listOf(SALES, COST), read<List<String>>(byBranch, "$.items[*].lines[*].accountCode"))
        assertEquals(40_000L, amount(byBranch, "$.totals.debit"), "the matching lines' totals, not equal")
        assertEquals(100_000L, amount(byBranch, "$.totals.credit"))
        // An entry and its reversal both carry the dimensions (BR-JRN-013): both are listed.
        val voided = w.json("journal-book", *range, "branchId" to org.b0102.toString())
        assertEquals(3, read<List<Any?>>(voided, "$.items").size, "the March 6 sale, the March 9 sale and its reversal")
        assertEquals(57_000L, amount(voided, "$.totals.credit"), "50 000 + 7 000 of the sales")
        assertEquals(7_000L, amount(voided, "$.totals.debit"), "the reversal's debit on the sales account")
        val byRegion = w.json("journal-book", *range, "regionId" to org.r1.toString())
        assertEquals(5, read<List<Any?>>(byRegion, "$.items").size)

        // A page of one, then the next; a cursor made with one filter is refused with another.
        val first = w.json("journal-book", *range, "branchId" to org.b0101.toString(), "size" to "1")
        assertEquals(1, read<List<Any?>>(first, "$.items").size)
        val cursor = read<String>(first, "$.page.nextCursor")
        val second = w.json("journal-book", *range, "branchId" to org.b0101.toString(), "size" to "1", "cursor" to cursor)
        assertEquals(COST, read<List<String>>(second, "$.items[*].lines[*].accountCode").single())
        assertTrue(read<Boolean>(second, "$.filtered"))
        w.get("journal-book", *range, "size" to "1", "cursor" to cursor).andExpect(status().isBadRequest)
        w
            .get(
                "journal-book",
                *range,
                "branchId" to org.b0102.toString(),
                "size" to "1",
                "cursor" to cursor,
            ).andExpect(status().isBadRequest)

        val other = World()
        val foreign = TestDimensions.businessLine(other.tenant, "01")
        w.get("journal-book", *range, "businessLineId" to foreign.toString()).andExpect(status().isNotFound)
        w.get("journal-book", *range, "businessLineId" to "no").andExpect(status().isBadRequest)
        val csv = w.csv("journal-book", *range, "branchId" to org.b0101.toString())
        assertEquals(2, csv.lines().count { it.contains("Asiento con dimensiones") }, csv)
        assertFalse(csv.contains("111010101"), "only the matching lines")
        assertTrue(w.exports().any { it.contains(org.b0101.toString()) })
    }

    @Test
    fun `TC-FIN-005-11 the balance sheet by dimension with its comparative, after a closed year`() {
        val s = ClosedYear()
        val w = s.w
        val byBranch = arrayOf("branchId" to s.b1.toString())
        val asOf = arrayOf("asOf" to "2026-11", "level" to "6")
        val before = w.json("balance-sheet", *asOf, "compareAsOf" to "2025-12", *byBranch)
        assertTrue(read<Boolean>(before, "$.filtered"))
        assertEquals(20_000L, amount(before, "$.yearResult"), "the branch's 2026 result")
        assertEquals(60_000L, amount(before, "$.priorYearsResult"), "the branch's 2025 result")
        assertEquals(500_000L, cell(before, "$.groups[?(@.key=='EQUITY')].amount"))
        assertEquals(580_000L, amount(before, "$.totalLiabilitiesAndEquity"))
        assertEquals(0L, amount(before, "$.totalAssets"), "the cash lines carry no branch")
        assertEquals(-580_000L, amount(before, "$.difference"), "answered; the web shows no mismatch under a filter")
        assertEquals(60_000L, amount(before, "$.comparative.yearResult.amount"), "the comparative is filtered alike")
        val income = w.json("income-statement", "from" to "2026-01", "to" to "2026-11", *byBranch)
        assertEquals(amount(income, "$.result"), amount(before, "$.yearResult"), "the year's result is UC-FIN-004's")
        val unfiltered = w.json("balance-sheet", *asOf)
        assertFalse(unfiltered.contains("\"filtered\""))
        assertTrue(read<Boolean>(unfiltered, "$.balanced"))

        closeYear(w, 2025)

        val after = w.json("balance-sheet", *asOf, "compareAsOf" to "2025-12", *byBranch)
        listOf(
            "yearResult",
            "priorYearsResult",
            "totalAssets",
            "totalLiabilitiesAndEquity",
            "difference",
            "comparative.yearResult.amount",
        ).forEach {
            assertEquals(amount(before, "$.$it"), amount(after, "$.$it"), it)
        }
        val unfilteredAfter = w.json("balance-sheet", *asOf)
        assertTrue(read<Boolean>(unfilteredAfter, "$.balanced"), "unfiltered still counts the closing")
        assertEquals(amount(unfiltered, "$.totalAssets"), amount(unfilteredAfter, "$.totalAssets"))

        val byRegion = w.json("balance-sheet", *asOf, "regionId" to s.region.toString())
        assertEquals(90_000L, amount(byRegion, "$.priorYearsResult"))
        val other = World()
        w.get("balance-sheet", *asOf, "regionId" to TestDimensions.region(other.tenant, "01").toString()).andExpect(status().isNotFound)
        w.get("balance-sheet", *asOf, "regionId" to "no").andExpect(status().isBadRequest)
        val csv = w.csv("balance-sheet", *asOf, *byBranch)
        assertTrue(csv.contains("Resultado del ejercicio"), csv)
        assertTrue(w.exports().any { it.contains(s.b1.toString()) })
    }

    @Test
    fun `TC-FIN-004-15 the 612 breakdown adds up to the posting accounts of the named row, filtered alike`() {
        val w = World()
        val org = Org(w)
        org.lines()
        w.result("2026-05-05", Line(COMMISSIONS, debit = 2_500, branch = org.b0101))
        w.result("2026-05-06", Line(FINANCIAL, debit = 2_000, branch = org.b0101))
        // An account whose debit and credit net to zero still has movement.
        w.entry("2026-05-07", Line(INDEMNITIES, debit = 900, branch = org.b0201), Line(INDEMNITIES, credit = 900, branch = org.b0201))

        val body = w.json("income-statement", *ytd)
        val rows = read<List<Map<String, Any?>>>(body, "$.operatingExpenseAccounts")
        assertEquals(listOf(SALARIES, COMMISSIONS, INDEMNITIES), rows.map { it["code"] })
        assertEquals(listOf(15_000L, 2_500L, 0L), rows.map { (it["amount"] as Number).toLong() })
        assertEquals("Salarios", rows[0]["name"])
        assertEquals(groups(body, "OPERATING_EXPENSES")["OPERATING_612"], rows.sumOf { (it["amount"] as Number).toLong() })
        assertFalse(rows.any { (it["code"] as String).startsWith("613") }, "the financial expense is its own section")

        val byBranch = w.json("income-statement", *ytd, "branchId" to org.b0101.toString())
        val branchRows = read<List<Map<String, Any?>>>(byBranch, "$.operatingExpenseAccounts")
        assertEquals(listOf(COMMISSIONS), branchRows.map { it["code"] })
        assertEquals(groups(byBranch, "OPERATING_EXPENSES")["OPERATING_612"], branchRows.sumOf { (it["amount"] as Number).toLong() })
        val none = w.json("income-statement", *ytd, "costCenterId" to TestDimensions.costCenter(w.tenant, "09").toString())
        assertTrue(read<List<Any?>>(none, "$.operatingExpenseAccounts").isEmpty())
        val csv = w.csv("income-statement", *ytd, "branchId" to org.b0101.toString())
        assertTrue(csv.contains("Cuentas de gastos de operación (612)\",\"612010102\",\"Comisiones"), csv)
        assertFalse(csv.contains("612010101"), "only the branch's accounts")
    }

    private companion object {
        const val COMMISSIONS = "612010102"
        const val INDEMNITIES = "612010103"
    }
}
