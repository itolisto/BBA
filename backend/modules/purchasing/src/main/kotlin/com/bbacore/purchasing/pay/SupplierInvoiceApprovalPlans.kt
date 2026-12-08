package com.bbacore.purchasing.pay

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import com.bbacore.purchasing.pur.PurPermissions
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a waiting supplier invoice's plan (slice 12c, BR-PAY-021, BR-PAY-022), as `SupplierInvoiceService` runs it: recording an
 * invoice that bills above its order, or comparing a rejected one with it again (UC-PAY-014), opens a round of one step, which a
 * person with `supplier_invoice.approve` approves (posting it, UC-PAY-012) or rejects (UC-PAY-013), for any amount. The bar is on the
 * invoice's recorder, whoever submitted the round: the plan shows it as the submitter's, which it is for the first round.
 */
@Component
internal class SupplierInvoiceApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.SUPPLIER_INVOICE,
                module = "purchasing",
                submitPermissions = listOf(PurPermissions.SUPPLIER_INVOICE_POST),
                tiers =
                    listOf(
                        PlanTier(
                            upTo = null,
                            steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PurPermissions.SUPPLIER_INVOICE_APPROVE))),
                        ),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PAY-021", "BR-PAY-022"),
            ),
        )
}
