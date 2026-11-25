package com.bbacore.ledger.api

/**
 * An upper module whose documents dated in a period may still wait for an outside party to settle what their entries must become
 * (BR-PER-005; first: `sales`, whose sales wait for the FEL certifier, ADR-0018). The ledger asks every implementation while it
 * holds the period's row in a close (UC-PER-003 E7), so a document posted or voided in the period meanwhile is counted. It joins
 * the caller's transaction and reads under the request's tenant.
 */
interface PeriodHolds {
    /** The holder code the close answers in `params.holder` (`SALE`). */
    val holder: String

    /** How many of the module's documents dated in [year] and [month] still wait; 0 when none. */
    fun pending(
        year: Int,
        month: Int,
    ): Long
}
