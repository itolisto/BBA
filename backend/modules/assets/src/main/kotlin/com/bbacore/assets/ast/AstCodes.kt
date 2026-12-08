package com.bbacore.assets.ast

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "AST". */
internal enum class AstErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-AST-008: the asset's status does not allow the change (an `ANULADO` asset never changes); `params.status`. */
    AST_ASSET_STATUS_INVALID(409),

    /** BR-AST-006: the class's expense account requires a dimension the asset lacks; `params.dimension`, `params.index` (a load). */
    AST_DIMENSION_REQUIRED(422),

    /** BR-AST-006: only a `PENDIENTE` asset is completed (UC-AST-004); `params.status`. */
    AST_ASSET_NOT_PENDING(409),

    /** BR-AST-007: the class sent is not the one whose asset account is the asset's own (UC-AST-004); `params.classId`. */
    AST_CLASS_ACCOUNT_MISMATCH(422),

    /**
     * BR-AST-006, BR-AST-013: the asset has a live depreciation, so its figures stay and it is not voided (UC-AST-005, UC-PAY-004);
     * `params.code`, and on a change `params.fields`.
     */
    AST_ASSET_DEPRECIATED(409),

    /** BR-AST-009: an earlier open month still waits for its depreciation (UC-AST-007); `params.year`, `params.month`. */
    AST_EARLIER_MONTH_WAITING(409),

    /** BR-AST-009: no asset waits for the month's depreciation (UC-AST-007). */
    AST_NOTHING_TO_DEPRECIATE(409),

    /** BR-AST-011: an asset of the run has a live depreciation of a later month (UC-AST-009); `params.year`, `params.month`. */
    AST_RUN_NOT_LATEST(409),

    /** BR-AST-011: only a `CONTABILIZADA` run is voided (UC-AST-009); `params.status`. */
    AST_RUN_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "AST". [AstPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class AstPermission(
    override val code: String,
) : PermissionCode {
    FIXED_ASSET_IMPORT(AstPermissions.FIXED_ASSET_IMPORT),
    FIXED_ASSET_READ(AstPermissions.FIXED_ASSET_READ),
    FIXED_ASSET_UPDATE(AstPermissions.FIXED_ASSET_UPDATE),
    DEPRECIATION_POST(AstPermissions.DEPRECIATION_POST),
    DEPRECIATION_VOID(AstPermissions.DEPRECIATION_VOID),
}

internal object AstPermissions {
    const val FIXED_ASSET_IMPORT = "fixed_asset.import"
    const val FIXED_ASSET_READ = "fixed_asset.read"
    const val FIXED_ASSET_UPDATE = "fixed_asset.update"
    const val DEPRECIATION_POST = "depreciation.post"
    const val DEPRECIATION_VOID = "depreciation.void"

    /** The book's ledger side, the class accounts' balances and the differences, needs it too (UC-AST-010, user 2026-12-07). */
    const val REPORT_READ = "report.read"
}

@Component
internal class AstPermissionCatalog : PermissionCatalog {
    override val permissions = AstPermission.entries
}
