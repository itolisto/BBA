package com.bbacore.purchasing.pay

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PAY-047: an expense report is submitted `PENDIENTE_APROBACION`, posted `CONTABILIZADO` by another person's approval (which
 * settles its employee advance), `RECHAZADO` (terminal) when that person rejects it, and `ANULADO` (terminal) once a posted one is
 * voided by another person than its submitter.
 */
internal enum class ExpenseReportStatus { PENDIENTE_APROBACION, CONTABILIZADO, RECHAZADO, ANULADO }

/** BR-PAY-047: what a report settles: an employee's advance, or (slice 14c-3, BR-PAY-048) the vouchers a petty-cash fund spent. */
internal enum class ExpenseReportKind { ANTICIPO_EMPLEADO, CAJA_CHICA }

@Schema(description = "The employee an advance was given to (BR-PAY-044)")
internal data class ExpenseReportEmployeeRef(
    val id: UUID,
    @field:Schema(description = "`EMP-YYYY-NNNNNN`") val code: String,
    val name: String,
)

@Schema(description = "The employee advance a report settles (BR-PAY-045)")
internal data class ExpenseReportAdvanceRef(
    val id: UUID,
    @field:Schema(description = "`ANT-YYYY-NNNNNN`, or `AEM-YYYY-NNNNNN` for an employee's advance (BR-NUM-004)") val number: String,
    val status: AdvanceStatus,
    @field:Schema(description = "Cents: the advance's amount") val amount: Long,
    @field:Schema(description = "Cents: what the advance holds now, receipts of a posted report taken off (`advance_balance`)")
    val balance: Long,
    val advanceDate: LocalDate,
    val employee: ExpenseReportEmployeeRef,
)

@Schema(description = "The petty-cash fund a report replenishes (BR-PAY-048)")
internal data class ExpenseReportFundRef(
    val id: UUID,
    val name: String,
    @field:Schema(description = "Cents: the fund's authorised amount") val amount: Long,
    @field:Schema(description = "Cents: the fund's ledger balance now") val balance: Long,
)

@Schema(description = "The voucher a petty-cash report's line copies")
internal data class ExpenseReportVoucherRef(
    val id: UUID,
    val voucherNo: Int,
    val status: PettyCashVoucherStatus,
)

@Schema(description = "A receipt of an expense report (BR-PAY-047)")
internal data class ExpenseReportLineResponse(
    val lineNo: Int,
    @field:Schema(maxLength = 200) val description: String,
    @field:Schema(description = "The receipt's number or series, 1 to 60 characters") val documentRef: String,
    val documentDate: LocalDate,
    val issuerName: String?,
    val account: InvoiceAccountRef,
    val branch: InvoiceDimensionRef,
    val costCenter: InvoiceDimensionRef?,
    val businessLine: InvoiceDimensionRef?,
    val project: InvoiceDimensionRef?,
    @field:Schema(description = "Cents") val amount: Long,
    @field:Schema(
        description = "The voucher this line copies, on a petty-cash report (BR-PAY-048)",
    ) val voucher: ExpenseReportVoucherRef? = null,
)

@Schema(description = "An expense report of an employee advance (UC-PAY-041..046; BR-PAY-047, slice 14c-2)")
internal data class ExpenseReportResponse(
    val id: UUID,
    @field:Schema(description = "`GAS-YYYY-NNNNNN` (BR-NUM-002), the year of the report's date") val number: String,
    val kind: ExpenseReportKind,
    val status: ExpenseReportStatus,
    @field:Schema(description = "The advance an `ANTICIPO_EMPLEADO` report settles; null for a petty-cash report")
    val advance: ExpenseReportAdvanceRef?,
    @field:Schema(description = "The fund a `CAJA_CHICA` report replenishes; null for an advance's report")
    val fund: ExpenseReportFundRef?,
    val reportDate: LocalDate,
    @field:Schema(
        description = "Cents: the receipts' sum; 0 for a report with none, which only settles an advance emptied by invoices and refunds",
    )
    val total: Long,
    val lines: List<ExpenseReportLineResponse>,
    @field:Schema(description = "UC-PAY-042: the posted invoices that apply the advance, whatever supplier issued them")
    val invoices: List<AdvanceInvoiceRef>,
    @field:Schema(description = "Cents: what posted refunds returned of the advance") val refunded: Long,
    val round: PaymentRoundRef,
    val submittedBy: InvoicePerson,
    val decidedBy: InvoicePerson?,
    val decidedAt: Instant?,
    val entry: InvoiceEntryRef?,
    val reversal: InvoiceReversalRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: InvoicePerson?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

@Schema(description = "A receipt in the body of UC-PAY-043")
internal data class ExpenseReportLineRequest(
    @field:Schema(minLength = 1, maxLength = 200) val description: String,
    @field:Schema(minLength = 1, maxLength = 60) val documentRef: String,
    val documentDate: LocalDate,
    @field:Schema(minLength = 1, maxLength = 120) val issuerName: String? = null,
    @field:Schema(description = "A posting account that no system role, subledger group, bank account or item names (BR-PAY-043's)")
    val accountId: UUID,
    val branchId: UUID,
    val costCenterId: UUID? = null,
    val businessLineId: UUID? = null,
    val projectId: UUID? = null,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long,
)

@Schema(description = "The body of UC-PAY-043: an advance's report (`advanceId`, `lines`) or a petty-cash report (`fundId`, `voucherIds`)")
internal data class ExpenseReportRequest(
    @field:Schema(description = "The employee advance to settle; exactly one of `advanceId` and `fundId`") val advanceId: UUID? = null,
    @field:Schema(description = "The petty-cash fund to replenish (BR-PAY-048)") val fundId: UUID? = null,
    @field:Schema(description = "The fund's open vouchers to replenish, 1 to 100, none twice; with `fundId` only") val voucherIds:
        List<UUID>? = null,
    @field:Schema(description = "Not before the advance's date, not after today in Guatemala") val reportDate: LocalDate,
    @field:Schema(description = "0 to 100 receipts; none when invoices and refunds alone settled the advance; absent with `fundId`")
    val lines: List<ExpenseReportLineRequest>? = null,
)

@Schema(description = "The body of UC-PAY-045 and UC-PAY-046")
internal data class ExpenseReportReasonRequest(
    @field:Schema(minLength = 1, maxLength = 500) val reason: String,
)

/** A valid body of UC-PAY-043. */
internal class ExpenseReportCommand(
    val advanceId: UUID?,
    val reportDate: LocalDate,
    val lines: List<Line>,
    val fundId: UUID? = null,
    val voucherIds: List<UUID> = emptyList(),
) {
    class Line(
        val description: String,
        val documentRef: String,
        val documentDate: LocalDate,
        val issuerName: String?,
        val accountId: UUID,
        val branchId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val amount: Long,
    )
}

/** The filters of UC-PAY-041, already checked by the controller. */
internal class ExpenseReportFilter(
    val advanceId: UUID?,
    val fundId: UUID?,
    val statuses: List<ExpenseReportStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)
