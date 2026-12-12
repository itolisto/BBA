package com.bbacore.reporting.fin

import com.bbacore.testsupport.TestDimensions
import com.jayway.jsonpath.JsonPath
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

    private data class Line(
        val code: String,
        val debit: Long = 0,
        val credit: Long = 0,
        val branch: UUID? = null,
        val costCenter: UUID? = null,
        val businessLine: UUID? = null,
    )

    private fun World.entry(
        date: String,
        vararg lines: Line,
    ): UUID {
        fun ref(id: UUID?) = id?.let { "\"$it\"" } ?: "null"
        val body =
            """{"date":"$date","concept":"Asiento con dimensiones","reference":null,"lines":[""" +
                lines.joinToString(",") {
                    """{"accountId":"${id(it.code)}","description":null,"debit":${it.debit},"credit":${it.credit},""" +
                        """"branchId":${ref(it.branch)},"costCenterId":${ref(it.costCenter)},"businessLineId":${ref(it.businessLine)}}"""
                } + "]}"
        val answer =
            client
                .post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read<String>(answer, "$.id"))
    }

    /** A result line on [line]'s account against cash, carrying [line]'s dimensions on the result side only. */
    private fun World.result(
        date: String,
        line: Line,
    ): UUID {
        val amount = line.debit + line.credit
        val cash = if (line.credit > 0) Line(CASH, debit = amount) else Line(CASH, credit = amount)
        return entry(date, line, cash)
    }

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
}
