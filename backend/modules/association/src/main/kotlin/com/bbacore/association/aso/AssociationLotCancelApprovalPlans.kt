package com.bbacore.association.aso

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: the plan of a lot's cancellation (ADR-0017 amendment 27, BR-ASO-027): a holder of `association_lot.cancel` submits the
 * request, and one other holder of `association_lot.approve` approves or rejects it in one step, for any lot. The submitter neither
 * approves nor rejects it, the administrator included (BR-APR-002, BR-APR-007); the lot's guard in the database says it again.
 */
@Component
internal class AssociationLotCancelApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.ASOC_LOT_CANCEL,
                module = "association",
                submitPermissions = listOf(AsoPermissions.LOT_CANCEL),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(AsoPermissions.LOT_APPROVE)))),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-ASO-027"),
            ),
        )
}
