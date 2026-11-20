package com.bbacore.ledger.coa

import com.bbacore.kernel.SortKey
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
                    a.updatedAt = :updatedAt, a.updatedBy = :updatedBy, a.version = a.version + 1
                where a.id = :id and a.tenantId = :tenantId and a.version = :expectedVersion
                """.trimIndent(),
            ).setParameter("budgetable", settings.budgetable)
            .setParameter("requireCostCenter", settings.requireCostCenter)
            .setParameter("requireBusinessLine", settings.requireBusinessLine)
            .setParameter("requireProject", settings.requireProject)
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

    /** Reads the row again after [updateSettings], which went around the loaded object. */
    fun reload(account: Account): Account = account.also(entityManager::refresh)
}
