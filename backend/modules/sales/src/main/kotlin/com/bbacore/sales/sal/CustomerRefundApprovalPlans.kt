package com.bbacore.sales.sal

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a customer refund's plan, as `CustomerRefundService` runs it: its preparation opens a round of one step, which another holder
 * of `customer_refund.approve` approves (posting it) or rejects, for any amount; the preparer may withdraw it while it waits (BR-SAL-051).
 * That whoever confirmed a cheque counted in it never approves it (BR-SAL-053) is the service's own check, and the database's.
 */
@Component
internal class CustomerRefundApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.CUSTOMER_REFUND,
                module = "sales",
                submitPermissions = listOf(SalPermissions.CUSTOMER_REFUND_PREPARE),
                tiers =
                    listOf(
                        PlanTier(
                            upTo = null,
                            steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(SalPermissions.CUSTOMER_REFUND_APPROVE))),
                        ),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-SAL-051", "BR-SAL-053"),
            ),
        )
}
