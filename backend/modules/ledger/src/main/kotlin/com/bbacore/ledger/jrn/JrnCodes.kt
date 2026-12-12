package com.bbacore.ledger.jrn

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "JRN". */
internal enum class JrnErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-JRN-011: a line uses an inactive account. */
    JRN_ACCOUNT_INACTIVE(422),

    /** BR-JRN-003: a line uses a grouping account. */
    JRN_ACCOUNT_NOT_POSTING(422),

    /** Retired 2026-11-20 with BR-JRN-009 (superseded by BR-JRN-013): kept so the code is never reused; nothing raises it. */
    @Deprecated("Retired: JRN_LINE_DIMENSION_REQUIRED replaced it (BR-JRN-013)")
    JRN_ACCOUNT_REQUIRES_DIMENSION(422),

    /** BR-JRN-014: the entry was posted for a document and is voided only from it. */
    JRN_ENTRY_BELONGS_TO_DOCUMENT(409),

    /** BR-JRN-008: a reversal cannot be voided. */
    JRN_ENTRY_IS_REVERSAL(422),

    /** BR-JRN-008: the entry is not POSTED (already voided). */
    JRN_ENTRY_NOT_POSTED(409),

    /** BR-JRN-001: debits and credits differ. */
    JRN_ENTRY_UNBALANCED(422),

    /** BR-JRN-002: a line has both a debit and a credit. */
    JRN_LINE_BOTH_SIDES(422),

    /** BR-JRN-013: a line carries an inactive dimension value. */
    JRN_LINE_DIMENSION_INACTIVE(422),

    /** BR-JRN-013: a line's account requires a dimension the line does not carry. */
    JRN_LINE_DIMENSION_REQUIRED(422),

    /** BR-JRN-002: a line has neither. */
    JRN_LINE_NO_AMOUNT(422),

    /** BR-JRN-004: the period of the date is closed. */
    JRN_PERIOD_CLOSED(409),

    /** BR-PER-004: no period has been opened for the date. */
    JRN_PERIOD_MISSING(409),

    /** BR-PER-006 (slice 13a): the period of the date is a month the calendar has not reached (`FUTURE`); params `year`, `month`. */
    JRN_PERIOD_FUTURE(409),

    /** BR-JRN-021 (slice 22): a result account takes no line in a year whose closing entry stands; params `year`. */
    JRN_YEAR_CLOSED(409),

    /** BR-JRN-017: a line's account requires a partner of another kind than the entry's. */
    JRN_PARTNER_KIND_MISMATCH(422),

    /** BR-JRN-017: a line's account requires a partner and the entry names none. */
    JRN_PARTNER_REQUIRED(422),

    /** BR-JRN-008 (ADR-0021): a manual entry's reversal is dated before the entry. */
    JRN_REVERSAL_DATE_BEFORE_ENTRY(422),

    /** BR-JRN-002: fewer than two lines. */
    JRN_TOO_FEW_LINES(422),

    /** BR-APR-007: whoever recorded a document, or posted a manual entry, cannot void it; raised through `ledger.api.voidByAuthor`. */
    JRN_VOID_BY_AUTHOR(422),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "JRN". [JrnPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class JrnPermission(
    override val code: String,
) : PermissionCode {
    JOURNAL_APPROVE(JrnPermissions.JOURNAL_APPROVE),
    JOURNAL_CREATE(JrnPermissions.JOURNAL_CREATE),
    JOURNAL_POST(JrnPermissions.JOURNAL_POST),
    JOURNAL_READ(JrnPermissions.JOURNAL_READ),
    JOURNAL_REVIEW(JrnPermissions.JOURNAL_REVIEW),
    JOURNAL_VOID(JrnPermissions.JOURNAL_VOID),
}

internal object JrnPermissions {
    /** Reserved with `create` and `review` until drafts and approvals exist (BR-JRN-006, UC-APR): no endpoint uses them yet. */
    const val JOURNAL_APPROVE = "journal.approve"
    const val JOURNAL_CREATE = "journal.create"
    const val JOURNAL_POST = "journal.post"
    const val JOURNAL_READ = "journal.read"
    const val JOURNAL_REVIEW = "journal.review"
    const val JOURNAL_VOID = "journal.void"
}

@Component
internal class JrnPermissionCatalog : PermissionCatalog {
    override val permissions = JrnPermission.entries
}
