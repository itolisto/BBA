package com.bbacore.sales.bil

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The statuses of an extra service (BR-BIL-007). */
internal enum class ExtraStatus { PENDIENTE, FACTURADO, CANCELADO }

/** The statuses of a pre-invoice (BR-BIL-004). */
internal enum class BillStatus { BORRADOR, REVISADA, EMITIDA, DESCARTADA, ANULADA }

/** Why a contract is not billed by a generation (UC-BIL-004 A1, E4). */
internal enum class SkipReason { BILLED, NO_FREQUENCY, NOT_IN_FORCE, NO_LINES, NO_RATE, CUSTOMER_NOT_ACTIVE }

internal data class BillPerson(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company") val name: String?,
)

internal data class BillContractRef(
    val id: UUID,
    val reference: String,
    val unit: String,
)

internal data class BillCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String?,
)

internal data class BillContractLineRef(
    val id: UUID,
    val number: Int,
    val description: String?,
    val schedule: String?,
)

internal data class ExtraBillRef(
    val id: UUID,
    val status: BillStatus,
)

@Schema(description = "UC-BIL-001..003: an extra service (BR-BIL-007)")
internal data class ExtraServiceResponse(
    val id: UUID,
    val contract: BillContractRef,
    val line: BillContractLineRef,
    val customer: BillCustomerRef,
    val workDate: LocalDate,
    @field:Schema(description = "Thousandths of an hour") val hours: Long,
    val reference: String,
    val status: ExtraStatus,
    @field:Schema(description = "The pre-invoice that bills it, while FACTURADO") val bill: ExtraBillRef?,
    val cancelReason: String?,
    val recordedBy: BillPerson,
    val version: Long,
)

@Schema(description = "UC-BIL-001's body")
internal data class ExtraServiceRequest(
    val contractLineId: UUID,
    val workDate: LocalDate,
    @field:Schema(description = "Thousandths of an hour, 1 to 24 000") val hours: Long,
    @field:Schema(maxLength = 60) val reference: String,
)

@Schema(description = "UC-BIL-003's and UC-BIL-011's body")
internal data class BillingReasonRequest(
    @field:Schema(minLength = 5, maxLength = 200) val reason: String,
)

internal data class BatchBillCount(
    val status: BillStatus,
    val count: Long,
    @field:Schema(description = "Cents") val total: Long,
)

@Schema(description = "UC-BIL-005: a batch with its pre-invoices counted by status")
internal data class BatchResponse(
    val id: UUID,
    @field:Schema(description = "FM-YYYY-NNNNNN") val number: String,
    @field:Schema(allowableValues = [Frequency.QUINCENAL, Frequency.MENSUAL]) val frequency: String,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val createdBy: BillPerson,
    val createdAt: Instant,
    val bills: List<BatchBillCount>,
)

@Schema(description = "UC-BIL-004's body")
internal data class GenerateRequest(
    @field:Schema(description = "YYYY-MM") val month: String,
    @field:Schema(description = "Q1 or Q2 for quincena contracts; null for monthly ones", allowableValues = ["Q1", "Q2"])
    val half: String?,
    @field:Schema(description = "Some contracts only; null for every due contract (at most 200)") val contractIds: List<UUID>?,
)

internal data class GeneratedBatch(
    val id: UUID,
    val number: String,
    val frequency: String,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    @field:Schema(description = "How many pre-invoices") val bills: Int,
    @field:Schema(description = "Cents") val total: Long,
)

internal data class GeneratedBill(
    val id: UUID,
    val contract: BillContractRef,
    val status: BillStatus,
    val invoiceDate: LocalDate,
    @field:Schema(description = "Cents") val total: Long,
)

internal data class SkippedContract(
    val contract: BillContractRef,
    val reason: SkipReason,
)

@Schema(description = "UC-BIL-004's answer: the batch (null when nothing was billed), its pre-invoices and the contracts skipped")
internal data class GenerateResponse(
    val batch: GeneratedBatch?,
    val bills: List<GeneratedBill>,
    val skipped: List<SkippedContract>,
)

internal data class BillBatchRef(
    val id: UUID,
    val number: String,
)

internal data class BillSaleRef(
    val id: UUID,
    @field:Schema(description = "VTA-YYYY-NNNNNN, only for sale.read") val number: String?,
    val felStatus: String,
)

@Schema(description = "One line of a pre-invoice (UC-BIL-006); hours in thousandths, money in cents")
internal data class BillLineView(
    val lineNo: Int,
    val kind: BillLineKind,
    val contractLine: BillContractLineRef,
    val contractedHours: Long?,
    val verifiedHours: Long?,
    val reliefHours: Long?,
    val extraHours: Long?,
    val billableHours: Long,
    @field:Schema(description = "The post's verified hours of the period as payroll holds them now; null for a rental")
    val verifiedHoursNow: Long?,
    val rate: Long,
    @field:Schema(description = "The rate in force at the period's end now (BR-BIL-006); null when none") val rateNow: Long?,
    val amount: Long,
    val base: Long,
    val vat: Long,
    val correctionReason: String?,
)

@Schema(description = "UC-BIL-006, UC-BIL-013: a pre-invoice; `lines` and `extras` only on a single pre-invoice")
internal data class BillResponse(
    val id: UUID,
    val batch: BillBatchRef,
    val contract: BillContractRef,
    val customer: BillCustomerRef,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val invoiceDate: LocalDate,
    val description: String,
    val status: BillStatus,
    @field:Schema(description = "Cents, IVA included") val total: Long,
    val base: Long,
    val vat: Long,
    val generatedBy: BillPerson,
    val changedBy: List<BillPerson>,
    val reviewedBy: BillPerson?,
    val reviewedAt: Instant?,
    val sale: BillSaleRef?,
    val discardReason: String?,
    val version: Long,
    val lines: List<BillLineView>?,
    val extras: List<ExtraServiceResponse>?,
)

internal data class BillLinePatch(
    val lineNo: Int,
    @field:Schema(description = "Thousandths of an hour") val billableHours: Long,
    @field:Schema(minLength = 5, maxLength = 200) val reason: String,
)

@Schema(description = "UC-BIL-007's merge patch")
internal data class BillPatchRequest(
    val invoiceDate: LocalDate?,
    @field:Schema(maxLength = 200) val description: String?,
    val lines: List<BillLinePatch>?,
)

internal data class BillVersionRef(
    val id: UUID,
    val version: Long,
)

@Schema(description = "UC-BIL-009's body: at most 100 pre-invoices, each with the version read")
internal data class ReviewRequest(
    val bills: List<BillVersionRef>,
)

internal data class BillResultError(
    val code: String,
    val params: Map<String, Any?>,
)

@Schema(description = "One pre-invoice's result: its new status and version, or its error")
internal data class BillResult(
    val id: UUID,
    val status: BillStatus?,
    val version: Long?,
    val error: BillResultError?,
)

internal data class ReviewResponse(
    val results: List<BillResult>,
)

@Schema(description = "The sale an emitted pre-invoice made (UC-BIL-010): its id, number and the certifier's state")
internal data class EmitSale(
    val id: UUID,
    val number: String,
    val felStatus: String?,
)

@Schema(
    description =
        "One pre-invoice's result of its emission: EMITIDA (or ANULADA when the certifier rejected the sale at once) with its sale, " +
            "or its error (UC-BIL-010)",
)
internal data class EmitResult(
    val id: UUID,
    val status: BillStatus?,
    val version: Long?,
    val sale: EmitSale?,
    val error: BillResultError?,
)

internal data class EmitResponse(
    val results: List<EmitResult>,
)

internal data class CoveragePost(
    val line: BillContractLineRef,
    @field:Schema(description = "The monthly hours prorated by the range's days in its month (thousandths)") val contractedHours: Long,
    val verifiedHours: Long,
    val reliefHours: Long,
    @field:Schema(description = "Verified over contracted, basis points; null when nothing is contracted") val coverage: Long?,
)

internal data class CoverageTotals(
    val contractedHours: Long,
    val verifiedHours: Long,
    val reliefHours: Long,
    val coverage: Long?,
)

internal data class CoverageContract(
    val contract: BillContractRef,
    val customer: BillCustomerRef,
    val posts: List<CoveragePost>,
    val totals: CoverageTotals,
)

@Schema(description = "UC-BIL-012: the coverage of each post in force over a range of one month")
internal data class CoverageResponse(
    val from: LocalDate,
    val to: LocalDate,
    @field:Schema(description = "How many days of the range are not VALIDADO in payroll") val pendingDays: Int,
    val contracts: List<CoverageContract>,
)
