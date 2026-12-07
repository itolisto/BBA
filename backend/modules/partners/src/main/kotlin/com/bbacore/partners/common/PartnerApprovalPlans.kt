package com.bbacore.partners.common

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import com.bbacore.partners.cli.CliPermissions
import com.bbacore.partners.sup.SupPermissions
import org.springframework.stereotype.Component

/**
 * UC-APR-001: the plans of a supplier and a customer, as `SupplierService` and `CustomerService` run them. A round opens on the
 * creation, on a sensitive change and on the reactivation of a blocked one (BR-SUP-001, BR-SUP-005, BR-CLI-001); a change during the
 * round records its editor, whom BR-APR-002 bars like the submitter. Validation, then approval, for any amount; each step rejects
 * with its own permission (UC-SUP-007, UC-CLI-007).
 */
@Component
internal class PartnerApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            plan(
                SubjectType.SUPPLIER,
                listOf(SupPermissions.SUPPLIER_CREATE, SupPermissions.SUPPLIER_UPDATE, SupPermissions.SUPPLIER_BLOCK),
                SupPermissions.SUPPLIER_REVIEW,
                SupPermissions.SUPPLIER_APPROVE,
                listOf("BR-APR-001", "BR-APR-002", "BR-SUP-001", "BR-SUP-005"),
            ),
            plan(
                SubjectType.CUSTOMER,
                listOf(CliPermissions.CUSTOMER_CREATE, CliPermissions.CUSTOMER_UPDATE, CliPermissions.CUSTOMER_BLOCK),
                CliPermissions.CUSTOMER_REVIEW,
                CliPermissions.CUSTOMER_APPROVE,
                listOf("BR-APR-001", "BR-APR-002", "BR-CLI-001"),
            ),
        )

    private fun plan(
        type: SubjectType,
        submit: List<String>,
        review: String,
        approve: String,
        rules: List<String>,
    ) = ApprovalPlan(
        subjectType = type,
        module = "partners",
        submitPermissions = submit,
        tiers =
            listOf(
                PlanTier(
                    upTo = null,
                    steps = listOf(PlanStep(PlanStepKind.VALIDATE, listOf(review)), PlanStep(PlanStepKind.APPROVE, listOf(approve))),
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
        rules = rules,
    )
}
