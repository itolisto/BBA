package com.bbacore.purchasing.imp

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
 * UC-APR-001: an import file's close plan, as `ImportCloseService` runs it: the request opens a round of one step, which another
 * holder of `import_file.approve` approves (closing the file) or rejects (back to open), for any amount (BR-PUR-019, ADR-0017
 * amendment 14).
 */
@Component
internal class ImportCloseApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.IMPORT_CLOSE,
                module = "purchasing",
                submitPermissions = listOf(PurPermissions.IMPORT_FILE_CLOSE),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PurPermissions.IMPORT_FILE_APPROVE)))),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PUR-019"),
            ),
        )
}
