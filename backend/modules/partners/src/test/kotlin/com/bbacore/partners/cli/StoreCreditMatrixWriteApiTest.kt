package com.bbacore.partners.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** UC-CLI-027, UC-CLI-028 and UC-CLI-032 (V270 build, track T-AR slice A1): a draft made, its ranges saved, a draft discarded. */
class StoreCreditMatrixWriteApiTest : StoreCreditMatrixTestBase() {
    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    @Test
    fun `TC-CLI-027-01 the first draft is V270's example`() {
        val c = Company()
        val u = c.person(*preparer)
        val answer = u.client.post(path, null, key()).andExpect(status().isCreated)
        assertEquals("BORRADOR", answer.read<String>("$.status"))
        assertEquals(1, answer.read<Int>("$.number"))
        assertNull(answer.read<Any?>("$.basedOn"))
        assertEquals(listOf(50_000, 100_000, 150_000, 200_000), answer.read<List<Int>>("$.ranges[*].ceiling"))
        assertEquals(listOf(4, 6, 6, 6), answer.read<List<Int>>("$.ranges[*].firstPurchase"))
        assertEquals(listOf(2, 3, 3, 3), answer.read<List<Int>>("$.ranges[*].secondPurchase"))
        val id = answer.read<String>("$.id")
        assertEquals("\"${c.version(id)}\"", answer.andReturn().response.getHeader("ETag"))
        assertTrue(
            answer
                .andReturn()
                .response
                .getHeader("Location")!!
                .endsWith("$path/$id"),
        )
        val event = c.events("store_credit_matrix.create").single()
        assertTrue(event.after!!.contains("\"number\": 1") && event.after!!.contains("\"rangeCount\": 4"), event.after)
        assertEquals(u.id, event.actorId)
    }

    @Test
    fun `TC-CLI-027-02 a copy of the version in force, and a number is never reused`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val first = c.inForce(u, a, ranges(Triple(75_000, 3, 2), Triple(900_000, 9, 4)))

        val copy = u.client.post(path, null, key()).andExpect(status().isCreated)
        assertEquals(2, copy.read<Int>("$.number"))
        assertEquals(1, copy.read<Int>("$.basedOn.number"))
        assertEquals(first, copy.read<String>("$.basedOn.id"))
        assertEquals(listOf(75_000, 900_000), copy.read<List<Int>>("$.ranges[*].ceiling"))
        assertEquals(listOf(3, 9), copy.read<List<Int>>("$.ranges[*].firstPurchase"))
        assertEquals(listOf(2, 4), copy.read<List<Int>>("$.ranges[*].secondPurchase"))
        c.act(u, copy.read("$.id"), "discard").ok()
        assertEquals(
            3,
            u.client
                .post(path, null, key())
                .andExpect(status().isCreated)
                .read<Int>("$.number"),
        )
    }

    @Test
    fun `TC-CLI-027-03 one version in the works at a time`() {
        val c = Company()
        val u = c.person(*preparer)
        val draft = c.draft(u)
        u.client
            .post(path, null, key())
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CLI_MATRIX_OPEN"))
            .andExpect(jsonPath("$.params.matrixId").value(draft))
        c.submitted(u, draft)
        u.client
            .post(path, null, key())
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CLI_MATRIX_OPEN"))
            .andExpect(jsonPath("$.params.matrixId").value(draft))

        val free = Company()
        val one = free.person(*preparer)
        val two = free.person(*preparer)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val answers =
                pool
                    .invokeAll(
                        listOf(
                            Callable {
                                one.client
                                    .post(path, null, key())
                                    .andReturn()
                                    .response.status
                            },
                            Callable {
                                two.client
                                    .post(path, null, key())
                                    .andReturn()
                                    .response.status
                            },
                        ),
                    ).map { it.get() }
            assertEquals(listOf(201, 409), answers.sorted())
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `TC-CLI-027-04 idempotency, permission and tenant`() {
        val c = Company()
        val u = c.person(*preparer)
        val sameKey = mapOf("Idempotency-Key" to UUID.randomUUID().toString())
        val first = u.client.post(path, null, sameKey).andExpect(status().isCreated)
        val again = u.client.post(path, null, sameKey).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(1, c.events("store_credit_matrix.create").size)
        u.client
            .post(path, null)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        c
            .person(
                "store_credit.read",
            ).client
            .post(path, null, key())
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
        val b = Company()
        assertEquals(
            1,
            b
                .person(*preparer)
                .client
                .post(path, null, key())
                .andExpect(status().isCreated)
                .read<Int>("$.number"),
        )
    }

    // ---- UC-CLI-028 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-CLI-028-01 save the whole set`() {
        val c = Company()
        val u = c.person(*preparer)
        val id = c.draft(u)
        val before = c.version(id)
        val answer = c.put(u, id, ranges(Triple(60_000, 4, 2), Triple(100_000, 6, 3), Triple(180_000, 8, 4))).ok()
        assertEquals(listOf(1, 2, 3), answer.read<List<Int>>("$.ranges[*].rowNo"))
        assertEquals(listOf(60_000, 100_000, 180_000), answer.read<List<Int>>("$.ranges[*].ceiling"))
        assertEquals(before + 1, answer.read<Number>("$.version").toLong())
        assertEquals("\"${before + 1}\"", answer.andReturn().response.getHeader("ETag"))
        assertEquals(listOf(60_000L, 100_000L, 180_000L), c.rangeRows(id).map { (it["ceiling"] as Number).toLong() })
        val event = c.events("store_credit_matrix.update").single()
        val after = event.after!!
        assertTrue(after.contains("\"added\": 0") && after.contains("\"changed\": 2") && after.contains("\"removed\": 1"), after)
        assertEquals(u.id, event.actorId)
    }

    @Test
    fun `TC-CLI-028-02 ranges refused, and the boundary set saved`() {
        val c = Company()
        val u = c.person(*preparer)
        val id = c.draft(u)
        val saved = c.rangeRows(id)

        fun refused(
            body: String,
            row: Int,
            reason: String,
        ) {
            c
                .put(u, id, body)
                .andExpect(status().isUnprocessableContent)
                .andExpect(jsonPath("$.code").value("CLI_MATRIX_RANGES_INVALID"))
                .andExpect(jsonPath("$.params.row").value(row))
                .andExpect(jsonPath("$.params.reason").value(reason))
        }
        refused("{\"ranges\":[]}", 0, "EMPTY")
        refused(ranges(Triple(0, 4, 2)), 1, "CEILING")
        refused(ranges(Triple(1_000_000_000_001, 4, 2)), 1, "CEILING")
        refused(ranges(Triple(100, 4, 2), Triple(100, 4, 2)), 2, "CEILING")
        refused(ranges(Triple(100, 4, 2), Triple(50, 4, 2)), 2, "CEILING")
        refused(ranges(Triple(100, 0, 2)), 1, "INSTALMENTS")
        refused(ranges(Triple(100, 121, 2)), 1, "INSTALMENTS")
        refused(ranges(Triple(100, 4, 0)), 1, "INSTALMENTS")
        refused(ranges(Triple(100, 4, 121)), 1, "INSTALMENTS")
        refused(ranges(Triple(100, 4, 2), Triple(0, 0, 2)), 2, "CEILING")
        assertEquals(saved, c.rangeRows(id), "nothing is written on a refusal")
        val thirty = (1..30).map { Triple(it * 100L, 1, 120) }.toTypedArray()
        assertEquals(
            30,
            c
                .put(u, id, ranges(*thirty))
                .ok()
                .read<List<Any>>("$.ranges")
                .size,
        )
        c.put(u, id, ranges(Triple(1, 1, 1), Triple(1_000_000_000_000, 120, 120))).ok()
    }

    @Test
    fun `TC-CLI-028-03 the body's shape`() {
        val c = Company()
        val u = c.person(*preparer)
        val id = c.draft(u)

        fun invalid(
            body: String,
            field: String,
            code: String,
        ) = c
            .put(u, id, body)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.fieldErrors[0].field").value(field))
            .andExpect(jsonPath("$.fieldErrors[0].code").value(code))
        invalid(ranges(*(1..31).map { Triple(it * 100L, 1, 1) }.toTypedArray()), "ranges", "TOO_LONG")
        invalid("{\"ranges\":[{\"ceiling\":\"x\",\"firstPurchase\":1,\"secondPurchase\":1}]}", "ranges[0].ceiling", "INVALID_FORMAT")
        invalid("{\"ranges\":[{\"ceiling\":1.5,\"firstPurchase\":1,\"secondPurchase\":1}]}", "ranges[0].ceiling", "INVALID_FORMAT")
        invalid("{\"ranges\":[{\"firstPurchase\":1,\"secondPurchase\":1}]}", "ranges[0].ceiling", "REQUIRED")
        invalid("{}", "ranges", "REQUIRED")
        invalid("{\"ranges\":[],\"extra\":1}", "extra", "UNKNOWN_FIELD")
    }

    @Test
    fun `TC-CLI-028-04 who changes the ranges, and when`() {
        val c = Company()
        val u = c.person(*preparer)
        val v = c.person(*preparer)
        val a = c.person(*approver)
        val id = c.draft(u)
        val body = ranges(Triple(100, 4, 2))

        c.put(v, id, body).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("CLI_MATRIX_NOT_DRAFT_CREATOR"))
        c.put(c.person("store_credit.read"), id, body).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
        c.submitted(u, id)
        c
            .put(u, id, body)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CLI_MATRIX_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("EN_APROBACION"))
        c.act(a, id, "approve").ok()
        c.put(u, id, body).andExpect(status().isConflict).andExpect(jsonPath("$.params.status").value("APROBADA"))
    }

    @Test
    fun `TC-CLI-028-05 concurrency and tenant`() {
        val c = Company()
        val u = c.person(*preparer)
        val id = c.draft(u)
        val body = ranges(Triple(100, 4, 2))
        u.client.put("$path/$id/ranges", body, "\"99\"").andExpect(status().isPreconditionFailed)
        u.client.put("$path/$id/ranges", body).andExpect(status().isPreconditionRequired)
        Company()
            .person(*preparer)
            .client
            .put("$path/$id/ranges", body, "\"1\"")
            .andExpect(status().isNotFound)
    }

    // ---- UC-CLI-032 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-CLI-032-01 the discard`() {
        val c = Company()
        val u = c.person(*preparer)
        val v = c.person(*preparer)
        val w = c.person(*approver)
        val first = c.draft(u)

        val answer = c.act(u, first, "discard").ok()
        assertEquals("DESCARTADA", answer.read<String>("$.status"))
        assertEquals(u.id.toString(), answer.read<String>("$.discardedBy.id"))
        assertNotNull(answer.read<Any?>("$.discardedAt"))
        val event = c.events("store_credit_matrix.discard").single()
        assertTrue(event.before!!.contains("\"number\": 1"), event.before)
        val second = c.draft(u)
        c.act(v, second, "discard").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("CLI_MATRIX_NOT_DRAFT_CREATOR"))
        assertEquals("DESCARTADA", c.act(w, second, "discard").ok().read<String>("$.status"))
        assertEquals(w.id.toString(), c.row(second, "discarded_by")["discarded_by"].toString())
    }

    @Test
    fun `TC-CLI-032-02 refusals, concurrency and tenant`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val approved = c.inForce(u, a)
        val inApproval = c.submitted(u, c.draft(u))

        c
            .act(u, inApproval, "discard")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CLI_MATRIX_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("EN_APROBACION"))
        c.act(u, approved, "discard").andExpect(status().isConflict).andExpect(jsonPath("$.params.status").value("APROBADA"))
        c
            .act(
                c.person("store_credit.read"),
                inApproval,
                "discard",
            ).andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
        c.act(u, inApproval, "discard", version = 99).andExpect(status().isPreconditionFailed)
        c.act(u, inApproval, "discard", version = null).andExpect(status().isPreconditionRequired)
        Company()
            .person(
                *preparer,
            ).client
            .post("$path/$inApproval/discard", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isNotFound)
    }
}
