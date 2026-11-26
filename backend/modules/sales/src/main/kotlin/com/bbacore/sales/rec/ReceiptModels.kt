package com.bbacore.sales.rec

import com.bbacore.platform.api.list.PageInfo
import com.bbacore.sales.sal.FelStatus
import com.bbacore.sales.sal.SaleStatus
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-SAL-020: a receipt posts at once and is voided, never deleted. */
internal enum class ReceiptStatus { CONTABILIZADO, ANULADO }

/** BR-SAL-018: where the money was received: cash into the CASH role's account, or a bank form into one of the company's accounts. */
internal enum class ReceiptForm {
    EFECTIVO,
    TRANSFERENCIA,
    DEPOSITO,
    CHEQUE,
    ;

    val bank: Boolean get() = this != EFECTIVO
}

/** UC-SAL-007 filters. */
internal class ReceiptFilter(
    val customerId: UUID?,
    val statuses: List<ReceiptStatus>,
    val forms: List<ReceiptForm>,
    val bankAccountId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

/** One application of UC-SAL-009's body, numbered by its place. */
internal class ApplicationCommand(
    val saleId: UUID,
    val amount: Long,
)

/** UC-SAL-009's body, parsed. */
internal class ReceiptCommand(
    val customerId: UUID,
    val receiptDate: LocalDate,
    val form: ReceiptForm,
    val bankAccountId: UUID?,
    val reference: String?,
    val amount: Long,
    val notes: String?,
    val applications: List<ApplicationCommand>,
    /** 7d (BR-POS-004): the branch where an EFECTIVO receipt's cash is received, whose open session of the recorder counts it. */
    val branchId: UUID? = null,
)

internal data class ReceiptCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
)

internal data class ReceiptBankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
    val accountNumber: String,
    val active: Boolean,
) {
    companion object {
        /**
         * Stands for a bank form's account in an answer to a session without `bank.read` (the user's decision 2026-11-25, as the sale's
         * `receivedIn.bankAccount`, TC-SAL-008-05): [WithheldBankAccount] leaves the key out, so it is never written.
         */
        val WITHHELD = ReceiptBankAccountRef(UUID(0, 0), "", "", "", false)
    }
}

/** The JSON filter of `bankAccount`: leaves out [ReceiptBankAccountRef.WITHHELD] and keeps the `null` of a cash receipt. */
internal class WithheldBankAccount {
    override fun equals(other: Any?): Boolean = other === ReceiptBankAccountRef.WITHHELD

    override fun hashCode(): Int = 0
}

internal data class ReceiptAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
)

internal data class ReceiptBranchRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "The cash session that counts an EFECTIVO receipt (BR-POS-004, 7d)")
internal data class ReceiptCashSessionRef(
    val id: UUID,
    @field:Schema(description = "CAJ-YYYY-NNNNNN") val number: String,
    val branch: ReceiptBranchRef,
)

internal data class ReceiptEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"])
    val status: String,
)

internal data class ReceiptReversalRef(
    val id: UUID,
    val number: String,
)

internal data class ReceiptPerson(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company")
    val name: String?,
)

@Schema(description = "The sale an application collects, with its balance now (UC-SAL-008)")
internal data class ReceiptSaleRef(
    val id: UUID,
    val number: String,
    val dteSeries: String?,
    val dteNumber: String?,
    val saleDate: LocalDate,
    val dueDate: LocalDate,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents: its total less what its posted receipts collected, now (BR-SAL-017)") val balance: Long,
    val status: SaleStatus,
    val felStatus: FelStatus,
)

@Schema(description = "The part of a receipt applied to one sale")
internal data class ReceiptApplicationView(
    val lineNo: Int,
    val sale: ReceiptSaleRef,
    @field:Schema(description = "Cents") val amount: Long,
)

/** UC-SAL-007..010: the receipt's shape. `applications` only on a single receipt (UC-SAL-008 and the writes). */
internal data class ReceiptResponse(
    val id: UUID,
    val number: String,
    val status: ReceiptStatus,
    val customer: ReceiptCustomerRef,
    val receiptDate: LocalDate,
    val currency: String,
    val form: ReceiptForm,
    @field:Schema(
        description =
            "The bank account of a bank form, named only for a holder of bank.read and absent otherwise (the form stays); null for EFECTIVO",
    )
    @field:JsonInclude(JsonInclude.Include.CUSTOM, valueFilter = WithheldBankAccount::class)
    val bankAccount: ReceiptBankAccountRef?,
    @field:Schema(
        description =
            "The account the entry debits, read at recording: the CASH role's, or the bank account's ledger account. A bank form's is " +
                "named only for a holder of bank.read and absent otherwise, as bankAccount (security review M1, 2026-11-25)",
    )
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val debitAccount: ReceiptAccountRef?,
    val reference: String?,
    @field:Schema(description = "Cents") val amount: Long,
    val applicationCount: Int,
    val notes: String?,
    val entry: ReceiptEntryRef,
    val reversal: ReceiptReversalRef?,
    @field:Schema(description = "7d: the session that counts an EFECTIVO receipt recorded since, else null")
    val cashSession: ReceiptCashSessionRef?,
    val recordedBy: ReceiptPerson,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: ReceiptPerson?,
    @field:Schema(description = "UC-SAL-008 and the writes only: the applications in order; null in the list")
    val applications: List<ReceiptApplicationView>? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** The body of UC-SAL-009, for the OpenAPI document (the endpoint reads it field by field). */
internal data class ReceiptRequest(
    val customerId: UUID,
    val receiptDate: LocalDate,
    val form: ReceiptForm,
    @field:Schema(description = "Required for TRANSFERENCIA, DEPOSITO and CHEQUE; refused for EFECTIVO") val bankAccountId: UUID?,
    @field:Schema(description = "7d: required for EFECTIVO, refused for a bank form: the branch whose open cash session counts it")
    val branchId: UUID?,
    @field:Schema(
        maxLength = 40,
        description = "Letters, digits, dashes, slashes and spaces; required for a bank form, optional for EFECTIVO",
    )
    val reference: String?,
    @field:Schema(description = "Cents: the amount received, equal to the sum of the applications") val amount: Long,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String?,
    @field:Schema(maxLength = 500) val notes: String?,
    val applications: List<ApplicationRequest>,
)

internal data class ApplicationRequest(
    val saleId: UUID,
    @field:Schema(description = "Cents, up to the sale's balance") val amount: Long,
)

internal data class VoidReceiptRequest(
    val reason: String,
)

// ---- UC-SAL-006 -------------------------------------------------------------------------------------------------------------------

internal data class ReceivablesCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
)

@Schema(description = "A customer's open credit sales at `asOf`, by days past each due date (cents; BR-SAL-021)")
internal data class ReceivablesItem(
    val customer: ReceivablesCustomerRef,
    @field:Schema(description = "The open sales counted") val saleCount: Long,
    val total: Long,
    @field:Schema(description = "Not yet due (0 days or less)") val current: Long,
    val due1To30: Long,
    val due31To60: Long,
    val due61To90: Long,
    val dueOver90: Long,
)

@Schema(description = "The same sums over every row, not only the page")
internal data class ReceivablesAmounts(
    val saleCount: Long,
    val total: Long,
    val current: Long,
    val due1To30: Long,
    val due31To60: Long,
    val due61To90: Long,
    val dueOver90: Long,
)

internal data class ReceivablesResponse(
    val asOf: LocalDate,
    val items: List<ReceivablesItem>,
    val totals: ReceivablesAmounts,
    val page: PageInfo,
)
