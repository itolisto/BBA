package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Barred
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PAY-051: a regularisation note is requested `PENDIENTE_APROBACION`, posted `CONTABILIZADA` by another person's approval,
 * `RECHAZADA` (terminal) when that person rejects it, and `ANULADA` (terminal) once a posted one is voided by another person.
 */
internal enum class RegularisationStatus { PENDIENTE_APROBACION, CONTABILIZADA, RECHAZADA, ANULADA }

/**
 * BR-PAY-051: `CARGO` is what the supplier owes the company (a debit balance on the role `SUPPLIER_DEBIT_BALANCES`, offset in a
 * payment by a `COMPENSACION` line); `ABONO` is what the company owes the supplier (it adds to the payables, paid by a payment's
 * `REGULARIZACION` line).
 */
internal enum class RegularisationKind { CARGO, ABONO }

@Schema(description = "A regularisation note of a supplier (UC-PAY-054..059; BR-PAY-051, slice 14d-2)")
internal data class SupplierRegularisationResponse(
    val id: UUID,
    @field:Schema(description = "`REG-YYYY-NNNNNN` (BR-NUM-002), the year of the note's date") val number: String,
    val kind: RegularisationKind,
    val status: RegularisationStatus,
    val supplier: InvoiceSupplierRef,
    val noteDate: LocalDate,
    val branch: InvoiceDimensionRef,
    @field:Schema(description = "The account a `CARGO` note credits and an `ABONO` note debits") val account: InvoiceAccountRef,
    val costCenter: InvoiceDimensionRef?,
    val businessLine: InvoiceDimensionRef?,
    val project: InvoiceDimensionRef?,
    @field:Schema(description = "Cents") val amount: Long,
    @field:Schema(
        description =
            "Cents: what pending or posted payments hold of a posted note (their `COMPENSACION` or `REGULARIZACION` lines); 0 otherwise",
    ) val held: Long,
    @field:Schema(description = "Cents: what a payment may still name of a posted note, the amount less what is held; 0 otherwise")
    val open: Long,
    @field:Schema(maxLength = 500) val reason: String,
    @field:Schema(description = "The supplier-side account the entry used; null until posted") val sideAccount: InvoiceAccountRef?,
    val round: PaymentRoundRef,
    val requestedBy: InvoicePerson,
    val decidedBy: InvoicePerson?,
    val decidedAt: Instant?,
    @field:Schema(description = "BR-APR-008: why segregation of duties keeps the session from deciding this note; null when it does not")
    val barred: Barred?,
    val entry: InvoiceEntryRef?,
    val reversal: InvoiceReversalRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: InvoicePerson?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

@Schema(description = "The body of UC-PAY-054")
internal data class SupplierRegularisationRequest(
    val supplierId: UUID,
    val kind: RegularisationKind,
    @field:Schema(description = "Not before 2026-01-01, not after today in Guatemala") val noteDate: LocalDate,
    val branchId: UUID,
    @field:Schema(description = "A posting account that no system role, subledger group, bank account or item names (BR-PAY-043's)")
    val accountId: UUID,
    val costCenterId: UUID? = null,
    val businessLineId: UUID? = null,
    val projectId: UUID? = null,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long,
    @field:Schema(minLength = 1, maxLength = 500) val reason: String,
)

@Schema(description = "The body of UC-PAY-056 and UC-PAY-059")
internal data class SupplierRegularisationReasonRequest(
    @field:Schema(minLength = 1, maxLength = 500) val reason: String,
)

/** A valid body of UC-PAY-054. */
internal class RegularisationCommand(
    val supplierId: UUID,
    val kind: RegularisationKind,
    val noteDate: LocalDate,
    val branchId: UUID,
    val accountId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val amount: Long,
    val reason: String,
)

/** The filters of UC-PAY-057, already checked by the controller. */
internal class RegularisationFilter(
    val supplierId: UUID?,
    val kind: RegularisationKind?,
    val statuses: List<RegularisationStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
    /** UC-PAY-057: only posted notes with something still open for a payment to name. */
    val offsettable: Boolean,
    val q: String?,
)
