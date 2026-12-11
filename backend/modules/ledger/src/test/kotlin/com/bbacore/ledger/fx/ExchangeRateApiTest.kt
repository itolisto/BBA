package com.bbacore.ledger.fx

import com.bbacore.ledger.api.ExchangeRates
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch

/** UC-INT-009, UC-INT-010 and `ledger.api.ExchangeRates` (slice 16a, BR-INT-003): the company's exchange rates. */
class ExchangeRateApiTest : AbstractApiTest() {
    @Autowired private lateinit var rates: ExchangeRates

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var jdbc: JdbcClient

    private val path = "/api/v1/exchange-rates"

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val recorder: TestClient = signedIn(tenant, "exchange_rate.create")
        val reader: TestClient = signedIn(tenant)

        fun record(
            date: LocalDate,
            rate: String,
            source: String = "BANGUAT",
            note: String? = null,
            by: TestClient = recorder,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = by.post(path, body(date, rate, source, note), mapOf("Idempotency-Key" to key))
    }

    private fun body(
        date: LocalDate,
        rate: String,
        source: String = "BANGUAT",
        note: String? = null,
    ): String =
        """{"currency":"USD","rateDate":"$date","rate":"$rate","source":"$source"${note?.let { ""","sourceNote":${quote(it)}""" } ?: ""}}"""

    private fun quote(text: String) =
        "\"" +
            text
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\t", "\\t") + "\""

    private fun today(): LocalDate = BusinessDate.today(clock)

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(jsonPath: String): T = JsonPath.read(body(), jsonPath)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun rows(tenant: UUID): List<Map<String, Any?>> =
        TestTenants.query(tenant, "SELECT rate_date, rate, source, source_note FROM exchange_rate ORDER BY rate_date")

    // ---- UC-INT-010 --------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INT-010-01 record Banguat's and a manual rate`() {
        val c = Company()
        val today = today()
        val banguat =
            c
                .record(today, "7.62635")
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
        val id = banguat.read<String>("$.id")
        assertEquals("$path/$id", banguat.andReturn().response.getHeader("Location"))
        assertEquals("7.626350", banguat.read<String>("$.rate"))
        assertEquals("BANGUAT", banguat.read<String>("$.source"))
        assertNull(banguat.read<String?>("$.sourceNote"))
        assertEquals("USD", banguat.read<String>("$.currency"))
        assertEquals(today.toString(), banguat.read<String>("$.rateDate"))
        assertTrue(banguat.read<String?>("$.createdByName") != null)

        val manual =
            c
                .record(today.minusDays(1), "7.8", "MANUAL", "  Banco industrial, cotización del día  ")
                .andExpect(status().isCreated)
        assertEquals("7.800000", manual.read<String>("$.rate"))
        assertEquals("Banco industrial, cotización del día", manual.read<String>("$.sourceNote"))

        val events = auditEvents(c.tenant, "exchange_rate.create")
        assertEquals(2, events.size)
        assertEquals("exchange_rate", events[0].entityType)
        assertEquals(UUID.fromString(id), events[0].entityId)
        assertEquals("USER", events[0].actorType)
        val after = JsonPath.parse(events[1].after)
        assertEquals("7.800000", after.read<String>("$.rate"))
        assertEquals("MANUAL", after.read<String>("$.source"))
        assertEquals("Banco industrial, cotización del día", after.read<String>("$.sourceNote"))
        assertEquals(today.minusDays(1).toString(), after.read<String>("$.rateDate"))
        assertEquals("USD", after.read<String>("$.currency"))
    }

    @Test
    fun `TC-INT-010-02 the body's checks`() {
        val c = Company()
        val today = today()

        fun refused(
            json: String,
            field: String,
            code: String,
        ) {
            val answer =
                c.recorder
                    .post(
                        path,
                        json,
                        mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                    ).expectError(400, "VALIDATION_FAILED")
            val errors: List<Map<String, Any?>> = answer.read("$.fieldErrors")
            assertTrue(errors.any { it["field"] == field && it["code"] == code }, "$json: $errors")
        }
        refused("""{"currency":"EUR","rateDate":"$today","rate":"7.5","source":"BANGUAT"}""", "currency", "NOT_ALLOWED_VALUE")
        refused(body(today, "0"), "rate", "OUT_OF_RANGE")
        refused(body(today, "0.000000"), "rate", "OUT_OF_RANGE")
        refused(body(today, "1000"), "rate", "OUT_OF_RANGE")
        refused(body(today, "7.1234567"), "rate", "INVALID_FORMAT")
        refused(body(today, "7,5"), "rate", "INVALID_FORMAT")
        refused(body(today, "-1"), "rate", "INVALID_FORMAT")
        refused("""{"currency":"USD","rateDate":"$today","rate":7.5,"source":"BANGUAT"}""", "rate", "INVALID_FORMAT")
        refused(body(today.plusDays(1), "7.5"), "rateDate", "OUT_OF_RANGE")
        refused(body(LocalDate.of(1999, 12, 31), "7.5"), "rateDate", "OUT_OF_RANGE")
        refused("""{"currency":"USD","rateDate":"2026-02-30","rate":"7.5","source":"BANGUAT"}""", "rateDate", "INVALID_FORMAT")
        refused(body(today, "7.5", "WEB"), "source", "NOT_ALLOWED_VALUE")
        refused(body(today, "7.5", "MANUAL"), "sourceNote", "REQUIRED")
        refused(body(today, "7.5", "MANUAL", "   "), "sourceNote", "REQUIRED")
        refused(body(today, "7.5", "MANUAL", "x".repeat(501)), "sourceNote", "TOO_LONG")
        refused(body(today, "7.5", "MANUAL", "dos\nlíneas"), "sourceNote", "INVALID_FORMAT")
        refused("""{"currency":"USD","rateDate":"$today","rate":"7.5","source":"BANGUAT","extra":1}""", "extra", "UNKNOWN_FIELD")
        refused(body(today, "7.5", "MANUAL", "con\ttabulador"), "sourceNote", "INVALID_FORMAT")
        refused(body(today, "7.5", "MANUAL", "con\u0085control"), "sourceNote", "INVALID_FORMAT")
        refused(body(today, "7.5", "BANGUAT", "con\ttabulador"), "sourceNote", "INVALID_FORMAT")
        // Every error in one answer.
        val all =
            c.recorder
                .post(path, """{"currency":"EUR","rate":"x"}""", mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("currency", "rateDate", "rate", "source"), all.read<List<String>>("$.fieldErrors[*].field").toSet())
        // Banguat's rate with an empty, blank or null note stores none.
        val blank = today.minusDays(30)
        assertNull(c.record(blank, "7.5", "BANGUAT", "").andExpect(status().isCreated).read<String?>("$.sourceNote"))
        assertNull(c.record(blank.minusDays(1), "7.5", "BANGUAT", "   ").andExpect(status().isCreated).read<String?>("$.sourceNote"))
        c.recorder
            .post(
                path,
                """{"currency":"USD","rateDate":"${blank.minusDays(2)}","rate":"7.5","source":"BANGUAT","sourceNote":null}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).andExpect(status().isCreated)
        // A note of 500 and the largest rate pass.
        c.record(today, "999.999999", "MANUAL", "x".repeat(500)).andExpect(status().isCreated)
        assertEquals(4, rows(c.tenant).size)
        assertEquals(3, rows(c.tenant).count { it["source"] == "BANGUAT" && it["source_note"] == null })
    }

    @Test
    fun `TC-INT-010-03 one rate per date, and tenants`() {
        val a = Company()
        val b = Company()
        val date = today().minusDays(3)
        val stored = a.record(date, "7.65").andExpect(status().isCreated).read<String>("$.id")
        a
            .record(date, "7.70", "MANUAL", "otra fuente")
            .expectError(409, "INT_RATE_EXISTS")
            .andExpect(jsonPath("$.params.id").value(stored))
            .andExpect(jsonPath("$.params.rate").value("7.650000"))
            .andExpect(jsonPath("$.params.source").value("BANGUAT"))
            .andExpect(jsonPath("$.params.rateDate").value(date.toString()))
            .andExpect(jsonPath("$.params.currency").value("USD"))
        assertEquals(BigDecimal("7.650000"), rows(a.tenant).single()["rate"])

        // Two first rates of a new date at once: one stored, the other refused with the code, never a 500.
        val race = today().minusDays(10)
        val start = CountDownLatch(1)
        val answers =
            listOf("7.71", "7.72").map { rate ->
                val client = signedIn(a.tenant, "exchange_rate.create")
                CompletableFuture.supplyAsync {
                    start.await()
                    client
                        .post(
                            path,
                            body(race, rate),
                            mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                        ).andReturn()
                        .response.status
                }
            }
        start.countDown()
        assertEquals(listOf(201, 409), answers.map { it.get() }.sorted())
        assertEquals(1, rows(a.tenant).count { it["rate_date"].toString() == race.toString() })

        // Another company's same date is its own.
        b.record(date, "7.70").andExpect(status().isCreated)
        assertEquals(BigDecimal("7.650000"), rows(a.tenant).first { it["rate_date"].toString() == date.toString() }["rate"])
    }

    @Test
    fun `TC-INT-010-04 permission and the key`() {
        val c = Company()
        val date = today()
        signedIn(c.tenant, "bank.read")
            .post(path, body(date, "7.5"), mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("exchange_rate.create"))
        c.recorder.post(path, body(date, "7.5")).expectError(400, "VALIDATION_FAILED")
        val key = UUID.randomUUID().toString()
        val first = c.record(date, "7.5", key = key).andExpect(status().isCreated).read<String>("$.id")
        val again = c.record(date, "7.5", key = key).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, again)
        c.record(date, "7.6", key = key).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, rows(c.tenant).size)
    }

    @Test
    fun `TC-INT-010-05 the rate of a document's date`() {
        val c = Company()
        // A Friday and the Thursday before it, a week back at least, none since.
        var friday = today().minusDays(14)
        while (friday.dayOfWeek != java.time.DayOfWeek.FRIDAY) friday = friday.minusDays(1)
        val thursday = friday.minusDays(1)
        c.record(thursday, "7.61").andExpect(status().isCreated)
        c.record(friday, "7.62635").andExpect(status().isCreated)

        fun on(date: LocalDate) = tenantTransaction.execute(c.tenant) { rates.on(date) }

        val exact = checkNotNull(on(friday))
        assertEquals(friday, exact.rateDate)
        assertEquals(0, BigDecimal("7.62635").compareTo(exact.rate))
        assertEquals("BANGUAT", exact.source)
        assertEquals("USD", exact.currency)
        assertEquals(friday, on(friday.plusDays(2))?.rateDate)
        assertEquals(friday, on(friday.plusDays(ExchangeRates.FALLBACK_DAYS))?.rateDate)
        assertNull(on(friday.plusDays(ExchangeRates.FALLBACK_DAYS + 1)))
        assertEquals(thursday, on(thursday)?.rateDate)
        assertNull(on(thursday.minusDays(1)))
        // Another company sees none of them.
        assertNull(tenantTransaction.execute(TestTenants.create()) { rates.on(friday) })
    }

    @Test
    fun `TC-INT-010-06 the database keeps the rates`() {
        val tenant = TestTenants.create()

        fun insert(
            currency: String = "'USD'",
            date: String = "'2026-01-05'",
            rate: String = "7.5",
            source: String = "'BANGUAT'",
            note: String = "NULL",
        ) = "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source, source_note) VALUES (gen_random_uuid(), " +
            "'$tenant', $currency, $date, $rate, $source, $note)"

        fun refusedBy(
            constraint: String,
            vararg sql: String,
        ) {
            val message = TestTenants.ownerAttempt(tenant, *sql)
            assertTrue(message?.contains(constraint) == true, "$constraint: $message")
        }
        refusedBy("exchange_rate_currency_ck", insert(currency = "'EUR'"))
        refusedBy("exchange_rate_rate_ck", insert(rate = "0"))
        refusedBy("exchange_rate_rate_ck", insert(rate = "1000"))
        refusedBy("exchange_rate_manual_note_ck", insert(source = "'MANUAL'"))
        refusedBy("exchange_rate_source_note_ck", insert(source = "'MANUAL'", note = "''"))
        refusedBy("exchange_rate_source_note_ck", insert(note = "'${"x".repeat(501)}'"))
        refusedBy("exchange_rate_source_note_ck", insert(note = "' padded'"))
        refusedBy("exchange_rate_source_ck", insert(source = "'WEB'"))
        refusedBy("exchange_rate_date_ck", insert(date = "'1999-12-31'"))
        refusedBy("exchange_rate_date_uq", insert(), insert(rate = "7.6"))
        assertNull(TestTenants.ownerAttempt(tenant, insert(source = "'MANUAL'", note = "'Fuente documentada'")))

        // The application role may neither change nor remove a rate.
        TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { it.execute(insert()) } }

        fun asApp(sql: String): String? =
            runCatching {
                tenantTransaction.execute(tenant) { jdbc.sql(sql).update() }
            }.exceptionOrNull()?.let { error -> generateSequence(error) { it.cause }.mapNotNull { it.message }.joinToString(" | ") }
        assertTrue(asApp("UPDATE exchange_rate SET rate = 7.9")?.contains("permission denied") == true)
        assertTrue(asApp("DELETE FROM exchange_rate")?.contains("permission denied") == true)
        assertEquals(1, rows(tenant).size)
    }

    // ---- UC-INT-009 --------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INT-009-01 the list, its filters, order and pages`() {
        val c = Company()
        val d = today().minusDays(20)
        c.record(d.plusDays(2), "7.62", "MANUAL", "Nota dos").andExpect(status().isCreated)
        c.record(d, "7.60").andExpect(status().isCreated)
        c.record(d.plusDays(3), "7.63").andExpect(status().isCreated)
        c.record(d.plusDays(1), "7.61", "MANUAL", "Nota uno").andExpect(status().isCreated)

        val all = c.reader.get(path).andExpect(status().isOk)
        assertEquals(listOf(3L, 2L, 1L, 0L).map { d.plusDays(it).toString() }, all.read<List<String>>("$.items[*].rateDate"))
        assertEquals(listOf("7.630000", "7.620000", "7.610000", "7.600000"), all.read<List<String>>("$.items[*].rate"))
        assertEquals(false, all.read<Boolean>("$.page.hasNext"))
        assertEquals("Nota dos", all.read<String>("$.items[1].sourceNote"))
        assertTrue(all.read<String?>("$.items[0].createdByName") != null)

        assertEquals(
            listOf(d.plusDays(2).toString(), d.plusDays(1).toString()),
            c.reader.get(path, "source" to "MANUAL").read<List<String>>("$.items[*].rateDate"),
        )
        assertEquals(
            listOf(d.plusDays(2).toString(), d.plusDays(1).toString()),
            c.reader
                .get(path, "from" to d.plusDays(1).toString(), "to" to d.plusDays(2).toString())
                .read<List<String>>("$.items[*].rateDate"),
        )
        assertEquals(
            listOf(0L, 1L, 2L, 3L).map { d.plusDays(it).toString() },
            c.reader.get(path, "sort" to "rateDate", "currency" to "USD").read<List<String>>("$.items[*].rateDate"),
        )
        val second = c.reader.get(path, "size" to "1", "page" to "2").andExpect(status().isOk)
        assertEquals(listOf(d.plusDays(2).toString()), second.read<List<String>>("$.items[*].rateDate"))
        assertEquals(true, second.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-INT-009-02 invalid parameters`() {
        val c = Company()

        fun invalid(
            vararg query: Pair<String, String>,
            param: String,
        ) {
            c.reader
                .get(path, *query)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(param))
        }
        invalid("currency" to "EUR", param = "currency")
        invalid("source" to "WEB", param = "source")
        invalid("from" to "2026-13-01", param = "from")
        invalid("from" to "2026-12-02", "to" to "2026-12-01", param = "from")
        invalid("foo" to "1", param = "foo")
        invalid("from" to "2026-12-01", "from" to "2026-12-02", param = "from")
        c.reader.get(path, "sort" to "rate").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get(path, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-INT-009-03 any session reads, and tenants`() {
        val a = Company()
        val b = Company()
        a.record(today(), "7.5").andExpect(status().isCreated)
        assertEquals(
            listOf("7.500000"),
            a.reader
                .get(path)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].rate"),
        )
        assertEquals(
            emptyList<String>(),
            b.reader
                .get(path)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].rate"),
        )
        client().get(path).expectError(401, "AUTH_UNAUTHENTICATED")
    }
}
