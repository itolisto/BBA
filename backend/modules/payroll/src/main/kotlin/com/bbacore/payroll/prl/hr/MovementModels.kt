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

/** UC-PRL-103's body; UC-PRL-104 takes the same without `employeeId`. */
internal data class SuspensionMovementRequest(
    val draft: Boolean?,
    @field:Schema(description = "The labour file (`ACTIVO`); required also on a draft; not sent by UC-PRL-104")
    val employeeId: UUID?,
    @field:Schema(description = "First day; on or after the hire; may be before the open fortnight")
    val dateFrom: LocalDate?,
    @field:Schema(description = "Last day, on or after `dateFrom` and on or after the open fortnight's start; may fall months later")
    val dateTo: LocalDate?,
    @field:Schema(description = "3 to 100 characters: the IGSS document")
    val reference: String?,
    @field:Schema(description = "The proof's upload (UC-PRL-102); required unless a draft; a correction keeps the proof when absent")
    val uploadId: UUID?,
    @field:Schema(description = "Cents, 0 to the monthly salary in force; absent is 0 (the backed salary adjustment)")
    val salaryAdjustment: Long?,
    @field:Schema(
        description = "The proof's file name, 1 to 100 characters, one line; absent gives `respaldo-<number>` and the type's extension",
    )
    val proofName: String?,
)

@Schema(description = "A file the client is about to send: its type and its size in bytes (UC-PRL-102)")
internal data class SuspensionProofFile(
    @field:Schema(example = "application/pdf") val contentType: String,
    val size: Long,
)

@Schema(description = "UC-PRL-102: the suspension's proof as picked")
internal data class SuspensionProofUploadRequest(
    @field:Schema(description = "PDF, JPEG or PNG, at most 1 048 576 bytes (BR-PRL-073)") val file: SuspensionProofFile,
)

@Schema(description = "A presigned `PUT`: send the file's bytes to `url` with exactly `headers` (ADR-0019)")
internal data class SuspensionProofUploadLink(
    val url: String,
    val headers: Map<String, String>,
)

@Schema(description = "UC-PRL-102: the upload id, which UC-PRL-103 and UC-PRL-104 cite as `uploadId`, and the file's link")
internal data class SuspensionProofUploadResponse(
    val uploadId: UUID,
    @field:Schema(description = "After this the link and the upload id no longer work") val expiresAt: Instant,
    val file: SuspensionProofUploadLink,
)

@Schema(description = "UC-PRL-108: a presigned `GET` of a suspension's proof; a PDF's saves the file, an image's opens it (ADR-0019)")
internal data class MovementProofDownload(
    val url: String,
    val expiresAt: Instant,
    val name: String,
    val mime: String,
    val size: Long,
)
