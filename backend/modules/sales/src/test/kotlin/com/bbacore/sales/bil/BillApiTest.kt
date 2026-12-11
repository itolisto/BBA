package com.bbacore.sales.bil

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * UC-BIL-006..009, UC-BIL-011 and UC-BIL-013: a pre-invoice read, corrected, rebuilt, reviewed and discarded (BR-BIL-004, BR-BIL-006,
 * BR-BIL-007, BR-BIL-009). An `EMITIDA` pre-invoice needs a sale issued by UC-BIL-010 (slice 21b): its sub-cases wait for it.
 */
class BillApiTest : BillingTestBase() {
    private fun lineA(hours: Long) = """{"lines":[{"lineNo":1,"billableHours":$hours,"reason":"Horas no prestadas"}]}"""

    @Test
    fun `TC-BIL-013-01 filters and order`() {
        val s = Standard()
        val first = s.generate().andExpect(status().isCreated).billId()
        val two = s.c.contract(s.customer, "CT-0")
        s.c.rental(two, 1, 1_000)
        val other = s.c.customer()
        val three = s.c.contract(other, "CT-5")
        s.c.rental(three, 1, 1_000)
        val batch2 = s.generate(contracts = listOf(two.id, three.id)).andExpect(status().isCreated)
        val (b0, b5) = batch2.billId(0) to batch2.billId(1)
        s.c.validated("Q2", "2026-11")
        val q2 = s.generate(half = "Q2", contracts = listOf(s.contract.id)).andExpect(status().isCreated).billId()
        review(s.c, first)
        s.c.preparer
            .post("$BILLS/$b5/discard", """{"reason":"Horas mal cargadas"}""", ifMatch(1))
            .andExpect(status().isOk)
        // Period end descending, then the contract's reference: CT-0 before CT-1 before CT-5 on the 15th.
        assertEquals(
            listOf(q2, b0, first, b5),
            s.c.reader
                .get(BILLS)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id"),
        )
        val batchId = batch2.read<String>("$.batch.id")
        assertEquals(
            listOf(b0, b5),
            s.c.reader
                .get(BILLS, "batchId" to batchId)
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(q2, b0, first),
            s.c.reader
                .get(BILLS, "status" to "BORRADOR", "status" to "REVISADA")
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(b5),
            s.c.reader
                .get(BILLS, "customerId" to other.id.toString())
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(q2, first),
            s.c.reader
                .get(BILLS, "contractId" to s.contract.id.toString())
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(b0, first, b5),
            s.c.reader
                .get(BILLS, "from" to "2026-11-01", "to" to "2026-11-15")
                .read<List<String>>("$.items[*].id"),
        )
        val list =
            s.c.reader
                .get(BILLS, "sort" to "total")
                .read<List<Int>>("$.items[*].total")
        assertEquals(list.sorted(), list)
        // A list row carries neither its lines nor its extras.
        s.c.reader
            .get(BILLS)
            .andExpect(jsonPath("$.items[0].lines").doesNotExist())
            .andExpect(jsonPath("$.items[0].sale").isEmpty)
    }

    @Test
    fun `TC-BIL-013-02 parameters, permission, tenancy`() {
        val b = Standard()
        b.generate().andExpect(status().isCreated)
        val a = company()
        a.reader.get(BILLS, "status" to "X").expectError(400, "QUERY_PARAM_INVALID")
        a.reader.get(BILLS, "sort" to "customer").expectError(400, "SORT_FIELD_INVALID")
        a.reader.get(BILLS, "batchId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        a.reader.get(BILLS, "from" to "2025-01-01", "to" to "2026-11-30").expectError(400, "QUERY_PARAM_INVALID")
        a.client("sale.read").get(BILLS).andExpect(status().isForbidden)
        assertEquals(
            0,
            a.reader
                .get(BILLS)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-BIL-006-01 lines and what moved`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        val before = bill(s.c, id)
        assertEquals(10_257, before.read<Int>("$.lines[0].rateNow"))
        assertEquals(10_257, before.read<Int>("$.lines[0].rate"))
        assertEquals(190_000, before.read<Int>("$.lines[0].verifiedHoursNow"))
        assertTrue(before.read<Int>("$.lines[0].reliefHours") <= before.read<Int>("$.lines[0].verifiedHours"))
        assertEquals(s.c.idOf(s.c.preparer).toString(), before.read<String>("$.generatedBy.id"))
        s.c.rate(s.postA, LocalDate.of(2026, 11, 10), 11_000)
        val after = bill(s.c, id)
        assertEquals(10_257, after.read<Int>("$.lines[0].rate"))
        assertEquals(11_000, after.read<Int>("$.lines[0].rateNow"))
        assertEquals(before.read<Int>("$.total"), after.read<Int>("$.total"))
        assertEquals("\"1\"", after.andReturn().response.getHeader("ETag"))
    }

    @Test
    fun `TC-BIL-006-02 tenancy and permission`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        company().reader.get("$BILLS/$id").expectError(404, "RESOURCE_NOT_FOUND")
        s.c.reader
            .get("$BILLS/x")
            .expectError(404, "RESOURCE_NOT_FOUND")
        s.c
            .client("sale.read")
            .get("$BILLS/$id")
            .andExpect(status().isForbidden)
    }

    @Test
    fun `TC-BIL-007-01 corrected, and a reviewed one back to draft`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        review(s.c, id).andExpect(jsonPath("$.results[0].status").value("REVISADA"))
        s.c.preparer
            .patch(
                "$BILLS/$id",
                """{"lines":[{"lineNo":1,"billableHours":170000,"reason":"Horas no prestadas"}],"invoiceDate":"2026-11-14"}""",
                "\"2\"",
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
            .andExpect(jsonPath("$.reviewedBy").isEmpty)
            .andExpect(jsonPath("$.invoiceDate").value("2026-11-14"))
            .andExpect(jsonPath("$.lines[0].billableHours").value(170_000))
            .andExpect(jsonPath("$.lines[0].amount").value(1_743_690))
            .andExpect(jsonPath("$.lines[0].correctionReason").value("Horas no prestadas"))
            .andExpect(jsonPath("$.total").value(1_743_690 + 1_538_550 + 90_000))
            .andExpect(jsonPath("$.version").value(3))
            .andExpect(jsonPath("$.changedBy[0].id").value(s.c.idOf(s.c.preparer).toString()))
        val line = bill(s.c, id)
        assertEquals(1_743_690, line.read<Int>("$.lines[0].base") + line.read<Int>("$.lines[0].vat"))
        val event = auditEvents(s.c.tenant, "billing_bill.correct").single()
        assertTrue(event.after.toString().contains("170000"), event.after.toString())
        // The description alone, by merge patch.
        s.c.preparer
            .patch("$BILLS/$id", """{"description":"Servicios de noviembre"}""", "\"3\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.description").value("Servicios de noviembre"))
            .andExpect(jsonPath("$.lines[0].billableHours").value(170_000))
    }

    @Test
    fun `TC-BIL-007-02 bounds`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        val path = "$BILLS/$id"
        s.c.preparer
            .patch(path, lineA(181_000), "\"1\"")
            .expectError(422, "BIL_HOURS_ABOVE_VERIFIED")
            .andExpect(jsonPath("$.params.max").value(180_000))
            .andExpect(jsonPath("$.params.line").value(1))
        // Post B, 150 h verified of 180 contracted: its bound is the verified.
        s.c.preparer
            .patch(path, """{"lines":[{"lineNo":2,"billableHours":151000,"reason":"Horas no prestadas"}]}""", "\"1\"")
            .expectError(422, "BIL_HOURS_ABOVE_VERIFIED")
            .andExpect(jsonPath("$.params.max").value(150_000))
        s.c.preparer
            .patch(path, lineA(-1), "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
        s.c.preparer
            .patch(path, """{"lines":[{"lineNo":1,"billableHours":170000}]}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
        s.c.preparer
            .patch(path, """{"invoiceDate":"2026-12-01"}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("invoiceDate"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        s.c.preparer
            .patch(path, """{"lines":[{"lineNo":3,"billableHours":1000,"reason":"Una unidad menos"}]}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("lines[0].billableHours"))
        s.c.preparer
            .patch(path, """{"lines":[{"lineNo":9,"billableHours":1000,"reason":"Una unidad menos"}]}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("lines[0].lineNo"))
        s.c.preparer
            .patch(path, "{}", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
        s.c.preparer
            .patch(path, """{"description":null}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
        assertEquals(1, version(s.c, id))
        assertEquals(0, auditEvents(s.c.tenant, "billing_bill.correct").size)
    }

    @Test
    fun `TC-BIL-007-05 nothing billed twice`() {
        val s = Standard()
        s.c.preparer
            .post(
                EXTRAS,
                """{"contractLineId":"${s.postA}","workDate":"2026-11-04","hours":12000,"reference":"OS-1"}""",
                BillingCompany.key(),
            ).andExpect(status().isCreated)
        val id = s.generate().andExpect(status().isCreated).billId()
        s.c.preparer
            .patch("$BILLS/$id", lineA(190_000), "\"1\"")
            .expectError(422, "BIL_HOURS_ABOVE_VERIFIED")
            .andExpect(jsonPath("$.params.max").value(180_000))
        val bill = bill(s.c, id)
        assertEquals(1, bill.read<Int>("$.version"))
        assertEquals(180_000, bill.read<Int>("$.lines[0].billableHours"))
        assertEquals("ADICIONAL", bill.read<String>("$.lines[3].kind"))
        assertEquals(10_000, bill.read<Int>("$.lines[3].billableHours"))
        // The owner neither: the database bounds a post by the lesser of its verified and contracted hours too.
        assertEquals(
            "23514",
            s.c.refused(
                // The total moved with the line, so only the line's bound can refuse it.
                "UPDATE billing_bill SET total = total + 102570, changed_by = changed_by || updated_by, version = version + 1 " +
                    "WHERE id = '$id'",
                "UPDATE billing_bill_line SET billable_hours = 190000, amount = 1948830, base = 1740027, vat = 208803, " +
                    "correction_reason = 'Horas sobre el contrato' WHERE bill_id = '$id' AND line_no = 1",
            ),
        )
    }

    @Test
    fun `TC-BIL-007-03 status, version, tenancy`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        s.c.preparer
            .patch("$BILLS/$id", lineA(170_000), "\"1\"")
            .andExpect(status().isOk)
        s.c.preparer
            .patch("$BILLS/$id", lineA(160_000), "\"1\"")
            .expectError(412, "VERSION_CONFLICT")
        s.c.preparer
            .patch("$BILLS/$id", lineA(160_000), null)
            .andExpect(status().`is`(428))
        company().preparer.patch("$BILLS/$id", lineA(160_000), "\"2\"").expectError(404, "RESOURCE_NOT_FOUND")
        s.c.reviewer
            .patch("$BILLS/$id", lineA(160_000), "\"2\"")
            .andExpect(status().isForbidden)
        s.c.preparer
            .post("$BILLS/$id/discard", """{"reason":"Horas mal cargadas"}""", ifMatch(2))
            .andExpect(status().isOk)
        s.c.preparer
            .patch("$BILLS/$id", lineA(160_000), "\"3\"")
            .expectError(409, "BIL_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("DESCARTADA"))
    }

    @Test
    fun `TC-BIL-008-01 rebuilt from the new rate and extras`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        s.c.preparer
            .patch("$BILLS/$id", lineA(170_000), "\"1\"")
            .andExpect(status().isOk)
        review(s.c, id)
        s.c.rate(s.postA, LocalDate.of(2026, 11, 10), 11_000)
        val extra =
            s.c.preparer
                .post(
                    EXTRAS,
                    """{"contractLineId":"${s.postA}","workDate":"2026-11-12","hours":12000,"reference":"OS-9"}""",
                    BillingCompany.key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val rebuilder = s.c.client(BilPermissions.READ, BilPermissions.PREPARE)
        val rebuilt =
            rebuilder
                .post("$BILLS/$id/rebuild", null, ifMatch(3))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("BORRADOR"))
                .andExpect(jsonPath("$.reviewedBy").isEmpty)
                .andExpect(jsonPath("$.lines[0].rate").value(11_000))
                .andExpect(jsonPath("$.lines[0].billableHours").value(180_000))
                .andExpect(jsonPath("$.lines[0].correctionReason").isEmpty)
                .andExpect(jsonPath("$.lines[3].kind").value("ADICIONAL"))
                .andExpect(jsonPath("$.lines[3].billableHours").value(10_000))
                .andExpect(jsonPath("$.extras[0].id").value(extra))
                .andExpect(jsonPath("$.extras[0].status").value("FACTURADO"))
                .andExpect(jsonPath("$.version").value(4))
        assertTrue(rebuilt.read<List<String>>("$.changedBy[*].id").contains(s.c.idOf(rebuilder).toString()))
        assertEquals(1, auditEvents(s.c.tenant, "billing_bill.rebuild").size)
        // Rebuilt again: its extras given back and taken again.
        rebuilder.post("$BILLS/$id/rebuild", null, ifMatch(4)).andExpect(status().isOk).andExpect(jsonPath("$.extras.length()").value(1))
    }

    @Test
    fun `TC-BIL-008-02 status, version, tenancy`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        s.c.preparer
            .post("$BILLS/$id/rebuild", null, ifMatch(2))
            .expectError(412, "VERSION_CONFLICT")
        s.c.preparer
            .post("$BILLS/$id/rebuild", null, emptyMap())
            .andExpect(status().`is`(428))
        company().preparer.post("$BILLS/$id/rebuild", null, ifMatch(1)).expectError(404, "RESOURCE_NOT_FOUND")
        s.c.preparer
            .post("$BILLS/$id/discard", """{"reason":"Horas mal cargadas"}""", ifMatch(1))
            .andExpect(status().isOk)
        s.c.preparer
            .post("$BILLS/$id/rebuild", null, ifMatch(2))
            .expectError(409, "BIL_STATUS_INVALID")
    }

    @Test
    fun `TC-BIL-009-02 each on its own`() {
        val c = company()
        val both = c.client(BilPermissions.READ, BilPermissions.PREPARE, BilPermissions.REVIEW)
        val customer = c.customer()
        val contracts = (1..4).map { c.contract(customer, "CT-$it").also { k -> c.rental(k, 1, 1_000) } }
        val fine = generate(c, contracts = listOf(contracts[0].id)).andExpect(status().isCreated).billId()
        val own = generate(c, contracts = listOf(contracts[1].id), by = both).andExpect(status().isCreated).billId()
        val changed = generate(c, contracts = listOf(contracts[2].id)).andExpect(status().isCreated).billId()
        both.patch("$BILLS/$changed", """{"description":"Servicios de noviembre"}""", "\"1\"").andExpect(status().isOk)
        val stale = generate(c, contracts = listOf(contracts[3].id)).andExpect(status().isCreated).billId()
        c.preparer.patch("$BILLS/$stale", """{"description":"Servicios de noviembre"}""", "\"1\"").andExpect(status().isOk)
        val body =
            """{"bills":[{"id":"$fine","version":1},{"id":"$own","version":1},{"id":"$changed","version":2},""" +
                """{"id":"$stale","version":1}]}"""
        val answer = both.post("$BILLS/review", body, emptyMap()).andExpect(status().isOk)
        assertEquals(listOf(fine, own, changed, stale), answer.read<List<String>>("$.results[*].id"))
        assertEquals("REVISADA", answer.read<String>("$.results[0].status"))
        assertEquals(2, answer.read<Int>("$.results[0].version"))
        assertEquals(
            listOf("BIL_REVIEWER_IS_AUTHOR", "BIL_REVIEWER_IS_AUTHOR", "VERSION_CONFLICT"),
            answer.read<List<String>>("$.results[1:4].error.code"),
        )
        assertEquals(2, answer.read<Int>("$.results[3].error.params.current"))
        both
            .post("$BILLS/review", """{"bills":[{"id":"$fine","version":2}]}""", emptyMap())
            .andExpect(jsonPath("$.results[0].error.code").value("BIL_STATUS_INVALID"))
            .andExpect(jsonPath("$.results[0].error.params.status").value("REVISADA"))
        assertEquals(1, auditEvents(c.tenant, "billing_bill.review").size)
        bill(c, fine).andExpect(jsonPath("$.reviewedBy.id").value(c.idOf(both).toString()))
    }

    @Test
    fun `TC-BIL-009-03 the database refuses the author`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        val generator = s.c.idOf(s.c.preparer)
        val other = UUID.randomUUID()
        // As the owner role: the generator as reviewer, a corrector as reviewer, a draft with a reviewer.
        assertEquals(
            "23514",
            s.c.refused(
                "UPDATE billing_bill SET status = 'REVISADA', reviewed_by = '$generator', reviewed_at = now(), " +
                    "updated_by = '$generator', " +
                    "version = version + 1 WHERE id = '$id'",
            ),
        )
        val corrector = s.c.client(BilPermissions.READ, BilPermissions.PREPARE)
        corrector
            .patch("$BILLS/$id", lineA(170_000), "\"1\"")
            .andExpect(status().isOk)
        val correctorId = s.c.idOf(corrector)
        assertEquals(
            "23514",
            s.c.refused(
                "UPDATE billing_bill SET status = 'REVISADA', reviewed_by = '$correctorId', reviewed_at = now(), " +
                    "updated_by = '$correctorId', " +
                    "version = version + 1 WHERE id = '$id'",
            ),
        )
        assertEquals(
            "23514",
            s.c.refused("UPDATE billing_bill SET reviewed_by = '$other', reviewed_at = now(), version = version + 1 WHERE id = '$id'"),
        )
        // A line changed without its pre-invoice's own update, and a pre-invoice's delete.
        assertEquals("23514", s.c.refused("UPDATE billing_bill_line SET correction_reason = 'Sin cambio de horas' WHERE bill_id = '$id'"))
        assertEquals("23514", s.c.refused("DELETE FROM billing_bill WHERE id = '$id'"))
        // A total that is not its lines' sum, at commit.
        assertEquals(
            "23514",
            s.c.refused(
                "UPDATE billing_bill SET total = total + 1, changed_by = changed_by || updated_by, version = version + 1 WHERE id = '$id'",
            ),
        )
        // A reviewer who is neither: passes.
        assertNull(
            s.c.refused(
                "UPDATE billing_bill SET status = 'REVISADA', reviewed_by = '$other', reviewed_at = now(), updated_by = '$other', " +
                    "version = version + 1 WHERE id = '$id'",
            ),
        )
    }

    @Test
    fun `TC-BIL-009-04 body, permission, tenancy`() {
        val b = Standard()
        val foreign = b.generate().andExpect(status().isCreated).billId()
        val a = company()
        val many = (1..101).joinToString(",", "[", "]") { """{"id":"${UUID.randomUUID()}","version":1}""" }
        a.reviewer.post("$BILLS/review", """{"bills":$many}""", emptyMap()).expectError(400, "VALIDATION_FAILED")
        a.reviewer.post("$BILLS/review", """{"bills":[]}""", emptyMap()).expectError(400, "VALIDATION_FAILED")
        val id = UUID.randomUUID()
        a.reviewer
            .post("$BILLS/review", """{"bills":[{"id":"$id","version":1},{"id":"$id","version":1}]}""", emptyMap())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("bills[1].id"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
        a.reviewer.post("$BILLS/review", """{"bills":[{"id":"$id"}]}""", emptyMap()).expectError(400, "VALIDATION_FAILED")
        a.preparer.post("$BILLS/review", """{"bills":[{"id":"$id","version":1}]}""", emptyMap()).andExpect(status().isForbidden)
        a.reviewer
            .post("$BILLS/review", """{"bills":[{"id":"$foreign","version":1}]}""", emptyMap())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.results[0].error.code").value("RESOURCE_NOT_FOUND"))
        assertEquals(1, version(b.c, foreign))
    }

    @Test
    fun `TC-BIL-011-01 discarded, the extras given back`() {
        val s = Standard()
        val extra =
            s.c.preparer
                .post(
                    EXTRAS,
                    """{"contractLineId":"${s.postA}","workDate":"2026-11-04","hours":12000,"reference":"OS-1"}""",
                    BillingCompany.key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val id = s.generate().andExpect(status().isCreated).billId()
        review(s.c, id)
        s.c.preparer
            .post("$BILLS/$id/discard", """{"reason":"Horas mal cargadas"}""", ifMatch(2))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DESCARTADA"))
            .andExpect(jsonPath("$.discardReason").value("Horas mal cargadas"))
            .andExpect(jsonPath("$.reviewedBy.id").exists())
        assertEquals(
            listOf("PENDIENTE" to null),
            s.c.query("SELECT status, bill_id FROM billing_extra_service WHERE id = '$extra'").map { it["status"] to it["bill_id"] },
        )
        assertEquals("WARNING", auditEvents(s.c.tenant, "billing_bill.discard").single().severity)
        // The period is due again, and the extra billed by the new one.
        val again = s.generate().andExpect(status().isCreated).billId()
        bill(s.c, again).andExpect(jsonPath("$.extras[0].id").value(extra))
    }

    @Test
    fun `TC-BIL-011-02 status, body, version`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        val path = "$BILLS/$id/discard"
        s.c.preparer
            .post(path, "{}", ifMatch(1))
            .expectError(400, "VALIDATION_FAILED")
        s.c.preparer
            .post(path, """{"reason":"Horas mal cargadas"}""", ifMatch(2))
            .expectError(412, "VERSION_CONFLICT")
        s.c.reviewer
            .post(path, """{"reason":"Horas mal cargadas"}""", ifMatch(1))
            .andExpect(status().isForbidden)
        s.c.preparer
            .post(path, """{"reason":"Horas mal cargadas"}""", ifMatch(1))
            .andExpect(status().isOk)
        s.c.preparer
            .post(path, """{"reason":"Horas mal cargadas"}""", ifMatch(2))
            .expectError(409, "BIL_STATUS_INVALID")
    }
}
