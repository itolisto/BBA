package com.bbacore.sales.api

import java.time.LocalDate
import java.util.UUID

/**
 * One asset line of a sale as the sale form sends it: the asset sold and the unit price asked, cents, IVA included, as the sale line
 * states it (a line of an asset is always one unit, BR-AST-017).
 */
data class SaleAssetLine(
    val assetId: UUID,
    val unitPrice: Long,
)

/**
 * What `sales` needs of an asset it sells, answered by [FixedAssetSales.prepare]: the asset's code and description (copied to the
 * sale line, which has no product) and the dimension values its revenue line carries (BR-AST-017: the sale's price is credited on the
 * asset's own branch, cost centre and business line; the debit and the IVA take the sale's).
 */
data class SaleAsset(
    val assetId: UUID,
    val code: String,
    val description: String,
    val branchId: UUID,
    val costCenterId: UUID,
    val businessLineId: UUID?,
)

/** One asset line of the sale that was issued: its number in the sale (written before [FixedAssetSales.sold] is called), the asset and its price. */
data class SoldAssetLine(
    val lineNo: Int,
    val assetId: UUID,
    val unitPrice: Long,
)

/** The sale invoice that sold [lines]: its id, its number `VTA-YYYY-NNNNNN` and its date (the document date, BR-JRN-018). */
data class SoldAssets(
    val saleId: UUID,
    val number: String,
    val saleDate: LocalDate,
    val lines: List<SoldAssetLine>,
)

/**
 * The sale of a fixed asset on a sale invoice (slice 19c; UC-SAL-003 and UC-SAL-004 as revised, UC-AST-011/013/014, BR-AST-017):
 * declared here and implemented by `assets`, the module above `sales` for this edge, in the caller's transaction, as
 * `purchasing.api.FixedAssetIntake` is for a supplier invoice. A sale whose lines name an asset is a sale of assets only (no product
 * line beside them). `sales` asks it for a sale with an asset line (and for every void of a sale, which it answers by doing nothing
 * for a sale with none), and refuses an asset line when none is wired (fail closed; its own tests wire a stub).
 *
 * Every refusal is an `ApiException` of `assets`, answered as it is: `VALIDATION_FAILED` with the field `lines[i].fixedAssetId`
 * (`REFERENCE_NOT_FOUND` for an asset of no company or of another, `NOT_UNIQUE` for one named twice), `AST_ASSET_STATUS_INVALID`,
 * `AST_MOVEMENT_PENDING`, `AST_DEPRECIATION_INCOMPLETE`, `AST_ASSET_DEPRECIATED` (a live depreciation after the sale's month),
 * `AST_SALE_NOT_AUTHORIZED` and `AST_SYSTEM_ACCOUNT_MISSING`.
 *
 * Lock order of the caller (the 19c list): the customer, then [prepare] (the company's depreciation advisory lock, the assets in id
 * order `FOR NO KEY UPDATE`, their authorisations `FOR UPDATE`), then the sale's `VTA` counter, then the ledger: the sale's entry `VE`
 * first, then [sold]'s entry `BAJ`.
 */
interface FixedAssetSales {
    /**
     * Before the sale's counter and entries, after the customer's lock: checks each asset of [lines] (in the order of the sale's
     * lines, whose position is the `i` of `lines[i]`) is sellable on [saleDate] and answers, in the same order, what the sale line
     * copies. Sellable: `ACTIVO` with no movement waiting, its depreciation complete through [saleDate]'s month (BR-AST-018) with
     * none after it, and an authorisation in force on [saleDate] (an approved sale authorisation, unused, whose approval's date is on
     * or before it and whose last day is on or after it) at a price no higher than the line's. The locks it takes are held to the
     * end of the transaction.
     */
    fun prepare(
        lines: List<SaleAssetLine>,
        saleDate: LocalDate,
    ): List<SaleAsset>

    /**
     * In the sale's transaction after its lines and its entry `VE` are written (the foreign key of the movement to the sale's line
     * is deferred to commit): applies each line's authorisation to the sale (its id, line, number and date), posts the asset's
     * disposal entry `BAJ` dated [SoldAssets.saleDate] with the sale's number as its reference, sets the asset `VENDIDO` on that date.
     * Checks again what [prepare] checked (nothing can have changed under its locks; a failure here is a defect and rolls the sale
     * back). The disposal needs the role `ASSET_SALE_COST` when the asset has a book value (`AST_SYSTEM_ACCOUNT_MISSING`).
     */
    fun sold(
        sale: SoldAssets,
        actor: UUID,
    )

    /**
     * UC-SAL-004 step 4, in the sale's transaction before its entries are voided: locks the sale's assets `FOR NO KEY UPDATE` in id
     * order and their applied movements, then asks the ledger what the void of each disposal entry would refuse (`Postings.checkVoid`,
     * with [keepDate] as the sale's own check passes it). Nothing happens for a sale with no asset line.
     */
    fun checkVoid(
        saleId: UUID,
        keepDate: Boolean,
    )

    /**
     * The sale's void, by a person or by the system when the certifier rejects it (BR-SAL-012, BR-SAL-013), in the transaction of the
     * sale's own reversal: reverses each disposal entry (`Postings.voidFor`, dated by BR-JRN-019), sets the movement `ANULADO` with
     * [reason], [actor] and the time, and the asset `ACTIVO` again, its authorisation used up. It has no refusal of its own (the
     * ledger's refusals, a closed current month, remain, as for the sale's own entries). A month the asset missed while it was sold is
     * depreciated by the next run if it is still open (BR-AST-009).
     */
    fun voided(
        saleId: UUID,
        reason: String,
        actor: UUID,
    )
}
