package com.bbacore.ledger.coa

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import jakarta.persistence.EntityManager
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

internal data class FamilyCount(
    val family: AccountFamily,
    val accounts: Int,
    val postingAccounts: Int,
)

/**
 * Every query runs in a transaction bound to the session's tenant, so RLS already limits it to that tenant
 * (ADR-0004). The tenant is in each condition as well: it is what the indexes start with, and a second line
 * of defence.
 */
@Repository
internal class AccountRepository(
    private val entityManager: EntityManager,
    private val jdbc: JdbcClient,
) {
    fun find(id: UUID): Account? =
        entityManager
            .createQuery("select a from Account a where a.id = :id and a.tenantId = :tenantId", Account::class.java)
            .setParameter("id", id)
            .setParameter("tenantId", TenantContext.require())
            .resultList
            .singleOrNull()

    /**
     * One page of the chart in code order, plus one row to know whether another page follows
     * (UC-COA-002). [sort] comes from the endpoint's whitelist, which has one field, `code`; the id is the
     * last key. The code column sorts in byte order, so a parent comes before its sub-accounts.
     */
    fun list(
        families: List<AccountFamily>,
        sort: List<SortKey>,
        offset: Int,
        limit: Int,
    ): List<Account> {
        val codeOrder = if (sort.single().descending) "desc" else "asc"
        val familyFilter = if (families.isEmpty()) "" else "and a.family in :families"
        val query =
            entityManager.createQuery(
                "select a from Account a where a.tenantId = :tenantId $familyFilter order by a.code $codeOrder, a.id asc",
                Account::class.java,
            )
        query.setParameter("tenantId", TenantContext.require())
        if (families.isNotEmpty()) query.setParameter("families", families)
        return query.setFirstResult(offset).setMaxResults(limit + 1).resultList
    }

    /**
     * Accounts and posting accounts per family (UC-COA-001). A plain count: about 364 rows per tenant and no
     * use case writes accounts yet (the use case's "Counts" line). Inactive accounts are counted.
     */
    fun countByFamily(): List<FamilyCount> =
        jdbc
            .sql(
                """
                SELECT family, count(*) AS accounts, count(*) FILTER (WHERE role = 'POSTING') AS posting_accounts
                FROM account
                WHERE tenant_id = :tenantId
                GROUP BY family
                ORDER BY family
                """.trimIndent(),
            ).param("tenantId", TenantContext.require())
            .query {
                row,
                _,
                ->
                FamilyCount(AccountFamily.valueOf(row.getString("family")), row.getInt("accounts"), row.getInt("posting_accounts"))
            }.list()

    /**
     * Saves the settings if the row is still at [expectedVersion], raising the version in the same statement
     * (API_CONVENTIONS.md, section 7). Returns false when someone changed the account first.
     */
    fun updateSettings(
        id: UUID,
        expectedVersion: Long,
        settings: AccountSettings,
        updatedAt: Instant,
        updatedBy: UUID,
    ): Boolean =
        entityManager
            .createQuery(
                """
                update Account a
                set a.budgetable = :budgetable, a.requireCostCenter = :requireCostCenter,
                    a.requireBusinessLine = :requireBusinessLine, a.requireProject = :requireProject,
                    a.defaultCostCenterId = :defaultCostCenterId, a.defaultBusinessLineId = :defaultBusinessLineId,
                    a.defaultProjectId = :defaultProjectId, a.partnerKind = :partnerKind,
                    a.updatedAt = :updatedAt, a.updatedBy = :updatedBy, a.version = a.version + 1
                where a.id = :id and a.tenantId = :tenantId and a.version = :expectedVersion
                """.trimIndent(),
            ).setParameter("budgetable", settings.budgetable)
            .setParameter("requireCostCenter", settings.requireCostCenter)
            .setParameter("requireBusinessLine", settings.requireBusinessLine)
            .setParameter("requireProject", settings.requireProject)
            .setParameter("defaultCostCenterId", settings.defaultCostCenterId)
            .setParameter("defaultBusinessLineId", settings.defaultBusinessLineId)
            .setParameter("defaultProjectId", settings.defaultProjectId)
            .setParameter("partnerKind", settings.partnerKind)
            .setParameter("updatedAt", updatedAt)
            .setParameter("updatedBy", updatedBy)
            .setParameter("id", id)
            .setParameter("tenantId", TenantContext.require())
            .setParameter("expectedVersion", expectedVersion)
            .executeUpdate() == 1

    /**
     * The journal lines of each of [ids], in any state and every period, from the counts kept beside the stored balances
     * (`account_period_balance.line_count`, db/COUNTERS.md C-002). An account with no lines is absent from the answer.
     */
    fun lineCounts(ids: Collection<UUID>): Map<UUID, Long> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                """
                SELECT account_id, sum(line_count) AS lines
                FROM account_period_balance
                WHERE tenant_id = :tenantId AND account_id = ANY(:ids)
                GROUP BY account_id
                ORDER BY account_id
                """.trimIndent(),
            ).param("tenantId", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { row, _ -> row.getObject("account_id", UUID::class.java) to row.getLong("lines") }
            .list()
            .toMap()
    }

    /** The code of an account whose code is [code] or begins with it, the first in code order; null when none (BR-COA-006). */
    fun firstCodeFrom(code: String): String? =
        jdbc
            .sql(
                """
                SELECT code FROM account
                WHERE tenant_id = :tenantId AND left(code, :length) = :code
                ORDER BY code
                LIMIT 1
                """.trimIndent(),
            ).param("tenantId", TenantContext.require())
            .param("length", code.length)
            .param("code", code)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /**
     * Inserts a company's own account (UC-COA-005 step 8) with its [settings] (A4) and returns its id. The application may name only
     * these columns: the database gives the rest their defaults, `origin` `COMPANY` among them (migration `V20261120130000`).
     */
    fun insert(
        parentId: UUID,
        code: String,
        name: String,
        role: AccountRole,
        settings: CreationSettings,
        now: Instant,
        userId: UUID,
    ): UUID =
        jdbc
            .sql(
                """
                INSERT INTO account (tenant_id, code, name, parent_id, role, require_cost_center, require_business_line, require_project,
                                     default_cost_center_id, default_business_line_id, default_project_id,
                                     created_at, created_by, updated_at, updated_by)
                VALUES (:tenantId, :code, :name, :parentId, :role, :requireCostCenter, :requireBusinessLine, :requireProject,
                        :defaultCostCenterId, :defaultBusinessLineId, :defaultProjectId, :now, :userId, :now, :userId)
                RETURNING id
                """.trimIndent(),
            ).param("tenantId", TenantContext.require())
            .param("requireCostCenter", settings.requireCostCenter)
            .param("requireBusinessLine", settings.requireBusinessLine)
            .param("requireProject", settings.requireProject)
            .param("defaultCostCenterId", settings.defaultCostCenterId)
            .param("defaultBusinessLineId", settings.defaultBusinessLineId)
            .param("defaultProjectId", settings.defaultProjectId)
            .param("code", code)
            .param("name", name)
            .param("parentId", parentId)
            .param("role", role.name)
            .param("now", now.toSqlTimestamp())
            .param("userId", userId)
            .query(UUID::class.java)
            .single()

    /** Whether the company's chart scheme is `OWN` (BR-COA-001, `ledger_chart_setting`); no row means `V41`. */
    fun ownChart(): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM ledger_chart_setting WHERE tenant_id = :tenantId AND chart_scheme = 'OWN')")
            .param("tenantId", TenantContext.require())
            .query(Boolean::class.java)
            .single()

    /**
     * UC-COA-008, UC-COA-009: the account locked `FOR NO KEY UPDATE`, which conflicts with the `FOR SHARE` every posting takes on the
     * accounts of its lines. False when no account of the tenant has [id].
     */
    fun lock(id: UUID): Boolean =
        jdbc
            .sql("SELECT id FROM account WHERE tenant_id = :tenantId AND id = :id FOR NO KEY UPDATE")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(UUID::class.java)
            .optional()
            .isPresent

    /**
     * UC-COA-005: the status of [id] read with the account locked `FOR SHARE`, which conflicts with an inactivation's `FOR NO KEY UPDATE`
     * (UC-COA-008): a child created under a parent being inactivated waits for it and then sees it inactive (BR-COA-009). Null when no
     * account of the tenant has [id].
     */
    fun lockedStatus(id: UUID): String? =
        jdbc
            .sql("SELECT status FROM account WHERE tenant_id = :tenantId AND id = :id FOR SHARE")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** The system role that names [id], or null (BR-COA-007). */
    fun systemRoleOf(id: UUID): String? =
        jdbc
            .sql("SELECT role FROM system_account WHERE tenant_id = :tenantId AND account_id = :id ORDER BY role LIMIT 1")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** Whether [id] has an active sub-account. */
    fun hasActiveChild(id: UUID): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM account WHERE tenant_id = :tenantId AND parent_id = :id AND status = 'ACTIVE')")
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .query(Boolean::class.java)
            .single()

    /**
     * The net balance (debits less credits) of [id] over every period from the stored balances, later dates included and the closing
     * entry's lines too (BR-COA-009, BR-FIN-015).
     */
    fun netBalance(id: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(debit + closing_debit), 0) - coalesce(sum(credit + closing_credit), 0) FROM account_period_balance " +
                    "WHERE tenant_id = :tenantId AND account_id = :id",
            ).param("tenantId", TenantContext.require())
            .param("id", id)
            .query(Long::class.java)
            .single()

    /**
     * Sets the status and its reason if the row is still at [expectedVersion], raising the version in the same statement. Returns
     * false when someone changed the account first. The database's `account_status_guard` checks the rule again.
     */
    fun updateStatus(
        id: UUID,
        expectedVersion: Long,
        status: AccountStatus,
        reason: String?,
        updatedAt: Instant,
        updatedBy: UUID,
    ): Boolean =
        jdbc
            .sql(
                """
                UPDATE account SET status = :status, status_reason = :reason, updated_at = :updatedAt, updated_by = :updatedBy,
                  version = version + 1
                WHERE tenant_id = :tenantId AND id = :id AND version = :expectedVersion
                """.trimIndent(),
            ).param("status", status.name)
            .param("reason", reason)
            .param("updatedAt", updatedAt.toSqlTimestamp())
            .param("updatedBy", updatedBy)
            .param("tenantId", TenantContext.require())
            .param("id", id)
            .param("expectedVersion", expectedVersion)
            .update() == 1

    /** Reads the row again after [updateSettings], which went around the loaded object. */
    fun reload(account: Account): Account = account.also(entityManager::refresh)
}
