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
 * UC-APR-001: a supplier payment's plan, as `SupplierPaymentService` runs it: its preparation opens a round of one step, which
 * another person with `payment.approve` approves (posting it) or rejects, for any amount (BR-PAY-017). A pending payment does not
 * change.
 */
@Component
internal class PaymentApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.PAYMENT,
                module = "purchasing",
                submitPermissions = listOf(PayPermissions.PAYMENT_PREPARE),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PayPermissions.PAYMENT_APPROVE)))),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PAY-017"),
            ),
        )
}
