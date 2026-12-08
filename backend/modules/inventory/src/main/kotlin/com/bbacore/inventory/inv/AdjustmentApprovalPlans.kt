package com.bbacore.inventory.inv

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a stock adjustment's plan, as `StockAdjustmentService` runs it (ADR-0017 amendment 8): its request opens a round of one
 * step, which another person with `stock_adjustment.approve` approves or rejects, whatever its value (BR-INV-030). A pending
 * adjustment does not change; it has no withdrawal.
 */
@Component
internal class AdjustmentApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.STOCK_ADJUSTMENT,
                module = "inventory",
                submitPermissions = listOf(InvPermissions.STOCK_ADJUSTMENT_CREATE),
                tiers =
                    listOf(
                        PlanTier(
                            upTo = null,
                            steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(InvPermissions.STOCK_ADJUSTMENT_APPROVE))),
                        ),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-INV-030"),
            ),
        )
}
