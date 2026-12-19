package com.bbacore.ledger.jrn

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-JRN-002 (list) and UC-JRN-003 (get). */
class JournalReadApiTest : JournalApiTest() {
    private fun World.numbers(vararg query: Pair<String, String>): List<String> =
        client.get("/api/v1/journal-entries", *query).andExpect(status().isOk).read<List<String>>("$.items[*].number")

    @Test
    fun `TC-JRN-002-02 default range and order, TC-JRN-002-03 a tie, TC-JRN-002-04 sort by number`() {
        val w = World()
        LedgerFixturesOpen.year(w.tenant, 2025)
        w.posted("2025-12-31")
        w.posted("2026-03-10")
        w.posted("2026-03-10")
        w.posted("2026-03-10")
        w.posted("2026-05-02")

        // This year only; the date descending, then the number descending.
        assertEquals(listOf("DI-2026-000004", "DI-2026-000003", "DI-2026-000002", "DI-2026-000001"), w.numbers())
        // The default order is the explicit one.
        assertEquals(w.numbers(), w.numbers("sort" to "-date"))
        assertEquals(listOf("DI-2026-000001", "DI-2026-000002", "DI-2026-000003", "DI-2026-000004"), w.numbers("sort" to "date"))
        assertEquals(listOf("DI-2026-000004", "DI-2026-000003", "DI-2026-000002", "DI-2026-000001"), w.numbers("sort" to "-number"))
        assertEquals(listOf("DI-2026-000001", "DI-2026-000002", "DI-2026-000003", "DI-2026-000004"), w.numbers("sort" to "number"))
        // The number is unique, so a key after it changes nothing.
        assertEquals(w.numbers("sort" to "-number"), w.numbers("sort" to "-number,date"))
        // Pages of two never repeat or skip a row.
        val paged =
            w.numbers("size" to "2", "page" to "1") + w.numbers("size" to "2", "page" to "2") + w.numbers("size" to "2", "page" to "3")
        assertEquals(w.numbers(), paged)
    }

    @Test
    fun `TC-JRN-002-05 date range, TC-JRN-002-06 filters, TC-JRN-002-07 text search`() {
        val w = World()
        LedgerFixturesOpen.year(w.tenant, 2025)
        w.posted("2025-12-31", concept = "Papelería de diciembre")
        w.posted("2026-03-10", concept = "Compra de PAPELERIA")
        val second = w.posted("2026-04-10", concept = "Combustible")
        val voided = w.posted("2026-05-02", concept = "Error")
        w.void(voided).andExpect(status().isOk)

        assertEquals(3 + 1, w.numbers().size, "this year: three entries and one reversal")
        assertEquals(listOf("DI-2025-000001"), w.numbers("from" to "2025-01-01", "to" to "2025-12-31"))
        // Both ends are included, and `from` alone keeps the end of its own year.
        assertEquals(listOf("DI-2026-000002", "DI-2026-000001").sorted(), w.numbers("from" to "2026-03-10", "to" to "2026-04-10").sorted())
        assertEquals(listOf("DI-2025-000001"), w.numbers("from" to "2025-06-01"))
        assertEquals(listOf("DI-2026-000003"), w.numbers("status" to "VOIDED"))
        assertEquals(listOf("RV-2026-000001"), w.numbers("type" to "RV"))
        assertEquals(1, w.numbers("accountId" to w.cash.toString(), "status" to "VOIDED").size)
        assertEquals(0, w.numbers("accountId" to w.accounts.getValue("111010102").toString()).size)
        assertEquals(listOf("DI-2026-000001"), w.numbers("q" to "papeler"))
        assertEquals(listOf("DI-2026-000001"), w.numbers("q" to "PAPELER"))
        assertEquals(listOf("DI-2026-000003"), w.numbers("status" to "VOIDED", "status" to "VOIDED"))
        assertEquals(4, w.numbers("status" to "POSTED", "status" to "VOIDED").size, "both values are no filter")
        assertEquals(listOf("DI-2026-000002"), w.numbers("q" to "di-2026-000002"))
        assertEquals(0, w.numbers("q" to "%").size, "a wildcard is text")
        assertTrue(second != voided)
    }

    @Test
    fun `TC-JRN-002-08 a voided entry and its reversal both appear, TC-JRN-002-09 items have no lines`() {
        val w = World()
        val id = w.posted()
        w.void(id).andExpect(status().isOk)

        val body =
            w.client
                .get("/api/v1/journal-entries")
                .andExpect(status().isOk)
                .body()
        assertEquals(
            // Same date: the number descending puts RV before DI.
            listOf("RV-2026-000001", "DI-2026-000001"),
            com.jayway.jsonpath.JsonPath
                .read<List<String>>(body, "$.items[*].number"),
        )
        assertEquals(
            "VOIDED",
            com.jayway.jsonpath.JsonPath
                .read<List<String>>(body, "$.items[?(@.number=='DI-2026-000001')].status")
                .single(),
        )
        assertEquals(
            "DI-2026-000001",
            com.jayway.jsonpath.JsonPath
                .read<List<String>>(body, "$.items[?(@.number=='RV-2026-000001')].reference")
                .single(),
        )
        assertTrue(!body.contains("\"lines\""))
        assertTrue(body.contains("\"lineCount\":2"))
    }

    @Test
    fun `TC-JRN-002-10 pages, TC-JRN-002-11 invalid parameters`() {
        val w = World()
        repeat(5) { w.posted() }

        w.client.get("/api/v1/journal-entries", "size" to "2").andExpect(jsonPath("$.page.hasNext").value(true))
        w.client.get("/api/v1/journal-entries", "size" to "2", "page" to "3").andExpect(jsonPath("$.page.hasNext").value(false))
        w.client.get("/api/v1/journal-entries", "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        // A page this far in cannot overflow the offset.
        w.client.get("/api/v1/journal-entries", "page" to "2147483647", "size" to "200").expectError(400, "QUERY_PARAM_INVALID")
        // Past the first 10 000 rows the register asks for a narrower range (page 50 of 200 is the last one allowed).
        w.client.get("/api/v1/journal-entries", "page" to "50", "size" to "200").andExpect(status().isOk)
        w.client
            .get("/api/v1/journal-entries", "page" to "51", "size" to "200")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("page"))
        listOf(
            "from" to "2026-13-01",
            "from" to "2026-1-1",
            "status" to "OTHER",
            "type" to "XX",
            "accountId" to "abc",
            "q" to "x".repeat(101),
            "q" to "con\u0001control",
            "unknown" to "1",
        ).forEach { (name, value) ->
            w.client
                .get(
                    "/api/v1/journal-entries",
                    name to value,
                ).expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(name))
        }
        w.client.get("/api/v1/journal-entries", "from" to "2026-05-01", "to" to "2026-04-01").expectError(400, "QUERY_PARAM_INVALID")
        // A search reads at most a year: no index can serve it under RLS (UC-JRN-002, E2).
        w.client
            .get("/api/v1/journal-entries", "from" to "2025-01-01", "to" to "2026-12-31", "q" to "caja")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("q"))
        w.client.get("/api/v1/journal-entries", "from" to "2026-01-01", "to" to "2026-12-31", "q" to "caja").andExpect(status().isOk)
        w.client
            .get("/api/v1/journal-entries", "sort" to "concept")
            .expectError(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.allowed[0]").value("date"))
            .andExpect(jsonPath("$.params.allowed[1]").value("number"))
    }

    @Test
    fun `TC-JRN-002-12 no permission, TC-JRN-002-13 tenant isolation`() {
        val a = World()
        val b = World()
        val ofA = a.posted()
        b.posted()

        a
            .other(
                "journal.post",
            ).get("/api/v1/journal-entries")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("journal.read"))
        val body =
            b.client
                .get("/api/v1/journal-entries", "accountId" to a.cash.toString())
                .andExpect(status().isOk)
                .body()
        assertTrue(!body.contains(ofA.toString()) && body.contains("\"items\":[]"))
        assertEquals(1, b.numbers().size)
    }

    // Also TC-JRN-003-03 (unknown id), TC-JRN-003-04 (tenant), TC-JRN-003-05 (not a UUID) and TC-JRN-003-06 (permission).
    @Test
    fun `TC-JRN-003-02 body and ETag`() {
        val a = World()
        val b = World()
        val id = a.posted()

        a.client
            .get("/api/v1/journal-entries/$id")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.version").value(1))
            .andExpect(jsonPath("$.lines.length()").value(2))
            .andExpect(jsonPath("$.lines[0].lineNo").value(1))
            .andExpect(jsonPath("$.lines[1].lineNo").value(2))
            .andExpect(jsonPath("$.lines[1].account.name").isNotEmpty)
            .andExpect(jsonPath("$.voidReason").value(null as Any?))
        val unknown =
            a.client
                .get("/api/v1/journal-entries/${UUID.randomUUID()}")
                .expectError(404, "RESOURCE_NOT_FOUND")
                .body()
        val foreign =
            b.client
                .get("/api/v1/journal-entries/$id")
                .expectError(404, "RESOURCE_NOT_FOUND")
                .body()
        val trace = Regex("\"traceId\":\"[^\"]*\"")
        assertEquals(unknown.replace(trace, ""), foreign.replace(trace, ""))
        a.client.get("/api/v1/journal-entries/abc").expectError(404, "RESOURCE_NOT_FOUND")
        val denied = a.other("journal.post")
        denied.get("/api/v1/journal-entries/$id").expectError(403, "AUTH_FORBIDDEN")
        denied.get("/api/v1/journal-entries/${UUID.randomUUID()}").expectError(403, "AUTH_FORBIDDEN")
        assertTrue(TestTenants.query(a.tenant, "SELECT 1 FROM journal_entry").size == 1)
    }

    @Test
    fun `TC-JRN-003-11 the recorder's name`() {
        val w = World()
        val me: String = w.client.get("/api/v1/me").read("$.user.id")
        w.owner("UPDATE app_user SET name = 'Ángela Pérez' WHERE id = '$me'")
        val mine = w.posted("2026-03-10")
        // The recorder's current name, in the detail and in the answer of the posting; the register's items do not carry it.
        w.client
            .get("/api/v1/journal-entries/$mine")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.createdByName").value("Ángela Pérez"))
        w.client
            .get("/api/v1/journal-entries")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].createdByName").doesNotExist())

        // A user gone from the company leaves the name null, and the entry still reads.
        val gone = w.other("journal.post", "journal.read")
        val goneId: String = gone.get("/api/v1/me").read("$.user.id")
        val theirs =
            UUID.fromString(
                w
                    .post(w.body("2026-03-11"), client = gone)
                    .andExpect(status().isCreated)
                    .read<String>("$.id"),
            )
        w.owner("DELETE FROM auth_refresh_token WHERE session_id IN (SELECT id FROM auth_session WHERE user_id = '$goneId')")
        w.owner("DELETE FROM auth_session WHERE user_id = '$goneId'")
        w.owner("DELETE FROM app_user WHERE id = '$goneId'")
        w.client
            .get("/api/v1/journal-entries/$theirs")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.createdByName").value(null as Any?))

        // Another company's user is never named: the entry of tenant B is not found by A, and B's own reads name B's user.
        val b = World()
        val bMe: String = b.client.get("/api/v1/me").read("$.user.id")
        b.owner("UPDATE app_user SET name = 'Fulano Forastero' WHERE id = '$bMe'")
        val other = b.posted("2026-03-10")
        b.client.get("/api/v1/journal-entries/$other").andExpect(jsonPath("$.createdByName").value("Fulano Forastero"))
        w.client.get("/api/v1/journal-entries/$other").expectError(404, "RESOURCE_NOT_FOUND")
    }
}

/** Opens a year as the owner role for the read tests. */
private object LedgerFixturesOpen {
    fun year(
        tenant: UUID,
        year: Int,
    ) = com.bbacore.ledger.LedgerFixtures
        .openYear(tenant, year)
}
