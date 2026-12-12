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

/** BR-POS-013 (slice 15b stage 4): who bears a closed session's shortage. */
internal enum class ShortageBearer { CASHIER, COMPANY }

/**
 * A deposit's state: before slice 14e `PENDIENTE_CONCILIACION` (posted to its bank, reconciled there); from 14e `EN_TRANSITO` until
 * its confirmation (UC-POS-021) marks it `CONFIRMADO`, the confirmation's void putting it back (BR-POS-015); `ANULADO` once voided.
 */
internal enum class CashDepositStatus { PENDIENTE_CONCILIACION, EN_TRANSITO, CONFIRMADO, ANULADO }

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
    /** 10a-2 fix round: the session that holds this deposit correction (the journal entry of a correction links to it). */
    val correctionId: UUID? = null,
    /** Slice 15b (BR-POS-010): the sessions opened on this terminal. */
    val terminalId: UUID? = null,
    /** Slice 15b stage 4 (BR-POS-013): the closed sessions whose shortage this party bears. */
    val shortageBearer: ShortageBearer? = null,
)

/** UC-POS-003's body, parsed. */
internal class OpenCommand(
    val branchId: UUID,
    val openingFloat: Long,
    /** BR-POS-010 (slice 15b): the terminal the session opens on. */
    val terminalId: UUID,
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
    /** BR-POS-013: a confirmed shortage's bearer; the service refuses it on an overage and requires it on a shortage. */
    val bearer: ShortageBearer? = null,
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
    @field:Schema(
        allowableValues = ["CASH", "CARD", "MIXED", "CREDIT"],
        description =
            "CREDIT: a SOCIO's credit sale counted in the session, which adds to none of its figures (BR-POS-004); MIXED (slice 15b " +
                "stage 3, BR-POS-012): part in Caja, part by card",
    )
    val receivedIn: String,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents; null when not sent") val cashTendered: Long?,
    @field:Schema(description = "Slice 15b stage 3: a MIXED sale's part in Caja, cents; null otherwise") val cashAmount: Long? = null,
    @field:Schema(description = "Slice 15b stage 3: a MIXED sale's part by card, cents; null otherwise") val cardAmount: Long? = null,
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
    @field:Schema(description = "Made from slice 14e on: posted to transit until its confirmation (BR-POS-015)")
    val inTransit: Boolean,
    @field:Schema(description = "Days since its date while EN_TRANSITO (UC-POS-023); null otherwise")
    val ageDays: Long?,
    @field:Schema(description = "Its confirmations (UC-POS-021), newest first; [] when none")
    val confirmations: List<CashDepositConfirmationResponse>,
    @field:Schema(
        description =
            "Cents (10a-2, BR-POS-009): what the deposit still credits its own bank account: its amount less its live OTRA_CUENTA " +
                "and FALTANTE corrections plus its live SOBRANTE ones",
    )
    val credited: Long,
    @field:Schema(description = "Its corrections (UC-POS-010), newest first; [] when none")
    val corrections: List<CashDepositCorrectionResponse>,
)

/** BR-POS-009: what the bank did with a closed session's deposit (UC-POS-010), and the entry type each kind posts (BR-NUM-001). */
internal enum class CorrectionKind(
    val entryType: String,
) {
    /** Credited to another of the company's bank accounts: `TB` from the deposit's bank account to that one. */
    OTRA_CUENTA("TB"),

    /** Credited less, or nothing: `EG` against "Diferencias de caja". */
    FALTANTE("EG"),

    /** Credited more: `IN` against "Diferencias de caja". */
    SOBRANTE("IN"),
}

/** BR-POS-009: a correction's state. */
internal enum class CorrectionStatus { REGISTRADA, ANULADA }

/** UC-POS-010's body, parsed. */
internal class CorrectionCommand(
    val kind: CorrectionKind,
    /** Without a statement line only; from a line, the line gives it. */
    val amount: Long?,
    /** OTRA_CUENTA without a statement line only; from a line, the line's bank account is the other one. */
    val targetBankAccountId: UUID?,
    val reason: String,
    val statementLineId: UUID?,
    /** With a statement line only: a day of its window; by default the window's first day. */
    val date: LocalDate?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

@Schema(description = "The statement line a correction was recorded from (UC-POS-010 A1), named only for bank.read")
internal data class CorrectionLineRef(
    val statementId: UUID,
    val year: Int,
    val month: Int,
)

@Schema(description = "A correction of a closed session's deposit (UC-POS-010, UC-POS-011), in its deposit's corrections")
internal data class CashDepositCorrectionResponse(
    val id: UUID,
    @field:Schema(description = "The If-Match of UC-POS-011") val version: Long,
    val kind: CorrectionKind,
    @field:Schema(description = "Cents") val amount: Long,
    val correctionDate: LocalDate,
    val reason: String,
    val status: CorrectionStatus,
    @field:Schema(description = "OTRA_CUENTA: the bank account the bank credited; named only for bank.read, absent otherwise")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val targetBankAccount: CashBankAccountRef?,
    val entry: CashEntryRef,
    val reversal: CashReversalRef?,
    @field:Schema(description = "The statement line it was recorded from; null without one, and for a reader without bank.read")
    val statementLine: CorrectionLineRef?,
    @field:Schema(
        description = "The live match of its entry's line 1 (treasury.api.BankReconciliations), for every reader; null while none",
    )
    val reconciliation: CashDepositReconciliation?,
    val createdAt: Instant,
    val createdBy: CashPerson,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: CashPerson?,
)

/** The body of UC-POS-010. */
internal data class CashDepositCorrectionRequest(
    @field:Schema(allowableValues = ["OTRA_CUENTA", "FALTANTE", "SOBRANTE"]) val kind: String,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000; without statementLineId only") val amount: Long?,
    @field:Schema(description = "OTRA_CUENTA without statementLineId only: the bank account the bank credited") val targetBankAccountId:
        UUID?,
    @field:Schema(description = "1 to 500 characters") val reason: String,
    @field:Schema(description = "A pending line of an open statement the correction is recorded from and matched with (A1)")
    val statementLineId: UUID?,
    @field:Schema(description = "With statementLineId only: a day of the line's window; by default its first day") val date: LocalDate?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

/** The body of UC-POS-011. */
internal data class VoidCashDepositCorrectionRequest(
    val reason: String,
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
    @field:Schema(description = "The terminal it was opened on (BR-POS-010, slice 15b); null for a session opened before")
    val terminal: CashTerminalRef?,
    val cashier: CashPerson,
    val openedAt: Instant,
    @field:Schema(description = "The business date (Guatemala) of the opening") val openingDate: LocalDate,
    @field:Schema(description = "Cents") val openingFloat: Long,
    @field:Schema(description = "Cents: the live sales received in CASH") val cashSales: Long,
    @field:Schema(description = "Cents: the posted cash receipts") val cashReceipts: Long,
    @field:Schema(
        description = "Cents: the live shortage repayments the session counts (BR-POS-014, slice 15b stage 5); frozen at the close",
    )
    val shortageRepayments: Long,
    @field:Schema(
        description = "Cents: the cash its credit notes refunded (BR-SAL-040, slice 15d stage 4); frozen at the close",
    )
    val noteRefunds: Long,
    @field:Schema(description = "Cents: the live sales received by CARD, not part of the expected cash") val cardSales: Long,
    @field:Schema(description = "Cents: the deposits not voided") val deposits: Long,
    @field:Schema(
        description =
            "Cents: openingFloat + cashSales + cashReceipts + shortageRepayments - noteRefunds - deposits; " +
                "may be below 0 (BR-POS-005)",
    )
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
            "BR-POS-013 (slice 15b stage 4): who bears the shortage of a CERRADA session, the company for one closed within the " +
                "limit; null otherwise",
    )
    val shortageBearer: ShortageBearer? = null,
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
    @field:Schema(description = "An active terminal of the branch that no ABIERTA session holds (BR-POS-010, slice 15b)")
    val terminalId: UUID,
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
    @field:Schema(
        description =
            "BR-POS-013 (slice 15b stage 4): required to confirm a shortage, who bears it (CASHIER: a receivable from the cashier; " +
                "COMPANY: the loss); refused on an overage and on a rejection",
    )
    val bearer: ShortageBearer?,
)

/** The body of UC-POS-006. */
internal data class VoidCashDepositRequest(
    val reason: String,
)
