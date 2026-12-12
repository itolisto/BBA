package com.bbacore.sales.sal

import com.bbacore.org.api.BranchEstablishment
import com.bbacore.org.api.CompanyIssuer
import com.bbacore.org.api.CompanyProfile
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.sales.api.FelCertifier
import com.bbacore.sales.api.FelEstablishment
import com.bbacore.sales.api.FelIssuer
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * The issuer and the establishment of a sale's DTE (ADR-0018 amendment 3, BR-INT-013, BR-ORG-003). At the issue [take] reads the
 * company's profile and the sale's branch's active establishment; with a real certifier configured it refuses, before anything is
 * posted, a company without a profile or a branch without an active establishment (`SAL_FEL_ISSUER_INCOMPLETE`, `missing`), and with
 * the simulated certifier it records what it finds and goes on. The snapshot is written with the sale, so a change of the profile
 * between two attempts never changes the document sent. Reads only, in the caller's transaction and tenant.
 */
@Component
internal class SaleIssuerSnapshot(
    private val profile: CompanyProfile,
    private val certifiers: ObjectProvider<FelCertifier>,
    private val jdbc: JdbcClient,
) {
    /** What the sale records of its issuer (any part may be null for the simulated certifier). */
    class Snapshot(
        val issuer: CompanyIssuer?,
        val establishment: BranchEstablishment?,
    )

    fun take(branchId: UUID): Snapshot {
        val issuer = profile.issuer()
        val establishment = profile.establishment(branchId)
        if (certifiers.ifAvailable?.real == true) {
            val missing = listOfNotNull(MISSING_ISSUER.takeIf { issuer == null }, MISSING_ESTABLISHMENT.takeIf { establishment == null })
            if (missing.isNotEmpty()) throw ApiException(SalErrorCode.SAL_FEL_ISSUER_INCOMPLETE, mapOf("missing" to missing))
        }
        return Snapshot(issuer, establishment)
    }

    /** The issuer and the establishment [saleId] recorded, for the DTE built again on each attempt; null for a sale with none. */
    fun recorded(saleId: UUID): Pair<FelIssuer?, FelEstablishment?> =
        jdbc
            .sql(
                "SELECT issuer_nit, issuer_legal_name, issuer_trade_name, issuer_fiscal_address, issuer_dte_email, " +
                    "establishment_code, establishment_name, establishment_address FROM sale WHERE tenant_id = :tenant AND id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", saleId)
            .query { rs, _ ->
                val issuer =
                    rs.getString("issuer_nit")?.let {
                        FelIssuer(
                            nit = it,
                            legalName = rs.getString("issuer_legal_name"),
                            tradeName = rs.getString("issuer_trade_name"),
                            fiscalAddress = rs.getString("issuer_fiscal_address"),
                            dteEmail = rs.getString("issuer_dte_email"),
                        )
                    }
                val establishment =
                    rs.getObject("establishment_code", Integer::class.java)?.let {
                        FelEstablishment(it.toInt(), rs.getString("establishment_name"), rs.getString("establishment_address"))
                    }
                issuer to establishment
            }.single()

    companion object {
        const val MISSING_ISSUER = "ISSUER"
        const val MISSING_ESTABLISHMENT = "ESTABLISHMENT"
    }
}
