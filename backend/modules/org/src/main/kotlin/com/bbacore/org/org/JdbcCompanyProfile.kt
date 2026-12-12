package com.bbacore.org.org

import com.bbacore.org.api.BranchEstablishment
import com.bbacore.org.api.CompanyIssuer
import com.bbacore.org.api.CompanyProfile
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/** [CompanyProfile] for the other modules: plain reads of `company_profile` (one row per company), in the caller's transaction. */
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

    override fun issuer(): CompanyIssuer? =
        jdbc
            .sql("SELECT nit, legal_name, trade_name, fiscal_address, dte_email FROM company_profile WHERE tenant_id = :tenant")
            .param("tenant", TenantContext.require())
            .query { rs, _ ->
                CompanyIssuer(
                    nit = rs.getString("nit"),
                    legalName = rs.getString("legal_name"),
                    tradeName = rs.getString("trade_name"),
                    fiscalAddress = rs.getString("fiscal_address"),
                    dteEmail = rs.getString("dte_email"),
                )
            }.optional()
            .orElse(null)

    override fun establishment(branchId: UUID): BranchEstablishment? =
        jdbc
            .sql(
                "SELECT e.code, e.name, e.address FROM branch b " +
                    "JOIN fel_establishment e ON e.tenant_id = b.tenant_id AND e.id = b.establishment_id AND e.active " +
                    "WHERE b.tenant_id = :tenant AND b.id = :branch",
            ).param("tenant", TenantContext.require())
            .param("branch", branchId)
            .query { rs, _ -> BranchEstablishment(rs.getInt("code"), rs.getString("name"), rs.getString("address")) }
            .optional()
            .orElse(null)
}
