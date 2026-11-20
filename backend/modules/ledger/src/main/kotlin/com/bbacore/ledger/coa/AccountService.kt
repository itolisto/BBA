package com.bbacore.ledger.coa

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** The settings a PATCH carries: null means the field was not sent and stays as it is. */
internal data class AccountSettingsPatch(
    val budgetable: Boolean?,
    val requireCostCenter: Boolean?,
    val requireBusinessLine: Boolean?,
    val requireProject: Boolean?,
) {
    fun applyTo(current: AccountSettings) =
        AccountSettings(
            budgetable = budgetable ?: current.budgetable,
            requireCostCenter = requireCostCenter ?: current.requireCostCenter,
            requireBusinessLine = requireBusinessLine ?: current.requireBusinessLine,
            requireProject = requireProject ?: current.requireProject,
        )
}

/** UC-COA-001..004. Each method is one transaction, bound to the session's tenant. */
@Service
internal class AccountService(
    private val accounts: AccountRepository,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-COA-001: always the six families, in digit order unless reversed; a family with no accounts counts zero. */
    @Transactional(readOnly = true)
    fun families(request: ListRequest): ListResponse<AccountFamilyResponse> {
        val counts = accounts.countByFamily().associateBy { it.family }
        val families = AccountFamily.entries.sortedBy { it.digit }.let { if (request.sort.single().descending) it.reversed() else it }
        return ListResponse.ofAll(
            families.map { family ->
                AccountFamilyResponse(family, family.digit, counts[family]?.accounts ?: 0, counts[family]?.postingAccounts ?: 0)
            },
        )
    }

    /** UC-COA-002. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        families: List<AccountFamily>,
    ): ListResponse<AccountResponse> {
        val page = accounts.list(families, request.sort, request.offset, request.size)
        val lines = accounts.lineCounts(page.map { it.id })
        return ListResponse.ofFetched(page.map { AccountResponse.of(it, lines[it.id] ?: 0) }, request.size)
    }

    /** UC-COA-003. Another tenant's id is not found, the same as an id that does not exist (ADR-0004). */
    @Transactional(readOnly = true)
    fun get(id: UUID): AccountResponse = response(find(id))

    /** UC-COA-004. The step numbers are the use case's. */
    @Transactional
    fun updateSettings(
        id: UUID,
        expectedVersion: Long,
        patch: AccountSettingsPatch,
        session: CurrentSession,
    ): AccountResponse {
        val account = find(id) // step 3, E5
        if (account.role != AccountRole.POSTING) throw ApiException(CoaErrorCode.COA_ACCOUNT_NOT_POSTING) // step 4, E1

        // E2: the version the client read is checked even when nothing would change (A1).
        if (account.version != expectedVersion) throw versionConflict(account.version)
        val before = account.settings()
        val after = patch.applyTo(before)
        if (after == before) return response(account) // A1: same version, no audit event

        // Step 5: the update and its audit event are one transaction.
        if (!accounts.updateSettings(id, expectedVersion, after, clock.instant(), session.userId)) {
            // Someone saved between the read above and this statement.
            throw versionConflict(find(id).let(accounts::reload).version)
        }
        val changed = after.asMap().filter { (field, value) -> before.asMap()[field] != value }.keys
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "account.update",
                entityType = "account",
                entityId = id,
                before = before.asMap().filterKeys { it in changed },
                after = after.asMap().filterKeys { it in changed },
            ),
        )
        return response(accounts.reload(account))
    }

    private fun find(id: UUID): Account = accounts.find(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun response(account: Account) = AccountResponse.of(account, accounts.lineCounts(listOf(account.id))[account.id] ?: 0)

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))
}
