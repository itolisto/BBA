package com.bbacore.purchasing.api

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One `ACTIVO_FIJO` line of a supplier invoice as it posts: its number, account, description, whole units and base (cents). */
data class AssetInvoiceLine(
    val lineNo: Int,
    val accountId: UUID,
    val description: String,
    val units: Int,
    val base: Long,
)

/** The supplier invoice that posts [lines], for the assets it creates (BR-AST-005). */
data class AssetInvoice(
    val id: UUID,
    val number: String,
    val invoiceDate: LocalDate,
    val lines: List<AssetInvoiceLine>,
)

/**
 * The fixed assets a supplier invoice's `ACTIVO_FIJO` lines bring (slice 19a stage 2; UC-PAY-003, UC-PAY-004, UC-PAY-012, UC-PAY-014
 * as revised): implemented by `assets`, the module above, in the caller's transaction, as `inventory.api.ProductHistory` is by the
 * modules above `inventory`. `purchasing` asks it only for an invoice with an asset line (and every void), and refuses an asset line
 * when no implementation is wired (fail closed: the application always wires `assets`; a module's own tests wire a stub).
 */
interface FixedAssetIntake {
    /**
     * BR-AST-007: the accounts among [accountIds] that are an active class's asset account, read in one statement (UC-PAY-003 step 5,
     * and again when a waiting invoice posts).
     */
    fun assetAccountsAmong(accountIds: Collection<UUID>): Set<UUID>

    /**
     * BR-AST-005: in the transaction that posts [invoice]'s entry, after its lines are written, one `PENDIENTE` asset per unit of each
     * line, each costing the base divided by the units, the last taking the remaining cents, dated the invoice date, on the line's
     * account and its class; recorded for [actor]. Never called for an invoice that waits (BR-PAY-021).
     */
    fun created(
        invoice: AssetInvoice,
        actor: UUID,
    )

    /**
     * UC-PAY-004 (BR-AST-013): the invoice's assets locked `FOR NO KEY UPDATE` in id order, after the invoice, its order and its
     * supplier and before the entry's void (`Postings.voidFor`); refuses with `AST_ASSET_DEPRECIATED` (409) while one has a live
     * depreciation (from slice 19a stage 4). Nothing happens for an invoice without assets.
     */
    fun checkVoid(invoiceId: UUID)

    /** UC-PAY-004 (BR-AST-013): the invoice's live assets set `ANULADO` with the invoice's [reason], [actor] and time [at]. */
    fun voided(
        invoiceId: UUID,
        reason: String,
        actor: UUID,
        at: Instant,
    )
}
