package com.bbacore.purchasing.pur

import com.bbacore.inventory.api.ProductHistory
import com.bbacore.inventory.api.ProductHistorySource
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * BR-INV-010: a product named by a purchase order line or a supplier invoice line, of any status, has history (UC-INV-005 E7). Asked
 * with the product locked `FOR UPDATE`, which an order's `FOR SHARE` of its products and a line insert (its foreign key's
 * `KEY SHARE`) wait for, or make wait. The database refuses the same change (`V20261202100000__pur_product_kind_history`). One probe
 * of `purchase_order_line_product_idx`, one of `purchase_order_revision_line_product_idx` (a product on an order's revision, since
 * slice 12c stage 4: a revision's new line becomes an order line) and one of `supplier_invoice_line_product_idx`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PurchaseProductHistory(
    private val jdbc: JdbcClient,
) : ProductHistory {
    override fun sources(productId: UUID): Set<ProductHistorySource> =
        jdbc
            .sql(
                "SELECT (EXISTS (SELECT 1 FROM purchase_order_line WHERE tenant_id = :tenant AND product_id = :product) " +
                    "OR EXISTS (SELECT 1 FROM purchase_order_revision_line WHERE tenant_id = :tenant AND " +
                    "product_id = :product)) AS ordered, " +
                    "EXISTS (SELECT 1 FROM supplier_invoice_line WHERE tenant_id = :tenant AND product_id = :product) AS invoiced",
            ).param("tenant", TenantContext.require())
            .param("product", productId)
            .query { rs, _ ->
                setOfNotNull(
                    ProductHistorySource.PURCHASE_ORDER.takeIf { rs.getBoolean("ordered") },
                    ProductHistorySource.SUPPLIER_INVOICE.takeIf { rs.getBoolean("invoiced") },
                )
            }.single()
}
