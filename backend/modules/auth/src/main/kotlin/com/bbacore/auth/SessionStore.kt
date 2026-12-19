package com.bbacore.auth

import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.PermissionRegistry
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

internal enum class RevocationReason { SIGNED_OUT, REPLACED, REUSE_DETECTED, DEACTIVATED, PASSWORD_RESET, PASSWORD_CHANGED }

internal data class RefreshTokenRow(
    val tokenHash: ByteArray,
    val usedAt: Instant?,
    val idleExpiresAt: Instant,
    val sessionId: UUID,
    val userId: UUID,
    val absoluteExpiresAt: Instant,
    val revoked: Boolean,
    val userActive: Boolean,
)

internal data class UserRow(
    val id: UUID,
    val email: String,
    val name: String,
    val tenantId: UUID,
    val tenantName: String,
    val profile: ProfileView?,
)

internal data class SessionLimits(
    val idleExpiresAt: Instant,
    val absoluteExpiresAt: Instant,
)

/**
 * The session tables and the user's tenant data. Every method runs inside a transaction bound to the
 * session's tenant, so RLS limits each statement to that tenant; the explicit ids in the conditions are for
 * the indexes and for clarity, not the isolation.
 */
@Component
internal class SessionStore(
    private val jdbc: JdbcClient,
    private val permissions: PermissionRegistry,
) {
    fun createSession(
        id: UUID,
        userId: UUID,
        signedInAt: Instant,
        absoluteExpiresAt: Instant,
    ) {
        jdbc
            .sql(
                "INSERT INTO auth_session (id, tenant_id, user_id, signed_in_at, absolute_expires_at) " +
                    "VALUES (:id, :tenantId, :userId, :signedInAt, :absoluteExpiresAt)",
            ).param("id", id)
            .param("tenantId", TenantContext.require())
            .param("userId", userId)
            .param("signedInAt", signedInAt.toSqlTimestamp())
            .param("absoluteExpiresAt", absoluteExpiresAt.toSqlTimestamp())
            .update()
    }

    fun insertRefreshToken(
        id: UUID,
        sessionId: UUID,
        tokenHash: ByteArray,
        issuedAt: Instant,
        idleExpiresAt: Instant,
    ) {
        jdbc
            .sql(
                "INSERT INTO auth_refresh_token (id, tenant_id, session_id, token_hash, issued_at, idle_expires_at) " +
                    "VALUES (:id, :tenantId, :sessionId, :tokenHash, :issuedAt, :idleExpiresAt)",
            ).param("id", id)
            .param("tenantId", TenantContext.require())
            .param("sessionId", sessionId)
            .param("tokenHash", tokenHash)
            .param("issuedAt", issuedAt.toSqlTimestamp())
            .param("idleExpiresAt", idleExpiresAt.toSqlTimestamp())
            .update()
    }

    /** Marks the token used if nobody did before. False means it was already used: a reuse (UC-AUTH-002, E4). */
    fun markUsed(
        tokenId: UUID,
        now: Instant,
    ): Boolean =
        jdbc
            .sql("UPDATE auth_refresh_token SET used_at = :now WHERE id = :id AND used_at IS NULL")
            .param("now", now.toSqlTimestamp())
            .param("id", tokenId)
            .update() == 1

    /** Revokes the session if it is not revoked yet. False means there was nothing to revoke. */
    fun revoke(
        sessionId: UUID,
        reason: RevocationReason,
        now: Instant,
    ): Boolean =
        jdbc
            .sql(
                "UPDATE auth_session SET revoked_at = :now, revoked_reason = :reason " +
                    "WHERE id = :id AND revoked_at IS NULL",
            ).param("now", now.toSqlTimestamp())
            .param("reason", reason.name)
            .param("id", sessionId)
            .update() == 1

    /**
     * Revokes every live session of [userId] in the bound company, except [keep]; returns how many (UC-AUTH-008, UC-AUTH-012,
     * UC-AUTH-013). Served by `auth_session_user_idx`.
     */
    fun revokeAllOf(
        userId: UUID,
        reason: RevocationReason,
        now: Instant,
        keep: UUID? = null,
    ): Int =
        jdbc
            .sql(
                "UPDATE auth_session SET revoked_at = :now, revoked_reason = :reason " +
                    "WHERE tenant_id = :tenantId AND user_id = :userId AND revoked_at IS NULL " +
                    "AND (CAST(:keep AS uuid) IS NULL OR id <> CAST(:keep AS uuid))",
            ).param("now", now.toSqlTimestamp())
            .param("reason", reason.name)
            .param("tenantId", TenantContext.require())
            .param("userId", userId)
            .param("keep", keep?.toString())
            .update()

    fun findRefreshToken(tokenId: UUID): RefreshTokenRow? =
        jdbc
            .sql(
                """
                SELECT r.token_hash, r.used_at, r.idle_expires_at, s.id AS session_id, s.user_id,
                       s.absolute_expires_at, s.revoked_at IS NOT NULL AS revoked, u.active
                FROM auth_refresh_token r
                JOIN auth_session s ON s.tenant_id = r.tenant_id AND s.id = r.session_id
                JOIN app_user u ON u.tenant_id = s.tenant_id AND u.id = s.user_id
                WHERE r.id = :id
                """.trimIndent(),
            ).param("id", tokenId)
            .query { row, _ ->
                RefreshTokenRow(
                    tokenHash = row.getBytes("token_hash"),
                    usedAt = row.instantOrNull("used_at"),
                    idleExpiresAt = row.instant("idle_expires_at"),
                    sessionId = row.getObject("session_id", UUID::class.java),
                    userId = row.getObject("user_id", UUID::class.java),
                    absoluteExpiresAt = row.instant("absolute_expires_at"),
                    revoked = row.getBoolean("revoked"),
                    userActive = row.getBoolean("active"),
                )
            }.optional()
            .orElse(null)

    /**
     * The session probe (ADR-0006; check 2 of "Every authenticated request"): the limits of a session that is
     * still good at [now], or null. Good means: not revoked, inside the absolute limit, its live refresh
     * token inside the idle limit, and the user still active in the company.
     */
    fun liveSession(
        sessionId: UUID,
        userId: UUID,
        now: Instant,
    ): SessionLimits? =
        jdbc
            .sql(
                """
                SELECT r.idle_expires_at, s.absolute_expires_at
                FROM auth_session s
                JOIN app_user u ON u.tenant_id = s.tenant_id AND u.id = s.user_id
                JOIN auth_refresh_token r ON r.tenant_id = s.tenant_id AND r.session_id = s.id AND r.used_at IS NULL
                WHERE s.id = :sessionId AND s.user_id = :userId
                  AND s.revoked_at IS NULL AND s.absolute_expires_at > :now
                  AND r.idle_expires_at > :now AND u.active
                """.trimIndent(),
            ).param("sessionId", sessionId)
            .param("userId", userId)
            .param("now", now.toSqlTimestamp())
            .query { row, _ -> SessionLimits(row.instant("idle_expires_at"), row.instant("absolute_expires_at")) }
            .optional()
            .orElse(null)

    /** The user with the company and the profile, or null when the user is not active. */
    /**
     * The companies of the person behind [userId], as the chooser lists them (BR-AUTH-014): the platform function of ADR-0004's
     * exception, for the session's own person only.
     */
    fun listCompanies(userId: UUID): List<TenantView> =
        jdbc
            .sql(
                """
                SELECT m.tenant_id, m.tenant_name
                FROM app_user u
                CROSS JOIN LATERAL auth_list_memberships(u.identity_id) m
                WHERE u.tenant_id = :tenantId AND u.id = :id
                ORDER BY m.tenant_name, m.tenant_id
                """.trimIndent(),
            ).param("tenantId", TenantContext.require())
            .param("id", userId)
            .query { row, _ -> TenantView(row.getObject("tenant_id", UUID::class.java), row.getString("tenant_name")) }
            .list()

    fun findActiveUser(userId: UUID): UserRow? =
        jdbc
            .sql(
                """
                SELECT u.id, u.email, u.name, t.id AS tenant_id, t.name AS tenant_name,
                       p.id AS profile_id, p.code AS profile_code, p.name AS profile_name
                FROM app_user u
                JOIN tenant t ON t.id = u.tenant_id
                LEFT JOIN profile p ON p.tenant_id = u.tenant_id AND p.id = u.profile_id
                WHERE u.id = :id AND u.active
                """.trimIndent(),
            ).param("id", userId)
            .query { row, _ ->
                UserRow(
                    id = row.getObject("id", UUID::class.java),
                    email = row.getString("email"),
                    name = row.getString("name"),
                    tenantId = row.getObject("tenant_id", UUID::class.java),
                    tenantName = row.getString("tenant_name"),
                    profile =
                        row.getObject("profile_id", UUID::class.java)?.let {
                            ProfileView(it, row.getString("profile_code"), row.getString("profile_name"))
                        },
                )
            }.optional()
            .orElse(null)

    /**
     * The effective permissions of a user, sorted by code: what the profile grants, minus any stored code the
     * backend does not declare (UC-AUTH-004, A2). No profile means no permissions (BR-APR-006).
     */
    fun effectivePermissions(userId: UUID): List<String> =
        jdbc
            .sql(
                """
                SELECT pp.permission
                FROM app_user u
                JOIN profile_permission pp ON pp.tenant_id = u.tenant_id AND pp.profile_id = u.profile_id
                WHERE u.id = :userId
                ORDER BY pp.permission
                """.trimIndent(),
            ).param("userId", userId)
            .query(String::class.java)
            .list()
            .filterNotNull()
            .filter(permissions::isDeclared)
}
