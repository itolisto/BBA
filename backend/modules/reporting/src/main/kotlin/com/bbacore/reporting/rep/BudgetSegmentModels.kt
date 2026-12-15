package com.bbacore.reporting.rep

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID

// The budget's segments, V270 T-BUD B2 (UC-REP-031..039; BR-REP-030..032).

/** BR-REP-030: what a segment is. `INICIAL` names cells the version in force does not carry; `AJUSTE` raises or lowers cells it does. */
internal enum class SegmentKind { INICIAL, AJUSTE }

/** BR-REP-030, BR-REP-031: a segment's states. */
internal enum class SegmentStatus { BORRADOR, EN_APROBACION, APROBADA, DESCARTADA }

/** A `budget_segment` row as the service reads it. */
internal data class BudgetSegmentRow(
    val id: UUID,
    val year: Int,
    val number: Int,
    val kind: SegmentKind,
    val status: SegmentStatus,
    val scope: String,
    val basedOnId: UUID?,
    val currentRoundId: UUID?,
    val mergedVersionId: UUID?,
    val createdBy: UUID,
    val createdAt: Instant,
    val version: Long,
)

/** A `budget_segment_line` row: a cell with the amounts in force when it was saved and the amounts sent. */
internal data class BudgetSegmentLineRow(
    val id: UUID,
    val account: BudgetLineAccount,
    val costCenter: BudgetDimensionRef?,
    val businessLine: BudgetDimensionRef?,
    val before: BudgetAmounts,
    val amounts: BudgetAmounts,
) {
    val cell: BudgetCell get() = BudgetCell(account.id, costCenter?.id, businessLine?.id)
}

@Schema(description = "UC-REP-032: one segment of the year")
internal data class BudgetSegmentItem(
    val id: UUID,
    val year: Int,
    val number: Int,
    val kind: SegmentKind,
    val status: SegmentStatus,
    val scope: String,
    val createdBy: BudgetPersonRef,
    val createdAt: Instant,
    @field:Schema(description = "How many cells it names") val lineCount: Int,
    val version: Long,
)

@Schema(description = "UC-REP-032: a year's segments, by number descending")
internal data class BudgetSegmentListResponse(
    val year: Int,
    val items: List<BudgetSegmentItem>,
)

@Schema(description = "UC-REP-033: one cell of a segment, what was in force when it was saved and what it sends")
internal data class BudgetSegmentLineResponse(
    val id: UUID,
    val account: BudgetLineAccount,
    @field:Schema(description = "Null is \"Sin asignar\"") val costCenter: BudgetDimensionRef?,
    @field:Schema(description = "Null is \"Sin asignar\"") val businessLine: BudgetDimensionRef?,
    @field:Schema(description = "The amounts in force when the line was saved (zeros for a new cell)") val before: BudgetLineAmounts,
    @field:Schema(description = "The amounts the segment sends") val after: BudgetLineAmounts,
)

@Schema(description = "UC-REP-033: a segment")
internal data class BudgetSegmentResponse(
    val id: UUID,
    val year: Int,
    val number: Int,
    val kind: SegmentKind,
    val status: SegmentStatus,
    val scope: String,
    @field:Schema(description = "The version in force when the segment was created") val basedOn: BudgetVersionRef?,
    @field:Schema(description = "The version its approval made, for APROBADA") val mergedVersion: BudgetVersionRef?,
    val createdBy: BudgetPersonRef,
    val createdAt: Instant,
    @field:Schema(description = "Whoever saved it: none of them approves or rejects it (BR-REP-031)") val editors: List<BudgetPersonRef>,
    @field:ArraySchema(schema = Schema(description = "A month of the year whose period is closed, 1 to 12"))
    val closedMonths: List<Int>,
    val lines: List<BudgetSegmentLineResponse>,
    val rounds: List<BudgetRoundResponse>,
    @field:Schema(description = "The parameters of the simulation that made the cells, kept for the record (BR-REP-035)")
    val simulation: JsonNode?,
    val version: Long,
)

@Schema(description = "UC-REP-034: create a segment")
internal data class CreateBudgetSegmentRequest(
    @field:Schema(description = "From the current fiscal year -3 to +5", example = "2027") val year: Int,
    val kind: SegmentKind,
    @field:Schema(description = "What the segment covers, 1 to 300 characters", example = "Línea Seguridad: gastos de operación") val scope:
        String,
)

@Schema(description = "UC-REP-031: one business line and the users who manage it")
internal data class BudgetLineManagerResponse(
    val businessLine: BudgetDimensionRef,
    val managers: List<BudgetPersonRef>,
)

@Schema(description = "UC-REP-031: every business line with its managers")
internal data class BudgetLineManagersResponse(
    val items: List<BudgetLineManagerResponse>,
)

@Schema(description = "UC-REP-031: the whole set of managers of one business line")
internal data class BudgetLineManagersRequest(
    val businessLineId: UUID,
    @field:ArraySchema(arraySchema = Schema(description = "Active users of the company; empty removes every manager of the line"))
    val userIds: List<UUID>,
)

/**
 * UC-APR-001: a budget segment's plan (ADR-0017 amendment 19): an editor's submission opens a round of one step, which a holder of
 * `budget.approve` who is none of the segment's editors approves or rejects (BR-REP-031; the submission records every editor with
 * `recordEdit`).
 */
@Component
internal class BudgetSegmentApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.BUDGET_SEGMENT,
                module = "reporting",
                submitPermissions = listOf(RepPermissions.BUDGET_SEGMENT_PREPARE, RepPermissions.BUDGET_PREPARE),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(RepPermissions.BUDGET_APPROVE)))),
                    ),
                segregation =
                    listOf(
                        SegregationBar.SUBMITTER_NOT_APPROVE,
                        SegregationBar.EDITOR_NOT_APPROVE,
                        SegregationBar.SUBMITTER_NOT_REJECT,
                        SegregationBar.EDITOR_NOT_REJECT,
                    ),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-REP-031"),
            ),
        )
}
