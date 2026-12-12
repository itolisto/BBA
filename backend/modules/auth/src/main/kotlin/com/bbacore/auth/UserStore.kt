package com.bbacore.auth

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.PermissionRegistry
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/** Where a user stands (UC-AUTH-005): invited and not accepted, accepted, or deactivated at any point. */
internal enum class UserStatus { PENDING, ACTIVE, INACTIVE }

/** One `app_user` with its profile, as the store reads it. */
internal data class UserRecord(
    val id: UUID,
    val identityId: UUID,
    val name: String,
    val email: String,
    val profile: ProfileView?,
    val active: Boolean,
    val invitedAt: Instant?,
    val acceptedAt: Instant?,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val version: Long,
) {
    val status: UserStatus
        get() =
            when {
                !active -> UserStatus.INACTIVE
                acceptedAt == null -> UserStatus.PENDING
                else -> UserStatus.ACTIVE
            }
}

/** The filters of UC-AUTH-005. [query] is lower-cased already. */
internal data class UserFilter(
    val statuses: Set<UserStatus>,
    val profileId: UUID?,
    val query: String?,
)

/** A profile with its declared permissions and its count of users that are not inactive (UC-AUTH-014). */
internal data class ProfileRecord(
    val id: UUID,
    val code: String,
    val name: String,
    val permissions: List<String>,
    val userCount: Long,
    val origin: String,
    val basedOnId: UUID?,
    val active: Boolean,
    val version: Long,
)

/**
 * The company's users and profiles (`app_user`, `profile`, `profile_permission`). Every method runs in a transaction bound
 * to the company; the tenant in each condition is for the indexes and as a second line behind RLS.
 */
@Component
internal class UserStore(
    private val jdbc: JdbcClient,
    private val permissions: PermissionRegistry,
) {
    private val columns =
        """
        u.id, u.identity_id, u.name, u.email, u.active, u.invited_at, u.accepted_at, u.created_at, u.created_by,
        u.updated_at, u.updated_by, u.version, p.id AS profile_id, p.code AS profile_code, p.name AS profile_name
        """.trimIndent()

    private val mapper =
        RowMapper { row, _ ->
            UserRecord(
                id = row.getObject("id", UUID::class.java),
                identityId = row.getObject("identity_id", UUID::class.java),
                name = row.getString("name"),
                email = row.getString("email"),
                profile =
                    row.getObject("profile_id", UUID::class.java)?.let {
                        ProfileView(it, row.getString("profile_code"), row.getString("profile_name"))
                    },
                active = row.getBoolean("active"),
                invitedAt = row.instantOrNull("invited_at"),
                acceptedAt = row.instantOrNull("accepted_at"),
                createdAt = row.instant("created_at"),
                createdBy = row.getObject("created_by", UUID::class.java),
                updatedAt = row.instant("updated_at"),
                updatedBy = row.getObject("updated_by", UUID::class.java),
                version = row.getLong("version"),
            )
        }

    /** UC-AUTH-005: one page in [sort] order, then the id; [size] + 1 rows so the caller knows whether there is more. */
    fun list(
        filter: UserFilter,
        sort: List<SortKey>,
        size: Int,
        offset: Int,
    ): List<UserRecord> {
        val orderBy =
            sort.joinToString(", ") { key -> "${SORT_COLUMNS.getValue(key.field)} ${if (key.descending) "DESC" else "ASC"}" } +
                ", u.id ${if (sort.last().descending) "DESC" else "ASC"}"
        return where(filter, "SELECT $columns FROM app_user u $PROFILE_JOIN")
            .let { (sql, params) ->
                jdbc
                    .sql("$sql ORDER BY $orderBy LIMIT :limit OFFSET :offset")
                    .params(params + mapOf("limit" to size + 1, "offset" to offset))
                    .query(mapper)
                    .list()
            }
    }

    fun count(filter: UserFilter): Long =
        where(filter, "SELECT count(*) FROM app_user u").let { (sql, params) ->
            jdbc
                .sql(sql)
                .params(params)
                .query(Long::class.java)
                .single()
        }

    /** The WHERE of UC-AUTH-005's filters on top of [select]; every value is a bound parameter. */
    private fun where(
        filter: UserFilter,
        select: String,
    ): Pair<String, Map<String, Any?>> {
        val conditions = mutableListOf("u.tenant_id = :tenantId")
        val params = mutableMapOf<String, Any?>("tenantId" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions +=
                filter.statuses.joinToString(" OR ", "(", ")") {
                    when (it) {
                        UserStatus.PENDING -> "(u.active AND u.accepted_at IS NULL)"
                        UserStatus.ACTIVE -> "(u.active AND u.accepted_at IS NOT NULL)"
                        UserStatus.INACTIVE -> "NOT u.active"
                    }
                }
        }
        filter.profileId?.let {
            conditions += "u.profile_id = :profileId"
            params["profileId"] = it
        }
        filter.query?.let {
            conditions += "(lower(u.name) LIKE :query ESCAPE '\\' OR u.email LIKE :query ESCAPE '\\')"
            params["query"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        return "$select WHERE ${conditions.joinToString(" AND ")}" to params
    }

    fun find(id: UUID): UserRecord? =
        jdbc
            .sql("SELECT $columns FROM app_user u $PROFILE_JOIN WHERE u.tenant_id = :tenantId AND u.id = :id")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(mapper)
            .optional()
            .orElse(null)

    /** The user, its row locked for the rest of the transaction (UC-AUTH-008, UC-AUTH-009). */
    fun findForUpdate(id: UUID): UserRecord? =
        jdbc
            .sql("SELECT $columns FROM app_user u $PROFILE_JOIN WHERE u.tenant_id = :tenantId AND u.id = :id FOR UPDATE OF u")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(mapper)
            .optional()
            .orElse(null)

    /** Whether a user of the company has [email], in any state (UC-AUTH-007 step 5). Served by `app_user_tenant_email_uq`. */
    fun emailInUse(email: String): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM app_user u WHERE u.tenant_id = :tenantId AND u.email = :email)")
            .param("tenantId", TenantContext.require())
            .param("email", email)
            .query(Boolean::class.java)
            .single()

    fun profileName(id: UUID): String =
        jdbc
            .sql("SELECT p.name FROM profile p WHERE p.tenant_id = :tenantId AND p.id = :id")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .single()

    /**
     * Whether the profile is active, read `FOR SHARE` so a deactivation (which updates the row) waits for the assignment in flight
     * and the other way round (BR-AUTH-012); null when the company has no such profile.
     */
    fun profileActiveShared(id: UUID): Boolean? =
        jdbc
            .sql("SELECT p.active FROM profile p WHERE p.tenant_id = :tenantId AND p.id = :id FOR SHARE")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(Boolean::class.java)
            .optional()
            .orElse(null)

    /** The codes the backend declares that the user's profile grants now (BR-AUTH-013: read again after the locks). */
    fun effectivePermissions(userId: UUID): Set<String> =
        jdbc
            .sql(
                "SELECT pp.permission FROM app_user u " +
                    "JOIN profile_permission pp ON pp.tenant_id = u.tenant_id AND pp.profile_id = u.profile_id " +
                    "WHERE u.tenant_id = :tenantId AND u.id = :id AND u.active ORDER BY pp.permission",
            ).param("tenantId", TenantContext.require())
            .param("id", userId)
            .query(String::class.java)
            .list()
            .filterNotNull()
            .filter { permissions.isDeclared(it) }
            .toSet()

    fun profileExists(id: UUID): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM profile p WHERE p.tenant_id = :tenantId AND p.id = :id)")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(Boolean::class.java)
            .single()

    fun insert(
        id: UUID,
        identityId: UUID,
        name: String,
        email: String,
        profileId: UUID,
        now: Instant,
        actor: UUID,
    ) {
        jdbc
            .sql(
                """
                INSERT INTO app_user (id, tenant_id, identity_id, name, email, profile_id, active, invited_at,
                                      created_at, created_by, updated_at, updated_by)
                VALUES (:id, :tenantId, :identityId, :name, :email, :profileId, true, :now, :now, :actor, :now, :actor)
                """.trimIndent(),
            ).param("id", id)
            .param("tenantId", TenantContext.require())
            .param("identityId", identityId)
            .param("name", name)
            .param("email", email)
            .param("profileId", profileId)
            .param("now", now.toSqlTimestamp())
            .param("actor", actor)
            .update()
    }

    /**
     * Applies UC-AUTH-008's change if the version is still [version]; a profile change raises the permission version
     * (ADR-0006). False when the version moved.
     */
    fun update(
        id: UUID,
        version: Long,
        name: String,
        profileId: UUID?,
        active: Boolean,
        profileChanged: Boolean,
        now: Instant,
        actor: UUID,
    ): Boolean =
        jdbc
            .sql(
                """
                UPDATE app_user
                SET name = :name, profile_id = :profileId, active = :active,
                    permission_version = permission_version + CASE WHEN :profileChanged THEN 1 ELSE 0 END,
                    updated_at = :now, updated_by = :actor, version = version + 1
                WHERE tenant_id = :tenantId AND id = :id AND version = :version
                """.trimIndent(),
            ).param("name", name)
            .param("profileId", profileId)
            .param("active", active)
            .param("profileChanged", profileChanged)
            .param("now", now.toSqlTimestamp())
            .param("actor", actor)
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .param("version", version)
            .update() == 1

    /** UC-AUTH-009: a new invitation was sent. */
    fun touchInvitation(
        id: UUID,
        version: Long,
        now: Instant,
        actor: UUID,
    ): Boolean =
        jdbc
            .sql(
                "UPDATE app_user SET invited_at = :now, updated_at = :now, updated_by = :actor, version = version + 1 " +
                    "WHERE tenant_id = :tenantId AND id = :id AND version = :version",
            ).param("now", now.toSqlTimestamp())
            .param("actor", actor)
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .param("version", version)
            .update() == 1

    /** Whether [id] is an active user who has not accepted (UC-AUTH-010 E1). */
    fun isPending(id: UUID): Boolean = find(id)?.status == UserStatus.PENDING

    /** The person behind a user of the bound company. */
    fun identityOf(id: UUID): UUID? =
        jdbc
            .sql("SELECT u.identity_id FROM app_user u WHERE u.tenant_id = :tenantId AND u.id = :id")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    /**
     * Serialises the changes of the company's users for the rest of the transaction (BR-AUTH-009): two administrators changing
     * each other at the same moment run one after the other, and the second sees the first's result.
     */
    fun lockUserChanges() {
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended('auth.user-changes:' || CAST(:tenantId AS text), 0))")
            .param("tenantId", TenantContext.require())
            .query { _, _ -> Unit }
            .list()
    }

    /** BR-AUTH-009: an active user who accepted and whose profile grants `user.update` exists. */
    fun hasUserAdministrator(): Boolean =
        jdbc
            .sql(
                """
                SELECT EXISTS (
                  SELECT 1 FROM app_user u
                  JOIN profile_permission pp ON pp.tenant_id = u.tenant_id AND pp.profile_id = u.profile_id
                  WHERE u.tenant_id = :tenantId AND u.active AND u.accepted_at IS NOT NULL AND pp.permission = :permission)
                """.trimIndent(),
            ).param("tenantId", TenantContext.require())
            .param("permission", AuthPermissions.USER_UPDATE)
            .query(Boolean::class.java)
            .single()

    /** The company's name, for the invitation's text. */
    fun tenantName(): String =
        jdbc
            .sql("SELECT t.name FROM tenant t WHERE t.id = :tenantId")
            .param("tenantId", TenantContext.require())
            .query(String::class.java)
            .single()

    /** UC-AUTH-014: every profile of the company by name, then id, with its declared codes and its users that are not inactive. */
    fun profiles(): List<ProfileRecord> {
        val tenant = TenantContext.require()
        val codes =
            jdbc
                .sql(
                    "SELECT pp.profile_id, pp.permission FROM profile_permission pp WHERE pp.tenant_id = :tenantId ORDER BY pp.profile_id, pp.permission",
                ).param("tenantId", tenant)
                .query { row, _ -> row.getObject("profile_id", UUID::class.java) to row.getString("permission") }
                .list()
                .filter { permissions.isDeclared(it.second) }
                .groupBy({ it.first }, { it.second })
        return jdbc
            .sql(
                """
                SELECT p.id, p.code, p.name, p.origin, p.based_on_id, p.active, p.version,
                       (SELECT count(*) FROM app_user u WHERE u.tenant_id = p.tenant_id AND u.profile_id = p.id AND u.active) AS user_count
                FROM profile p
                WHERE p.tenant_id = :tenantId
                ORDER BY p.name, p.id
                """.trimIndent(),
            ).param("tenantId", tenant)
            .query { row, _ ->
                val id = row.getObject("id", UUID::class.java)
                ProfileRecord(
                    id,
                    row.getString("code"),
                    row.getString("name"),
                    codes[id] ?: emptyList(),
                    row.getLong("user_count"),
                    row.getString("origin"),
                    row.getObject("based_on_id", UUID::class.java),
                    row.getBoolean("active"),
                    row.getLong("version"),
                )
            }.list()
    }

    private companion object {
        const val PROFILE_JOIN = "LEFT JOIN profile p ON p.tenant_id = u.tenant_id AND p.id = u.profile_id"

        /** UC-AUTH-005's whitelist, mapped to columns; a client value never reaches the SQL. */
        val SORT_COLUMNS = mapOf("name" to "lower(u.name)", "email" to "u.email", "createdAt" to "u.created_at")
    }
}
