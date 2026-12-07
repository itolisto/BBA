package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerFixtures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 12e in the ledger alone: a manual entry's class (DI, AJ, AP; D1), its partner where no directory is deployed (BR-JRN-017;
 * the partner against the real directory: `partners`, `JournalPartnerApiTest`) and a manual entry's reversal date (ADR-0021).
 */
class JournalClassApiTest : JournalApiTest() {
    private fun World.withType(
        type: String?,
        extra: String = "",
    ): String = body().replaceFirst("{", "{" + (type?.let { "\"type\":\"$it\"," } ?: "") + extra)

    @Test
    fun `TC-JRN-001-43 a manual entry is DI, AJ or AP, each numbered in its own series`() {
        val w = World()

        w.post(w.withType(null)).andExpect(status().isCreated).andExpect(jsonPath("$.number").value("DI-2026-000001"))
        w
            .post(w.withType("AJ"))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.type").value("AJ"))
            .andExpect(jsonPath("$.origin").value("MANUAL"))
            .andExpect(jsonPath("$.number").value("AJ-2026-000001"))
        w.post(w.withType("AP")).andExpect(status().isCreated).andExpect(jsonPath("$.number").value("AP-2026-000001"))
        w.post(w.withType("DI")).andExpect(status().isCreated).andExpect(jsonPath("$.number").value("DI-2026-000002"))

        for (type in listOf("RV", "IN", "XX")) {
            w
                .post(w.withType(type))
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("type"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
                .andExpect(jsonPath("$.fieldErrors[0].params.allowed[2]").value("AP"))
        }
        // The register filters by the new classes; an AJ is a manual entry now, not a reversal.
        val types: List<String> = w.client.get("/api/v1/journal-entries", "type" to "AJ").read("$.items[*].origin")
        assertEquals(listOf("MANUAL"), types)
        assertEquals(4, w.entries().size)
    }

    @Test
    fun `TC-JRN-001-44 a line on an account that requires a partner needs one`() {
        val w = World()
        w.owner("UPDATE account SET partner_kind = 'SUPPLIER' WHERE id = '${w.suppliers}'")

        w
            .post()
            .expectError(422, "JRN_PARTNER_REQUIRED")
            .andExpect(jsonPath("$.params.line").value(1))
            .andExpect(jsonPath("$.params.account").value("211010101"))
            .andExpect(jsonPath("$.params.partnerKind").value("SUPPLIER"))
        assertEquals(0, w.entries().size)
        assertEquals(0, w.counters().size, "no number taken")
        // An account with no requirement: no partner needed.
        w
            .post(
                entry("2026-03-10", null, line(w.cash, 100, 0), line(w.accounts.getValue("111010102"), 0, 100)),
            ).andExpect(status().isCreated)
    }

    @Test
    fun `TC-JRN-001-45 the partner's shape, and a partner unknown to the company`() {
        val w = World()

        // Where no directory is deployed no partner exists: the id is not found, and nothing is written.
        w
            .post(w.withType(null, """"partner":{"kind":"SUPPLIER","id":"${UUID.randomUUID()}"},"""))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("partner.id"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        val shape =
            w
                .post(w.withType("ZZ", """"partner":{"kind":"EMPLOYEE","extra":1},"""))
                .expectError(400, "VALIDATION_FAILED")
                .body()
        val fields: List<String> =
            com.jayway.jsonpath.JsonPath
                .read(shape, "$.fieldErrors[*].field")
        assertEquals(setOf("type", "partner.kind", "partner.id", "partner.extra"), fields.toSet(), shape)
        // A null partner is none.
        w.post(w.withType(null, """"partner":null,""")).andExpect(status().isCreated).andExpect(jsonPath("$.partner").value(null as Any?))
        assertEquals(1, w.entries().size)
    }

    @Test
    fun `TC-JRN-002-16 the partner filters are checked`() {
        val w = World()
        for (filter in listOf("partnerKind" to "EMPLOYEE", "partnerId" to UUID.randomUUID().toString())) {
            w.client
                .get("/api/v1/journal-entries", filter)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value("partnerKind"))
        }
        w.client
            .get("/api/v1/journal-entries", "partnerKind" to "SUPPLIER", "partnerId" to "x")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("partnerId"))
        w.client.get("/api/v1/journal-entries", "partnerKind" to "CUSTOMER").andExpect(status().isOk)
    }

    @Test
    fun `TC-JRN-004-25 a manual entry's reversal on a later date, in its own period, with the entry's period closed`() {
        val w = World()
        val id = w.posted()
        LedgerFixtures.closePeriod(w.tenant, w.periods.getValue(3))

        w
            .void(id, body = """{"reason":"Cuenta equivocada","reversalDate":"2026-04-02"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("VOIDED"))
            .andExpect(jsonPath("$.date").value("2026-03-10"))

        val reversal = w.rows("SELECT number, entry_date::text AS d, period_id FROM journal_entry WHERE reversal_of = ?", id).single()
        assertEquals("RV-2026-000001", reversal["number"])
        assertEquals("2026-04-02", reversal["d"])
        assertEquals(w.periods.getValue(4), reversal["period_id"])
        assertTrue(
            auditEvents(w.tenant, "journal_entry.post").any { it.after?.contains("2026-04-02") == true },
            "the reversal's date is audited",
        )
        // Null is the entry's own date.
        val other = w.posted(date = "2026-05-06")
        w.void(other, body = """{"reason":"Cuenta equivocada","reversalDate":null}""").andExpect(status().isOk)
        assertEquals(
            "2026-05-06",
            w.rows("SELECT entry_date::text AS d FROM journal_entry WHERE reversal_of = ?", other).single()["d"],
        )
    }

    @Test
    fun `TC-JRN-004-26 a reversal date before the entry, without a period, in a closed one, or malformed is refused`() {
        val w = World()
        val id = w.posted()

        fun void(date: String) = w.void(id, body = """{"reason":"Cuenta equivocada","reversalDate":"$date"}""")

        void("2026-03-09").expectError(422, "JRN_REVERSAL_DATE_BEFORE_ENTRY").andExpect(jsonPath("$.params.date").value("2026-03-10"))
        void("2027-01-05").expectError(409, "JRN_PERIOD_MISSING").andExpect(jsonPath("$.params.year").value(2027))
        LedgerFixtures.closePeriod(w.tenant, w.periods.getValue(6))
        void("2026-06-30").expectError(409, "JRN_PERIOD_CLOSED").andExpect(jsonPath("$.params.month").value(6))
        void("30/06/2026")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("reversalDate"))
        assertEquals(listOf("POSTED"), w.entries().map { it["status"] })
        assertEquals(1, w.counters().size, "no RV number taken")
    }

    @Test
    fun `TC-JRN-004-27 a reversal in a later year takes that year's RV number`() {
        val w = World()
        LedgerFixtures.openYear(w.tenant, 2027)
        val id = w.posted(date = "2026-12-28")

        w.void(id, body = """{"reason":"Cuenta equivocada","reversalDate":"2027-01-04"}""").andExpect(status().isOk)

        assertEquals("RV-2027-000001", w.rows("SELECT number FROM journal_entry WHERE reversal_of = ?", id).single()["number"])
    }
}
