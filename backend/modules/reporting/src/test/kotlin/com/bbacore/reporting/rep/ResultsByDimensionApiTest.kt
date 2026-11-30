package com.bbacore.reporting.rep

import com.bbacore.reporting.fin.ReportApiTest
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
 * UC-REP-002, the result by dimension (BR-REP-005, BR-FIN-004), on entries posted through the ledger's API with dimensions on their
 * lines, compared with UC-FIN-004 for the same range. The clock is at 2026-11-17 and 2025 and 2026 are open (ReportApiTest).
 */
class ResultsByDimensionApiTest : ReportApiTest() {
    private val report = "results-by-dimension"
    private val ytd = arrayOf("from" to "2026-01", "to" to "2026-11")

    /** A journal line: [code]'s account, debit or credit, and the dimensions it carries. */
    private data class Line(
        val code: String,
        val debit: Long = 0,
        val credit: Long = 0,
        val branch: UUID? = null,
        val costCenter: UUID? = null,
        val businessLine: UUID? = null,
        val project: UUID? = null,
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
                        """"branchId":${ref(it.branch)},"costCenterId":${ref(it.costCenter)},"businessLineId":${ref(it.businessLine)},""" +
                        """"projectId":${ref(it.project)}}"""
                } + "]}"
        val answer =
            client
                .post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read<String>(answer, "$.id"))
    }

    /** A result line on [code] against cash: income on the credit side, costs and expenses on the debit side. */
    private fun World.result(
        date: String,
        line: Line,
    ): UUID {
        val amount = line.debit + line.credit
        val cash = if (line.credit > 0) Line(CASH, debit = amount) else Line(CASH, credit = amount)
        return entry(date, line, cash)
    }

    private fun rows(body: String): List<Map<String, Any?>> = read(body, "$.rows")

    private fun Map<String, Any?>.code(): String? = (this["value"] as Map<*, *>?)?.get("code") as String?

    private fun Map<String, Any?>.cents(field: String): Long = (this[field] as Number).toLong()

    private fun row(
        body: String,
        code: String?,
    ): Map<String, Any?> = rows(body).single { it.code() == code }

    /** Branches 0101 and 0102 in region 01, 0201 in region 02. */
    private inner class Org(
        val w: World,
    ) {
        val r1 = TestDimensions.region(w.tenant, "01")
        val r2 = TestDimensions.region(w.tenant, "02")
        val b0101 = TestDimensions.branch(w.tenant, r1, "0101")
        val b0102 = TestDimensions.branch(w.tenant, r1, "0102")
        val b0201 = TestDimensions.branch(w.tenant, r2, "0201")
    }

    /**
     * TC-REP-002-02's lines: a sale of 1 000.00 and a discount of 30.00 on 0101, a cost of sales of 400.00 on 0101, an expense of
     * 200.00 and a financial expense of 50.00 on 0201, an income of 100.00 with no branch.
     */
    private fun Org.lines() {
        w.result("2026-03-05", Line(SALES, credit = 100_000, branch = b0101))
        w.result("2026-03-06", Line(DISCOUNT, debit = 3_000, branch = b0101))
        w.result("2026-03-07", Line(COST, debit = 40_000, branch = b0101))
        w.result("2026-04-05", Line(SALARIES, debit = 20_000, branch = b0201))
        w.result("2026-04-06", Line(FINANCIAL, debit = 5_000, branch = b0201))
        w.result("2026-05-05", Line(SALES, credit = 10_000))
    }

    @Test
    fun `TC-REP-002-02 rows, columns and the unassigned row`() {
        val w = World()
        val org = Org(w)
        org.lines()
        val body = w.json(report, "kind" to "branches", *ytd)

        assertEquals(listOf("0101", "0102", "0201", null), rows(body).map { it.code() }, "every active branch by code, then Sin asignar")
        val b0101 = row(body, "0101")
        assertEquals(
            listOf(97_000L, 40_000L, 0L, 0L, 57_000L),
            listOf("income", "cost", "expenses", "financial", "result").map { f ->
                b0101.cents(f)
            },
        )
        val b0201 = row(body, "0201")
        assertEquals(
            listOf(0L, 0L, 20_000L, -5_000L, -25_000L),
            listOf("income", "cost", "expenses", "financial", "result").map { f ->
                b0201.cents(f)
            },
        )
        val empty = row(body, "0102")
        assertEquals(listOf(0L, 0L, 0L, 0L, 0L), listOf("income", "cost", "expenses", "financial", "result").map { f -> empty.cents(f) })
        val unassigned = rows(body).last()
        assertNull(unassigned["value"])
        assertEquals(10_000L, unassigned.cents("income"))
        rows(body).forEach {
            assertEquals(it.cents("income") - it.cents("cost") - it.cents("expenses") + it.cents("financial"), it.cents("result"))
        }
        assertEquals(mapOf("id" to org.b0101.toString(), "code" to "0101", "name" to "Sucursal 0101", "active" to true), b0101["value"])
        assertTrue(read<Boolean>(body, "$.preliminary"))
        assertEquals("branches", read<String>(body, "$.kind"))
        assertEquals("2026-01", read<String>(body, "$.from"))
        assertEquals("2026-11", read<String>(body, "$.to"))
    }

    private fun section(
        body: String,
        key: String,
    ): Long = (read<List<Number>>(body, "$.sections[?(@.key=='$key')].amount").single()).toLong()

    @Test
    fun `TC-REP-002-03 the totals equal the income statement`() {
        val w = World()
        val org = Org(w)
        org.lines()
        val cc = TestDimensions.costCenter(w.tenant, "01")
        val voidedCc = TestDimensions.costCenter(w.tenant, "02")
        val line = TestDimensions.businessLine(w.tenant, "01")
        val project = TestDimensions.project(w.tenant, "001")
        // Other income (family 42) and financial income (under 6130102), with other dimensions.
        w.result("2026-06-05", Line(OTHER_INCOME, credit = 30_000, costCenter = cc, businessLine = line, project = project))
        w.result("2026-06-06", Line(FINANCIAL_INCOME, credit = 7_000, project = project))
        w.result("2026-06-07", Line(SALARIES, debit = 12_000, branch = org.b0102, costCenter = cc, businessLine = line))
        // A voided expense entry: it and its reversal net to zero in their row (BR-FIN-001).
        val voided = w.result("2026-07-05", Line(SALARIES, debit = 8_000, branch = org.b0102, costCenter = voidedCc))
        w.void(voided)

        val statement = w.json("income-statement", *ytd)
        val expected =
            mapOf(
                "income" to section(statement, "NET_SALES") + section(statement, "OTHER_INCOME"),
                "cost" to section(statement, "COST_OF_SALES"),
                "expenses" to section(statement, "OPERATING_EXPENSES"),
                "financial" to section(statement, "FINANCIAL_INCOME") - section(statement, "FINANCIAL_EXPENSES"),
                "result" to amount(statement, "$.result"),
            )
        assertEquals(67_000L, expected["result"], "1 000 - 30 - 400 - 200 - 50 + 100 + 300 + 70 - 120, the void netting to zero")
        for (kind in listOf("regions", "branches", "cost-centers", "business-lines", "projects")) {
            val body = w.json(report, "kind" to kind, *ytd)
            expected.forEach { (field, value) -> assertEquals(value, amount(body, "$.totals.$field"), "$kind $field") }
            expected.keys.forEach { field -> assertEquals(rows(body).sumOf { it.cents(field) }, amount(body, "$.totals.$field"), field) }
        }
        val byCostCenter = w.json(report, "kind" to "cost-centers", *ytd)
        assertEquals(listOf(0L, 0L, 0L, 0L), listOf("income", "cost", "expenses", "result").map { f -> row(byCostCenter, "02").cents(f) })
    }

    @Test
    fun `TC-REP-002-04 region through the branch, values with no movement`() {
        val w = World()
        val org = Org(w)
        val r3 = TestDimensions.region(w.tenant, "03")
        TestDimensions.branch(w.tenant, r3, "0301", active = false)
        w.result("2026-03-05", Line(SALES, credit = 10_000, branch = org.b0101))
        w.result("2026-03-06", Line(SALES, credit = 5_000, branch = org.b0102))
        w.result("2026-03-07", Line(SALES, credit = 1_000, branch = org.b0201))
        val used = TestDimensions.costCenter(w.tenant, "01")
        val unused = TestDimensions.costCenter(w.tenant, "02")
        val active = TestDimensions.costCenter(w.tenant, "03")
        w.result("2026-03-08", Line(SALARIES, debit = 4_000, costCenter = used))
        TestDimensions.setActive(w.tenant, "cost_center", used, false)
        TestDimensions.setActive(w.tenant, "cost_center", unused, false)

        val regions = w.json(report, "kind" to "regions", *ytd)
        assertEquals(listOf("01", "02", "03", null), rows(regions).map { it.code() })
        assertEquals(15_000L, row(regions, "01").cents("income"), "the region's row sums its two branches")
        assertEquals(1_000L, row(regions, "02").cents("income"))
        assertEquals(0L, row(regions, "03").cents("income"))

        val centres = w.json(report, "kind" to "cost-centers", *ytd)
        assertEquals(listOf("01", "03", null), rows(centres).map { it.code() }, "the inactive centre with lines stays, the other does not")
        assertEquals(false, (row(centres, "01")["value"] as Map<*, *>)["active"])
        assertEquals(4_000L, row(centres, "01").cents("expenses"))
        assertEquals(active.toString(), (row(centres, "03")["value"] as Map<*, *>)["id"])
        assertEquals(16_000L, row(centres, null).cents("income"))
    }

    @Test
    fun `TC-REP-002-05 the share`() {
        val w = World()
        val one = TestDimensions.businessLine(w.tenant, "01")
        val two = TestDimensions.businessLine(w.tenant, "02")
        w.result("2026-03-05", Line(SALES, credit = 20_000, businessLine = one))
        w.result("2026-03-06", Line(SALES, credit = 10_000, businessLine = two))
        w.result("2026-03-07", Line(SALARIES, debit = 5_000))

        val body = w.json(report, "kind" to "business-lines", *ytd)
        assertEquals(listOf(6667, 3333, 0), rows(body).map { (it["incomeShareBp"] as Number).toInt() }, "half up, integers")
        val none = w.json(report, "kind" to "business-lines", "from" to "2026-01", "to" to "2026-02")
        assertEquals(listOf(null, null, null), rows(none).map { it["incomeShareBp"] })
    }

    @Test
    fun `TC-REP-002-06 only the range and one year`() {
        val w = World()
        val org = Org(w)
        w.result("2025-11-05", Line(SALES, credit = 90_000, branch = org.b0101))
        w.result("2026-02-05", Line(SALES, credit = 1_000, branch = org.b0101))
        w.result("2026-05-05", Line(SALES, credit = 2_000, branch = org.b0101))
        val body = w.json(report, "kind" to "branches", "from" to "2026-03", "to" to "2026-05")
        assertEquals(2_000L, row(body, "0101").cents("income"))
        assertEquals(2_000L, amount(body, "$.totals.income"))
        w.get(report, "kind" to "branches", "from" to "2025-12", "to" to "2026-01").expectError(400, "QUERY_PARAM_INVALID").also {
            assertEquals("to", JsonPath.read<String>(it.andReturn().response.contentAsString, "$.params.param"))
        }
        // A1: a year not opened answers every active value and Sin asignar at zero, every share null.
        val unopened = w.json(report, "kind" to "branches", "from" to "2024-01", "to" to "2024-12")
        assertEquals(listOf("0101", "0102", "0201", null), rows(unopened).map { it.code() })
        assertTrue(rows(unopened).all { it.cents("result") == 0L && it["incomeShareBp"] == null })
    }

    @Test
    fun `TC-REP-002-07 invalid parameters`() {
        val w = World()
        listOf(
            listOf("from" to "2026-01", "to" to "2026-03") to "kind",
            listOf("kind" to "agencies", "from" to "2026-01", "to" to "2026-03") to "kind",
            listOf("kind" to "regions", "from" to "2026-13", "to" to "2026-03") to "from",
            listOf("kind" to "regions", "from" to "2026-05", "to" to "2026-03") to "from",
            listOf("kind" to "regions", "from" to "2026-01") to "to",
            listOf("kind" to "regions", "from" to "2026-01", "to" to "2026-03", "sort" to "result") to "sort",
        ).forEach { (query, param) ->
            w.get(report, *query.toTypedArray()).expectError(400, "QUERY_PARAM_INVALID").also {
                assertEquals(param, JsonPath.read<String>(it.andReturn().response.contentAsString, "$.params.param"), query.toString())
            }
        }
    }

    @Test
    fun `TC-REP-002-08 CSV`() {
        val w = World()
        val org = Org(w)
        org.lines()
        val csv = w.csv(report, "kind" to "branches", *ytd)
        val lines = csv.trim().split("\r\n")
        assertEquals(
            "\"Código\",\"Nombre\",\"Ingresos\",\"% participación\",\"Costos\",\"Gastos\",\"Financieros\",\"Resultado\"",
            lines.first(),
        )
        assertEquals(1 + 3 + 1 + 1, lines.size, "the header, the three branches, Sin asignar and the totals")
        // 0101: income 970.00 of 1 070.00 in all, 90.65 %.
        assertEquals("\"0101\",\"Sucursal 0101\",970.00,90.65,400.00,0.00,0.00,570.00", lines[1])
        assertEquals("\"\",\"Sin asignar\",100.00,9.35,0.00,0.00,0.00,100.00", lines[4])
        assertEquals("\"\",\"Gran total\",1070.00,100.00,400.00,200.00,-50.00,420.00", lines[5])
        val response =
            w.client
                .getWith("/api/v1/reports/$report", mapOf("Accept" to "text/csv"), "kind" to "branches", *ytd)
                .andExpect(status().isOk)
                .andReturn()
                .response
        assertTrue(response.getHeader("Content-Disposition")!!.contains("resultado-por-sucursales-2026-01-2026-11.csv"))
        val exports = w.exports()
        assertEquals(2, exports.size)
        assertTrue(exports.all { it.contains("results-by-dimension") && it.contains("\"kind\": \"branches\"") && it.contains("2026-11") })
    }

    @Test
    fun `TC-REP-002-09 tenant isolation and no permission`() {
        val a = World()
        val b = World()
        val aOrg = Org(a)
        val bBranch = TestDimensions.branch(b.tenant, TestDimensions.region(b.tenant, "05"), "0501")
        a.result("2026-03-05", Line(SALES, credit = 50_000, branch = aOrg.b0101))
        b.result("2026-03-05", Line(SALES, credit = 1_000, branch = bBranch))
        val body = b.json(report, "kind" to "branches", *ytd)
        assertEquals(listOf("0501", null), rows(body).map { it.code() })
        assertEquals(1_000L, amount(body, "$.totals.income"))
        listOf(aOrg.b0101, aOrg.b0102, aOrg.b0201).forEach { assertFalse(body.contains(it.toString())) }
        val regions = b.json(report, "kind" to "regions", *ytd)
        assertFalse(regions.contains(aOrg.r1.toString()) || regions.contains(aOrg.r2.toString()))
        World("journal.read").get(report, "kind" to "branches", *ytd).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals("report.read", JsonPath.read<String>(it.andReturn().response.contentAsString, "$.params.permission"))
        }
        World("journal.read")
            .client
            .getWith("/api/v1/reports/$report", mapOf("Accept" to "text/csv"), "kind" to "branches", *ytd)
            .andExpect(status().isForbidden)
    }

    private companion object {
        const val FINANCIAL_INCOME = "613010201"
    }
}
