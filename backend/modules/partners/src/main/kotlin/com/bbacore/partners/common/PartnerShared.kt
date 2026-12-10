package com.bbacore.partners.common

import com.bbacore.approval.api.ApprovalRound
import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.SystemAccounts
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

// What the suppliers (`partners.sup`) and the customers (`partners.cli`) share exactly: the approval history's shape, the
// reject body, the NIT and search text helpers, and the check that an own account is its role's or stands beside it (BR-SUP-010,
// BR-CLI-012). One class each, so the OpenAPI document has one schema of each name.

internal data class RoundActor(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company")
    val name: String?,
)

internal data class RoundStepView(
    @field:Schema(allowableValues = ["SUBMIT", "EDIT", "VALIDATE", "APPROVE", "REJECT"])
    val kind: String,
    val actor: RoundActor,
    val occurredAt: Instant,
    val reason: String?,
)

internal data class RoundView(
    val number: Int,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED", "SUPERSEDED"])
    val status: String,
    val openedAt: Instant,
    val closedAt: Instant?,
    val steps: List<RoundStepView>,
)

/** [history] (newest first) as the subject's page shows it, each step with its actor's name from [names]. */
internal fun roundViews(
    history: List<ApprovalRound>,
    names: Map<UUID, String>,
): List<RoundView> =
    history.map { round ->
        RoundView(
            round.number,
            round.status.name,
            round.openedAt,
            round.closedAt,
            round.steps.map { RoundStepView(it.kind.name, RoundActor(it.actorId, names[it.actorId]), it.occurredAt, it.reason) },
        )
    }

internal data class RejectRequest(
    val reason: String,
)

internal object PartnerText {
    /**
     * Digits and K, upper case, without leading zeros (BR-SUP-007, BR-CLI-002; the zeros since 2026-11-24): `1234567-k`,
     * `1234567K` and `001234567K` are one NIT.
     */
    fun normaliseNit(text: String): String = nitCharacters(text).trimStart('0')

    /** The characters of [text] a NIT keeps, before its leading zeros go: digits and K, upper case. */
    fun nitCharacters(text: String): String = text.uppercase().filter { it.isDigit() || it == 'K' }

    /**
     * A NIT as stored, or null when [text] is not one: punctuation goes, any letter but K or a K that is not last is refused, and
     * what is left without its leading zeros is 2 to 13 characters starting with a digit other than 0 (the database's check).
     */
    fun parseNit(text: String): String? {
        val characters = nitCharacters(text)
        if (characters.length != text.count { it.isLetterOrDigit() }) return null
        return characters.trimStart('0').takeIf { NIT.matches(it) }
    }

    private val NIT = Regex("^[1-9][0-9]{0,11}[0-9K]$")

    /**
     * A CUI as stored (BR-CLI-002 as revised, N-22 b), or null when [text] is not one: the 13 digits of the DPI, with any spaces and
     * hyphens between them removed; its leading zeros are kept (a CUI is a fixed-length number, not a NIT).
     */
    fun parseCui(text: String): String? {
        if (text.any { it !in '0'..'9' && it != ' ' && it != '-' }) return null
        return text.filter { it in '0'..'9' }.takeIf { CUI.matches(it) }
    }

    private val CUI = Regex("^[0-9]{13}$")

    /** Lower case without the accents of Spanish, as the SQL of [folded] does to a column. */
    fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

    /** `%text%` with the wildcards of the text escaped. */
    fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    /** [column] in lower case without the accents of Spanish, in SQL; [fold] does the same to the search text. */
    fun folded(column: String) = "translate(lower(coalesce($column, '')), 'áéíóúü', 'aeiouu')"

    private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u')
}

/**
 * Whether an account may be a partner's own account for a system [role] (BR-SUP-010, BR-CLI-012), over `ledger.api`: the role's
 * account and the candidate read through `Accounts` (their parents), the other roles from the candidate's `systemRoles`, the bank
 * accounts from `AccountHolds`. The holders are asked with the role `CASH`, as the invoice's line account is (UseCase-PAY.md,
 * "Implementation Status"): a role outside the three subledger roles, so they answer for the account itself (a bank account's
 * ledger account), not for the accounts beside one.
 *
 * The own IVA accounts (`VAT_DEBIT` for a customer, `VAT_CREDIT` for a supplier) may only be the account their role names, never
 * one beside it (narrowed by the user 2026-11-24, security review of 7a, M1): [ROLE_ONLY]. Every caller (the supplier's and the
 * customer's save, and `purchasing`'s posting through `partners.api.SupplierAccounts`) goes through here.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class RoleSiblingAccounts(
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    private val holds: List<AccountHolds>,
) {
    /**
     * A posting account that is the account [role] names or (for a role outside [ROLE_ONLY]) has the same parent, that no other
     * system role names, and that is not a bank account's ledger account, active or not. False when the role names no account or the
     * account is not the tenant's.
     */
    fun allowed(
        role: String,
        accountId: UUID,
    ): Boolean = allowedAmong(role, setOf(accountId)).isNotEmpty()

    /**
     * [allowed] for many accounts at once: the role's account (one statement), the candidates with it (one), the holders (one each,
     * `AccountHolds.heldAmong`), whatever the number of [accountIds].
     */
    fun allowedAmong(
        role: String,
        accountIds: Collection<UUID>,
    ): Set<UUID> {
        if (accountIds.isEmpty()) return emptySet()
        val roleAccountId = systemAccounts.accountFor(role) ?: return emptySet()
        val found = accounts.find(accountIds.toSet() + roleAccountId)
        val candidates =
            accountIds.toSet().filter { accountId ->
                val candidate = found[accountId] ?: return@filter false
                val beside =
                    accountId == roleAccountId ||
                        (role !in ROLE_ONLY && candidate.parentId != null && candidate.parentId == found[roleAccountId]?.parentId)
                candidate.role == POSTING && beside && (candidate.systemRoles - role).isEmpty()
            }
        if (candidates.isEmpty()) return emptySet()
        val held = holds.flatMapTo(mutableSetOf()) { it.heldAmong(HOLD_ROLE, candidates) }
        return candidates.filterNotTo(mutableSetOf()) { it in held }
    }

    private companion object {
        const val POSTING = "POSTING"
        const val HOLD_ROLE = "CASH"

        /**
         * BR-CLI-012, BR-SUP-010 (2026-11-24): an own account of these roles is the role's account itself; since slice T-SUP also an
         * EXTERIOR supplier's payables account (`SUPPLIERS_FOREIGN`, BR-SUP-022) and, since slice 14a, a supplier's own ISR withheld account
         * (`ISR_WITHHELD`, BR-SUP-010).
         */
        val ROLE_ONLY = setOf("VAT_DEBIT", "VAT_CREDIT", "SUPPLIERS_FOREIGN", "ISR_WITHHELD")
    }
}
