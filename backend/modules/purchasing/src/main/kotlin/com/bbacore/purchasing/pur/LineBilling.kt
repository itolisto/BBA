package com.bbacore.purchasing.pur

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.UUID

/**
 * What the supplier invoices do to one order line (BR-PUR-004 as revised, slice 12c stage 3), thousandths of the base unit: what the
 * posted invoices bill ([posted]) and the excess their authorisations let them bill above the quantity ([excess]), and what the
 * waiting invoices hold ([held], BR-PAY-021).
 */
internal data class LineBilling(
    val posted: Long = 0,
    val excess: Long = 0,
    val held: Long = 0,
) {
    /** BR-PUR-009: what is still free to bill of a line of [quantity]; never below 0. */
    fun pendingOf(quantity: Long): Long = maxOf(0, quantity + excess - posted - held)
}

/**
 * The billing of each line of [orderIds] by their live invoices, never stored; [except] leaves one invoice out (a waiting invoice
 * compared with its own order). One statement through `supplier_invoice_line_order_idx` and the invoice's key. Every order of
 * [orderIds] is in the answer, with an empty map when nothing bills it.
 */
internal fun orderBilling(
    jdbc: JdbcClient,
    orderIds: Collection<UUID>,
    except: UUID? = null,
): Map<UUID, Map<Int, LineBilling>> {
    if (orderIds.isEmpty()) return emptyMap()
    val rows =
        jdbc
            .sql(
                "SELECT l.purchase_order_id, l.order_line_no, " +
                    "coalesce(sum(l.quantity) FILTER (WHERE i.status = 'CONTABILIZADA'), 0) AS posted, " +
                    "coalesce(sum(l.authorized_excess) FILTER (WHERE i.status = 'CONTABILIZADA'), 0) AS excess, " +
                    "coalesce(sum(l.quantity) FILTER (WHERE i.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')), 0) " +
                    "AS held " +
                    "FROM supplier_invoice_line l JOIN supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id " +
                    "AND i.status IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') " +
                    "WHERE l.tenant_id = :tenant AND l.purchase_order_id IN (:ids) " +
                    (if (except != null) "AND l.invoice_id <> :except " else "") +
                    "GROUP BY l.purchase_order_id, l.order_line_no ORDER BY l.purchase_order_id, l.order_line_no",
            ).param("tenant", TenantContext.require())
            .param("ids", orderIds.toSet())
            .params(if (except != null) mapOf("except" to except) else emptyMap())
            .query { rs, _ ->
                Triple(
                    rs.getObject("purchase_order_id", UUID::class.java),
                    rs.getInt("order_line_no"),
                    LineBilling(rs.getLong("posted"), rs.getLong("excess"), rs.getLong("held")),
                )
            }.list()
            .groupBy({ it.first }, { it.second to it.third })
    return orderIds.associateWith { rows[it]?.toMap() ?: emptyMap() }
}
