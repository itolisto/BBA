package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.IsrMethod
import com.bbacore.payroll.prl.LicenceStatus
import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PayScheme
import com.bbacore.payroll.prl.PaymentMethod
import com.bbacore.payroll.prl.WorkActivity
import com.bbacore.payroll.prl.WorkCentre
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PRL-071: what a personnel movement is. */
internal enum class MovementKind { ALTA, BAJA, SUSPENSION }

/** BR-PRL-071: a draft, registered (takes effect in the fortnight's run), authorised by the run's approval, withdrawn, or a discarded draft. */
internal enum class MovementStatus { BORRADOR, REGISTRADA, AUTORIZADA, RETIRADA, DESCARTADA }

/** A suspension's proof as stored with the movement (ADR-0019; stage 2). */
internal data class MovementProof(
    val name: String,
    val mime: String,
    val size: Long,
)

/** UC-PRL-106: one row of the movements' list; UC-PRL-100, 101, 104, 105 and 107 answer it with [MovementResponse]'s `values`. */
internal data class MovementItem(
    val id: UUID,
    val number: String,
    val kind: MovementKind,
    val status: MovementStatus,
    @field:Schema(description = "The fortnight's period; null on a draft")
    val periodId: UUID?,
    val frequency: PayFrequency?,
    @field:Schema(description = "The labour file; null on an Alta draft")
    val employeeId: UUID?,
    val employeeCode: String?,
    @field:Schema(description = "The hire date of an Alta, the termination date of a Baja, the first day of a suspension")
    val effectiveFrom: LocalDate?,
    val effectiveTo: LocalDate?,
    val reference: String?,
    @field:Schema(description = "A Baja's optional reason")
    val reason: String?,
    @field:Schema(description = "The employer IGSS number an Alta proposes while the settings hold none")
    val employerIgssNumber: String?,
    @field:Schema(description = "Cents; a suspension's backed salary adjustment")
    val salaryAdjustment: Long?,
    val proof: MovementProof?,
    val revision: Int,
    @field:Schema(description = "The run whose approval authorised it")
    val runId: UUID?,
    val recordedBy: UUID,
    val recordedAt: Instant,
    val authorisedBy: UUID?,
    val authorisedAt: Instant?,
    val withdrawnBy: UUID?,
    val withdrawnAt: Instant?,
    val withdrawReason: String?,
    val version: Long,
)

internal data class MovementListResponse(
    val items: List<MovementItem>,
    val page: PageInfo,
)

/** BR-PRL-078: one revision a correction left, with its snapshot. */
internal data class MovementRevision(
    val revision: Int,
    @field:Schema(description = "The movement as that revision held it: its dates and reference and the typed `values`")
    val snapshot: Map<String, Any?>,
    val recordedBy: UUID,
    val recordedAt: Instant,
)

/** UC-PRL-100, 101, 104, 105, 107: a movement whole. */
internal data class MovementResponse(
    val id: UUID,
    val number: String,
    val kind: MovementKind,
    val status: MovementStatus,
    val periodId: UUID?,
    val frequency: PayFrequency?,
    val employeeId: UUID?,
    val employeeCode: String?,
    val effectiveFrom: LocalDate?,
    val effectiveTo: LocalDate?,
    val reference: String?,
    val reason: String?,
    val employerIgssNumber: String?,
    val salaryAdjustment: Long?,
    val proof: MovementProof?,
    @field:Schema(
        description =
            "The typed values: a draft's as typed; a registered Alta's read from its file, employee record, opening salary and bonus " +
                "(the bank account number whole only for a holder of `employee.update` or `employee.verify`, else its last four " +
                "characters); a Baja's `terminationDate`, `reference` and `reason`",
    )
    val values: Map<String, Any?>,
    val revision: Int,
    val runId: UUID?,
    val recordedBy: UUID,
    val recordedAt: Instant,
    val authorisedBy: UUID?,
    val authorisedAt: Instant?,
    val withdrawnBy: UUID?,
    val withdrawnAt: Instant?,
    val withdrawReason: String?,
    @field:Schema(description = "The revisions a correction left, oldest first (UC-PRL-107 only; empty elsewhere)")
    val revisions: List<MovementRevision>,
    val version: Long,
)

/** UC-PRL-100's body, for the OpenAPI document: with `draft` true any field may be absent and none is checked. */
internal data class HireRequest(
    val draft: Boolean?,
    val givenNames: String?,
    val surnames: String?,
    @field:Schema(description = "13 digits")
    val cui: String?,
    val birthDate: LocalDate?,
    val address: String?,
    val phone: String?,
    val igssNumber: String?,
    val licenceStatus: LicenceStatus?,
    val licenceNumber: String?,
    val gender: String?,
    val nationality: String?,
    val position: String?,
    val scheme: PayScheme?,
    @field:Schema(description = "The company's default frequency when absent")
    val frequency: PayFrequency?,
    @field:Schema(description = "Inside the open fortnight of the frequency")
    val hireDate: LocalDate?,
    val workCentre: WorkCentre?,
    val activity: WorkActivity?,
    val restWeekday: Int?,
    val branchId: UUID?,
    val businessLineId: UUID?,
    val costCentreId: UUID?,
    val projectId: UUID?,
    val department: String?,
    val section: String?,
    @field:Schema(description = "Cents a month, 1 to 100 000 000")
    val monthlySalary: Long?,
    @field:Schema(description = "Cents a month, 1 to 100 000 000; written as a `BONO_EXTRA` concept from the hire date")
    val extraBonus: Long?,
    val overtimeAllowed: Boolean?,
    val productivityAllowed: Boolean?,
    val isrMethod: IsrMethod?,
    @field:Schema(description = "`TRANSFERENCIA` (the default) or `CHEQUE`")
    val paymentMethod: PaymentMethod?,
    val bankName: String?,
    @field:Schema(description = "`MONETARIA` or `AHORRO`")
    val bankAccountType: String?,
    val bankAccountNumber: String?,
    @field:Schema(description = "While the settings hold none: the company's employer number, the same on every pending Alta")
    val employerIgssNumber: String?,
)

/** UC-PRL-101's body; UC-PRL-104 takes the same without `employeeId`. */
internal data class TerminationMovementRequest(
    val draft: Boolean?,
    @field:Schema(description = "The labour file (`ACTIVO`)")
    val employeeId: UUID?,
    @field:Schema(description = "Inside the open fortnight and on or after the hire")
    val terminationDate: LocalDate?,
    @field:Schema(description = "3 to 100 characters: the document that supports it")
    val reference: String?,
    @field:Schema(description = "Up to 200 characters; optional")
    val reason: String?,
)

/** UC-PRL-105's body. */
internal data class MovementWithdrawRequest(
    @field:Schema(description = "3 to 300 characters, not a stock phrase; required for a registered movement, none for a draft")
    val reason: String?,
)
