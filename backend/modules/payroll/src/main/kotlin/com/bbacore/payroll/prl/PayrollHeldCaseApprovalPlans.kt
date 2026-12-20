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
 * UC-APR-001: a held case's plan (UC-PRL-077..079, BR-PRL-052, ADR-0017 amendment 23): the accountant's answer (a holder of `payroll.review`)
 * opens a round of one step, which the manager (`payroll.approve`) approves, releasing the case, or rejects, asking the accountant again
 * (the next answer is a new round). The makers of the run and its reviewer are noted as the round's editors (BR-PRL-053), so the engine's
 * own bars keep them from the release.
 */
@Component
internal class PayrollHeldCaseApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.PAYROLL_HELD_CASE,
                module = "payroll",
                submitPermissions = listOf(PrlPermissions.REVIEW),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PrlPermissions.APPROVE)))),
                    ),
                segregation =
                    listOf(
                        SegregationBar.SUBMITTER_NOT_APPROVE,
                        SegregationBar.EDITOR_NOT_APPROVE,
                        SegregationBar.SUBMITTER_NOT_REJECT,
                        SegregationBar.EDITOR_NOT_REJECT,
                    ),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PRL-052", "BR-PRL-053"),
            ),
        )
}
