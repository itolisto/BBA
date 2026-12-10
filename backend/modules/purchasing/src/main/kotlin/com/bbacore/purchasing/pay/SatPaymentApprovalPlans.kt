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
 * UC-APR-001: a payment to SAT's plan, as `SatPaymentService` runs it: its preparation opens a round of one step, which another
 * person with `payment.approve` approves (posting it) or rejects, for any amount (BR-PAY-027, ADR-0017 amendment 11). A pending
 * payment to SAT does not change.
 */
@Component
internal class SatPaymentApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.SAT_PAYMENT,
                module = "purchasing",
                submitPermissions = listOf(PayPermissions.PAYMENT_PREPARE),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PayPermissions.PAYMENT_APPROVE)))),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PAY-027"),
            ),
        )
}
