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
 * UC-APR-001: an expense report's plan, as `ExpenseReportService` runs it: its submission opens a round of one step, which another
 * person with `expense_report.approve` approves (posting it and settling its employee advance) or rejects, for any amount
 * (BR-PAY-047, ADR-0017 amendment, slice 14c-2). A pending report does not change.
 */
@Component
internal class ExpenseReportApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.EXPENSE_REPORT,
                module = "purchasing",
                submitPermissions = listOf(PayPermissions.EXPENSE_REPORT_CREATE),
                tiers =
                    listOf(
                        PlanTier(
                            upTo = null,
                            steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PayPermissions.EXPENSE_REPORT_APPROVE))),
                        ),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PAY-047"),
            ),
        )
}
