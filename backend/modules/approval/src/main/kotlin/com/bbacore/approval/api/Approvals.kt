package com.bbacore.approval.api

import java.time.Instant
import java.util.UUID

/**
 * The kinds of object that go through approval (ADR-0017). A new one is added with its first use case, and with its row in the
 * database's `approval_subject_steps()`, which decides the count: [steps] only mirrors it. Two steps: a validation, then the final
 * approval. One step: the approval (or the rejection) follows the submission directly (ADR-0017, amendment of 2026-11-21).
 */
enum class SubjectType(
    val steps: Int,
) {
    SUPPLIER(2),
    STOCK_TRANSFER(1),
}

/** One object under approval. */
data class Subject(
    val type: SubjectType,
    val id: UUID,
)

enum class RoundStatus { OPEN, APPROVED, REJECTED, SUPERSEDED }

enum class StepKind { SUBMIT, EDIT, VALIDATE, APPROVE, REJECT }

/**
 * A round as the subject's answers show it: who submitted it and who validated it (null while not done), and the step that closed
 * it as APPROVED or REJECTED: who, when, and a rejection's reason.
 */
data class RoundSummary(
    val id: UUID,
    val number: Int,
    val status: RoundStatus,
    val submittedBy: UUID?,
    val validatedBy: UUID?,
    val closedBy: UUID? = null,
    val closedAt: Instant? = null,
    val reason: String? = null,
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
    val openedAt: Instant,
    val closedAt: Instant?,
    val steps: List<ApprovalStep>,
)

/**
 * The approval engine (ADR-0017): the rounds of a subject and their steps, in the caller's transaction. The caller has locked
 * the subject's row first and checked its own status and the permission of the step; the engine checks the order of the steps
 * and segregation of duties (BR-APR-002), which the database checks again.
 *
 * A step refused for segregation throws `ApiException(APR_SEGREGATION_OF_DUTIES)` with `params.step` and `params.role`
 * (`SUBMITTER`, `EDITOR`, `VALIDATOR`). A step out of order is a programming error and throws [IllegalStateException].
 */
interface Approvals {
    /** Opens the next round of [subject] with [actor]'s submission, closing an open one as SUPERSEDED. */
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

    /** The rounds [ids] as summaries; an unknown id is missing from the answer. */
    fun summaries(ids: Collection<UUID>): Map<UUID, RoundSummary>

    /** Every round of [subject], newest first, each with its steps in the order they happened. */
    fun history(subject: Subject): List<ApprovalRound>
}
