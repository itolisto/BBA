package com.bbacore.auth

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** UC-AUTH-002: Renew the session. */
class RefreshApiTest : AuthApiTest() {
    private val refreshPath = "/api/v1/auth/refresh"

    private fun signedInClient(tenant: UUID = TestTenants.create()): TestClient {
        val person = TestUsers.createPerson().also { TestUsers.addUser(it, tenant) }
        return client().also { it.signIn(person.email).andExpect(status().isOk) }
    }

    private fun TestClient.withOnlyRefreshToken(token: String): TestClient =
        TestClient(mockMvc).also { it.setCookie("bba_refresh", token, refreshPath) }

    private fun TestClient.sessionLimits(): Pair<Instant, Instant> {
        val me = get("/api/v1/me").andExpect(status().isOk)
        return Instant.parse(me.read("$.session.idleExpiresAt")) to Instant.parse(me.read("$.session.absoluteExpiresAt"))
    }

    @Test
    fun `TC-AUTH-002-01 renewal`() {
        val tenant = TestTenants.create()
        val client = signedInClient(tenant)
        val firstRefreshToken = client.cookie("bba_refresh")
        clock.advance(Duration.ofMinutes(16))
        client.get("/api/v1/me").expectError(401, "AUTH_UNAUTHENTICATED")

        val renewedAt = clock.instant()
        val response = client.post(refreshPath).andExpect(status().isNoContent)

        assertTrue(response.setCookies().any { it.startsWith("bba_access=") })
        assertNotEquals(firstRefreshToken, client.cookie("bba_refresh"))
        val (idleExpiresAt, _) = client.sessionLimits()
        assertTrue(Duration.between(renewedAt.plus(Duration.ofHours(4)), idleExpiresAt).abs() < Duration.ofSeconds(5), "$idleExpiresAt")
        val tokens = TestTenants.query(tenant, "SELECT used_at FROM auth_refresh_token ORDER BY issued_at, id")
        assertEquals(2, tokens.size)
        assertTrue(tokens[0]["used_at"] != null, "the old token is marked used")
        assertNull(tokens[1]["used_at"])
        assertEquals(0, auditEvents(tenant, "auth.session_revoked").size)
    }

    @Test
    fun `TC-AUTH-002-02 idle limit`() {
        val client = signedInClient()
        // A little under the idle limit a new access token could still be obtained; one minute past it, nothing works.
        clock.advance(Duration.ofHours(4).plusMinutes(1))

        client.get("/api/v1/probe").expectError(401, "AUTH_UNAUTHENTICATED")
        val response = client.post(refreshPath).expectError(401, "AUTH_SESSION_EXPIRED")

        val cleared = response.setCookies()
        assertTrue(cleared.any { it.startsWith("bba_access=;") && it.contains("Max-Age=0") }, cleared.toString())
        assertTrue(cleared.any { it.startsWith("bba_refresh=;") && it.contains("Max-Age=0") }, cleared.toString())
        assertNull(client.cookie("bba_refresh"))
    }

    @Test
    fun `TC-AUTH-002-03 absolute limit`() {
        val client = signedInClient()
        repeat(15) {
            clock.advance(Duration.ofMinutes(30))
            client.post(refreshPath).andExpect(status().isNoContent)
        }

        // 7 h 30 min of steady activity, then one minute past the eighth hour: the last token was otherwise valid.
        clock.advance(Duration.ofMinutes(31))

        client.post(refreshPath).expectError(401, "AUTH_SESSION_EXPIRED")
    }

    @Test
    fun `TC-AUTH-002-04 idle expiry never passes the absolute limit`() {
        val client = signedInClient()
        clock.advance(Duration.ofHours(3).plusMinutes(30))
        client.post(refreshPath).andExpect(status().isNoContent)
        clock.advance(Duration.ofHours(3).plusMinutes(30))

        client.post(refreshPath).andExpect(status().isNoContent)

        val (idleExpiresAt, absoluteExpiresAt) = client.sessionLimits()
        assertEquals(absoluteExpiresAt, idleExpiresAt)
    }

    @Test
    fun `TC-AUTH-002-05 reused token revokes the session`() {
        val tenant = TestTenants.create()
        val client = signedInClient(tenant)
        val oldToken = client.cookie("bba_refresh")!!
        client.post(refreshPath).andExpect(status().isNoContent)
        val newestToken = client.cookie("bba_refresh")!!

        client.withOnlyRefreshToken(oldToken).post(refreshPath).expectError(401, "AUTH_SESSION_EXPIRED")
        client.withOnlyRefreshToken(newestToken).post(refreshPath).expectError(401, "AUTH_SESSION_EXPIRED")

        val session = sessions(tenant).single()
        assertEquals("REUSE_DETECTED", session["revoked_reason"])
        val event = auditEvents(tenant, "auth.session_revoked").single()
        assertEquals("SYSTEM", event.actorType)
        assertEquals(session["id"], event.entityId)
        // The access token issued before the reuse is stopped by the probe at once, on any endpoint.
        client.get("/api/v1/me").expectError(401, "AUTH_UNAUTHENTICATED")
        client.get("/api/v1/probe").expectError(401, "AUTH_UNAUTHENTICATED")
    }

    @Test
    fun `TC-AUTH-002-06 no cookie`() {
        client().post(refreshPath).expectError(401, "AUTH_UNAUTHENTICATED")
    }

    @Test
    fun `TC-AUTH-002-07 deactivated user`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val person = TestUsers.createPerson()
        val userA = TestUsers.addUser(person, tenantA)
        TestUsers.addUser(person, tenantB)
        val client = client()
        client.signIn(person.email, tenantId = tenantA).andExpect(status().isOk)
        client.get("/api/v1/me").andExpect(status().isOk)

        TestUsers.setActive(tenantA, userA, active = false)

        // The access token issued earlier is refused by the probe on the very next request, on any endpoint.
        client.get("/api/v1/me").expectError(401, "AUTH_UNAUTHENTICATED")
        client.get("/api/v1/probe").expectError(401, "AUTH_UNAUTHENTICATED")
        client.post(refreshPath).expectError(401, "AUTH_SESSION_EXPIRED")
        // The same person still signs in to the other company, now their only one.
        client()
            .signIn(person.email)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.me.tenant.id").value(tenantB.toString()))
    }

    @Test
    fun `TC-AUTH-002-08 missing XSRF header`() {
        val client = signedInClient()
        client.sendXsrfHeader = false

        val refused = client.post(refreshPath).expectError(403, "CSRF_TOKEN_INVALID")

        assertTrue(refused.setCookies().isEmpty(), "the cookies are kept")
        client.sendXsrfHeader = true
        client.post(refreshPath).andExpect(status().isNoContent)
    }

    @Test
    fun `TC-AUTH-002-11 token of one tenant under another`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val client = signedInClient(tenantA)
        signedInClient(tenantB)
        val (header, payload, signature) = client.cookie("bba_refresh")!!.split(".")
        val claims = String(Base64.getUrlDecoder().decode(payload)).replace(tenantA.toString(), tenantB.toString())
        val forged =
            listOf(
                header,
                Base64.getUrlEncoder().withoutPadding().encodeToString(claims.toByteArray()),
                signature,
            ).joinToString(".")

        client.withOnlyRefreshToken(forged).post(refreshPath).expectError(401, "AUTH_UNAUTHENTICATED")

        // Tenant A's session does not exist as far as tenant B can see.
        val sessionOfA = sessions(tenantA).single()["id"]
        assertEquals(0, TestTenants.query(tenantB, "SELECT id FROM auth_session WHERE id = ?", sessionOfA).size)
        assertEquals(1, sessions(tenantB).size)
    }
}
