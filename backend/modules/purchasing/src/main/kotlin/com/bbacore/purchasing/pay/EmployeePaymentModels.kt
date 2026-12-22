package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Barred
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The employee a payment or an advance is for. */
@Schema(description = "The employee a payment or an advance is for")
internal data class EmployeePaymentEmployee(
    val id: UUID,
    val code: String,
    val name: String,
)

/** An advance a payment to an employee pays whole. */
internal data class EmployeePaymentAdvance(
    val id: UUID,
    val number: String,
    val amount: Long,
    @field:Schema(description = "`EMPLEADO`, or `SUELDO` for an extraordinary salary advance (BR-PAY-053)")
    val kind: AdvanceKind = AdvanceKind.EMPLEADO,
    @field:Schema(description = "A salary advance's discount date; null for any other kind") val discountDate: LocalDate? = null,
    @field:Schema(
        description = "A salary advance's payment is a cheque, or a transfer whose bank reference is recorded; null for any other kind",
    )
    val confirmed: Boolean? = null,
    @field:Schema(description = "Payroll's side of a salary advance (BR-PAY-054); null for any other kind and while it is not paid")
    val payroll: SalaryAdvancePayroll? = null,
)

/** A petty-cash fund a payment to its custodian restores (slice 14c-3, BR-PAY-048). */
internal data class EmployeePaymentFund(
    val id: UUID,
    val name: String,
    @field:Schema(description = "Cents restored into the fund") val amount: Long,
)

@Schema(
    description =
        "A payment to an employee (UC-PAY-006..011 as revised by slices 14c-2 and 14c-3, BR-PAY-044, BR-PAY-048): " +
            "advances, each paid whole, and restorations of petty-cash funds the employee keeps",
)
internal data class EmployeePaymentResponse(
    val id: UUID,
    val number: String,
    val status: PaymentStatus,
    val employee: EmployeePaymentEmployee,
    val bankAccountId: UUID,
    val method: PaymentMethod,
    val reference: String?,
    val paymentDate: LocalDate,
    val bankAmount: Long,
    val advances: List<EmployeePaymentAdvance>,
    val funds: List<EmployeePaymentFund>,
    val entry: InvoiceEntryRef?,
    val round: PaymentRoundRef,
    @field:Schema(description = "Who prepared it (the payment's recorder, who may not approve or void it, BR-APR-007)")
    val preparedBy: InvoicePerson,
    @field:Schema(description = "Who approved or rejected it; null while pending") val decidedBy: InvoicePerson?,
    val decidedAt: Instant?,
    @field:Schema(description = "BR-APR-008: why segregation of duties keeps the session from deciding this payment; null when it does not")
    val barred: Barred?,
    val version: Long,
)

@Schema(description = "The body of a payment to an employee")
internal data class EmployeePaymentRequest(
    val employeeId: UUID,
    val bankAccountId: UUID,
    @field:Schema(allowableValues = ["CHEQUE", "ACH", "ELECTRONICO"]) val method: String,
    val reference: String?,
    val paymentDate: LocalDate,
    @field:Schema(description = "The EMPLEADO advances it pays, each whole (0 to 20; with `funds`, at least one line in all)")
    val advanceIds: List<UUID>?,
    @field:Schema(description = "The petty-cash funds it restores, each for an amount (0 to 20; the employee is their custodian)")
    val funds: List<EmployeePaymentFundRequest>?,
    val notes: String?,
)

@Schema(description = "A restoration of a petty-cash fund in the body of a payment to an employee (BR-PAY-048)")
internal data class EmployeePaymentFundRequest(
    val fundId: UUID,
    @field:Schema(description = "Cents, 1 up to what the fund lacks (its amount less its ledger balance)") val amount: Long,
)

internal class EmployeePaymentCommand(
    val employeeId: UUID,
    val bankAccountId: UUID,
    val method: PaymentMethod,
    val reference: String?,
    val paymentDate: LocalDate,
    val advanceIds: List<UUID>,
    val funds: List<Fund> = emptyList(),
    val notes: String?,
) {
    class Fund(
        val fundId: UUID,
        val amount: Long,
    )
}

@Schema(description = "An employee advance (UC-PAY-029 as revised by slice 14c-2, BR-PAY-044)")
internal data class EmployeeAdvanceResponse(
    val id: UUID,
    val number: String,
    val status: AdvanceStatus,
    val employee: EmployeePaymentEmployee,
    val branchId: UUID,
    val advanceDate: LocalDate,
    val amount: Long,
    @field:Schema(description = "What it still holds: its amount once paid, less the invoices, refunds and expense report that settle it")
    val balance: Long,
    val purpose: String,
    val version: Long,
    @field:Schema(description = "`EMPLEADO`, or `SUELDO` for an extraordinary salary advance (BR-PAY-053)")
    val kind: AdvanceKind = AdvanceKind.EMPLEADO,
    @field:Schema(description = "A salary advance's discount date; null for any other kind") val discountDate: LocalDate? = null,
    @field:Schema(
        description = "A salary advance's payment is a cheque, or a transfer whose bank reference is recorded; null for any other kind",
    )
    val confirmed: Boolean? = null,
    @field:Schema(description = "Payroll's side of a salary advance (BR-PAY-054); null for any other kind and while it is not paid")
    val payroll: SalaryAdvancePayroll? = null,
)

@Schema(description = "The body of an employee advance")
internal data class EmployeeAdvanceRequest(
    val employeeId: UUID,
    val branchId: UUID,
    val advanceDate: LocalDate,
    val amount: Long,
    val purpose: String,
)

internal class EmployeeAdvanceCommand(
    val employeeId: UUID,
    val branchId: UUID,
    val advanceDate: LocalDate,
    val amount: Long,
    val purpose: String,
)

/** The filters of UC-PAY-069, already checked by the controller. */
internal class EmployeePaymentFilter(
    val employeeId: UUID?,
    val statuses: List<PaymentStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

@Schema(description = "The body of UC-PAY-072")
internal data class EmployeePaymentReferenceRequest(
    @field:Schema(maxLength = 40, pattern = "^[A-Za-z0-9/ -]+$") val reference: String,
)
