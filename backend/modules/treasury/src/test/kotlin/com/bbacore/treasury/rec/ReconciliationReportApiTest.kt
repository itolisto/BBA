package com.bbacore.treasury.rec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/** UC-TRE-014: Bank reconciliation report (BR-TRE-012). */
class ReconciliationReportApiTest : ReconciliationTestBase() {
    private val path = "/api/v1/reports/bank-reconciliation"

    private fun Company.report(
        month: Int,
        bank: UUID = bi,
        by: com.bbacore.testsupport.TestClient = auditor,
    ) = by.get(path, "bankAccountId" to bank.toString(), "year" to "2026", "month" to month.toString())

    @Test
    fun `TC-TRE-014-02 a closed month is frozen`() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
        val c = Company()
        // TC-TRE-013-02's close: the opening matched with the go-live entry; a deposit in the books not in the bank, a cheque not
        // cleared, a bank fee not in the books.
        val opening = c.manual(1_000_000, "2026-11-01")
        val deposit = c.movement(200_000, "2026-11-10", reference = "DEP-77")
        c.manual(-150_000, "2026-11-12")
        val s = c.imported(11, listOf(L("2026-11-20", -4_500, "COM", "COMISION MANEJO")), opening = 1_000_000)
        c.matched(s, listOf(c.openingLine(s)), listOf(opening to 1))
        c.closed(s, 995_500)
        // Afterwards the outstanding deposit is voided (it was not matched): the report still shows the close as frozen.
        c.manager
            .post("/api/v1/bank-movements/$deposit/void", """{"reason":"Error"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        val report =
            c
                .report(11)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.final").value(true))
                .andExpect(jsonPath("$.status").value("CERRADO"))
                .andExpect(jsonPath("$.statementId").value(s.toString()))
                .andExpect(jsonPath("$.closingBalance").value(995_500))
                .andExpect(jsonPath("$.bookBalance").value(1_050_000))
                .andExpect(jsonPath("$.difference").value(0))
                .andExpect(jsonPath("$.closedAt").exists())
        val groups = report.read<List<Map<String, Any?>>>("$.groups")
        assertEquals(
            listOf("DEPOSITOS_EN_TRANSITO", "CHEQUES_EN_CIRCULACION", "CREDITOS_BANCO_NO_REGISTRADOS", "DEBITOS_BANCO_NO_REGISTRADOS"),
            groups.map { it["code"] },
        )
        val totals = groups.associate { it["code"] to (it["total"] as Number).toLong() }
        assertEquals(200_000L, totals["DEPOSITOS_EN_TRANSITO"])
        assertEquals(150_000L, totals["CHEQUES_EN_CIRCULACION"])
        assertEquals(0L, totals["CREDITOS_BANCO_NO_REGISTRADOS"])
        assertEquals(4_500L, totals["DEBITOS_BANCO_NO_REGISTRADOS"])
        assertEquals(
            "DEP-77",
            report.read<String>("$.groups[0].items[0].reference"),
            "the voided deposit is still listed as the close froze it",
        )
        assertEquals("COMISION MANEJO", report.read<String>("$.groups[3].items[0].description"))
        // bank + deposits − cheques − bank credits + bank debits = book balance.
        assertEquals(
            1_050_000L,
            995_500 + totals.getValue("DEPOSITOS_EN_TRANSITO") - totals.getValue("CHEQUES_EN_CIRCULACION") -
                totals.getValue("CREDITOS_BANCO_NO_REGISTRADOS") + totals.getValue("DEBITOS_BANCO_NO_REGISTRADOS"),
        )
        // After a reopening and a new close, the report answers the latest close.
        c.reopen(s).andExpect(status().isOk)
        c.report(11).andExpect(jsonPath("$.final").value(false)).andExpect(jsonPath("$.groups[0].total").value(0))
    }

    @Test
    fun `TC-TRE-014-03 an open month is a draft, CSV`() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
        val c = Company()
        c.movement(123_456, "2026-11-10", reference = "DEP-1")
        c.imported(11, listOf(L("2026-11-20", -4_500, "COM", "=SUMA(A1)")), opening = 50_000)
        c
            .report(11)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.final").value(false))
            .andExpect(jsonPath("$.status").value("ABIERTO"))
            .andExpect(jsonPath("$.closingBalance").value(45_500))
            .andExpect(jsonPath("$.bookBalance").value(123_456))
            .andExpect(jsonPath("$.groups[0].total").value(123_456))
            .andExpect(jsonPath("$.groups[2].total").value(50_000))
            .andExpect(jsonPath("$.groups[3].total").value(4_500))
            // 45 500 + 123 456 − 0 − 50 000 + 4 500 − 123 456: the opening line is outstanding against no go-live entry.
            .andExpect(jsonPath("$.difference").value(0))
        val csv =
            c.auditor
                .getWith(path, mapOf("Accept" to "text/csv"), "bankAccountId" to c.bi.toString(), "year" to "2026", "month" to "11")
                .andExpect(status().isOk)
                .andReturn()
                .response
        assertTrue(
            csv.getHeader("Content-Disposition")!!.contains("conciliacion-bi-monetaria-2026-11.csv"),
            csv.getHeader("Content-Disposition"),
        )
        val bytes = csv.contentAsByteArray
        assertEquals(listOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), bytes.take(3), "a byte order mark")
        val text = csv.getContentAsString(Charsets.UTF_8)
        assertTrue(text.contains("\"Grupo\",\"Fecha\",\"Número\",\"Referencia\",\"Descripción\",\"Monto\""), text)
        assertTrue(text.contains("\"Saldo según libros\",1234.56"), text)
        assertTrue(text.contains("\"'=SUMA(A1)\""), "a formula is prefixed: $text")
        assertTrue(text.contains("\"Borrador (abierto)\""), text)
        val export = auditEvents(c.tenant, "report.export").single()
        assertTrue(export.after!!.contains("bank-reconciliation"), export.after)
    }

    @Test
    fun `TC-TRE-014-04 parameters, isolation, permission`() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
        val a = Company()
        val b = Company()
        a.imported(11, listOf(L("2026-11-20", 100)), opening = 0)
        a.auditor
            .get(path, "bankAccountId" to a.bi.toString(), "year" to "2026")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("month"))
        a.report(13).expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("month"))
        a.auditor
            .get(path, "bankAccountId" to a.bi.toString(), "year" to "2026", "month" to "11", "foo" to "1")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("foo"))
        a.report(10).expectError(404, "RESOURCE_NOT_FOUND")
        b.auditor
            .get(path, "bankAccountId" to a.bi.toString(), "year" to "2026", "month" to "11")
            .expectError(404, "RESOURCE_NOT_FOUND")
        a
            .report(11, by = a.nobody)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
        // The CSV's handler is guarded the same way.
        a.nobody
            .getWith(path, mapOf("Accept" to "text/csv"), "bankAccountId" to a.bi.toString(), "year" to "2026", "month" to "11")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
        assertEquals(0, auditEvents(a.tenant, "report.export").size)
    }
}
