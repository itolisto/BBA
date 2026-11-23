package com.bbacore.inventory.api

import java.time.LocalDate
import java.util.UUID

/** The documents of other modules that move stock (each joins this list with its first movement). */
enum class StockDocumentType {
    SUPPLIER_INVOICE,
}

/** The document a movement belongs to: its type, its id and the number the kardex shows. */
data class StockDocument(
    val type: StockDocumentType,
    val id: UUID,
    val number: String,
)

/** One entry of a document: [quantity] thousandths of [productId] at [value] cents. */
data class StockEntryLine(
    val productId: UUID,
    val quantity: Long,
    val value: Long,
)

/** A product whose stock moved since a document's entry, so the document's stock cannot be undone (BR-INV-012). */
data class StockMovedSince(
    val productId: UUID,
    val code: String,
)

/**
 * How another module moves stock (`inventory` owns `stock_movement`; first caller `purchasing`, the supplier invoices), in the
 * caller's transaction and under the request's tenant. Both lock the products `FOR NO KEY UPDATE` in id order first (the lock order
 * of every stock writer, UseCase-INV.md) and check under those locks what the database would refuse, so the caller gets a code:
 * an entry dated before the last movement of its product and branch answers `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009), with the
 * product's code and the last date. The valuation and the balances are the database's (BR-INV-001).
 */
interface StockEntries {
    /**
     * BR-INV-011: a `COMPRA` movement per line at [branchId], dated [date], of the line's quantity and value, naming [document];
     * written in product id order (lines of one product in their given order).
     */
    fun purchaseIn(
        document: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockEntryLine>,
        actor: UUID,
    )

    /**
     * BR-INV-012: takes the stock of [document]'s `COMPRA` movements out with `ANULACION_COMPRA` movements dated [date], each of its
     * `COMPRA`'s quantity and value, in product id order and, for one product, newest entry first. Refused, writing nothing, when
     * a movement of another document follows the document's first `COMPRA` of a product at its branch, other than one of a supplier
     * invoice whose `COMPRA` movements there are all taken out: the answer is then those products, in id order; empty when the
     * stock went out.
     */
    fun purchaseVoid(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    ): List<StockMovedSince>
}
