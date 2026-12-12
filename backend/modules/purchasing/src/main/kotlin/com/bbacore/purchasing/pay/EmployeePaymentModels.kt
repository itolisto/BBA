package com.bbacore.purchasing.pay

import io.swagger.v3.oas.annotations.media.Schema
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
)

@Schema(description = "A payment to an employee (UC-PAY-006..011 as revised by slice 14c-2, BR-PAY-044): only advances, each paid whole")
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
    val entry: InvoiceEntryRef?,
    val version: Long,
)

@Schema(description = "The body of a payment to an employee")
internal data class EmployeePaymentRequest(
    val employeeId: UUID,
    val bankAccountId: UUID,
    @field:Schema(allowableValues = ["CHEQUE", "ACH", "ELECTRONICO"]) val method: String,
    val reference: String?,
    val paymentDate: LocalDate,
    @field:Schema(description = "The EMPLEADO advances it pays, each whole (1 to 20)") val advanceIds: List<UUID>,
    val notes: String?,
)

internal class EmployeePaymentCommand(
    val employeeId: UUID,
    val bankAccountId: UUID,
    val method: PaymentMethod,
    val reference: String?,
    val paymentDate: LocalDate,
    val advanceIds: List<UUID>,
    val notes: String?,
)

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
