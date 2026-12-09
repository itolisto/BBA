package com.bbacore.reporting.fin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath

/** UC-FIN-012 A1 and E2 with the CSV limit lowered to four lines. Its own application context. */
@TestPropertySource(properties = ["bba.reports.csv-max-lines=4"])
class CashFlowCapApiTest : ReportApiTest() {
    private val march = arrayOf("year" to "2026", "month" to "3", "bucket" to "SIN_CLASIFICAR")
    private val csv = mapOf("Accept" to "text/csv")

    @Test
    fun `TC-FIN-012-06 the CSV of the movements and its size limit`() {
        val w = World()
        repeat(4) { w.post("2026-03-0${it + 1}", CASH, SALES, 1_000) }

        val lines = w.csv("cash-flow/lines", *march).trim().split("\r\n")
        assertEquals(
            "\"Fecha\",\"Partida\",\"Concepto\",\"Monto de caja\",\"Código\",\"Cuenta\",\"Rubro\",\"Entrada\",\"Salida\"",
            lines[0],
        )
        assertEquals(5, lines.size)
        assertEquals("\"2026-03-01\"", lines[1].substringBefore(","))
        assertEquals(1, w.exports().size)

        w.post("2026-03-05", CASH, SALES, 1_000)
        w.client
            .getWith("/api/v1/reports/cash-flow/lines", csv, *march)
            .andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers
                    .status()
                    .`is`(422),
            ).andExpect(jsonPath("$.code").value("FIN_EXPORT_TOO_LARGE"))
            .andExpect(jsonPath("$.params.max").value(4))
        // Nothing was written for the refused download, and the screen still reads the figure.
        assertEquals(1, w.exports().size)
        assertEquals(5, read<List<Any>>(w.json("cash-flow/lines", *march), "$.items").size)
    }
}
