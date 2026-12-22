package com.bbacore.auth

import com.bbacore.auth.api.GrantHolder
import com.bbacore.auth.api.UserGrants
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * [UserGrants] from the company's users and their profiles' codes: the same rows a session's permissions come from (SessionStore),
 * and the same test as the cash session's guard (`cash_session_cashier_operates`, BR-POS-008). One row by the primary keys of
 * `app_user` and `profile_permission`.
 */
@Component
internal class AuthUserGrants(
    private val jdbc: JdbcClient,
) : UserGrants {
    override fun holds(
        userId: UUID,
        permission: String,
    ): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM app_user u JOIN profile_permission p ON p.tenant_id = u.tenant_id " +
                    "AND p.profile_id = u.profile_id AND p.permission = :permission " +
                    "WHERE u.tenant_id = :tenant AND u.id = :user AND u.active)",
            ).param("permission", permission)
            .param("tenant", TenantContext.require())
            .param("user", userId)
            .query(Boolean::class.java)
            .single()

    /** The company's users (a handful), each probed in `profile_permission`'s primary key. */
    override fun holders(permission: String): List<GrantHolder> =
        jdbc
            .sql(
                "SELECT u.id, u.name, u.email FROM app_user u JOIN profile_permission p ON p.tenant_id = u.tenant_id " +
                    "AND p.profile_id = u.profile_id AND p.permission = :permission " +
                    "WHERE u.tenant_id = :tenant AND u.active AND u.accepted_at IS NOT NULL ORDER BY u.name, u.id",
            ).param("permission", permission)
            .param("tenant", TenantContext.require())
            .query { rs, _ -> GrantHolder(rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getString("email")) }
            .list()

    /** The company's profiles (tens), each probed in `profile_permission`'s primary key (tenant, profile, permission). */
    override fun grantedByActiveProfiles(permissions: Collection<String>): Set<String> {
        if (permissions.isEmpty()) return emptySet()
        return jdbc
            .sql(
                "SELECT DISTINCT pp.permission FROM profile p JOIN profile_permission pp ON pp.tenant_id = p.tenant_id " +
                    "AND pp.profile_id = p.id WHERE p.tenant_id = :tenant AND p.active AND pp.permission = ANY(:permissions)",
            ).param("tenant", TenantContext.require())
            .param("permissions", SqlArrayValue("text", *permissions.toSet().toTypedArray()))
            .query { rs, _ -> rs.getString(1) }
            .list()
            .toSet()
    }
}
