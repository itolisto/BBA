package com.bbacore.purchasing.pay

import com.bbacore.partners.api.SupplierHolds
import com.bbacore.partners.api.SupplierOpenWork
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

    /**
     * UC-SUP-008 E6 (BR-SUP-002, slice T-SUP), read under the supplier's lock: its orders in a draft, at review or at authorisation;
     * approved or partly invoiced with a line still pending (BR-PUR-004 as revised: posted invoices bill less their authorised
     * excess, waiting ones hold; the sums of UC-INT-003's open orders); or with a revision pending (BR-PUR-010); and its invoices
     * neither posted nor discarded: waiting for the authorisation of their differences (BR-PAY-021) or with their differences
     * rejected (BR-PAY-022), until compared again or discarded (BR-PAY-023; user decision 2026-12-08). Through
     * `purchase_order_supplier_idx` and `supplier_invoice_supplier_idx`: a supplier's own rows.
     */
    override fun openOrders(supplierId: UUID): SupplierOpenWork =
        jdbc
            .sql(
                "SELECT (SELECT count(*) FROM purchase_order o WHERE o.tenant_id = :tenant AND o.supplier_id = :supplier AND (" +
                    "o.status IN ('BORRADOR', 'PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') " +
                    "OR (o.status IN ('APROBADA', 'FACTURADA_PARCIAL') AND EXISTS (SELECT 1 FROM purchase_order_line l " +
                    "WHERE l.tenant_id = o.tenant_id AND l.order_id = o.id AND l.quantity > coalesce((SELECT sum(il.quantity - " +
                    "il.authorized_excess) FROM supplier_invoice_line il JOIN supplier_invoice i ON i.tenant_id = il.tenant_id " +
                    "AND i.id = il.invoice_id AND i.status IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') " +
                    "WHERE il.tenant_id = l.tenant_id AND il.purchase_order_id = l.order_id AND il.order_line_no = l.line_no), 0))) " +
                    "OR EXISTS (SELECT 1 FROM purchase_order_revision r WHERE r.tenant_id = o.tenant_id AND r.order_id = o.id " +
                    "AND r.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION')))) AS orders, " +
                    "(SELECT count(*) FROM supplier_invoice i WHERE i.tenant_id = :tenant AND i.supplier_id = :supplier " +
                    "AND i.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')) AS waiting, " +
                    "(SELECT count(*) FROM import_file f WHERE f.tenant_id = :tenant AND f.supplier_id = :supplier " +
                    "AND f.status IN ('ABIERTO', 'CIERRE_SOLICITADO')) AS imports",
            ).param("tenant", TenantContext.require())
            .param("supplier", supplierId)
            .query { rs, _ -> SupplierOpenWork(rs.getInt("orders"), rs.getInt("waiting"), rs.getInt("imports")) }
            .single()

    private fun visible(permissions: Set<String>) = PurPermissions.SUPPLIER_INVOICE_READ in permissions
}
