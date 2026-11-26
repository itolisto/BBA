package com.bbacore.auth

import com.bbacore.auth.api.UserGrants
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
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
}
