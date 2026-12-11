package com.bbacore.purchasing.pay

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PAY-005 (glossary): a posted payment line's ISR waits `PENDIENTE_SAT`; a payment to SAT that names it makes it `EN_PAGO_SAT`
 * and, once posted, `PAGADA_SAT`; it is `ANULADA` with its supplier payment's void.
 */
internal enum class WithholdingStatus { PENDIENTE_SAT, EN_PAGO_SAT, PAGADA_SAT, ANULADA }

@Schema(description = "The payment to SAT that names a withholding (UC-PAY-019)")
internal data class WithholdingSatRef(
    val id: UUID,
    @field:Schema(description = "`PSA-YYYY-NNNNNN`") val number: String,
    val status: String,
)

@Schema(description = "The supplier a withholding was taken from")
internal data class WithholdingSupplierRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String?,
)

@Schema(description = "The invoice a withholding was taken from")
internal data class WithholdingInvoiceRef(
    val id: UUID,
    @field:Schema(description = "`CMP-YYYY-NNNNNN`") val number: String,
    val dteSeries: String,
    val dteNumber: String,
)

@Schema(description = "One ISR withheld from a supplier (UC-PAY-016)")
internal data class IsrWithholdingResponse(
    val id: UUID,
    @field:Schema(
        description =
            "What withheld it: `SUPPLIER_PAYMENT`, a supplier payment's line, or `SUPPLIER_INVOICE`, an invoice applying an advance " +
                "(BR-PAY-046, slice 14c-1)",
        allowableValues = ["SUPPLIER_PAYMENT", "SUPPLIER_INVOICE"],
    )
    val sourceType: String,
    @field:Schema(description = "The supplier payment that withheld it; null for an invoice's") val paymentId: UUID?,
    @field:Schema(description = "`PAG-YYYY-NNNNNN`; null for an invoice's") val paymentNumber: String?,
    val lineNo: Int,
    val supplier: WithholdingSupplierRef,
    val invoice: WithholdingInvoiceRef,
    @field:Schema(description = "Cents: the invoice's base, without IVA") val base: Long,
    @field:Schema(description = "Cents: BR-TAX-009 at the payment date") val suggested: Long,
    @field:Schema(description = "Cents: what was withheld") val amount: Long,
    @field:Schema(description = "True when the amount differs from the suggestion") val adjusted: Boolean,
    val withholdingDate: LocalDate,
    @field:Schema(description = "The first day of the withholding's month") val periodMonth: LocalDate,
    @field:Schema(description = "BR-TAX-025: the tenth business day of the following month; it only warns") val dueDate: LocalDate,
    @field:Schema(description = "Pending to be paid to SAT and past its due date today in Guatemala") val overdue: Boolean,
    val certificateNumber: String?,
    val certificateDate: LocalDate?,
    val status: WithholdingStatus,
    val satPayment: WithholdingSatRef?,
    val version: Long,
)

@Schema(description = "A month's PENDIENTE_SAT withholdings, the unit of a payment to SAT")
internal data class IsrPendingMonth(
    @field:Schema(description = "The first day of the month") val month: LocalDate,
    val count: Long,
    @field:Schema(description = "Cents") val total: Long,
    val dueDate: LocalDate,
    val overdue: Boolean,
)

@Schema(description = "What is pending to be paid to SAT, over every PENDIENTE_SAT withholding whatever the filters")
internal data class IsrWithholdingSummary(
    val pendingCount: Long,
    @field:Schema(description = "Cents") val pendingTotal: Long,
    val overdueCount: Long,
    @field:Schema(description = "Cents") val overdueTotal: Long,
    val months: List<IsrPendingMonth>,
)

@Schema(description = "UC-PAY-016: a page of withholdings and the summary")
internal data class IsrWithholdingList(
    val items: List<IsrWithholdingResponse>,
    val page: PageInfo,
    val summary: IsrWithholdingSummary,
)

/** The filters of UC-PAY-016, already checked by the controller. */
internal class IsrWithholdingFilter(
    val month: LocalDate?,
    val supplierId: UUID?,
    val statuses: List<WithholdingStatus>,
    val overdue: Boolean?,
    val q: String?,
)
