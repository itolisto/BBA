package com.bbacore.association.aso

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "ASO". */
internal enum class AsoErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-ASO-004: the member has no bank details to verify; none to disburse by transfer. */
    ASO_BANK_MISSING(422),

    /** BR-ASO-004: the member's bank details are verified already. */
    ASO_BANK_ALREADY_VERIFIED(409),

    /** BR-ASO-004, BR-APR-002: whoever last set the bank details does not verify them; `params.reason` `setBy`. */
    ASO_BANK_VERIFIER_NOT_INDEPENDENT(422),

    /** BR-ASO-003: the employer's code or the legacy code is another member's; `params.field`. */
    ASO_EMPLOYER_CODE_DUPLICATE(409),

    /** BR-ASO-007: the employer's contribution is over 300 bps of the month's salary; `params.max` (cents). */
    ASO_EMPLOYER_OVER_LIMIT(422),

    /** BR-ASO-005: a limit of the payroll instruction is broken; `params.limit` `ORDINARY_MIN`, `EXTRA_CAP`, `TOTAL_OVER_SALARY` or `OTHER_LABEL`. */
    ASO_INSTRUCTION_LIMITS(422),

    /** BR-ASO-005: the instruction's month is before the member's last one; `params.last`. */
    ASO_INSTRUCTION_MONTH_BACKWARDS(422),

    /** BR-ASO-007: the month has a live payroll record of the member already; `params.month`. */
    ASO_PAYROLL_SAVING_DUPLICATE(409),

    /** BR-ASO-003: the status and the dates of the member do not agree, or a record dates before the affiliation; `params.rule`. */
    ASO_MEMBER_DATES_INVALID(422),

    /** BR-ASO-003, BR-ASO-005: the member is not `ACTIVO`; `params.status`. */
    ASO_MEMBER_NOT_ACTIVE(422),

    /** BR-ASO-001: the company has no association settings, so it is not an association. */
    ASO_NOT_ENABLED(409),

    /** BR-ASO-009: the year has no `RENDIMIENTO_AHORRO` agreement and the request gave no scenario rate; `params.year`. */
    ASO_RATE_UNDEFINED(422),

    /** BR-ASO-010: an agreement of the band has this act reference and date already. */
    ASO_RATE_AGREEMENT_DUPLICATE(409),

    /** BR-ASO-010: a later agreement of the band exists; `params.effectiveOn`. */
    ASO_RATE_LATER_AGREEMENT(409),

    /** BR-ASO-010: the rate is the one in force; `params.rateBps`. */
    ASO_RATE_UNCHANGED(422),

    /** BR-ASO-008: the record (or the void) would take a running balance below zero; `params.kind` `ORDINARY` or `EXTRAORDINARY`, `params.date` the first date. */
    ASO_SAVING_BELOW_ZERO(422),

    /** BR-ASO-007: the payroll record differs from what is expected and gives no reason; `params.differences`. */
    ASO_SAVING_DIFFERENCE_REASON(422),

    /** UC-ASO-025: the record is posted to the ledger or already void, so it is not voided here; `params.reason` `POSTED` or `VOIDED`. */
    ASO_SAVING_POSTED(409),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "ASO". [AsoPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class AsoPermission(
    override val code: String,
) : PermissionCode {
    CREDIT_APPROVE(AsoPermissions.CREDIT_APPROVE),
    CREDIT_APPROVE_UNLIMITED(AsoPermissions.CREDIT_APPROVE_UNLIMITED),
    MEMBER_BANK_READ(AsoPermissions.MEMBER_BANK_READ),
    MEMBER_CREATE(AsoPermissions.MEMBER_CREATE),
    MEMBER_READ(AsoPermissions.MEMBER_READ),
    MEMBER_UPDATE(AsoPermissions.MEMBER_UPDATE),
    MEMBER_VERIFY(AsoPermissions.MEMBER_VERIFY),
    POLICY_UPDATE(AsoPermissions.POLICY_UPDATE),
    RELEASE_SIGN_PRESIDENCY(AsoPermissions.RELEASE_SIGN_PRESIDENCY),
    RELEASE_SIGN_TREASURY(AsoPermissions.RELEASE_SIGN_TREASURY),
    RELEASE_SIGN_VICE_PRESIDENCY(AsoPermissions.RELEASE_SIGN_VICE_PRESIDENCY),
    SAVING_CREATE(AsoPermissions.SAVING_CREATE),
    SAVING_VOID(AsoPermissions.SAVING_VOID),
    SETTINGS_UPDATE(AsoPermissions.SETTINGS_UPDATE),
}

internal object AsoPermissions {
    const val CREDIT_APPROVE = "association_credit.approve"
    const val CREDIT_APPROVE_UNLIMITED = "association_credit.approve_unlimited"
    const val MEMBER_BANK_READ = "association_member.bank_read"
    const val MEMBER_CREATE = "association_member.create"
    const val MEMBER_READ = "association_member.read"
    const val MEMBER_UPDATE = "association_member.update"
    const val MEMBER_VERIFY = "association_member.verify"
    const val POLICY_UPDATE = "association_policy.update"
    const val RELEASE_SIGN_PRESIDENCY = "association_release.sign_presidency"
    const val RELEASE_SIGN_TREASURY = "association_release.sign_treasury"
    const val RELEASE_SIGN_VICE_PRESIDENCY = "association_release.sign_vice_presidency"
    const val SAVING_CREATE = "association_saving.create"
    const val SAVING_VOID = "association_saving.void"
    const val SETTINGS_UPDATE = "association_settings.update"

    /** BR-ASO-033: the seats of the authorisation matrix, each the code its officers hold. */
    val SEATS =
        listOf(
            "PRESIDENCIA" to RELEASE_SIGN_PRESIDENCY,
            "VICEPRESIDENCIA" to RELEASE_SIGN_VICE_PRESIDENCY,
            "TESORERIA" to RELEASE_SIGN_TREASURY,
            "GERENCIA" to CREDIT_APPROVE,
            "JUNTA" to CREDIT_APPROVE_UNLIMITED,
        )
}

@Component
internal class AsoPermissionCatalog : PermissionCatalog {
    override val permissions = AsoPermission.entries
}
