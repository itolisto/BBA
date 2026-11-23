package com.bbacore.partners.api

import java.util.UUID

/**
 * One supplier as other modules see it (UC-SUP). [status] is the code of BR-SUP-003 (`PENDIENTE_VALIDACION`,
 * `PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`, `BLOQUEADO`); only an `ACTIVO` supplier can be used by purchases.
 */
data class SupplierRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
)

/**
 * The suppliers of the request's tenant, for the modules that store references to them (`purchasing`: the supplier of a purchase
 * order, BR-PUR-007). It joins the caller's transaction.
 */
interface Suppliers {
    /**
     * The suppliers among [ids]; an id that is not a supplier of the tenant is missing from the answer. With [forShare] the rows
     * are locked shared, in id order, until the end of the caller's transaction, so a change of a supplier's status waits.
     */
    fun find(
        ids: Collection<UUID>,
        forShare: Boolean = false,
    ): Map<UUID, SupplierRef>
}
