package com.bbacore.sales.api

import java.time.LocalDate
import java.util.UUID

/**
 * One product's sales over a range (T-PRICE stage 3; UC-REP-020, UC-REP-021): the sums of its live sale lines less its credit notes' (below), so a report groups
 * products as it needs (class, family, business line, main supplier) without reading `sale_line` itself.
 */
data class ProductSales(
    val productId: UUID,
    /** The kind at issue (`sale_line.product_kind`); a product sold as both appears twice. */
    val productKind: String,
    /** Thousandths. */
    val quantity: Long,
    /** Cents: the lines' bases, after their share of the header discount and net of IVA (BR-SAL-005, BR-SAL-006). */
    val base: Long,
    /** Cents: the value the stock exits took (BR-SAL-015); 0 for a service. */
    val cost: Long,
    /** The number of lines summed. */
    val lines: Long,
    /** Of them, the goods lines whose stock exit took no value (BR-REP-026's "Sin costo"): a line, not the product's sum. */
    val noCostLines: Long = 0,
)

/**
 * The sales of a range by product (T-PRICE stage 3, read by `reporting`). A live sale is one `EMITIDA`: a voided sale's entry is
 * reversed on its own date (BR-JRN-014), so the books count it nowhere and neither does this read; a sale waiting for the certifier
 * is posted and counts (ADR-0018). Since slice 13b the ledger differs in two cases this read does not follow: a void across a
 * closed month is reversed today (BR-JRN-019), so the books keep the sale in its month while this read drops it, and a sale dated
 * in a closed month posts today, while this read counts it on its own date (`sale_date`), as UC-REP-020 says. In the caller's
 * transaction; no permission check (the caller's use case decides).
 *
 * Since slice 15d stage 6 the answer is net of the credit notes (NCV) dated in the range, by the note's own date and branch, not the
 * sale's: an `AUTORIZADA` note takes its returned quantity, its lines' bases and (goods) the cost its return movements took back in; a
 * note cancelled with its goods kept in stock (`stock_kept`, BR-SAL-043) takes the quantity and the cost only, its revenue entry having
 * been reversed. A product only returned in the range comes back with negative sums and `lines` 0. A debit note adds no goods and
 * waits for stage 5.
 */
interface SaleLineFacts {
    /**
     * The live sale lines dated [from] to [to] (both included), of one branch when [branchId] is given, summed by product and kind,
     * in product id order.
     */
    fun byProduct(
        from: LocalDate,
        to: LocalDate,
        branchId: UUID?,
    ): List<ProductSales>
}
