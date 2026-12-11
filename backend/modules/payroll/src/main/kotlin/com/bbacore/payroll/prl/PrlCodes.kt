package com.bbacore.payroll.prl

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "PRL" (slices 20a to 20c; the later stages' codes are under "PRL (planned)" until they are built). */
internal enum class PrlErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-PRL-022 (slice 20c): rows of an attendance file, or a correction, cannot be taken; `params.rows` (`{row, issue}`). */
    PRL_ATTENDANCE_ROW_INVALID(422),

    /** BR-PRL-019: the employee has a labour file, or another file has the code; `params.field`. */
    PRL_EMPLOYEE_FILE_EXISTS(409),

    /** BR-PRL-019: the employee partner is not `ACTIVO`, or the file is `BAJA`; `params.status`. */
    PRL_EMPLOYEE_NOT_ACTIVE(409),

    /** BR-PRL-023 (slice 20c): the period's novedades are in use, by a run or a pre-invoice; `params.reason` (`RUN`, `BILL`). */
    PRL_NOVELTIES_IN_USE(409),

    /** BR-PRL-023 (slice 20c): the action is not allowed in the period's novelty status; `params.status`. */
    PRL_PERIOD_STATUS_INVALID(409),

    /** BR-PRL-038: no legal parameter of the key in force on the date; `params.key`, `params.date`. */
    PRL_LEGAL_PARAMETER_MISSING(422),

    /** BR-PRL-022 (slice 20b): the contract line is not a `PUESTO` in force on the date, of an `INSTITUCIONAL` customer's contract. */
    PRL_POST_NOT_IN_FORCE(422),

    /** BR-PRL-020, BR-PRL-017: below the minimum wage in force on the salary's date; `params.minimum`, `params.key`. */
    PRL_SALARY_BELOW_MINIMUM(422),

    /** BR-PRL-023 (slice 20c): the validator imported, corrected or recorded something of the period. */
    PRL_VALIDATOR_IS_CONTRIBUTOR(403),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "PRL". [PrlPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class PrlPermission(
    override val code: String,
) : PermissionCode {
    APPROVE(PrlPermissions.APPROVE),
    ATTENDANCE(PrlPermissions.ATTENDANCE),
    EMPLOYEE(PrlPermissions.EMPLOYEE),
    PAY(PrlPermissions.PAY),
    PREPARE(PrlPermissions.PREPARE),
    READ(PrlPermissions.READ),
    SETTINGS(PrlPermissions.SETTINGS),
    VALIDATE(PrlPermissions.VALIDATE),
    VOID(PrlPermissions.VOID),
}

internal object PrlPermissions {
    const val APPROVE = "payroll.approve"
    const val ATTENDANCE = "payroll.attendance"
    const val EMPLOYEE = "payroll.employee"
    const val PAY = "payroll.pay"
    const val PREPARE = "payroll.prepare"
    const val READ = "payroll.read"
    const val SETTINGS = "payroll.settings"
    const val VALIDATE = "payroll.validate"
    const val VOID = "payroll.void"
}

@Component
internal class PrlPermissionCatalog : PermissionCatalog {
    override val permissions = PrlPermission.entries
}
