package com.bbacore.sales.pos

import com.bbacore.sales.rec.ReceiptStatus
import com.bbacore.sales.sal.FelStatus
import com.bbacore.sales.sal.SaleStatus
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-POS-001, BR-POS-007: a session's state; `EN_REVISION` while a close above the company's limit waits for review. */
internal enum class CashSessionStatus { ABIERTA, EN_REVISION, CERRADA }

/** UC-POS-007: what a review decides. */
internal enum class ReviewDecision { CONFIRM, REJECT }

/** BR-POS-002: a deposit's state (the reconciliation's comes with increment 10). */
internal enum class CashDepositStatus { PENDIENTE_CONCILIACION, ANULADO }

/** UC-POS-001 filters. */
internal class CashSessionFilter(
    val branchId: UUID?,
    val cashierId: UUID?,
    val statuses: List<CashSessionStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
    val mine: Boolean,
    /** P14 (fix round): the session that holds this deposit. */
    val depositId: UUID?,
)

/** UC-POS-003's body, parsed. */
internal class OpenCommand(
    val branchId: UUID,
    val openingFloat: Long,
)

/** UC-POS-004's body, parsed. */
internal class DepositCommand(
    val bankAccountId: UUID,
    val amount: Long,
    val slipReference: String,
)

/** UC-POS-007's body, parsed. */
internal class ReviewCommand(
    val decision: ReviewDecision,
    val reason: String,
)

/** UC-POS-005's body, parsed. */
internal class CloseCommand(
    val countedCash: Long,
    val expectedCash: Long,
    val notes: String?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

internal data class CashDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

internal data class CashPerson(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company")
    val name: String?,
)

internal data class CashEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"])
    val status: String,
)

internal data class CashReversalRef(
    val id: UUID,
    val number: String,
)

internal data class CashBankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
)

internal data class CashCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
)

@Schema(description = "A sale the session counts (UC-POS-002), in createdAt order")
internal data class CashSessionSale(
    val id: UUID,
    val number: String,
    val createdAt: Instant,
    val receiverName: String,
    @field:Schema(allowableValues = ["CASH", "CARD"])
    val receivedIn: String,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents; null when not sent") val cashTendered: Long?,
    val status: SaleStatus,
    val felStatus: FelStatus,
    val voidedAt: Instant?,
    @field:Schema(description = "True when the sale was annulled after the session's close (A3)")
    val voidedAfterClose: Boolean,
)

@Schema(description = "A cash receipt the session counts (UC-POS-002), in createdAt order")
internal data class CashSessionReceipt(
    val id: UUID,
    val number: String,
    val createdAt: Instant,
    val customer: CashCustomerRef,
    @field:Schema(description = "Cents") val amount: Long,
    val status: ReceiptStatus,
    val voidedAt: Instant?,
    val voidedAfterClose: Boolean,
)

@Schema(description = "A deposit of the session (UC-POS-002, UC-POS-004, UC-POS-006), in createdAt order, a voided one included")
internal data class CashSessionDeposit(
    val id: UUID,
    @field:Schema(description = "The If-Match of UC-POS-006") val version: Long,
    val depositDate: LocalDate,
    @field:Schema(
        description = "Named for a holder of bank.read and for the session's own cashier, who chose it; absent to anyone else (A4)",
    )
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val bankAccount: CashBankAccountRef?,
    @field:Schema(description = "Cents") val amount: Long,
    val slipReference: String,
    val status: CashDepositStatus,
    @field:Schema(description = "Made after the session's close (UC-POS-004 A3); such a deposit is voided while the session stays closed")
    val afterClose: Boolean,
    val entry: CashEntryRef,
    val reversal: CashReversalRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: CashPerson?,
    val createdAt: Instant,
    val createdBy: UUID,
    @field:Schema(
        description =
            "The bank reconciliation's live match of its entry (BR-POS-002 as revised, 10a): the month of the statement it was " +
                "matched in and whether that month is closed; null while it is not matched",
    )
    val reconciliation: CashDepositReconciliation?,
)

@Schema(description = "Where the bank reconciliation matched a deposit (treasury.api.BankReconciliations)")
internal data class CashDepositReconciliation(
    val year: Int,
    val month: Int,
    @field:Schema(description = "The statement's state: ABIERTO while the month's reconciliation is open, CERRADO once closed")
    val statementStatus: CashReconciliationStatus,
)

/** The state of the statement a deposit was matched in (UC-POS-002). */
internal enum class CashReconciliationStatus { ABIERTO, CERRADO }

/**
 * UC-POS-001..006: the session's shape. The figures are computed now while ABIERTA and as frozen once CERRADA. The detail's four
 * lists (UC-POS-002 and the writes) are null in the list. The deposits' list is `cashDeposits`, because the shape's `deposits` is
 * the figure (a departure recorded in UseCase-POS.md: the design named both `deposits`).
 */
internal data class CashSessionResponse(
    val id: UUID,
    @field:Schema(description = "CAJ-YYYY-NNNNNN") val number: String,
    val status: CashSessionStatus,
    val branch: CashDimensionRef,
    val cashier: CashPerson,
    val openedAt: Instant,
    @field:Schema(description = "The business date (Guatemala) of the opening") val openingDate: LocalDate,
    @field:Schema(description = "Cents") val openingFloat: Long,
    @field:Schema(description = "Cents: the live sales received in CASH") val cashSales: Long,
    @field:Schema(description = "Cents: the posted cash receipts") val cashReceipts: Long,
    @field:Schema(description = "Cents: the live sales received by CARD, not part of the expected cash") val cardSales: Long,
    @field:Schema(description = "Cents: the deposits not voided") val deposits: Long,
    @field:Schema(description = "Cents: openingFloat + cashSales + cashReceipts - deposits; may be below 0 (BR-POS-005)")
    val expectedCash: Long,
    @field:Schema(
        description = "While ABIERTA, the counted sales still PENDIENTE or ANULACION_PENDIENTE, which hold the close; 0 once counted",
    )
    val pendingCertification: Long,
    @field:Schema(description = "Cents; null while ABIERTA") val countedCash: Long?,
    @field:Schema(description = "Cents: countedCash - expectedCash; null while ABIERTA") val difference: Long?,
    val closeNotes: String?,
    val closedAt: Instant?,
    val closeDate: LocalDate?,
    @field:Schema(description = "Who counted: the cashier, or a supervisor for an orphaned session (BR-POS-008); null while ABIERTA")
    val closedBy: CashPerson?,
    val closeCostCenter: CashDimensionRef?,
    val closeBusinessLine: CashDimensionRef?,
    val closeProject: CashDimensionRef?,
    val closeEntry: CashEntryRef?,
    @field:Schema(
        description =
            "Cents, once CERRADA: what remains to deposit (the count above the float less the deposits since the close, never below " +
                "0; UC-POS-004 A3); null while ABIERTA or EN_REVISION",
    )
    val toDeposit: Long? = null,
    @field:Schema(description = "Who confirmed a close in review (UC-POS-007); null otherwise")
    val reviewedBy: CashPerson? = null,
    val reviewedAt: Instant? = null,
    val reviewReason: String? = null,
    @field:Schema(
        description =
            "UC-POS-002 for a holder of cash.read: true when the cashier is no longer an active user or no longer holds " +
                "cash.operate (BR-POS-008); null in the list and for other callers",
    )
    val cashierOrphaned: Boolean? = null,
    @field:Schema(description = "UC-POS-002 and the writes: the sales the session counts; null without sale.read, and null in the list")
    val sales: List<CashSessionSale>? = null,
    @field:Schema(
        description = "UC-POS-002 and the writes: the session's cash receipts; null without receipt.read, and null in the list",
    )
    val receipts: List<CashSessionReceipt>? = null,
    @field:Schema(description = "UC-POS-002 and the writes: the session's deposits; null in the list")
    val cashDeposits: List<CashSessionDeposit>? = null,
    @field:Schema(
        description =
            "UC-POS-002 and the writes: the active bank accounts in GTQ a deposit may name, by name, only to the session's own " +
                "cashier while ABIERTA; null otherwise",
    )
    val depositAccounts: List<CashBankAccountRef>? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** The body of UC-POS-003, for the OpenAPI document (the endpoint reads it field by field). */
internal data class OpenCashSessionRequest(
    val branchId: UUID,
    @field:Schema(description = "Cents, 0 to 100 000 000; default 0") val openingFloat: Long?,
)

/** The body of UC-POS-004. */
internal data class CashDepositRequest(
    val bankAccountId: UUID,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long,
    @field:Schema(description = "The deposit slip's number: 1 to 30 of letters, digits, dashes, slashes and spaces") val slipReference:
        String,
)

/** The body of UC-POS-005. */
internal data class CloseCashSessionRequest(
    @field:Schema(description = "Cents, 0 to 100 000 000 000") val countedCash: Long,
    @field:Schema(description = "Cents: the expected cash the screen showed") val expectedCash: Long,
    @field:Schema(description = "Up to 500; required with a difference") val notes: String?,
    @field:Schema(description = "Used only with a difference") val costCenterId: UUID?,
    @field:Schema(description = "Used only with a difference") val businessLineId: UUID?,
    @field:Schema(description = "Used only with a difference") val projectId: UUID?,
)

/** UC-POS-001's answer: the list shape plus the cashiers of the company's sessions (the cashier filter, P15). */
@Schema(description = "The cash sessions (UC-POS-001)")
internal data class CashSessionListResponse(
    val items: List<CashSessionResponse>,
    val page: com.bbacore.platform.api.list.PageInfo,
    @field:Schema(
        description = "Every person who opened a session of the company, by name then id, whatever the filters say; null without cash.read",
    )
    val cashiers: List<CashPerson>?,
)

/** UC-POS-008, UC-POS-009: the company's cash settings. */
internal data class CashSettingsResponse(
    @field:Schema(description = "Cents: the absolute difference above which a close waits for review (BR-POS-007); 10000 by default")
    val differenceLimit: Long,
    @field:Schema(description = "0 for a company that never set it; send it as If-Match to change it")
    val version: Long,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

/** The body of UC-POS-009. */
internal data class CashSettingsRequest(
    @field:Schema(description = "Cents, 0 to 100 000 000 000") val differenceLimit: Long,
)

/** The body of UC-POS-007. */
internal data class ReviewCashCloseRequest(
    val decision: ReviewDecision,
    @field:Schema(description = "1 to 500 characters") val reason: String,
)

/** The body of UC-POS-006. */
internal data class VoidCashDepositRequest(
    val reason: String,
)
