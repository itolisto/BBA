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
 * UC-APR-001: a file change's plan, as `FileChangeService` runs it: the proposal opens a round of one step, which another holder of
 * `payroll_change.approve` approves or rejects (returns, or closes), for any change; a request returned for correction is sent again on
 * a new round, and none is withdrawn (BR-PRL-077, BR-PRL-078, ADR-0017 amendment 24).
 */
@Component
internal class PayrollFileChangeApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.PAYROLL_FILE_CHANGE,
                module = "payroll",
                submitPermissions = listOf(PrlPermissions.EMPLOYEE),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PrlPermissions.CHANGE_APPROVE)))),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PRL-077", "BR-PRL-078"),
            ),
        )
}
