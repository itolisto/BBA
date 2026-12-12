package com.bbacore.sales.sal

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.SubjectType
import org.springframework.stereotype.Component

/**
 * UC-APR-001: a sale note's plan, as `SaleNoteService` runs it: its request opens a round of one step, which another holder of
 * `sale_note.authorize` approves (authorising and posting it) or rejects, for any amount; the requester may withdraw it while it
 * waits (BR-SAL-002, ADR-0017 amendment 5 as extended). A pending note does not change.
 */
@Component
internal class SaleNoteApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.SALE_NOTE,
                module = "sales",
                submitPermissions = listOf(SalPermissions.SALE_NOTE_CREATE),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(SalPermissions.SALE_NOTE_AUTHORIZE)))),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-SAL-002"),
            ),
        )
}
