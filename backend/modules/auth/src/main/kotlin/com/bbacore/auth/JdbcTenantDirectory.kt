package com.bbacore.auth

import com.bbacore.auth.api.TenantDirectory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

@Component
internal class JdbcTenantDirectory(
    private val jdbc: JdbcClient,
) : TenantDirectory {
    override fun tenantsWithUsers(): List<UUID> =
        jdbc.sql("SELECT auth_housekeeping_tenants()").query { row, _ -> row.getObject(1, UUID::class.java) }.list()
}
