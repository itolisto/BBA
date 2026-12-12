package com.bbacore.treasury.api

import java.util.UUID

/**
 * A petty-cash fund as the documents of other modules read it (BR-TRE-019, slice 14c-3): the cash account it moves, its branch, who
 * keeps it, the amount authorised and its ledger balance now. [balance] is the sum of the account's posted lines, voided entries and
 * their reversals together (`petty_cash_fund_balance`), in cents.
 */
data class PettyCashFundRef(
    val id: UUID,
    val name: String,
    val accountId: UUID,
    val branchId: UUID,
    val custodianUserId: UUID,
    val amount: Long,
    val status: String,
    val balance: Long,
) {
    val active: Boolean get() = status == "ACTIVO"
}

/**
 * The company's petty-cash funds, for `purchasing`, whose vouchers, report and restoring payment name one. It joins the caller's
 * transaction. Lock order (UseCase-PAY.md): a document locks its own row and its party first, then its funds in id order, then posts.
 */
interface PettyCashFunds {
    /** The fund, or null when it is not one of the company's. */
    fun find(id: UUID): PettyCashFundRef?

    /** The fund locked `FOR NO KEY UPDATE`, or null; every writer of a fund's documents takes it. */
    fun lock(id: UUID): PettyCashFundRef?

    /** The funds locked in id order; an id that is not a fund is missing from the answer. */
    fun lockAll(ids: Collection<UUID>): Map<UUID, PettyCashFundRef>
}

/**
 * What an upper module holds of a fund, implemented by `purchasing`, asked by the fund's change (UC-TRE-035): its vouchers, its
 * reports and its restoring payments live in that module's tables. Asked with the fund locked.
 */
interface PettyCashFundHolds {
    /** Cents: the fund's vouchers still open, that is `ABIERTO` and `EN_REPOSICION`. */
    fun openVouchers(fundId: UUID): Long

    /** Whether a report or a restoring payment of the fund is pending approval. */
    fun hasPendingDocuments(fundId: UUID): Boolean
}
