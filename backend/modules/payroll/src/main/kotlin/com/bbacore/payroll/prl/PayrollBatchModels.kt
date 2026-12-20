package com.bbacore.payroll.prl

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

/** UC-PRL-050 (RUN-1): a batch is a lot, or a run built before lots, waiting for its payment or paid. */
internal enum class BatchStatus { POR_PAGAR, PAGADO }

/** UC-PRL-050: the period a batch pays. */
internal data class BatchPeriod(
    val start: LocalDate,
    val end: LocalDate,
)

/** UC-PRL-050: the bank account a batch was paid from. */
internal data class BatchBankAccount(
    val id: UUID,
    val name: String,
)

/**
 * UC-PRL-050: one payroll batch (a payment lot, or a run built before lots, waiting for payment or paid) with how it is or was paid. A waiting run has
 * no payment: its split is a forecast from each employee's method now and its bank, reference, date and payment entry are null.
 */
internal data class PayrollBatchItem(
    val runId: UUID,
    @field:Schema(description = "The run's number")
    val number: String,
    @field:Schema(description = "The payment lot's id and number (BR-PRL-051); null for a run built before lots")
    val lotId: UUID?,
    val lotNumber: String?,
    val kind: RunKind,
    val period: BatchPeriod,
    val status: BatchStatus,
    @field:Schema(description = "Cents: the lot's amount, or the run's net for a run built before lots")
    val netTotal: Long,
    @field:Schema(description = "Cents: what is paid by one bank transfer")
    val transferTotal: Long,
    @field:Schema(description = "Employees paid by transfer")
    val transferCount: Int,
    @field:Schema(description = "Cents: what is paid by cheque")
    val chequeTotal: Long,
    @field:Schema(description = "Employees paid by cheque")
    val chequeCount: Int,
    val bankAccount: BatchBankAccount?,
    val transferReference: String?,
    val paymentDate: LocalDate?,
    @field:Schema(description = "The payment's entry EG; null while the run waits")
    val entryNumber: String?,
    @field:Schema(description = "The run's own entry PL, for a run built before lots")
    val plEntryNumber: String?,
    @field:Schema(description = "The lot's PROV entry (the four provisions), once paid; null when it has none")
    val provisionEntryNumber: String?,
    @field:Schema(description = "The codes of the employees of released held cases the lot pays")
    val heldCases: List<String>,
)

internal data class PayrollBatchListResponse(
    val items: List<PayrollBatchItem>,
    val page: PageInfo,
)
