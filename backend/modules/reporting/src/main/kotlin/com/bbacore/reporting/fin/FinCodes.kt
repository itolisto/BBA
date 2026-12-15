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
    BUDGET_CONFIGURE(RepPermissions.BUDGET_CONFIGURE),
    BUDGET_SEGMENT_PREPARE(RepPermissions.BUDGET_SEGMENT_PREPARE),
    BUDGET_AVAILABILITY_READ(RepPermissions.BUDGET_AVAILABILITY_READ),
    BUDGET_RESERVATION_CREATE(RepPermissions.BUDGET_RESERVATION_CREATE),
}

internal object RepPermissions {
    const val REPORT_READ = "report.read"

    /** The budget, slice 18c (UC-REP-010..015, BR-REP-016). */
    const val BUDGET_READ = "budget.read"
    const val BUDGET_PREPARE = "budget.prepare"
    const val BUDGET_APPROVE = "budget.approve"

    /** The year's warning threshold (UC-REP-030, BR-REP-029), and the line managers of B2; V270, T-BUD B1. */
    const val BUDGET_CONFIGURE = "budget.configure"

    /** A line manager prepares the segments of the business lines assigned to them (UC-REP-034, 035; BR-REP-030); V270, T-BUD B2. */
    const val BUDGET_SEGMENT_PREPARE = "budget_segment.prepare"

    /** The available budget of a cell beside a document's line (UC-REP-040, BR-REP-034); V270, T-BUD B3. */
    const val BUDGET_AVAILABILITY_READ = "budget_availability.read"

    /** Reserve an amount on a budget cell and read or release one's own reservations (UC-REP-041..043, BR-REP-033); V270, T-BUD B3. */
    const val BUDGET_RESERVATION_CREATE = "budget_reservation.create"
}

@Component
internal class RepPermissionCatalog : PermissionCatalog {
    override val permissions = RepPermission.entries
}
