package com.bbacore.auth

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.UUID

/** What a verified access token says: the tenant, the user of that tenant and the session. */
internal data class AccessClaims(
    val tenantId: UUID,
    val userId: UUID,
    val sessionId: UUID,
)

/** What a verified refresh token says. Whether it still works is decided by its row, not by the token. */
internal data class RefreshClaims(
    val tenantId: UUID,
    val sessionId: UUID,
    val tokenId: UUID,
)

/**
 * Signs and verifies the two session tokens (ADR-0006): RS256, an asymmetric key. A token carries ids only;
 * permissions are read on every request, so a change bites at once.
 *
 * A token is accepted only if its algorithm is RS256, its signature is ours and its `use` claim is the
 * expected one, so a refresh token can never pass as an access token or the other way round.
 */
@Component
internal class TokenService(
    properties: AuthProperties,
) {
    private val log = LoggerFactory.getLogger(TokenService::class.java)
    private val privateKey: RSAPrivateCrtKey = loadKey(properties.jwt)
    private val signer = RSASSASigner(privateKey)
    private val verifier =
        RSASSAVerifier(
            KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(privateKey.modulus, privateKey.publicExponent)) as RSAPublicKey,
        )

    fun issueAccess(
        claims: AccessClaims,
        now: Instant,
    ): String =
        sign(
            JWTClaimsSet
                .Builder()
                .subject(claims.userId.toString())
                .claim(TENANT, claims.tenantId.toString())
                .claim(SESSION, claims.sessionId.toString())
                .claim(USE, USE_ACCESS)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(AuthPolicy.ACCESS_TOKEN_TTL)))
                .build(),
        )

    fun issueRefresh(
        claims: RefreshClaims,
        now: Instant,
        expiresAt: Instant,
    ): String =
        sign(
            JWTClaimsSet
                .Builder()
                .jwtID(claims.tokenId.toString())
                .claim(TENANT, claims.tenantId.toString())
                .claim(SESSION, claims.sessionId.toString())
                .claim(USE, USE_REFRESH)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .build(),
        )

    /**
     * The claims of an access token of ours that has not expired at [now], or null.
     * [allowExpired] is for sign-out only: an expired token may still end its own session (UC-AUTH-003, A1).
     */
    fun verifyAccess(
        token: String,
        now: Instant,
        allowExpired: Boolean = false,
    ): AccessClaims? {
        val claims = verified(token, USE_ACCESS) ?: return null
        val expiresAt = claims.expirationTime?.toInstant() ?: return null
        if (!allowExpired && !now.isBefore(expiresAt)) return null
        return AccessClaims(
            tenantId = uuid(claims.getStringClaim(TENANT)) ?: return null,
            userId = uuid(claims.subject) ?: return null,
            sessionId = uuid(claims.getStringClaim(SESSION)) ?: return null,
        )
    }

    /** The claims of a refresh token of ours, or null. Its limits are checked against its row (UC-AUTH-002). */
    fun verifyRefresh(token: String): RefreshClaims? {
        val claims = verified(token, USE_REFRESH) ?: return null
        return RefreshClaims(
            tenantId = uuid(claims.getStringClaim(TENANT)) ?: return null,
            sessionId = uuid(claims.getStringClaim(SESSION)) ?: return null,
            tokenId = uuid(claims.jwtid) ?: return null,
        )
    }

    private fun sign(claims: JWTClaimsSet): String = SignedJWT(JWSHeader(JWSAlgorithm.RS256), claims).apply { sign(signer) }.serialize()

    private fun verified(
        token: String,
        use: String,
    ): JWTClaimsSet? =
        runCatching {
            val jwt = SignedJWT.parse(token)
            if (jwt.header.algorithm != JWSAlgorithm.RS256 || !jwt.verify(verifier)) return null
            jwt.jwtClaimsSet.takeIf { it.getStringClaim(USE) == use }
        }.getOrNull()

    private fun uuid(text: String?): UUID? = text?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun loadKey(jwt: AuthProperties.Jwt): RSAPrivateCrtKey {
        val pem = jwt.privateKey?.takeIf { it.isNotBlank() }
        if (pem != null) {
            val der = Base64.getMimeDecoder().decode(pem.lines().filterNot { it.startsWith("-----") }.joinToString(""))
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der)) as RSAPrivateCrtKey
            check(key.modulus.bitLength() >= MIN_KEY_BITS) { "bba.auth.jwt.private-key: the RSA key must have at least $MIN_KEY_BITS bits" }
            return key
        }
        check(jwt.ephemeralKey) {
            "bba.auth.jwt.private-key is not set. Configure the signing key, or set bba.auth.jwt.ephemeral-key=true " +
                "for local development only."
        }
        log.warn("Session tokens are signed with a key made at start-up: every restart ends every session. Development only.")
        return KeyPairGenerator
            .getInstance("RSA")
            .apply { initialize(MIN_KEY_BITS) }
            .generateKeyPair()
            .private as RSAPrivateCrtKey
    }

    private companion object {
        const val TENANT = "tid"
        const val SESSION = "sid"
        const val USE = "use"
        const val USE_ACCESS = "access"
        const val USE_REFRESH = "refresh"
        const val MIN_KEY_BITS = 2048
    }
}
