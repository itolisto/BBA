package com.bbacore.auth

import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.stereotype.Component
import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.HexFormat
import java.util.Locale
import java.util.UUID

internal fun sha256(text: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

/** Argon2id (UseCase-AUTH.md, "Entities"). The cost is in the hash itself, so old hashes keep verifying when it is raised. */
@Component
internal class PasswordHasher(
    properties: AuthProperties,
) {
    private val encoder =
        Argon2PasswordEncoder(
            SALT_BYTES,
            HASH_BYTES,
            properties.argon2.parallelism,
            properties.argon2.memoryKib,
            properties.argon2.iterations,
        )

    /**
     * The hash an unknown email is verified against, so that refusing it costs the same as refusing a wrong
     * password (BR-AUTH-004). It is the hash of a random value nobody knows.
     */
    val dummyHash: String = hash(Base64.getEncoder().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes)))

    fun hash(password: String): String = encoder.encode(password)!!

    fun matches(
        password: String,
        hash: String,
    ): Boolean = encoder.matches(password, hash)

    private companion object {
        const val SALT_BYTES = 16
        const val HASH_BYTES = 32
    }
}

/** BR-AUTH-001: the email identifies the person after trimming and lower-casing. */
internal fun normaliseEmail(email: String): String = email.trim().lowercase(Locale.ROOT)

/**
 * The key failures are counted under (BR-AUTH-003): the network address alone, whatever the email. Only a
 * SHA-256 of it is stored.
 *
 * An IPv6 address counts by its /64 network: one subscriber holds a whole /64 and could otherwise take a new
 * address for every attempt.
 */
internal object ThrottleKey {
    private val ipv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    private val ipv6 = Regex("^[0-9a-fA-F:.]{2,45}$")

    fun of(address: String): ByteArray = of(AuthPolicy.SIGN_IN, address)

    /** The key of [limit]'s count for [address]: the purpose keeps the counts apart (BR-AUTH-008). */
    fun of(
        limit: ThrottleLimit,
        address: String,
    ): ByteArray = sha256("${limit.purpose}\n${network(address)}")

    fun network(address: String): String {
        if (ipv4.matches(address)) return address
        if (":" in address && ipv6.matches(address)) {
            val bytes = runCatching { InetAddress.getByName(address).address }.getOrNull()
            if (bytes != null && bytes.size == IPV6_BYTES) return HexFormat.of().formatHex(bytes, 0, IPV6_BYTES / 2) + "/64"
        }
        return address
    }

    private const val IPV6_BYTES = 16
}

/** [passwordHash] is null for a person invited who has not set a password yet (UC-AUTH-007). */
internal data class Identity(
    val id: UUID,
    val passwordHash: String?,
)

/** A company where the person is an active user (BR-AUTH-005). */
internal data class Membership(
    val tenantId: UUID,
    val tenantName: String,
    val userId: UUID,
)

/**
 * What claiming an attempt for an address answered (BR-AUTH-003).
 *
 * [granted] is false when the address was already locked: nothing was claimed and the password is not to be checked
 * (UC-AUTH-001, E3). Otherwise [attempts] counts this one, and an attempt that makes it [AuthPolicy.LOCK_AFTER_FAILURES]
 * has just locked the address until [lockedUntil].
 */
internal data class Reservation(
    val attempts: Int,
    val lockedUntil: Instant?,
    val granted: Boolean,
)

/**
 * The platform-level data of sign-in, which lives outside tenant RLS (ADR-0004, amended 2026-11-12): the
 * person behind an email, the companies of a person, and the failure counter of each address. The application role has no
 * privilege on those tables; each call here is one of the database functions that return the rows of one
 * email, one person or one address. None of them needs a tenant bound.
 */
@Component
internal class IdentityDirectory(
    private val jdbc: JdbcClient,
) {
    fun findIdentity(normalisedEmail: String): Identity? =
        jdbc
            .sql("SELECT identity_id, password_hash FROM auth_find_identity(:email)")
            .param("email", normalisedEmail)
            .query { row, _ -> Identity(row.getObject("identity_id", UUID::class.java), row.getString("password_hash")) }
            .optional()
            .orElse(null)

    /** Ordered by company name, then id: the order of the chooser. */
    fun listMemberships(identityId: UUID): List<Membership> =
        jdbc
            .sql("SELECT tenant_id, tenant_name, user_id FROM auth_list_memberships(:identityId)")
            .param("identityId", identityId)
            .query { row, _ ->
                Membership(
                    row.getObject("tenant_id", UUID::class.java),
                    row.getString("tenant_name"),
                    row.getObject("user_id", UUID::class.java),
                )
            }.list()

    /**
     * Claims one attempt for the address, atomically, before the password is looked at: attempts that are all in flight
     * at the same moment cannot each be told "not locked" (BR-AUTH-003).
     */
    fun reserveAttempt(
        key: ByteArray,
        now: Instant,
        limit: ThrottleLimit = AuthPolicy.SIGN_IN,
    ): Reservation =
        jdbc
            .sql(
                """
                SELECT attempt_count, lock_end, granted
                FROM auth_throttle_reserve(
                  :key, :now, :maxAttempts, make_interval(secs => :windowSeconds), make_interval(secs => :lockSeconds))
                """.trimIndent(),
            ).param("key", key)
            .param("now", now.toSqlTimestamp())
            .param("maxAttempts", limit.attempts)
            .param("windowSeconds", limit.window.seconds)
            .param("lockSeconds", limit.lock.seconds)
            .query { row, _ -> Reservation(row.getInt("attempt_count"), row.instantOrNull("lock_end"), row.getBoolean("granted")) }
            .single()

    /**
     * Gives back the attempt claimed by [reserveAttempt], when the password was right or the request failed through no
     * fault of the caller. It frees one slot only: nothing can forget the failures that stay counted.
     */
    fun releaseAttempt(
        key: ByteArray,
        limit: ThrottleLimit = AuthPolicy.SIGN_IN,
    ) {
        jdbc
            .sql("SELECT auth_throttle_release(:key, :maxAttempts)")
            .param("key", key)
            .param("maxAttempts", limit.attempts)
            .query { _, _ -> Unit }
            .list()
    }
}
