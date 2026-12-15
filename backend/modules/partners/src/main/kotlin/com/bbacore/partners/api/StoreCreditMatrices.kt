package com.bbacore.partners.api

import java.util.UUID

/**
 * The store-credit instalment matrix a credit sale of an associate is planned by (V270 build, track T-AR; BR-CLI-019, BR-CLI-020).
 * `partners` owns the versions and their approval (UC-CLI-026..030); `sales` reads the version in force when it stamps a plan
 * (UC-SAL-003 A20), without a lock: a version in force is never changed, only replaced by a newer one (a plan keeps the version
 * stamped on it, BR-SAL-046). It joins the caller's transaction and reads under the request's tenant.
 */
interface StoreCreditMatrices {
    /** The version in force, or null while none is approved (V270's "Propuesta pendiente de confirmar"). */
    fun inForce(): StoreCreditMatrix?

    /** The version [id] of the company, in any status, or null. */
    fun byId(id: UUID): StoreCreditMatrix?
}

/** A version's number and its ranges in row order, the ceilings strictly increasing. */
data class StoreCreditMatrix(
    val id: UUID,
    val number: Int,
    val ranges: List<StoreCreditRange>,
) {
    /**
     * The instalments for a Souvenirs amount of [amount] cents on the associate's [turn] (1 first purchase, 2 second): the first
     * range whose ceiling is not below the amount (V270 L28792), or null when the amount is above the last ceiling or [turn] is not
     * 1 or 2 (a third purchase), which waits for UC-SAL-054 (BR-SAL-046).
     */
    fun instalmentsFor(
        amount: Long,
        turn: Int,
    ): Int? {
        val range = ranges.firstOrNull { amount <= it.ceiling } ?: return null
        return when (turn) {
            1 -> range.firstPurchase
            2 -> range.secondPurchase
            else -> null
        }
    }
}

/** One row of the matrix: up to [ceiling] cents, [firstPurchase] and [secondPurchase] monthly instalments (1 to 120). */
data class StoreCreditRange(
    val ceiling: Long,
    val firstPurchase: Int,
    val secondPurchase: Int,
)
