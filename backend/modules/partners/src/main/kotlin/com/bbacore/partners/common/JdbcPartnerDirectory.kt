package com.bbacore.partners.common

import com.bbacore.ledger.api.PartnerDirectory
import com.bbacore.ledger.api.PartnerKind
import com.bbacore.ledger.api.PartnerName
import com.bbacore.ledger.api.PartnerRef
import com.bbacore.partners.cli.CliPermissions
import com.bbacore.partners.sup.SupPermissions
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * The ledger's view of the company's customers, suppliers and (since slice 14b stage 4) employees (BR-JRN-017; slice 12e,
 * UC-JRN-001..003). A partner of any status
 * counts (user 2026-12-07, decision 2): a manual entry may name a stopped or pending supplier, or an inactive customer. The table
 * of each kind is fixed here, never taken from a caller.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcPartnerDirectory(
    private val jdbc: JdbcClient,
) : PartnerDirectory {
    override fun share(partner: PartnerRef): Boolean =
        jdbc
            .sql("SELECT id FROM ${table(partner.kind)} WHERE tenant_id = :tenant AND id = :id FOR SHARE")
            .param("tenant", TenantContext.require())
            .param("id", partner.id)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .optional()
            .isPresent

    override fun names(
        partners: Collection<PartnerRef>,
        permissions: Set<String>,
    ): Map<PartnerRef, PartnerName> =
        partners
            .groupBy { it.kind }
            .filterKeys { READ.getValue(it) in permissions }
            .flatMap { (kind, refs) ->
                jdbc
                    .sql(
                        "SELECT id, code, ${name(
                            kind,
                        )} AS name FROM ${table(kind)} WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
                    ).param("tenant", TenantContext.require())
                    .param("ids", SqlArrayValue("uuid", *refs.map { it.id }.distinct().toTypedArray()))
                    .query { rs, _ ->
                        PartnerRef(kind, rs.getObject("id", UUID::class.java)) to
                            PartnerName(rs.getString("code"), rs.getString("name"))
                    }.list()
            }.toMap()

    private fun table(kind: PartnerKind): String =
        when (kind) {
            PartnerKind.CUSTOMER -> "customer"
            PartnerKind.SUPPLIER -> "supplier"
            PartnerKind.EMPLOYEE -> "employee"
        }

    private fun name(kind: PartnerKind): String = if (kind == PartnerKind.EMPLOYEE) "name" else "legal_name"

    private companion object {
        /** The permission that shows a partner's code and name, per kind. */
        val READ =
            mapOf(
                PartnerKind.CUSTOMER to CliPermissions.CUSTOMER_READ,
                PartnerKind.SUPPLIER to SupPermissions.SUPPLIER_READ,
                PartnerKind.EMPLOYEE to SupPermissions.EMPLOYEE_READ,
            )
    }
}
