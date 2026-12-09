package com.bbacore.reporting.rep

import com.bbacore.reporting.rep.Dash.Companion.CASH
import com.bbacore.reporting.rep.Dash.Companion.COST
import com.bbacore.reporting.rep.Dash.Companion.OTHER_INCOME
import com.bbacore.reporting.rep.Dash.Companion.SALES
import com.bbacore.reporting.rep.Dash.Companion.SUPPLIERS
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-REP-005, the board view (BR-REP-006, BR-REP-007, BR-REP-005, BR-REP-024): the year cards against UC-FIN-004 (a past year) and
 * UC-REP-003 (the current year to today), the range's results against UC-FIN-004 and UC-REP-003, the month chosen and the regions
 * against UC-REP-002's own answer. The clock is fixed in every test.
 */
class BoardApiTest : AbstractApiTest() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)

    private fun TestClient.board(vararg query: Pair<String, String>): String = get(PATH, *query).json()

    private fun cents(
        json: String,
        path: String,
    ): Long = (JsonPath.read<Any>(json, path) as Number).toLong()

    private fun section(
        json: String,
        key: String,
    ): Long = (JsonPath.read<List<Number>>(json, "$.sections[?(@.key=='$key')].amount").single()).toLong()

    /** An entry of [amount] from [credit] to [debit] whose result line carries [branch]. */
    private fun Dash.onBranch(
        date: String,
        debit: String,
        credit: String,
        amount: Long,
        branch: UUID?,
    ) {
        fun ref(code: String) = if (code[0] in "456" && branch != null) "\"$branch\"" else "null"
        val body =
            """{"date":"$date","concept":"Asiento por región","reference":null,"lines":[""" +
                """{"accountId":"${id(debit)}","description":null,"debit":$amount,"credit":0,"branchId":${ref(debit)}},""" +
                """{"accountId":"${id(credit)}","description":null,"debit":0,"credit":$amount,"branchId":${ref(credit)}}]}"""
        poster.post("/api/v1/journal-entries", body, key()).andExpect(status().isCreated)
    }

    @Test
    fun `TC-REP-005-02 the years and the key figures`() {
        clock.setTo(Instant.parse("2027-11-17T18:00:00Z"))
        val c = company()
        LedgerSeed.openYear(c.tenant, 2027)
        c.post("2026-03-05", CASH, SALES, 500_000)
        c.post("2026-03-07", COST, CASH, 200_000)
        c.post("2026-04-06", CASH, OTHER_INCOME, 30_000)
        c.post("2026-05-01", CASH, SUPPLIERS, 80_000)
        c.post("2027-03-05", CASH, SALES, 100_000)
        c.post("2027-03-07", COST, CASH, 40_000)
        c.post("2027-11-10", CASH, SALES, 7_000)
        c.post("2027-11-20", CASH, SALES, 9_000)
        val reader = c.client("report.read")

        val y2027 = reader.board("year" to "2027")
        assertEquals(listOf(2026, 2027), JsonPath.read<List<Int>>(y2027, "$.years[*].year"))
        assertEquals(listOf("2026-01-01", "2027-01-01"), JsonPath.read<List<String>>(y2027, "$.years[*].from"))
        assertEquals(listOf("2026-12-31", "2027-11-17"), JsonPath.read<List<String>>(y2027, "$.years[*].to"))
        val statement2026 = reader.get("/api/v1/reports/income-statement", "from" to "2026-01", "to" to "2026-12").json()
        assertEquals(section(statement2026, "NET_SALES"), cents(y2027, "$.years[0].netSales"))
        assertEquals(section(statement2026, "OPERATING_RESULT"), cents(y2027, "$.years[0].operatingResult"))
        val today = reader.get("/api/v1/reports/dashboard").json()
        assertEquals(cents(today, "$.results.netSales"), cents(y2027, "$.years[1].netSales"))
        assertEquals(107_000L, cents(y2027, "$.years[1].netSales"), "the sale dated after today is in neither")
        assertEquals(cents(today, "$.results.operatingResult"), cents(y2027, "$.years[1].operatingResult"))
        assertEquals(JsonPath.read<Any>(today, "$.results"), JsonPath.read<Any>(y2027, "$.results"))
        assertEquals(JsonPath.read<Any>(y2027, "$.results.operatingMarginBp"), JsonPath.read<Any>(y2027, "$.years[1].operatingMarginBp"))
        assertEquals(null, JsonPath.read<Any?>(y2027, "$.results.operatingMarginBp.level"), "the operating margin has no level")
        assertEquals("2027-01-01", JsonPath.read(y2027, "$.from"))
        assertEquals("2027-11-17", JsonPath.read(y2027, "$.to"))

        val y2026 = reader.board("year" to "2026")
        assertEquals(listOf(2026), JsonPath.read<List<Int>>(y2026, "$.years[*].year"))
        assertEquals("2026-12-31", JsonPath.read(y2026, "$.to"))
        assertEquals(cents(statement2026, "$.result"), cents(y2026, "$.results.result"))
        assertEquals(section(statement2026, "NET_SALES"), cents(y2026, "$.results.netSales"))
        assertEquals(true, JsonPath.read(y2026, "$.preliminary"))

        // A month chosen: each year's card is that month, the range's results the month's (BR-REP-024).
        val march = reader.board("year" to "2027", "month" to "3")
        val statementMarch = reader.get("/api/v1/reports/income-statement", "from" to "2027-03", "to" to "2027-03").json()
        assertEquals(listOf("2026-03-01", "2027-03-01"), JsonPath.read<List<String>>(march, "$.years[*].from"))
        assertEquals(listOf("2026-03-31", "2027-03-31"), JsonPath.read<List<String>>(march, "$.years[*].to"))
        assertEquals(listOf(500_000L, 100_000L), JsonPath.read<List<Number>>(march, "$.years[*].netSales").map { it.toLong() })
        assertEquals(section(statementMarch, "NET_SALES"), cents(march, "$.results.netSales"))
        assertEquals(100_000L, cents(march, "$.results.netSales"))
        assertEquals(3, JsonPath.read<Int>(march, "$.month"))
        // The current month is cut at today.
        val november = reader.board("year" to "2027", "month" to "11")
        assertEquals("2027-11-17", JsonPath.read(november, "$.to"))
        assertEquals(7_000L, cents(november, "$.results.netSales"), "the sale of the 20th is after today")
    }

    @Test
    fun `TC-REP-005-03 the regions equal the result by dimension, and their income the year card's`() {
        val c = company()
        val r2 = TestDimensions.region(c.tenant, "02")
        val b0201 = TestDimensions.branch(c.tenant, r2, "0201")
        c.onBranch("2026-03-05", CASH, SALES, 400_000, c.branch)
        c.onBranch("2026-04-05", CASH, SALES, 100_000, b0201)
        c.onBranch("2026-04-06", CASH, OTHER_INCOME, 30_000, null)
        c.onBranch("2026-05-07", COST, CASH, 150_000, c.branch)
        val reader = c.client("report.read")

        val board = reader.board()
        val regions = reader.get("/api/v1/reports/results-by-dimension", "kind" to "regions", "from" to "2026-01", "to" to "2026-11").json()
        assertEquals(JsonPath.read<Any>(regions, "$"), JsonPath.read<Any>(board, "$.regions"))
        assertEquals(cents(board, "$.years[0].netSales"), cents(board, "$.regions.totals.netSales"))
        assertEquals(530_000L, cents(board, "$.regions.totals.income"))
        assertEquals(500_000L, cents(board, "$.regions.totals.netSales"), "the regions show net sales, the other income apart")
        assertEquals(
            listOf("01", "02", null),
            JsonPath.read<List<Map<String, Any?>>>(board, "$.regions.rows").map { (it["value"] as Map<*, *>?)?.get("code") },
        )
        // A sale dated after today: in the regions (the whole month), not in the card (to today).
        c.onBranch("2026-11-20", CASH, SALES, 9_000, c.branch)
        val after = reader.board()
        assertEquals(
            cents(after, "$.years[0].netSales") + 9_000,
            cents(after, "$.regions.totals.netSales"),
        )
    }

    @Test
    fun `TC-REP-005-04 at most five years, from 2026`() {
        clock.setTo(Instant.parse("2032-06-15T18:00:00Z"))
        val c = company()
        (2027..2032).forEach { LedgerSeed.openYear(c.tenant, it) }
        val reader = c.client("report.read")
        assertEquals((2028..2032).toList(), JsonPath.read<List<Int>>(reader.board("year" to "2032"), "$.years[*].year"))
        assertEquals((2026..2029).toList(), JsonPath.read<List<Int>>(reader.board("year" to "2029"), "$.years[*].year"))
        assertEquals((2028..2032).toList(), JsonPath.read<List<Int>>(reader.board(), "$.years[*].year"), "the current year by default")
    }

    @Test
    fun `TC-REP-005-05 parameters and a year not opened`() {
        clock.setTo(Instant.parse("2027-03-10T18:00:00Z"))
        val c = company()
        c.post("2026-06-01", CASH, SUPPLIERS, 50_000)
        val reader = c.client("report.read")
        val body = reader.board()
        assertEquals(2027, JsonPath.read<Int>(body, "$.year"))
        assertEquals(listOf(2026), JsonPath.read<List<Int>>(body, "$.years[*].year"))
        assertEquals("2027-03-10", JsonPath.read(body, "$.to"))
        assertEquals("2027-01", JsonPath.read(body, "$.regions.from"))
        assertEquals("2027-03", JsonPath.read(body, "$.regions.to"))
        JsonPath.read<List<Map<String, Any?>>>(body, "$.regions.rows").forEach { assertEquals(0L, (it["income"] as Number).toLong()) }
        assertEquals(0L, cents(body, "$.results.netSales"))
        assertEquals(mapOf("value" to null, "level" to null), JsonPath.read<Map<String, Any?>>(body, "$.results.netMarginBp"))
        for ((name, value) in listOf(
            "year" to "2025",
            "year" to "2028",
            "year" to "x",
            "month" to "0",
            "month" to "13",
            "month" to "x",
            "month" to "12",
            "sort" to "year",
        )) {
            reader
                .get(PATH, name to value)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(name))
        }
    }

    @Test
    fun `TC-REP-005-06 permission and tenant isolation`() {
        val a = company()
        val b = company()
        a.onBranch("2026-03-05", CASH, SALES, 700_000, a.branch)
        b.onBranch("2026-03-05", CASH, SALES, 200_000, b.branch)
        val body = b.client("report.read").board()
        assertEquals(200_000L, cents(body, "$.years[0].netSales"))
        assertEquals(200_000L, cents(body, "$.regions.totals.netSales"))
        val ids = JsonPath.read<List<String?>>(body, "$.regions.rows[*].value.id")
        assertTrue(
            ids.none { it != null && a.query("SELECT id FROM region WHERE id = ?::uuid", it).isNotEmpty() },
            "A's regions never appear",
        )
        b
            .client("journal.read")
            .get(PATH)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("report.read"))
    }

    private companion object {
        const val PATH = "/api/v1/reports/board"
    }
}
