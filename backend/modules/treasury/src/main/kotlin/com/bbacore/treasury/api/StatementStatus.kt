package com.bbacore.treasury.api

import java.time.Instant
import java.util.UUID

/**
 * The latest live bank statement of an active bank account (UC-INT-015). [year] and [month] are the statement's own; [status] is
 * `ABIERTO` or `CERRADO`; [importedAt] is when the statement was created. All null when the account has no live statement yet.
 */
data class AccountStatementStatus(
    val bankAccountId: UUID,
    val name: String,
    val bankName: String,
    val year: Int?,
    val month: Int?,
    val status: String?,
    val importedAt: Instant?,
)

/**
 * The latest statement of each active bank account (slice 23c, UC-INT-015): the integrations centre's "bank statements" card. A
 * plain read in the caller's transaction; no permission check: the caller shows it only to a holder of `bank.read` (BR-INT-011).
 */
interface StatementStatus {
    /** One row per active bank account, by name then id; its newest live (not discarded) statement by year and month, if any. */
    fun latestPerActiveAccount(): List<AccountStatementStatus>
}
