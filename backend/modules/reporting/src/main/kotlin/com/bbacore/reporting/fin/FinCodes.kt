package com.bbacore.reporting.fin

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "FIN". */
internal enum class FinErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** A CSV of a book would hold more lines than one download allows (UC-FIN-002 E2, UC-FIN-003 E2). */
    FIN_EXPORT_TOO_LARGE(422),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "REP". [RepPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class RepPermission(
    override val code: String,
) : PermissionCode {
    REPORT_READ(RepPermissions.REPORT_READ),
    BUDGET_READ(RepPermissions.BUDGET_READ),
    BUDGET_PREPARE(RepPermissions.BUDGET_PREPARE),
    BUDGET_APPROVE(RepPermissions.BUDGET_APPROVE),
}

internal object RepPermissions {
    const val REPORT_READ = "report.read"

    /** The budget, slice 18c (UC-REP-010..015, BR-REP-016). */
    const val BUDGET_READ = "budget.read"
    const val BUDGET_PREPARE = "budget.prepare"
    const val BUDGET_APPROVE = "budget.approve"
}

@Component
internal class RepPermissionCatalog : PermissionCatalog {
    override val permissions = RepPermission.entries
}
