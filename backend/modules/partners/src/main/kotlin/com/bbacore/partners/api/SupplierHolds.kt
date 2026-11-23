package com.bbacore.partners.api

import java.util.UUID

/**
 * An upper module that holds what the company owes a supplier, which keeps the supplier from being stopped (BR-SUP-002; first:
 * `purchasing`, whose supplier invoices are the payables). `partners` asks every implementation before a supplier is made
 * `INACTIVO` or `BLOQUEADO` (UC-SUP-008 E5), with the supplier's row locked. It joins the caller's transaction and reads under the
 * request's tenant.
 */
interface SupplierHolds {
    /** What the company owes [supplierId] (cents), 0 when nothing. */
    fun balance(supplierId: UUID): Long
}
