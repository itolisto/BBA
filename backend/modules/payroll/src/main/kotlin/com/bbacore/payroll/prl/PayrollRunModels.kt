package com.bbacore.payroll.prl

import com.bbacore.approval.api.RoundStatus
import com.bbacore.payroll.prl.control.EntryDimensionRow
import com.bbacore.payroll.prl.operator.RunEmployeeCard
import com.bbacore.payroll.prl.operator.RunOperatorReport
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PRL-030, BR-PRL-036: what a run computes; `AGUINALDO` and `BONO14` come with slice 20h. `ANTICIPO` (T-PRL P2, R-44) is the fortnight
 * advance of the `MENSUAL_ANTICIPO` files, on a `Q1` period: it reads no novelty, has no run entry and is paid from `APROBADA`.
 */
internal enum class RunKind { ORDINARIA, COMPLEMENTARIA, AGUINALDO, BONO14, ANTICIPO }

/**
 * BR-PRL-030: a run's states. Submitted it is `EN_REVISION`, reviewed `VALIDADA`, approved `APROBADA` (no entry yet), closed `CERRADA`
 * (its entry PL posted), paid `PAGADA` (T-PRL P1; `EN_APROBACION` is gone).
 */
internal enum class RunStatus { BORRADOR, EN_REVISION, VALIDADA, APROBADA, CERRADA, PAGADA, ANULADA, DESCARTADA }

/**
 * UC-PRL-017's body. [adjustments] only on a `COMPLEMENTARIA` run (and then required). [aguinaldoPart] only on an `AGUINALDO` run
 * (`FULL` when absent); [employees], the employees chosen, exactly on its `FIRST_HALF` and `SECOND_HALF` (BR-PRL-036).
 */
internal data class PayrollRunRequest(
    val periodId: UUID,
    val kind: RunKind,
    val frequency: PayFrequency,
    val adjustments: List<RunAdjustmentRequest>? = null,
    val aguinaldoPart: AguinaldoPart? = null,
    val employees: List<RunEmployeeChoice>? = null,
)

/** One employee chosen for a half of the aguinaldo: the labour file's id. */
internal data class RunEmployeeChoice(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
)

/** One adjustment of a complementary run: a positive amount for one labour file, with its reason (BR-PRL-030). */
internal data class RunAdjustmentRequest(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    @field:Schema(description = "Cents, above 0")
    val amount: Long,
    val reason: String,
)

/** BR-PRL-033: a payment's states. */
internal enum class PaymentStatus { PAGADO, ANULADO }

/** One cheque of UC-PRL-026's body: the employee paid by cheque (the labour file's id) and the number typed (1 to 20 digits). */
internal data class PayrollChequeRequest(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val number: String,
)

/**
 * UC-PRL-026's body: the bank account the net is paid from, the payment's date (on or after the period's end), the transfer's
 * reference (3 to 40 characters; required when someone is paid by transfer, refused otherwise) and one cheque for each employee of
 * the run paid by cheque, with a net above 0.
 */
internal data class PayrollPaymentRequest(
    val bankAccountId: UUID,
    val date: LocalDate,
    val transferReference: String?,
    val cheques: List<PayrollChequeRequest>,
    @field:Schema(description = "The lot this pays (BR-PRL-051); null pays a run built before lots existed, as it was built")
    val lotId: UUID? = null,
)

/** UC-PRL-021 (RUN-5): the body of the submission of an `ORDINARIA` run or an `ANTICIPO`; every other kind sends none. */
internal data class PayrollRunSubmitRequest(
    @field:Schema(
        description = "The operator report the submitter generated and checked (UC-PRL-092): the run's latest revision, not yet checked",
    )
    val operatorReportId: UUID?,
    @field:Schema(description = "Must be `true`: the submitter attests that they checked the report")
    val checked: Boolean?,
)

/** UC-PRL-023's and UC-PRL-025's and UC-PRL-029's body. */
internal data class PayrollRunReasonRequest(
    val reason: String,
)

/** UC-PRL-018: a run in the list. */
internal data class PayrollRunItem(
    val id: UUID,
    val number: String,
    val periodId: UUID,
    @field:Schema(description = "`YYYY-MM`")
    val periodMonth: String,
    val periodKind: PayrollPeriodKind,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val kind: RunKind,
    @field:Schema(description = "Which part of the aguinaldo the run pays; null on every other kind (BR-PRL-036)")
    val aguinaldoPart: AguinaldoPart?,
    val frequency: PayFrequency,
    val status: RunStatus,
    val preparedBy: UUID,
    val preparedByName: String?,
    @field:Schema(description = "The reviewer (UC-PRL-048); null before the review")
    val reviewedBy: UUID?,
    val approvedBy: UUID?,
    @field:Schema(description = "The closer (UC-PRL-049); null before the close")
    val closedBy: UUID?,
    @field:Schema(description = "Cents: every earning, the absences negative")
    val gross: Long,
    @field:Schema(description = "Cents: the worker's IGSS, the ISR and the advance netted")
    val deductions: Long,
    val net: Long,
    @field:Schema(description = "Cents: the employer's IGSS, INTECAP and IRTRA")
    val employerCost: Long,
    @field:Schema(description = "Cents: the four monthly provisions")
    val provisions: Long,
    val employeeCount: Int,
    val lineCount: Int,
    @field:Schema(description = "A draft whose period was reopened or validated again since it was computed: recompute it (BR-PRL-030)")
    val stale: Boolean,
    val entryNumber: String?,
    val version: Long,
)

internal data class PayrollRunListResponse(
    val items: List<PayrollRunItem>,
    val page: PageInfo,
)

/** One concept of one employee in a run (BR-PRL-026): [quantity] in thousandths of a day or an hour when the concept has one. */
internal data class RunLineResponse(
    val concept: String,
    val quantity: Long?,
    @field:Schema(description = "Cents; the absence is negative")
    val amount: Long,
    val projectId: UUID?,
    val adjustReason: String?,
)

/** One employee of a run with their concepts and totals. */
internal data class RunEmployeeResponse(
    @field:Schema(description = "The labour file's id")
    val fileId: UUID,
    val employeeCode: String,
    val name: String?,
    val position: String,
    val gross: Long,
    val deductions: Long,
    val net: Long,
    @field:Schema(description = "The salary or the file changed since the last approved run (BR-PRL-020)")
    val salaryChanged: Boolean,
    @field:Schema(description = "How the employee is paid: the file's method until the run is paid, then the method of its live payment")
    val paymentMethod: PaymentMethod,
    @field:Schema(description = "The number of the employee's cheque once the run is paid by cheque; null otherwise")
    val chequeNumber: String?,
    @field:Schema(description = "T-PRL P3, UC-PRL-019: the employee's loan balance before this run's instalment; null with no loan")
    val loanBalance: Long?,
    @field:Schema(
        description =
            "UC-PRL-019, UC-PRL-091: the employee's saved card; null for a run with no cards and for an employee with none saved yet",
    )
    val card: RunEmployeeCard? = null,
    val lines: List<RunLineResponse>,
)

/** One line the run's entry PL posts or would post, grouped by account and dimensions (BR-PRL-031). */
internal data class EntryPreviewLine(
    @field:Schema(description = "The system role the account comes from")
    val role: String,
    @field:Schema(description = "Null while the role names no account: the approval refuses until UC-COA-007 names it")
    val accountId: UUID?,
    val debit: Long,
    val credit: Long,
    val branchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

/** The run's approval round (ADR-0017, BR-PRL-030). */
internal data class RunApprovalResponse(
    val roundId: UUID,
    val number: Int,
    val status: RoundStatus,
    @field:Schema(description = "1 for a round closed before V270, 2 for the rounds opened since (validation, then approval)")
    val stepCount: Int,
    val submittedBy: UUID?,
    val submittedByName: String?,
    @field:Schema(description = "Who validated the round (its reviewer, UC-PRL-048); null before")
    val validatedBy: UUID?,
    val validatedByName: String?,
    val closedBy: UUID?,
    val closedByName: String?,
    val closedAt: Instant?,
    val reason: String?,
)

/** UC-PRL-019: a run whole, with its employees, its entry's preview and its flags. */
internal data class PayrollRunResponse(
    val id: UUID,
    val number: String,
    val periodId: UUID,
    val periodMonth: String,
    val periodKind: PayrollPeriodKind,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val kind: RunKind,
    @field:Schema(description = "Which part of the aguinaldo the run pays; null on every other kind (BR-PRL-036)")
    val aguinaldoPart: AguinaldoPart?,
    val frequency: PayFrequency,
    val status: RunStatus,
    val preparedBy: UUID,
    val preparedByName: String?,
    @field:Schema(description = "Who validated the period's novedades this computation rests on; null for an `ANTICIPO`, which reads none")
    val validatedBy: UUID?,
    val validatedByName: String?,
    val validatedAt: Instant?,
    @field:Schema(description = "The advance a month's settlement nets (BR-PRL-021); null for every other run")
    val advanceRunId: UUID?,
    val approvedBy: UUID?,
    val approvedByName: String?,
    val approvedAt: Instant?,
    @field:Schema(description = "The reviewer and the time of the review (UC-PRL-048); cleared by a return")
    val reviewedBy: UUID?,
    val reviewedByName: String?,
    val reviewedAt: Instant?,
    @field:Schema(description = "The closer and the time of the close (UC-PRL-049), who posted the entry")
    val closedBy: UUID?,
    val closedByName: String?,
    val closedAt: Instant?,
    val entryId: UUID?,
    val entryNumber: String?,
    val voidReason: String?,
    val voidedBy: UUID?,
    val voidedAt: Instant?,
    val gross: Long,
    val deductions: Long,
    val net: Long,
    val employerCost: Long,
    val provisions: Long,
    val employeeCount: Int,
    val lineCount: Int,
    @field:Schema(description = "The legal parameters this computation used that are still `PENDIENTE` de revisión (BR-PRL-038)")
    val pendingKeys: List<String>,
    val stale: Boolean,
    val approval: RunApprovalResponse?,
    @field:Schema(
        description = "The reason of the last return to draft (BR-PRL-030), kept after the run is sent again; null when never returned",
    )
    val returnReason: String?,
    val employees: List<RunEmployeeResponse>,
    @field:Schema(description = "UC-PRL-019, UC-PRL-092: the run's latest operator report; null when none was generated")
    val operatorReport: RunOperatorReport?,
    @field:Schema(
        description =
            "T-PRL P3, UC-PRL-019: the codes of the run's employees with a pay change or a staff document still `PENDIENTE` that the " +
                "submission of a `BORRADOR` run would refuse (`PRL_CHANGES_PENDING`); empty otherwise, at most 100",
    )
    val pendingEmployees: List<String>,
    val entryPreview: List<EntryPreviewLine>,
    @field:Schema(
        description =
            "UC-PRL-019 (V3-C11): the NOM and the PROV the run would post, netted per branch, cost centre, business line and project: a " +
                "readout that refuses nothing (BR-PRL-041 stays per pair); empty for an `ANTICIPO` and a benefit run",
    )
    val dimensionBalance: List<EntryDimensionRow>,
    @field:Schema(description = "True when every row of `dimensionBalance` nets")
    val dimensionBalanced: Boolean,
    @field:Schema(description = "The run's payments, oldest first: at most one `PAGADO` for each lot (BR-PRL-033)")
    val payments: List<RunPaymentResponse>,
    @field:Schema(description = "The bank of the run's first paid lot, which every later lot is paid from (BR-PRL-051); null before")
    val bankAccountId: UUID?,
    @field:Schema(
        description =
            "An `ANTICIPO` run's cut: its rate, rules, account, bank and confirmations (BR-PRL-054, BR-PRL-055); " +
                "null on every other run",
    )
    val advance: AdvanceCutResponse?,
    @field:Schema(description = "The payment lots (BR-PRL-051), oldest first; empty before the approval")
    val lots: List<RunLotResponse>,
    @field:Schema(description = "The held cases not taken back (BR-PRL-052), by employee code")
    val heldCases: List<RunCaseResponse>,
    val version: Long,
)

/** A payment of a run: its bank account, date, entry and, once voided, who and why (UC-PRL-026, UC-PRL-029). */
internal data class RunPaymentResponse(
    val id: UUID,
    val status: PaymentStatus,
    val bankAccountId: UUID,
    val bankAccountName: String?,
    val paymentDate: LocalDate,
    @field:Schema(description = "Cents: the run's whole net, the transfer plus the cheques")
    val amount: Long,
    @field:Schema(description = "Cents paid by one bank transfer: the net of the employees paid by transfer")
    val transferAmount: Long,
    @field:Schema(description = "The transfer's bank reference; null when nobody is paid by transfer")
    val transferReference: String?,
    @field:Schema(description = "One cheque for each employee paid by cheque, by employee code")
    val cheques: List<PaymentChequeResponse>,
    val entryId: UUID,
    val entryNumber: String?,
    val recordedBy: UUID,
    val recordedByName: String?,
    val recordedAt: Instant,
    val voidReason: String?,
    val voidedBy: UUID?,
    val voidedByName: String?,
    val voidedAt: Instant?,
    @field:Schema(description = "The lot this payment paid (BR-PRL-051); null for a payment recorded before lots existed")
    val lotId: UUID? = null,
    val lotNumber: String? = null,
)

/** A cheque of a payment: the employee's net, with the number typed when it was recorded (UC-PRL-026). */
internal data class PaymentChequeResponse(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val employeeCode: String,
    val number: String,
    val amount: Long,
)

/** UC-PRL-028: the payslips of a run, one per employee, to print and sign. */
internal data class PayslipsResponse(
    val runId: UUID,
    val number: String,
    val periodMonth: String,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val kind: RunKind,
    val frequency: PayFrequency,
    val status: RunStatus,
    @field:Schema(description = "The payment's date when paid, else null")
    val paymentDate: LocalDate?,
    val payslips: List<RunEmployeeResponse>,
)
