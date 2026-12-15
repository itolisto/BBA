package com.bbacore.payroll.prl

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a pay change's plan, as `PayChangeService` runs it: the proposal opens a round of one step, which another holder of
 * `payroll_change.approve` approves or rejects, for any amount; a change is never withdrawn (BR-PRL-042, ADR-0017 amendment 20).
 */
@Component
internal class PayrollChangeApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.PAYROLL_CHANGE,
                module = "payroll",
                submitPermissions = listOf(PrlPermissions.EMPLOYEE),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PrlPermissions.CHANGE_APPROVE)))),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PRL-042"),
            ),
        )
}
