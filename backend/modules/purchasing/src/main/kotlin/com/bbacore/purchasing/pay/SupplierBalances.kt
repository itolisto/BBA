package com.bbacore.purchasing.pay

import com.bbacore.partners.api.SupplierHolds
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * C-004: a supplier's stored payables balance (0 before its first invoice). Every writer of the balance holds the supplier's row
 * (`Suppliers.lock`), and so does a stop of the supplier, so the figure read under that lock is the one that holds.
 */
internal fun storedBalance(
    jdbc: JdbcClient,
    supplierId: UUID,
): Long =
    jdbc
        .sql("SELECT balance FROM supplier_balance WHERE tenant_id = :tenant AND supplier_id = :supplier")
        .param("tenant", TenantContext.require())
        .param("supplier", supplierId)
        .query(Long::class.java)
        .optional()
        .orElse(0L)

/** UC-SUP-008 E5, BR-SUP-002: what the company owes a supplier on its invoices keeps it from being stopped. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SupplierInvoiceHolds(
    private val jdbc: JdbcClient,
) : SupplierHolds {
    override fun balance(supplierId: UUID): Long = storedBalance(jdbc, supplierId)
}
