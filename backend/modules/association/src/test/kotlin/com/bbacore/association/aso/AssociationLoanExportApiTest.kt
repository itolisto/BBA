package com.bbacore.association.aso

import com.bbacore.platform.api.xlsx.XlsxCellValue
import com.bbacore.platform.api.xlsx.XlsxReader
import com.bbacore.platform.api.xlsx.XlsxWriter
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * UC-ASO-031 (T-ASOC S3 stage 2c, ADR-0030): the plan UC-ASO-030 answers, as a workbook. Nothing is stored; every amount is invented.
 * The print view and the download button are e2e rows of stage 3 (TC-ASO-031-02 and -04).
 */
class AssociationLoanExportApiTest : AbstractApiTest() {
    private val base = "/api/v1/association"
    private val export = "$base/loan-simulations/export"

    /** An association with the rates the tests read; `reader` holds only `association_member.read`. */
    private inner class Org(
        enabled: Boolean = true,
        val tenant: UUID = TestTenants.create(),
    ) {
        val reader: TestClient = signedIn(tenant, READ)

        init {
            if (enabled) {
                TestTenants.asOwner(tenant) { c ->
                    c.prepareStatement("INSERT INTO association_settings (tenant_id) VALUES (?)").use {
                        it.setObject(1, tenant)
                        it.executeUpdate()
                    }
                    c
                        .prepareStatement(
                            "INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason) " +
                                "VALUES (?, 'HASTA_100K', 1450, DATE '2026-01-01', 'Acta 2026-01-01', 'Prueba')",
                        ).use {
                            it.setObject(1, tenant)
                            it.executeUpdate()
                        }
                }
            }
        }
    }

    private fun request(
        product: String = "FINANCIAMIENTO",
        amount: Long = 1_000_000,
        on: String = "2026-06-01",
        policy: String = "TARIFARIO",
        extra: String = """"termMonths":24,"method":"VENCIDA"""",
    ): String =
        """{"product":"$product","amount":$amount,"disbursedOn":"$on","policy":"$policy"${if (extra.isEmpty()) "" else ",$extra"}}"""

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun ResultActions.bytes(): ByteArray = andReturn().response.contentAsByteArray

    private fun ResultActions.code(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun cents(value: XlsxCellValue): Long =
        (value as XlsxCellValue.Number)
            .value
            .movePointRight(2)
            .also { assertEquals(0, it.compareTo(it.setScale(0))) }
            .toLong()

    private fun text(value: XlsxCellValue): String = (value as XlsxCellValue.Text).value

    private fun date(day: String): String = LocalDate.parse(day).let { "%02d/%02d/%04d".format(it.dayOfMonth, it.monthValue, it.year) }

    @Test
    fun `TC-ASO-031-01 the workbook holds the plan the simulation answers, cent for cent`() {
        val org = Org()
        val body = request()
        val plan =
            org.reader
                .post("$base/loan-simulations", body)
                .andExpect(status().isOk)
                .body()
        val answer = org.reader.post("$export?format=xlsx", body).andExpect(status().isOk)
        val response = answer.andReturn().response
        assertEquals(XlsxWriter.MEDIA_TYPE, response.contentType)
        val disposition = response.getHeader("Content-Disposition")!!
        assertTrue(Regex("""attachment; filename="simulacion-prestamo-\d{8}\.xlsx"""").matches(disposition), disposition)
        val bytes = response.contentAsByteArray

        // Nothing in the sheet is a formula, and a money cell is a number, never a text.
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                val xml = zip.readAllBytes().toString(Charsets.UTF_8)
                if (entry.name.startsWith("xl/worksheets/")) {
                    assertFalse("<f>" in xml || "<f " in xml, "no formula")
                    assertFalse("t=\"str\"" in xml)
                }
            }
        }

        val rows = XlsxReader.read(bytes).rows
        val header = rows.indexOfFirst { it.firstOrNull() == XlsxCellValue.Text("N.º") }
        assertTrue(header > 0)
        assertEquals(
            listOf("N.º", "Fecha", "Saldo inicial", "Cuota", "Interés", "Abono a capital", "Saldo final"),
            rows[header].take(7).map(::text),
        )
        val instalments = JsonPath.read<List<Map<String, Any>>>(plan, "$.instalments")
        assertEquals(24, instalments.size)
        instalments.forEachIndexed { index, item ->
            val row = rows[header + 1 + index]
            assertEquals(0, BigDecimal((item["number"] as Number).toInt()).compareTo((row[0] as XlsxCellValue.Number).value))
            assertEquals(date(item["dueOn"] as String), text(row[1]))
            assertEquals((item["opening"] as Number).toLong(), cents(row[2]))
            assertEquals((item["payment"] as Number).toLong(), cents(row[3]))
            assertEquals((item["interest"] as Number).toLong(), cents(row[4]))
            assertEquals((item["capital"] as Number).toLong(), cents(row[5]))
            assertEquals((item["closing"] as Number).toLong(), cents(row[6]))
        }
        val totals = rows[header + 25]
        assertEquals("Totales", text(totals[0]))
        assertEquals(JsonPath.read<Number>(plan, "$.totals.payments").toLong(), cents(totals[3]))
        assertEquals(JsonPath.read<Number>(plan, "$.totals.interest").toLong(), cents(totals[4]))
        assertEquals(JsonPath.read<Number>(plan, "$.totals.capital").toLong(), cents(totals[5]))
        assertEquals(header + 26, rows.size)

        // The summary above the table.
        val summary = rows.take(header).filter { it.size > 1 && it[0] is XlsxCellValue.Text }.associate { text(it[0]) to it[1] }
        assertEquals("Financiamiento", text(summary.getValue("Producto")))
        assertEquals(1_000_000L, cents(summary.getValue("Monto")))
        assertEquals("14.50 %", text(summary.getValue("Tasa")))
        assertEquals("Cuota vencida", text(summary.getValue("Método")))
        assertEquals("Tarifario", text(summary.getValue("Política")))
        assertEquals("01/06/2026", text(summary.getValue("Fecha de desembolso")))
        assertEquals("24 meses", text(summary.getValue("Plazo")))
        assertFalse(rows.any { row -> row.any { it == XlsxCellValue.Text("Tasa libre: solo para simular") } })
    }

    @Test
    fun `TC-ASO-031-01 a free rate says it is only to simulate, a single payment shows its maturity`() {
        val org = Org()
        val free =
            org.reader
                .post(
                    "$export?format=xlsx",
                    request(policy = "LIBRE", extra = """"termMonths":18,"method":"CAPITAL_UNIFORME","freeRateBps":1205"""),
                ).andExpect(status().isOk)
                .bytes()
        val rows = XlsxReader.read(free).rows
        assertTrue(rows.any { row -> row.any { it == XlsxCellValue.Text("Tasa libre: solo para simular") } })
        assertTrue(rows.any { it.firstOrNull() == XlsxCellValue.Text("Tasa") && it[1] == XlsxCellValue.Text("12.05 %") })

        val single =
            org.reader
                .post(
                    "$export?format=xlsx",
                    request(product = "AGUINALDO", on = "2026-10-01", extra = """"maturity":"2026-12-15""""),
                ).andExpect(status().isOk)
                .bytes()
        val singleRows = XlsxReader.read(single).rows
        assertTrue(singleRows.any { it.firstOrNull() == XlsxCellValue.Text("Vencimiento") && it[1] == XlsxCellValue.Text("15/12/2026") })
        assertTrue(singleRows.any { it.firstOrNull() == XlsxCellValue.Text("Base de días") })
    }

    @Test
    fun `TC-ASO-031-03 the format, the body, a plan the simulator refuses and the permission`() {
        val org = Org()
        val body = request()
        // No format, another format, a repeated format, an unknown parameter: nothing but `xlsx` is a format.
        listOf("", "?format=pdf", "?format=csv", "?format=", "?format=XLSX", "?format=xlsx&format=xlsx", "?format=xlsx&page=1").forEach {
            org.reader
                .post("$export$it", body)
                .code(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(if (it.contains("page")) "page" else "format"))
        }
        // The simulator's own refusals, with its codes and no file.
        org.reader
            .post("$export?format=xlsx", request(extra = """"termMonths":200,"method":"VENCIDA""""))
            .code(422, "ASO_TERM_OUT_OF_RANGE")
        org.reader
            .post("$export?format=xlsx", request(amount = 10_050_000))
            .code(422, "ASO_RATE_UNDEFINED")
        org.reader
            .post("$export?format=xlsx", request(policy = "VEHICULO"))
            .code(422, "ASO_VEHICLE_NOTE_REQUIRED")
        org.reader
            .post("$export?format=xlsx", request(extra = """"method":"VENCIDA""""))
            .code(400, "VALIDATION_FAILED")
        // The permission, and an organisation that is not an association.
        signedIn(org.tenant, "account.read")
            .post("$export?format=xlsx", body)
            .code(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(READ))
        Org(enabled = false).reader.post("$export?format=xlsx", body).code(409, "ASO_NOT_ENABLED")
        // Nothing is written.
        assertEquals(0, TestTenants.query(org.tenant, "SELECT 1 FROM association_log").size)
    }

    private companion object {
        const val READ = "association_member.read"
    }
}
