package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Barred
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PAY-049: a credit note is posted when recorded (`CONTABILIZADA`) and `ANULADA` once voided by another person. */
internal enum class CreditNoteStatus { CONTABILIZADA, ANULADA }

/** BR-PAY-049: a line returns goods of an inventory line (`DEVOLUCION`) or lowers an expense line's amount (`IMPORTE`). */
internal enum class CreditNoteLineKind { DEVOLUCION, IMPORTE }

@Schema(description = "The invoice a credit note cites")
internal data class CreditNoteInvoiceRef(
    val id: UUID,
    @field:Schema(description = "`CMP-YYYY-NNNNNN`") val number: String,
    @field:Schema(description = "Cents: what the supplier is still owed for it, after advances and credit notes (BR-PAY-049)") val payable:
        Long,
)

@Schema(description = "One line of a credit note (UC-PAY-050, UC-PAY-052)")
internal data class CreditNoteLineResponse(
    val lineNo: Int,
    val kind: CreditNoteLineKind,
    @field:Schema(description = "The cited invoice's line it returns or lowers") val invoiceLineNo: Int?,
    @field:Schema(description = "A DEVOLUCION's product") val productId: UUID?,
    @field:Schema(description = "An IMPORTE's expense account (its invoice line's)") val accountId: UUID?,
    val description: String?,
    @field:Schema(description = "Thousandths of the base unit a DEVOLUCION returns") val quantity: Long?,
    @field:Schema(description = "Cents: a DEVOLUCION's is the value its stock left at, the cost of its purchase (BR-INV-001 as refined)")
    val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
    @field:Schema(description = "Cents: base plus IVA") val amount: Long,
)

@Schema(description = "A supplier's credit note (UC-PAY-050..052; BR-PAY-049, slice 14d-1)")
internal data class SupplierCreditNoteResponse(
    val id: UUID,
    @field:Schema(description = "`NCC-YYYY-NNNNNN` (BR-NUM-002)") val number: String,
    val status: CreditNoteStatus,
    val supplier: InvoiceSupplierRef,
    val invoice: CreditNoteInvoiceRef,
    val branchId: UUID,
    @field:Schema(description = "The note's own DTE (NCRE)") val dteSeries: String,
    val dteNumber: String,
    val dteAuthorization: UUID?,
    val noteDate: LocalDate,
    @field:Schema(description = "The day its returns left the stock") val stockDate: LocalDate,
    val reason: String?,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String,
    val vatCredit: Boolean,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents") val baseTotal: Long,
    @field:Schema(description = "Cents") val vatTotal: Long,
    @field:Schema(description = "Cents: what it took off the cited invoice's payable part") val appliedToInvoice: Long,
    @field:Schema(description = "Cents: the rest, the supplier's debit balance (role SUPPLIER_DEBIT_BALANCES)") val debitAmount: Long,
    val lines: List<CreditNoteLineResponse>,
    val entry: InvoiceEntryRef,
    val reversal: InvoiceReversalRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: InvoicePerson?,
    @field:Schema(description = "The If-Match of UC-PAY-053") val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val recordedBy: InvoicePerson,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    @field:Schema(
        description =
            "BR-APR-008: always null. A credit note is posted when recorded and never waits for a decision (no approval round); " +
                "the bar on its void is the recorder's (BR-APR-007), not this field's",
    )
    val barred: Barred? = null,
)

@Schema(description = "A line of the body of UC-PAY-050")
internal data class CreditNoteLineRequest(
    @field:Schema(description = "DEVOLUCION returns goods, IMPORTE lowers an expense line's amount") val kind: CreditNoteLineKind,
    @field:Schema(description = "The cited invoice's line: an INVENTARIO one for a DEVOLUCION, a GASTO one for an IMPORTE")
    val invoiceLineNo: Int,
    @field:Schema(description = "DEVOLUCION only: thousandths of the base unit, 1 to what its line still holds") val quantity: Long?,
    @field:Schema(description = "IMPORTE only: cents, IVA included, 1 to what its line still holds") val amount: Long?,
    @field:Schema(description = "IMPORTE only: why this line, up to 200 characters; absent: the invoice line's") val description: String?,
)

@Schema(description = "The body of UC-PAY-050")
internal data class SupplierCreditNoteRequest(
    @field:Schema(description = "A posted invoice of a local supplier, with no advance or payment holding it above its payable")
    val invoiceId: UUID,
    @field:Schema(maxLength = 20, pattern = "^[A-Za-z0-9-]+$") val dteSeries: String,
    @field:Schema(maxLength = 20, pattern = "^[A-Za-z0-9-]+$") val dteNumber: String,
    val dteAuthorization: UUID?,
    @field:Schema(description = "Not before the invoice's date, not after today in Guatemala") val noteDate: LocalDate,
    @field:Schema(maxLength = 500) val reason: String?,
    @field:Schema(description = "1 to 50 lines") val lines: List<CreditNoteLineRequest>,
)

@Schema(description = "The body of UC-PAY-053")
internal data class SupplierCreditNoteVoidRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** A valid body of UC-PAY-050. */
internal class CreditNoteCommand(
    val invoiceId: UUID,
    val dteSeries: String,
    val dteNumber: String,
    val dteAuthorization: UUID?,
    val noteDate: LocalDate,
    val reason: String?,
    val lines: List<CreditNoteLineCommand>,
)

internal class CreditNoteLineCommand(
    val kind: CreditNoteLineKind,
    val invoiceLineNo: Int,
    val quantity: Long?,
    val amount: Long?,
    val description: String?,
)

/** The filters of UC-PAY-051, already checked by the controller. */
internal class CreditNoteFilter(
    val supplierId: UUID?,
    val invoiceId: UUID?,
    val statuses: List<CreditNoteStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)
