package com.bbacore.sales.pos

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/**
 * Registry: PERMISSIONS.md, "POS" (UC-POS-001..006, increment 7d). [PosPermissions] holds the same codes as constants, which is
 * what `@RequiresPermission` takes. `cash.read` reads every session; `cash.operate` opens, deposits from and closes one's own and
 * reads them, and with `cash.read` voids another person's deposit (UseCase-POS.md, "Who sees a session").
 */
internal enum class PosPermission(
    override val code: String,
) : PermissionCode {
    CASH_CONFIGURE(PosPermissions.CASH_CONFIGURE),
    CASH_OPERATE(PosPermissions.CASH_OPERATE),
    CASH_READ(PosPermissions.CASH_READ),
}

internal object PosPermissions {
    /** UC-POS-009 (fix round of 7d): the company's cash-difference limit; ADMIN only. */
    const val CASH_CONFIGURE = "cash.configure"
    const val CASH_OPERATE = "cash.operate"
    const val CASH_READ = "cash.read"
}

@Component
internal class PosPermissionCatalog : PermissionCatalog {
    override val permissions = PosPermission.entries
}

/**
 * Registry: ERROR_CODES.md, "POS": the cash sessions' (UC-POS-001..009), the session gate of UC-SAL-003 and UC-SAL-009, and since
 * 10a-2 the deposit corrections' (UC-POS-010, UC-POS-011), and since slice 14e the confirmations of deposits in transit' (UC-POS-021,
 * UC-POS-022).
 */
internal enum class PosErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /**
     * BR-POS-009: a correction above what the deposit still credits its bank account, overages above its amount, or an overage's
     * void that would leave it below zero; `params.available`, `params.amount` (cents), `params.kind`.
     */
    POS_CORRECTION_ABOVE_DEPOSIT(422),

    /** BR-POS-009: the session's cashier neither corrects its deposits nor voids their corrections; `params.role` (`CASHIER`). */
    POS_CORRECTION_SAME_PERSON(422),

    /** BR-POS-009: the correction is already voided; `params.status`. */
    POS_CORRECTION_STATUS_INVALID(409),

    /**
     * BR-POS-015: neither the deposit's author nor its session's cashier confirms a deposit in transit, and neither the confirmation's
     * author (that one is `JRN_VOID_BY_AUTHOR`) nor the cashier voids it; `params.role` (`DEPOSITOR`, `CASHIER`).
     */
    POS_CONFIRMATION_SAME_PERSON(422),

    /**
     * BR-POS-014 (slice 14e): the void of a confirmation whose shortage was put on the cashier would leave what the cashier owes
     * below zero (the shortage was repaid); `params.owed`, `params.shortage` (cents).
     */
    POS_CONFIRMATION_SHORTAGE_REPAID(409),

    /** BR-POS-015: the confirmation is already voided; `params.status`. */
    POS_CONFIRMATION_STATUS_INVALID(409),

    /** BR-POS-002: a deposit above the session's document cash now (without the float); `params.available`, `params.amount` (cents). */
    POS_DEPOSIT_ABOVE_EXPECTED(422),

    /** BR-POS-015: a confirmed deposit is not voided; its confirmation is voided first (UC-POS-022). */
    POS_DEPOSIT_CONFIRMED(409),

    /**
     * BR-POS-002, BR-POS-009: the deposit has live corrections: not voided, nor corrected for its amount from a statement line;
     * `params.count`.
     */
    POS_DEPOSIT_HAS_CORRECTIONS(409),

    /** BR-POS-009 (slice 14e): a deposit in transit is not corrected; it is confirmed (UC-POS-021). */
    POS_DEPOSIT_IN_TRANSIT(409),

    /** BR-POS-015: only a deposit in transit (`EN_TRANSITO`) is confirmed; `params.status`. */
    POS_DEPOSIT_NOT_IN_TRANSIT(409),

    /** BR-POS-002: the deposit is already voided; `params.status`. */
    POS_DEPOSIT_STATUS_INVALID(409),

    /** BR-POS-006: the expected cash the close sent is not the session's now; `params.expected` (cents). */
    POS_EXPECTED_CHANGED(409),

    /** BR-POS-014: a repayment above what the cashier owes now (0 included); `params.owed`, `params.amount` (cents). */
    POS_REPAYMENT_ABOVE_OWED(422),

    /** BR-POS-014: the cashier who owes records or voids their own repayment; `params.role` (`DEBTOR`). */
    POS_REPAYMENT_SAME_PERSON(422),

    /** BR-POS-014: the repayment is already voided; `params.status`. */
    POS_REPAYMENT_STATUS_INVALID(409),

    /** BR-POS-007, BR-POS-008: the reviewer opened or counted the session; `params.role` (`CASHIER`, `COUNTER`). */
    POS_REVIEW_SAME_PERSON(422),

    /** BR-POS-006, BR-SAL-011: a sale the session counts is still pending certification or cancellation; `params.count`. */
    POS_SALES_PENDING_CERTIFICATION(409),

    /**
     * BR-POS-001 (D1, slice 15b): an ABIERTA session of the person at the branch, at an opening or a review's rejection that would
     * reopen another; `params.session` (number), `params.sessionId`, `params.status`.
     */
    POS_SESSION_ALREADY_OPEN(409),

    /** BR-POS-009: a deposit is corrected only once its session is closed; `params.status` (`ABIERTA`, `EN_REVISION`). */
    POS_SESSION_NOT_CLOSED(409),

    /** BR-POS-007: the session's close does not wait for review; `params.status`. */
    POS_SESSION_NOT_IN_REVIEW(409),

    /** BR-POS-001, BR-POS-002: the session is closed; `params.status`. */
    POS_SESSION_NOT_OPEN(409),

    /** BR-POS-001: only the session's cashier deposits from it or closes it; `params.cashier` (name). */
    POS_SESSION_NOT_OWN(403),

    /** BR-POS-004: a cash sale in Caja or by card, or a cash receipt, needs its author's open session at the branch; `params.branch`. */
    POS_SESSION_REQUIRED(409),

    /**
     * BR-POS-010 (slice 15b): an ABIERTA session already holds the terminal, at an opening or a review's rejection that would reopen
     * a session on it; `params.terminal` (code), `params.session` (number).
     */
    POS_TERMINAL_BUSY(409),

    /** BR-POS-010: another terminal of the branch has the code; `params.code`, `params.branch` (code). */
    POS_TERMINAL_CODE_TAKEN(409),

    /** BR-POS-010: a terminal's deactivation while a session open or waiting for review holds it; `params.session`, `params.sessionId`. */
    POS_TERMINAL_IN_USE(409),

    /** BR-POS-010: the terminal named at an opening is inactive or of another branch; `params.reason` (`INACTIVE`, `OTHER_BRANCH`). */
    POS_TERMINAL_UNAVAILABLE(422),
    ;

    override val code: String get() = name
}
