package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerApiTest
import com.bbacore.ledger.LedgerFixtures
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What the UC-JRN tests share: a tenant with the V41 chart and 2026 opened, and calls to the four endpoints. */
abstract class JournalApiTest : LedgerApiTest() {
    protected inner class World(
        vararg permissions: String = arrayOf("journal.post", "journal.read", "journal.void"),
    ) {
        val tenant: UUID = TestTenants.create()
        val accounts: Map<String, UUID> = LedgerFixtures.chart(tenant)
        val periods: Map<Int, UUID> = LedgerFixtures.openYear(tenant, 2026)
        val cash: UUID get() = accounts.getValue("111010101")
        val suppliers: UUID get() = accounts.getValue("211010101")
        val person = TestUsers.createUser(tenant, *permissions)
        val client: TestClient = client().also { it.signIn(person.email) }

        /** A second person who voids: whoever posted a manual entry cannot void it (BR-APR-007, UC-JRN-004 E11). */
        val voidPerson by lazy { TestUsers.createUser(tenant, "journal.read", "journal.void") }
        val voider: TestClient by lazy { client().also { it.signIn(voidPerson.email) } }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        fun rows(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun other(vararg permissions: String): TestClient = signedIn(tenant, *permissions)

        /** A balanced entry body: [total] cents from [suppliers] (debit) to [cash] (credit). */
        fun body(
            date: String = "2026-03-10",
            total: Long = 12500,
            concept: String? = "Pago a proveedor",
        ): String = entry(date, concept, line(suppliers, total, 0), line(cash, 0, total))

        fun post(
            body: String = body(),
            client: TestClient = this.client,
            headers: Map<String, String> = key(),
        ) = client.post("/api/v1/journal-entries", body, headers)

        /** Posts a balanced entry and returns its id. */
        fun posted(
            date: String = "2026-03-10",
            total: Long = 12500,
            concept: String? = "Pago a proveedor",
        ): UUID = UUID.fromString(post(body(date, total, concept)).andExpect(status().isCreated).read("$.id"))

        fun void(
            id: Any,
            version: String? = "\"1\"",
            body: String = """{"reason":"Cuenta equivocada"}""",
            client: TestClient = voider,
        ) = client.post("/api/v1/journal-entries/$id/void", body, version?.let { mapOf("If-Match" to it) } ?: emptyMap())

        fun entries() = rows("SELECT number, status, version FROM journal_entry ORDER BY number")

        fun counters() = rows("SELECT type, year, last_value FROM number_sequence ORDER BY type, year")
    }

    protected fun line(
        account: UUID,
        debit: Long,
        credit: Long,
        description: String? = null,
    ): String = """{"accountId":"$account","description":${description?.let { "\"$it\"" }},"debit":$debit,"credit":$credit}"""

    protected fun entry(
        date: String?,
        concept: String?,
        vararg lines: String,
    ): String {
        val parts =
            listOfNotNull(
                date?.let { "\"date\":\"$it\"" },
                concept?.let { "\"concept\":\"$it\"" },
                "\"lines\":[${lines.joinToString(",")}]",
            )
        return "{${parts.joinToString(",")}}"
    }

    protected companion object {
        const val TWENTY = 20
    }

    @BeforeEach
    fun fixedToday() {
        // Noon in Guatemala, so "this year" is 2026 whatever the real date is.
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }
}

/** UC-JRN-001: Post a manual journal entry. */
class JournalPostApiTest : JournalApiTest() {
    @Test
    fun `TC-JRN-001-03 post a balanced entry`() {
        val w = World()
        val caller: String = w.client.get("/api/v1/me").read("$.user.id")

        w
            .post()
            .andExpect(status().isCreated)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(header().exists("Location"))
            .andExpect(jsonPath("$.number").value("DI-2026-000001"))
            .andExpect(jsonPath("$.type").value("DI"))
            .andExpect(jsonPath("$.origin").value("MANUAL"))
            .andExpect(jsonPath("$.status").value("POSTED"))
            .andExpect(jsonPath("$.date").value("2026-03-10"))
            .andExpect(jsonPath("$.periodId").value(w.periods.getValue(3).toString()))
            .andExpect(jsonPath("$.total").value(12500))
            .andExpect(jsonPath("$.lineCount").value(2))
            .andExpect(jsonPath("$.reference").value(null as Any?))
            .andExpect(jsonPath("$.lines[0].lineNo").value(1))
            .andExpect(jsonPath("$.lines[0].account.code").value("211010101"))
            .andExpect(jsonPath("$.lines[0].debit").value(12500))
            .andExpect(jsonPath("$.lines[1].credit").value(12500))
            .andExpect(jsonPath("$.createdBy").value(caller))

        assertEquals(1, w.entries().size)
        assertEquals(2, w.rows("SELECT 1 FROM journal_entry_line").size)
        assertEquals(listOf(1L), w.counters().map { it["last_value"] })
    }

    @Test
    fun `TC-JRN-001-04 audit event, TC-JRN-001-24 replayed key, TC-JRN-001-08 concept taken from a line`() {
        val w = World()
        val headers = key()
        val first = w.post(w.entry3(concept = null), headers = headers).andExpect(status().isCreated).body()
        val again = w.post(w.entry3(concept = null), headers = headers).andExpect(status().isCreated).body()

        assertEquals(first, again)
        assertEquals(1, w.entries().size)
        val event = auditEvents(w.tenant, "journal_entry.post").single()
        assertTrue(event.after!!.contains("DI-2026-000001") && event.after!!.contains("12500"))
        // A2: no concept, so the first non-empty line description.
        assertEquals("Factura 4471", w.rows("SELECT concept FROM journal_entry").single()["concept"])
    }

    private fun World.entry3(concept: String?) =
        entry("2026-03-10", concept, line(suppliers, 12500, 0, "Factura 4471"), line(cash, 0, 12500))

    @Test
    fun `TC-JRN-001-05 numbers follow the year`() {
        val w = World()
        LedgerFixtures.openYear(w.tenant, 2025)

        w.post(w.body("2026-03-10")).andExpect(jsonPath("$.number").value("DI-2026-000001"))
        w.post(w.body("2026-04-01")).andExpect(jsonPath("$.number").value("DI-2026-000002"))
        w.post(w.body("2025-12-31")).andExpect(jsonPath("$.number").value("DI-2025-000001"))
        // A refused posting takes no number.
        w.post(w.body("2024-01-01")).expectError(409, "JRN_PERIOD_MISSING")
        w.post(w.body("2026-05-01")).andExpect(jsonPath("$.number").value("DI-2026-000003"))
    }

    @Test
    fun `TC-JRN-001-06 numbers at the same moment`() {
        val w = World()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(TWENTY)
        val statuses =
            try {
                val results =
                    (1..TWENTY).map {
                        val browser = client().also { c -> c.signIn(w.person.email) }
                        pool.submit<Int> {
                            start.await()
                            w
                                .post(client = browser)
                                .andReturn()
                                .response.status
                        }
                    }
                start.countDown()
                results.map { it.get(60, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertEquals(List(TWENTY) { 201 }, statuses)
        assertEquals((1..TWENTY).map { "DI-2026-%06d".format(it) }, w.entries().map { it["number"] })
    }

    @Test
    fun `TC-JRN-001-09 invalid body, TC-JRN-001-10 every fault in one answer`() {
        val w = World()
        val a = w.cash

        val decimal =
            """{"date":"2026-03-10","lines":[{"accountId":"$a","debit":12.5,"credit":0},{"accountId":"$a","debit":0,"credit":0}]}"""
        val tooManyLines = entry("2026-03-10", null, *Array(501) { line(a, 1, 0) })
        mapOf(
            """{"lines":[]}""" to listOf("date" to "REQUIRED"),
            """{"date":"2026-13-01","lines":[]}""" to listOf("date" to "INVALID_FORMAT"),
            """{"date":"2026-02-30","lines":[]}""" to listOf("date" to "INVALID_FORMAT"),
            decimal to listOf("lines[0].debit" to "INVALID_FORMAT"),
            """{"date":"2026-03-10","lines":[],"extra":1}""" to listOf("extra" to "UNKNOWN_FIELD"),
            """{"date":"2026-03-10"}""" to listOf("lines" to "REQUIRED"),
            entry("2026-03-10", "x".repeat(201), line(a, 1, 0), line(a, 0, 1)) to listOf("concept" to "TOO_LONG"),
            """{"date":"2026-03-10","lines":[{"accountId":"$a","debit":"5","credit":-1},{"debit":1,"credit":0,"extra":true}]}""" to
                listOf(
                    "lines[0].debit" to "INVALID_FORMAT",
                    "lines[0].credit" to "OUT_OF_RANGE",
                    "lines[1].accountId" to "REQUIRED",
                    "lines[1].extra" to "UNKNOWN_FIELD",
                ),
            entry("2026-03-10", null, line(a, 1_000_000_000_001, 0), line(a, 0, 1)) to listOf("lines[0].debit" to "OUT_OF_RANGE"),
            tooManyLines to listOf("lines" to "TOO_LONG"),
            // A control character has no place in a business text (PostgreSQL refuses NUL): 400, not a database error.
            entry("2026-03-10", "con \\u0000 nulo", line(a, 1, 0), line(a, 0, 1)) to listOf("concept" to "INVALID_FORMAT"),
        ).forEach { (body, expected) ->
            val answer = w.post(body).expectError(400, "VALIDATION_FAILED").body()
            val found =
                (
                    com.jayway.jsonpath.JsonPath
                        .read<List<Map<String, Any?>>>(answer, "$.fieldErrors")
                ).map {
                    it["field"] to
                        it["code"]
                }
            assertTrue(found.containsAll(expected), "$expected not in $found")
        }
        assertEquals(0, w.entries().size)
    }

    @Test
    fun `TC-JRN-001-30 amounts at the cap`() {
        val w = World()

        w.post(w.body(total = 1_000_000_000_000)).andExpect(status().isCreated).andExpect(jsonPath("$.total").value(1_000_000_000_000))
    }

    @Test
    fun `TC-JRN-001-25 missing key, reused key`() {
        val w = World()
        val headers = key()

        w
            .post(
                headers = emptyMap(),
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"))
        w.post(w.body(), headers = headers).andExpect(status().isCreated)
        w.post(w.body(total = 100), headers = headers).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, w.entries().size)
    }

    @Test
    fun `TC-JRN-001-20 no period, TC-JRN-001-21 closed period, and nothing is taken`() {
        val w = World()
        LedgerFixtures.closePeriod(w.tenant, w.periods.getValue(4))

        w
            .post(w.body("2027-01-05"))
            .expectError(409, "JRN_PERIOD_MISSING")
            .andExpect(jsonPath("$.params.year").value(2027))
            .andExpect(jsonPath("$.params.month").value(1))
        w
            .post(w.body("2026-04-10"))
            .expectError(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(4))
        assertEquals(0, w.entries().size)
        assertEquals(0, w.counters().size)
    }

    // Also TC-JRN-001-12, TC-JRN-001-13, TC-JRN-001-14, TC-JRN-001-15 and TC-JRN-001-23.
    @Test
    fun `TC-JRN-001-11 line faults in the order of the steps`() {
        val w = World()
        val a = w.cash
        val b = w.suppliers

        w
            .post(
                entry("2026-03-10", null, line(a, 5, 5), line(b, 0, 5)),
            ).expectError(422, "JRN_LINE_BOTH_SIDES")
            .andExpect(jsonPath("$.params.line").value(1))
        w
            .post(
                entry("2026-03-10", null, line(a, 5, 0), line(b, 0, 0)),
            ).expectError(422, "JRN_LINE_NO_AMOUNT")
            .andExpect(jsonPath("$.params.line").value(2))
        w
            .post(
                entry("2026-03-10", null, line(a, 5, 0)),
            ).expectError(422, "JRN_TOO_FEW_LINES")
            .andExpect(jsonPath("$.params.minimum").value(2))
        w
            .post(entry("2026-03-10", null, line(a, 12500, 0), line(b, 0, 12000)))
            .expectError(422, "JRN_ENTRY_UNBALANCED")
            .andExpect(jsonPath("$.params.debit").value(12500))
            .andExpect(jsonPath("$.params.credit").value(12000))
        w.post(entry("2026-03-10", null, line(a, 5, 0), line(b, 0, 0))).expectError(422, "JRN_LINE_NO_AMOUNT")
        w
            .post(entry("2026-03-10", null, line(a, 10000, 0), line(b, 0, 10001)))
            .expectError(422, "JRN_ENTRY_UNBALANCED")
            .andExpect(jsonPath("$.params.debit").value(10000))
            .andExpect(jsonPath("$.params.credit").value(10001))
        // An unbalanced entry in a closed period: the imbalance is reported first.
        LedgerFixtures.closePeriod(w.tenant, w.periods.getValue(4))
        w.post(entry("2026-04-10", null, line(a, 5, 0), line(b, 0, 4))).expectError(422, "JRN_ENTRY_UNBALANCED")
        assertEquals(0, w.entries().size)
    }

    // Also TC-JRN-001-17 and TC-JRN-001-19. TC-JRN-001-18 is in JournalDimensionApiTest.
    @Test
    fun `TC-JRN-001-16 accounts that cannot take a line`() {
        val w = World()
        val other = World()
        w.owner("UPDATE account SET status = 'INACTIVE' WHERE code = '111010102'")

        fun entryWith(code: String) = entry("2026-03-10", null, line(w.accounts.getValue(code), 5, 0), line(w.cash, 0, 5))

        w
            .post(entry("2026-03-10", null, line(UUID.randomUUID(), 5, 0), line(w.cash, 0, 5)))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("lines[0].accountId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        // Another tenant's account looks exactly like an unknown one.
        val foreign =
            w
                .post(
                    entry("2026-03-10", null, line(other.cash, 5, 0), line(w.cash, 0, 5)),
                ).expectError(400, "VALIDATION_FAILED")
                .body()
        assertTrue(foreign.contains("REFERENCE_NOT_FOUND") && foreign.contains("lines[0].accountId"))
        w.post(entryWith("1")).expectError(422, "JRN_ACCOUNT_NOT_POSTING").andExpect(jsonPath("$.params.account").value("1"))
        w.post(entryWith("111010102")).expectError(422, "JRN_ACCOUNT_INACTIVE").andExpect(jsonPath("$.params.account").value("111010102"))
        assertEquals(0, w.entries().size)
    }

    // Also TC-JRN-001-28 (missing XSRF header) and TC-JRN-001-29 (tenant isolation).
    @Test
    fun `TC-JRN-001-27 no permission`() {
        val w = World()
        val other = World()

        w
            .post(
                client = w.other("journal.read"),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("journal.post"))
        w.post(client = w.other("journal.post").also { it.sendXsrfHeader = false }).expectError(403, "CSRF_TOKEN_INVALID")
        w.post()
        assertEquals(0, other.entries().size)
        assertEquals(1, w.entries().size)
        // B has its own numbers, whatever A has taken.
        other.post().andExpect(status().isCreated).andExpect(jsonPath("$.number").value("DI-2026-000001"))
        assertEquals(listOf("DI-2026-000001"), other.entries().map { it["number"] })
    }

    @Test
    fun `TC-JRN-001-33 reference`() {
        val w = World()
        val body = { reference: String -> w.body().replaceFirst("{", "{\"reference\":\"$reference\",") }

        // Trimmed and kept, in the answer, the row and the audit event.
        w.post(body("  FAC-4471 ")).andExpect(status().isCreated).andExpect(jsonPath("$.reference").value("FAC-4471"))
        assertEquals("FAC-4471", w.rows("SELECT reference FROM journal_entry").single()["reference"])
        assertTrue(auditEvents(w.tenant, "journal_entry.post").single().after!!.contains("FAC-4471"))
        // Blank is no reference.
        w.post(body("   ")).andExpect(status().isCreated).andExpect(jsonPath("$.reference").value(null as Any?))
        // At most 30 characters, and no control character.
        w
            .post(body("x".repeat(31)))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("reference"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value(30))
        // A tab, and a C1 control (U+0085, which no trim removes): 400, never the database's refusal as a 500.
        listOf("FAC\\t4471", "FAC\\u00854471").forEach {
            w
                .post(body(it))
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("reference"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        }
        assertEquals(2, w.entries().size)
    }
}
