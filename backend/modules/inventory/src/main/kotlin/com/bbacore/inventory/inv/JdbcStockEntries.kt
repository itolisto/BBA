package com.bbacore.inventory.inv

import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockEntryLine
import com.bbacore.inventory.api.StockMovedSince
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * BR-INV-011, BR-INV-012: the stock of another module's documents, written through the movement trigger every writer shares
 * (`V20261121120100__inv_stock.sql`, `V20261123140100__inv_purchase_kinds.sql`). The products are locked first, in id order, so
 * the checks below hold until the movements are in and the trigger never refuses what was checked.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcStockEntries(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) : StockEntries {
    private class Entry(
        val productId: UUID,
        val branchId: UUID,
        val sequence: Long,
        val quantity: Long,
        val value: Long,
    )

    override fun purchaseIn(
        document: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockEntryLine>,
        actor: UUID,
    ) {
        if (lines.isEmpty()) return
        val codes = lock(lines.map { it.productId })
        codes.keys.forEach { requireNotBefore(it, codes.getValue(it), branchId, date) }
        val now = clock.instant()
        lines.sortedBy { it.productId }.forEach { line ->
            insert(document, line.productId, branchId, date, KIND_IN, line.quantity, line.value, actor, now)
        }
    }

    override fun purchaseVoid(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    ): List<StockMovedSince> {
        // The type is a literal in the SQL so the partial index stock_movement_supplier_invoice_idx serves a generic plan too
        // (db-reviewer 2026-11-23, W4); it is the only document type of StockEntries so far.
        check(document.type == StockDocumentType.SUPPLIER_INVOICE)
        val tenant = TenantContext.require()
        // The document's entries, by product and newest first: the order the exits are written in.
        val entries =
            jdbc
                .sql(
                    "SELECT product_id, branch_id, sequence, quantity_in, value_in FROM stock_movement WHERE tenant_id = :tenant " +
                        "AND document_type = '$SUPPLIER_INVOICE' AND document_id = :id AND kind = 'COMPRA' " +
                        "ORDER BY product_id, branch_id, sequence DESC",
                ).param("tenant", tenant)
                .param("id", document.id)
                .query { rs, _ ->
                    Entry(
                        rs.getObject("product_id", UUID::class.java),
                        rs.getObject("branch_id", UUID::class.java),
                        rs.getLong("sequence"),
                        rs.getLong("quantity_in"),
                        rs.getLong("value_in"),
                    )
                }.list()
        if (entries.isEmpty()) return emptyList()
        val codes = lock(entries.map { it.productId })
        // BR-INV-012: no movement of another document after the document's first entry of the product at its branch, but those of
        // a supplier invoice whose entries there are all taken out (as many ANULACION_COMPRA as COMPRA). The same definition as the
        // trigger's (V20261123150000__inv_purchase_void_undone); IS NOT DISTINCT FROM, since an opening has no document type and
        // still blocks.
        val moved =
            entries
                .groupBy { it.productId to it.branchId }
                .filter { (key, group) ->
                    jdbc
                        .sql(
                            "SELECT EXISTS (SELECT 1 FROM stock_movement m WHERE m.tenant_id = :tenant AND m.product_id = :product " +
                                "AND m.branch_id = :branch AND m.sequence > :first AND (m.document_type IS DISTINCT FROM :type " +
                                "OR m.document_id IS DISTINCT FROM :id) " +
                                "AND NOT (m.document_type IS NOT DISTINCT FROM '$SUPPLIER_INVOICE' AND " +
                                "(SELECT count(*) FILTER (WHERE x.kind = '$KIND_IN') = count(*) FILTER (WHERE x.kind = '$KIND_OUT') " +
                                "FROM stock_movement x WHERE x.tenant_id = m.tenant_id AND x.document_type = '$SUPPLIER_INVOICE' " +
                                "AND x.document_id = m.document_id AND x.product_id = m.product_id AND x.branch_id = m.branch_id)))",
                        ).param("tenant", tenant)
                        .param("product", key.first)
                        .param("branch", key.second)
                        .param("first", group.minOf { it.sequence })
                        .param("type", document.type.name)
                        .param("id", document.id)
                        .query(Boolean::class.java)
                        .single()
                }.keys
                .map { it.first }
                .distinct()
                .sorted()
        if (moved.isNotEmpty()) return moved.map { StockMovedSince(it, codes.getValue(it)) }
        entries.map { it.productId to it.branchId }.distinct().forEach { (product, branch) ->
            requireNotBefore(product, codes.getValue(product), branch, date)
        }
        val now = clock.instant()
        // The trigger takes each exit's value from the COMPRA it mirrors (BR-INV-012): the value of [Entry] is not sent.
        entries.forEach { insert(document, it.productId, it.branchId, date, KIND_OUT, it.quantity, 0, actor, now) }
        return emptyList()
    }

    /** The products among [ids] locked `FOR NO KEY UPDATE` in id order; their codes by id. */
    private fun lock(ids: List<UUID>): Map<UUID, String> =
        jdbc
            .sql("SELECT id, code FROM product WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("code") }
            .list()
            .toMap()

    /** BR-INV-009 under the product's lock: a code, never the trigger's error. */
    private fun requireNotBefore(
        productId: UUID,
        code: String,
        branchId: UUID,
        date: LocalDate,
    ) {
        val last =
            jdbc
                .sql("SELECT last_date FROM stock_balance WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch")
                .param("tenant", TenantContext.require())
                .param("product", productId)
                .param("branch", branchId)
                .query { rs, _ -> rs.getObject("last_date", LocalDate::class.java) }
                .optional()
                .orElse(null)
        if (last != null && last.isAfter(date)) {
            throw ApiException(InvErrorCode.INV_MOVEMENT_BEFORE_LAST, mapOf("product" to code, "lastDate" to last.toString()))
        }
    }

    private fun insert(
        document: StockDocument,
        productId: UUID,
        branchId: UUID,
        date: LocalDate,
        kind: String,
        quantity: Long,
        value: Long,
        actor: UUID,
        now: java.time.Instant,
    ) {
        val inflow = kind == KIND_IN
        jdbc
            .sql(
                "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, " +
                    "value_in, document_type, document_id, document_number, created_at, created_by) VALUES (:id, :tenant, :product, " +
                    ":branch, :date, :kind, :quantityIn, :quantityOut, :valueIn, :type, :document, :number, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("product", productId)
            .param("branch", branchId)
            .param("date", date)
            .param("kind", kind)
            .param("quantityIn", if (inflow) quantity else 0L)
            .param("quantityOut", if (inflow) 0L else quantity)
            .param("valueIn", if (inflow) value else 0L)
            .param("type", document.type.name)
            .param("document", document.id)
            .param("number", document.number)
            .param("now", now.toSqlTimestamp())
            .param("user", actor)
            .update()
    }

    private companion object {
        const val SUPPLIER_INVOICE = "SUPPLIER_INVOICE"
        const val KIND_IN = "COMPRA"
        const val KIND_OUT = "ANULACION_COMPRA"
    }
}
