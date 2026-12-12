package com.bbacore.auth

import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.PermissionRegistry
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/** One profile as the write paths read it (UC-AUTH-016..019). */
internal data class ProfileRow(
    val id: UUID,
    val code: String,
    val name: String,
    val origin: String,
    val basedOnId: UUID?,
    val active: Boolean,
    val version: Long,
) {
    val seeded: Boolean get() = origin == SEEDED

    companion object {
        const val SEEDED = "SEEDED"
        const val CUSTOM = "CUSTOM"
    }
}

/**
 * The writes of a company's own profiles (`profile`, `profile_permission`; UC-AUTH-016..019). Every method runs in a transaction
 * bound to the company. The database refuses what BR-AUTH-012 forbids even if this code is wrong (`profile_guard`,
 * `profile_permission_guard`, `app_user_profile_active_guard`).
 */
@Component
internal class ProfileStore(
    private val jdbc: JdbcClient,
    private val permissions: PermissionRegistry,
) {
    private val columns = "p.id, p.code, p.name, p.origin, p.based_on_id, p.active, p.version"

    private fun map(row: java.sql.ResultSet) =
        ProfileRow(
            id = row.getObject("id", UUID::class.java),
            code = row.getString("code"),
            name = row.getString("name"),
            origin = row.getString("origin"),
            basedOnId = row.getObject("based_on_id", UUID::class.java),
            active = row.getBoolean("active"),
            version = row.getLong("version"),
        )

    /** The profile locked `FOR NO KEY UPDATE`, the first lock of every change of one (after the company's user-change lock). */
    fun findForUpdate(id: UUID): ProfileRow? =
        jdbc
            .sql("SELECT $columns FROM profile p WHERE p.tenant_id = :tenantId AND p.id = :id FOR NO KEY UPDATE")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query { row, _ -> map(row) }
            .optional()
            .orElse(null)

    /** The profile of a copy: shared, so nothing changes it while the copy reads its codes. */
    fun findShared(id: UUID): ProfileRow? =
        jdbc
            .sql("SELECT $columns FROM profile p WHERE p.tenant_id = :tenantId AND p.id = :id FOR SHARE")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query { row, _ -> map(row) }
            .optional()
            .orElse(null)

    fun find(id: UUID): ProfileRow? =
        jdbc
            .sql("SELECT $columns FROM profile p WHERE p.tenant_id = :tenantId AND p.id = :id")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query { row, _ -> map(row) }
            .optional()
            .orElse(null)

    fun codeTaken(code: String): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM profile p WHERE p.tenant_id = :tenantId AND p.code = :code)")
            .param("tenantId", TenantContext.require())
            .param("code", code)
            .query(Boolean::class.java)
            .single()

    /** Every code stored for the profile, declared or not. */
    fun storedCodes(id: UUID): Set<String> =
        jdbc
            .sql(
                "SELECT pp.permission FROM profile_permission pp " +
                    "WHERE pp.tenant_id = :tenantId AND pp.profile_id = :id ORDER BY pp.permission",
            ).param("tenantId", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .list()
            .filterNotNull()
            .toSet()

    /** The codes the backend declares among [storedCodes], sorted (UC-AUTH-004, A2). */
    fun declaredCodes(id: UUID): List<String> = storedCodes(id).filter { permissions.isDeclared(it) }.sorted()

    /** Users of the profile that are not inactive (active or pending). */
    fun userCount(id: UUID): Long =
        jdbc
            .sql("SELECT count(*) FROM app_user u WHERE u.tenant_id = :tenantId AND u.profile_id = :id AND u.active")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(Long::class.java)
            .single()

    fun insert(
        id: UUID,
        code: String,
        name: String,
        basedOn: UUID,
        now: Instant,
        actor: UUID,
    ) {
        jdbc
            .sql(
                "INSERT INTO profile (id, tenant_id, code, name, origin, based_on_id, active, " +
                    "created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenantId, :code, :name, 'CUSTOM', :basedOn, true, :now, :actor, :now, :actor)",
            ).param("id", id)
            .param("tenantId", TenantContext.require())
            .param("code", code)
            .param("name", name)
            .param("basedOn", basedOn)
            .param("now", now.toSqlTimestamp())
            .param("actor", actor)
            .update()
    }

    /** Changes the name and the active flag if the version is still [version]; the version goes up by one. */
    fun update(
        id: UUID,
        version: Long,
        name: String,
        active: Boolean,
        now: Instant,
        actor: UUID,
    ): Boolean =
        jdbc
            .sql(
                "UPDATE profile SET name = :name, active = :active, version = version + 1, updated_at = :now, updated_by = :actor " +
                    "WHERE tenant_id = :tenantId AND id = :id AND version = :version",
            ).param("tenantId", TenantContext.require())
            .param("id", id)
            .param("version", version)
            .param("name", name)
            .param("active", active)
            .param("now", now.toSqlTimestamp())
            .param("actor", actor)
            .update() == 1

    fun addCodes(
        id: UUID,
        codes: Collection<String>,
        now: Instant,
        actor: UUID,
    ) {
        codes.sorted().forEach { code ->
            jdbc
                .sql(
                    "INSERT INTO profile_permission (tenant_id, profile_id, permission, created_at, created_by) " +
                        "VALUES (:tenantId, :id, :code, :now, :actor)",
                ).param("tenantId", TenantContext.require())
                .param("id", id)
                .param("code", code)
                .param("now", now.toSqlTimestamp())
                .param("actor", actor)
                .update()
        }
    }

    fun removeCodes(
        id: UUID,
        codes: Collection<String>,
    ) {
        codes.sorted().forEach { code ->
            jdbc
                .sql("DELETE FROM profile_permission WHERE tenant_id = :tenantId AND profile_id = :id AND permission = :code")
                .param("tenantId", TenantContext.require())
                .param("id", id)
                .param("code", code)
                .update()
        }
    }

    /** A change of what a profile grants reaches its users at once: their permission version goes up (ADR-0006). */
    fun raisePermissionVersion(id: UUID) {
        jdbc
            .sql("UPDATE app_user SET permission_version = permission_version + 1 WHERE tenant_id = :tenantId AND profile_id = :id")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .update()
    }
}
