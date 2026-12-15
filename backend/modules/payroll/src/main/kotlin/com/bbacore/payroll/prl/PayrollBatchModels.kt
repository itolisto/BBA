package com.bbacore.payroll.prl

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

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
 * UC-PRL-050: one payroll batch (a run waiting for payment, `CERRADA`, or paid, `PAGADA`) with how it is or was paid. A waiting run has
 * no payment: its split is a forecast from each employee's method now and its bank, reference, date and payment entry are null.
 */
internal data class PayrollBatchItem(
    val runId: UUID,
    val number: String,
    val kind: RunKind,
    val period: BatchPeriod,
    val status: RunStatus,
    @field:Schema(description = "Cents: the run's net")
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
    @field:Schema(description = "The run's own entry PL")
    val plEntryNumber: String?,
)

internal data class PayrollBatchListResponse(
    val items: List<PayrollBatchItem>,
    val page: PageInfo,
)
