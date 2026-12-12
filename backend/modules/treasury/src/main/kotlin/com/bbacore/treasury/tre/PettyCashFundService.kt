package com.bbacore.treasury.tre

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.PettyCashFundHolds
import com.bbacore.treasury.api.PettyCashFundRef
import com.bbacore.treasury.api.PettyCashFunds
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * UC-TRE-032..035 (slice 14c-3; BR-TRE-019, c-108 c): the company's petty-cash funds, and `treasury.api.PettyCashFunds` for the
 * documents of `purchasing` that name one. A fund is a cash account (a posting account under 111 that no bank account, system role or
 * other fund holds, requiring no dimension) with a branch, a custodian (a company user) and an authorised amount; it closes at a
 * ledger balance of 0 with nothing open. Plain SQL under the fund's own lock; the database keeps the same rules (migration
 * `tre_petty_cash_fund`: `petty_cash_fund_guard`, and `petty_cash_fund_voucher_guard` of `pay_petty_cash` for what purchasing holds).
 */
@Service
internal class PettyCashFundService(
    private val jdbc: JdbcClient,
    private val accounts: Accounts,
    private val dimensions: Dimensions,
    private val actors: ActorDirectory,
    private val holds: List<PettyCashFundHolds>,
    private val audit: AuditWriter,
    private val clock: Clock,
) : PettyCashFunds {
    private class Row(
        val id: UUID,
        val name: String,
        val accountId: UUID,
        val branchId: UUID,
        val custodianUserId: UUID,
        val amount: Long,
        val status: PettyCashFundStatus,
        val balance: Long,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    // ---- UC-TRE-032, UC-TRE-033 ---------------------------------------------------------------------------------------------------

    /** UC-TRE-032. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        status: PettyCashFundStatus?,
        custodian: UUID?,
    ): ListResponse<PettyCashFundResponse> {
        val conditions = mutableListOf("f.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        status?.let {
            conditions += "f.status = :status"
            params["status"] = it.name
        }
        custodian?.let {
            conditions += "f.custodian_user_id = :custodian"
            params["custodian"] = it
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "name" -> "f.name"
                        "amount" -> "f.amount"
                        else -> error("not a sortable field: ${key.field}")
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", f.id"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM petty_cash_fund f WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-TRE-033. */
    @Transactional(readOnly = true)
    fun get(id: UUID): PettyCashFundResponse = responses(listOf(findRow(id, lock = false) ?: throw notFound())).single()

    // ---- UC-TRE-034 ---------------------------------------------------------------------------------------------------------------

    /** UC-TRE-034: [values] holds every field but the status. */
    @Transactional
    fun create(
        values: PettyCashFundValues,
        session: CurrentSession,
    ): PettyCashFundResponse {
        val accountId = checkNotNull(values.accountId)
        val branchId = checkNotNull(values.branchId)
        val custodian = checkNotNull(values.custodianUserId)
        val errors =
            listOfNotNull(
                accountError(accountId),
                branchError(branchId),
                custodianError(custodian),
            )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        try {
            jdbc
                .sql(
                    "INSERT INTO petty_cash_fund (id, tenant_id, name, account_id, branch_id, custodian_user_id, amount, " +
                        "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :name, :account, :branch, :custodian, " +
                        ":amount, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("name", values.name)
                .param("account", accountId)
                .param("branch", branchId)
                .param("custodian", custodian)
                .param("amount", values.amount)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "petty_cash_fund.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "name" to values.name,
                        "account" to accounts.find(listOf(accountId))[accountId]?.code,
                        "branchId" to branchId,
                        "custodianUserId" to custodian,
                        "amount" to values.amount,
                        "status" to PettyCashFundStatus.ACTIVO.name,
                    ),
            ),
        )
        return get(id)
    }

    // ---- UC-TRE-035 ---------------------------------------------------------------------------------------------------------------

    /** UC-TRE-035: [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: PettyCashFundValues,
        session: CurrentSession,
    ): PettyCashFundResponse {
        val row = findRow(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.status ==
            PettyCashFundStatus.CERRADO
        ) {
            throw ApiException(PettyCashErrorCode.TRE_FUND_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        val changes =
            listOfNotNull(
                values.name?.takeIf { it != row.name }?.let { Triple("name", "name", it) },
                values.custodianUserId?.takeIf { it != row.custodianUserId }?.let { Triple("custodianUserId", "custodian_user_id", it) },
                values.amount?.takeIf { it != row.amount }?.let { Triple("amount", "amount", it) },
                values.status?.takeIf { it != row.status }?.let { Triple("status", "status", it.name) },
            )
        if (changes.isEmpty()) return responses(listOf(row)).single() // A1
        val errors = listOfNotNull(values.custodianUserId?.takeIf { it != row.custodianUserId }?.let { custodianError(it) })
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val open = holds.sumOf { it.openVouchers(id) }
        if (values.amount != null &&
            values.amount < open
        ) {
            throw ApiException(PettyCashErrorCode.TRE_FUND_AMOUNT_BELOW_OPEN, mapOf("open" to open))
        }
        // E9: the custodian never approves what replenishes the fund, so who it is does not change around an approval or a voucher
        // (BR-APR-007, BR-PAY-048); the database refuses the same change (petty_cash_fund_voucher_guard).
        if (values.custodianUserId != null &&
            values.custodianUserId != row.custodianUserId &&
            (open > 0 || holds.any { it.hasPendingDocuments(id) })
        ) {
            throw ApiException(PettyCashErrorCode.TRE_FUND_CUSTODIAN_LOCKED)
        }
        if (values.status == PettyCashFundStatus.CERRADO) {
            if (row.balance != 0L) throw ApiException(PettyCashErrorCode.TRE_FUND_BALANCE_OPEN, mapOf("balance" to row.balance))
            if (open > 0 || holds.any { it.hasPendingDocuments(id) }) throw ApiException(PettyCashErrorCode.TRE_FUND_HAS_OPEN_DOCUMENTS)
        }
        try {
            val updated =
                jdbc
                    .sql(
                        "UPDATE petty_cash_fund SET ${(
                            changes.map { "${it.second} = :${it.second}" } +
                                listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1")
                        ).joinToString()} WHERE tenant_id = :tenant AND id = :id AND version = :version",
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
            check(updated == 1) { "the fund was locked, so the conditional update must find it" }
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        val closed = values.status == PettyCashFundStatus.CERRADO
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = if (closed) "petty_cash_fund.close" else "petty_cash_fund.update",
                entityType = ENTITY,
                entityId = id,
                before =
                    mapOf(
                        "name" to row.name,
                        "custodianUserId" to row.custodianUserId,
                        "amount" to row.amount,
                        "status" to row.status.name,
                    ),
                after =
                    mapOf(
                        "name" to (values.name ?: row.name),
                        "custodianUserId" to (values.custodianUserId ?: row.custodianUserId),
                        "amount" to (values.amount ?: row.amount),
                        "status" to (values.status ?: row.status).name,
                    ),
            ),
        )
        return get(id)
    }

    // ---- treasury.api.PettyCashFunds ----------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    override fun find(id: UUID): PettyCashFundRef? = findRow(id, lock = false)?.toRef()

    @Transactional
    override fun lock(id: UUID): PettyCashFundRef? = findRow(id, lock = true)?.toRef()

    @Transactional
    override fun lockAll(ids: Collection<UUID>): Map<UUID, PettyCashFundRef> =
        ids
            .distinct()
            .sorted()
            .mapNotNull { findRow(it, lock = true)?.toRef() }
            .associateBy { it.id }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private fun Row.toRef() = PettyCashFundRef(id, name, accountId, branchId, custodianUserId, amount, status.name, balance)

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    /** BR-TRE-019: an active posting account under 111 that no bank account, system role or other fund holds and that requires no dimension. */
    private fun accountError(id: UUID): FieldError? {
        val account = accounts.find(listOf(id), forShare = true)[id] ?: return FieldError(ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        val bankLedger =
            jdbc
                .sql("SELECT EXISTS (SELECT 1 FROM bank_account WHERE tenant_id = :tenant AND ledger_account_id = :id)")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(Boolean::class.java)
                .single()
        val code =
            when {
                account.role != "POSTING" ||
                    !account.code.startsWith(CASH_GROUP) ||
                    bankLedger ||
                    account.systemRoles.isNotEmpty() ||
                    account.subledgerGroup ||
                    account.requiredDimensions.isNotEmpty() -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                account.status != "ACTIVE" -> FieldErrorCode.REFERENCE_INACTIVE
                else -> null
            }
        return code?.let { FieldError(ACCOUNT_ID, it) }
    }

    private fun branchError(id: UUID): FieldError? {
        val branch =
            dimensions.find(DimensionKind.BRANCH, listOf(id), forShare = true)[id]
                ?: return FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        return if (branch.active) null else FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_INACTIVE)
    }

    /** The custodian is an active user of the company, read shared. */
    private fun custodianError(id: UUID): FieldError? {
        val active =
            jdbc
                .sql("SELECT active FROM app_user WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(Boolean::class.java)
                .optional()
                .orElse(null)
        return when (active) {
            null -> FieldError(CUSTODIAN_USER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            false -> FieldError(CUSTODIAN_USER_ID, FieldErrorCode.REFERENCE_INACTIVE)
            else -> null
        }
    }

    private fun duplicateOf(duplicate: DuplicateKeyException): ApiException {
        val text = duplicate.message.orEmpty()
        val field = if (text.contains("petty_cash_fund_account_uq")) ACCOUNT_ID else NAME
        return ApiException(
            GenericErrorCode.VALIDATION_FAILED,
            fieldErrors = listOf(FieldError(field, FieldErrorCode.NOT_UNIQUE)),
        )
    }

    private fun findRow(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM petty_cash_fund f WHERE f.tenant_id = :tenant AND f.id = :id" +
                    if (lock) " FOR NO KEY UPDATE OF f" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            name = rs.getString("name"),
            accountId = rs.getObject("account_id", UUID::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            custodianUserId = rs.getObject("custodian_user_id", UUID::class.java),
            amount = rs.getLong("amount"),
            status = PettyCashFundStatus.valueOf(rs.getString("status")),
            balance = rs.getLong("balance"),
            version = rs.getLong("version"),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = rs.getTimestamp("updated_at").toInstant(),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private fun responses(rows: List<Row>): List<PettyCashFundResponse> {
        if (rows.isEmpty()) return emptyList()
        val accountMap = accounts.find(rows.map { it.accountId }.distinct())
        val branchMap = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId }.distinct())
        val userIds = rows.map { it.custodianUserId }.distinct()
        val names = actors.namesOf(userIds)
        return rows.map { row ->
            val account = checkNotNull(accountMap[row.accountId]) { "a fund's account exists (a foreign key)" }
            val branch = checkNotNull(branchMap[row.branchId]) { "a fund's branch exists (a foreign key)" }
            PettyCashFundResponse(
                id = row.id,
                name = row.name,
                account = FundRefResponse(account.id, account.code, account.name),
                branch = FundRefResponse(branch.id, branch.code, branch.name),
                custodian = FundRefResponse(row.custodianUserId, null, names[row.custodianUserId] ?: row.custodianUserId.toString()),
                amount = row.amount,
                status = row.status,
                ledgerBalance = row.balance,
                openVouchers = holds.sumOf { it.openVouchers(row.id) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    companion object {
        const val ENTITY = "petty_cash_fund"
        const val NAME = "name"
        const val ACCOUNT_ID = "accountId"
        const val BRANCH_ID = "branchId"
        const val CUSTODIAN_USER_ID = "custodianUserId"
        private const val CASH_GROUP = "111"
        private const val COLUMNS =
            "f.id, f.name, f.account_id, f.branch_id, f.custodian_user_id, f.amount, f.status, f.version, f.created_at, f.created_by, " +
                "f.updated_at, f.updated_by, petty_cash_fund_balance(f.tenant_id, f.id) AS balance"
    }
}
