package com.bbacore.inventory.inv

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a stock transfer's plan, as `TransferService` runs it: its request opens a round of one step, which another person
 * with `stock_transfer.approve` authorises or rejects, for any quantity (BR-INV-005). A pending transfer does not change.
 */
@Component
internal class TransferApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.STOCK_TRANSFER,
                module = "inventory",
                submitPermissions = listOf(InvPermissions.STOCK_TRANSFER_CREATE),
                tiers =
                    listOf(
                        PlanTier(
                            upTo = null,
                            steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(InvPermissions.STOCK_TRANSFER_APPROVE))),
                        ),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-INV-005"),
            ),
        )
}
