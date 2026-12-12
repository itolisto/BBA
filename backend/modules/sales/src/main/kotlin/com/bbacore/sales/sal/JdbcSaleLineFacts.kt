package com.bbacore.sales.sal

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.sales.api.ProductSales
import com.bbacore.sales.api.SaleLineFacts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * `sales.api.SaleLineFacts`: the live sales of a range from `sale_date_idx (tenant_id, sale_date, number, id)` (or `sale_branch_idx`
 * with a branch), their lines by the primary key `(tenant_id, sale_id, line_no)`, summed by product in one statement.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcSaleLineFacts(
    private val jdbc: JdbcClient,
) : SaleLineFacts {
    override fun byProduct(
        from: LocalDate,
        to: LocalDate,
        branchId: UUID?,
    ): List<ProductSales> {
        require(!from.isAfter(to)) { "from $from is after to $to" }
        val branch = if (branchId == null) "" else "AND s.branch_id = :branch "
        val spec =
            jdbc
                .sql(
                    "SELECT l.product_id, l.product_kind, sum(l.quantity) AS quantity, sum(l.base + l.advance_base) AS base, " +
                        "coalesce(sum(l.cost), 0) AS cost, count(*) AS lines, " +
                        "count(*) FILTER (WHERE l.product_kind = 'PRODUCTO' AND coalesce(l.cost, 0) = 0 AND l.quantity > 0) AS no_cost " +
                        "FROM sale s JOIN sale_line l ON l.tenant_id = s.tenant_id AND l.sale_id = s.id " +
                        "WHERE s.tenant_id = :tenant AND s.sale_date BETWEEN :from AND :to AND s.status = 'EMITIDA' " +
                        "AND l.product_id IS NOT NULL " + branch +
                        "GROUP BY l.product_id, l.product_kind ORDER BY l.product_id, l.product_kind",
                ).param("tenant", TenantContext.require())
                .param("from", from)
                .param("to", to)
        return (if (branchId == null) spec else spec.param("branch", branchId))
            .query { rs, _ ->
                ProductSales(
                    productId = rs.getObject("product_id", UUID::class.java),
                    productKind = rs.getString("product_kind"),
                    quantity = rs.getLong("quantity"),
                    base = rs.getLong("base"),
                    cost = rs.getLong("cost"),
                    lines = rs.getLong("lines"),
                    noCostLines = rs.getLong("no_cost"),
                )
            }.list()
    }
}
