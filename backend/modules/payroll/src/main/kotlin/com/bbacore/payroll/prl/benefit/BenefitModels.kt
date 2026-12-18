package com.bbacore.payroll.prl.benefit

import com.bbacore.payroll.prl.FileRef
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PRL-048: the benefits that have an account. */
internal enum class BenefitKind {
    AGUINALDO,
    BONO14,
    VACACION,
    INDEMNIZACION,
    ;

    /** BR-PRL-050: vacation has no cash application. */
    val cashApplicable: Boolean get() = this != VACACION

    /** The system role of the provision the benefit's cash application debits (BR-PRL-050). */
    val provisionRole: String
        get() =
            when (this) {
                AGUINALDO -> "PROVISION_AGUINALDO"
                BONO14 -> "PROVISION_BONO14"
                INDEMNIZACION -> "PROVISION_SEVERANCE"
                VACACION -> "PROVISION_VACATION"
            }
}

/** BR-PRL-048: the status of an opening. */
internal enum class OpeningStatus { PENDIENTE, APROBADO, RECHAZADO }

/** BR-PRL-050: the status of a cash application. */
internal enum class ApplicationStatus { PENDIENTE, AUTORIZADA, PAGADA, RECHAZADA, ANULADA }

/** UC-PRL-071: how an application is paid. */
internal enum class VoucherMethod { TRANSFERENCIA, CHEQUE }

/** UC-PRL-061's body, for the OpenAPI document. */
internal data class BenefitOpeningRequest(
    val benefit: BenefitKind,
    @field:Schema(
        description =
            "The first day of the cycle: 1 December (AGUINALDO), 1 July (BONO14), a date on or after the hire (VACACION), " +
                "the hire date (INDEMNIZACION)",
        format = "date",
    )
    val cycleStart: LocalDate,
    @field:Schema(description = "Cents, 0 to 1 000 000 000")
    val amount: Long,
    @field:Schema(description = "Thousandths of a day, 0 to 1 000 000: given for VACACION, refused for the others")
    val days: Long?,
    @field:Schema(description = "3 to 160 characters, one line")
    val reference: String,
)

/** UC-PRL-067's body, for the OpenAPI document. */
internal data class BenefitApplicationRequest(
    val benefit: BenefitKind,
    @field:Schema(description = "Cents, above 0")
    val amount: Long,
    @field:Schema(description = "The application's date: not after today", format = "date")
    val date: LocalDate,
    @field:Schema(description = "3 to 160 characters, one line")
    val reference: String,
)

/** UC-PRL-071's body, for the OpenAPI document. */
internal data class BenefitPaymentRequest(
    val bankAccountId: UUID,
    @field:Schema(description = "On or after the application's date and not after today", format = "date")
    val date: LocalDate,
    val method: VoucherMethod,
    @field:Schema(description = "TRANSFERENCIA: 3 to 40 characters; CHEQUE: 1 to 20 digits")
    val reference: String,
)

/** UC-PRL-063, UC-PRL-070, UC-PRL-072's body. */
internal data class BenefitReasonRequest(
    @field:Schema(description = "1 to 500 characters, one line")
    val reason: String,
)

/** UC-PRL-061 (the answer), UC-PRL-062, UC-PRL-063, UC-PRL-073 (the list's item): one opening. */
internal data class BenefitOpeningResponse(
    val id: UUID,
    val employeeId: UUID,
    val employee: FileRef,
    val benefit: BenefitKind,
    val cycleStart: LocalDate,
    @field:Schema(description = "Cents")
    val amount: Long,
    @field:Schema(description = "Thousandths of a day; VACACION only")
    val days: Long?,
    val reference: String,
    val status: OpeningStatus,
    val recordedBy: UUID,
    val resolvedBy: UUID?,
    val resolvedAt: Instant?,
    val rejectReason: String?,
    val version: Long,
    val createdAt: Instant,
)

internal data class BenefitOpeningListResponse(
    val items: List<BenefitOpeningResponse>,
    val page: PageInfo,
)

/** UC-PRL-071: the voucher and the entry of a paid application. */
internal data class BenefitPaymentInfo(
    val method: VoucherMethod,
    val reference: String,
    val date: LocalDate,
    val entryId: UUID,
)

/** UC-PRL-067 (the answer), UC-PRL-068 (the list's item), UC-PRL-069 to UC-PRL-072: one application. */
internal data class BenefitApplicationResponse(
    val id: UUID,
    val employee: FileRef,
    val benefit: BenefitKind,
    val cycleStart: LocalDate,
    @field:Schema(description = "Cents")
    val amount: Long,
    val date: LocalDate,
    val reference: String,
    val status: ApplicationStatus,
    val proposedBy: UUID,
    val approvedBy: UUID?,
    val approvedAt: Instant?,
    val rejectedBy: UUID?,
    val rejectedAt: Instant?,
    val rejectReason: String?,
    val paidBy: UUID?,
    val paidAt: Instant?,
    val bankAccountId: UUID?,
    val payment: BenefitPaymentInfo?,
    val voidedBy: UUID?,
    val voidedAt: Instant?,
    val voidReason: String?,
    @field:Schema(description = "The 20h run that netted this paid application: it cannot be voided while set")
    val nettedRunId: UUID?,
    val version: Long,
    val createdAt: Instant,
)

internal data class BenefitApplicationListResponse(
    val items: List<BenefitApplicationResponse>,
    val page: PageInfo,
)

/** UC-PRL-060: a vacation account's days, in thousandths of a day (BR-PRL-049). */
internal data class BenefitDays(
    val opening: Long,
    val earned: Long,
    val taken: Long,
    val balance: Long,
)

/** UC-PRL-060: one benefit's account for one cycle, at a date, in cents. */
internal data class BenefitAccountResponse(
    val benefit: BenefitKind,
    val cycleStart: LocalDate,
    @field:Schema(description = "Null for INDEMNIZACION, whose one cycle never closes")
    val cycleEnd: LocalDate?,
    val opening: Long,
    val accrued: Long,
    val paid: Long,
    val applied: Long,
    val authorised: Long,
    @field:Schema(description = "opening + accrued - paid - applied; negative when the cycle was paid beyond what it accrued")
    val balance: Long,
    @field:Schema(description = "balance - authorised, never below 0")
    val available: Long,
    @field:Schema(description = "VACACION only")
    val days: BenefitDays?,
)

/** UC-PRL-060: the answer. */
internal data class BenefitsResponse(
    val employeeId: UUID,
    val date: LocalDate,
    val accounts: List<BenefitAccountResponse>,
    val openings: List<BenefitOpeningResponse>,
    val applications: List<BenefitApplicationResponse>,
)
