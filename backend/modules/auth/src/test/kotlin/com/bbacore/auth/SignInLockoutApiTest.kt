package com.bbacore.auth

import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.util.UUID

/** UC-AUTH-001, E1 to E3: the lock of BR-AUTH-003, counted per network address whatever the email. */
class SignInLockoutApiTest : AuthApiTest() {
    private fun personWithOneCompany() =
        TestTenants.create().let { tenant ->
            tenant to
                TestUsers.createPerson().also { TestUsers.addUser(it, tenant) }
        }

    @Test
    fun `TC-AUTH-001-06 fifth failure locks`() {
        val (_, person) = personWithOneCompany()
        val client = client()

        client.failSignIn(person.email, 4)

        client
            .signIn(person.email, wrongPassword)
            .expectError(429, "AUTH_ACCOUNT_LOCKED")
            .andExpect(jsonPath("$.params.retryAfterSeconds").value(900))
            .andExpect(header().string("Retry-After", "900"))
    }

    @Test
    fun `TC-AUTH-001-07 correct password while locked`() {
        val (tenant, person) = personWithOneCompany()
        val client = client()
        client.failSignIn(person.email, 4)
        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")

        clock.advance(Duration.ofMinutes(5))
        val remaining: Int = client.signIn(person.email).expectError(429, "AUTH_ACCOUNT_LOCKED").read("$.params.retryAfterSeconds")

        assertTrue(remaining in 590..600, "remaining seconds: $remaining")
        assertEquals(0, sessions(tenant).size)
        // The refused attempt did not move the end of the lock: it ends 15 minutes after the fifth failure.
        clock.advance(Duration.ofMinutes(10).plusSeconds(1))
        client.signIn(person.email).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-001-08 lock ends`() {
        val (_, person) = personWithOneCompany()
        val client = client()
        client.failSignIn(person.email, 4)
        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")

        clock.advance(Duration.ofMinutes(15).plusSeconds(1))

        client.signIn(person.email).andExpect(status().isOk)
        // The counter is back at zero: four more failures do not lock.
        client.failSignIn(person.email, 4)
    }

    @Test
    fun `TC-AUTH-001-09 unknown email locks too`() {
        val email = "nadie-${UUID.randomUUID()}@example.test"
        val client = client()

        client.failSignIn(email, 4)

        repeat(2) { client.signIn(email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED") }
    }

    @Test
    fun `TC-AUTH-001-11 failures older than 15 minutes do not add up`() {
        val (_, person) = personWithOneCompany()
        val client = client()
        client.failSignIn(person.email, 4)

        clock.advance(Duration.ofMinutes(16))

        // This failure is number 1 again, so three more still do not lock, and the one after them does.
        client.failSignIn(person.email, 4)
        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")
    }

    @Test
    fun `TC-AUTH-001-13 audit of failure and lock`() {
        val (tenant, person) = personWithOneCompany()
        val client = client()

        client.failSignIn(person.email, 4)
        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")
        // An attempt during the lock is not audited again (E3).
        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")

        val failed = auditEvents(tenant, "auth.sign_in_failed")
        val locked = auditEvents(tenant, "auth.sign_in_locked")
        assertEquals(4, failed.size)
        assertEquals(1, locked.size)
        (failed + locked).forEach {
            assertTrue(it.after!!.contains("WRONG_PASSWORD"), it.after)
            assertFalse(it.toString().contains(wrongPassword), "the typed password is never recorded")
        }
    }

    @Test
    fun `TC-AUTH-001-20 a wrong company counts as a failure`() {
        val (tenant, person) = personWithOneCompany()
        val foreignTenant = TestTenants.create()
        val client = client()

        repeat(4) { client.signIn(person.email, tenantId = foreignTenant).expectError(401, "AUTH_INVALID_CREDENTIALS") }
        client.signIn(person.email, tenantId = foreignTenant).expectError(429, "AUTH_ACCOUNT_LOCKED")

        val events = auditEvents(tenant, "auth.sign_in_failed")
        assertEquals(4, events.size)
        events.forEach { assertTrue(it.after!!.contains("COMPANY_NOT_ALLOWED"), it.after) }
        assertEquals(0, auditEvents(foreignTenant, "auth.sign_in_failed").size, "nothing is written in the other company")
    }

    @Test
    fun `TC-AUTH-001-25 the lock is per address`() {
        val (_, person) = personWithOneCompany()
        val fromX = client().apply { address = "203.0.113.10" }
        val fromY = client().apply { address = "203.0.113.20" }
        fromX.failSignIn(person.email, 4)
        fromX.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")

        fromY.signIn(person.email).andExpect(status().isOk)

        // The success from Y did not lift the lock of X.
        fromX.signIn(person.email).expectError(429, "AUTH_ACCOUNT_LOCKED")
    }

    @Test
    fun `TC-AUTH-001-27 success does not clear the counter`() {
        val (_, person) = personWithOneCompany()
        val client = client()
        client.failSignIn(person.email, 4)

        // Someone with a valid account cannot reset the count of the address between guesses at another password.
        client.signIn(person.email).andExpect(status().isOk)

        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")
    }

    @Test
    fun `TC-AUTH-001-28 a locked address refuses every email`() {
        val (_, person) = personWithOneCompany()
        val (_, other) = personWithOneCompany()
        val fromX = client().apply { address = "203.0.113.30" }
        val fromY = client().apply { address = "203.0.113.31" }
        fromX.failSignIn(person.email, 4)
        fromX.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")

        // Another person, with the right password, from the same address.
        fromX.signIn(other.email).expectError(429, "AUTH_ACCOUNT_LOCKED")

        fromY.signIn(other.email).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-001-29 failures for different emails add up`() {
        val (_, person) = personWithOneCompany()
        val client = client()

        repeat(
            4,
        ) { client.signIn("nadie-$it-${UUID.randomUUID()}@example.test", wrongPassword).expectError(401, "AUTH_INVALID_CREDENTIALS") }

        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")
    }

    @Test
    fun `TC-AUTH-001-26 a forwarded header does not change the address`() {
        val (tenant, person) = personWithOneCompany()
        val client = client()

        repeat(4) { attempt ->
            client.extraHeaders["X-Forwarded-For"] = "192.0.2.${attempt + 1}"
            client.signIn(person.email, wrongPassword).expectError(401, "AUTH_INVALID_CREDENTIALS")
        }
        client.extraHeaders["X-Forwarded-For"] = "192.0.2.99"
        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")

        val addresses = (auditEvents(tenant, "auth.sign_in_failed") + auditEvents(tenant, "auth.sign_in_locked")).map { it.ip }
        assertEquals(List(5) { client.address }, addresses)
    }

    @Test
    fun `BR-AUTH-003 an IPv6 address counts by its 64-bit network`() {
        val (_, person) = personWithOneCompany()
        val client = client()

        (1..4).forEach { host ->
            client.address = "2001:db8:aa:bb::$host"
            client.signIn(person.email, wrongPassword).expectError(401, "AUTH_INVALID_CREDENTIALS")
        }
        client.address = "2001:db8:aa:bb:1:2:3:4"
        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")

        // Another /64 is another network.
        client.address = "2001:db8:aa:cc::1"
        client.signIn(person.email).andExpect(status().isOk)
    }
}
