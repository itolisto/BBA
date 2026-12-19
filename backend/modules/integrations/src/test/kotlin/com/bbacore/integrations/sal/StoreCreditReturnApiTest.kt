package com.bbacore.integrations.sal

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-SAL-055 (V270 build, track T-AR slice A2; BR-SAL-047, BR-SAL-048): RR.HH.'s return, its replacement, the invoices that changed
 * since sending, the batch's state, the versions, the body, the permission, the company and two returns at once (B-030). Every associate
 * is invented.
 */
class StoreCreditReturnApiTest : StoreCreditBatchFixture() {
    private val action = "store_credit_batch.return"

    private fun SalesCompany.returnRows(batch: String): Map<UUID, Pair<Long, Long>> =
        query("SELECT customer_id, groceries, souvenirs FROM store_credit_return_row WHERE batch_id = ?::uuid", batch)
            .associate { it["customer_id"] as UUID to (it["groceries"].long() to it["souvenirs"].long()) }

    @Test
    fun `TC-SAL-055-02 a second return replaces the first, and each load is audited`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c
            .load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0)))
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
        assertEquals(mapOf(f.one to (100_000L to 10_000L), f.two to (20_000L to 0L)), c.returnRows(batch))

        // A row with 0 in both groups is accepted and stored as no row; the associate not listed returned nothing.
        c
            .load(batch, rows(Triple("DEMO-T001", 5, 0), Triple("DEMO-T002", 0, 0)))
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"3\""))
            .andExpect(jsonPath("$.returnTotal").value(5))
            .andExpect(jsonPath("$.associates[0].shortfall").value(109_995))
            .andExpect(jsonPath("$.associates[1].returnedGroceries").value(null as Long?))
            .andExpect(jsonPath("$.associates[1].shortfall").value(20_000))
        assertEquals(mapOf(f.one to (5L to 0L)), c.returnRows(batch))
        assertEquals(3L, c.batchVersion(batch))

        // A return with no row replaces the others with nothing.
        c.load(batch, """{"rows":[]}""").andExpect(status().isOk).andExpect(jsonPath("$.returnTotal").value(null as Long?))
        assertEquals(emptyMap<UUID, Pair<Long, Long>>(), c.returnRows(batch))
        assertEquals(4L, c.batchVersion(batch))

        // One audit event per load, with the month, the rows stored and the total; nothing of the replaced rows.
        val events = auditEvents(c.tenant, action)
        assertEquals(3, events.size)
        assertTrue(events.all { it.entityType == "STORE_CREDIT_BATCH" && it.entityId == UUID.fromString(batch) })
        val after = events.map { JsonPath.parse(it.after) }
        assertEquals(listOf(2, 1, 0), after.map { it.read<Int>("$.rows") })
        assertEquals(listOf(130_000, 5, 0), after.map { it.read<Int>("$.total") })
        assertTrue(after.all { it.read<String>("$.month") == c.month() })
    }

    @Test
    fun `TC-SAL-055-04 an invoice voided, or held again, since the batch was sent refuses the return`() {
        // A sale voided after the emission, though the return does not allocate to it.
        val voided = twoYears()
        val sold = clock.instant()
        val f = Fixture(voided)
        val moved = clock.instant()
        val batch = voided.emit()
        voided.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000))).andExpect(status().isOk)
        // A sale is voided only within the month of its date (SAL_VOID_WINDOW_CLOSED): the clock goes back for the void.
        clock.setTo(sold)
        val version = voided.query("SELECT version FROM sale WHERE id = ?::uuid", f.saleTwo).single()["version"].long()
        voided.void(f.saleTwo, version = version, by = signedIn(voided.tenant, SALE_READ, SALE_VOID)).andExpect(status().isOk)
        clock.setTo(moved)
        val number = voided.query("SELECT number FROM sale WHERE id = ?::uuid", f.saleTwo).single()["number"]
        voided
            .load(batch, rows(Triple("DEMO-T001", 1, 0)))
            .expectError(409, "SAL_STORE_CREDIT_INVOICE_CHANGED")
            .andExpect(jsonPath("$.params.sale").value(number))
        // Nothing is replaced: the earlier return and the version stand.
        assertEquals(mapOf(f.one to (100_000L to 10_000L)), voided.returnRows(batch))
        assertEquals(2L, voided.batchVersion(batch))
        // The preview does not list a voided sale.
        voided.preview().andExpect(jsonPath("$.holds.length()").value(0))

        // An ordinary receipt on the second associate's sale holds it again: refused though the return lists the first associate only.
        val held = twoYears()
        val g = Fixture(held)
        val other = held.emit()
        held.ordinaryReceipt(g.saleTwo, g.two, 1_000)
        val heldNumber = held.query("SELECT number FROM sale WHERE id = ?::uuid", g.saleTwo).single()["number"]
        held
            .load(other, rows(Triple("DEMO-T001", 100_000, 10_000)))
            .expectError(409, "SAL_STORE_CREDIT_INVOICE_CHANGED")
            .andExpect(jsonPath("$.params.sale").value(heldNumber))
        assertEquals(emptyMap<UUID, Pair<Long, Long>>(), held.returnRows(other))
        assertEquals(1L, held.batchVersion(other))
    }

    @Test
    fun `TC-SAL-055-05 an applied batch takes no return, whatever the version`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c.settle(batch)
        val version = c.batchVersion(batch)
        val sent = rows(Triple("DEMO-T001", 1, 0))
        // E5 answers before the version is compared.
        c
            .load(
                batch,
                sent,
                version = 99,
            ).expectError(409, "SAL_STORE_CREDIT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("APLICADA"))
        c.load(batch, sent, version = version).expectError(409, "SAL_STORE_CREDIT_STATUS_INVALID")
        assertEquals(mapOf(f.one to (100_000L to 10_000L), f.two to (20_000L to 0L)), c.returnRows(batch))
        assertEquals(version, c.batchVersion(batch))
        assertEquals(1, auditEvents(c.tenant, action).size)
    }

    @Test
    fun `TC-SAL-055-06 the version of the batch guards the return, and the batch is always on`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        val body = rows(Triple("DEMO-T001", 100_000, 10_000))
        c.load(batch, body, version = 99).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        c.preparer().put("$batches/$batch/return", body).expectError(428, "VERSION_REQUIRED")
        assertEquals(emptyMap<UUID, Pair<Long, Long>>(), c.returnRows(batch))
        val first = c.load(batch, body, version = 1).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertFalse(first.body().contains("SAL_STORE_CREDIT_BATCH_OFF"))
        // A repeat of the same file with the old version: another person loaded one meanwhile.
        c
            .load(batch, rows(Triple("DEMO-T002", 20_000, 0)), version = 1)
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))
        assertEquals(mapOf(f.one to (100_000L to 10_000L)), c.returnRows(batch))
    }

    @Test
    fun `TC-SAL-055-07 the body, the permission, the company and the audit of a return`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        val path = "$batches/$batch/return"
        val row = """{"sap":"DEMO-T001","groceries":1,"souvenirs":0}"""
        val bodies =
            listOf(
                "{}",
                """{"rows":"x"}""",
                """{"rows":[1]}""",
                """{"rows":[{"groceries":1}]}""",
                """{"rows":[{"sap":"DEMO-T001","groceries":"5"}]}""",
                """{"rows":[{"sap":"DEMO-T001","groceries":1.5}]}""",
                """{"rows":[{"sap":"DEMO-T001","x":1}]}""",
                """{"rows":[$row],"x":1}""",
                """{"rows":[${List(5001) { """{"sap":"S$it","groceries":0,"souvenirs":0}""" }.joinToString(",")}]}""",
            )
        for (body in bodies) c.preparer().put(path, body, "\"1\"").expectError(400, "VALIDATION_FAILED")
        // A body that is not JSON is the platform's own answer.
        c.preparer().put(path, "not json", "\"1\"").expectError(400, "MALFORMED_REQUEST")
        assertEquals(1L, c.batchVersion(batch))
        assertEquals(0, auditEvents(c.tenant, action).size)

        c.preparer().put(path, rows(Triple("DEMO-T001", 1, 0)), "\"1\"").andExpect(status().isOk)
        c
            .applier()
            .put(path, rows(Triple("DEMO-T001", 1, 0)), "\"2\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("store_credit.prepare"))
        client().put(path, rows(Triple("DEMO-T001", 1, 0)), "\"2\"").expectError(401, "AUTH_UNAUTHENTICATED")
        val other = twoYears()
        other.preparer().put(path, rows(Triple("DEMO-T001", 1, 0)), "\"2\"").expectError(404, "RESOURCE_NOT_FOUND")
        c
            .preparer()
            .put(
                "$batches/${UUID.randomUUID()}/return",
                rows(Triple("DEMO-T001", 1, 0)),
                "\"1\"",
            ).expectError(404, "RESOURCE_NOT_FOUND")
        c.preparer().put("$batches/not-a-uuid/return", rows(Triple("DEMO-T001", 1, 0)), "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(2L, c.batchVersion(batch))
        val events = auditEvents(c.tenant, action)
        assertEquals(1, events.size)
        assertEquals("USER", events.single().actorType)
        assertEquals(1, JsonPath.parse(events.single().after).read<Int>("$.rows"))
        assertEquals(1, JsonPath.parse(events.single().after).read<Int>("$.total"))
        assertEquals(0, auditEvents(other.tenant, action).size)
    }

    @Test
    fun `TC-SAL-055-08 two returns at once leave one`() {
        repeat(2) {
            val c = twoYears()
            val f = Fixture(c)
            val batch = c.emit()
            val first = c.preparer()
            val second = c.preparer()
            val version = c.batchVersion(batch)
            val a = rows(Triple("DEMO-T001", 100_000, 10_000))
            val b = rows(Triple("DEMO-T002", 20_000, 0))
            val answers =
                desk(c).concurrently(
                    { first.put("$batches/$batch/return", a, "\"$version\"") },
                    { second.put("$batches/$batch/return", b, "\"$version\"") },
                )
            val codes = answers.map { it.httpStatus() }
            assertEquals(listOf(200, 412), codes.sorted(), answers.joinToString { it.body() })
            val winner = if (codes[0] == 200) mapOf(f.one to (100_000L to 10_000L)) else mapOf(f.two to (20_000L to 0L))
            assertEquals(winner, c.returnRows(batch))
            assertEquals(version + 1, c.batchVersion(batch))
            assertEquals(1, auditEvents(c.tenant, action).size)
        }
    }
}
