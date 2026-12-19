package com.bbacore.ledger.coa

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.ledger.api.AccountInactivationHolds
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.request.Patched
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.beans.factory.ObjectProvider
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** The settings a PATCH carries: null means the field was not sent and stays as it is; a default [Patched] with no value is cleared. */
internal data class AccountSettingsPatch(
    val budgetable: Boolean?,
    val requireCostCenter: Boolean?,
    val requireBusinessLine: Boolean?,
    val requireProject: Boolean?,
    val defaultCostCenterId: Patched<UUID>? = null,
    val defaultBusinessLineId: Patched<UUID>? = null,
    val defaultProjectId: Patched<UUID>? = null,
    val partnerKind: Patched<String>? = null,
) {
    fun applyTo(current: AccountSettings) =
        AccountSettings(
            budgetable = budgetable ?: current.budgetable,
            requireCostCenter = requireCostCenter ?: current.requireCostCenter,
            requireBusinessLine = requireBusinessLine ?: current.requireBusinessLine,
            requireProject = requireProject ?: current.requireProject,
            defaultCostCenterId = if (defaultCostCenterId != null) defaultCostCenterId.value else current.defaultCostCenterId,
            defaultBusinessLineId = if (defaultBusinessLineId != null) defaultBusinessLineId.value else current.defaultBusinessLineId,
            defaultProjectId = if (defaultProjectId != null) defaultProjectId.value else current.defaultProjectId,
            partnerKind = if (partnerKind != null) partnerKind.value else current.partnerKind,
        )
}

/** What a valid body of UC-COA-005 holds. */
internal data class CreateAccountCommand(
    val parentId: UUID,
    val code: String,
    val name: String,
    /** Named only in an `OWN` company (BR-COA-006, V338:Q8): null otherwise, when the level decides. */
    val role: AccountRole? = null,
    val settings: CreationSettings = CreationSettings(),
    /** True when the body named any of the six settings, whatever its value: it needs `account.update` (E9). */
    val settingsSent: Boolean = false,
)

/** UC-COA-001..005. Each method is one transaction, bound to the session's tenant. */
@Service
internal class AccountService(
    private val accounts: AccountRepository,
    private val audit: AuditWriter,
    private val dimensions: Dimensions,
    private val clock: Clock,
    private val inactivationHolds: ObjectProvider<AccountInactivationHolds>,
) {
    /** BR-COA-001: whether the company's chart is its own (`OWN`), which lets UC-COA-005 name the new account's role. */
    @Transactional(readOnly = true)
    fun ownChart(): Boolean = accounts.ownChart()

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
        val defaults = defaultsOf(page)
        return ListResponse.ofFetched(page.map { AccountResponse.of(it, lines[it.id] ?: 0, defaults) }, request.size)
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
        checkDefaults(before, after) // step 4, E8, E9

        // Step 5: the update and its audit event are one transaction.
        val saved =
            try {
                accounts.updateSettings(id, expectedVersion, after, clock.instant(), session.userId)
            } catch (_: DataIntegrityViolationException) {
                // A default deleted between the check and the update (UC-DIM-004 ran first): its foreign key refuses it (E8).
                val field = DEFAULTS.first { (_, read, _) -> read(after) != read(before) }.third
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
            }
        if (!saved) {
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
                before = mapOf("code" to account.code) + audited(before).filterKeys { it in changed.map(::auditName) },
                after = mapOf("code" to account.code) + audited(after).filterKeys { it in changed.map(::auditName) },
            ),
        )
        return response(accounts.reload(account))
    }

    /** UC-COA-005. The step and flow numbers are the use case's; the database checks BR-COA-006 again (V20261120130000). */
    @Transactional
    fun create(
        command: CreateAccountCommand,
        session: CurrentSession,
    ): AccountResponse {
        // Step 6. Another tenant's parent is not found, the same as one that does not exist (E5, ADR-0004).
        val parent =
            accounts.find(command.parentId)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("parentId", FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        if (parent.role != AccountRole.GROUP) throw ApiException(CoaErrorCode.COA_PARENT_NOT_GROUP) // E1
        // E2: the parent is read again under a shared lock, so an inactivation in flight is waited for (BR-COA-009), not met at the insert.
        if (parent.status != AccountStatus.ACTIVE || accounts.lockedStatus(parent.id) != AccountStatus.ACTIVE.name) {
            throw ApiException(CoaErrorCode.COA_PARENT_INACTIVE)
        }

        // Step 7: the parent's code followed by the digits of the next level (E3), and no account with it or below it (E4).
        val length = NEXT_LENGTH.getValue(parent.code.length)
        if (!command.code.startsWith(parent.code) || command.code.length != length) {
            throw ApiException(CoaErrorCode.COA_CODE_NOT_UNDER_PARENT, mapOf("parentCode" to parent.code, "length" to length))
        }
        accounts.firstCodeFrom(command.code)?.let { throw codeInUse(it) }

        // Step 8: the account and its audit event in one transaction. Two creations of one code at once: the unique index decides.
        val own = accounts.ownChart()
        val role =
            if (own) {
                // BR-COA-006, an `OWN` company: the role is the caller's choice; a grouping account at the last level has no next one.
                val chosen = checkNotNull(command.role) { "an own chart's creation names its role" }
                if (chosen == AccountRole.GROUP && length == POSTING_LENGTH) {
                    throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors = listOf(FieldError("role", FieldErrorCode.INVALID_FORMAT)),
                    )
                }
                chosen
            } else if (length == POSTING_LENGTH) {
                AccountRole.POSTING
            } else {
                AccountRole.GROUP
            }
        // A4: the settings of a posting account (E10), each default an active value of its kind (E5, E11; BR-DIM-002).
        if (command.settingsSent && role != AccountRole.POSTING) throw ApiException(CoaErrorCode.COA_ACCOUNT_NOT_POSTING)
        val settings = command.settings
        val asSettings = settings.asSettings()
        checkDefaults(CreationSettings().asSettings(), asSettings)
        val id =
            try {
                accounts.insert(parent.id, command.code, command.name, role, settings, clock.instant(), session.userId)
            } catch (_: DuplicateKeyException) {
                throw codeInUse(command.code)
            } catch (refused: DataIntegrityViolationException) {
                // A default deleted between the check and the insert (UC-DIM-004 ran first): its foreign key refuses it.
                val field = DEFAULTS.firstOrNull { (_, read, _) -> read(asSettings) != null }?.third ?: throw refused
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
            }
        // The settings sent go into the event as UC-COA-004 records them: a default by the value's code.
        val sent = if (command.settingsSent) audited(asSettings).filterKeys { it in AUDITED_ON_CREATE } else emptyMap()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "account.create",
                entityType = "account",
                entityId = id,
                after =
                    mapOf("code" to command.code, "name" to command.name, "parentId" to parent.id.toString(), "role" to role.name) + sent,
            ),
        )
        return response(find(id))
    }

    /**
     * UC-COA-008, BR-COA-009. The account is locked `FOR NO KEY UPDATE` first (a posting holds it `FOR SHARE`), then the holds are
     * asked, then the balance is read; the database's guard checks the same rule again.
     */
    @Transactional
    fun deactivate(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AccountResponse {
        val account = lockedFind(id, expectedVersion)
        if (account.status == AccountStatus.INACTIVE) {
            throw ApiException(CoaErrorCode.COA_ACCOUNT_STATUS_INVALID, mapOf("status" to "INACTIVE"))
        }
        accounts.systemRoleOf(id)?.let { throw held("SYSTEM_ROLE", it, account.code) }
        inactivationHolds.orderedStream().forEach { holds ->
            holds.holder(id)?.let { throw held(it.kind, it.code, account.code) }
        }
        if (account.role == AccountRole.GROUP) {
            if (accounts.hasActiveChild(id)) throw ApiException(CoaErrorCode.COA_GROUP_HAS_ACTIVE_CHILD, mapOf("account" to account.code))
        } else if (account.family in BALANCE_SHEET) {
            val net = accounts.netBalance(id)
            if (net != 0L) {
                throw ApiException(
                    CoaErrorCode.COA_ACCOUNT_HAS_BALANCE,
                    mapOf("account" to account.code, "balance" to kotlin.math.abs(net), "side" to if (net > 0) "DEBIT" else "CREDIT"),
                )
            }
        }
        return changeStatus(account, AccountStatus.INACTIVE, reason, "account.deactivate", session)
    }

    /** UC-COA-009, BR-COA-009: a reactivation under an active parent. */
    @Transactional
    fun reactivate(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): AccountResponse {
        val account = lockedFind(id, expectedVersion)
        if (account.status == AccountStatus.ACTIVE) {
            throw ApiException(CoaErrorCode.COA_ACCOUNT_STATUS_INVALID, mapOf("status" to "ACTIVE"))
        }
        val parent = account.parentId?.let { find(it) }
        if (parent != null && parent.status != AccountStatus.ACTIVE) throw ApiException(CoaErrorCode.COA_PARENT_INACTIVE)
        return changeStatus(account, AccountStatus.ACTIVE, null, "account.reactivate", session)
    }

    /** The account, after locking it and checking the version the client read (`VERSION_CONFLICT`). */
    private fun lockedFind(
        id: UUID,
        expectedVersion: Long,
    ): Account {
        if (!accounts.lock(id)) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val account = accounts.reload(find(id))
        if (account.version != expectedVersion) throw versionConflict(account.version)
        return account
    }

    private fun changeStatus(
        account: Account,
        status: AccountStatus,
        reason: String?,
        action: String,
        session: CurrentSession,
    ): AccountResponse {
        val saved =
            try {
                accounts.updateStatus(account.id, account.version, status, reason, clock.instant(), session.userId)
            } catch (_: DataIntegrityViolationException) {
                // The database's guard refused what the checks above allowed: another writer slipped in a line or a child.
                throw versionConflict(account.version)
            }
        if (!saved) throw versionConflict(accounts.reload(account).version)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = action,
                entityType = "account",
                entityId = account.id,
                before = mapOf("code" to account.code, "status" to account.status.name),
                after = mapOf("code" to account.code, "status" to status.name) + (reason?.let { mapOf("reason" to it) } ?: emptyMap()),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return response(accounts.reload(account))
    }

    private fun held(
        holder: String,
        holderCode: String?,
        account: String,
    ) = ApiException(CoaErrorCode.COA_INACTIVATION_HELD, mapOf("account" to account, "holder" to holder, "holderCode" to holderCode))

    private fun codeInUse(code: String) = ApiException(CoaErrorCode.COA_CODE_IN_USE, mapOf("account" to code))

    private fun find(id: UUID): Account = accounts.find(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun response(account: Account) =
        AccountResponse.of(account, accounts.lineCounts(listOf(account.id))[account.id] ?: 0, defaultsOf(listOf(account)))

    /** The default values the [page] names, one lookup per kind (UC-COA-002, UC-COA-003). */
    private fun defaultsOf(page: List<Account>): Map<DimensionKind, Map<UUID, DimensionRef>> =
        dimensions.findAll(DEFAULTS.associate { (kind, field) -> kind to page.mapNotNull { field(it.settings()) } })

    /** UC-COA-004 step 4: a default that changes names an active value of its kind in the tenant (E8, E9; BR-DIM-002). */
    private fun checkDefaults(
        before: AccountSettings,
        after: AccountSettings,
    ) {
        DEFAULTS.forEach { (kind, field, name) ->
            val id = field(after) ?: return@forEach
            if (id == field(before)) return@forEach
            val value =
                dimensions.find(kind, listOf(id))[id]
                    ?: throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors = listOf(FieldError(name, FieldErrorCode.REFERENCE_NOT_FOUND)),
                    )
            if (!value.active) throw ApiException(CoaErrorCode.COA_DEFAULT_DIMENSION_INACTIVE, mapOf("field" to name, "code" to value.code))
        }
    }

    /** The settings as the audit log records them: a default by the value's code, so the log names it (UC-AUD-002). */
    private fun audited(settings: AccountSettings): Map<String, Any?> {
        val codes =
            DEFAULTS.associate { (kind, field, name) ->
                auditName(name) to field(settings)?.let { dimensions.find(kind, listOf(it))[it]?.code }
            }
        return settings.asMap().filterKeys { it !in DEFAULTS.map { d -> d.third } } + codes
    }

    /** `defaultCostCenterId` is recorded as `defaultCostCenter`: the log holds the code, not the id. */
    private fun auditName(field: String) = field.removeSuffix("Id")

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    private companion object {
        /** The three defaults: their kind, how to read them, and their field in the API. */
        val DEFAULTS: List<Triple<DimensionKind, (AccountSettings) -> UUID?, String>> =
            listOf(
                Triple(DimensionKind.COST_CENTER, { it.defaultCostCenterId }, "defaultCostCenterId"),
                Triple(DimensionKind.BUSINESS_LINE, { it.defaultBusinessLineId }, "defaultBusinessLineId"),
                Triple(DimensionKind.PROJECT, { it.defaultProjectId }, "defaultProjectId"),
            )

        /** The code length of the level below a parent's (BR-COA-001: lengths 1, 2, 3, 5, 7, 9). A posting account has none. */
        val AUDITED_ON_CREATE =
            setOf(
                "requireCostCenter",
                "requireBusinessLine",
                "requireProject",
                "defaultCostCenter",
                "defaultBusinessLine",
                "defaultProject",
            )

        val BALANCE_SHEET = setOf(AccountFamily.ASSET, AccountFamily.LIABILITY, AccountFamily.EQUITY)

        val NEXT_LENGTH = mapOf(1 to 2, 2 to 3, 3 to 5, 5 to 7, 7 to 9)
        const val POSTING_LENGTH = 9
    }
}
