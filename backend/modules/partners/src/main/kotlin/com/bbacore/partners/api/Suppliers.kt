package com.bbacore.partners.api

import java.util.UUID

/**
 * One supplier as other modules see it (UC-SUP). [status] is the code of BR-SUP-003 (`PENDIENTE_VALIDACION`,
 * `PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`, `BLOQUEADO`); only an `ACTIVO` supplier can be used by purchases.
 * [nit] is null for an `EXTERIOR` supplier (BR-SUP-022, slice T-SUP).
 */
data class SupplierRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String?,
    val status: String,
)

/**
 * One supplier with the terms an invoice and a payment read (UC-PAY-003, UC-PAY-008, UC-PAY-009): [vatRegime] (`GENERAL_12`, `PEQUENO`, `EXENTO`), [isrRegime],
 * [isrWithholdingMode] (`NO_APLICA`, `AUTO`, `MANUAL`) and [isrPaidDirectly] (BR-PAY-008, BR-PAY-010), [creditLimit] (cents, 0
 * for none) and [creditDays] (BR-PAY-003, BR-PAY-007), its suggested cost centre and its own accounts (BR-SUP-006), each null
 * when not set.
 */
data class SupplierTerms(
    val id: UUID,
    val code: String,
    val legalName: String,
    /** Null for an `EXTERIOR` supplier (BR-SUP-022). */
    val nit: String?,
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
    /** The supplier's payment method (`TRANSFERENCIA`, `ACH`, `CHEQUE`, `ELECTRONICO`), the payment page's default (UC-PAY-008). */
    val paymentMethod: String = "CHEQUE",
    /** The ledger account the supplier is paid from, the payment page's default bank account (UC-PAY-008). */
    val paymentAccountId: UUID? = null,
    /** The bank details a payment is sent to (UC-PAY-007's `payee`), each null when not set. */
    val bankName: String? = null,
    /** A code of `org.api.BankInstitutions` (BR-PAY-042, slice 14b-5); null until set. */
    val bankCode: String? = null,
    val bankAccountType: String = "MONETARIA",
    val bankAccountNumber: String? = null,
    val beneficiary: String? = null,
    /** "Datos bancarios verificados": an electronic payment needs it (BR-PAY-015). */
    val bankVerified: Boolean = false,
    /** `LOCAL` or `EXTERIOR` (BR-SUP-022, slice T-SUP): an `EXTERIOR` supplier's invoices wait for slice 16 (UC-PAY-003 E21). */
    val origin: String = "LOCAL",
    /** "Perfil fiscal verificado": a payment that withholds ISR needs it (BR-PAY-026, slice 14a). */
    val fiscalVerified: Boolean = false,
    /** An `EXTERIOR` supplier's tax id abroad, the identifier an import document copies where a local one copies the NIT (slice 16b). */
    val foreignTaxId: String? = null,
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

    /** The supplier [id] with its terms, read without a lock (for a read-only answer: a payment's payee, UC-PAY-007). */
    fun terms(id: UUID): SupplierTerms?

    /**
     * The suppliers whose NIT is one of [nits], each with the terms [terms] answers, keyed by the NIT, read without a lock in one
     * statement through the unique `(tenant_id, nit)` (since 10b: the analysis of received DTEs, `purchasing.api.ReceivedDteChecks`).
     * The NITs are compared as stored, normalised (BR-SUP-007): the caller normalises; a NIT no supplier has is missing.
     */
    fun byNits(nits: Collection<String>): Map<String, SupplierTerms>
}
