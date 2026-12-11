package com.bbacore.sales.bil

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.BeforeEach
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/** Slice 21a's api tests: the clock on 2026-12-01 in Guatemala (November's periods ended), a company and its standard contract. */
abstract class BillingTestBase : AbstractApiTest() {
    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    internal fun company() = BillingCompany { tenant, codes -> signedIn(tenant, *codes) }

    /**
     * TC-BIL-004-02's contract `CT-1` (`QUINCENAL`): post A (1) and post B (2) of 360 h a month at Q102.57 an hour, a rental (3) of
     * 2 units at Q450.00; in November's first quincena post A has 170 h of turns and 20 h of relief (190 h), post B 150 h of turns.
     */
    internal inner class Standard(
        val c: BillingCompany = company(),
        validateQ1: Boolean = true,
    ) {
        val customer = c.customer()
        val contract = c.contract(customer, "CT-1")
        val postA = c.post(contract, 1)
        val postB = c.post(contract, 2)
        val rental = c.rental(contract, 3, 2_000)
        val guardA = c.guard("G-1", postA)
        val guardB = c.guard("G-2", postB)
        val q1Rows: Array<String> =
            (
                (1..7).map { c.row(guardA, contract, 1, "2026-11-%02d".format(it)) } +
                    c.row(guardA, contract, 1, "2026-11-08", hours = 2_000) +
                    (1..6).map { c.row(guardB, contract, 2, "2026-11-%02d".format(it)) } +
                    c.row(guardB, contract, 2, "2026-11-07", hours = 6_000) +
                    c.row(guardB, contract, 1, "2026-11-09", hours = 20_000, kind = "RELEVO")
            ).toTypedArray()
        val q1: String? = if (validateQ1) c.validated("Q1", "2026-11", *q1Rows) else null

        fun generate(
            month: String = "2026-11",
            half: String? = "Q1",
            contracts: List<UUID>? = null,
            by: TestClient = c.preparer,
        ): ResultActions = generate(c, month, half, contracts, by)
    }

    internal fun generate(
        c: BillingCompany,
        month: String = "2026-11",
        half: String? = "Q1",
        contracts: List<UUID>? = null,
        by: TestClient = c.preparer,
    ): ResultActions =
        by.post(
            BATCHES,
            """{"month":"$month","half":${half?.let { "\"$it\"" }},"contractIds":${contracts?.joinToString(
                ",",
                "[",
                "]",
            ) { "\"$it\"" }}}""",
            BillingCompany.key(),
        )

    /** The pre-invoice of a generation's answer. */
    internal fun ResultActions.billId(index: Int = 0): String = read("$.bills[$index].id")

    internal fun bill(
        c: BillingCompany,
        id: String,
    ): ResultActions = c.reader.get("$BILLS/$id").andExpect(status().isOk)

    internal fun version(
        c: BillingCompany,
        id: String,
    ): Int = bill(c, id).read("$.version")

    internal fun review(
        c: BillingCompany,
        id: String,
        by: TestClient = c.reviewer,
    ): ResultActions =
        by.post("$BILLS/review", """{"bills":[{"id":"$id","version":${version(c, id)}}]}""", emptyMap()).andExpect(status().isOk)

    internal fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    internal fun ResultActions.fieldErrors(): Set<Pair<String, String>> {
        val body = body()
        return JsonPath
            .read<List<String>>(body, "$.fieldErrors[*].field")
            .zip(JsonPath.read<List<String>>(body, "$.fieldErrors[*].code"))
            .toSet()
    }

    internal fun ifMatch(version: Any) = mapOf("If-Match" to "\"$version\"")

    internal companion object {
        const val BASE = "/api/v1/billing"
        const val EXTRAS = "$BASE/extra-services"
        const val BATCHES = "$BASE/batches"
        const val BILLS = "$BASE/bills"
        const val COVERAGE = "$BASE/coverage"
    }
}
