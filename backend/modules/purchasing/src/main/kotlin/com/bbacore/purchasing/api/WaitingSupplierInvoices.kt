package com.bbacore.purchasing.api

import com.bbacore.approval.api.PendingCount
import java.util.UUID

/** The supplier invoices of a month that wait for their authorisation: how many, and the first of their numbers in order. */
data class WaitingInvoicesOfMonth(
    val count: Long,
    val numbers: List<String>,
)

/**
 * The supplier invoices waiting for the authorisation of their differences (BR-PAY-021, slice 12c): `PENDIENTE_AUTORIZACION` and
 * `DIFERENCIA_RECHAZADA`. Joins the caller's transaction and reads under the request's tenant; no permission check: the caller asks
 * only for a holder of the codes it shows.
 */
interface WaitingSupplierInvoices {
    /**
     * The waiting invoices dated in [year] and [month]: all of them counted, at most [limit] numbers. For the period close of slice 13
     * (its check 5, c-72 b); until then the same read holds the close through `ledger.api.PeriodHolds` (BR-PER-005 widened by D4).
     */
    fun inMonth(
        year: Int,
        month: Int,
        limit: Int = 20,
    ): WaitingInvoicesOfMonth

    /**
     * The invoices `PENDIENTE_AUTORIZACION` whose differences [actor] may authorise now (UC-PAY-012): `waiting` holds them all,
     * `count` those [actor] did not record (BR-PAY-022, E4), whose open round does not bar them (BR-APR-002: whoever compared it again
     * submitted that round, UC-PAY-015) and whose order has no pending revision (E9, BR-PUR-010). Read from the invoices' own status
     * and current round, so a discarded invoice is never counted. For UC-REP-004's `SUPPLIER_INVOICE_AUTHORIZATION`.
     */
    fun toAuthorize(actor: UUID): PendingCount
}
