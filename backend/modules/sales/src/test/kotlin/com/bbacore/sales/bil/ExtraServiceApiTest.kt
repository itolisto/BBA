package com.bbacore.sales.bil

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/** UC-BIL-001..003: a post's extra services, recorded, listed and cancelled (BR-BIL-007). */
class ExtraServiceApiTest : BillingTestBase() {
    private fun body(
        line: Any,
        date: String = "2026-11-10",
        hours: Any = 8_000,
        reference: String = "OS-1",
    ) = """{"contractLineId":"$line","workDate":"$date","hours":$hours,"reference":"$reference"}"""

    private fun record(
        c: BillingCompany,
        line: UUID,
        date: String = "2026-11-10",
        hours: Long = 8_000,
        reference: String = "OS-1",
    ): String =
        c.preparer
            .post(EXTRAS, body(line, date, hours, reference), BillingCompany.key())
            .andExpect(status().isCreated)
            .read("$.id")

    @Test
    fun `TC-BIL-001-02 recorded, and the key replayed`() {
        val c = company()
        val contract = c.contract(c.customer(), "CT-1")
        val post = c.post(contract, 1)
        val key = BillingCompany.key()
        val first =
            c.preparer
                .post(EXTRAS, body(post), key)
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.status").value("PENDIENTE"))
                .andExpect(jsonPath("$.hours").value(8_000))
                .andExpect(jsonPath("$.line.number").value(1))
                .andExpect(jsonPath("$.contract.reference").value("CT-1"))
                .andExpect(jsonPath("$.customer.code").exists())
                .andExpect(jsonPath("$.version").value(1))
                .body()
        assertEquals(
            first,
            c.preparer
                .post(EXTRAS, body(post), key)
                .andExpect(status().isCreated)
                .body(),
        )
        c.preparer.post(EXTRAS, body(post, hours = 9_000), key).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1L, c.query("SELECT count(*) AS n FROM billing_extra_service").single()["n"])
        assertEquals(1, auditEvents(c.tenant, "billing_extra.record").size)
    }

    @Test
    fun `TC-BIL-001-03 body and post`() {
        val c = company()
        val contract = c.contract(c.customer(), "CT-1")
        val post = c.post(contract, 1)
        val rental = c.rental(contract, 2, 1_000)
        val ended = c.post(contract, 3, validTo = LocalDate.of(2026, 11, 10))
        val fields =
            c.preparer
                .post(EXTRAS, """{"contractLineId":"x","workDate":"2025-12-31","hours":0,"reference":"","extra":1}""", BillingCompany.key())
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors()
        assertTrue(fields.map { it.first }.containsAll(listOf("contractLineId", "workDate", "hours", "reference", "extra")), "$fields")
        c.preparer
            .post(EXTRAS, body(post, hours = 24_001, reference = "R".repeat(61)), BillingCompany.key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors.length()").value(2))
        c.preparer
            .post(EXTRAS, body(rental), BillingCompany.key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("contractLineId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_ALLOWED"))
            .andExpect(jsonPath("$.fieldErrors[0].params.reason").value("NOT_POST"))
        c.preparer
            .post(EXTRAS, body(ended, date = "2026-11-11"), BillingCompany.key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].params.reason").value("NOT_IN_FORCE"))
        c.preparer.post(EXTRAS, body(ended, date = "2026-11-10"), BillingCompany.key()).andExpect(status().isCreated)
        c.preparer
            .post(EXTRAS, body(post, date = "2026-12-02"), BillingCompany.key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("workDate"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        assertEquals(1L, c.query("SELECT count(*) AS n FROM billing_extra_service").single()["n"])
    }

    /**
     * E4's other half, an extra refused on a day an `EMITIDA` pre-invoice holds, needs a sale issued by UC-BIL-010: it waits for
     * slice 21b. Here a day of a draft's period (and of a reviewed one's) is still recorded, `PENDIENTE` until a rebuild takes it.
     */
    @Test
    fun `TC-BIL-001-04 a day of a live, not emitted, period`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        record(s.c, s.postA, "2026-11-10")
        review(s.c, id)
        val extra = record(s.c, s.postA, "2026-11-11", reference = "OS-2")
        s.c.preparer
            .get(EXTRAS, "from" to "2026-11-01", "to" to "2026-11-30", "status" to "PENDIENTE")
            .andExpect(jsonPath("$.items.length()").value(2))
        bill(s.c, id).andExpect(jsonPath("$.extras.length()").value(0))
        assertEquals("PENDIENTE", s.c.query("SELECT status FROM billing_extra_service WHERE id = '$extra'").single()["status"])
    }

    @Test
    fun `TC-BIL-001-05 permission and tenancy`() {
        val a = company()
        val post = a.post(a.contract(a.customer(), "CT-1"), 1)
        a.client("sale.read", "sale.create").post(EXTRAS, body(post), BillingCompany.key()).andExpect(status().isForbidden)
        a.reader.post(EXTRAS, body(post), BillingCompany.key()).andExpect(status().isForbidden)
        val b = company()
        b.preparer
            .post(EXTRAS, body(post), BillingCompany.key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("contractLineId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
    }

    @Test
    fun `TC-BIL-002-01 filters and order`() {
        val c = company()
        val one = c.contract(c.customer(), "CT-1")
        val two = c.contract(c.customer(), "CT-2")
        val a = c.post(one, 1)
        val b = c.post(two, 1)
        val e1 = record(c, a, "2026-11-03", reference = "C")
        val e2 = record(c, a, "2026-11-05", reference = "A")
        val e3 = record(c, b, "2026-11-05", reference = "B")
        val e4 = record(c, b, "2026-11-20", reference = "D")
        val cancelled = record(c, a, "2026-11-21", reference = "E")
        c.preparer
            .post("$EXTRAS/$cancelled/cancel", """{"reason":"Registro duplicado"}""", ifMatch(1))
            .andExpect(status().isOk)
        val all = c.reader.get(EXTRAS, "from" to "2026-11-01", "to" to "2026-11-30").andExpect(status().isOk)
        val tie = listOf(e2, e3).sorted()
        assertEquals(listOf(cancelled, e4) + tie.reversed() + e1, all.read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(cancelled),
            c.reader
                .get(EXTRAS, "from" to "2026-11-01", "to" to "2026-11-30", "status" to "CANCELADO")
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(e4, e3).toSet(),
            c.reader
                .get(EXTRAS, "from" to "2026-11-01", "to" to "2026-11-30", "contractId" to two.id.toString())
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(
            listOf(e2, e3, e1, e4, cancelled),
            c.reader
                .get(EXTRAS, "from" to "2026-11-01", "to" to "2026-11-30", "sort" to "reference")
                .read<List<String>>("$.items[*].id"),
        )
        // The default range is the current month (December): none of November's.
        assertEquals(
            0,
            c.reader
                .get(EXTRAS)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-BIL-002-02 parameters, permission, tenancy`() {
        val b = company()
        record(b, b.post(b.contract(b.customer(), "CT-1"), 1))
        val a = company()
        a.reader.get(EXTRAS, "from" to "2026-13-01").expectError(400, "QUERY_PARAM_INVALID")
        a.reader.get(EXTRAS, "from" to "2025-11-01", "to" to "2026-11-03").expectError(400, "QUERY_PARAM_INVALID")
        a.reader.get(EXTRAS, "sort" to "hours").expectError(400, "SORT_FIELD_INVALID")
        a.reader.get(EXTRAS, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        a.reader.get(EXTRAS, "status" to "X").expectError(400, "QUERY_PARAM_INVALID")
        a.client("sale.read").get(EXTRAS).andExpect(status().isForbidden)
        assertEquals(
            0,
            a.reader
                .get(EXTRAS, "from" to "2026-11-01")
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-BIL-003-01 cancelled, then refused`() {
        val s = Standard()
        val pending = record(s.c, s.postA, "2026-11-20")
        val billed = record(s.c, s.postA, "2026-11-03", hours = 12_000)
        s.generate().andExpect(status().isCreated)
        s.c.preparer
            .post("$EXTRAS/$pending/cancel", """{"reason":"Registro duplicado"}""", ifMatch(1))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CANCELADO"))
            .andExpect(jsonPath("$.cancelReason").value("Registro duplicado"))
            .andExpect(jsonPath("$.version").value(2))
        s.c.preparer
            .post("$EXTRAS/$pending/cancel", """{"reason":"Registro duplicado"}""", ifMatch(2))
            .expectError(409, "BIL_EXTRA_BILLED")
            .andExpect(jsonPath("$.params.status").value("CANCELADO"))
        s.c.preparer
            .post("$EXTRAS/$billed/cancel", """{"reason":"Registro duplicado"}""", ifMatch(2))
            .expectError(409, "BIL_EXTRA_BILLED")
            .andExpect(jsonPath("$.params.status").value("FACTURADO"))
        assertEquals(1, auditEvents(s.c.tenant, "billing_extra.cancel").size)
    }

    @Test
    fun `TC-BIL-003-02 body, version, tenancy`() {
        val c = company()
        val extra = record(c, c.post(c.contract(c.customer(), "CT-1"), 1))
        val path = "$EXTRAS/$extra/cancel"
        c.preparer.post(path, """{"reason":"no"}""", ifMatch(1)).expectError(400, "VALIDATION_FAILED")
        c.preparer.post(path, "{}", ifMatch(1)).expectError(400, "VALIDATION_FAILED")
        c.preparer.post(path, """{"reason":"Registro duplicado"}""", ifMatch(0)).expectError(412, "VERSION_CONFLICT")
        c.preparer.post(path, """{"reason":"Registro duplicado"}""", emptyMap()).andExpect(status().`is`(428))
        company().preparer.post(path, """{"reason":"Registro duplicado"}""", ifMatch(1)).expectError(404, "RESOURCE_NOT_FOUND")
        c.preparer.post("$EXTRAS/x/cancel", """{"reason":"Registro duplicado"}""", ifMatch(1)).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("PENDIENTE", c.query("SELECT status FROM billing_extra_service").single()["status"])
    }
}
