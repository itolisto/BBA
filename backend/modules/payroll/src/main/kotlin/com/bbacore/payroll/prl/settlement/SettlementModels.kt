package com.bbacore.payroll.prl.settlement

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PRL-082: the cause of the termination, documentary (it changes no figure). */
internal enum class SettlementCause {
    DESPIDO_INJUSTIFICADO,
    DESPIDO_JUSTIFICADO,
    DESPIDO_INDIRECTO,
    RENUNCIA,
    OTRA,
}

/**
 * UC-PRL-036's body, for the OpenAPI document: the typed figures, cents unless stated; days in thousandths. The whole draft is replaced.
 */
internal data class SettlementDraftRequest(
    val lastDay: LocalDate,
    val cause: SettlementCause,
    val severanceDecision: SeveranceDecision,
    @field:Schema(minLength = 3, maxLength = 200, description = "The file's reference and the criterion on severance")
    val basis: String,
    @field:Schema(minimum = "0", maximum = "100000000")
    val aguinaldoBase: Long,
    @field:Schema(minimum = "0", maximum = "100000000")
    val aguinaldoPaid: Long,
    @field:Schema(minimum = "0", maximum = "100000000")
    val bono14Base: Long,
    @field:Schema(minimum = "0", maximum = "100000000")
    val bono14Paid: Long,
    @field:Schema(minimum = "0", maximum = "1000000", description = "Days pending from earlier cycles, thousandths")
    val vacationCarryDays: Long,
    @field:Schema(minimum = "15000", maximum = "365000", description = "Working days a year agreed, thousandths")
    val vacationAnnualDays: Long,
    @field:Schema(minimum = "0", maximum = "1000000", description = "Days taken or applied in the current cycle, thousandths")
    val vacationUsedDays: Long,
    @field:Schema(minimum = "0", maximum = "100000000")
    val vacationBase: Long,
    @field:Schema(minimum = "0", maximum = "100000000")
    val severanceBase: Long,
    @field:Schema(minimum = "1", maximum = "6")
    val averageMonths: Int,
    @field:Schema(minimum = "0", maximum = "100000000")
    val aguinaldoInAverage: Long,
    @field:Schema(minimum = "0", maximum = "100000000")
    val bono14InAverage: Long,
    @field:Schema(minimum = "0", maximum = "1000000000")
    val severancePaidOutside: Long,
)

/** One line of the table of UC-PRL-037 (BR-PRL-082): what the web prints. */
internal data class SettlementLineResponse(
    val concept: SettlementConcept,
    @field:Schema(description = "Cents; the severance's monthly base (rounded half up) with `SI`, null otherwise")
    val base: Long?,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    @field:Schema(description = "The days counted: earned fraction = days / cycleDays")
    val days: Long,
    val cycleDays: Long,
    @field:Schema(description = "The whole years of service (the severance line only)")
    val years: Int?,
    @field:Schema(description = "The pending vacation days, thousandths (the vacation line only)")
    val quantity: Long?,
    val earned: Long,
    val paid: Long,
    @field:Schema(description = "Earned less paid; the severance of a `PENDIENTE` draft is 0 and may be negative otherwise")
    val pending: Long,
)

internal data class SettlementComputationResponse(
    @field:Schema(description = "AGUINALDO, BONO14, VACACION and INDEMNIZACION, in that order")
    val lines: List<SettlementLineResponse>,
    @field:Schema(description = "The file's PAGADA INDEMNIZACION applications (BR-PRL-050), cents")
    val severanceCashPaid: Long,
    val severancePaidOutside: Long,
    @field:Schema(description = "The sum of the lines' pending amounts, cents; it may be negative")
    val total: Long,
    @field:Schema(description = "True with the decision PENDIENTE: the total is a subtotal")
    val subtotal: Boolean,
    @field:Schema(description = "True when the severance paid exceeds what is owed: for the labour reviewer")
    val needsReview: Boolean,
)

/** Why a stored draft no longer computes (UC-PRL-037, A1). */
internal data class SettlementComputationError(
    val reason: SettlementReason,
    @field:Schema(description = "AGUINALDO or BONO14 with APPLIED_EXCEEDS_EARNED")
    val concept: SettlementConcept?,
)

/** UC-PRL-036, UC-PRL-037: the draft with its typed figures and its computation, recomputed at each read. */
internal data class SettlementDraftResponse(
    val id: UUID,
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val employeeCode: String,
    val employeeName: String?,
    @field:Schema(allowableValues = ["ACTIVO", "BAJA"])
    val fileStatus: String,
    val hireDate: LocalDate,
    val lastDay: LocalDate,
    val cause: SettlementCause,
    val severanceDecision: SeveranceDecision,
    val basis: String,
    val aguinaldoBase: Long,
    val aguinaldoPaid: Long,
    val bono14Base: Long,
    val bono14Paid: Long,
    val vacationCarryDays: Long,
    val vacationAnnualDays: Long,
    val vacationUsedDays: Long,
    val vacationBase: Long,
    val severanceBase: Long,
    val averageMonths: Int,
    val aguinaldoInAverage: Long,
    val bono14InAverage: Long,
    val severancePaidOutside: Long,
    val savedBy: UUID,
    val savedAt: Instant,
    val version: Long,
    @field:Schema(description = "Null when the draft no longer computes: see computationError")
    val computation: SettlementComputationResponse?,
    val computationError: SettlementComputationError?,
)

/** UC-PRL-038's item. */
internal data class SettlementSummaryResponse(
    val id: UUID,
    val employeeId: UUID,
    val employeeCode: String,
    val employeeName: String?,
    @field:Schema(allowableValues = ["ACTIVO", "BAJA"])
    val fileStatus: String,
    val lastDay: LocalDate,
    val cause: SettlementCause,
    val severanceDecision: SeveranceDecision,
    val savedAt: Instant,
    @field:Schema(description = "Cents, recomputed now; null when the draft no longer computes")
    val total: Long?,
    val subtotal: Boolean?,
    val needsReview: Boolean?,
    val version: Long,
)

internal data class SettlementListResponse(
    val items: List<SettlementSummaryResponse>,
    val page: PageInfo,
)
