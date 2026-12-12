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
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.util.UUID

/** UC-INT-018 (slice 16b stage 1, BR-INT-014): the correction of a stored rate, a void by another person and a new rate. */
class ExchangeRateVoidApiTest : AbstractApiTest() {
    @Autowired private lateinit var rates: ExchangeRates

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private val path = "/api/v1/exchange-rates"

    private fun today() = BusinessDate.today(clock)

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(jsonPath: String): T = JsonPath.read(body(), jsonPath)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun TestClient.record(
        rate: String,
        date: java.time.LocalDate = today(),
    ): ResultActions =
        post(
            path,
            """{"currency":"USD","rateDate":"$date","rate":"$rate","source":"BANGUAT"}""",
            mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
        )

    private fun TestClient.void(
        id: String,
        version: Int = 1,
        reason: String = "Cifra mal digitada",
    ): ResultActions = post("$path/$id/void", """{"reason":"$reason"}""", mapOf("If-Match" to "\"$version\""))

    @Test
    fun `TC-INT-018-01 a rate is voided by another person and typed again`() {
        val tenant = TestTenants.create()
        val typist = signedIn(tenant, "exchange_rate.create")
        val other = signedIn(tenant, "exchange_rate.create")
        val id = typist.record("75.5").andExpect(status().isCreated).read<String>("$.id")

        // E4: whoever typed it cannot void it.
        typist.void(id).expectError(422, "JRN_VOID_BY_AUTHOR").andExpect(jsonPath("$.params.document").value("EXCHANGE_RATE"))
        // E1, E2: the version and the reason.
        other.post("$path/$id/void", """{"reason":"Cifra mal digitada"}""").andExpect(status().`is`(428))
        other.void(id, reason = "ab").andExpect(status().isBadRequest)
        other.void(id, version = 7).expectError(412, "VERSION_CONFLICT")

        // The void: ACTIVE to VOIDED, its version up, who and why.
        val voided = other.void(id).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("VOIDED", voided.read<String>("$.status"))
        assertEquals("Cifra mal digitada", voided.read<String>("$.voidReason"))
        assertTrue(voided.read<String?>("$.voidedAt") != null)
        // E3: twice.
        other.void(id, version = 2).expectError(409, "INT_RATE_VOIDED")

        // A voided rate is no rate: the lookup finds none, and the date takes the retyped one.
        assertNull(tenantTransaction.execute(tenant) { rates.on(today()) })
        typist.record("7.55").andExpect(status().isCreated)
        assertEquals(BigDecimal("7.550000"), tenantTransaction.execute(tenant) { rates.on(today()) }?.rate)
        // Both rows stay in the list, the voided one marked.
        val list = typist.get(path).andExpect(status().isOk)
        assertEquals(listOf("ACTIVE", "VOIDED"), list.read<List<String>>("$.items[*].status").sorted())
        // An unknown id, and a rate of another company.
        other.void(UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
        val foreigner = signedIn(TestTenants.create(), "exchange_rate.create")
        foreigner.void(id, version = 2).expectError(404, "RESOURCE_NOT_FOUND")
        // The permission.
        signedIn(tenant).void(id, version = 2).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-INT-018-02 the database keeps a rate's void`() {
        val tenant = TestTenants.create()
        val typist = signedIn(tenant, "exchange_rate.create")
        val id = typist.record("7.5").andExpect(status().isCreated).read<String>("$.id")

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val message = TestTenants.ownerAttempt(tenant, *sql)
            assertTrue(message?.contains(expect) == true, "'$expect' in: $message")
        }
        // A void names its three columns and nothing else changes with it.
        refused("exchange_rate_void_ck", "UPDATE exchange_rate SET status = 'VOIDED', version = 2 WHERE id = '$id'")
        refused(
            "changes only by its void",
            "UPDATE exchange_rate SET status = 'VOIDED', voided_at = now(), voided_by = gen_random_uuid(), void_reason = 'x y z', " +
                "rate = 8, version = 2 WHERE id = '$id'",
        )
        refused("changes only by its void", "UPDATE exchange_rate SET rate = 8, version = 2 WHERE id = '$id'")
        refused(
            "changes only by its void",
            "UPDATE exchange_rate SET status = 'VOIDED', voided_at = now(), voided_by = gen_random_uuid(), void_reason = 'x y z' " +
                "WHERE id = '$id'",
        )
        refused(
            "exchange_rate_void_reason_ck",
            "UPDATE exchange_rate SET status = 'VOIDED', voided_at = now(), voided_by = gen_random_uuid(), void_reason = 'x', " +
                "version = 2 WHERE id = '$id'",
        )
        refused("never deleted", "DELETE FROM exchange_rate WHERE id = '$id'")
        // The void itself, committed, then nothing more.
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use {
                it.execute(
                    "UPDATE exchange_rate SET status = 'VOIDED', voided_at = now(), voided_by = gen_random_uuid(), " +
                        "void_reason = 'x y z', version = 2 WHERE id = '$id'",
                )
            }
        }
        refused("voided rate does not change", "UPDATE exchange_rate SET rate = 8, version = 3 WHERE id = '$id'")
        // The date is free for a new rate; two active rates of a date are not.
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use {
                it.execute(
                    "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source) " +
                        "SELECT gen_random_uuid(), tenant_id, currency, rate_date, 7.6, 'BANGUAT' FROM exchange_rate WHERE id = '$id'",
                )
            }
        }
        refused(
            "exchange_rate_date_uq",
            "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source) " +
                "SELECT gen_random_uuid(), tenant_id, currency, rate_date, 7.7, 'BANGUAT' FROM exchange_rate WHERE id = '$id'",
        )
    }
}
