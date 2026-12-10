package com.bbacore.purchasing.pur

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.OrderPending
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * `purchasing.api.OrderPending` (slice 17-rest, UC-INV-037): the branch's open orders' inventory lines, through
 * `purchase_order_branch_idx` and the lines' primary key, then their billing by [orderBilling] and BR-PUR-009's [LineBilling.pendingOf],
 * the arithmetic UC-PUR-010 shows. Two statements whatever the number of orders.
 */
@Component
internal class JdbcOrderPending(
    private val jdbc: JdbcClient,
) : OrderPending {
    override fun byBranch(branchId: UUID): Map<UUID, Long> {
        val lines =
            jdbc
                .sql(
                    "SELECT l.order_id, l.line_no, l.product_id, l.quantity FROM purchase_order o " +
                        "JOIN purchase_order_line l ON l.tenant_id = o.tenant_id AND l.order_id = o.id " +
                        "WHERE o.tenant_id = :tenant AND o.branch_id = :branch AND o.status IN ('APROBADA', 'FACTURADA_PARCIAL') " +
                        "AND l.tenant_id = :tenant AND l.kind = 'INVENTARIO' ORDER BY l.order_id, l.line_no",
                ).param("tenant", TenantContext.require())
                .param("branch", branchId)
                .query { rs, _ ->
                    Line(
                        rs.getObject("order_id", UUID::class.java),
                        rs.getInt("line_no"),
                        rs.getObject("product_id", UUID::class.java),
                        rs.getLong("quantity"),
                    )
                }.list()
        if (lines.isEmpty()) return emptyMap()
        val billing = orderBilling(jdbc, lines.map { it.orderId }.distinct())
        val pending = linkedMapOf<UUID, Long>()
        lines.forEach { line ->
            val free = (billing[line.orderId]?.get(line.lineNo) ?: LineBilling()).pendingOf(line.quantity)
            if (free > 0) pending.merge(line.productId, free, Long::plus)
        }
        return pending
    }

    private class Line(
        val orderId: UUID,
        val lineNo: Int,
        val productId: UUID,
        val quantity: Long,
    )
}
