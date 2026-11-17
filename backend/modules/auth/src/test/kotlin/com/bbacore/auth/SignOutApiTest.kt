package com.bbacore.auth

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.util.UUID

/** UC-AUTH-003: Sign out. */
class SignOutApiTest : AuthApiTest() {
    private val signOutPath = "/api/v1/auth/sign-out"
    private val refreshPath = "/api/v1/auth/refresh"

    private fun signedInUser(tenant: UUID): Pair<TestClient, UUID> {
        val person = TestUsers.createPerson()
        val user = TestUsers.addUser(person, tenant)
        return client().also { it.signIn(person.email).andExpect(status().isOk) } to user
    }

    @Test
    fun `TC-AUTH-003-02 session is revoked`() {
        val tenant = TestTenants.create()
        val (client, _) = signedInUser(tenant)
        val accessToken = client.cookie("bba_access")!!
        val refreshToken = client.cookie("bba_refresh")!!

        val response = client.post(signOutPath).andExpect(status().isNoContent)

        val cleared = response.setCookies()
        assertTrue(cleared.any { it.startsWith("bba_access=;") && it.contains("Max-Age=0") }, cleared.toString())
        assertTrue(cleared.any { it.startsWith("bba_refresh=;") && it.contains("Max-Age=0") }, cleared.toString())
        assertEquals("SIGNED_OUT", sessions(tenant).single()["revoked_reason"])
        val oldBrowser =
            client().apply {
                setCookie("bba_access", accessToken, "/api/v1")
                setCookie("bba_refresh", refreshToken, refreshPath)
            }
        oldBrowser.get("/api/v1/me").expectError(401, "AUTH_UNAUTHENTICATED")
        // Any endpoint, not only the one that reads the session: the probe of every request stops the token.
        oldBrowser.get("/api/v1/probe").expectError(401, "AUTH_UNAUTHENTICATED")
        oldBrowser.post(refreshPath).expectError(401, "AUTH_SESSION_EXPIRED")
    }

    @Test
    fun `TC-AUTH-003-03 audit`() {
        val tenant = TestTenants.create()
        val (client, user) = signedInUser(tenant)

        client.post(signOutPath).andExpect(status().isNoContent)

        val event = auditEvents(tenant, "auth.sign_out").single()
        assertEquals("USER", event.actorType)
        assertEquals(user, event.actorId)
        assertEquals("auth_session", event.entityType)
        assertEquals(sessions(tenant).single()["id"], event.entityId)
    }

    @Test
    fun `TC-AUTH-003-04 expired access token`() {
        val tenant = TestTenants.create()
        val (client, _) = signedInUser(tenant)
        clock.advance(Duration.ofMinutes(16))
        client.get("/api/v1/me").expectError(401, "AUTH_UNAUTHENTICATED")

        client.post(signOutPath).andExpect(status().isNoContent)

        assertEquals("SIGNED_OUT", sessions(tenant).single()["revoked_reason"])
        assertEquals(1, auditEvents(tenant, "auth.sign_out").size)
    }

    @Test
    fun `TC-AUTH-003-05 repeated sign-out`() {
        val tenant = TestTenants.create()
        val (client, _) = signedInUser(tenant)
        val accessToken = client.cookie("bba_access")!!
        client.post(signOutPath).andExpect(status().isNoContent)

        // Once with the old cookie again, once with no cookie at all, once with a token that is not ours.
        client.setCookie("bba_access", accessToken, "/api/v1")
        client.post(signOutPath).andExpect(status().isNoContent)
        client.post(signOutPath).andExpect(status().isNoContent)
        client.setCookie("bba_access", "not.a.token", "/api/v1")
        client.post(signOutPath).andExpect(status().isNoContent)

        assertEquals(1, auditEvents(tenant, "auth.sign_out").size)
    }

    @Test
    fun `TC-AUTH-003-06 missing XSRF header`() {
        val tenant = TestTenants.create()
        val (client, _) = signedInUser(tenant)
        client.sendXsrfHeader = false

        client.post(signOutPath).expectError(403, "CSRF_TOKEN_INVALID")

        assertNull(sessions(tenant).single()["revoked_reason"])
        client.get("/api/v1/me").andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-003-07 only the own session ends`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val (clientA, _) = signedInUser(tenantA)
        val (clientB, _) = signedInUser(tenantB)

        clientA.post(signOutPath).andExpect(status().isNoContent)

        clientB.post(refreshPath).andExpect(status().isNoContent)
        clientB.get("/api/v1/me").andExpect(status().isOk)
        assertNull(sessions(tenantB).single()["revoked_reason"])
    }
}
