package com.bbacore.partners.cli

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a store-credit matrix version's plan, as `StoreCreditMatrixService` runs it (ADR-0017, the amendment of T-AR): its
 * creator's submission with `store_credit_matrix.prepare` opens a round of one step, which another person with
 * `store_credit_matrix.approve` approves or rejects (BR-CLI-020, BR-APR-002). A version in approval does not change, so no edit bar
 * arises.
 */
@Component
internal class StoreCreditMatrixApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.STORE_CREDIT_MATRIX,
                module = "partners",
                submitPermissions = listOf(CliPermissions.STORE_CREDIT_MATRIX_PREPARE),
                tiers =
                    listOf(
                        PlanTier(
                            upTo = null,
                            steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(CliPermissions.STORE_CREDIT_MATRIX_APPROVE))),
                        ),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-CLI-020"),
            ),
        )
}
