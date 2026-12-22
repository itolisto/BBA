package com.bbacore.purchasing.pay

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * BR-PAY-045 (glossary "anticipo"): what an advance is for. `PROVEEDOR` and `IMPORTACION` are of a supplier (slice 14c-1; an
 * import's is applied by its import file, slice 16); `EMPLEADO` is of an employee (slice 14c-2); `SUELDO` is an employee's extraordinary
 * salary advance (BR-PAY-053, T-TRE stage 2), paid by its own employee payment and recovered by payroll (BR-PAY-054).
 */
internal enum class AdvanceKind { PROVEEDOR, IMPORTACION, EMPLEADO, SUELDO }

/**
 * BR-PAY-045: an advance waits `PENDIENTE_PAGO` until a supplier payment's `ANTICIPO` line posts (`PAGADO`; back to `PENDIENTE_PAGO`
 * when that payment is voided); `CANCELADO` (terminal) when cancelled unpaid; `LIQUIDADO` is an employee advance settled (14c-2). A
 * paid supplier advance with nothing left shows "Liquidado" on screen, from its `balance`.
 */
internal enum class AdvanceStatus { PENDIENTE_PAGO, PAGADO, LIQUIDADO, CANCELADO }

/**
 * What a supplier payment's line pays (BR-PAY-006 as revised, slice 14c-1): an invoice, or an advance whole; since slice 14b-5
 * (BR-PAY-043) `AJUSTE`, a treasury adjustment, a debit or a credit on an account the preparer names.
 */
internal enum class PaymentLineKind {
    APLICACION,
    ANTICIPO,
    AJUSTE,

    /** BR-PAY-051 (slice 14d-2): pays an `ABONO` regularisation note, a debit of the note's supplier-side credit line. */
    REGULARIZACION,

    /** BR-PAY-052 (slice 14d-2): offsets a `CARGO` note's or a credit note's debit balance, a credit that lowers the bank's. */
    COMPENSACION,
}

/** BR-PAY-043: the side of an adjustment line of a payment. */
internal enum class AdjustmentSide { DEBITO, CREDITO }

@Schema(description = "The purchase order an advance is for (c-27 a)")
internal data class AdvanceOrderRef(
    val id: UUID,
    @field:Schema(description = "`OC-YYYY-NNNNNN`") val number: String,
    @field:Schema(description = "BR-PUR-002") val status: String,
)

@Schema(description = "A supplier payment's line that pays the advance (UC-PAY-028)")
internal data class AdvancePaymentRef(
    val id: UUID,
    @field:Schema(description = "`PAG-YYYY-NNNNNN`") val number: String,
    val status: PaymentStatus,
    val paymentDate: LocalDate,
    @field:Schema(description = "Cents: the line's amount, the advance's whole amount") val amount: Long,
)

@Schema(description = "A supplier invoice that applies the advance (UC-PAY-028, BR-PAY-032; slice 14c-1)")
internal data class AdvanceInvoiceRef(
    val id: UUID,
    @field:Schema(description = "`CMP-YYYY-NNNNNN`") val number: String,
    val status: InvoiceStatus,
    val invoiceDate: LocalDate,
    @field:Schema(description = "Cents: the invoice's total") val total: Long,
    @field:Schema(description = "Cents: the part of it the advance pays; 0 while the invoice waits (it applies when it posts)")
    val applied: Long,
    @field:Schema(description = "Cents: the ISR withheld at the application, to recover from the supplier (BR-PAY-046)") val isr: Long,
)

@Schema(description = "A refund of the advance (UC-PAY-028, BR-PAY-031; slice 14c-1 part c)")
internal data class AdvanceRefundRef(
    val id: UUID,
    @field:Schema(description = "`RAN-YYYY-NNNNNN`") val number: String,
    val status: AdvanceRefundStatus,
    val refundDate: LocalDate,
    @field:Schema(description = "Cents") val amount: Long,
)

@Schema(description = "An advance (UC-PAY-027, UC-PAY-028). `payments` and `invoices` only in the answer about one advance")
internal data class AdvanceResponse(
    val id: UUID,
    @field:Schema(description = "`ANT-YYYY-NNNNNN`, or `AEM-YYYY-NNNNNN` for an employee's advance (BR-NUM-004)") val number: String,
    val kind: AdvanceKind,
    val supplier: InvoiceSupplierRef,
    val branch: InvoiceDimensionRef,
    val advanceDate: LocalDate,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String,
    @field:Schema(description = "Cents") val amount: Long,
    @field:Schema(description = "Cents: what the advance still holds (BR-PAY-045): its amount once paid, less what applied or refunded it")
    val balance: Long,
    @field:Schema(description = "Cents: what posted invoices apply of it (BR-PAY-032)") val applied: Long,
    @field:Schema(description = "Cents: what live refunds returned of it (BR-PAY-031)") val refunded: Long,
    @field:Schema(
        description = "Cents: the ISR withheld at its applications, kept on it as ISR to recover (BR-PAY-046, provisional)",
    )
    val isrToRecover: Long,
    val purpose: String,
    val purchaseOrder: AdvanceOrderRef?,
    val status: AdvanceStatus,
    @field:Schema(description = "The account the advance lives on, fixed at its first payment's approval (the role ADVANCES's then)")
    val account: InvoiceAccountRef?,
    val cancelReason: String?,
    val cancelledAt: Instant?,
    val cancelledBy: InvoicePerson?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val recordedBy: InvoicePerson,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val payments: List<AdvancePaymentRef>? = null,
    @field:Schema(description = "The invoices that name it, in any status, newest first (UC-PAY-028); only in the answer about one advance")
    val invoices: List<AdvanceInvoiceRef>? = null,
    @field:Schema(description = "Its refunds, in any status, newest first (UC-PAY-028); only in the answer about one advance")
    val refunds: List<AdvanceRefundRef>? = null,
)

@Schema(description = "The body of UC-PAY-029")
internal data class AdvanceRequest(
    @field:Schema(allowableValues = ["PROVEEDOR", "IMPORTACION"]) val kind: AdvanceKind,
    val supplierId: UUID,
    val branchId: UUID,
    val advanceDate: LocalDate,
    @field:Schema(allowableValues = ["GTQ"], description = "Absent means GTQ; USD waits for slice 16b") val currency: String?,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long,
    @field:Schema(minLength = 1, maxLength = 500) val purpose: String,
    @field:Schema(description = "A `PROVEEDOR` advance's open order of the same supplier (c-27 a)") val purchaseOrderId: UUID?,
)

@Schema(description = "The body of UC-PAY-040")
internal data class AdvanceCancelRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** A valid body of UC-PAY-029. */
internal class AdvanceCommand(
    val kind: AdvanceKind,
    val supplierId: UUID,
    val branchId: UUID,
    val advanceDate: LocalDate,
    val amount: Long,
    val purpose: String,
    val purchaseOrderId: UUID?,
)

/** The filters of UC-PAY-068, already checked by the controller. */
internal class EmployeeAdvanceFilter(
    val employeeId: UUID?,
    val kinds: List<AdvanceKind>,
    val discountMonth: YearMonth?,
    val statuses: List<AdvanceStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

/** The filters of UC-PAY-027, already checked by the controller. */
internal class AdvanceFilter(
    val supplierId: UUID?,
    val kinds: List<AdvanceKind>,
    val statuses: List<AdvanceStatus>,
    val branchId: UUID?,
    val purchaseOrderId: UUID?,
    /** True: paid with something left (`PAGADO` and balance above 0), the advances an invoice may apply. */
    val open: Boolean?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)
