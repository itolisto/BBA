package com.bbacore.purchasing.pay

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PAY-048: a voucher is recorded `ABIERTO` by the fund's custodian, `EN_REPOSICION` while a petty-cash report that asks to replenish
 * it waits for approval, `REPUESTO` once that report is posted, and `DESCARTADO` (terminal) when the custodian discards it open.
 */
internal enum class PettyCashVoucherStatus { ABIERTO, EN_REPOSICION, REPUESTO, DESCARTADO }

/** BR-PAY-048: the paper the custodian holds: a receipt with no FEL document, or an invoice. */
internal enum class PettyCashDocumentKind { RECIBO, FACTURA }

@Schema(description = "The fund a voucher belongs to")
internal data class VoucherFundRef(
    val id: UUID,
    val name: String,
    val status: String,
)

@Schema(description = "The petty-cash report that holds a voucher, while it does")
internal data class VoucherReportRef(
    val id: UUID,
    @field:Schema(description = "`GAS-YYYY-NNNNNN`") val number: String,
    val status: ExpenseReportStatus,
)

@Schema(description = "A petty-cash voucher: what the custodian spent from the fund, waiting to be replenished (UC-PAY-049; BR-PAY-048)")
internal data class PettyCashVoucherResponse(
    val id: UUID,
    val fund: VoucherFundRef,
    @field:Schema(description = "1, 2, 3... per fund") val voucherNo: Int,
    val voucherDate: LocalDate,
    @field:Schema(maxLength = 200) val description: String,
    val documentKind: PettyCashDocumentKind,
    @field:Schema(description = "The receipt's or invoice's number or series, 1 to 60 characters") val documentRef: String,
    val issuerNit: String?,
    val issuerName: String?,
    val account: InvoiceAccountRef,
    val branch: InvoiceDimensionRef,
    val costCenter: InvoiceDimensionRef?,
    val businessLine: InvoiceDimensionRef?,
    val project: InvoiceDimensionRef?,
    @field:Schema(description = "Cents") val amount: Long,
    val status: PettyCashVoucherStatus,
    val report: VoucherReportRef?,
    val discardReason: String?,
    val discardedAt: Instant?,
    val discardedBy: InvoicePerson?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

@Schema(description = "The body of UC-PAY-065")
internal data class PettyCashVoucherRequest(
    val fundId: UUID,
    @field:Schema(description = "Not after today in Guatemala") val voucherDate: LocalDate,
    @field:Schema(minLength = 1, maxLength = 200) val description: String,
    val documentKind: PettyCashDocumentKind,
    @field:Schema(minLength = 1, maxLength = 60) val documentRef: String,
    @field:Schema(minLength = 1, maxLength = 20) val issuerNit: String? = null,
    @field:Schema(minLength = 1, maxLength = 120) val issuerName: String? = null,
    @field:Schema(description = "A posting account no system role, subledger group, bank account, fund or item names (BR-PAY-043's)")
    val accountId: UUID,
    val branchId: UUID,
    val costCenterId: UUID? = null,
    val businessLineId: UUID? = null,
    val projectId: UUID? = null,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long,
)

@Schema(description = "The body of UC-PAY-066")
internal data class PettyCashVoucherDiscardRequest(
    @field:Schema(minLength = 1, maxLength = 500) val reason: String,
)

/** A valid body of UC-PAY-065. */
internal class PettyCashVoucherCommand(
    val fundId: UUID,
    val voucherDate: LocalDate,
    val description: String,
    val documentKind: PettyCashDocumentKind,
    val documentRef: String,
    val issuerNit: String?,
    val issuerName: String?,
    val accountId: UUID,
    val branchId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val amount: Long,
)

/** The filters of UC-PAY-049, already checked by the controller. */
internal class PettyCashVoucherFilter(
    val fundId: UUID?,
    val statuses: List<PettyCashVoucherStatus>,
    val q: String?,
)
