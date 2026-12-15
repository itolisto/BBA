package com.bbacore.reporting.fin

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.BeforeEach
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/** What the UC-FIN tests share: a tenant with the V41 chart and 2025 and 2026 opened, entries posted through the API, and the reads. */
abstract class ReportApiTest : AbstractApiTest() {
    protected inner class World(
        vararg permissions: String = arrayOf("report.read", "journal.post", "journal.void", "journal.read"),
    ) {
        val tenant: UUID = TestTenants.create()
        val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
        val person = TestUsers.createUser(tenant, *permissions)
        val client: TestClient = client().also { it.signIn(person.email) }

        /** A second person who voids: whoever posted a manual entry cannot void it (BR-APR-007). */
        private val voider: TestClient by lazy {
            client().also {
                it.signIn(
                    TestUsers.createUser(tenant, "journal.read", "journal.void").email,
                )
            }
        }

        init {
            LedgerSeed.openYear(tenant, 2025)
            LedgerSeed.openYear(tenant, 2026)
        }

        fun id(code: String): UUID = accounts.getValue(code)

        /** Posts [amount] cents from [credit] to [debit] on [date]; returns the entry's id. */
        fun post(
            date: String,
            debit: String,
            credit: String,
            amount: Long,
            concept: String = "Asiento de prueba",
            reference: String? = null,
        ): UUID {
            val ref = reference?.let { "\"$it\"" } ?: "null"
            val body =
                """{"date":"$date","concept":"$concept","reference":$ref,"lines":[""" +
                    """{"accountId":"${id(debit)}","description":null,"debit":$amount,"credit":0},""" +
                    """{"accountId":"${id(credit)}","description":null,"debit":0,"credit":$amount}]}"""
            val answer =
                client
                    .post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                    .andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString
            return UUID.fromString(JsonPath.read<String>(answer, "$.id"))
        }

        fun void(
            entry: UUID,
            reversalDate: String? = null,
        ) {
            val date = reversalDate?.let { ""","reversalDate":"$it"""" } ?: ""
            voider
                .post("/api/v1/journal-entries/$entry/void", """{"reason":"prueba"$date}""", mapOf("If-Match" to "\"1\""))
                .andExpect(status().isOk)
        }

        fun get(
            report: String,
            vararg query: Pair<String, String>,
        ): ResultActions = client.get("/api/v1/reports/$report", *query)

        fun json(
            report: String,
            vararg query: Pair<String, String>,
        ): String =
            get(report, *query)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString

        /** The CSV of a report as text, without the byte order mark (asserted to be there). */
        fun csv(
            report: String,
            vararg query: Pair<String, String>,
        ): String {
            val response =
                client
                    .getWith(
                        "/api/v1/reports/$report",
                        mapOf("Accept" to "text/csv"),
                        *query,
                    ).andExpect(status().isOk)
                    .andReturn()
                    .response
            val bytes = response.contentAsByteArray
            check(bytes.size >= BOM.size && bytes.take(BOM.size) == BOM.toList()) { "the file starts with a byte order mark" }
            check(response.getHeader("Content-Disposition").orEmpty().startsWith("attachment")) { "it is a download" }
            return String(bytes, BOM.size, bytes.size - BOM.size, Charsets.UTF_8)
        }

        fun exports(): List<String> = auditEvents(tenant, "report.export").map { it.after.orEmpty() }

        /**
         * The books used by the statement tests. 2025: a sale of 1 000.00 and salaries of 400.00, both in cash (result 600.00).
         * 2026: capital 10 000.00 (February); a sale of 5 000.00, a discount of 200.00 and a cost of 2 000.00 (March); salaries of
         * 800.00 on credit and other income of 300.00 (April); a financial expense of 100.00 (May). Result of 2026: 2 200.00.
         */
        fun books() {
            post("2025-06-10", CASH, SALES, 100_000)
            post("2025-07-10", SALARIES, CASH, 40_000)
            post("2026-02-05", CASH, CAPITAL, 1_000_000)
            post("2026-03-05", CASH, SALES, 500_000)
            post("2026-03-06", DISCOUNT, CASH, 20_000)
            post("2026-03-07", COST, CASH, 200_000)
            post("2026-04-05", SALARIES, SUPPLIERS, 80_000)
            post("2026-04-06", CASH, OTHER_INCOME, 30_000)
            post("2026-05-05", FINANCIAL, CASH, 10_000)
        }
    }

    /** An entry's line with the four-dimension ids the ledger's API takes (BR-JRN-013); the dimensions are optional. */
    protected data class Line(
        val code: String,
        val debit: Long = 0,
        val credit: Long = 0,
        val branch: UUID? = null,
        val costCenter: UUID? = null,
        val businessLine: UUID? = null,
    )

    protected fun World.entry(
        date: String,
        vararg lines: Line,
    ): UUID {
        fun ref(id: UUID?) = id?.let { "\"$it\"" } ?: "null"
        val body =
            """{"date":"$date","concept":"Asiento con dimensiones","reference":null,"lines":[""" +
                lines.joinToString(",") {
                    """{"accountId":"${id(it.code)}","description":null,"debit":${it.debit},"credit":${it.credit},""" +
                        """"branchId":${ref(it.branch)},"costCenterId":${ref(it.costCenter)},"businessLineId":${ref(it.businessLine)}}"""
                } + "]}"
        val answer =
            client
                .post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read<String>(answer, "$.id"))
    }

    /** A result line on [line]'s account against cash, carrying [line]'s dimensions on the result side only. */
    protected fun World.result(
        date: String,
        line: Line,
    ): UUID {
        val amount = line.debit + line.credit
        val cash = if (line.credit > 0) Line(CASH, debit = amount) else Line(CASH, credit = amount)
        return entry(date, line, cash)
    }

    /**
     * Closes [year] of [w]'s books (UC-PER-010, UC-PER-011): the year result account is named, [w]'s client requests and a second
     * person approves. [w] needs `year_close.post`; the closing entry is dated 31 December of [year].
     */
    protected fun closeYear(
        w: World,
        year: Int,
    ) {
        TestTenants.asOwner(w.tenant) {
            it.createStatement().executeUpdate(
                "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${w.tenant}', 'YEAR_RESULT', '${w.id(YEAR_RESULT)}')",
            )
        }
        val approver = client().also { it.signIn(TestUsers.createUser(w.tenant, "report.read", "journal.read", "year_close.post").email) }
        val id =
            w.client
                .post("/api/v1/year-closes", """{"year":$year}""", mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString
                .let { JsonPath.read<String>(it, "$.id") }
        approver.post("/api/v1/year-closes/$id/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
    }

    protected fun <T> read(
        json: String,
        path: String,
    ): T = JsonPath.read(json, path)

    /** A number of the answer as a Long, whatever JSON type it came as. */
    protected fun amount(
        json: String,
        path: String,
    ): Long = (JsonPath.read<Any>(json, path) as Number).toLong()

    /** The one row of the answer with that code. */
    protected fun row(
        json: String,
        list: String,
        code: String,
    ): Map<String, Any?> = JsonPath.read<List<Map<String, Any?>>>(json, "$.$list[?(@.code=='$code')]").single()

    protected fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    protected companion object {
        const val CASH = "111010101"
        const val SUPPLIERS = "211010101"
        const val CAPITAL = "311010101"
        const val SALES = "411010101"
        const val DISCOUNT = "411010501"
        const val OTHER_INCOME = "421010101"
        const val COST = "511010101"
        const val SALARIES = "612010101"
        const val YEAR_RESULT = "311040101"
        const val FINANCIAL = "613010101"
        val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }
}
