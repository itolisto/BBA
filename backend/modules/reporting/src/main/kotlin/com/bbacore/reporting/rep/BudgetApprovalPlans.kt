package com.bbacore.reporting.rep

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import com.bbacore.reporting.fin.RepPermissions
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a budget version's plan, as `BudgetService` runs it (ADR-0017, amendment 7): its creator's submission with
 * `budget.prepare` opens a round of one step, which another person with `budget.approve` approves or rejects (BR-REP-016). A version
 * in approval does not change (BR-REP-015), so no edit bar arises.
 */
@Component
internal class BudgetApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.BUDGET,
                module = "reporting",
                submitPermissions = listOf(RepPermissions.BUDGET_PREPARE),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(RepPermissions.BUDGET_APPROVE)))),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-REP-016"),
            ),
        )
}
