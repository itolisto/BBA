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
 * UC-APR-001: a payroll run's plan, as `PayrollRunService` runs it: its submission opens a round of one step, which a holder of
 * `payroll.approve` other than its preparer and its period's validator approves (posting its entry) or rejects, for any amount
 * (BR-PRL-030, ADR-0017 amendment 12). The validator's bar is the subject's own (`PRL_APPROVER_IS_VALIDATOR`): the submission notes
 * the preparer and the validator as editors of the round, which the engine bars.
 */
@Component
internal class PayrollApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.PAYROLL,
                module = "payroll",
                submitPermissions = listOf(PrlPermissions.PREPARE),
                tiers = listOf(PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PrlPermissions.APPROVE))))),
                segregation =
                    listOf(
                        SegregationBar.SUBMITTER_NOT_APPROVE,
                        SegregationBar.EDITOR_NOT_APPROVE,
                        SegregationBar.SUBMITTER_NOT_REJECT,
                        SegregationBar.EDITOR_NOT_REJECT,
                    ),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PRL-030"),
            ),
        )
}
