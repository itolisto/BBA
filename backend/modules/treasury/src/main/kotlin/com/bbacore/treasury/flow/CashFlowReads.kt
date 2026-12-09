package com.bbacore.treasury.flow

import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.CashFlowActivity
import com.bbacore.treasury.api.CashFlowMap
import com.bbacore.treasury.api.CashFlowRubroRef
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

/** A rubro of cash flow as the list shows it (UC-TRE-026). */
internal data class CashFlowRubroResponse(
    val id: UUID,
    val code: String,
    val name: String,
    val activity: CashFlowActivity,
    val active: Boolean,
    @field:Schema(description = "How many accounts name it as their own rubro")
    val mappedAccounts: Long,
    val version: Long,
    val createdAt: Instant?,
    val createdBy: UUID?,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

/** The rubro an account names itself, with the version of that row (UC-TRE-027). */
internal data class CashFlowOwn(
    val rubroId: UUID,
    val version: Long,
)

/** The rubro an account classifies under: its own or its nearest mapped ancestor's (BR-TRE-017). */
internal data class CashFlowEffective(
    val rubroId: UUID,
    val code: String,
    val name: String,
    val activity: CashFlowActivity,
    @field:Schema(description = "The code of the ancestor that holds the rubro; null when the account's own", nullable = true)
    val inheritedFrom: String?,
)

/** One account of the chart in the map (UC-TRE-027). */
internal data class CashFlowMapRow(
    val accountId: UUID,
    val code: String,
    val name: String,
    @field:Schema(allowableValues = ["GROUP", "POSTING"])
    val role: String,
    val level: Int,
    @field:Schema(allowableValues = ["ACTIVE", "INACTIVE"])
    val status: String,
    val parentId: UUID?,
    @field:Schema(description = "True for the account coded 111 and every account under it: the cash takes no rubro")
    val cash: Boolean,
    val own: CashFlowOwn?,
    val effective: CashFlowEffective?,
)

/**
 * The reads of the cash-flow rubros and of the map, in the caller's transaction (UC-TRE-026, UC-TRE-027; BR-TRE-017), and the
 * [CashFlowMap] the other modules call. The chain is account, rubro, activity; a rubro on an ancestor is inherited and the cash,
 * group 111 and everything under it, takes none whatever an ancestor holds.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class CashFlowReads(
    private val jdbc: JdbcClient,
) : CashFlowMap {
    /** Every rubro with its count of accounts, activity first (operating, investing, financing), then code, then id. */
    fun rubros(active: Boolean?): List<CashFlowRubroResponse> {
        val statement =
            jdbc
                .sql(
                    "SELECT $RUBRO_COLUMNS, (SELECT count(*) FROM account_cash_flow_rubro m WHERE m.tenant_id = r.tenant_id " +
                        "AND m.rubro_id = r.id) AS mapped FROM cash_flow_rubro r WHERE r.tenant_id = :tenant" +
                        (if (active != null) " AND r.active = :active" else "") +
                        " ORDER BY CASE r.activity WHEN 'OPERACION' THEN 1 WHEN 'INVERSION' THEN 2 ELSE 3 END, r.code, r.id",
                ).param("tenant", TenantContext.require())
        return (if (active != null) statement.param("active", active) else statement)
            .query { rs, _ -> response(rs) }
            .list()
    }

    fun rubro(
        id: UUID,
        lock: String = "",
    ): CashFlowRubroResponse? =
        jdbc
            .sql(
                "SELECT $RUBRO_COLUMNS, (SELECT count(*) FROM account_cash_flow_rubro m WHERE m.tenant_id = r.tenant_id " +
                    "AND m.rubro_id = r.id) AS mapped FROM cash_flow_rubro r WHERE r.tenant_id = :tenant AND r.id = :id$lock",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> response(rs) }
            .optional()
            .orElse(null)

    /** The whole chart by code, each account with its own and its effective rubro. */
    fun map(): List<CashFlowMapRow> {
        val rubros = rubros(null).associateBy { it.id }
        val owns =
            jdbc
                .sql("SELECT account_id, rubro_id, version FROM account_cash_flow_rubro WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query { rs, _ ->
                    rs.getObject("account_id", UUID::class.java) to
                        CashFlowOwn(rs.getObject("rubro_id", UUID::class.java), rs.getLong("version"))
                }.list()
                .toMap()
        val accounts =
            jdbc
                .sql("SELECT id, code, name, role, level, status, parent_id FROM account WHERE tenant_id = :tenant ORDER BY code, id")
                .param("tenant", TenantContext.require())
                .query { rs, _ ->
                    Account(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("role"),
                        rs.getInt("level"),
                        rs.getString("status"),
                        rs.getObject("parent_id", UUID::class.java),
                    )
                }.list()
        // A parent's code is a prefix of its children's, so it sorts first: one pass sees every parent before its children.
        val effective = HashMap<UUID, Pair<UUID, String>?>()
        return accounts.map { account ->
            val cash = account.code.startsWith(CASH_PREFIX)
            val own = owns[account.id]
            val found: Pair<UUID, String>? =
                when {
                    cash -> null
                    own != null -> own.rubroId to account.code
                    else -> account.parentId?.let { effective[it] }
                }
            effective[account.id] = found
            CashFlowMapRow(
                accountId = account.id,
                code = account.code,
                name = account.name,
                role = account.role,
                level = account.level,
                status = account.status,
                parentId = account.parentId,
                cash = cash,
                own = own,
                effective =
                    found?.let { (rubroId, holder) ->
                        val rubro = checkNotNull(rubros[rubroId]) { "a map row names a rubro of the company" }
                        CashFlowEffective(
                            rubroId,
                            rubro.code,
                            rubro.name,
                            rubro.activity,
                            holder.takeIf { it != account.code },
                        )
                    },
            )
        }
    }

    override fun rubros(): List<CashFlowRubroRef> = rubros(null).map { CashFlowRubroRef(it.id, it.code, it.name, it.activity, it.active) }

    override fun effectiveRubros(): Map<UUID, UUID> = map().mapNotNull { row -> row.effective?.let { row.accountId to it.rubroId } }.toMap()

    private class Account(
        val id: UUID,
        val code: String,
        val name: String,
        val role: String,
        val level: Int,
        val status: String,
        val parentId: UUID?,
    )

    private fun response(rs: ResultSet) =
        CashFlowRubroResponse(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            name = rs.getString("name"),
            activity = CashFlowActivity.valueOf(rs.getString("activity")),
            active = rs.getBoolean("active"),
            mappedAccounts = rs.getLong("mapped"),
            version = rs.getLong("version"),
            createdAt = rs.instantOrNull("created_at"),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = rs.instantOrNull("updated_at"),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    companion object {
        /** The account coded 111 and everything under it (BR-TRE-017); the same prefix as `CashAccounts.SQL`. */
        const val CASH_PREFIX = "111"
        const val RUBRO_COLUMNS =
            "r.id, r.code, r.name, r.activity, r.active, r.created_at, r.created_by, r.updated_at, r.updated_by, r.version"
    }
}
