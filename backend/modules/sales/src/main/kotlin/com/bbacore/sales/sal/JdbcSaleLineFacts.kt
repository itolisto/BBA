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
 * with a branch), their lines by the primary key `(tenant_id, sale_id, line_no)`, summed by product in one statement; since slice 15d
 * stage 6 less the credit notes dated in the range (BR-REP-025).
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
        val sold =
            (if (branchId == null) spec else spec.param("branch", branchId))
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
        return net(sold, notes(from, to, branchId))
    }

    /** One product's credit notes over the range: what they returned and credited, by the note's date and branch. */
    private class NoteSums(
        val productId: UUID,
        val productKind: String,
        val quantity: Long,
        val base: Long,
        val cost: Long,
    )

    /**
     * Slice 15d stage 6 (BR-REP-025, UC-REP-020, UC-REP-021): the credit notes (NCV) dated in the range, by the note's own date, from
     * the lines that name their sale line's product. A note counts while it is `AUTORIZADA`; a note cancelled with its goods kept in
     * stock (`stock_kept`, BR-SAL-043) counts for its goods and their cost only: the stock came back and its cost entry stands, but
     * its revenue entry was reversed. The cost is what the returned goods' movements took back in (`DEVOLUCION_VENTA`). A debit note
     * adds no goods; its lines' base counts as a negative credit (stage 5).
     */
    private fun notes(
        from: LocalDate,
        to: LocalDate,
        branchId: UUID?,
    ): List<NoteSums> {
        val branch = if (branchId == null) "" else "AND n.branch_id = :branch "
        val live = "n.type = 'NCV' AND (n.status = 'AUTORIZADA' OR (n.status = 'ANULADA' AND n.stock_kept)) "
        val liveLines = "n.type IN ('NCV', 'NDV') AND (n.status = 'AUTORIZADA' OR (n.status = 'ANULADA' AND n.stock_kept)) "
        val range = "n.note_date BETWEEN :from AND :to "
        val lines =
            jdbc
                .sql(
                    "SELECT l.product_id, l.product_kind, sum(nl.quantity_returned) AS quantity, " +
                        // Stage 5: a debit note raises the sales' base of its lines (a negative credit), and returns no goods.
                        "coalesce(sum(CASE n.type WHEN 'NDV' THEN -nl.base ELSE nl.base END) FILTER (WHERE n.status = 'AUTORIZADA'), 0) " +
                        "AS base " +
                        "FROM sale_note n JOIN sale_note_line nl ON nl.tenant_id = n.tenant_id AND nl.note_id = n.id " +
                        "JOIN sale_line l ON l.tenant_id = nl.tenant_id AND l.sale_id = nl.sale_id AND l.line_no = nl.sale_line_no " +
                        "WHERE n.tenant_id = :tenant AND $liveLines AND $range $branch AND l.product_id IS NOT NULL " +
                        "GROUP BY l.product_id, l.product_kind ORDER BY l.product_id, l.product_kind",
                ).param("tenant", TenantContext.require())
                .param("from", from)
                .param("to", to)
        val costs =
            jdbc
                .sql(
                    "SELECT m.product_id, sum(m.value_in) AS cost FROM stock_movement m " +
                        "JOIN sale_note n ON n.tenant_id = m.tenant_id AND n.id = m.document_id " +
                        "WHERE m.tenant_id = :tenant AND m.document_type = 'SALE_NOTE' AND m.kind = 'DEVOLUCION_VENTA' " +
                        "AND $live AND $range $branch GROUP BY m.product_id ORDER BY m.product_id",
                ).param("tenant", TenantContext.require())
                .param("from", from)
                .param("to", to)
        val cost =
            (if (branchId == null) costs else costs.param("branch", branchId))
                .query { rs, _ -> rs.getObject("product_id", UUID::class.java) to rs.getLong("cost") }
                .list()
                .toMap()
        return (if (branchId == null) lines else lines.param("branch", branchId))
            .query { rs, _ ->
                val product = rs.getObject("product_id", UUID::class.java)
                NoteSums(
                    productId = product,
                    productKind = rs.getString("product_kind"),
                    quantity = rs.getLong("quantity"),
                    base = rs.getLong("base"),
                    // A product's returned cost belongs to its goods line, never to a service line.
                    cost = if (rs.getString("product_kind") == GOODS) cost[product] ?: 0 else 0,
                )
            }.list()
    }

    /** The sold sums less the notes': a product only returned in the range shows with negative sums and no line of its own. */
    private fun net(
        sold: List<ProductSales>,
        notes: List<NoteSums>,
    ): List<ProductSales> {
        if (notes.isEmpty()) return sold
        val byKey = sold.associateBy { it.productId to it.productKind }.toMutableMap()
        notes.forEach { note ->
            val key = note.productId to note.productKind
            val row = byKey[key] ?: ProductSales(note.productId, note.productKind, 0, 0, 0, 0)
            byKey[key] =
                row.copy(quantity = row.quantity - note.quantity, base = row.base - note.base, cost = row.cost - note.cost)
        }
        return byKey.values.sortedWith(compareBy({ it.productId }, { it.productKind }))
    }

    private companion object {
        const val GOODS = "PRODUCTO"
    }
}
