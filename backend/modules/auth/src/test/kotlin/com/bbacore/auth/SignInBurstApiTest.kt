package com.bbacore.auth

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * UC-AUTH-001, BR-AUTH-003 under parallel load: the limit holds for attempts that are all in flight at the same
 * moment, not only for attempts that arrive one after another.
 */
class SignInBurstApiTest : AuthApiTest() {
    @MockitoSpyBean
    private lateinit var passwords: PasswordHasher

    private fun passwordChecks() = Mockito.mockingDetails(passwords).invocations.count { it.method.name == "matches" }

    @Test
    fun `TC-AUTH-001-31 a burst of parallel attempts cannot check more passwords than the limit allows`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson().also { TestUsers.addUser(it, tenant) }
        val address = client().address
        val attempts = 60
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(attempts)
        Mockito.clearInvocations(passwords)
        val statuses =
            try {
                // Every attempt is sent at the same instant, so none has been counted yet when the others ask whether the
                // address is locked. A guess the lock lets through is a guess an attacker gets for free.
                val answers =
                    (1..attempts).map {
                        pool.submit<Int> {
                            val computer = TestClient(mockMvc, address)
                            start.await()
                            computer
                                .signIn(person.email, wrongPassword)
                                .andReturn()
                                .response.status
                        }
                    }
                start.countDown()
                answers.map { it.get(60, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        // At most five passwords were ever checked: the fifth attempt takes the last slot and locks, the rest are refused
        // before any password is looked at.
        val checked = passwordChecks()
        assertTrue(checked <= AuthPolicy.LOCK_AFTER_FAILURES, "passwords checked: $checked")
        assertEquals(AuthPolicy.LOCK_AFTER_FAILURES - 1, statuses.count { it == 401 }, statuses.toString())
        assertEquals(attempts - (AuthPolicy.LOCK_AFTER_FAILURES - 1), statuses.count { it == 429 }, statuses.toString())
        assertEquals(AuthPolicy.LOCK_AFTER_FAILURES - 1, auditEvents(tenant, "auth.sign_in_failed").size)
        assertEquals(1, auditEvents(tenant, "auth.sign_in_locked").size)
        TestClient(mockMvc, address).signIn(person.email).expectError(429, "AUTH_ACCOUNT_LOCKED")
    }
}
