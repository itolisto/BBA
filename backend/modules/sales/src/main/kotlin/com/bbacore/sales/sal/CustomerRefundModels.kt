package com.bbacore.sales.sal

import com.bbacore.approval.api.Barred
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-SAL-051: pending, posted by its approval, rejected, withdrawn by its preparer, or voided after posting. */
internal enum class CustomerRefundStatus { PENDIENTE, CONTABILIZADO, RECHAZADO, RETIRADO, ANULADO }

/** BR-SAL-051 (V344:Q3b): a refund is paid by cheque or transfer. */
internal enum class CustomerRefundMethod { CHEQUE, TRANSFERENCIA }

internal class CustomerRefundFilter(
    val statuses: List<CustomerRefundStatus>,
    val customerId: UUID?,
    val saleId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

internal class RefundPayableFilter(
    val customerId: UUID?,
    val saleId: UUID?,
    val q: String?,
)

/** UC-SAL-063. */
internal class CustomerRefundCommand(
    val saleId: UUID,
    val amount: Long,
    val refundDate: LocalDate,
    val method: CustomerRefundMethod,
    val bankAccountId: UUID,
    val reference: String,
)

@Schema(description = "UC-SAL-063: a refund to a customer of what is owed on one credit sale")
internal data class CustomerRefundRequest(
    val saleId: UUID,
    @field:Schema(description = "Cents, up to what can be refunded on the sale") val amount: Long,
    @field:Schema(description = "Today or earlier, not before the payable it pays") val refundDate: LocalDate,
    val method: CustomerRefundMethod,
    @field:Schema(description = "An active bank account in GTQ") val bankAccountId: UUID,
    @field:Schema(description = "The cheque's number (digits) or the transfer's reference, unique per bank account") val reference: String,
)

@Schema(description = "A reason, 1 to 500 characters")
internal data class RefundReasonRequest(
    val reason: String,
)

internal data class RefundCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
)

internal data class RefundSaleRef(
    val id: UUID,
    val number: String,
    val saleDate: LocalDate,
    val total: Long,
    @field:Schema(description = "What the customer still owes on the invoice, cents") val balance: Long,
    val status: SaleStatus,
)

internal data class RefundBankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
)

internal data class RefundAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
)

internal data class RefundPerson(
    val id: UUID,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val name: String?,
)

internal data class RefundRoundRef(
    val id: UUID,
    val requestedBy: RefundPerson,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val decidedBy: RefundPerson? = null,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val decidedAt: Instant? = null,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val reason: String? = null,
)

internal data class RefundEntryRef(
    val id: UUID,
    val number: String,
    val status: String,
)

@Schema(description = "A refund to a customer. `bankAccount` is present only for a holder of bank.read")
internal data class CustomerRefundResponse(
    val id: UUID,
    val number: String,
    val status: CustomerRefundStatus,
    val customer: RefundCustomerRef,
    val sale: RefundSaleRef,
    val amount: Long,
    val refundDate: LocalDate,
    val method: CustomerRefundMethod,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val bankAccount: RefundBankAccountRef? = null,
    val reference: String,
    @field:Schema(description = "The customer's legal name as issued") val payeeName: String,
    @field:Schema(description = "The account the refund debits") val payableAccount: RefundAccountRef,
    val round: RefundRoundRef,
    @field:Schema(description = "BR-APR-008: why segregation bars this session from approving, when it does")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val barred: Barred? = null,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val entry: RefundEntryRef? = null,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val reversal: RefundEntryRef? = null,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val voidReason: String? = null,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val voidedAt: Instant? = null,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val voidedBy: RefundPerson? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID,
)

internal data class RefundWaitingReceipt(
    val id: UUID,
    val number: String,
)

@Schema(description = "UC-SAL-062: a credit sale on which something is owed to its customer")
internal data class RefundPayableResponse(
    val sale: RefundSaleRef,
    val customer: RefundCustomerRef,
    @field:Schema(description = "What is owed to the customer on the sale, cents") val owed: Long,
    @field:Schema(description = "Of it, held by refunds waiting for approval, cents") val pending: Long,
    @field:Schema(description = "What a new refund may pay now, cents") val available: Long,
    @field:Schema(description = "Cheque receipts whose funds treasury has not confirmed; their money cannot be refunded yet")
    val waitingReceipts: List<RefundWaitingReceipt>,
    @field:Schema(description = "Credit notes waiting for the certifier; no refund is prepared while there is one")
    val pendingNotes: List<String>,
    @field:Schema(description = "The first day a refund of `available` may be dated; absent when nothing is available")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val earliestRefundDate: LocalDate? = null,
    @field:Schema(description = "What the customer owes on all its invoices, cents") val customerBalance: Long,
)
