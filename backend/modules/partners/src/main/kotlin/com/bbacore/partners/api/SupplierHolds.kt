package com.bbacore.partners.api

import java.util.UUID

/**
 * An upper module that holds what the company owes a supplier, which keeps the supplier from being stopped (BR-SUP-002; first:
 * `purchasing`, whose supplier invoices are the payables). `partners` asks every implementation before a supplier is made
 * `INACTIVO` or `BLOQUEADO` (UC-SUP-008 E5), with the supplier's row locked, and to show the balances on the supplier list and page
 * (UC-SUP-001, UC-SUP-002). It joins the caller's transaction and reads under the request's tenant.
 *
 * Who may see a balance is the implementation's to decide: it owns the documents the balance sums, and the permission that reads
 * them. `partners` passes the session's permissions and never names the implementation's codes.
 */
interface SupplierHolds {
    /** What the company owes [supplierId] (cents), 0 when nothing. For the stop's check, whatever the session may read. */
    fun balance(supplierId: UUID): Long

    /**
     * What the company owes each of [supplierIds] (cents; a supplier owed nothing is 0), in one read, or null when [permissions]
     * (the session's) do not show these balances.
     */
    fun balances(
        supplierIds: Collection<UUID>,
        permissions: Set<String>,
    ): Map<UUID, Long>?

    /** What the company owes all its suppliers (cents), or null when [permissions] do not show it. */
    fun total(permissions: Set<String>): Long?

    /**
     * UC-SUP-008 E6 (BR-SUP-002, slice T-SUP): what else of [supplierId]'s is still open, which keeps it from being stopped, read
     * under the supplier's lock whatever the session may read. None by default, for an implementation that holds no orders.
     */
    fun openOrders(supplierId: UUID): SupplierOpenWork = SupplierOpenWork(0, 0)
}

/**
 * UC-SUP-008 E6: [orders], how many of the supplier's purchase orders are open (in a draft, at review or authorisation, approved
 * with an amount still to invoice, or with a revision pending); [waitingInvoices], how many invoices of its orders are neither
 * posted nor discarded: waiting for the authorisation of their differences (BR-PAY-021) or with their differences rejected
 * (BR-PAY-022; user decision 2026-12-08).
 */
data class SupplierOpenWork(
    val orders: Int,
    val waitingInvoices: Int,
    /** UC-SUP-008 E7 (BR-SUP-002, slice 16c): the supplier's import files not yet closed or cancelled (open, or with its close requested). */
    val imports: Int = 0,
)
