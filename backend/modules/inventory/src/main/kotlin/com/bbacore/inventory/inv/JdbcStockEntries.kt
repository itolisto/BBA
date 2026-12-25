package com.bbacore.inventory.inv

import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockEntryLine
import com.bbacore.inventory.api.StockExitLine
import com.bbacore.inventory.api.StockLateCostLine
import com.bbacore.inventory.api.StockMovedSince
import com.bbacore.inventory.api.StockReturnLine
import com.bbacore.inventory.api.productNotForSale
import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.math.BigInteger
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * BR-INV-011, BR-INV-012, BR-INV-013: the stock of another module's documents, written through the movement trigger every writer shares
 * (`V20261121120100__inv_stock.sql`, `V20261123140100__inv_purchase_kinds.sql`, `V20261125100200__inv_sale_kinds.sql`). The products are locked first, in id order, so
 * the checks below hold until the movements are in and the trigger never refuses what was checked.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcStockEntries(
    private val jdbc: JdbcClient,
    private val clock: Clock,
    private val dimensions: Dimensions,
) : StockEntries {
    private class Entry(
        val productId: UUID,
        val branchId: UUID,
        val sequence: Long,
        val quantity: Long,
        val value: Long,
        val balanceQuantity: Long,
        val balanceValue: Long,
    )

    override fun purchaseIn(
        document: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockEntryLine>,
        actor: UUID,
    ) {
        if (lines.isEmpty()) return
        val codes = lock(lines.map { it.productId }, goods = true)
        codes.keys.forEach { requireNotBefore(it, codes.getValue(it), branchId, date) }
        val now = clock.instant()
        lines.sortedBy { it.productId }.forEach { line ->
            insert(document, line.productId, branchId, date, KIND_IN, line.quantity, line.value, actor, now)
        }
    }

    override fun importClose(
        document: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockEntryLine>,
        actor: UUID,
    ) {
        check(document.type == StockDocumentType.IMPORT_FILE)
        if (lines.isEmpty()) return
        val codes = lock(lines.map { it.productId }, goods = true)
        codes.keys.forEach { requireNotBefore(it, codes.getValue(it), branchId, date) }
        val now = clock.instant()
        lines.sortedBy { it.productId }.forEach { line ->
            insert(document, line.productId, branchId, date, KIND_IMPORT, line.quantity, line.value, actor, now)
        }
    }

    override fun onHand(
        branchId: UUID,
        productIds: List<UUID>,
    ): Map<UUID, Long> {
        if (productIds.isEmpty()) return emptyMap()
        lock(productIds, goods = true)
        val held =
            jdbc
                .sql(
                    "SELECT product_id, quantity FROM stock_balance WHERE tenant_id = :tenant AND branch_id = :branch " +
                        "AND product_id = ANY(:ids)",
                ).param("tenant", TenantContext.require())
                .param("branch", branchId)
                .param("ids", SqlArrayValue("uuid", *productIds.distinct().toTypedArray()))
                .query { rs, _ -> rs.getObject("product_id", UUID::class.java) to rs.getLong("quantity") }
                .list()
                .toMap()
        return productIds.distinct().associateWith { held[it] ?: 0L }
    }

    override fun lateCost(
        document: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockLateCostLine>,
        actor: UUID,
    ) {
        check(document.type == StockDocumentType.SUPPLIER_INVOICE)
        if (lines.isEmpty()) return
        val codes = lock(lines.map { it.productId }, goods = true)
        codes.keys.forEach { requireNotBefore(it, codes.getValue(it), branchId, date) }
        val now = clock.instant()
        lines.sortedBy { it.productId }.forEach { line ->
            insert(document, line.productId, branchId, date, LATE_COST, 0, line.value, actor, now)
        }
    }

    override fun lateCostVoid(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    ): List<StockMovedSince> {
        check(document.type == StockDocumentType.SUPPLIER_INVOICE)
        val tenant = TenantContext.require()
        // The document's late costs by product (one each: the split has one row per product), as BR-PUR-024 wrote them.
        val entries =
            jdbc
                .sql(
                    "SELECT product_id, branch_id, sequence, value_in, balance_quantity, balance_value FROM stock_movement " +
                        "WHERE tenant_id = :tenant AND document_type = '$SUPPLIER_INVOICE' AND document_id = :id " +
                        "AND kind = '$LATE_COST' ORDER BY product_id, branch_id, sequence DESC",
                ).param("tenant", tenant)
                .param("id", document.id)
                .query { rs, _ ->
                    Entry(
                        rs.getObject("product_id", UUID::class.java),
                        rs.getObject("branch_id", UUID::class.java),
                        rs.getLong("sequence"),
                        0L,
                        rs.getLong("value_in"),
                        rs.getLong("balance_quantity"),
                        rs.getLong("balance_value"),
                    )
                }.list()
        if (entries.isEmpty()) return emptyList()
        val codes = lock(entries.map { it.productId })
        val moved =
            entries
                .groupBy { it.productId to it.branchId }
                .filter { (key, group) ->
                    !balancesAgree(tenant, key.first, key.second, group) || movedSince(tenant, key, group, document)
                }.keys
                .map { it.first }
                .distinct()
                .sorted()
        if (moved.isNotEmpty()) return moved.map { StockMovedSince(it, codes.getValue(it)) }
        entries.map { it.productId to it.branchId }.distinct().forEach { (product, branch) ->
            requireNotBefore(product, codes.getValue(product), branch, date)
        }
        val now = clock.instant()
        // The trigger takes each undo's value from the late cost it mirrors: the value sent is 0.
        entries.forEach { insert(document, it.productId, it.branchId, date, LATE_COST_UNDO, 0, 0, actor, now) }
        return emptyList()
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
                    "SELECT product_id, branch_id, sequence, quantity_in, value_in, balance_quantity, balance_value FROM stock_movement " +
                        "WHERE tenant_id = :tenant " +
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
                        rs.getLong("balance_quantity"),
                        rs.getLong("balance_value"),
                    )
                }.list()
        if (entries.isEmpty()) return emptyList()
        val codes = lock(entries.map { it.productId })
        // BR-INV-012 (widened 2026-11-25): no movement of another document after the document's first entry of the product at its
        // branch, but those of a document whose movements there are all undone: a supplier invoice (as many ANULACION_COMPRA as
        // COMPRA) or a sale (as many ANULACION_VENTA as VENTA). The same definition as the trigger's
        // (V20261125100100__inv_void_undone_any_document): one literal branch per document type, so each partial index serves its
        // count; IS NOT DISTINCT FROM, since an opening has no document type and still blocks, as a transfer does. And, as the trigger
        // also refuses, the balances the exits would meet (security review 2026-11-25, L1): a sale whose VENTA came before the
        // purchase and its ANULACION_VENTA after is undone, yet the stock it returned stands where the purchase's exit would take
        // it out, so the trigger would raise a check_violation (a 500) where this answers the coded refusal.
        val moved =
            entries
                .groupBy { it.productId to it.branchId }
                .filter { (key, group) ->
                    !balancesAgree(tenant, key.first, key.second, group) || movedSince(tenant, key, group, document)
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

    /**
     * The trigger's balance comparison of each exit, repeated (`stock_movement_apply`, ANULACION_COMPRA): the exits are written
     * newest COMPRA first, and each must meet the stock exactly as its COMPRA left it, quantity and value, so that taking it out
     * leaves the stock as it was before that COMPRA. [group] is one product and branch's entries, newest first.
     */
    private fun balancesAgree(
        tenant: UUID,
        product: UUID,
        branch: UUID,
        group: List<Entry>,
    ): Boolean {
        val latest =
            jdbc
                .sql(
                    "SELECT balance_quantity, balance_value FROM stock_movement WHERE tenant_id = :tenant AND product_id = :product " +
                        "AND branch_id = :branch ORDER BY sequence DESC LIMIT 1",
                ).param("tenant", tenant)
                .param("product", product)
                .param("branch", branch)
                .query { rs, _ -> rs.getLong("balance_quantity") to rs.getLong("balance_value") }
                .single()
        var quantity = latest.first
        var value = latest.second
        group.forEach { entry ->
            if (quantity != entry.balanceQuantity || value != entry.balanceValue) return false
            quantity -= entry.quantity
            value -= entry.value
        }
        return true
    }

    /** A movement of another document after [group]'s first entry, but those of a document fully undone there (BR-INV-012). */
    private fun movedSince(
        tenant: UUID,
        key: Pair<UUID, UUID>,
        group: List<Entry>,
        document: StockDocument,
    ): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM stock_movement m WHERE m.tenant_id = :tenant AND m.product_id = :product " +
                    "AND m.branch_id = :branch AND m.sequence > :first AND (m.document_type IS DISTINCT FROM :type " +
                    "OR m.document_id IS DISTINCT FROM :id) " +
                    "AND NOT ((m.document_type IS NOT DISTINCT FROM '$SUPPLIER_INVOICE' AND " +
                    "(SELECT count(*) FILTER (WHERE x.kind = '$KIND_IN') = count(*) FILTER (WHERE x.kind = '$KIND_OUT') " +
                    "AND count(*) FILTER (WHERE x.kind = '$LATE_COST') = count(*) FILTER (WHERE x.kind = '$LATE_COST_UNDO') " +
                    "FROM stock_movement x WHERE x.tenant_id = m.tenant_id AND x.document_type = '$SUPPLIER_INVOICE' " +
                    "AND x.document_id = m.document_id AND x.product_id = m.product_id AND x.branch_id = m.branch_id)) " +
                    "OR (m.document_type IS NOT DISTINCT FROM '$SALE' AND " +
                    "(SELECT count(*) FILTER (WHERE x.kind = '$SALE_OUT') = count(*) FILTER (WHERE x.kind = '$SALE_RETURN') " +
                    "FROM stock_movement x WHERE x.tenant_id = m.tenant_id AND x.document_type = '$SALE' " +
                    "AND x.document_id = m.document_id AND x.product_id = m.product_id AND x.branch_id = m.branch_id)) " +
                    "OR (m.document_type IS NOT DISTINCT FROM '$CREDIT_NOTE' AND " +
                    "(SELECT count(*) FILTER (WHERE x.kind = '$RETURN_OUT') = count(*) FILTER (WHERE x.kind = '$RETURN_UNDO') " +
                    "FROM stock_movement x WHERE x.tenant_id = m.tenant_id AND x.document_type = '$CREDIT_NOTE' " +
                    "AND x.document_id = m.document_id AND x.product_id = m.product_id AND x.branch_id = m.branch_id)) " +
                    "OR (m.document_type IS NOT DISTINCT FROM '$SALE_NOTE' AND " +
                    "(SELECT count(*) FILTER (WHERE x.kind = '$NOTE_RETURN') = count(*) FILTER (WHERE x.kind = '$NOTE_UNDO') " +
                    "FROM stock_movement x WHERE x.tenant_id = m.tenant_id AND x.document_type = '$SALE_NOTE' " +
                    "AND x.document_id = m.document_id AND x.product_id = m.product_id AND x.branch_id = m.branch_id))))",
            ).param("tenant", tenant)
            .param("product", key.first)
            .param("branch", key.second)
            .param("first", group.minOf { it.sequence })
            .param("type", document.type.name)
            .param("id", document.id)
            .query(Boolean::class.java)
            .single()

    override fun saleOut(
        document: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockExitLine>,
        actor: UUID,
    ): List<Long> {
        check(document.type == StockDocumentType.SALE)
        if (lines.isEmpty()) return emptyList()
        val codes = lock(lines.map { it.productId }, goods = true, sale = true)
        val tenant = TenantContext.require()
        // BR-INV-002 under the products' locks, the lines of one product together; then BR-INV-009. In product id order, so the
        // first product short is the one named.
        val wanted = lines.groupBy { it.productId }.mapValues { (_, group) -> group.sumOf { it.quantity } }.toSortedMap()
        wanted.forEach { (product, requested) ->
            val available =
                jdbc
                    .sql("SELECT quantity FROM stock_balance WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch")
                    .param("tenant", tenant)
                    .param("product", product)
                    .param("branch", branchId)
                    .query(Long::class.java)
                    .optional()
                    .orElse(0L)
            if (requested > available) {
                val branch = dimensions.find(DimensionKind.BRANCH, listOf(branchId))[branchId]?.code
                throw ApiException(
                    InvErrorCode.INV_INSUFFICIENT_STOCK,
                    mapOf("product" to codes.getValue(product), "branch" to branch, "available" to available, "requested" to requested),
                )
            }
        }
        wanted.keys.forEach { requireNotBefore(it, codes.getValue(it), branchId, date) }
        val now = clock.instant()
        val values = arrayOfNulls<Long>(lines.size)
        lines.withIndex().sortedBy { it.value.productId }.forEach { (index, line) ->
            values[index] =
                jdbc
                    .sql(
                        "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_out, " +
                            "document_type, document_id, document_number, created_at, created_by) VALUES (:id, :tenant, :product, " +
                            ":branch, :date, '$SALE_OUT', :quantity, '$SALE', :document, :number, :now, :user) RETURNING value_out",
                    ).param("id", UuidV7.generate(now))
                    .param("tenant", tenant)
                    .param("product", line.productId)
                    .param("branch", branchId)
                    .param("date", date)
                    .param("quantity", line.quantity)
                    .param("document", document.id)
                    .param("number", document.number)
                    .param("now", now.toSqlTimestamp())
                    .param("user", actor)
                    .query(Long::class.java)
                    .single()
        }
        return values.map { checkNotNull(it) }
    }

    override fun saleReturn(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    ) {
        check(document.type == StockDocumentType.SALE)
        val tenant = TenantContext.require()
        // The sale's exits, by product and newest first: the order the returns are written in (the trigger pairs each return with
        // the latest exit not yet returned, so the reverse order of the exits).
        val exits =
            jdbc
                .sql(
                    "SELECT product_id, branch_id, quantity_out FROM stock_movement " +
                        "WHERE tenant_id = :tenant AND document_type = '$SALE' " +
                        "AND document_id = :id AND kind = '$SALE_OUT' ORDER BY product_id, branch_id, sequence DESC",
                ).param("tenant", tenant)
                .param("id", document.id)
                .query { rs, _ ->
                    Triple(
                        rs.getObject("product_id", UUID::class.java),
                        rs.getObject("branch_id", UUID::class.java),
                        rs.getLong("quantity_out"),
                    )
                }.list()
        if (exits.isEmpty()) return
        val codes = lock(exits.map { it.first })
        exits.map { it.first to it.second }.distinct().forEach { (product, branch) ->
            requireNotBefore(product, codes.getValue(product), branch, date)
        }
        val now = clock.instant()
        // The trigger takes each return's value from the VENTA it mirrors (BR-INV-013): 0 is sent.
        exits.forEach { (product, branch, quantity) ->
            insert(document, product, branch, date, SALE_RETURN, quantity, 0, actor, now)
        }
    }

    private class Purchase(
        val id: UUID,
        val quantity: Long,
        val value: Long,
        var returnedQuantity: Long,
        var returnedValue: Long,
    )

    override fun purchaseReturn(
        document: StockDocument,
        invoice: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockReturnLine>,
        actor: UUID,
    ): List<Long> {
        check(document.type == StockDocumentType.SUPPLIER_CREDIT_NOTE && invoice.type == StockDocumentType.SUPPLIER_INVOICE)
        if (lines.isEmpty()) return emptyList()
        val codes = lock(lines.map { it.productId })
        val tenant = TenantContext.require()
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(branchId))[branchId]?.code
        // The invoice's COMPRAs at the branch, by product in the order its lines were written, with what live returns hold of each.
        val live =
            "FROM stock_movement r WHERE r.tenant_id = m.tenant_id AND r.kind = '$RETURN_OUT' AND r.source_movement_id = m.id " +
                "AND NOT EXISTS (SELECT 1 FROM stock_movement u WHERE u.tenant_id = r.tenant_id AND u.kind = '$RETURN_UNDO' " +
                "AND u.source_movement_id = r.id)"
        val purchases =
            jdbc
                .sql(
                    "SELECT m.id, m.product_id, m.quantity_in, m.value_in, " +
                        "coalesce((SELECT sum(r.quantity_out) $live), 0) AS returned_quantity, " +
                        "coalesce((SELECT sum(r.value_out) $live), 0) AS returned_value " +
                        "FROM stock_movement m WHERE m.tenant_id = :tenant AND m.document_type = '$SUPPLIER_INVOICE' " +
                        "AND m.document_id = :invoice AND m.branch_id = :branch AND m.kind = '$KIND_IN' " +
                        "ORDER BY m.product_id, m.sequence",
                ).param("tenant", tenant)
                .param("invoice", invoice.id)
                .param("branch", branchId)
                .query { rs, _ ->
                    rs.getObject("product_id", UUID::class.java) to
                        Purchase(
                            rs.getObject("id", UUID::class.java),
                            rs.getLong("quantity_in"),
                            rs.getLong("value_in"),
                            rs.getLong("returned_quantity"),
                            rs.getLong("returned_value"),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        val picked =
            lines.map { line ->
                checkNotNull(purchases[line.productId]?.getOrNull(line.ordinal)) { "the cited invoice has no such purchase line" }
            }
        // BR-INV-002 under the products' locks, the lines of one product together; then BR-INV-009. In product id order.
        val wanted = lines.groupBy { it.productId }.mapValues { (_, group) -> group.sumOf { it.quantity } }.toSortedMap()
        val stock = HashMap<UUID, Pair<Long, Long>>()
        wanted.forEach { (product, requested) ->
            val balance =
                jdbc
                    .sql(
                        "SELECT quantity, value FROM stock_balance " +
                            "WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch",
                    ).param("tenant", tenant)
                    .param("product", product)
                    .param("branch", branchId)
                    .query { rs, _ -> rs.getLong("quantity") to rs.getLong("value") }
                    .optional()
                    .orElse(0L to 0L)
            if (requested > balance.first) {
                throw ApiException(
                    InvErrorCode.INV_INSUFFICIENT_STOCK,
                    mapOf("product" to codes.getValue(product), "branch" to branch, "available" to balance.first, "requested" to requested),
                )
            }
            stock[product] = balance
        }
        wanted.keys.forEach { requireNotBefore(it, codes.getValue(it), branchId, date) }
        // The trigger's value of each return and its stock-value rule, repeated in the order the rows are written, so the caller gets a
        // code (BR-PAY-049; stock_balance_empty_ck: no quantity of 0 with a value).
        val order = lines.indices.sortedWith(compareBy({ lines[it].productId }, { it }))
        val values = LongArray(lines.size)
        order.forEach { index ->
            val line = lines[index]
            val purchase = picked[index]
            val value =
                if (line.quantity == purchase.quantity - purchase.returnedQuantity) {
                    purchase.value - purchase.returnedValue
                } else {
                    minOf(purchase.value - purchase.returnedValue, share(purchase.value, line.quantity, purchase.quantity))
                }
            val (quantity, held) = stock.getValue(line.productId)
            if (value > held || (line.quantity == quantity && value != held)) {
                throw ApiException(
                    InvErrorCode.INV_RETURN_STOCK_VALUE,
                    mapOf("product" to codes.getValue(line.productId), "branch" to branch, "stockValue" to held, "returnValue" to value),
                )
            }
            stock[line.productId] = (quantity - line.quantity) to (held - value)
            purchase.returnedQuantity += line.quantity
            purchase.returnedValue += value
            values[index] = value
        }
        val now = clock.instant()
        val written = LongArray(lines.size)
        order.forEach { index ->
            val line = lines[index]
            written[index] =
                jdbc
                    .sql(
                        "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_out, " +
                            "document_type, document_id, document_number, source_movement_id, created_at, created_by) VALUES (:id, " +
                            ":tenant, :product, :branch, :date, '$RETURN_OUT', :quantity, '$CREDIT_NOTE', :document, :number, :source, " +
                            ":now, :user) RETURNING value_out",
                    ).param("id", UuidV7.generate(now))
                    .param("tenant", tenant)
                    .param("product", line.productId)
                    .param("branch", branchId)
                    .param("date", date)
                    .param("quantity", line.quantity)
                    .param("document", document.id)
                    .param("number", document.number)
                    .param("source", picked[index].id)
                    .param("now", now.toSqlTimestamp())
                    .param("user", actor)
                    .query(Long::class.java)
                    .single()
            check(written[index] == values[index]) { "the trigger valued a return at ${written[index]}, the check at ${values[index]}" }
        }
        return written.toList()
    }

    /** The trigger's share of a purchase's value for [quantity] of its [total] quantity, half up, in exact integers. */
    private fun share(
        value: Long,
        quantity: Long,
        total: Long,
    ): Long =
        BigInteger
            .valueOf(value)
            .multiply(BigInteger.valueOf(quantity))
            .multiply(BigInteger.TWO)
            .add(BigInteger.valueOf(total))
            .divide(BigInteger.valueOf(total).multiply(BigInteger.TWO))
            .toLong()

    private class Undo(
        val id: UUID,
        val productId: UUID,
        val branchId: UUID,
        val quantity: Long,
    )

    override fun purchaseReturnVoid(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    ) {
        check(document.type == StockDocumentType.SUPPLIER_CREDIT_NOTE)
        val tenant = TenantContext.require()
        // The note's returns not yet undone, by product and newest first.
        val returns =
            jdbc
                .sql(
                    "SELECT r.id, r.product_id, r.branch_id, r.quantity_out FROM stock_movement r WHERE r.tenant_id = :tenant " +
                        "AND r.document_type = '$CREDIT_NOTE' AND r.document_id = :id AND r.kind = '$RETURN_OUT' " +
                        "AND NOT EXISTS (SELECT 1 FROM stock_movement u WHERE u.tenant_id = r.tenant_id AND u.kind = '$RETURN_UNDO' " +
                        "AND u.source_movement_id = r.id) ORDER BY r.product_id, r.branch_id, r.sequence DESC",
                ).param("tenant", tenant)
                .param("id", document.id)
                .query { rs, _ ->
                    Undo(
                        rs.getObject("id", UUID::class.java),
                        rs.getObject("product_id", UUID::class.java),
                        rs.getObject("branch_id", UUID::class.java),
                        rs.getLong("quantity_out"),
                    )
                }.list()
        if (returns.isEmpty()) return
        val codes = lock(returns.map { it.productId })
        returns.map { it.productId to it.branchId }.distinct().forEach { (product, branch) ->
            requireNotBefore(product, codes.getValue(product), branch, date)
        }
        val now = clock.instant()
        returns.forEach {
            jdbc
                .sql(
                    "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, " +
                        "document_type, document_id, document_number, source_movement_id, created_at, created_by) VALUES (:id, :tenant, " +
                        ":product, :branch, :date, '$RETURN_UNDO', :quantity, 0, '$CREDIT_NOTE', :document, :number, :source, :now, :user)",
                ).param("id", UuidV7.generate(now))
                .param("tenant", tenant)
                .param("product", it.productId)
                .param("branch", it.branchId)
                .param("date", date)
                .param("quantity", it.quantity)
                .param("document", document.id)
                .param("number", document.number)
                .param("source", it.id)
                .param("now", now.toSqlTimestamp())
                .param("user", actor)
                .update()
        }
    }

    private class Sold(
        val id: UUID,
    )

    override fun saleNoteReturn(
        document: StockDocument,
        sale: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockReturnLine>,
        actor: UUID,
    ): List<Long> {
        check(document.type == StockDocumentType.SALE_NOTE && sale.type == StockDocumentType.SALE)
        if (lines.isEmpty()) return emptyList()
        val codes = lock(lines.map { it.productId })
        val tenant = TenantContext.require()
        val picked = soldBy(sale, branchId, lines)
        // BR-INV-009 under the products' locks, in product id order.
        lines
            .map { it.productId }
            .distinct()
            .sorted()
            .forEach { requireNotBefore(it, codes.getValue(it), branchId, date) }
        val now = clock.instant()
        val written = LongArray(lines.size)
        lines.indices.sortedWith(compareBy({ lines[it].productId }, { it })).forEach { index ->
            val line = lines[index]
            written[index] =
                jdbc
                    .sql(
                        "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_in, " +
                            "document_type, document_id, document_number, source_movement_id, created_at, created_by) VALUES (:id, " +
                            ":tenant, :product, :branch, :date, '$NOTE_RETURN', :quantity, '$SALE_NOTE', :document, :number, :source, " +
                            ":now, :user) RETURNING value_in",
                    ).param("id", UuidV7.generate(now))
                    .param("tenant", tenant)
                    .param("product", line.productId)
                    .param("branch", branchId)
                    .param("date", date)
                    .param("quantity", line.quantity)
                    .param("document", document.id)
                    .param("number", document.number)
                    .param("source", picked[index].id)
                    .param("now", now.toSqlTimestamp())
                    .param("user", actor)
                    .query(Long::class.java)
                    .single()
        }
        return written.toList()
    }

    // No rollback mark: the caller of a preview answers the refusal inside its own 200 (UC-SAL-035, UC-SAL-070).
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = [ApiException::class])
    override fun saleNoteReturnValues(
        sale: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockReturnLine>,
    ): List<Long> {
        check(sale.type == StockDocumentType.SALE)
        if (lines.isEmpty()) return emptyList()
        val tenant = TenantContext.require()
        val picked = soldBy(sale, branchId, lines)
        val codes =
            jdbc
                .sql("SELECT id, code FROM product WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *lines.map { it.productId }.distinct().toTypedArray()))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("code") }
                .list()
                .toMap()
        lines
            .map { it.productId }
            .distinct()
            .sorted()
            .forEach { requireNotBefore(it, codes.getValue(it), branchId, date) }
        return lines.mapIndexed { index, line ->
            jdbc
                .sql("SELECT value FROM stock_sale_return_value(:tenant, :venta, :quantity)")
                .param("tenant", tenant)
                .param("venta", picked[index].id)
                .param("quantity", line.quantity)
                .query(Long::class.java)
                .single()
        }
    }

    /** The VENTA each of [lines] returns: the sale's exits at the branch, by product in the order its goods lines were written. */
    private fun soldBy(
        sale: StockDocument,
        branchId: UUID,
        lines: List<StockReturnLine>,
    ): List<Sold> {
        val sold =
            jdbc
                .sql(
                    "SELECT m.id, m.product_id FROM stock_movement m WHERE m.tenant_id = :tenant " +
                        "AND m.document_type = '$SALE' AND m.document_id = :sale AND m.branch_id = :branch AND m.kind = '$SALE_OUT' " +
                        "ORDER BY m.product_id, m.sequence",
                ).param("tenant", TenantContext.require())
                .param("sale", sale.id)
                .param("branch", branchId)
                .query { rs, _ ->
                    rs.getObject("product_id", UUID::class.java) to Sold(rs.getObject("id", UUID::class.java))
                }.list()
                .groupBy({ it.first }, { it.second })
        return lines.map { line ->
            checkNotNull(sold[line.productId]?.getOrNull(line.ordinal)) { "the credited sale has no such goods line" }
        }
    }

    private class NoteReturn(
        val id: UUID,
        val productId: UUID,
        val branchId: UUID,
        val quantity: Long,
        val value: Long,
    )

    /** The note's returns not yet undone, by product and newest first, the products locked and the three refusals checked. */
    private fun noteReturnsToUndo(
        document: StockDocument,
        date: LocalDate,
    ): List<NoteReturn> {
        check(document.type == StockDocumentType.SALE_NOTE)
        val returns =
            jdbc
                .sql(
                    "SELECT r.id, r.product_id, r.branch_id, r.quantity_in, r.value_in FROM stock_movement r WHERE r.tenant_id = :tenant " +
                        "AND r.document_type = '$SALE_NOTE' AND r.document_id = :id AND r.kind = '$NOTE_RETURN' " +
                        "AND NOT EXISTS (SELECT 1 FROM stock_movement u WHERE u.tenant_id = r.tenant_id AND u.kind = '$NOTE_UNDO' " +
                        "AND u.source_movement_id = r.id) ORDER BY r.product_id, r.branch_id, r.sequence DESC",
                ).param("tenant", TenantContext.require())
                .param("id", document.id)
                .query { rs, _ ->
                    NoteReturn(
                        rs.getObject("id", UUID::class.java),
                        rs.getObject("product_id", UUID::class.java),
                        rs.getObject("branch_id", UUID::class.java),
                        rs.getLong("quantity_in"),
                        rs.getLong("value_in"),
                    )
                }.list()
        if (returns.isEmpty()) return returns
        val codes = lock(returns.map { it.productId })
        val tenant = TenantContext.require()
        val stock = HashMap<Pair<UUID, UUID>, Pair<Long, Long>>()
        returns.map { it.productId to it.branchId }.distinct().forEach { (product, branch) ->
            requireNotBefore(product, codes.getValue(product), branch, date)
            stock[product to branch] =
                jdbc
                    .sql(
                        "SELECT quantity, value FROM stock_balance " +
                            "WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch",
                    ).param("tenant", tenant)
                    .param("product", product)
                    .param("branch", branch)
                    .query { rs, _ -> rs.getLong("quantity") to rs.getLong("value") }
                    .optional()
                    .orElse(0L to 0L)
        }
        // BR-INV-002 (the goods were sold since) and the stock's value, in the order the exits are written, as the trigger sees them.
        returns.forEach {
            val (quantity, held) = stock.getValue(it.productId to it.branchId)
            val branch = dimensions.find(DimensionKind.BRANCH, listOf(it.branchId))[it.branchId]?.code
            if (it.quantity > quantity) {
                throw ApiException(
                    InvErrorCode.INV_INSUFFICIENT_STOCK,
                    mapOf(
                        "product" to codes.getValue(it.productId),
                        "branch" to branch,
                        "available" to quantity,
                        "requested" to it.quantity,
                    ),
                )
            }
            if (it.value > held || (it.quantity == quantity && it.value != held)) {
                throw ApiException(
                    InvErrorCode.INV_RETURN_STOCK_VALUE,
                    mapOf("product" to codes.getValue(it.productId), "branch" to branch, "stockValue" to held, "returnValue" to it.value),
                )
            }
            stock[it.productId to it.branchId] = (quantity - it.quantity) to (held - it.value)
        }
        return returns
    }

    override fun saleNoteReturnVoidable(
        document: StockDocument,
        date: LocalDate,
    ) {
        noteReturnsToUndo(document, date)
    }

    override fun saleNoteReturnVoid(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    ) {
        val returns = noteReturnsToUndo(document, date)
        val now = clock.instant()
        returns.forEach {
            jdbc
                .sql(
                    "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_out, " +
                        "document_type, document_id, document_number, source_movement_id, created_at, created_by) VALUES (:id, :tenant, " +
                        ":product, :branch, :date, '$NOTE_UNDO', :quantity, '$SALE_NOTE', :document, :number, :source, :now, :user)",
                ).param("id", UuidV7.generate(now))
                .param("tenant", TenantContext.require())
                .param("product", it.productId)
                .param("branch", it.branchId)
                .param("date", date)
                .param("quantity", it.quantity)
                .param("document", document.id)
                .param("number", document.number)
                .param("source", it.id)
                .param("now", now.toSqlTimestamp())
                .param("user", actor)
                .update()
        }
    }

    /**
     * The products among [ids] locked `FOR NO KEY UPDATE` in id order; their codes by id. With [goods] (a new entry or exit) each
     * must still be a `PRODUCTO` under the lock (BR-INV-003): the caller read the kind before, and a product without history may
     * have changed it since (BR-INV-010), which the movement trigger would refuse with a 500. A void or a return needs no check:
     * the document's own movements are history, so the kind no longer changes. With [sale] (a sale's exit) each must still be for
     * sale under the lock (BR-INV-017, slice 12a-2); a return needs no check.
     */
    private fun lock(
        ids: List<UUID>,
        goods: Boolean = false,
        sale: Boolean = false,
    ): Map<UUID, String> {
        val rows =
            jdbc
                .sql(
                    "SELECT id, code, kind, sellable FROM product WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id " +
                        "FOR NO KEY UPDATE",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
                .query { rs, _ ->
                    Locked(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("kind"), rs.getBoolean("sellable"))
                }.list()
        if (goods) {
            rows.firstOrNull { it.kind != ProductKind.PRODUCTO.name }?.let {
                throw ApiException(InvErrorCode.INV_PRODUCT_KIND_CHANGED, mapOf("product" to it.code))
            }
        }
        if (sale) rows.firstOrNull { !it.sellable }?.let { throw productNotForSale(it.code) }
        return rows.associate { it.id to it.code }
    }

    private class Locked(
        val id: UUID,
        val code: String,
        val kind: String,
        val sellable: Boolean,
    )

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
        val inflow = kind == KIND_IN || kind == SALE_RETURN || kind == KIND_IMPORT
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
            .param("valueIn", if (inflow || kind == LATE_COST) value else 0L)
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
        const val KIND_IMPORT = "IMPORTACION"
        const val LATE_COST = "COSTO_POSTERIOR"
        const val LATE_COST_UNDO = "ANULACION_COSTO_POSTERIOR"
        const val SALE = "SALE"
        const val SALE_OUT = "VENTA"
        const val SALE_RETURN = "ANULACION_VENTA"
        const val CREDIT_NOTE = "SUPPLIER_CREDIT_NOTE"
        const val RETURN_OUT = "DEVOLUCION_COMPRA"
        const val RETURN_UNDO = "ANULACION_DEVOLUCION_COMPRA"
        const val SALE_NOTE = "SALE_NOTE"
        const val NOTE_RETURN = "DEVOLUCION_VENTA"
        const val NOTE_UNDO = "ANULACION_DEVOLUCION_VENTA"
    }
}
