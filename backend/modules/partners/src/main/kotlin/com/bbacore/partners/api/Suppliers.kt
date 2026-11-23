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
 * One supplier with the terms an invoice reads (UC-PAY-003): [vatRegime] (`GENERAL_12`, `PEQUENO`, `EXENTO`), [isrRegime],
 * [isrWithholdingMode] (`NO_APLICA`, `AUTO`, `MANUAL`) and [isrPaidDirectly] (BR-PAY-008, BR-PAY-010), [creditLimit] (cents, 0
 * for none) and [creditDays] (BR-PAY-003, BR-PAY-007), its suggested cost centre and its own accounts (BR-SUP-006), each null
 * when not set.
 */
data class SupplierTerms(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
    val vatRegime: String,
    val isrRegime: String,
    val isrWithholdingMode: String,
    val isrPaidDirectly: Boolean,
    val creditLimit: Long,
    val creditDays: Int,
    val suggestedCostCenterId: UUID?,
    val debitAccountId: UUID?,
    val vatCreditAccountId: UUID?,
    val payablesAccountId: UUID?,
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

    /**
     * The supplier [id] with its terms, its row locked `FOR NO KEY UPDATE` until the end of the caller's transaction (null when it
     * is not a supplier of the tenant). Every writer of a supplier's payables (its invoices and their voids) and every stop of the
     * supplier (UC-SUP-008) lock this row first, so they run one after the other (BR-PAY-003, BR-SUP-002).
     */
    fun lock(id: UUID): SupplierTerms?
}
