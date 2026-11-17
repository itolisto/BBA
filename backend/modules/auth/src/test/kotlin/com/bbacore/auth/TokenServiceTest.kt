package com.bbacore.auth

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** The session tokens and their signing key (ADR-0006). Plain unit tests: no database, no application. */
class TokenServiceTest {
    private fun pem(bits: Int = 2048): String {
        val key =
            KeyPairGenerator
                .getInstance("RSA")
                .apply { initialize(bits) }
                .generateKeyPair()
                .private
        val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(key.encoded)
        return "-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\n"
    }

    private fun service(privateKey: String? = pem()) = TokenService(AuthProperties(jwt = AuthProperties.Jwt(privateKey = privateKey)))

    private val claims = AccessClaims(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
    private val now: Instant = Instant.parse("2026-11-13T12:00:00Z")

    @Test
    fun `a configured key signs tokens that the same key verifies`() {
        val key = pem()
        val issuer = service(key)
        val anotherInstance = service(key)

        val token = issuer.issueAccess(claims, now)

        assertEquals(claims, anotherInstance.verifyAccess(token, now.plusSeconds(60)))
    }

    @Test
    fun `without a key the application refuses to start, unless a start-up key is allowed`() {
        val failure = assertThrows(IllegalStateException::class.java) { service(privateKey = null) }
        assertTrue(failure.message!!.contains("bba.auth.jwt.private-key"), failure.message)
        assertThrows(IllegalStateException::class.java) { service(privateKey = "  ") }

        TokenService(AuthProperties(jwt = AuthProperties.Jwt(ephemeralKey = true))).issueAccess(claims, now)
    }

    @Test
    fun `a key under 2048 bits is refused`() {
        assertThrows(IllegalStateException::class.java) { service(pem(bits = 1024)) }
    }

    @Test
    fun `an access token ends after 15 minutes, except for signing out`() {
        val tokens = service()
        val token = tokens.issueAccess(claims, now)

        assertEquals(claims, tokens.verifyAccess(token, now.plusSeconds(15 * 60 - 1)))
        assertNull(tokens.verifyAccess(token, now.plusSeconds(15 * 60)))
        assertEquals(claims, tokens.verifyAccess(token, now.plusSeconds(3600), allowExpired = true))
    }

    @Test
    fun `a token signed by another key is refused`() {
        val token = service().issueAccess(claims, now)

        assertNull(service().verifyAccess(token, now))
    }

    @Test
    fun `a refresh token is not an access token, and the other way round`() {
        val tokens = service()
        val refreshClaims = RefreshClaims(claims.tenantId, claims.sessionId, UUID.randomUUID())
        val refresh = tokens.issueRefresh(refreshClaims, now, now.plusSeconds(4 * 3600))
        val access = tokens.issueAccess(claims, now)

        assertEquals(refreshClaims, tokens.verifyRefresh(refresh))
        assertNull(tokens.verifyAccess(refresh, now))
        assertNull(tokens.verifyRefresh(access))
    }

    @Test
    fun `an unsigned token and a token with a changed payload are refused`() {
        val tokens = service()
        val (header, payload, signature) = tokens.issueAccess(claims, now).split(".")
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val unsignedHeader = encoder.encodeToString("""{"alg":"none"}""".toByteArray())
        val otherTenant = String(Base64.getUrlDecoder().decode(payload)).replace(claims.tenantId.toString(), UUID.randomUUID().toString())

        assertNull(tokens.verifyAccess("$unsignedHeader.$payload.", now))
        assertNull(tokens.verifyAccess("$header.${encoder.encodeToString(otherTenant.toByteArray())}.$signature", now))
        assertNull(tokens.verifyAccess("not a token", now))
    }
}
