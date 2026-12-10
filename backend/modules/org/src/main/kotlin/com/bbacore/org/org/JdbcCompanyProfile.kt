package com.bbacore.org.org

import com.bbacore.org.api.CompanyProfile
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component

/** [CompanyProfile] for the other modules: one read of `company_profile` (one row per company), in the caller's transaction. */
@Component
internal class JdbcCompanyProfile(
    private val jdbc: JdbcClient,
) : CompanyProfile {
    override fun nit(): String? =
        jdbc
            .sql("SELECT nit FROM company_profile WHERE tenant_id = :tenant")
            .param("tenant", TenantContext.require())
            .query(String::class.java)
            .optional()
            .orElse(null)
}
