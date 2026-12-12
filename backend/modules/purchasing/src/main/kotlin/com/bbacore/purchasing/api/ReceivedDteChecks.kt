package com.bbacore.purchasing.api

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.purchasing.pay.InvoiceCommand
import tools.jackson.databind.JsonNode
import java.time.Instant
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
    /** Cents: the DTE's IDP, 0 when none (since slice 17-rest stage 5, BR-TAX-030: outside the expense line and the IVA base). */
    val idp: Long = 0,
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

/**
 * A live supplier invoice of the candidate's DTE, with the DTE type it records and whether it claims IVA credit (since the fix round
 * of slice 11a-1: the analysis flags a duplicate whose invoice differs from the DTE, UC-INT-003, BR-INT-005).
 */
data class DteInvoiceMatch(
    val id: UUID,
    val number: String,
    val by: DuplicateBy,
    val dteType: String,
    val vatCredit: Boolean,
    /** `CONTABILIZADA`, or since slice 12c a status of an invoice waiting for its authorisation (BR-PAY-021), live as well. */
    val status: String,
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
 * [duplicates] holds every live invoice of the DTE (by authorisation, then by series and number, each once), [duplicate] being its
 * first: since 10b stage 2 the record checks after purchasing's locks that the only one is the invoice it has just recorded.
 */
data class DteCheck(
    val supplier: DteSupplier?,
    val duplicate: DteInvoiceMatch?,
    val matchingOrders: List<DteOrderMatch>,
    val openOrders: Int,
    val expense: DteExpense?,
    val duplicates: List<DteInvoiceMatch> = listOfNotNull(duplicate),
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

/** A supplier invoice's number and status (`CONTABILIZADA`, `ANULADA`; since slice 12c also a waiting or discarded status). */
data class InvoiceState(
    val id: UUID,
    val number: String,
    val status: String,
)

/**
 * The type of the DTE a supplier invoice records (BR-PAY-009 as revised, slice 11a-1): a regular invoice, an exchange invoice, or a
 * small taxpayer's invoice, which gives no IVA credit (BR-PAY-008). The glossary's codes, the ones a received DTE row carries. Since
 * slice 14b stage 2 also `NOFEL`, a non-FEL document typed with its support (BR-PAY-041), never a received DTE.
 */
enum class InvoiceDteType { FACT, FCAM, FPEQ, NOFEL, NDEB }

/**
 * A valid body of UC-PAY-003 (`SupplierInvoices.parse`), read exactly as `POST /api/v1/supplier-invoices` reads it. Its lines stay
 * purchasing's; a caller reads the header and the [total] to compare them with its own document (UC-INT-004 E4).
 */
class SupplierInvoiceCommand internal constructor(
    internal val command: InvoiceCommand,
) {
    val supplierId: UUID get() = command.supplierId
    val dteType: InvoiceDteType get() = command.dteType
    val dteSeries: String get() = command.dteSeries
    val dteNumber: String get() = command.dteNumber
    val dteAuthorization: UUID? get() = command.dteAuthorization
    val invoiceDate: LocalDate get() = command.invoiceDate
    val branchId: UUID get() = command.branchId
    val purchaseOrderId: UUID? get() = command.purchaseOrderId
    val vatCredit: Boolean get() = command.vatCredit

    /** BR-PAY-009 and BR-TAX-030: the invoice's total, the sum of its lines' amounts plus its IDP (cents). */
    val total: Long get() = command.total

    /** BR-TAX-030 (slice 17-rest stage 5, provisional): the IDP the body gives, 0 when none (cents). */
    val idp: Long get() = command.idp
}

/**
 * One one-line `GASTO` invoice of a bulk record (UC-INT-005, BR-INT-005): quantity 1 (1 000 thousandths) at the unit price [total]
 * less [idp] (since slice 17-rest stage 5, BR-TAX-030: the DTE's IDP, outside the line, 0 when none),
 * on [accountId], with [description], the branch and the cost centre given, no business line, project, order or notes; since slice
 * 11a-1 the DTE's [dteType], the row's.
 */
data class ExpenseInvoiceCommand(
    val supplierId: UUID,
    val dteType: InvoiceDteType,
    val dteSeries: String,
    val dteNumber: String,
    val dteAuthorization: UUID?,
    val invoiceDate: LocalDate,
    val branchId: UUID,
    val costCenterId: UUID?,
    val vatCredit: Boolean,
    val accountId: UUID,
    val description: String,
    val total: Long,
    val idp: Long = 0,
)

/** A recorded invoice's entry. */
data class RecordedEntry(
    val id: UUID,
    val number: String,
)

/**
 * What a record answers its caller: the invoice's [id], [number], [status] (`CONTABILIZADA`, or `PENDIENTE_AUTORIZACION` since slice 12c), its [entry] (null while it waits), [total] and [vat] (the IVA
 * credit it posted, cents: 0 without IVA credit; since the 10b fix round, so UC-INT-004 can record it against the DTE's), and its
 * supplier's [supplierId] and [supplierNit] as read under the supplier's lock, which the caller holds until it commits.
 */
data class RecordedInvoice(
    val id: UUID,
    val number: String,
    /** `CONTABILIZADA`, or `PENDIENTE_AUTORIZACION` when it differs from its order (BR-PAY-021, slice 12c). */
    val status: String,
    /** Null while the invoice waits (BR-PAY-021). */
    val entry: RecordedEntry?,
    val total: Long,
    val vat: Long,
    val supplierId: UUID,
    val supplierNit: String,
)

/**
 * `recordExpenses` refused the invoice at [index] of its commands with [refusal], one of UC-PAY-003's or the ledger's refusals with
 * its own code, params and field errors; nothing of the call stands (the caller's transaction rolls back).
 */
class BulkInvoiceRefused(
    val index: Int,
    val refusal: ApiException,
) : RuntimeException(refusal)

/**
 * The supplier invoices as another module sees them (implemented in `purchasing.pay`; UseCase-PAY.md, "What increment 10b adds").
 * `states` since 10b stage 1; `parse`, `record` and `recordExpenses` since stage 2 (UC-INT-004, UC-INT-005), each running UC-PAY-003's
 * own code. The writes join the caller's transaction and check themselves that [CurrentSession] holds `supplier_invoice.post`.
 */
interface SupplierInvoices {
    /** The number and status of each of [ids] that is an invoice of the tenant, in one statement; plain read. */
    fun states(ids: Collection<UUID>): Map<UUID, InvoiceState>

    /**
     * The ids of the tenant's invoices voided (`ANULADA`) at or after [since] (`voided_at`), in id order, in one statement; plain
     * read. A void is rare, so they are few, and bounded by the caller's window (slice 11a-2: `integrations.api.ReceivedDteAlerts`
     * finds through them the recorded DTE rows of the window's batches whose invoice was voided, which UC-INT-003 analyses again,
     * `UseCase-REP.md`, "Entities"; a row's invoice is recorded, and so voided, after its batch was imported).
     */
    fun voided(since: Instant): List<UUID>

    /** UC-PAY-003 E2: [body] read and validated as `POST /api/v1/supplier-invoices` does (the same parser); no lock, no write. */
    fun parse(body: JsonNode?): SupplierInvoiceCommand

    /**
     * UC-PAY-003 steps 4 to 12 in the caller's transaction: the same service method as its controller's, with its lock order, its
     * refusals (codes and params unchanged) and its audit event. `403 AUTH_FORBIDDEN` without `supplier_invoice.post`.
     */
    fun record(
        command: SupplierInvoiceCommand,
        session: CurrentSession,
    ): RecordedInvoice

    /**
     * 1 to 50 one-line expense invoices in the caller's transaction, all or none: every supplier of [commands] locked
     * `FOR NO KEY UPDATE` in id order first, the branches and cost centres `FOR SHARE`, then each invoice as UC-PAY-003 records it,
     * ordered by the year of its date and then as given (the `CMP` and `CO` counters are per year, so every caller takes them in
     * ascending year order). A refusal of one invoice throws [BulkInvoiceRefused] with its index in [commands]; a branch that is not
     * the company's or is inactive is the request's `VALIDATION_FAILED` on `branchId`. Answers in the order of [commands].
     */
    fun recordExpenses(
        commands: List<ExpenseInvoiceCommand>,
        session: CurrentSession,
    ): List<RecordedInvoice>
}
