package com.bbacore.purchasing.pay

import com.bbacore.partners.api.SupplierHolds
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.pur.PurPermissions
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

/**
 * UC-SUP-008 E5, BR-SUP-002: what the company owes a supplier on its invoices keeps it from being stopped. UC-SUP-001 and
 * UC-SUP-002: the balances on the supplier list and page, shown only to a session that may read the invoices they sum
 * (`supplier_invoice.read`); the stored C-004 rows, read through their primary key `(tenant_id, supplier_id)`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SupplierInvoiceHolds(
    private val jdbc: JdbcClient,
) : SupplierHolds {
    override fun balance(supplierId: UUID): Long = storedBalance(jdbc, supplierId)

    override fun balances(
        supplierIds: Collection<UUID>,
        permissions: Set<String>,
    ): Map<UUID, Long>? {
        if (!visible(permissions)) return null
        if (supplierIds.isEmpty()) return emptyMap()
        val stored =
            jdbc
                .sql(
                    "SELECT supplier_id, balance FROM supplier_balance WHERE tenant_id = :tenant AND supplier_id IN (:suppliers) " +
                        "ORDER BY supplier_id",
                ).param("tenant", TenantContext.require())
                .param("suppliers", supplierIds.toSet())
                .query { rs, _ -> rs.getObject("supplier_id", UUID::class.java) to rs.getLong("balance") }
                .list()
                .toMap()
        return supplierIds.associateWith { stored[it] ?: 0L }
    }

    override fun total(permissions: Set<String>): Long? =
        if (!visible(permissions)) {
            null
        } else {
            jdbc
                .sql("SELECT coalesce(sum(balance), 0) FROM supplier_balance WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query(Long::class.java)
                .single()
        }

    private fun visible(permissions: Set<String>) = PurPermissions.SUPPLIER_INVOICE_READ in permissions
}
