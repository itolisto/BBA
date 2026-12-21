package com.bbacore.org.dim

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "DIM". */
internal enum class DimErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-ORG-001, BR-DIM-003: a branch's code does not begin with its region's. */
    DIM_BRANCH_CODE_NOT_UNDER_REGION(422),

    /** BR-ORG-003: an active branch cannot point to an inactive FEL establishment, nor be reactivated on one. */
    DIM_BRANCH_ESTABLISHMENT_INACTIVE(422),

    /** BR-DIM-003: another value of the kind has the code. */
    DIM_CODE_TAKEN(409),

    /** BR-DIM-001: a region with branches cannot be deleted. */
    DIM_REGION_HAS_BRANCHES(409),

    /** BR-DIM-001: journal lines carry the value. */
    DIM_VALUE_IN_USE(409),

    /** BR-DIM-002: an account names the value as its default. */
    DIM_VALUE_IS_ACCOUNT_DEFAULT(409),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "DIM". [DimPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class DimPermission(
    override val code: String,
) : PermissionCode {
    DIMENSION_CREATE(DimPermissions.DIMENSION_CREATE),
    DIMENSION_DELETE(DimPermissions.DIMENSION_DELETE),
    DIMENSION_LOOKUP(DimPermissions.DIMENSION_LOOKUP),
    DIMENSION_READ(DimPermissions.DIMENSION_READ),
    DIMENSION_UPDATE(DimPermissions.DIMENSION_UPDATE),
}

internal object DimPermissions {
    const val DIMENSION_CREATE = "dimension.create"
    const val DIMENSION_DELETE = "dimension.delete"
    const val DIMENSION_LOOKUP = "dimension.lookup"
    const val DIMENSION_READ = "dimension.read"
    const val DIMENSION_UPDATE = "dimension.update"
}

@Component
internal class DimPermissionCatalog : PermissionCatalog {
    override val permissions = DimPermission.entries
}
