package com.bbacore.purchasing.pur

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a purchase order's plan, as `PurchaseOrderService` runs it: three tiers of its total, IVA included (BR-PUR-001), with
 * the bounds the database's `approval_level` uses ([LEVEL_1_LIMIT], [LEVEL_2_LIMIT]). Level 1: the review approves it. Levels 2 and
 * 3: the review validates it and the authorisation approves it, level 3 with `purchase_order.approve_unlimited` as well. A pending
 * order does not change, so no editor; its reviewer may not reject it at authorisation (BR-PUR-002), a bar of purchasing's own.
 * `ApprovalPlanApiTest` (TC-APR-001-05) compares the tiers with the database.
 */
@Component
internal class PurchaseOrderApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> {
        val review = PlanStep(PlanStepKind.VALIDATE, listOf(PurPermissions.PURCHASE_ORDER_REVIEW))
        return listOf(
            ApprovalPlan(
                subjectType = SubjectType.PURCHASE_ORDER,
                module = "purchasing",
                submitPermissions = listOf(PurPermissions.PURCHASE_ORDER_CREATE),
                tiers =
                    listOf(
                        PlanTier(LEVEL_1_LIMIT, listOf(PlanStep(PlanStepKind.APPROVE, listOf(PurPermissions.PURCHASE_ORDER_REVIEW)))),
                        PlanTier(
                            LEVEL_2_LIMIT,
                            listOf(review, PlanStep(PlanStepKind.APPROVE, listOf(PurPermissions.PURCHASE_ORDER_APPROVE))),
                        ),
                        PlanTier(
                            null,
                            listOf(
                                review,
                                PlanStep(
                                    PlanStepKind.APPROVE,
                                    listOf(PurPermissions.PURCHASE_ORDER_APPROVE, PurPermissions.PURCHASE_ORDER_APPROVE_UNLIMITED),
                                ),
                            ),
                        ),
                    ),
                segregation =
                    listOf(
                        SegregationBar.SUBMITTER_NOT_VALIDATE,
                        SegregationBar.SUBMITTER_NOT_APPROVE,
                        SegregationBar.VALIDATOR_NOT_APPROVE,
                        SegregationBar.SUBMITTER_NOT_REJECT,
                        SegregationBar.VALIDATOR_NOT_REJECT_AT_APPROVAL,
                    ),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PUR-001", "BR-PUR-002"),
            ),
        )
    }
}
