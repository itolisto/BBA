package com.bbacore.association.aso

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a loan's release plan, as `AssociationReleaseService` runs it (ADR-0017 amendment 26, BR-ASO-020): filing the signed
 * pagaré opens a round of two steps, submitted by a holder of `association_loan.create` with the credit's people noted as editors;
 * two different people then sign it, the first as the `VALIDATE` step and the second as the `APPROVE` step, for any amount.
 * `PlanStep.permissions` means all-of (the plans screen joins the codes with "+") and the engine never reads it, while what the
 * module enforces is any one of the three seat codes (`ASO_SEAT_AMBIGUOUS`, `ASO_SEAT_ALREADY_SIGNED`, BR-ASO-020): neither one code
 * per step nor the three together would say so, so the steps carry none and the subject's text on the plans screen names the seats.
 */
@Component
internal class AssociationReleaseApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.ASOC_RELEASE,
                module = "association",
                submitPermissions = listOf(AsoPermissions.LOAN_CREATE),
                tiers =
                    listOf(
                        PlanTier(
                            upTo = null,
                            steps =
                                listOf(
                                    PlanStep(PlanStepKind.VALIDATE, emptyList()),
                                    PlanStep(PlanStepKind.APPROVE, emptyList()),
                                ),
                        ),
                    ),
                segregation =
                    listOf(
                        SegregationBar.SUBMITTER_NOT_VALIDATE,
                        SegregationBar.EDITOR_NOT_VALIDATE,
                        SegregationBar.SUBMITTER_NOT_APPROVE,
                        SegregationBar.EDITOR_NOT_APPROVE,
                        SegregationBar.VALIDATOR_NOT_APPROVE,
                        SegregationBar.SUBMITTER_NOT_REJECT,
                        SegregationBar.EDITOR_NOT_REJECT,
                    ),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-ASO-019", "BR-ASO-020"),
            ),
        )
}
