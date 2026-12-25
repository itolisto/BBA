package com.bbacore.approval.api

import com.bbacore.kernel.ErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.time.BusinessDate
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The kinds of object that go through approval (ADR-0017). A new one is added with its first use case, and with its branch in the
 * database's `approval_round_step_count_ck`, which decides the counts a round of the type may have: [stepCounts] only mirrors it.
 * Two steps: a validation, then the final approval. One step: the approval (or the rejection) follows the submission directly.
 * Each round keeps its own count, set by the database when it opens, never by a caller (ADR-0017, amendment 2 of 2026-11-23): a
 * purchase order's from its approval level (BR-PUR-001).
 */
enum class SubjectType(
    val stepCounts: Set<Int>,
) {
    SUPPLIER(setOf(2)),
    STOCK_TRANSFER(setOf(1)),
    PURCHASE_ORDER(setOf(1, 2)),

    /** A supplier payment: approved or rejected straight after its preparation, for any amount (BR-PAY-017, amendment 3). */
    PAYMENT(setOf(1)),

    /** A customer: validated, then approved, as a supplier (BR-CLI-001, amendment 4). */
    CUSTOMER(setOf(2)),

    /**
     * A supplier invoice waiting for the authorisation of its differences with its order: one step, never by its recorder
     * (BR-PAY-022, amendment 5, slice 12c).
     */
    SUPPLIER_INVOICE(setOf(1)),

    /**
     * The correction of an approved purchase order after a rejected difference (c-62 b): one or two steps by the revised total's
     * level, as an order (BR-PUR-010, amendment 5); its count set by purchasing's trigger.
     */
    PURCHASE_ORDER_REVISION(setOf(1, 2)),

    /**
     * A closed accounting period's reopening: one step, approved or rejected by another holder of `period.reopen` (BR-PER-009, the 13
     * list's Decision 1, BR-APR-001 revised; slice 13a).
     */
    PERIOD_REOPEN(setOf(1)),

    /**
     * An asset's movement: its transfer, its write-off (slice 19b) or the authorisation of its sale (slice 19c); one step, approved or
     * rejected by another holder of `fixed_asset.move` (BR-AST-016, BR-APR-001 revised; one round per movement, never withdrawn).
     */
    FIXED_ASSET_MOVEMENT(setOf(1)),

    /**
     * A budget version: one step, approved or rejected by a holder of `budget.approve` other than its creator, who submits it
     * (BR-REP-015, BR-REP-016; ADR-0017, amendment 7; slice 18c).
     */
    BUDGET(setOf(1)),

    /**
     * A version of the store-credit instalment matrix: one step, approved or rejected by a holder of `store_credit_matrix.approve`
     * other than its creator, who submits it (BR-CLI-020, ADR-0017, amendment of T-AR, V270 build; registered by the registration
     * migration).
     */
    STORE_CREDIT_MATRIX(setOf(1)),

    /**
     * A stock adjustment: approved or rejected in one step by another holder of `stock_adjustment.approve` (BR-INV-030, ADR-0017
     * amendment 8, slice 17-adj).
     */
    STOCK_ADJUSTMENT(setOf(1)),

    /**
     * A payment of ISR withholdings to SAT: approved or rejected in one step by another holder of `payment.approve` than its
     * preparer (BR-PAY-027, ADR-0017 amendment 11, slice 14a).
     */
    SAT_PAYMENT(setOf(1)),

    /**
     * A fiscal year's closing entry: requested by one holder of `year_close.post` and approved or rejected in one step by another
     * (BR-JRN-020, ADR-0017 amendment 18, slice 22; registered by `reg_v231_codes`).
     */
    YEAR_CLOSE(setOf(1)),

    /**
     * A payroll run: validated by a holder of `payroll.review`, then approved by a holder of `payroll.approve`, neither the preparer
     * nor the validator of its period's novedades (BR-PRL-030, ADR-0017 amendment 12 as amended for V270, slice P1). Rounds closed
     * before V270 keep one step.
     */
    PAYROLL(setOf(1, 2)),

    /**
     * A supplier's regularisation note: requested by a holder of `supplier_regularisation.request` and approved or rejected in one step
     * by another holder of `supplier_regularisation.approve` (BR-PAY-051, ADR-0017 amendment, slice 14d-2).
     */
    SUPPLIER_REGULARISATION(setOf(1)),

    /**
     * An employee advance's expense report: submitted by a holder of `expense_report.create` and approved or rejected in one step by
     * another holder of `expense_report.approve` (BR-PAY-047, ADR-0017 amendment, slice 14c-2).
     */
    EXPENSE_REPORT(setOf(1)),

    /**
     * A customer's regularisation note, a cargo or an abono: approved or rejected in one step by another holder of
     * `customer_note.approve`, withdrawn by its requester while pending (BR-SAL-036, ADR-0017 amendment 5 as extended again and
     * amendment 13; slice 15c).
     */
    CUSTOMER_NOTE(setOf(1)),

    /**
     * A sale's fiscal credit note (UC-SAL-038, slice 15d): authorised or rejected in one step by another holder of
     * `sale_note.authorize`, withdrawn by its requester while pending (BR-SAL-002, ADR-0017 amendment 16; a note authorised by a
     * co-signature at the till has no round, stage 4).
     */
    SALE_NOTE(setOf(1)),

    /**
     * The close of an import file: requested by a holder of `import_file.close`, approved or rejected in one step by another holder
     * of `import_file.approve` (BR-PUR-019, ADR-0017 amendment 14, slice 16d).
     */
    IMPORT_CLOSE(setOf(1)),

    /**
     * A budget segment, the cells of one year a line manager or a preparer sends: submitted by one of its editors, approved or
     * rejected in one step by a holder of `budget.approve` who is none of its editors (BR-REP-031, ADR-0017 amendment 19, V270
     * T-BUD B2; registered by `reg_v270_codes`). Several rounds per segment, none withdrawn.
     */
    BUDGET_SEGMENT(setOf(1)),

    /**
     * A payroll pay change (a salary, a concept, a loan, a fee or the IGSS opt-in): proposed by a holder of `payroll.employee` and
     * approved or rejected in one step by another holder of `payroll_change.approve`, never withdrawn (BR-PRL-042, ADR-0017
     * amendment 20, slice P3 of T-PRL; registered by `V20261214000000`).
     */
    PAYROLL_CHANGE(setOf(1)),

    /**
     * A change to an employee's labour file in one of five scopes: proposed by a holder of `payroll.employee` and authorised or
     * rejected in one step by another holder of `payroll_change.approve`; several rounds per request (returned for correction, then
     * sent again), none withdrawn (BR-PRL-077, BR-PRL-078, ADR-0017 amendment 24, V338 HR-3; registered by `reg_v338_codes`).
     */
    PAYROLL_FILE_CHANGE(setOf(1)),

    /**
     * A held case of a payroll run (UC-PRL-075..079, T-PRL-RUN RUN-1): one step. The accountant's answer is the `SUBMIT`, the manager's
     * release the `APPROVE`, his question a `REJECT` (the next answer is a new round); a person who made the run or reviewed it never
     * decides it (BR-PRL-052, BR-PRL-053; ADR-0017 amendment 23; registered by `V20261219000000`).
     */
    PAYROLL_HELD_CASE(setOf(1)),

    /**
     * The credit of a loan request of the solidarity association: submitted by its analyst at the reception of the signed request,
     * with its creator noted as an editor, and approved or rejected in one step by another holder of `association_credit.approve` or
     * `association_credit.approve_unlimited` by the route of the Gerencia's limit, which is the module's own check (BR-ASO-016,
     * BR-ASO-017, ADR-0017 amendment 25, T-ASOC S4; registered by `reg_v338_codes`). Never withdrawn.
     */
    ASOC_CREDIT(setOf(1)),

    /**
     * The release of an approved credit of the solidarity association: submitted by whoever files the signed pagaré, with the credit's
     * people (the quote's authors, its analyst and its approver) noted as editors; the first signature of a seat holder is the
     * `VALIDATE` step, the second signature of another person the `APPROVE` step (BR-ASO-020, ADR-0017 amendment 26, T-ASOC S4
     * stage 2; registered by `reg_v338_codes`). One round per loan, never withdrawn.
     */
    ASOC_RELEASE(setOf(2)),

    /**
     * The cancellation of a lot of discounts for HR of the solidarity association: requested by a holder of `association_lot.cancel`
     * (the submitter) and approved or rejected in one step by another holder of `association_lot.approve`, who is never the requester
     * (BR-ASO-027, ADR-0017 amendment 27, T-ASOC S5; registered by `reg_v338_codes`). One round per request, never withdrawn.
     */
    ASOC_LOT_CANCEL(setOf(1)),

    /**
     * A refund to a customer of what is owed on a credit sale: prepared by a holder of `customer_refund.prepare`, approved or rejected in
     * one step by another holder of `customer_refund.approve`, withdrawn by its preparer while pending; who confirmed a cheque counted
     * in it never approves it, which is the module's own check (BR-SAL-051, BR-SAL-053, ADR-0017 amendment 28, T-REF stage 5).
     */
    CUSTOMER_REFUND(setOf(1)),
}

/** One object under approval. */
data class Subject(
    val type: SubjectType,
    val id: UUID,
)

enum class RoundStatus { OPEN, APPROVED, REJECTED, SUPERSEDED, WITHDRAWN }

enum class StepKind { SUBMIT, EDIT, VALIDATE, APPROVE, REJECT, WITHDRAW }

/**
 * A round as the subject's answers show it: its step count (1 or 2, the database's), who submitted it and who validated it (null
 * while not done), and the step that closed it as APPROVED or REJECTED: who, when, and a rejection's reason.
 */
data class RoundSummary(
    val id: UUID,
    val number: Int,
    val status: RoundStatus,
    val stepCount: Int,
    val submittedBy: UUID?,
    val validatedBy: UUID?,
    val closedBy: UUID? = null,
    val closedAt: Instant? = null,
    val reason: String? = null,
    /** When the round was opened, that is, when it was submitted; always set. */
    val openedAt: Instant? = null,
)

data class ApprovalStep(
    val kind: StepKind,
    val actorId: UUID,
    val occurredAt: Instant,
    val reason: String?,
)

data class ApprovalRound(
    val id: UUID,
    val number: Int,
    val status: RoundStatus,
    val stepCount: Int,
    val openedAt: Instant,
    val closedAt: Instant?,
    val steps: List<ApprovalStep>,
)

/**
 * An open round at its next step, as one person sees it (slice 11a-2: the work waiting for them, UC-REP-004, and the open rounds of
 * the control centre, UC-REP-006). [next] is `VALIDATE` while a two-step round has no validation, else `APPROVE`. [barredAs] is why
 * segregation of duties (BR-APR-002) keeps the person from [next], by the very rule [Approvals.validate] and [Approvals.approve]
 * apply: the submitter, an editor, and for `APPROVE` the validator; null when the engine would take that step from them. A bar the
 * subject adds on its own (a purchase order's level, BR-PUR-001) is the subject module's to apply.
 */
data class OpenRound(
    val subject: Subject,
    val roundId: UUID,
    val stepCount: Int,
    val next: StepKind,
    val openedAt: Instant,
    val barredAs: RoundRole?,
)

/**
 * How many open rounds wait at a step ([waiting]) and how many of them one person may take ([count]). [oldest] (UC-REP-004's `oldest`,
 * UX-4) is the business date the oldest counted item has waited since, null when nothing is counted; it is no part of the count's
 * identity, so two counts compare by what they count, as they always have.
 */
data class PendingCount(
    val count: Int,
    val waiting: Int,
) {
    var oldest: LocalDate? = null
        private set

    /** This count, noting the date its oldest counted item has waited since. */
    fun since(oldest: LocalDate?): PendingCount = also { it.oldest = oldest }
}

/** The rounds of [type] at the step [next] among these: all of them, and those segregation does not bar the person from. */
fun List<OpenRound>.pending(
    type: SubjectType,
    next: StepKind,
): PendingCount {
    val at = filter { it.subject.type == type && it.next == next }
    val mine = at.filter { it.barredAs == null }
    return PendingCount(count = mine.size, waiting = at.size).since(mine.minOfOrNull { it.openedAt }?.let(::openedOn))
}

/** The business date of [openedAt], in the company's zone. */
fun openedOn(openedAt: Instant): LocalDate = openedAt.atZone(BusinessDate.ZONE).toLocalDate()

/**
 * BR-APR-008 (UX-19): why segregation of duties keeps the person from deciding a row, when it does. A courtesy for a list, which shows
 * the row marked instead of hiding it; the server still refuses the action (BR-APR-002), never this flag. [role] is the role
 * [RoundRole] names, the one the engine's own refusal carries.
 */
@Schema(description = "BR-APR-008: the role BR-APR-002 bars the session's user as on this row's open round")
data class Barred(
    val role: RoundRole,
)

/**
 * The [Barred] marks of the rows whose open rounds are [open] (from [Approvals.openAmong]): a row is marked when its round is open, the
 * session holds the permission of the step it waits at ([mayAt]: the codes of that step, so a person without them is told so by the
 * missing action, not by a bar) and segregation bars them from that step. A row whose round is not open, or is not in [open], is not.
 */
fun Map<UUID, OpenRound>.barredFor(
    roundId: UUID?,
    mayAt: (StepKind) -> Boolean,
): Barred? {
    val round = roundId?.let { this[it] } ?: return null
    return round.barredAs?.takeIf { mayAt(round.next) }?.let { Barred(it) }
}

/**
 * The approval engine (ADR-0017): the rounds of a subject and their steps, in the caller's transaction. The caller has locked
 * the subject's row first and checked its own status and the permission of the step; the engine checks the order of the steps
 * and segregation of duties (BR-APR-002), which the database checks again.
 *
 * A step refused for segregation throws `ApiException(APR_SEGREGATION_OF_DUTIES)` with `params.step` and `params.role`
 * (`SUBMITTER`, `EDITOR`, `VALIDATOR`), built by [segregationOfDuties]. A step out of order is a programming error and throws
 * [IllegalStateException].
 */
interface Approvals {
    /**
     * Opens the next round of [subject] with [actor]'s submission, closing an open one as SUPERSEDED. The round's step count is
     * the database's (ADR-0017, amendment 2), read back into the answer.
     */
    fun submit(
        subject: Subject,
        actor: UUID,
    ): RoundSummary

    /** Notes that [actor] changed the subject during the open round [roundId]: they may not validate, approve or reject it. */
    fun recordEdit(
        roundId: UUID,
        actor: UUID,
    )

    fun validate(
        roundId: UUID,
        actor: UUID,
    ): RoundSummary

    /** Closes the round as APPROVED. */
    fun approve(
        roundId: UUID,
        actor: UUID,
    ): RoundSummary

    /** Closes the round as REJECTED with [reason] (1 to 500 characters). */
    fun reject(
        roundId: UUID,
        actor: UUID,
        reason: String,
    ): RoundSummary

    /**
     * Closes the open round [roundId] as WITHDRAWN (ADR-0017, amendment 5 as extended 2026-12-07): the subject ends without a decision.
     * Only `SUPPLIER_INVOICE`, `PURCHASE_ORDER_REVISION`, `CUSTOMER_NOTE`, `SALE_NOTE`, `CUSTOMER_REFUND` and `PAYROLL` (an advance's recall, amendment 23) rounds; segregation does not apply, the subject module decides who.
     */
    fun withdraw(
        roundId: UUID,
        actor: UUID,
    ): RoundSummary

    /** The rounds [ids] as summaries; an unknown id is missing from the answer. */
    fun summaries(ids: Collection<UUID>): Map<UUID, RoundSummary>

    /** Every round of [subject], newest first, each with its steps in the order they happened. */
    fun history(subject: Subject): List<ApprovalRound>

    /**
     * The company's open rounds of [types], each at its next step with whether segregation bars [actor] from it ([OpenRound]); a
     * read, nothing locked. Ordered by subject type, opening time and id. A company holds tens of open rounds (UseCase-REP.md,
     * "Entities"): one statement through `approval_round_one_open_uq` and `approval_step_round_idx`.
     */
    fun open(
        types: Set<SubjectType>,
        actor: UUID,
    ): List<OpenRound>

    /**
     * Of the rounds [roundIds], those still open, each at its next step with the role that bars [actor] from it, by the rule [open]
     * applies (BR-APR-008: a list marks its rows). A read, nothing locked; a page of rounds, through the primary key. A round that
     * is closed, or unknown to the company, is missing.
     */
    fun openAmong(
        roundIds: Collection<UUID>,
        actor: UUID,
    ): Map<UUID, OpenRound>
}

/**
 * Who a person is in a round, the reason segregation bars them (`params.role` of `APR_SEGREGATION_OF_DUTIES`). [CONFIRMER] is a bar only a
 * subject module applies, never the engine: who confirmed a cheque counted in a customer refund never approves it (V344:Q3h).
 */
enum class RoundRole { SUBMITTER, EDITOR, VALIDATOR, CONFIRMER }

/**
 * The refusal of BR-APR-002, for a subject module that bars someone the engine does not (a purchase order's validator may not
 * reject it at authorisation, BR-PUR-002): the same code and params the engine answers.
 */
fun segregationOfDuties(
    step: StepKind,
    role: RoundRole,
): ApiException = ApiException(AprErrorCode.APR_SEGREGATION_OF_DUTIES, mapOf("step" to step.name, "role" to role.name))

/** Registry: ERROR_CODES.md, "APR". */
internal enum class AprErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-APR-002: the person submitted, edited or validated the round. */
    APR_SEGREGATION_OF_DUTIES(422),
    ;

    override val code: String get() = name
}
