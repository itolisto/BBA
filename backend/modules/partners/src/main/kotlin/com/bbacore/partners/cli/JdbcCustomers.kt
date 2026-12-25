package com.bbacore.partners.cli

import com.bbacore.partners.api.CustomerAccount
import com.bbacore.partners.api.CustomerAccounts
import com.bbacore.partners.api.CustomerRef
import com.bbacore.partners.api.CustomerTerms
import com.bbacore.partners.api.Customers
import com.bbacore.partners.common.RoleSiblingAccounts
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcCustomers(
    private val jdbc: JdbcClient,
) : Customers {
    override fun find(ids: Collection<UUID>): Map<UUID, CustomerRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, code, legal_name, nit, status, final_consumer FROM customer WHERE tenant_id = :tenant AND id IN (:ids) " +
                    "ORDER BY id",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.toSet())
            .query { rs, _ ->
                CustomerRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("legal_name"),
                    rs.getString("nit"),
                    rs.getString("status"),
                    rs.getBoolean("final_consumer"),
                )
            }.list()
            .associateBy { it.id }
    }

    override fun lock(id: UUID): CustomerTerms? = terms(id, " FOR NO KEY UPDATE")

    override fun share(id: UUID): CustomerTerms? = terms(id, " FOR SHARE")

    override fun terms(id: UUID): CustomerTerms? = terms(id, "")

    private fun terms(
        id: UUID,
        lock: String,
    ): CustomerTerms? =
        jdbc
            .sql(
                "SELECT id, code, legal_name, nit, status, final_consumer, credit_enabled, credit_limit, credit_days, vat_exempt, " +
                    "exemption_document, exemption_valid_until, receivables_account_id, sales_account_id, vat_debit_account_id, " +
                    "default_branch_id, cost_center_id, business_line_id, project_id, segment, id_kind, vat_withholding_agent " +
                    "FROM customer WHERE tenant_id = :tenant AND id = :id" +
                    lock,
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                CustomerTerms(
                    id = rs.getObject("id", UUID::class.java),
                    code = rs.getString("code"),
                    legalName = rs.getString("legal_name"),
                    nit = rs.getString("nit"),
                    status = rs.getString("status"),
                    finalConsumer = rs.getBoolean("final_consumer"),
                    creditEnabled = rs.getBoolean("credit_enabled"),
                    creditLimit = rs.getLong("credit_limit"),
                    creditDays = rs.getInt("credit_days"),
                    vatExempt = rs.getBoolean("vat_exempt"),
                    exemptionDocument = rs.getString("exemption_document"),
                    exemptionValidUntil = rs.getObject("exemption_valid_until", LocalDate::class.java),
                    receivablesAccountId = rs.getObject("receivables_account_id", UUID::class.java),
                    salesAccountId = rs.getObject("sales_account_id", UUID::class.java),
                    vatDebitAccountId = rs.getObject("vat_debit_account_id", UUID::class.java),
                    defaultBranchId = rs.getObject("default_branch_id", UUID::class.java),
                    costCenterId = rs.getObject("cost_center_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    segment = rs.getString("segment"),
                    idKind = rs.getString("id_kind"),
                    vatWithholdingAgent = rs.getBoolean("vat_withholding_agent"),
                )
            }.optional()
            .orElse(null)
}

/** BR-CLI-012 published for the sale's posting: [RoleSiblingAccounts] with the account's role, the check the customer's save runs. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcCustomerAccounts(
    private val siblings: RoleSiblingAccounts,
) : CustomerAccounts {
    override fun allowed(
        account: CustomerAccount,
        accountId: UUID,
    ): Boolean = siblings.allowed(account.role, accountId)
}
