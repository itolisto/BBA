package com.bbacore.approval

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.auth.api.UserGrants
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.security.PermissionCatalog
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * UC-APR-001: the approval plans in force, as their owner modules declare them ([ApprovalPlans]). The same for every company (no
 * plan is configured per company yet) but for `inUse` (UX-29), read from the company's active profiles. Unpaged, in a fixed order:
 * by module, then subject type.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "APR")
internal class ApprovalPlanController(
    // A provider: a module's own tests run with no subject module on the classpath, and then the list is empty.
    private val plans: ApprovalPlanService,
) {
    @RequiresPermission(AprPermissions.APPROVAL_PLAN_READ)
    @GetMapping("/approval-plans")
    @Operation(operationId = "listApprovalPlans", summary = "UC-APR-001: List the approval plans in force")
    fun list(request: HttpServletRequest): ListResponse<ApprovalPlan> {
        // No parameter is accepted, not even `sort`: the order is fixed.
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it)) }
        return ListResponse.ofAll(plans.inForce())
    }
}

/**
 * UC-APR-001 (UX-29): a plan is in use when an active profile of the company grants one of its `submitPermissions`: nothing records
 * which modules a company uses, and a company none of whose profiles can open a round of a subject does not run that plan.
 */
@Service
internal class ApprovalPlanService(
    // A provider: a module's own tests run with no subject module on the classpath, and then the list is empty.
    private val declarations: ObjectProvider<ApprovalPlans>,
    private val grants: UserGrants,
) {
    @Transactional(readOnly = true)
    fun inForce(): List<ApprovalPlan> {
        val plans = declarations.orderedStream().toList().flatMap { it.plans() }
        val granted = grants.grantedByActiveProfiles(plans.flatMap { it.submitPermissions })
        return plans
            .map { plan -> plan.copy(inUse = plan.submitPermissions.any { it in granted }) }
            .sortedWith(compareBy({ it.module }, { it.subjectType.name }))
    }
}

/** Registry: PERMISSIONS.md, "APR". */
internal enum class AprPermission(
    override val code: String,
) : PermissionCode {
    APPROVAL_PLAN_READ(AprPermissions.APPROVAL_PLAN_READ),
}

internal object AprPermissions {
    const val APPROVAL_PLAN_READ = "approval_plan.read"
}

@Component
internal class AprPermissionCatalog : PermissionCatalog {
    override val permissions = AprPermission.entries
}
