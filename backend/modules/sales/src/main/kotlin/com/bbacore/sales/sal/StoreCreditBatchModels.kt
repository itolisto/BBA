package com.bbacore.sales.sal

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Slice A2 (V270 build, T-AR; UC-SAL-050..059): the wire shapes of the monthly batch, its return and the ledger. Money is cents. */

internal enum class StoreCreditBatchStatus { EMITIDA, APLICADA }

@Schema(description = "An associate's part of a month's batch (UC-SAL-050)")
internal data class StoreCreditBatchAssociate(
    val customerId: UUID,
    val customerCode: String,
    @field:Schema(description = "The associate's SAP code (the customer's employee code)") val employeeCode: String?,
    val legalName: String,
    @field:Schema(description = "Abarrotes due, cents") val groceries: Long,
    @field:Schema(description = "Souvenirs due, cents") val souvenirs: Long,
    val total: Long,
    @field:Schema(description = "The part of the total that fell due before the month") val arrears: Long,
    @field:Schema(description = "How many instalments make the total") val lineCount: Int,
)

@Schema(description = "An invoice, or its Souvenirs, held out of the batch (BR-SAL-047)")
internal data class StoreCreditBatchHold(
    val saleId: UUID,
    val saleNumber: String,
    val customerId: UUID,
    val customerCode: String,
    val reasons: List<StoreCreditHoldReason>,
    @field:Schema(description = "`WHOLE` or `SOUVENIRS`") val part: String,
    @field:Schema(description = "The plan's version, the `If-Match` of UC-SAL-057") val planVersion: Long,
    @field:Schema(description = "Whether UC-SAL-057 can lift it") val liftable: Boolean,
)

internal data class StoreCreditBatchTotals(
    val groceries: Long,
    val souvenirs: Long,
    val total: Long,
    val associates: Int,
)

internal data class StoreCreditBatchRef(
    val id: UUID,
    val status: StoreCreditBatchStatus,
)

@Schema(description = "UC-SAL-050: what the month's batch is, or would be")
internal data class StoreCreditBatchPreviewResponse(
    @field:Schema(description = "`YYYY-MM`") val month: String,
    val batch: StoreCreditBatchRef?,
    @field:Schema(description = "Whether an emission would be accepted now") val canEmit: Boolean,
    val associates: List<StoreCreditBatchAssociate>,
    val totals: StoreCreditBatchTotals,
    val holds: List<StoreCreditBatchHold>,
)

@Schema(description = "A batch in a list (UC-SAL-051)")
internal data class StoreCreditBatchItem(
    val id: UUID,
    @field:Schema(description = "`YYYY-MM`") val month: String,
    val status: StoreCreditBatchStatus,
    val total: Long,
    val lineCount: Int,
    val associateCount: Int,
    val emittedBy: UUID,
    val emittedAt: Instant,
    val appliedBy: UUID?,
    val appliedAt: Instant?,
    val received: Long?,
    val version: Long,
)

internal data class StoreCreditBatchListResponse(
    val items: List<StoreCreditBatchItem>,
    val page: PageInfo,
)

internal data class StoreCreditBatchLineView(
    val lineNo: Int,
    val saleId: UUID,
    val saleNumber: String,
    val group: String,
    val instalment: Int,
    val ofInstalments: Int,
    @field:Schema(description = "`YYYY-MM`") val dueMonth: String,
    val scheduled: Long,
    val amount: Long,
    @field:Schema(description = "What the application paid on it once applied; before, what the loaded return would pay on it")
    val allocated: Long,
)

@Schema(description = "One associate of a batch: what was sent, what RR.HH. returned and how it was allocated (UC-SAL-052, UC-SAL-055)")
internal data class StoreCreditBatchAssociateDetail(
    val customerId: UUID,
    val customerCode: String,
    val employeeCode: String?,
    val legalName: String,
    val sentGroceries: Long,
    val sentSouvenirs: Long,
    val returnedGroceries: Long?,
    val returnedSouvenirs: Long?,
    @field:Schema(description = "Sent less returned, per group added: what stays as arrears") val shortfall: Long?,
    val lines: List<StoreCreditBatchLineView>,
)

internal data class StoreCreditBatchReceiptView(
    val receiptId: UUID,
    val number: String,
    val customerId: UUID,
    val amount: Long,
    val status: String,
)

@Schema(description = "UC-SAL-052: a batch with its associates, its return and its receipts")
internal data class StoreCreditBatchResponse(
    val id: UUID,
    @field:Schema(description = "`YYYY-MM`") val month: String,
    val status: StoreCreditBatchStatus,
    val total: Long,
    val lineCount: Int,
    val associateCount: Int,
    val emittedBy: UUID,
    val emittedAt: Instant,
    val reference: String?,
    val payDate: LocalDate?,
    val bankAccountId: UUID?,
    val received: Long?,
    val appliedBy: UUID?,
    val appliedAt: Instant?,
    val version: Long,
    @field:Schema(description = "The sum of the return rows loaded, null while none is; 0 for a batch closed without deductions")
    val returnTotal: Long?,
    val associates: List<StoreCreditBatchAssociateDetail>,
    val receipts: List<StoreCreditBatchReceiptView>,
)

// ---- commands --------------------------------------------------------------------------------------------------------------------

internal class ReturnRowCommand(
    val sap: String,
    val groceries: Long,
    val souvenirs: Long,
)

internal class ReturnCommand(
    val batch: String?,
    val period: String?,
    val rows: List<ReturnRowCommand>,
)

/** UC-SAL-056: what is applied. [deposit] is null only for a confirmed close without deductions, with [received] 0 (A6). */
internal class ApplyCommand(
    val received: Long,
    val deposit: ApplyDeposit?,
)

/** RR.HH.'s transfer: its reference, the day it was paid and the company's account it went into. */
internal class ApplyDeposit(
    val reference: String,
    val payDate: LocalDate,
    val bankAccountId: UUID,
)

internal class ReconcileCommand(
    val kind: String,
    val groceriesOutside: Long?,
    val souvenirsOutside: Long?,
    val instalments: Int?,
    val reason: String,
)

// ---- the ledger (UC-SAL-058) -----------------------------------------------------------------------------------------------------

internal data class StoreCreditLedgerLine(
    val group: String,
    val instalment: Int,
    val ofInstalments: Int,
    @field:Schema(description = "`YYYY-MM`") val month: String,
    val scheduled: Long,
    val paid: Long,
    val left: Long,
)

@Schema(description = "A purchase of the ledger, labelled as V270's 'Compra' (BR-SAL-049)")
internal data class StoreCreditLedgerPlan(
    val saleId: UUID,
    val saleNumber: String,
    val saleDate: LocalDate,
    @field:Schema(
        description = "`PRIMERA`, `SEGUNDA`, `NUMBER` (the turn is 3 or more) or `PLAZO_ANTERIOR` (no turn); none for Abarrotes only",
    )
    val purchase: String?,
    val turn: Int?,
    val groceries: Long,
    val souvenirs: Long,
    val other: Long,
    val instalments: Int?,
    @field:Schema(description = "Whether the invoice is held out of the batch, with its reasons") val held: List<StoreCreditHoldReason>,
    val lines: List<StoreCreditLedgerLine>,
)

@Schema(description = "A payment applied by a batch: one receipt of an application")
internal data class StoreCreditLedgerPayment(
    val batchId: UUID,
    @field:Schema(description = "`YYYY-MM`") val batchMonth: String,
    val receiptId: UUID,
    val receiptNumber: String,
    val receiptDate: LocalDate,
    val receiptStatus: String,
    val saleId: UUID,
    val saleNumber: String,
    val group: String,
    val amount: Long,
)

internal data class StoreCreditLedgerTotals(
    val groceriesScheduled: Long,
    val groceriesPaid: Long,
    val groceriesDue: Long,
    val souvenirsScheduled: Long,
    val souvenirsPaid: Long,
    val souvenirsDue: Long,
)

@Schema(description = "UC-SAL-058: an associate's plans and payments, Abarrotes and Souvenirs apart")
internal data class StoreCreditLedgerResponse(
    @field:Schema(description = "`YYYY-MM`, the month the due figures are cut at") val month: String,
    val customerId: UUID,
    val customerCode: String,
    val employeeCode: String?,
    val legalName: String,
    val plans: List<StoreCreditLedgerPlan>,
    val payments: List<StoreCreditLedgerPayment>,
    val totals: StoreCreditLedgerTotals,
)
