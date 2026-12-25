package com.bbacore.inventory.api

import java.time.LocalDate
import java.util.UUID

/** The documents of other modules that move stock (each joins this list with its first movement). */
enum class StockDocumentType {
    SUPPLIER_INVOICE,

    /** A sale invoice (UC-SAL-003, UC-SAL-004): its `VENTA` exits and their `ANULACION_VENTA` returns (BR-INV-013). */
    SALE,

    /** An import file's close (UC-PUR-028): its `IMPORTACION` entries (BR-PUR-019). */
    IMPORT_FILE,

    /** A supplier's credit note (UC-PAY-050, slice 14d-1): its `DEVOLUCION_COMPRA` returns and their `ANULACION_DEVOLUCION_COMPRA` undo (BR-PAY-049). */
    SUPPLIER_CREDIT_NOTE,

    /** A sale's credit note (UC-SAL-036, slice 15d stage 3): its `DEVOLUCION_VENTA` returns and their `ANULACION_DEVOLUCION_VENTA` undo (BR-SAL-039). */
    SALE_NOTE,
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

/** One exit of a sale: [quantity] thousandths of [productId] (a `PRODUCTO`). */
data class StockExitLine(
    val productId: UUID,
    val quantity: Long,
)

/**
 * One return of a supplier credit note (slice 14d-1): [quantity] thousandths of [productId] out of the purchase line the cited invoice
 * holds at the position [ordinal] among its lines of that product (0 for the first, in line order), which names the `COMPRA` it returns.
 */
data class StockReturnLine(
    val productId: UUID,
    val ordinal: Int,
    val quantity: Long,
)

/** One late cost (slice 16e-a): [value] cents added to the stock value of [productId], with no quantity. */
data class StockLateCostLine(
    val productId: UUID,
    val value: Long,
)

/** A product whose stock moved since a document's entry, so the document's stock cannot be undone (BR-INV-012). */
data class StockMovedSince(
    val productId: UUID,
    val code: String,
)

/**
 * How another module moves stock (`inventory` owns `stock_movement`; callers `purchasing`, the supplier invoices, and `sales`, the sale invoices), in the
 * caller's transaction and under the request's tenant. Both lock the products `FOR NO KEY UPDATE` in id order first (the lock order
 * of every stock writer, UseCase-INV.md) and check under those locks what the database would refuse, so the caller gets a code:
 * an entry dated before the last movement of its product and branch answers `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009), with the
 * product's code and the last date; a new entry or exit ([purchaseIn], [saleOut]) of a product that is no longer a `PRODUCTO`
 * under the lock (its kind changed after the caller read it, BR-INV-010) answers `INV_PRODUCT_KIND_CHANGED` with its code. The
 * valuation and the balances are the database's (BR-INV-001).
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
     * a movement of another document follows the document's first `COMPRA` of a product at its branch, other than one of a document
     * whose movements there are all undone (a voided supplier invoice: as many `ANULACION_COMPRA` as `COMPRA`; a voided sale: as many
     * `ANULACION_VENTA` as `VENTA`; BR-INV-012 as widened 2026-11-25): the answer is then those products, in id order; empty when
     * the stock went out.
     */
    fun purchaseVoid(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    ): List<StockMovedSince>

    /**
     * BR-INV-013: a `VENTA` movement per line at [branchId], dated [date] (the business date of the issue), naming [document], in
     * product id order (lines of one product in their given order), each valued by the trigger at the average cost (BR-INV-001).
     * Answers each line's value (cents) in the order of [lines]. Refused, writing nothing, with `INV_INSUFFICIENT_STOCK` (BR-INV-002;
     * `params.product` and `params.branch` codes, `params.available` and `params.requested` thousandths, the lines of one product
     * counted together) or `INV_MOVEMENT_BEFORE_LAST`, checked under the products' locks; since slice 12a-2 also with
     * `INV_PRODUCT_NOT_FOR_SALE` (`params.product`) for a product no longer for sale under its lock (BR-INV-017).
     */
    fun saleOut(
        document: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockExitLine>,
        actor: UUID,
    ): List<Long>

    /**
     * BR-INV-013: gives back the stock of [document]'s `VENTA` movements with `ANULACION_VENTA` movements dated [date] (the business
     * date of the void or rejection), each of its `VENTA`'s quantity and value (the trigger takes the value), in product id order
     * and, for one product, newest exit first. An inflow: no stock check refuses it; `INV_MOVEMENT_BEFORE_LAST` still does.
     * Nothing happens when the sale moved no stock.
     */
    fun saleReturn(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    )

    /**
     * BR-PUR-019 (a-54 a): an `IMPORTACION` movement per line at [branchId], dated [date] (the approval's business date), of the line's
     * quantity and landed total, naming [document] (an `IMPORT_FILE`); written in product id order. Locks the products first as
     * [purchaseIn] does and answers `INV_MOVEMENT_BEFORE_LAST` or `INV_PRODUCT_KIND_CHANGED` under those locks. An import is never
     * undone (c-37 a), so there is no matching void.
     */
    fun importClose(
        document: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockEntryLine>,
        actor: UUID,
    )

    /**
     * BR-PAY-049 (slice 14d-1, c-107 b): a `DEVOLUCION_COMPRA` movement per line at [branchId], dated [date], naming [document] (a
     * `SUPPLIER_CREDIT_NOTE`) and, for the `COMPRA` it returns, [invoice] (the cited `SUPPLIER_INVOICE`), in product id order (lines of
     * one product in their given order). Each leaves at the value its `COMPRA` came in at, not the average (BR-INV-001 as refined): the
     * trigger takes it. Answers each line's value (cents) in the order of [lines]. Refused, writing nothing, with
     * `INV_INSUFFICIENT_STOCK` (BR-INV-002), `INV_RETURN_STOCK_VALUE` or `INV_MOVEMENT_BEFORE_LAST`, checked under the products' locks.
     * The caller has checked each line's quantity against the invoice line and its earlier returns, under the invoice's lock.
     */
    fun purchaseReturn(
        document: StockDocument,
        invoice: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockReturnLine>,
        actor: UUID,
    ): List<Long>

    /**
     * Gives back the stock of [document]'s `DEVOLUCION_COMPRA` movements with `ANULACION_DEVOLUCION_COMPRA` movements dated [date], each
     * of its return's quantity and value (the trigger takes the value), in product id order and, for one product, newest return first.
     * An inflow: only `INV_MOVEMENT_BEFORE_LAST` refuses it. Nothing happens when the note returned no stock.
     */
    fun purchaseReturnVoid(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    )

    /**
     * BR-SAL-039 (slice 15d stage 3, c-99 b): a `DEVOLUCION_VENTA` movement per line at [branchId], dated [date], naming [document] (a
     * `SALE_NOTE`) and, for the `VENTA` it returns, [sale] (the credited `SALE`), in product id order (lines of one product in their
     * given order). Each comes back at the value its `VENTA` left with, not the average (BR-INV-001 as refined): the trigger takes it.
     * Answers each line's value (cents) in the order of [lines]. An inflow: only `INV_MOVEMENT_BEFORE_LAST` refuses it, checked under
     * the products' locks. The caller has checked each line's quantity against the sale line and its earlier returns, under the
     * sale's lock; [StockReturnLine.ordinal] is the sale line's place among the sale's goods lines of that product.
     */
    fun saleNoteReturn(
        document: StockDocument,
        sale: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockReturnLine>,
        actor: UUID,
    ): List<Long>

    /**
     * What [saleNoteReturn] would value each line at, in the order of [lines], reading only (V344 N-108, UC-SAL-070): the same VENTAs
     * and the same database function the movement trigger calls (`stock_sale_return_value`), so the two cannot differ. It takes no
     * lock, so it is as of this moment, and it may run in a read-only transaction. Each line names a different VENTA. It refuses as
     * the write does, `INV_MOVEMENT_BEFORE_LAST`, without marking the caller's transaction for rollback.
     */
    fun saleNoteReturnValues(
        sale: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockReturnLine>,
    ): List<Long>

    /**
     * BR-SAL-043: takes the goods of [document]'s `DEVOLUCION_VENTA` movements out again with `ANULACION_DEVOLUCION_VENTA` movements
     * dated [date], each of its return's quantity and value (the trigger takes the value), in product id order and, for one product,
     * newest return first. Refused, writing nothing, with `INV_INSUFFICIENT_STOCK` when the goods were sold since or
     * `INV_RETURN_STOCK_VALUE` when the stock holds less value than the return, and `INV_MOVEMENT_BEFORE_LAST`, checked under the
     * products' locks. Nothing happens when the note returned no stock.
     */
    fun saleNoteReturnVoid(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    )

    /**
     * What [saleNoteReturnVoid] would refuse, checked without writing (UC-SAL-041 step 6): the products locked as it locks them, so the
     * answer holds until the end of the caller's transaction, and the same three refusals.
     */
    fun saleNoteReturnVoidable(
        document: StockDocument,
        date: LocalDate,
    )

    /**
     * BR-PUR-024 (slice 16e-a): the quantity in stock at [branchId] of each of [productIds] (0 for one with no movement there), the
     * products locked `FOR NO KEY UPDATE` in id order first, as every stock writer locks them, and each checked to still be a
     * `PRODUCTO` (`INV_PRODUCT_KIND_CHANGED`). The caller reads it before it posts, so what it splits is what the movements then meet.
     */
    fun onHand(
        branchId: UUID,
        productIds: List<UUID>,
    ): Map<UUID, Long>

    /**
     * BR-PUR-024 (a-65 b): a `COSTO_POSTERIOR` movement per line at [branchId], dated [date], naming [document] (a `SUPPLIER_INVOICE`):
     * a value only, no quantity, raising the stock value of the product (so its average cost) where the stock holds some. Written in
     * product id order under the products' locks; `INV_MOVEMENT_BEFORE_LAST` answers a date before the product's last movement.
     */
    fun lateCost(
        document: StockDocument,
        branchId: UUID,
        date: LocalDate,
        lines: List<StockLateCostLine>,
        actor: UUID,
    )

    /**
     * BR-PUR-024: takes the value of [document]'s `COSTO_POSTERIOR` movements back with `ANULACION_COSTO_POSTERIOR` movements dated
     * [date], each of its `COSTO_POSTERIOR`'s value (the trigger takes it), as [purchaseVoid] does for a purchase: refused, writing
     * nothing, when a movement of another document follows a late cost, other than one of a document whose movements there are all
     * undone, or when the stock no longer stands as the late cost left it; the answer is then those products, in id order; empty
     * when the values came out (or the document had no late cost).
     */
    fun lateCostVoid(
        document: StockDocument,
        date: LocalDate,
        actor: UUID,
    ): List<StockMovedSince>
}
