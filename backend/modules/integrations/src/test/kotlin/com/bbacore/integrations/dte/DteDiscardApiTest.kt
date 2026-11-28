package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-INT-006: discard a row (BR-INT-005; increment 10b, stage 1). */
class DteDiscardApiTest : DteTestBase() {
    @Test
    fun `TC-INT-006-02 the discard and its audit`() {
        val c = company()
        val s = c.supplier()
        val batch = c.imported(c.file(listOf(c.row(c.nitOf(s)), c.row(c.nitOf(s), sat = "ANULADO"), c.row(c.nitOf(s), idp = 100))))
        listOf(1 to "LISTA", 2 to "ANULADA_SAT", 3 to "EXCEPCION").forEach { (position, state) ->
            val row = c.rowId(batch, position)
            val before = c.batchVersion(batch)
            val answer =
                c
                    .discard(batch, row, "Compra personal del gerente, no de la empresa", version = 1)
                    .andExpect(status().isOk)
                    .andExpect(header().string("ETag", "\"2\""))
            assertEquals("DESCARTADA", answer.read<String>("$.status"))
            assertEquals("Compra personal del gerente, no de la empresa", answer.read<String>("$.discardReason"))
            assertNotNull(answer.read<String>("$.discardedAt"))
            assertNotNull(answer.read<String>("$.discardedBy.name"))
            assertEquals(before + 1, c.batchVersion(batch))
            val event = auditEvents(c.tenant, "dte_import_row.discard").single { it.entityId == row }
            assertEquals("INFO", event.severity)
            assertTrue(event.after!!.contains("\"state\": \"$state\""), event.after)
            assertTrue(event.after!!.contains("\"reason\": \"Compra personal del gerente, no de la empresa\""), event.after)
            assertTrue(event.after!!.contains("\"position\": $position"), event.after)
        }
    }

    @Test
    fun `TC-INT-006-03 rows that cannot be discarded, and one that can`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val date = c.today().minusDays(1)
        val batch = c.imported(c.file((1..3).map { c.row(nit, series = "D6", number = "$it", date = date) }))
        val discarded = c.rowId(batch, 1)
        c.discard(batch, discarded).andExpect(status().isOk)
        c.discard(batch, discarded).expectError(409, "INT_ROW_STATUS_INVALID").also {
            assertEquals("DESCARTADA", it.read<String>("$.params.status"))
            assertEquals(emptyList<String>(), it.read<List<String>>("$.params.issues"))
        }
        val recorded = c.rowId(batch, 2)
        c.link(recorded, c.invoice(s, "D6", "2", date = date))
        c.discard(batch, recorded).expectError(409, "INT_ROW_STATUS_INVALID").also {
            assertEquals("REGISTRADA", it.read<String>("$.params.status"))
        }
        val voidedRow = c.rowId(batch, 3)
        val voided = c.invoice(s, "D6", "3", date = date)
        c.link(voidedRow, voided)
        c.voidInvoice(voided)
        c.discard(batch, voidedRow).andExpect(status().isOk).also {
            assertEquals("DESCARTADA", it.read<String>("$.status"))
            assertEquals(voided, it.read<String>("$.invoice.id"))
        }
        assertEquals(
            UUID.fromString(voided),
            c.query("SELECT invoice_id FROM dte_import_row WHERE id = ?", voidedRow).single()["invoice_id"],
        )
    }

    @Test
    fun `TC-INT-006-04 validation`() {
        val c = company()
        val batch = c.imported(c.file(listOf(c.row(uniqueNit()))))
        val row = c.rowId(batch, 1)

        fun send(body: String) = c.accountant.post("$BATCHES/$batch/rows/$row/discard", body, mapOf("If-Match" to "\"1\""))
        send("{}").expectError(400, "VALIDATION_FAILED").also { assertEquals(setOf("reason" to "REQUIRED"), it.fieldErrors()) }
        send(
            """{"reason":"   "}""",
        ).expectError(400, "VALIDATION_FAILED").also { assertEquals(setOf("reason" to "REQUIRED"), it.fieldErrors()) }
        send("""{"reason":"${"x".repeat(501)}"}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("reason" to "TOO_LONG"), it.fieldErrors())
        }
        // The reason is one line, as every reason of the schema (the column refuses every control character).
        listOf("a\\u0007b", "a\\nb", "a\\tb", "a\\u0085b").forEach { text ->
            send("""{"reason":"$text"}""").expectError(400, "VALIDATION_FAILED").also {
                assertEquals(setOf("reason" to "INVALID_FORMAT"), it.fieldErrors())
            }
        }
        send("""{"reason":"Motivo","status":"PENDIENTE"}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("status" to "UNKNOWN_FIELD"), it.fieldErrors())
        }
        assertEquals(1L, c.rowVersion(row))
        send("""{"reason":"  Motivo con espacios  "}""").andExpect(status().isOk).also {
            assertEquals("Motivo con espacios", it.read<String>("$.discardReason"))
        }
    }

    @Test
    fun `TC-INT-006-05 stale and missing version, and two discards at once`() {
        val c = company()
        val batch = c.imported(c.file(listOf(c.row(uniqueNit()), c.row(uniqueNit()))))
        val row = c.rowId(batch, 1)
        val other = signedIn(c.tenant, READ, CREATE)
        c.discard(batch, row, version = 1, by = other).andExpect(status().isOk)
        c.discard(batch, row, version = 1).expectError(412, "VERSION_CONFLICT")
        c.discard(batch, row, version = null).expectError(428, "VERSION_REQUIRED")

        // Two discards of one row at once: one wins, the other sees the new version; never a 500.
        val second = c.rowId(batch, 2)
        val pool = Executors.newFixedThreadPool(2)
        val statuses =
            try {
                pool
                    .invokeAll(
                        listOf(
                            Callable {
                                c
                                    .discard(batch, second, version = 1)
                                    .andReturn()
                                    .response.status
                            },
                            Callable {
                                c
                                    .discard(batch, second, version = 1, by = other)
                                    .andReturn()
                                    .response.status
                            },
                        ),
                    ).map { it.get(60, TimeUnit.SECONDS) }
            } finally {
                pool.shutdown()
            }
        assertEquals(listOf(200, 412), statuses.sorted())
        assertEquals(1, auditEvents(c.tenant, "dte_import_row.discard").count { it.entityId == second })
    }

    @Test
    fun `TC-INT-006-06 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val batch = a.imported(a.file(listOf(a.row(uniqueNit()))))
        val row = a.rowId(batch, 1)
        val mine = b.imported(b.file(listOf(b.row(uniqueNit()))))
        a.discard(batch, row, version = 1, by = b.accountant).expectError(404, "RESOURCE_NOT_FOUND")
        // B's batch with A's row: not found either.
        b.discard(mine, row, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        a.discard(batch, row, version = 1, by = a.auditor).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(CREATE, it.read<String>("$.params.permission"))
        }
        a.discard("no-es-un-id", row, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(1L, a.rowVersion(row))
    }

    @Test
    fun `TC-INT-006-07 a discarded DTE is imported again (BR-INT-007, revised 2026-11-28)`() {
        val c = company()
        val supplier = c.supplier()
        val row = c.row(c.nitOf(supplier))
        val batch = c.imported(c.file(listOf(row)))
        val id = c.rowId(batch, 1)
        c.discard(batch, id).andExpect(status().isOk)
        val again =
            c
                .import(c.file(listOf(row)))
                .andExpect(status().isCreated)
                .also {
                    assertEquals(emptyList<Int>(), it.read<List<Int>>("$.import.skipped"))
                    assertEquals(1, it.read<Int>("$.rowCount"))
                }.read<String>("$.id")
        assertEquals("DESCARTADA", c.query("SELECT status FROM dte_import_row WHERE id = ?", id).single()["status"])
        // The new row is the DTE's live one: pending, analysed and recordable as any other.
        assertEquals("LISTA", c.rows(again).getValue(1)["status"])
        assertEquals("DESCARTADA", c.rows(batch).getValue(1)["status"])
    }
}
