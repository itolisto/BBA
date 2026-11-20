package com.bbacore.auth

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/** The names of the company's users for the audit log (UC-AUD-001), which `audit` asks for through its own interface. */
@Component
internal class AuthActorDirectory(
    private val jdbc: JdbcClient,
) : ActorDirectory {
    override fun namesOf(userIds: Collection<UUID>): Map<UUID, String> {
        if (userIds.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT u.id, u.name FROM app_user u WHERE u.tenant_id = :tenantId AND u.id IN (:ids) ORDER BY u.id")
            .param("tenantId", TenantContext.require())
            .param("ids", userIds.toList())
            .query { row, _ -> row.getObject("id", UUID::class.java) to row.getString("name") }
            .list()
            .toMap()
    }
}
