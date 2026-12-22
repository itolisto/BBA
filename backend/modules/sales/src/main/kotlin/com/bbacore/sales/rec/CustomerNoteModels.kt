package com.bbacore.sales.rec

import com.bbacore.approval.api.Barred
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-SAL-036: a cargo adds an open receivable document; an abono is applied to named open documents. */
internal enum class CustomerNoteKind { CARGO, ABONO }

/** BR-SAL-036: pending, posted by its approval, rejected, withdrawn by its requester, or voided after posting. */
internal enum class CustomerNoteStatus { PENDIENTE, CONTABILIZADA, RECHAZADA, RETIRADA, ANULADA }

internal class CustomerNoteFilter(
    val statuses: List<CustomerNoteStatus>,
    val kind: CustomerNoteKind?,
    val customerId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

/** One line of an abono: exactly one of [saleId] and [customerNoteId] (a posted cargo), and the cents applied to it. */
internal class NoteApplicationCommand(
    val saleId: UUID?,
    val customerNoteId: UUID?,
    val amount: Long,
)

/**
 * UC-SAL-029. In the fee case (A1) [receiptReturnId] and [bankMovementId] are set, [kind] is `CARGO`, and [amount] and
 * [counterAccountId] are the movement's, read by the service.
 */
internal class CustomerNoteCommand(
    val customerId: UUID?,
    val kind: CustomerNoteKind,
    val noteDate: LocalDate,
    val branchId: UUID,
    val amount: Long?,
    val counterAccountId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val reason: String,
    val receiptReturnId: UUID?,
    val bankMovementId: UUID?,
    val applications: List<NoteApplicationCommand>,
)

@Schema(description = "A line of an abono: the document it applies to, exactly one of `saleId` and `customerNoteId`")
internal data class NoteApplicationRequest(
    val saleId: UUID?,
    val customerNoteId: UUID?,
    @field:Schema(description = "Cents, up to the document's open balance") val amount: Long,
)

@Schema(description = "UC-SAL-029: a customer regularisation note; the fee case sends `receiptReturnId` and `bankMovementId`")
internal data class CustomerNoteRequest(
    @field:Schema(description = "Not sent in the fee case (A1): the returned cheque's customer") val customerId: UUID?,
    @field:Schema(description = "`CARGO` in the fee case, which may leave it out") val kind: CustomerNoteKind?,
    val noteDate: LocalDate,
    val branchId: UUID,
    @field:Schema(description = "Cents; not sent in the fee case (A1): the movement's") val amount: Long?,
    @field:Schema(description = "Not sent in the fee case (A1): the movement's counter account") val counterAccountId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    @field:Schema(description = "1 to 500 characters") val reason: String,
    val receiptReturnId: UUID?,
    val bankMovementId: UUID?,
    @field:Schema(description = "An abono's lines, 1 to 50; none on a cargo") val applications: List<NoteApplicationRequest>?,
)

@Schema(description = "A reason of 1 to 500 characters")
internal data class NoteReasonRequest(
    val reason: String,
)

internal data class NoteCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
)

internal data class NoteAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
)

internal data class NoteDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
)

internal data class NoteEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"]) val status: String,
)

internal data class NotePerson(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company") val name: String?,
)

@Schema(description = "One line of an abono, with the document it applies to and that document's balance now")
internal data class NoteApplicationView(
    val lineNo: Int,
    @field:Schema(allowableValues = ["SALE", "CUSTOMER_NOTE"]) val documentType: String,
    val documentId: UUID,
    val number: String,
    val documentDate: LocalDate,
    val dueDate: LocalDate?,
    @field:Schema(description = "Cents: the document's total") val total: Long,
    @field:Schema(description = "Cents: its open balance now, with this abono counted while this one is posted") val balance: Long,
    @field:Schema(description = "Cents applied") val amount: Long,
)

@Schema(description = "The returned cheque and the bank movement a fee cargo is charged from (UC-SAL-029 A1)")
internal data class NoteFeeRef(
    val receiptReturnId: UUID,
    val receiptNumber: String,
    val bankMovementId: UUID,
)

@Schema(description = "How the approval stands: who requested, who decided, and a rejection's reason")
internal data class NoteRoundRef(
    val id: UUID,
    val requestedBy: NotePerson,
    val decidedBy: NotePerson?,
    val decidedAt: Instant?,
    val reason: String?,
)

internal data class CustomerNoteResponse(
    val id: UUID,
    val number: String,
    val status: CustomerNoteStatus,
    val kind: CustomerNoteKind,
    val customer: NoteCustomerRef,
    val noteDate: LocalDate,
    @field:Schema(description = "A cargo's due date (its own date); null on an abono") val dueDate: LocalDate?,
    @field:Schema(description = "Cents") val amount: Long,
    val branch: NoteDimensionRef,
    val costCenter: NoteDimensionRef?,
    val businessLine: NoteDimensionRef?,
    val project: NoteDimensionRef?,
    @field:Schema(description = "A cargo credits it, an abono debits it") val counterAccount: NoteAccountRef,
    @field:Schema(description = "The account a posted cargo debited (the customer's own, else the RECEIVABLES role's)")
    val receivableAccount: NoteAccountRef?,
    val reason: String,
    val fee: NoteFeeRef?,
    val round: NoteRoundRef,
    @field:Schema(description = "BR-APR-008: why segregation of duties keeps the session from deciding this note; null when it does not")
    val barred: Barred?,
    val entry: NoteEntryRef?,
    val reversal: NoteEntryRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: NotePerson?,
    val applicationCount: Int,
    @field:Schema(description = "UC-SAL-028 and the writes only: an abono's lines; null in the list")
    val applications: List<NoteApplicationView>? = null,
    @field:Schema(description = "A cargo's cents still open (its amount less what posted receipts and abonos applied); null on an abono")
    val balance: Long? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)
