package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-INT-001: list the batches of received DTEs (increment 10b, stage 1). */
class DteListApiTest : DteTestBase() {
    /** Sets [batch]'s import time to noon of [day] in Guatemala, as the owner with its guard off for the one statement. */
    private fun importedOn(
        c: DteCompany,
        batch: String,
        day: LocalDate,
        second: Int = 0,
    ) {
        val at = day.atTime(12, 0, second).atZone(ZoneId.of("America/Guatemala")).toOffsetDateTime()
        c.owner(
            "ALTER TABLE dte_import_batch DISABLE TRIGGER dte_import_batch_guard_tg",
            "UPDATE dte_import_batch SET created_at = '$at' WHERE id = '$batch'",
            "ALTER TABLE dte_import_batch ENABLE TRIGGER dte_import_batch_guard_tg",
        )
    }

    @Test
    fun `TC-INT-001-02 default order, tie and filters`() {
        val c = company()
        val day = c.today().minusDays(3)
        val other = c.today().minusDays(10)
        val a = c.imported(c.file(listOf(c.row(uniqueNit(), date = c.today().minusDays(20))), name = "Enero-Recibidos.csv"))
        val b = c.imported(c.file(listOf(c.row(uniqueNit(), date = c.today().minusDays(15))), name = "febrero.csv"))
        val d = c.imported(c.file(listOf(c.row(uniqueNit(), date = c.today().minusDays(25))), name = "marzo.csv"))
        importedOn(c, a, day)
        importedOn(c, b, day) // the same second as a: the tie goes by id
        importedOn(c, d, other)
        val tie = listOf(a, b).sortedDescending()

        val all = c.accountant.get(BATCHES).andExpect(status().isOk)
        assertEquals(tie + d, all.read<List<String>>("$.items[*].id"))
        assertEquals(3, all.read<Number>("$.page.total").toInt())
        assertEquals(false, all.read<Boolean>("$.page.hasNext"))

        val ofDay = c.accountant.get(BATCHES, "importedFrom" to "$day", "importedTo" to "$day").andExpect(status().isOk)
        assertEquals(tie, ofDay.read<List<String>>("$.items[*].id"))
        assertEquals(2, ofDay.read<Number>("$.page.total").toInt())
        c.accountant
            .get(BATCHES, "importedTo" to "$other")
            .read<List<String>>("$.items[*].id")
            .also { assertEquals(listOf(d), it) }
        c.accountant
            .get(BATCHES, "q" to "RECIBIDOS")
            .read<List<String>>("$.items[*].id")
            .also { assertEquals(listOf(a), it) }
        c.accountant
            .get(BATCHES, "sort" to "dateFrom")
            .read<List<String>>("$.items[*].id")
            .also { assertEquals(listOf(d, a, b), it) }

        val first = c.accountant.get(BATCHES, "size" to "1", "page" to "1").read<List<String>>("$.items[*].id")
        val second = c.accountant.get(BATCHES, "size" to "1", "page" to "2")
        assertEquals(true, second.read<Boolean>("$.page.hasNext"))
        val third = c.accountant.get(BATCHES, "size" to "1", "page" to "3").read<List<String>>("$.items[*].id")
        assertEquals(tie + d, first + second.read<List<String>>("$.items[*].id") + third)
    }

    @Test
    fun `TC-INT-001-03 invalid parameters`() {
        val c = company()
        c.accountant.get(BATCHES, "importedFrom" to "27/11/2026").expectError(400, "QUERY_PARAM_INVALID").also {
            assertEquals("importedFrom", it.read<String>("$.params.param"))
        }
        c.accountant
            .get(BATCHES, "importedFrom" to "2026-11-27", "importedTo" to "2026-11-26")
            .expectError(400, "QUERY_PARAM_INVALID")
        c.accountant.get(BATCHES, "sort" to "total").expectError(400, "SORT_FIELD_INVALID").also {
            assertEquals(listOf("dateFrom", "importedAt"), it.read<List<String>>("$.params.allowed").sorted())
        }
        c.accountant.get(BATCHES, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        c.accountant.get(BATCHES, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
        c.accountant.get(BATCHES, "q" to "x".repeat(101)).expectError(400, "QUERY_PARAM_INVALID")
        c.accountant.get(BATCHES, "q" to "a\u0007").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-INT-001-04 the counts follow the rows and the invoices`() {
        val c = company()
        val supplier = c.supplier()
        val nit = c.nitOf(supplier)
        val date = c.today().minusDays(1)
        val batch = c.imported(c.file((1..4).map { c.row(nit, series = "C1", number = "$it", date = date) }))
        val recorded = c.invoice(supplier, "C1", "1", date = date)
        c.link(c.rowId(batch, 1), recorded)
        c.discard(batch, c.rowId(batch, 2)).andExpect(status().isOk)
        val voided = c.invoice(supplier, "C1", "3", date = date)
        c.link(c.rowId(batch, 3), voided)
        c.voidInvoice(voided)

        fun item() =
            c.accountant
                .get(BATCHES)
                .read<List<Map<String, Any?>>>("$.items")
                .single { it["id"] == batch }
        assertEquals(1, item()["recordedCount"])
        assertEquals(1, item()["discardedCount"])
        val version = c.batchVersion(batch)
        c.voidInvoice(recorded)
        assertEquals(0, item()["recordedCount"])
        assertEquals(1, item()["discardedCount"])
        assertEquals(version, c.batchVersion(batch), "no write to the batch")
    }

    @Test
    fun `TC-INT-001-05 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val inA = a.imported(a.file(listOf(a.row(uniqueNit()))))
        val inB = b.imported(b.file(listOf(b.row(uniqueNit()))))
        val seen =
            b.accountant
                .get(BATCHES)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(listOf(inB), seen)
        assertTrue(UUID.fromString(inA).toString() !in seen)
        b.treasurer
            .get(BATCHES)
            .expectError(403, "AUTH_FORBIDDEN")
            .also { assertEquals(READ, it.read<String>("$.params.permission")) }
        b.auditor.get(BATCHES).andExpect(status().isOk)
    }
}
