package com.bbacore.purchasing.pay

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a supplier regularisation note's plan, as `SupplierRegularisationService` runs it: its request opens a round of one
 * step, which another person with `supplier_regularisation.approve` approves (posting it) or rejects, for any amount (BR-PAY-051,
 * ADR-0017 amendment 12). A pending note does not change.
 */
@Component
internal class SupplierRegularisationApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.SUPPLIER_REGULARISATION,
                module = "purchasing",
                submitPermissions = listOf(PayPermissions.SUPPLIER_REGULARISATION_REQUEST),
                tiers =
                    listOf(
                        PlanTier(
                            upTo = null,
                            steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PayPermissions.SUPPLIER_REGULARISATION_APPROVE))),
                        ),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PAY-051"),
            ),
        )
}
