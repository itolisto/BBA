package com.bbacore.purchasing.api

import java.util.UUID

/**
 * What a branch's open purchase orders still have to bring, per product (slice 17-rest, UC-INV-037's `pending`, BR-INV-034). One home
 * for BR-PUR-009's pending: the caller never copies its arithmetic. In the caller's transaction, no lock and no permission check (the
 * caller checks `purchase_order.read`).
 */
interface OrderPending {
    /**
     * For each product of an `INVENTARIO` line of the orders `APROBADA` or `FACTURADA_PARCIAL` of [branchId], the sum of its lines'
     * pending base quantity (thousandths of the base unit: the line's quantity plus the excess its posted invoices were authorised,
     * less what they bill and what waiting invoices hold, never below 0 per line). A product with nothing pending is absent.
     */
    fun byBranch(branchId: UUID): Map<UUID, Long>
}
