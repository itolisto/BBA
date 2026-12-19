package com.bbacore.purchasing.pay

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

@Schema(description = "The body of UC-PAY-071: an extraordinary salary advance and its payment, prepared in one step (BR-PAY-053)")
internal data class SalaryAdvanceRequest(
    val employeeId: UUID,
    val branchId: UUID,
    val bankAccountId: UUID,
    @field:Schema(allowableValues = ["CHEQUE", "ACH", "ELECTRONICO"]) val method: String,
    @field:Schema(description = "The cheque number (required for a cheque) or the bank reference (optional for a transfer, UC-PAY-072)")
    val reference: String?,
    @field:Schema(description = "Not after today; also the payment's date") val advanceDate: LocalDate,
    @field:Schema(description = "On or after `advanceDate`, at most a year later: the day payroll may recover it from")
    val discountDate: LocalDate,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long,
    @field:Schema(maxLength = 500, description = "Defaults to \"Anticipo extraordinario de sueldo\"") val purpose: String?,
)

/** A valid body of UC-PAY-071. */
internal class SalaryAdvanceCommand(
    val employeeId: UUID,
    val branchId: UUID,
    val bankAccountId: UUID,
    val method: PaymentMethod,
    val reference: String?,
    val advanceDate: LocalDate,
    val discountDate: LocalDate,
    val amount: Long,
    val purpose: String,
)

@Schema(description = "The employees who may receive a salary advance on a date (UC-PAY-073)")
internal data class SalaryAdvanceEmployeesResponse(
    val items: List<EmployeePaymentEmployee>,
)

/**
 * Where payroll stands with a salary advance (BR-PAY-054): `SIN_CONFIRMAR` (paid by a transfer with no bank reference yet: payroll
 * does not take it), `PENDIENTE` (paid and confirmed, no run counts it), `EN_CORRIDA` (a draft run holds a decision on it, `decision`
 * and `reason`) or `DESCONTADO` (a run's payment settled it, `entryNumber`). Null while the advance is not paid.
 */
@Schema(description = "Payroll's side of a salary advance (UC-PAY-061, UC-PAY-048, UC-PAY-068)")
internal data class SalaryAdvancePayroll(
    @field:Schema(allowableValues = ["SIN_CONFIRMAR", "PENDIENTE", "EN_CORRIDA", "DESCONTADO"]) val status: String,
    @field:Schema(description = "`NOM-YYYY-NNNNNN`: the run that holds or settled it") val runNumber: String?,
    @field:Schema(allowableValues = ["DESCONTAR", "DIFERIR"]) val decision: String?,
    val reason: String?,
    @field:Schema(description = "The entry that paid the net and settled the advance") val entryNumber: String?,
)
