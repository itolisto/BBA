package com.bbacore.payroll.prl

import com.bbacore.audit.api.NamedPerson
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** UC-PRL-116: one revision a request left behind (BR-PRL-078). */
internal data class FileChangeRevision(
    val revision: Int,
    @field:Schema(
        description = "What that revision asked and how it ended: before, after, support, status, decisionNote, decidedBy, roundId",
    )
    val snapshot: Map<String, Any?>,
    @field:Schema(description = "The note that returned it, when it was returned")
    val note: String?,
    val recordedBy: UUID,
    val recordedAt: Instant,
)

/** UC-PRL-116: a step of an approval round of the request. */
internal data class FileChangeStep(
    val kind: String,
    @field:Schema(description = "Who took the step, named (BR-AUD-005)")
    val actor: NamedPerson,
    val occurredAt: Instant,
    val reason: String?,
)

/** UC-PRL-116: a round of the request, as the approval engine keeps it. */
internal data class FileChangeRound(
    val id: UUID,
    val number: Int,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED", "SUPERSEDED", "WITHDRAWN"])
    val status: String,
    val openedAt: Instant,
    val closedAt: Instant?,
    val steps: List<FileChangeStep>,
)

/** UC-PRL-112..119: a file-change request as every endpoint answers it. */
internal data class FileChangeResponse(
    val id: UUID,
    @field:Schema(description = "`FI-YYYY-NNNNNN`")
    val number: String,
    val employeeId: UUID,
    val employeeCode: String,
    val scope: FileChangeScope,
    @field:Schema(
        description =
            "The values the proposer saw, only the fields that change, by JSON name; a bank account number is masked to a reader " +
                "without the right to see it",
    )
    val before: Map<String, Any?>,
    @field:Schema(description = "The values asked, the same fields as `before`")
    val after: Map<String, Any?>,
    @field:Schema(description = "3 to 160 characters; null for a `LIBRO` request or a draft with none")
    val support: String?,
    val status: FileChangeStatus,
    @field:Schema(description = "The request's current round; null while a draft")
    val roundId: UUID?,
    @field:Schema(description = "1, and one more each time a draft is sent or a returned request is corrected and sent")
    val revision: Int,
    @field:Schema(description = "The note of a return or a close, or the optional comment of an authorisation")
    val decisionNote: String?,
    val proposedBy: UUID,
    @field:Schema(description = "Who proposed it, named (BR-AUD-005); `proposedBy` is the same user's id")
    val proposer: NamedPerson,
    val proposedAt: Instant,
    val decidedBy: UUID?,
    @field:Schema(description = "Who decided it, named (BR-AUD-005); null while undecided")
    val decider: NamedPerson?,
    val decidedAt: Instant?,
    @field:Schema(description = "An authorised `PAGO` request that wrote bank details: whether they are verified; null otherwise")
    val bankVerified: Boolean?,
    @field:Schema(description = "Oldest first; empty in a list")
    val revisions: List<FileChangeRevision>,
    @field:Schema(description = "The approval engine's rounds, newest first; empty in a list")
    val rounds: List<FileChangeRound>,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

internal data class FileChangeListResponse(
    val items: List<FileChangeResponse>,
    val page: PageInfo,
)

/** UC-PRL-112's body, for the OpenAPI document. */
internal data class FileChangeRequest(
    val scope: FileChangeScope,
    @field:Schema(description = "The values in force the proposer saw, by JSON name, for the fields to change")
    val before: Map<String, Any?>,
    @field:Schema(description = "The values asked, the same fields as `before`; `null` clears an optional field")
    val after: Map<String, Any?>,
    @field:Schema(description = "3 to 160 characters; required but for `LIBRO` and a draft")
    val support: String?,
    @field:Schema(description = "True saves a draft: no round, no run lock, no support needed; false when absent")
    val draft: Boolean?,
)

/** UC-PRL-113's body: UC-PRL-112's without the scope. */
internal data class FileChangeUpdateRequest(
    val before: Map<String, Any?>,
    val after: Map<String, Any?>,
    val support: String?,
    @field:Schema(description = "True keeps a `BORRADOR` request a draft; refused on a returned one")
    val draft: Boolean?,
)

/** UC-PRL-117's optional body. */
internal data class FileChangeApproval(
    @field:Schema(description = "An optional comment, up to 300 characters")
    val note: String?,
)

/** UC-PRL-118 and UC-PRL-119's body. */
internal data class FileChangeNote(
    @field:Schema(description = "Required, up to 300 characters; not a stock phrase (BR-PRL-079)")
    val note: String,
)
