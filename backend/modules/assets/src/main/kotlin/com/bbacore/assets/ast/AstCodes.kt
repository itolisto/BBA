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

    /**
     * BR-AST-019: the void of a write-off or of an asset sale is refused while a later month's depreciation run skipped the asset
     * (it was out of the register then); that month's run is voided first, latest month first (UC-AST-015 E8, UC-SAL-004 E17);
     * `params.year`, `params.month` (the latest such month), and `params.code` (the asset) on a write-off's void or `params.movement` (its disposal movement) on a sale's.
     */
    AST_LATER_RUN_SKIPPED(409),

    /** BR-AST-011: only a `CONTABILIZADA` run is voided (UC-AST-009); `params.status`. */
    AST_RUN_STATUS_INVALID(409),

    /**
     * BR-AST-016 (slice 19b): the asset already has a movement waiting, so it is not moved again nor voided (UC-AST-011, UC-AST-005,
     * UC-PAY-004); `params.movementId`, `params.code`.
     */
    AST_MOVEMENT_PENDING(409),

    /** BR-AST-016 (slice 19b): the movement is no longer `PENDIENTE` (UC-AST-013, UC-AST-014); `params.status`. */
    AST_MOVEMENT_STATUS_INVALID(409),

    /** BR-AST-014 (slice 19b): a transfer's destination is the branch and cost centre where the asset already is (UC-AST-011). */
    AST_TRANSFER_SAME_LOCATION(422),

    /**
     * BR-AST-018 (slice 19b, provisional): an open month that needs the asset's depreciation has none live, so it does not leave yet
     * (UC-AST-013); `params.year`, `params.month`. Not 13a's close check `AST_DEPRECIATION_MISSING`.
     */
    AST_DEPRECIATION_INCOMPLETE(409),

    /**
     * BR-AST-011, BR-AST-013 (slice 19b, slice 19c): the asset is written off (`BAJA`) or sold (`VENDIDO`), so its run and its invoice
     * are not voided until its write-off or its sale is (UC-AST-009, UC-PAY-004, UC-AST-015, UC-SAL-004); `params.code`.
     */
    AST_ASSET_DISPOSED(409),

    /**
     * BR-AST-015 (slice 19b), BR-AST-017 (slice 19c): the system role a write-off (`ASSET_WRITE_OFF`) or a sale's disposal
     * (`ASSET_SALE_COST`) posts to names no account (UC-AST-013, UC-SAL-003, UC-COA-007); `params.role`.
     */
    AST_SYSTEM_ACCOUNT_MISSING(422),

    /**
     * BR-AST-017 (slice 19c): the sale of an asset has no authorisation to use: none approved and unused in force on the sale's date
     * (`params.reason` `NONE`), or the line's unit price is below the authorised minimum (`params.reason` `PRICE`, with `params.minimum`,
     * cents); `params.assetId`, `params.code` (UC-SAL-003, UC-AST-011).
     */
    AST_SALE_NOT_AUTHORIZED(409),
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
    FIXED_ASSET_MOVE(AstPermissions.FIXED_ASSET_MOVE),
}

internal object AstPermissions {
    const val FIXED_ASSET_IMPORT = "fixed_asset.import"
    const val FIXED_ASSET_READ = "fixed_asset.read"
    const val FIXED_ASSET_UPDATE = "fixed_asset.update"
    const val DEPRECIATION_POST = "depreciation.post"
    const val DEPRECIATION_VOID = "depreciation.void"

    /**
     * Slice 19b (the 19b list's Decision 1): request, approve and reject an asset's movement, every kind (BR-AST-016), and void an
     * approved write-off (UC-AST-015).
     */
    const val FIXED_ASSET_MOVE = "fixed_asset.move"

    /** The book's ledger side, the class accounts' balances and the differences, needs it too (UC-AST-010, user 2026-12-07). */
    const val REPORT_READ = "report.read"
}

@Component
internal class AstPermissionCatalog : PermissionCatalog {
    override val permissions = AstPermission.entries
}
