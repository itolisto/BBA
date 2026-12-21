package com.bbacore.payroll.prl.control

import com.bbacore.payroll.prl.CaseOutcome
import com.bbacore.payroll.prl.CaseStage
import com.bbacore.payroll.prl.LotStatus
import com.bbacore.payroll.prl.RunKind
import com.bbacore.payroll.prl.RunStatus
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-PRL-094, BR-PRL-063: the report's `state`, which mirrors V338's status line (ASTRA338 L39202) plus `VOIDED`. */
internal enum class PaymentControlState {
    PENDING_AUTHORISATION,
    NO_DISBURSEMENT,
    PENDING_LOT,
    PENDING_PAYMENT,
    PARTIAL_PAYMENT,
    PAID,
    DIFFERENCE,
    VOIDED,
}

/** The run the report is about. */
internal data class PaymentControlRun(
    val id: UUID,
    val number: String,
    val kind: RunKind,
    val status: RunStatus,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
)

/** Who acted and when; [name] is null when the user's name is no longer known. */
internal data class PaymentControlPerson(
    val id: UUID,
    val name: String?,
    val at: Instant?,
)

/** A lot's payer: [lotNumber] is null for the payment of a legacy run, which has no lot. */
internal data class PaymentControlPayer(
    val lotNumber: String?,
    val id: UUID,
    val name: String?,
    val at: Instant,
)

internal data class PaymentControlPeople(
    val preparedBy: PaymentControlPerson,
    val reviewedBy: PaymentControlPerson?,
    val approvedBy: PaymentControlPerson?,
    val payers: List<PaymentControlPayer>,
)

internal data class PaymentControlBank(
    val id: UUID,
    val name: String,
)

/** A lot of the run that is not void, with the payment that settled it. */
internal data class PaymentControlLot(
    val id: UUID,
    val number: String,
    val sequence: Int,
    val status: LotStatus,
    @field:Schema(description = "Cents: the sum of the lot's lines")
    val amount: Long,
    val bankAccount: PaymentControlBank?,
    val transferReference: String?,
    val paidOn: LocalDate?,
    @field:Schema(description = "The NOM entry of the payment; null until the lot is paid")
    val entryNumber: String?,
    @field:Schema(description = "The PROV entry of the payment; null until paid or when the lot has none")
    val provisionEntryNumber: String?,
)

/** One employee's figures in one lot (cents). */
internal data class PaymentControlEmployeeLot(
    val lotId: UUID,
    val number: String,
    val batched: Long,
    val posted: Long,
)

/** One employee's figures (cents): what was authorised, batched in the lots, posted to the books, and the difference. */
internal data class PaymentControlEmployee(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val code: String,
    val name: String?,
    @field:Schema(description = "Cents: the net of the recipients' snapshot of the submission, 0 until the run is approved")
    val authorised: Long,
    @field:Schema(description = "Cents: the net of the employee's lines in the lots that are not void; null when the run has no lot")
    val batched: Long?,
    @field:Schema(description = "Cents: the net the books hold as paid (`payroll_posted_line`), 0 when nothing is posted")
    val posted: Long,
    @field:Schema(description = "Cents: `authorised - posted`")
    val difference: Long,
    val lots: List<PaymentControlEmployeeLot>,
)

internal data class PaymentControlTotals(
    val authorised: Long,
    val batched: Long?,
    val posted: Long,
    val difference: Long,
)

/** A live held case of the run (BR-PRL-052). */
internal data class PaymentControlCase(
    val id: UUID,
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val code: String,
    val stage: CaseStage,
    val outcome: CaseOutcome?,
    @field:Schema(description = "Cents: the net once the case is released")
    val finalNet: Long?,
)

/** UC-PRL-094: the management payment-control report of one run. */
internal data class PaymentControlResponse(
    val run: PaymentControlRun,
    val state: PaymentControlState,
    val people: PaymentControlPeople,
    val lots: List<PaymentControlLot>,
    val employees: List<PaymentControlEmployee>,
    val totals: PaymentControlTotals,
    val heldCases: List<PaymentControlCase>,
)
