package com.bbacore.sales.sal

import com.bbacore.inventory.api.ProductHistory
import com.bbacore.inventory.api.ProductHistorySource
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * BR-INV-010: a product named by a sale line, of any status, has history (UC-INV-005 E7). Asked with the product locked `FOR UPDATE`,
 * which a sale's line insert (its foreign key's `KEY SHARE`) and a sale's `FOR SHARE` of its services wait for, or make wait. The
 * database refuses the same change (`V20261202100100__sal_product_kind_history`). One probe of `sale_line_product_idx`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SaleProductHistory(
    private val jdbc: JdbcClient,
) : ProductHistory {
    override fun sources(productId: UUID): Set<ProductHistorySource> {
        val sold =
            jdbc
                .sql("SELECT EXISTS (SELECT 1 FROM sale_line WHERE tenant_id = :tenant AND product_id = :product)")
                .param("tenant", TenantContext.require())
                .param("product", productId)
                .query(Boolean::class.java)
                .single()
        return if (sold) setOf(ProductHistorySource.SALE) else emptySet()
    }
}
