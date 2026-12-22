package com.bbacore.approval.api

/**
 * UC-APR-001: the approval plans the engine runs, each declared by the module that owns its subject type (`partners`, `inventory`,
 * `purchasing`), next to the code that applies it. The engine keeps no plan of its own: a round's step count is the database's
 * (ADR-0017, amendment 2), the permissions are each endpoint's, and the bars are BR-APR-002's plus the ones a subject adds. A new
 * subject type adds its declaration with its first use case; `app`'s `ApprovalPlanRegistryTest` fails while one is missing or its
 * tiers' step counts differ from [SubjectType.stepCounts].
 */
interface ApprovalPlans {
    fun plans(): List<ApprovalPlan>
}

/**
 * One subject type's plan: who opens a round ([submitPermissions], any one of them), the steps of each amount tier, the bars of
 * segregation, and the rules it rests on. Codes only; the web writes the texts.
 */
data class ApprovalPlan(
    val subjectType: SubjectType,
    /** The owner module's name, as `backend/CLAUDE.md`'s table spells it: the list's first key. */
    val module: String,
    val submitPermissions: List<String>,
    /** By [PlanTier.upTo] ascending, the last one unbounded; a plan with no amount has one unbounded tier. */
    val tiers: List<PlanTier>,
    val segregation: List<SegregationBar>,
    val rules: List<String>,
    /**
     * Set by `GET /approval-plans` (UC-APR-001, UX-29), never by the declaring module (which leaves the default): whether an active
     * profile of the company grants one of [submitPermissions], so the company can open a round of this subject.
     */
    val inUse: Boolean = true,
)

/** The steps of one amount tier: a subject whose amount, in cents, is at most [upTo] (no bound when null) takes them in order. */
data class PlanTier(
    val upTo: Long?,
    val steps: List<PlanStep>,
)

/** One step after the submission: its kind, and the permissions a person needs, all of them. A step's rejection needs the same. */
data class PlanStep(
    val kind: PlanStepKind,
    val permissions: List<String>,
)

/** A validation (the first of two steps) or the approval that closes the round; in a one-step round the approval follows the submission. */
enum class PlanStepKind { VALIDATE, APPROVE }

/**
 * Who segregation of duties bars from what. The engine's bars are BR-APR-002's; [VALIDATOR_NOT_REJECT_AT_APPROVAL] is a purchase
 * order's own (BR-PUR-002), raised by `purchasing`. A plan lists only the bars that can arise in it: an edit during a round exists
 * only where the subject can change while under approval.
 */
enum class SegregationBar {
    SUBMITTER_NOT_VALIDATE,
    EDITOR_NOT_VALIDATE,
    SUBMITTER_NOT_APPROVE,
    EDITOR_NOT_APPROVE,
    VALIDATOR_NOT_APPROVE,
    SUBMITTER_NOT_REJECT,
    EDITOR_NOT_REJECT,
    VALIDATOR_NOT_REJECT_AT_APPROVAL,
}
