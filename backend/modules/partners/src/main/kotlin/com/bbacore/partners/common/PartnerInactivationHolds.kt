package com.bbacore.partners.common

import com.bbacore.ledger.api.AccountInactivationHolds
import com.bbacore.ledger.api.InactivationHolder
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * BR-COA-009: an account a supplier or a customer names as its own (the supplier's debit, IVA credit, payables, ISR withheld and
 * payment accounts; the customer's receivables, sales and IVA debit accounts), active or not, is not inactivated. Asked through its
 * own interface, not `AccountHolds`: a supplier's payables account may be the `SUPPLIERS` role's (BR-SUP-010).
 */
@Component
internal class PartnerInactivationHolds(
    private val jdbc: JdbcClient,
) : AccountInactivationHolds {
    override fun holder(accountId: UUID): InactivationHolder? =
        find(
            "supplier",
            listOf("debit_account_id", "vat_credit_account_id", "payables_account_id", "isr_withheld_account_id", "payment_account_id"),
            "SUPPLIER",
            accountId,
        ) ?: find("customer", listOf("receivables_account_id", "sales_account_id", "vat_debit_account_id"), "CUSTOMER", accountId)

    private fun find(
        table: String,
        columns: List<String>,
        kind: String,
        accountId: UUID,
    ): InactivationHolder? =
        jdbc
            .sql(
                "SELECT code FROM $table WHERE tenant_id = :tenant AND (" + columns.joinToString(" OR ") { "$it = :id" } +
                    ") ORDER BY code, id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("id", accountId)
            .query(String::class.java)
            .optional()
            .map { InactivationHolder(kind, it) }
            .orElse(null)
}
