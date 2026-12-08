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
 * the bounds the database's `approval_level` uses ([LEVEL_1_LIMIT], [LEVEL_2_LIMIT]). Since R3 (slice 12c, ADR-0017 amendment 5) a
 * round of levels 1 and 2 has one step: the review approves level 1, `purchase_order.approve` approves level 2; level 3 has two, the
 * review validating and the authorisation, with `purchase_order.approve_unlimited` as well, approving. A round opened before R3 keeps
 * its two steps, which the plan no longer shows. A pending order does not change, so no editor; its reviewer may not reject it at
 * authorisation (BR-PUR-002), a bar of purchasing's own. `ApprovalPlanApiTest` (TC-APR-001-05) compares the tiers with the database.
 * An approved order's revision runs the same tiers by its revised total ([revisionPlan], UC-PUR-011..015, BR-PUR-010).
 */
@Component
internal class PurchaseOrderApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.PURCHASE_ORDER,
                module = "purchasing",
                submitPermissions = listOf(PurPermissions.PURCHASE_ORDER_CREATE),
                tiers = tiers(),
                segregation = BARS,
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PUR-001", "BR-PUR-002"),
            ),
            revisionPlan(),
        )

    /** The revision of an approved order (UC-PUR-011..015): proposed by `purchase_order.create`, the order's tiers by its new total. */
    private fun revisionPlan() =
        ApprovalPlan(
            subjectType = SubjectType.PURCHASE_ORDER_REVISION,
            module = "purchasing",
            submitPermissions = listOf(PurPermissions.PURCHASE_ORDER_CREATE),
            tiers = tiers(),
            segregation = BARS,
            rules = listOf("BR-APR-001", "BR-APR-002", "BR-PUR-001", "BR-PUR-002", "BR-PUR-010"),
        )

    private fun tiers(): List<PlanTier> {
        val review = PlanStep(PlanStepKind.VALIDATE, listOf(PurPermissions.PURCHASE_ORDER_REVIEW))
        return listOf(
            PlanTier(LEVEL_1_LIMIT, listOf(PlanStep(PlanStepKind.APPROVE, listOf(PurPermissions.PURCHASE_ORDER_REVIEW)))),
            PlanTier(LEVEL_2_LIMIT, listOf(PlanStep(PlanStepKind.APPROVE, listOf(PurPermissions.PURCHASE_ORDER_APPROVE)))),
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
        )
    }

    private companion object {
        val BARS =
            listOf(
                SegregationBar.SUBMITTER_NOT_VALIDATE,
                SegregationBar.SUBMITTER_NOT_APPROVE,
                SegregationBar.VALIDATOR_NOT_APPROVE,
                SegregationBar.SUBMITTER_NOT_REJECT,
                SegregationBar.VALIDATOR_NOT_REJECT_AT_APPROVAL,
            )
    }
}
