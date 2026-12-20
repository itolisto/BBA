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
 * UC-APR-001: a loan credit's plan, as `AssociationCreditService` runs it (ADR-0017 amendment 25, BR-ASO-017): the reception of the
 * signed request with a favourable analysis opens a round of one step, submitted by a holder of `association_loan.analyze`, with the
 * request's creator noted as its editor; another person approves or rejects it, for any amount. The route of the Gerencia's limit
 * (`association_credit.approve` up to it, `association_credit.approve_unlimited` above it) is the module's own check, as a purchase
 * order's level is purchasing's, so the plan is one tier whose step names `association_credit.approve`. A rejected credit ends the loan.
 */
@Component
internal class AssociationCreditApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.ASOC_CREDIT,
                module = "association",
                submitPermissions = listOf(AsoPermissions.LOAN_ANALYZE),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(AsoPermissions.CREDIT_APPROVE)))),
                    ),
                segregation =
                    listOf(
                        SegregationBar.SUBMITTER_NOT_APPROVE,
                        SegregationBar.EDITOR_NOT_APPROVE,
                        SegregationBar.SUBMITTER_NOT_REJECT,
                        SegregationBar.EDITOR_NOT_REJECT,
                    ),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-ASO-016", "BR-ASO-017"),
            ),
        )
}
