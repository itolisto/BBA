package com.bbacore.auth

import com.bbacore.platform.api.persistence.toSqlTimestamp
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** The two kinds of link sent by email (BR-AUTH-007). */
internal enum class LinkKind { INVITE, RESET }

/** What `auth_link_use` answered. */
internal enum class LinkUse { USED, INVALID, PASSWORD_EXISTS, PASSWORD_REQUIRED }

/** A token in an email and the hash that is all the database keeps of it (ADR-0014). */
internal class LinkToken private constructor(
    val value: String,
) {
    val hash: ByteArray get() = sha256(value)

    companion object {
        private val random = SecureRandom()

        /** 256 random bits, base64url without padding: 43 characters. */
        fun generate(): LinkToken = LinkToken(Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes)))

        /** The hash of a token a person sent back; any text, since an unknown one just finds nothing. */
        fun hashOf(value: String): ByteArray = sha256(value)
    }
}

/** A live link (`auth_link_find`). [tenantId], [tenantName] and [userId] are set for an invitation only. */
internal data class LiveLink(
    val identityId: UUID,
    val email: String,
    val hasPassword: Boolean,
    val tenantId: UUID?,
    val tenantName: String?,
    val userId: UUID?,
)

/** One of a person's users, in any state (`auth_person_users`). */
internal data class PersonUser(
    val tenantId: UUID,
    val userId: UUID,
    val active: Boolean,
)

/** A stored hash of the person and whether it is the current one (`auth_password_hashes`). */
internal data class StoredHash(
    val hash: String,
    val current: Boolean,
)

/**
 * The platform-level data of people, links and passwords outside RLS (V20261120150000). Each method is one definer function;
 * the application has no privilege on the tables themselves. A password is set only together with its proof: the link being
 * used ([useLink]) or the hash the current password was just verified against ([changePassword]).
 */
@Component
internal class PersonDirectory(
    private val jdbc: JdbcClient,
) {
    /** The person with [normalisedEmail], made with no password when there is none (UC-AUTH-007 step 6). */
    fun ensureIdentity(normalisedEmail: String): Pair<UUID, Boolean> =
        jdbc
            .sql("SELECT identity_id, has_password FROM auth_ensure_identity(:email)")
            .param("email", normalisedEmail)
            .query { row, _ -> row.getObject("identity_id", UUID::class.java) to row.getBoolean("has_password") }
            .single()

    fun hasPassword(identityId: UUID): Boolean =
        jdbc
            .sql("SELECT auth_identity_has_password(:id)")
            .param("id", identityId)
            .query(Boolean::class.java)
            .single()

    /** The current hash and the previous ones, newest first, at most [AuthPolicy.PASSWORD_HISTORY] (BR-AUTH-002). */
    fun passwordHashes(identityId: UUID): List<StoredHash> =
        jdbc
            .sql("SELECT password_hash, is_current FROM auth_password_hashes(:id)")
            .param("id", identityId)
            .query { row, _ -> StoredHash(row.getString("password_hash"), row.getBoolean("is_current")) }
            .list()

    /** False when the per-person limit refused a reset link (BR-AUTH-008); nothing is written then. */
    fun issueLink(
        token: LinkToken,
        kind: LinkKind,
        identityId: UUID,
        tenantId: UUID?,
        userId: UUID?,
        now: Instant,
        expiresAt: Instant,
        maxPerHour: Int?,
    ): Boolean =
        jdbc
            .sql(
                "SELECT auth_link_issue(:hash, :kind, :identityId, CAST(:tenantId AS uuid), CAST(:userId AS uuid), :now, :expiresAt, " +
                    "CAST(:maxPerHour AS integer))",
            ).param("hash", token.hash)
            .param("kind", kind.name)
            .param("identityId", identityId)
            .param("tenantId", tenantId?.toString())
            .param("userId", userId?.toString())
            .param("now", now.toSqlTimestamp())
            .param("expiresAt", expiresAt.toSqlTimestamp())
            .param("maxPerHour", maxPerHour)
            .query(Boolean::class.java)
            .single()

    fun findLink(
        tokenHash: ByteArray,
        kind: LinkKind,
        now: Instant,
    ): LiveLink? =
        jdbc
            .sql("SELECT identity_id, email, has_password, tenant_id, tenant_name, user_id FROM auth_link_find(:hash, :kind, :now)")
            .param("hash", tokenHash)
            .param("kind", kind.name)
            .param("now", now.toSqlTimestamp())
            .query { row, _ ->
                LiveLink(
                    identityId = row.getObject("identity_id", UUID::class.java),
                    email = row.getString("email"),
                    hasPassword = row.getBoolean("has_password"),
                    tenantId = row.getObject("tenant_id", UUID::class.java),
                    tenantName = row.getString("tenant_name"),
                    userId = row.getObject("user_id", UUID::class.java),
                )
            }.optional()
            .orElse(null)

    /**
     * Uses a live link once; with [newHash], sets the password it was sent for (an invitation only while the person has none).
     * An invitation's user is accepted by the same call: the application cannot accept one any other way.
     */
    fun useLink(
        tokenHash: ByteArray,
        kind: LinkKind,
        now: Instant,
        newHash: String?,
    ): LinkUse =
        LinkUse.valueOf(
            jdbc
                .sql("SELECT auth_link_use(:hash, :kind, :now, CAST(:newHash AS text))")
                .param("hash", tokenHash)
                .param("kind", kind.name)
                .param("now", now.toSqlTimestamp())
                .param("newHash", newHash)
                .query(String::class.java)
                .single(),
        )

    /** Compare-and-set: false when the current hash is no longer [verifiedHash] (a reset came in between). */
    fun changePassword(
        identityId: UUID,
        verifiedHash: String,
        newHash: String,
        now: Instant,
    ): Boolean =
        jdbc
            .sql("SELECT auth_change_password(:id, :verified, :new, :now)")
            .param("id", identityId)
            .param("verified", verifiedHash)
            .param("new", newHash)
            .param("now", now.toSqlTimestamp())
            .query(Boolean::class.java)
            .single()

    /** Ends the live invitation of a user of the bound company (UC-AUTH-008). */
    fun endInvitations(
        tenantId: UUID,
        userId: UUID,
        now: Instant,
    ): Int =
        jdbc
            .sql("SELECT auth_link_end_invitations(:tenantId, :userId, :now)")
            .param("tenantId", tenantId)
            .param("userId", userId)
            .param("now", now.toSqlTimestamp())
            .query(Int::class.java)
            .single()

    /** Every user of the person in every company, active or not, ordered by company id. */
    fun personUsers(identityId: UUID): List<PersonUser> =
        jdbc
            .sql("SELECT tenant_id, user_id, active FROM auth_person_users(:id)")
            .param("id", identityId)
            .query { row, _ ->
                PersonUser(
                    row.getObject("tenant_id", UUID::class.java),
                    row.getObject("user_id", UUID::class.java),
                    row.getBoolean("active"),
                )
            }.list()

    fun purgeLinks(
        before: Instant,
        limit: Int,
    ): Int =
        jdbc
            .sql("SELECT auth_purge_links(:before, :limit)")
            .param("before", before.toSqlTimestamp())
            .param("limit", limit)
            .query(Int::class.java)
            .single()
}
