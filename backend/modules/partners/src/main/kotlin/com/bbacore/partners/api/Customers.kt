package com.bbacore.partners.api

import java.time.LocalDate
import java.util.UUID

/**
 * One customer as other modules see it (UC-CLI). [status] is the code of BR-CLI-001 (`PENDIENTE_VALIDACION`,
 * `PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`, `BLOQUEADO`); only an `ACTIVO` customer can be invoiced;
 * [finalConsumer] marks the company's consumer final (BR-CLI-007).
 */
data class CustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
    val finalConsumer: Boolean,
)

/**
 * One customer with the terms a sale reads (UC-SAL-003): its credit (BR-CLI-003, BR-SAL-004: [creditLimit] cents, [creditDays]),
 * its exemption with its document and validity (BR-SAL-007), its own accounts (BR-CLI-012) and its default dimensions, each null
 * when not set.
 */
data class CustomerTerms(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
    val finalConsumer: Boolean,
    val creditEnabled: Boolean,
    val creditLimit: Long,
    val creditDays: Int,
    val vatExempt: Boolean,
    val exemptionDocument: String?,
    val exemptionValidUntil: LocalDate?,
    val receivablesAccountId: UUID?,
    val salesAccountId: UUID?,
    val vatDebitAccountId: UUID?,
    val defaultBranchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    /**
     * BR-CLI-013 (T-AR): `SOCIO`, `EMPLEADO`, `PUBLICO`, `INSTITUCIONAL` or `ANTERIOR` (a customer from before the segments, pending
     * classification). Credit is allowed only for `SOCIO`, `INSTITUCIONAL` and `ANTERIOR`.
     */
    val segment: String,
    /** BR-CLI-002 as revised: `NIT`, or `CUI` for a person, telling what [nit] holds. */
    val idKind: String,
    /** BR-CLI-017 (slice 14f): designated an IVA withholding agent, so its receipts may discount the IVA it withholds (BR-SAL-035). */
    val vatWithholdingAgent: Boolean = false,
) {
    /**
     * Slice 12d (BR-SAL-024): an associate takes the associate discount on a sale at the till. Derived since T-AR: the segment
     * `SOCIO`; kept until the segment discount (T-PRICE) reads [segment] itself.
     */
    val associate: Boolean get() = segment == SOCIO

    companion object {
        const val SOCIO = "SOCIO"
    }
}

/**
 * The customers of the request's tenant, for the modules that store references to them (`sales`: the customer of a sale). It joins
 * the caller's transaction. Partners' rows are locked before anything that references them (UseCase-SAL.md, "Entities"): a writer
 * takes [lock] or [share] before it inserts a row with a foreign key to the customer, so it never upgrades the key-share lock the
 * insert would take.
 */
interface Customers {
    /** The customers among [ids]; an id that is not a customer of the tenant is missing from the answer. */
    fun find(ids: Collection<UUID>): Map<UUID, CustomerRef>

    /**
     * The customer [id] with its terms, its row locked `FOR NO KEY UPDATE` until the end of the caller's transaction (null when it
     * is not a customer of the tenant). Every writer of a customer's receivables (a credit sale, its void or rejection) takes it
     * first, and a stop of the customer (UC-CLI-008, `FOR UPDATE`) waits for them (BR-SAL-004, BR-CLI-009).
     */
    fun lock(id: UUID): CustomerTerms?

    /**
     * The customer [id] with its terms, its row locked `FOR SHARE` (a cash sale, which changes no figure of the customer, so the
     * company's consumer-final and cash sales never queue on one row); a stop still waits for it.
     */
    fun share(id: UUID): CustomerTerms?

    /**
     * [lock]'s answer read without a lock, so it may run in a read-only transaction (V344 N-108: what a pending debit note would
     * post is shown from it). A writer uses [lock] or [share].
     */
    fun terms(id: UUID): CustomerTerms?
}
