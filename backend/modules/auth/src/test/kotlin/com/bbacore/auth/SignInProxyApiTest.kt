package com.bbacore.auth

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Test
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.concurrent.atomic.AtomicInteger

/**
 * UC-AUTH-001 behind a load balancer: every client test connects from a 198.18.0.0/15 address, which this class
 * declares to be its trusted proxy (`bba.http.trusted-proxies`), as a deployment does.
 */
@TestPropertySource(properties = ["bba.http.trusted-proxies=198.18.0.0/15"])
class SignInProxyApiTest : AuthApiTest() {
    private val computers = AtomicInteger(1)

    /** A computer behind the balancer: the connection is the balancer's, the real address is in the header. */
    private fun computerBehind(balancer: TestClient): TestClient =
        TestClient(mockMvc, balancer.address).apply {
            val n = computers.getAndIncrement()
            extraHeaders["X-Forwarded-For"] = "10.77.${n shr 8}.${n and 0xFF}"
        }

    @Test
    fun `TC-AUTH-001-30 behind a trusted proxy the lock is per forwarded client address`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson().also { TestUsers.addUser(it, tenant) }
        val balancer = client()
        val first = computerBehind(balancer)
        val second = computerBehind(balancer)
        val unforwarded = client().apply { address = balancer.address }

        first.failSignIn(person.email, 4)
        first.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")

        // A second computer behind the same balancer is not locked out with it.
        second.signIn(person.email).andExpect(status().isOk)
        // Nor is a request that carries no forwarded address: it counts as the balancer's own.
        unforwarded.signIn(person.email).andExpect(status().isOk)
        // The first computer is still locked, whatever the password.
        first.signIn(person.email).expectError(429, "AUTH_ACCOUNT_LOCKED")
    }
}
