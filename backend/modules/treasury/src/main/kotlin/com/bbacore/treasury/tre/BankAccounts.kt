package com.bbacore.treasury.tre

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.ControlledAccounts
import com.bbacore.org.api.BankInstitutions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.PermissionCatalog
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.rec.StatementFormatResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

// ---- codes ------------------------------------------------------------------------------------------------------------------

/**
 * Registry: PERMISSIONS.md, "TRE". [TrePermissions] holds the same codes as constants. `bank.approve` and `bank.reconcile` are the
 * reconciliation's (increment 10a, UC-TRE-009..025).
 */
internal enum class TrePermission(
    override val code: String,
) : PermissionCode {
    BANK_APPROVE(TrePermissions.BANK_APPROVE),
    BANK_READ(TrePermissions.BANK_READ),
    BANK_RECONCILE(TrePermissions.BANK_RECONCILE),
    BANK_ACCOUNT_CREATE(TrePermissions.BANK_ACCOUNT_CREATE),
    BANK_ACCOUNT_UPDATE(TrePermissions.BANK_ACCOUNT_UPDATE),
    BANK_MOVEMENT_CREATE(TrePermissions.BANK_MOVEMENT_CREATE),
    BANK_MOVEMENT_VOID(TrePermissions.BANK_MOVEMENT_VOID),
    CASH_FLOW_MAP_UPDATE(TrePermissions.CASH_FLOW_MAP_UPDATE),
    CASH_FLOW_PLAN_READ(TrePermissions.CASH_FLOW_PLAN_READ),
    CASH_FLOW_PLAN_UPDATE(TrePermissions.CASH_FLOW_PLAN_UPDATE),

    /**
     * `report.read` is registered under REP (PERMISSIONS.md) and declared there by `reporting`, which treasury cannot depend on. It
     * is named here too because UC-TRE-026 and UC-TRE-027 ask for it and the application of this module's own tests must start
     * (an endpoint cannot ask for a code no catalog on its classpath declares); the registry keeps it as one row.
     */
    REPORT_READ(TrePermissions.REPORT_READ),
}

internal object TrePermissions {
    const val BANK_APPROVE = "bank.approve"
    const val BANK_READ = "bank.read"
    const val BANK_RECONCILE = "bank.reconcile"
    const val BANK_ACCOUNT_CREATE = "bank_account.create"
    const val BANK_ACCOUNT_UPDATE = "bank_account.update"
    const val BANK_MOVEMENT_CREATE = "bank_movement.create"
    const val BANK_MOVEMENT_VOID = "bank_movement.void"

    /** Slice 18e (UC-TRE-028..031, BR-TRE-017): the rubros of cash flow and the map of accounts to them. */
    const val CASH_FLOW_MAP_UPDATE = "cash_flow_map.update"

    /** Slice 14g (UC-TRE-036..043, UC-REP-027, BR-TRE-021..024): the cash-flow planning, read and changed. */
    const val CASH_FLOW_PLAN_READ = "cash_flow_plan.read"
    const val CASH_FLOW_PLAN_UPDATE = "cash_flow_plan.update"

    /** Declared by `reporting`; the reads of the map (UC-TRE-026, UC-TRE-027) need it as the statement does. */
    const val REPORT_READ = "report.read"
}

/** Registry: ERROR_CODES.md, "TRE". */
internal enum class TreErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-TRE-002: a bank account with movements keeps its ledger account. */
    TRE_BANK_ACCOUNT_HAS_MOVEMENTS(409),

    /** BR-TRE-008: an inactive bank account that never had a movement takes no bank statement (UC-TRE-009 E11, 10a stage 2). */
    TRE_BANK_ACCOUNT_INACTIVE(409),

    /** BR-TRE-014: the gross is above the card receivables still unsettled (UC-TRE-015). */
    TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE(422),

    /** BR-TRE-014: the card settlement is not REGISTRADA (UC-TRE-018). */
    TRE_CARD_SETTLEMENT_STATUS_INVALID(409),

    /** BR-TRE-021: the commitment is not `PLANIFICADO` (UC-TRE-038 E5, UC-TRE-039 E3). */
    TRE_COMMITMENT_STATUS_INVALID(409),

    /** BR-TRE-017: the account is the cash (group 111) or lies under it: it takes no rubro of cash flow (UC-TRE-030). */
    TRE_CASH_FLOW_ACCOUNT_IS_CASH(422),

    /**
     * BR-TRE-013: the entry to void has a line matched in a closed reconciliation (every void, through ledger.api.EntryVoidHolds,
     * which ReconciliationVoidHolds implements).
     */
    TRE_ENTRY_RECONCILED(409),

    /** BR-TRE-015: what is recorded from a statement line does not agree with its amount (UC-TRE-012, UC-TRE-015). */
    TRE_LINE_AMOUNT_MISMATCH(422),

    /** BR-TRE-009, BR-TRE-011: a statement line named is not usable here. */
    TRE_LINE_STATUS_INVALID(409),

    /** BR-TRE-021, BR-TRE-022: the document named is not open, or not live (UC-TRE-039 E4, UC-TRE-040 E3). */
    TRE_OPEN_ITEM_NOT_OPEN(422),

    /** BR-TRE-021: the rubro named is inactive (UC-TRE-037 E3, UC-TRE-038 E4). */
    TRE_RUBRO_INACTIVE(422),

    /** BR-TRE-011: a book item named is not a live line of the bank's account in the month, or is matched (UC-TRE-011). */
    TRE_MATCH_ITEM_INVALID(422),

    /** BR-TRE-011: a match with an empty side, or many to many (UC-TRE-011). */
    TRE_MATCH_SHAPE_INVALID(422),

    /** BR-TRE-011: the match was already removed (UC-TRE-023). */
    TRE_MATCH_STATUS_INVALID(409),

    /** BR-TRE-011: the lines and the items of a match differ (UC-TRE-011). */
    TRE_MATCH_UNBALANCED(422),

    /** BR-TRE-006: the movement is not REGISTRADO (it was voided). */
    TRE_MOVEMENT_STATUS_INVALID(409),

    /** BR-TRE-012: a matched entry's document waits for an outside party (UC-TRE-013). */
    TRE_RECONCILIATION_DOCUMENT_PENDING(409),

    /** BR-TRE-012: opening plus lines is not the closing balance given (UC-TRE-013). */
    TRE_RECONCILIATION_LINES_INCOMPLETE(422),

    /** BR-TRE-012: a match names an entry voided since (UC-TRE-013). */
    TRE_RECONCILIATION_MATCH_VOIDED(409),

    /**
     * BR-TRE-018: another live document already holds the bank reference on the bank account as the same kind of voucher (every
     * document that claims one, through treasury.api.BankReferences).
     */
    TRE_REFERENCE_DUPLICATE(409),

    /** BR-TRE-012: a later statement is closed or has a match (UC-TRE-024). */
    TRE_RECONCILIATION_NOT_LAST(409),

    /** BR-TRE-012: book balance less unmatched items plus unmatched lines is not the closing balance (UC-TRE-013). */
    TRE_RECONCILIATION_UNBALANCED(422),

    /** BR-TRE-012: who closed the reconciliation cannot reopen it (UC-TRE-024). */
    TRE_REOPEN_BY_CLOSER(422),

    /** BR-TRE-014 as revised (slice 14f): the commission plus the IVA withheld leave the bank nothing (UC-TRE-015 E10). */
    TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH(422),

    /** BR-TRE-009: a running balance does not follow from the line before (UC-TRE-009). */
    TRE_STATEMENT_BALANCE_CHAIN(422),

    /** BR-TRE-009: the month is before the account's first statement (UC-TRE-009). */
    TRE_STATEMENT_BEFORE_FIRST(409),

    /** BR-TRE-010: lines already imported (UC-TRE-009). */
    TRE_STATEMENT_LINE_DUPLICATE(409),

    /** BR-TRE-009: no statement for the month before (UC-TRE-009). */
    TRE_STATEMENT_PREVIOUS_MISSING(409),

    /** BR-TRE-011, BR-TRE-012: the previous month's statement is not closed. */
    TRE_STATEMENT_PREVIOUS_OPEN(409),

    /** BR-TRE-009, BR-TRE-011, BR-TRE-012: the action is not allowed in the statement's status. */
    TRE_STATEMENT_STATUS_INVALID(409),

    /** BR-COA-007: a role the card settlement posts by has no account (UC-TRE-015). */
    TRE_SYSTEM_ACCOUNT_MISSING(422),
    ;

    override val code: String get() = name
}

@Component
internal class TrePermissionCatalog : PermissionCatalog {
    override val permissions = TrePermission.entries
}

// ---- models -----------------------------------------------------------------------------------------------------------------

/** The bank's account kinds (glossary). */
internal enum class BankAccountType { MONETARIA, AHORRO }

@Schema(description = "The ledger account a bank account books on")
internal data class LedgerAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
    val status: String,
)

@Schema(description = "A bank account of the company (UC-TRE-001, UC-TRE-002)")
internal data class BankAccountResponse(
    val id: UUID,
    val name: String,
    val bankName: String,
    @field:Schema(description = "A code of the list of banks (BR-PAY-042); null until set") val bankCode: String?,
    val accountType: BankAccountType,
    val accountNumber: String,
    @field:Schema(description = "`GTQ` only for now (BR-TRE-002)") val currency: String,
    val ledgerAccount: LedgerAccountRef,
    val active: Boolean,
    @field:Schema(description = "Once true, the ledger account never changes (BR-TRE-002)") val hasMovements: Boolean,
    @field:Schema(description = "The CSV mapping the account's last CSV import saved (UC-TRE-009), or null")
    val statementFormat: StatementFormatResponse?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

@Schema(description = "The body of UC-TRE-003 and UC-TRE-004")
internal data class BankAccountRequest(
    @field:Schema(maxLength = 80) val name: String?,
    @field:Schema(maxLength = 80) val bankName: String?,
    @field:Schema(description = "A code of the list of banks (BR-PAY-042)") val bankCode: String? = null,
    val accountType: BankAccountType?,
    @field:Schema(maxLength = 30, pattern = "^[0-9]([0-9 -]*[0-9])?$") val accountNumber: String?,
    @field:Schema(description = "Create only; `GTQ`") val currency: String?,
    val ledgerAccountId: UUID?,
    @field:Schema(description = "Change only") val active: Boolean?,
)

/** The fields of a create (every one) or of a change (only those sent). */
internal class BankAccountValues(
    val name: String? = null,
    val bankName: String? = null,
    val accountType: BankAccountType? = null,
    val accountNumber: String? = null,
    val ledgerAccountId: UUID? = null,
    val active: Boolean? = null,
    val bankCode: String? = null,
)

// ---- service ----------------------------------------------------------------------------------------------------------------

/**
 * UC-TRE-001..004: the company's bank accounts. Plain SQL over one small table; the ledger account is checked through
 * `ledger.api.Accounts`, read shared, so its status cannot change under the write (BR-TRE-002).
 */
@Service
internal class BankAccountService(
    private val jdbc: JdbcClient,
    private val accounts: Accounts,
    /** Since slice 12a stage 3: the accounts of `inventory`'s nodes and products (BR-INV-015, BR-TRE-007 as widened). */
    private val controlled: List<ControlledAccounts>,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val json: JsonMapper,
) {
    private class Row(
        val id: UUID,
        val name: String,
        val bankName: String,
        val bankCode: String?,
        val accountType: BankAccountType,
        val accountNumber: String,
        val currency: String,
        val ledgerAccountId: UUID,
        val active: Boolean,
        val hasMovements: Boolean,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** UC-TRE-001. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        text: String?,
        active: Boolean?,
    ): ListResponse<BankAccountResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        active?.let {
            conditions += "active = :active"
            params["active"] = it
        }
        text?.let {
            conditions +=
                "(" + listOf("name", "bank_name", "account_number").joinToString(" OR ") { c -> "${folded(c)} LIKE :q ESCAPE '\\'" } + ")"
            params["q"] = like(fold(it))
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "name" -> "name"
                        "bankName" -> "bank_name"
                        else -> error("not a sortable field: ${key.field}")
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM bank_account WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM bank_account WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return ListResponse(
            responses(rows.take(request.size)),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-TRE-002. */
    @Transactional(readOnly = true)
    fun get(id: UUID): BankAccountResponse = responses(listOf(find(id, lock = false) ?: throw notFound())).single()

    /** UC-TRE-003. [values] holds every field. */
    @Transactional
    fun create(
        values: BankAccountValues,
        session: CurrentSession,
    ): BankAccountResponse {
        val ledgerAccountId = checkNotNull(values.ledgerAccountId)
        val errors =
            listOfNotNull(
                ledgerError(ledgerAccountId, except = null),
                numberError(checkNotNull(values.bankName), checkNotNull(values.accountNumber), except = null),
            )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        try {
            jdbc
                .sql(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, bank_code, account_type, account_number, " +
                        "ledger_account_id, created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :name, :bank, :bankCode, :type, :number, :ledger, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("name", values.name)
                .param("bank", values.bankName)
                .param("bankCode", values.bankCode)
                .param("type", values.accountType?.name)
                .param("number", values.accountNumber)
                .param("ledger", ledgerAccountId)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "bank_account.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "name" to values.name,
                        "bankName" to values.bankName,
                        "bankCode" to values.bankCode,
                        "accountNumber" to values.accountNumber,
                        "ledgerAccount" to accounts.find(listOf(ledgerAccountId))[ledgerAccountId]?.code,
                    ),
            ),
        )
        return get(id)
    }

    /** UC-TRE-004. [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: BankAccountValues,
        session: CurrentSession,
    ): BankAccountResponse {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val changes =
            listOfNotNull(
                values.name?.takeIf { it != row.name }?.let { Triple("name", "name", it) },
                values.bankName?.takeIf { it != row.bankName }?.let { Triple("bankName", "bank_name", it) },
                values.bankCode?.takeIf { it != row.bankCode }?.let { Triple("bankCode", "bank_code", it) },
                values.accountType?.takeIf { it != row.accountType }?.let { Triple("accountType", "account_type", it.name) },
                values.accountNumber?.takeIf { it != row.accountNumber }?.let { Triple("accountNumber", "account_number", it) },
                values.ledgerAccountId?.takeIf { it != row.ledgerAccountId }?.let { Triple("ledgerAccountId", "ledger_account_id", it) },
                values.active?.takeIf { it != row.active }?.let { Triple("active", "active", it) },
            )
        if (changes.isEmpty()) return responses(listOf(row)).single() // A1
        if (row.hasMovements && values.ledgerAccountId != null && values.ledgerAccountId != row.ledgerAccountId) {
            throw ApiException(TreErrorCode.TRE_BANK_ACCOUNT_HAS_MOVEMENTS) // E6, BR-TRE-002
        }
        val bank = values.bankName ?: row.bankName
        val number = values.accountNumber ?: row.accountNumber
        // An account that stays or becomes active is checked against the other active ones (BR-TRE-002); reactivating one whose
        // ledger account or number another account took meanwhile is refused.
        val active = values.active ?: row.active
        val reactivated = active && !row.active
        val ledger = values.ledgerAccountId ?: row.ledgerAccountId
        // A new ledger account is always checked (it exists, is a posting asset account, is active); whether another account holds
        // it, and the number, only matter for an account that stays or becomes active (db-reviewer 2026-11-21, W3).
        val errors =
            listOfNotNull(
                if (ledger != row.ledgerAccountId || reactivated) ledgerError(ledger, except = id, active = active) else null,
                numberError(bank, number, except = id).takeIf {
                    active && (reactivated || values.bankName != null || values.accountNumber != null)
                },
            )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        try {
            val updated =
                jdbc
                    .sql(
                        "UPDATE bank_account SET ${(
                            changes.map { "${it.second} = :${it.second}" } +
                                listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1")
                        ).joinToString()} " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).params(
                        changes.associate { it.second to it.third } +
                            mapOf(
                                "updatedAt" to clock.instant().toSqlTimestamp(),
                                "updatedBy" to session.userId,
                                "tenant" to TenantContext.require(),
                                "id" to id,
                                "version" to row.version,
                            ),
                    ).update()
            check(updated == 1) { "the bank account was locked, so the conditional update must find it" }
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        val codes = accounts.find(listOf(row.ledgerAccountId) + listOfNotNull(values.ledgerAccountId)).mapValues { it.value.code }

        fun shown(
            field: String,
            value: Any?,
        ): Any? = if (field == "ledgerAccountId") codes[value as UUID] ?: value.toString() else value
        val before =
            mapOf(
                "name" to row.name,
                "bankName" to row.bankName,
                "bankCode" to row.bankCode,
                "accountType" to row.accountType.name,
                "accountNumber" to row.accountNumber,
                "ledgerAccountId" to row.ledgerAccountId,
                "active" to row.active,
            )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "bank_account.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("name" to row.name) + changes.associate { it.first to shown(it.first, before[it.first]) },
                after = mapOf("name" to row.name) + changes.associate { it.first to shown(it.first, it.third) },
            ),
        )
        return get(id)
    }

    /**
     * BR-TRE-002: a posting, active asset account that no other bank account names while active or with movements. An inactive
     * account ([active] false) may share it with another inactive one without movements, never with one that has movements.
     */
    private fun ledgerError(
        id: UUID,
        except: UUID?,
        active: Boolean = true,
    ): FieldError? {
        val account: AccountRef? = accounts.find(listOf(id), forShare = true)[id]
        val code =
            when {
                account == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                account.role != "POSTING" || account.family != "ASSET" -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                // BR-TRE-007: not a controlled account (the bank's own role aside); since slice 12a stage 3 not an item's (BR-INV-015).
                (account.systemRoles - BANK_ROLE).isNotEmpty() || account.subledgerGroup -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                controlled.any { id in it.controlledAmong(listOf(id)) } -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                account.status != "ACTIVE" -> FieldErrorCode.REFERENCE_INACTIVE
                taken(if (active) TAKEN_BY_ACTIVE_OR_USED else TAKEN_BY_USED, id, except) -> FieldErrorCode.NOT_UNIQUE
                else -> null
            }
        return code?.let { FieldError(LEDGER_ACCOUNT_ID, it) }
    }

    /** BR-TRE-002: a number once per bank among the active accounts, whatever the spaces and dashes or the bank name's case. */
    private fun numberError(
        bankName: String,
        accountNumber: String,
        except: UUID?,
    ): FieldError? =
        FieldError(ACCOUNT_NUMBER, FieldErrorCode.NOT_UNIQUE).takeIf {
            jdbc
                .sql(
                    "SELECT count(*) FROM bank_account WHERE tenant_id = :tenant AND active AND lower(bank_name) = lower(:bank) " +
                        "AND translate(account_number, ' -', '') = translate(:number, ' -', '') AND id IS DISTINCT FROM :except",
                ).param("tenant", TenantContext.require())
                .param("bank", bankName)
                .param("number", accountNumber)
                .param("except", except)
                .query(Long::class.java)
                .single() > 0
        }

    private fun taken(
        condition: String,
        value: Any,
        except: UUID?,
    ): Boolean =
        jdbc
            .sql("SELECT count(*) FROM bank_account WHERE tenant_id = :tenant AND $condition AND id IS DISTINCT FROM :except")
            .param("tenant", TenantContext.require())
            .param("value", value)
            .param("except", except)
            .query(Long::class.java)
            .single() > 0

    private fun duplicateOf(duplicate: DuplicateKeyException): ApiException {
        val field = if (duplicate.message.orEmpty().contains("bank_account_ledger_account_uq")) LEDGER_ACCOUNT_ID else ACCOUNT_NUMBER
        return ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, FieldErrorCode.NOT_UNIQUE)))
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM bank_account WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            name = rs.getString("name"),
            bankName = rs.getString("bank_name"),
            bankCode = rs.getString("bank_code"),
            accountType = BankAccountType.valueOf(rs.getString("account_type")),
            accountNumber = rs.getString("account_number"),
            currency = rs.getString("currency"),
            ledgerAccountId = rs.getObject("ledger_account_id", UUID::class.java),
            active = rs.getBoolean("active"),
            hasMovements = rs.getBoolean("has_movements"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private fun responses(rows: List<Row>): List<BankAccountResponse> {
        val found = accounts.find(rows.map { it.ledgerAccountId })
        // UC-TRE-002 (10a): the CSV mapping saved by each account's last CSV import.
        val formats =
            if (rows.isEmpty()) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT bank_account_id, format::text AS format FROM bank_statement_format WHERE tenant_id = :tenant " +
                            "AND bank_account_id = ANY(:ids) ORDER BY bank_account_id",
                    ).param("tenant", TenantContext.require())
                    .param("ids", SqlArrayValue("uuid", *rows.map { it.id }.toTypedArray()))
                    .query { rs, _ ->
                        rs.getObject("bank_account_id", UUID::class.java) to
                            json.readValue(rs.getString("format"), StatementFormatResponse::class.java)
                    }.list()
                    .toMap()
            }
        return rows.map { row ->
            val account = checkNotNull(found[row.ledgerAccountId])
            BankAccountResponse(
                id = row.id,
                name = row.name,
                bankName = row.bankName,
                bankCode = row.bankCode,
                accountType = row.accountType,
                accountNumber = row.accountNumber,
                currency = row.currency,
                ledgerAccount = LedgerAccountRef(account.id, account.code, account.name, account.status),
                active = row.active,
                hasMovements = row.hasMovements,
                statementFormat = formats[row.id],
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "bank_account"
        const val LEDGER_ACCOUNT_ID = "ledgerAccountId"
        const val ACCOUNT_NUMBER = "accountNumber"
        private const val BANK_ROLE = "BANK"
        private const val TAKEN_BY_ACTIVE_OR_USED = "(active OR has_movements) AND ledger_account_id = :value"
        private const val TAKEN_BY_USED = "has_movements AND ledger_account_id = :value"
        private const val COLUMNS =
            "id, name, bank_name, bank_code, account_type, account_number, currency, ledger_account_id, active, has_movements, " +
                "version, created_at, created_by, updated_at, updated_by"
        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u')

        fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

        fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

        fun folded(column: String) = "translate(lower(coalesce($column, '')), 'áéíóúü', 'aeiouu')"
    }
}

// ---- controller -------------------------------------------------------------------------------------------------------------

/**
 * BR-TRE-007, the ledger's side (UC-COA-007 E6): a system role other than `BANK` cannot name a bank account's ledger account,
 * active or not, and the receivables, suppliers or inventory role cannot name an account beside one.
 */
@Component
internal class BankAccountHolds(
    private val jdbc: JdbcClient,
) : AccountHolds {
    override fun holder(
        role: String,
        accountId: UUID,
    ): String? {
        if (role == "BANK") return null
        val held =
            jdbc
                .sql(
                    "SELECT EXISTS (SELECT 1 FROM bank_account b WHERE b.tenant_id = :tenant AND b.ledger_account_id = :id) OR " +
                        "(:subledger AND EXISTS (SELECT 1 FROM bank_account b JOIN account l ON l.tenant_id = b.tenant_id " +
                        "AND l.id = b.ledger_account_id JOIN account a ON a.tenant_id = l.tenant_id AND a.parent_id = l.parent_id " +
                        "WHERE b.tenant_id = :tenant AND a.id = :id))",
                ).param("tenant", TenantContext.require())
                .param("id", accountId)
                .param("subledger", role in SUBLEDGER_ROLES)
                .query(Boolean::class.java)
                .single()
        return if (held) "BANK_ACCOUNT" else null
    }

    /** [holder] for many accounts in one statement: each account of [accountIds] the bank accounts hold against [role]. */
    override fun heldAmong(
        role: String,
        accountIds: Collection<UUID>,
    ): Set<UUID> {
        if (role == "BANK" || accountIds.isEmpty()) return emptySet()
        return jdbc
            .sql(
                "SELECT a.id FROM account a WHERE a.tenant_id = :tenant AND a.id IN (:ids) AND (EXISTS (SELECT 1 FROM bank_account b " +
                    "WHERE b.tenant_id = a.tenant_id AND b.ledger_account_id = a.id) OR (:subledger AND EXISTS (SELECT 1 " +
                    "FROM bank_account b " +
                    "JOIN account l ON l.tenant_id = b.tenant_id AND l.id = b.ledger_account_id WHERE b.tenant_id = a.tenant_id " +
                    "AND l.parent_id = a.parent_id))) ORDER BY a.id",
            ).param("tenant", TenantContext.require())
            .param("ids", accountIds.toSet())
            .param("subledger", role in SUBLEDGER_ROLES)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()
            .toSet()
    }

    private companion object {
        val SUBLEDGER_ROLES = setOf("RECEIVABLES", "SUPPLIERS", "INVENTORY")
    }
}

@RestController
@RequestMapping("/api/v1/bank-accounts")
@Tag(name = "TRE")
internal class BankAccountController(
    private val bankAccounts: BankAccountService,
    private val idempotency: Idempotency,
) {
    // UC-TRE-001: offset paging, filters q and active, sortable by name (default) and bankName.
    private val listSpec = ListSpec(sortable = setOf("name", "bankName"), defaultSort = listOf(SortKey("name")), filters = setOf(Q, ACTIVE))

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping
    @Operation(operationId = "listBankAccounts", summary = "UC-TRE-001: List the company's bank accounts")
    @Parameter(name = Q, `in` = ParameterIn.QUERY, description = "Name, bank or number", schema = Schema(type = "string", maxLength = 50))
    @Parameter(name = ACTIVE, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`name`, `bankName`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<BankAccountResponse> {
        val list = listSpec.parse(request.parameterMap)
        val q = list.filter(Q)
        if (q.size > 1) throw invalid(Q)
        val text =
            q.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            }
        val active =
            list.filter(ACTIVE).let { values ->
                when {
                    values.isEmpty() -> null
                    values.size == 1 && values[0] in setOf("true", "false") -> values[0] == "true"
                    else -> throw invalid(ACTIVE)
                }
            }
        return bankAccounts.list(list, text, active)
    }

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getBankAccount", summary = "UC-TRE-002: See a bank account")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<BankAccountResponse> = answer(bankAccounts.get(uuid(id)))

    @RequiresPermission(TrePermissions.BANK_ACCOUNT_CREATE)
    @PostMapping
    @Operation(
        operationId = "createBankAccount",
        summary = "UC-TRE-003: Register a bank account",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new bank account",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = BankAccountResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BankAccountRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", "/api/v1/bank-accounts", body, session.userId) {
                val created = bankAccounts.create(values, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/bank-accounts/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(TrePermissions.BANK_ACCOUNT_UPDATE)
    @PatchMapping("/{id}")
    @Operation(operationId = "updateBankAccount", summary = "UC-TRE-004: Change or deactivate a bank account")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BankAccountRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BankAccountResponse> {
        val accountId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(bankAccounts.update(accountId, version, read(body, create = false), session))
    }

    /** UC-TRE-003 E2, UC-TRE-004 E2: on a create every field but `currency` is required; on a change `currency` is unknown. */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): BankAccountValues {
        val accepted =
            if (create) {
                arrayOf(NAME, BANK_NAME, BANK_CODE, ACCOUNT_TYPE, ACCOUNT_NUMBER, CURRENCY, LEDGER_ACCOUNT_ID)
            } else {
                arrayOf(NAME, BANK_NAME, BANK_CODE, ACCOUNT_TYPE, ACCOUNT_NUMBER, LEDGER_ACCOUNT_ID, ACTIVE)
            }
        val fields = JsonBody.of(body, *accepted)
        val extra = mutableListOf<FieldError>()

        fun text(
            field: String,
            max: Int,
            pattern: Regex? = null,
        ): String? =
            if (create) {
                fields.string(field, required = true, maxLength = max, trim = true, singleLine = true, pattern = pattern)
            } else {
                fields.patchString(field, nullable = false, maxLength = max, trim = true, singleLine = true, pattern = pattern)?.value
            }
        val name = text(NAME, 80)
        val bankName = text(BANK_NAME, 80)
        val bankCode =
            (if (fields.has(BANK_CODE)) fields.string(BANK_CODE, required = true, maxLength = 20, trim = true) else null)?.also {
                if (!BankInstitutions.isKnown(it)) {
                    extra +=
                        FieldError(
                            BANK_CODE,
                            FieldErrorCode.NOT_ALLOWED_VALUE,
                            mapOf(
                                "allowed" to
                                    BankInstitutions.all.map { b ->
                                        b.code
                                    },
                            ),
                        )
                }
            }
        val accountNumber = text(ACCOUNT_NUMBER, 30, NUMBER_FORMAT)
        val type =
            (if (create || fields.has(ACCOUNT_TYPE)) fields.string(ACCOUNT_TYPE, required = true, maxLength = 20) else null)?.let { value ->
                BankAccountType.entries.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(
                                ACCOUNT_TYPE,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf(
                                    "allowed" to BankAccountType.entries.map { it.name },
                                ),
                            )
                    }
            }
        if (create && fields.has(CURRENCY)) {
            fields.string(CURRENCY, required = true, maxLength = 3)?.takeIf { it != "GTQ" }?.let {
                extra += FieldError(CURRENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf("GTQ")))
            }
        }
        val ledger = if (create || fields.has(LEDGER_ACCOUNT_ID)) fields.uuid(LEDGER_ACCOUNT_ID) else null
        val active = if (create) null else fields.patchBoolean(ACTIVE)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return BankAccountValues(name, bankName, type, accountNumber, ledger, active, bankCode)
    }

    private fun answer(account: BankAccountResponse): ResponseEntity<BankAccountResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(account.version)).body(account)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val Q = "q"
        const val ACTIVE = "active"
        const val NAME = "name"
        const val BANK_NAME = "bankName"
        const val BANK_CODE = "bankCode"
        const val ACCOUNT_TYPE = "accountType"
        const val ACCOUNT_NUMBER = "accountNumber"
        const val CURRENCY = "currency"
        const val LEDGER_ACCOUNT_ID = "ledgerAccountId"
        const val MAX_Q = 50
        val NUMBER_FORMAT = Regex("^[0-9]([0-9 -]*[0-9])?$")
    }
}
