package com.bbacore.purchasing.api

import java.time.LocalDate
import java.util.UUID

/**
 * A DTE the company received, to be checked against its purchases (BR-INT-004, BR-INT-005; caller `integrations`, UC-INT-003). [key]
 * is the caller's own identifier of the candidate (a row's id), echoed in the answer. [issuerNit] is normalised as BR-SUP-007 (the
 * caller normalises), [vat] the IVA the file gives or null when it gives none.
 */
data class DteCandidate(
    val key: UUID,
    val issuerNit: String,
    val series: String,
    val number: String,
    val authorization: UUID?,
    val issueDate: LocalDate,
    val dteType: String,
    val total: Long,
    val vat: Long?,
)

/**
 * The supplier a candidate's NIT names, with what the analysis tests of it: [status] (BR-SUP-003, only `ACTIVO` buys), its regimes
 * and [withholdingRequired], BR-PAY-010's test (its ISR must be withheld, which an invoice cannot do yet: `PAY_WITHHOLDING_NOT_AVAILABLE`).
 */
data class DteSupplier(
    val id: UUID,
    val code: String,
    val legalName: String,
    val status: String,
    val vatRegime: String,
    val isrRegime: String,
    val isrWithholdingMode: String,
    val withholdingRequired: Boolean,
)

/** How a live supplier invoice duplicates a candidate (BR-INT-004, BR-PAY-002). */
enum class DuplicateBy {
    /** The invoice carries the candidate's authorisation, whatever its series and number. */
    AUTHORIZATION,

    /** The supplier the NIT names has a live invoice of the candidate's series and number, ignoring case. */
    SERIES_NUMBER,
}

/** A live supplier invoice of the candidate's DTE. */
data class DteInvoiceMatch(
    val id: UUID,
    val number: String,
    val by: DuplicateBy,
)

/** An open purchase order of the supplier (`APROBADA` or `FACTURADA_PARCIAL`) and what it still has to bill (UC-PUR-010's sums). */
data class DteOrderMatch(
    val id: UUID,
    val number: String,
    val orderDate: LocalDate,
    val pendingAmount: Long,
)

/** An account or a dimension value as the analysis shows it. */
data class DteRef(
    val id: UUID,
    val code: String,
    val name: String,
)

/** One finding of the expense check, as the analysis' issue codes (UseCase-INT.md, "The row analysis"). */
data class DteFinding(
    val code: String,
    val params: Map<String, Any?> = emptyMap(),
)

/**
 * What a one-line expense invoice of the candidate would be (UC-INT-005, BR-INT-005): the supplier's debit [account] (null when it
 * names none), its suggested [costCenter], whether it claims IVA credit (`GENERAL_12` and not `FPEQ`, BR-PAY-008, BR-TAX-016), its
 * [base] and [vat] at the rate of the DTE's date; and every reason it could not be recorded so, in [findings] (empty: ready).
 */
data class DteExpense(
    val account: DteRef?,
    val costCenter: DteRef?,
    val vatCredit: Boolean,
    val base: Long,
    val vat: Long,
    val findings: List<DteFinding>,
)

/**
 * The checks of one candidate: its [supplier] (null when no supplier of the company has the NIT), the live invoice it [duplicate]s,
 * the supplier's open orders whose pending amount equals the total to the cent ([matchingOrders], oldest first), how many open
 * orders with something pending the supplier has in all ([openOrders]), and the [expense] check (null without a supplier).
 */
data class DteCheck(
    val supplier: DteSupplier?,
    val duplicate: DteInvoiceMatch?,
    val matchingOrders: List<DteOrderMatch>,
    val openOrders: Int,
    val expense: DteExpense?,
)

/**
 * The purchasing side of the analysis of received DTEs (UseCase-PAY.md, "What increment 10b adds"; implemented in `purchasing.pay`).
 * A plain read under the request's tenant, no lock, set-based: a fixed number of statements whatever the number of candidates (one
 * per kind of lookup). The record checks everything again under its locks. It joins the caller's transaction.
 */
interface ReceivedDteChecks {
    /** The checks of each of [candidates], by its key. */
    fun check(candidates: Collection<DteCandidate>): Map<UUID, DteCheck>
}

/** A supplier invoice's number and status (`CONTABILIZADA`, `ANULADA`). */
data class InvoiceState(
    val id: UUID,
    val number: String,
    val status: String,
)

/**
 * The supplier invoices as another module sees them (implemented in `purchasing.pay`). Stage 1 of 10b reads their states; the
 * record of a received DTE (UC-INT-004, UC-INT-005) adds `parse`, `record` and `recordExpenses` with stage 2. It joins the caller's
 * transaction.
 */
interface SupplierInvoices {
    /** The number and status of each of [ids] that is an invoice of the tenant, in one statement; plain read. */
    fun states(ids: Collection<UUID>): Map<UUID, InvoiceState>
}
