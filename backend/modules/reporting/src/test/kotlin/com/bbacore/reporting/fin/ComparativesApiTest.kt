package com.bbacore.reporting.fin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath

/** The comparative column of UC-FIN-004 and UC-FIN-005 (slice 18a, BR-FIN-010). */
class ComparativesApiTest : ReportApiTest() {
    private val year = arrayOf("from" to "2026-01", "to" to "2026-12")
    private val lastYear = arrayOf("compareFrom" to "2025-01", "compareTo" to "2025-12")

    /** The `compare` object of a section (or group) of the answer, by key. */
    private fun compare(
        body: String,
        list: String,
        key: String,
    ): Map<String, Any?> = read<List<Map<String, Any?>>>(body, "$.$list[?(@.key=='$key')].compare").single()

    /** The `compare` object of a detail row of a section, by code. */
    private fun rowCompare(
        body: String,
        list: String,
        key: String,
        code: String,
    ): Map<String, Any?> = read<List<Map<String, Any?>>>(body, "$.$list[?(@.key=='$key')].rows[?(@.code=='$code')].compare").single()

    private fun rowAmount(
        body: String,
        list: String,
        key: String,
        code: String,
    ): Long = read<List<Number>>(body, "$.$list[?(@.key=='$key')].rows[?(@.code=='$code')].amount").single().toLong()

    private fun figures(compare: Map<String, Any?>): List<Long?> =
        listOf("amount", "variation", "variationBp").map { (compare[it] as Number?)?.toLong() }

    // ---- UC-FIN-004 -------------------------------------------------------------------------------------------------

    @Test
    fun `TC-FIN-004-07 the comparative`() {
        val w = World()
        w.books()
        // A cost only in 2025, on an account of its own level-5 row: the row shows in both columns.
        w.post("2025-08-10", "511020201", CASH, 5_000)

        val body = w.json("income-statement", *year, *lastYear)

        // 2025: sales 1 000.00, salaries 400.00, the cost 50.00; result 550.00.
        assertEquals(listOf(100_000L, 400_000L, 40_000L), figures(compare(body, "sections", "GROSS_SALES")))
        assertEquals(listOf(40_000L, 40_000L, 10_000L), figures(compare(body, "sections", "OPERATING_EXPENSES")))
        // No discount in 2025: a zero base has no percentage.
        assertEquals(listOf(0L, 20_000L, null), figures(compare(body, "sections", "SALES_DISCOUNTS")))
        // Computed lines too.
        assertEquals(listOf(100_000L, 380_000L, 38_000L), figures(compare(body, "sections", "NET_SALES")))
        // 165 000 over 55 000 is 3.0000: 30 000 basis points.
        assertEquals(listOf(55_000L, 165_000L, 30_000L), figures(read(body, "$.comparative.result")))
        assertEquals("2025-01", read<String>(body, "$.comparative.from"))
        assertEquals("2025-12", read<String>(body, "$.comparative.to"))
        assertTrue(read<Boolean>(body, "$.comparative.hasData"))
        // The 2025-only row shows with an amount of 0; the 2026-only row with a comparative of 0.
        assertEquals(0, rowAmount(body, "sections", "COST_OF_SALES", "5110202"))
        assertEquals(listOf(5_000L, -5_000L, -10_000L), figures(rowCompare(body, "sections", "COST_OF_SALES", "5110202")))
        assertEquals(listOf(0L, 200_000L, null), figures(rowCompare(body, "sections", "COST_OF_SALES", "5110101")))
        // The current figures are the ones without a comparative.
        assertEquals(amount(w.json("income-statement", *year), "$.result"), amount(body, "$.result"))

        val csv = w.csv("income-statement", *year, *lastYear)
        val lines = csv.trim().split("\r\n")
        assertEquals(
            "\"Sección\",\"Código\",\"Cuenta\",\"Importe\",\"Comparativo\",\"Variación\",\"Variación %\"",
            lines.first(),
        )
        assertTrue(lines.any { it == "\"Ventas brutas\",\"\",\"\",5000.00,1000.00,4000.00,400.00" }, csv)
        assertTrue(
            lines.any { it.startsWith("\"Descuentos y devoluciones sobre ventas\",\"\",\"\",200.00,0.00,200.00,") && it.endsWith(",") },
            csv,
        )
        val export = w.exports().single()
        assertTrue(export.contains("compareFrom") && export.contains("2025-12"), export)
    }

    @Test
    fun `TC-FIN-004-07 basis points round half away from zero`() {
        assertEquals(3_333L, StatementService.basisPoints(1, 3))
        assertEquals(-3_333L, StatementService.basisPoints(-1, 3))
        assertEquals(1L, StatementService.basisPoints(1, 20_000))
        assertEquals(-1L, StatementService.basisPoints(-1, 20_000))
        assertEquals(0L, StatementService.basisPoints(1, 20_001))
        // Over the comparative's absolute value: a smaller loss reads as an improvement.
        assertEquals(5_000L, StatementService.basisPoints(10_000, -20_000))
        assertNull(StatementService.basisPoints(10_000, 0))
    }

    @Test
    fun `TC-FIN-004-08 no data`() {
        val w = World()
        w.post("2026-03-05", CASH, SALES, 1_000)

        val empty = w.json("income-statement", *year, *lastYear)

        assertFalse(read<Boolean>(empty, "$.comparative.hasData"))
        assertEquals(listOf(null, null, null), figures(compare(empty, "sections", "GROSS_SALES")))
        assertEquals(listOf(null, null, null), figures(rowCompare(empty, "sections", "GROSS_SALES", "4110101")))
        assertEquals(listOf(null, null, null), figures(read(empty, "$.comparative.result")))
        val csv = w.csv("income-statement", *year, *lastYear)
        assertTrue(csv.contains("\"Ventas brutas\",\"\",\"\",10.00,,,"), csv)

        // An entry and its void in 2025 are data: they net to zero.
        w.void(w.post("2025-03-10", CASH, SALES, 7_000))
        val voided = w.json("income-statement", *year, *lastYear)
        assertTrue(read<Boolean>(voided, "$.comparative.hasData"))
        assertEquals(listOf(0L, 1_000L, null), figures(compare(voided, "sections", "GROSS_SALES")))
    }

    @Test
    fun `TC-FIN-004-09 without a comparative`() {
        val w = World()
        w.books()

        val body = w.json("income-statement", *year)

        assertFalse(body.contains("compare"), body)
        assertFalse(w.csv("income-statement", *year).contains("Comparativo"))
    }

    @Test
    fun `TC-FIN-004-10 invalid comparative`() {
        val w = World()

        for ((query, param) in listOf(
            listOf("compareFrom" to "2025-01") to "compareTo",
            listOf("compareTo" to "2025-03") to "compareFrom",
            listOf("compareFrom" to "2025-01", "compareTo" to "2025-13") to "compareTo",
            listOf("compareFrom" to "2025-05", "compareTo" to "2025-03") to "compareFrom",
            listOf("compareFrom" to "2024-11", "compareTo" to "2025-02") to "compareTo",
            listOf("compareFrom" to "2026-01", "compareTo" to "2026-03") to "compareTo",
        )) {
            w
                .get("income-statement", "from" to "2026-03", "to" to "2026-05", *query.toTypedArray())
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(param))
        }
        // A comparative of earlier months of the same year is valid.
        w.json("income-statement", "from" to "2026-03", "to" to "2026-05", "compareFrom" to "2026-01", "compareTo" to "2026-02")
    }

    // ---- UC-FIN-005 -------------------------------------------------------------------------------------------------

    @Test
    fun `TC-FIN-005-08 the comparative`() {
        val w = World()
        w.books()
        // A payable of 2025 settled in January 2026: its row is only in the comparative at level 6.
        w.post("2025-09-10", CASH, SUPPLIERS, 5_000)
        w.post("2026-01-15", SUPPLIERS, CASH, 5_000)
        val query = arrayOf("asOf" to "2026-03", "level" to "6", "compareAsOf" to "2025-12")

        val body = w.json("balance-sheet", *query)
        val december = w.json("balance-sheet", "asOf" to "2025-12", "level" to "6")

        // The comparative is the balance sheet of December 2025, its own fiscal year.
        for (key in listOf("CURRENT_ASSETS", "CURRENT_LIABILITIES", "EQUITY")) {
            assertEquals(
                read<List<Number>>(december, "$.groups[?(@.key=='$key')].amount").single().toLong(),
                (compare(body, "groups", key)["amount"] as Number).toLong(),
                key,
            )
        }
        for (line in listOf("yearResult", "priorYearsResult", "totalAssets", "totalLiabilitiesAndEquity", "difference")) {
            assertEquals(amount(december, "$.$line"), amount(body, "$.comparative.$line.amount"), line)
            assertEquals(amount(body, "$.$line") - amount(december, "$.$line"), amount(body, "$.comparative.$line.variation"), line)
        }
        assertEquals(60_000, amount(body, "$.comparative.yearResult.amount"))
        assertEquals(0, amount(body, "$.comparative.priorYearsResult.amount"))
        assertEquals("2025-12", read<String>(body, "$.comparative.asOf"))
        // The settled payable shows in both columns; the capital of 2026 against zero.
        assertEquals(0, rowAmount(body, "groups", "CURRENT_LIABILITIES", SUPPLIERS))
        assertEquals(listOf(5_000L, -5_000L, -10_000L), figures(rowCompare(body, "groups", "CURRENT_LIABILITIES", SUPPLIERS)))
        assertEquals(listOf(0L, 1_000_000L, null), figures(rowCompare(body, "groups", "EQUITY", CAPITAL)))

        val csv = w.csv("balance-sheet", *query)
        assertTrue(
            csv
                .trim()
                .split("\r\n")
                .first()
                .endsWith("\"Importe\",\"Comparativo\",\"Variación\",\"Variación %\""),
            csv,
        )
        assertTrue(csv.contains("\"Resultado del ejercicio\",\"\",\"\",2800.00,600.00,2200.00,366.67"), csv)
        assertTrue(w.exports().single().contains("compareAsOf"))
    }

    @Test
    fun `TC-FIN-005-09 no data`() {
        val w = World()
        w.post("2026-02-05", CASH, CAPITAL, 1_000)

        val body = w.json("balance-sheet", "asOf" to "2026-03", "compareAsOf" to "2025-12")

        assertFalse(read<Boolean>(body, "$.comparative.hasData"))
        assertEquals(listOf(null, null, null), figures(compare(body, "groups", "CURRENT_ASSETS")))
        assertEquals(listOf(null, null, null), figures(read(body, "$.comparative.totalAssets")))
        assertEquals(listOf(null, null, null), figures(read(body, "$.comparative.difference")))
    }

    @Test
    fun `TC-FIN-005-10 invalid comparative, unchanged answer`() {
        val w = World()
        w.books()

        for (bad in listOf("2026-03", "2026-04", "2026-13", "2026")) {
            w
                .get("balance-sheet", "asOf" to "2026-03", "compareAsOf" to bad)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value("compareAsOf"))
        }
        val body = w.json("balance-sheet", "asOf" to "2026-03")
        assertFalse(body.contains("compare"), body)
        assertFalse(w.csv("balance-sheet", "asOf" to "2026-03").contains("Comparativo"))
    }
}
