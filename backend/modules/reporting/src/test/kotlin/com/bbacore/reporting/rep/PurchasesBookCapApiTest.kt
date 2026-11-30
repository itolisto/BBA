package com.bbacore.reporting.rep

import com.bbacore.reporting.fin.ReportApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate

/**
 * UC-REP-001 E2 with the books' CSV cap lowered to four lines. The same properties as `fin.ExportCapApiTest`, so the two share one
 * application context.
 */
@TestPropertySource(properties = ["bba.reports.csv-max-lines=4", "bba.reports.page-max-lines=4"])
class PurchasesBookCapApiTest : ReportApiTest() {
    @Test
    fun `TC-REP-001-05 CSV too large`() {
        val c = Purchases { tenant, permissions -> signedIn(tenant, *permissions) }
        val book = "/api/v1/reports/purchase-book"
        val november = arrayOf("year" to "2026", "month" to "11")
        val csv = mapOf("Accept" to "text/csv")
        repeat(4) { c.record(listOf(c.expense(11_200)), LocalDate.of(2026, 11, 2 + it)) }
        c.reader.getWith(book, csv, *november).andExpect(status().isOk)
        assertEquals(1, auditEvents(c.tenant, "report.export").size, "four invoices are allowed")

        c.record(listOf(c.expense(11_200)), LocalDate.of(2026, 11, 9))
        c.reader.getWith(book, csv, *november).expectError(422, "FIN_EXPORT_TOO_LARGE").also {
            assertEquals(4, it.read<Int>("$.params.max"))
        }
        assertEquals(1, auditEvents(c.tenant, "report.export").size, "no audit event for the refusal")
        // The screen still reads the month.
        assertEquals(
            5,
            c.reader
                .get(book, *november)
                .andExpect(status().isOk)
                .read<Number>("$.summary.documentCount")
                .toInt(),
        )
        assertTrue(auditEvents(c.tenant, "report.export").size == 1)
    }
}
