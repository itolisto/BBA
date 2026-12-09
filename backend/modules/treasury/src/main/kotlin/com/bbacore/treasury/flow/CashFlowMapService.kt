package com.bbacore.treasury.flow

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.CashFlowActivity
import com.bbacore.treasury.tre.TreErrorCode
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** What a create of a rubro sends (UC-TRE-028). */
internal class RubroValues(
    val code: String?,
    val name: String?,
    val activity: CashFlowActivity?,
    val active: Boolean?,
)

/** UC-TRE-026..031: the catalogue of rubros and the map of accounts to them (slice 18e, BR-TRE-017). Plain SQL, a few rows each. */
@Service
internal class CashFlowMapService(
    private val jdbc: JdbcClient,
    private val reads: CashFlowReads,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-TRE-026. */
    @Transactional(readOnly = true)
    fun list(active: Boolean?): ListResponse<CashFlowRubroResponse> = ListResponse.ofAll(reads.rubros(active))

    /** UC-TRE-027. */
    @Transactional(readOnly = true)
    fun map(): ListResponse<CashFlowMapRow> = ListResponse.ofAll(reads.map())

    /** UC-TRE-028. */
    @Transactional
    fun create(
        values: RubroValues,
        session: CurrentSession,
    ): CashFlowRubroResponse {
        val code = checkNotNull(values.code)
        val name = checkNotNull(values.name)
        val activity = checkNotNull(values.activity)
        val errors = takenFields(code, name, except = null)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        try {
            jdbc
                .sql(
                    "INSERT INTO cash_flow_rubro (id, tenant_id, code, name, activity, created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :code, :name, :activity, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("code", code)
                .param("name", name)
                .param("activity", activity.name)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_rubro.create",
                entityType = RUBRO,
                entityId = id,
                after = mapOf("code" to code, "name" to name, "activity" to activity.name),
            ),
        )
        return checkNotNull(reads.rubro(id))
    }

    /** UC-TRE-029. [values] holds the fields the body sent; `code` is never among them. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: RubroValues,
        session: CurrentSession,
    ): CashFlowRubroResponse {
        val row = reads.rubro(id, lock = " FOR UPDATE OF r") ?: throw notFound()
        if (row.version != expectedVersion) throw versionConflict(row.version)
        val changes =
            listOfNotNull(
                values.name?.takeIf { it != row.name }?.let { Triple("name", "name", it) },
                values.activity?.takeIf { it != row.activity }?.let { Triple("activity", "activity", it.name) },
                values.active?.takeIf { it != row.active }?.let { Triple("active", "active", it) },
            )
        if (changes.isEmpty()) return row // A1
        values.name?.takeIf { it != row.name }?.let { name ->
            val errors = takenFields(code = null, name, except = id)
            if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        }
        try {
            val updated =
                jdbc
                    .sql(
                        "UPDATE cash_flow_rubro SET ${(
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
            check(updated == 1) { "the rubro was locked, so the conditional update must find it" }
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        val before = mapOf("code" to row.code, "name" to row.name, "activity" to row.activity.name, "active" to row.active)
        val after = before + changes.associate { it.first to it.third }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_rubro.update",
                entityType = RUBRO,
                entityId = id,
                before = before,
                after = after,
            ),
        )
        return checkNotNull(reads.rubro(id))
    }

    /** UC-TRE-030. The step and flow numbers are the use case's. */
    @Transactional
    fun set(
        accountId: UUID,
        expectedVersion: Long,
        rubroId: UUID,
        session: CurrentSession,
    ): CashFlowMapRow {
        // E1, E3: the account, which never changes its code or its parent.
        val account = accountFacts(accountId) ?: throw notFound()
        if (account.code.startsWith(CashFlowReads.CASH_PREFIX)) {
            throw ApiException(TreErrorCode.TRE_CASH_FLOW_ACCOUNT_IS_CASH, mapOf("accountId" to accountId, "code" to account.code))
        }
        // E4: the rubro, locked shared so that its deactivation waits for this one.
        val rubro =
            reads.rubro(rubroId, lock = " FOR SHARE OF r")
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(RUBRO_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        // Step 4 (E2): the account's row, locked; its version, 0 when it has none.
        val current = ownRow(accountId, lock = true)
        val version = current?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version)
        if (current?.rubroId == rubroId) return mapRow(accountId) // A1
        if (!rubro.active) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(RUBRO_ID, FieldErrorCode.REFERENCE_INACTIVE)),
            )
        }
        val now = clock.instant().toSqlTimestamp()
        if (current == null) {
            // Two first settings at once: the second waits for the first, then inserts nothing and answers the real version.
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO account_cash_flow_rubro (id, tenant_id, account_id, rubro_id, created_at, created_by, updated_at, " +
                            "updated_by) VALUES (:id, :tenant, :account, :rubro, :now, :user, :now, :user) " +
                            "ON CONFLICT (tenant_id, account_id) DO NOTHING",
                    ).param("id", UuidV7.generate(clock.instant()))
                    .param("tenant", TenantContext.require())
                    .param("account", accountId)
                    .param("rubro", rubroId)
                    .param("now", now)
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) throw versionConflict(ownRow(accountId, lock = false)?.version ?: 0)
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE account_cash_flow_rubro SET rubro_id = :rubro, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND account_id = :account AND version = :version",
                    ).param("rubro", rubroId)
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("account", accountId)
                    .param("version", version)
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        val before = current?.let { reads.rubro(it.rubroId) }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_map.set",
                entityType = MAP,
                entityId = accountId,
                before = mapOf("account" to account.code, "rubro" to before?.code),
                after = mapOf("account" to account.code, "rubro" to rubro.code),
            ),
        )
        return mapRow(accountId)
    }

    /** UC-TRE-031. */
    @Transactional
    fun clear(
        accountId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ) {
        val account = accountFacts(accountId) ?: throw notFound() // E1
        val current = ownRow(accountId, lock = true) ?: throw notFound() // E1: nothing to clear
        if (current.version != expectedVersion) throw versionConflict(current.version)
        val rubro = checkNotNull(reads.rubro(current.rubroId))
        val deleted =
            jdbc
                .sql("DELETE FROM account_cash_flow_rubro WHERE tenant_id = :tenant AND account_id = :account AND version = :version")
                .param("tenant", TenantContext.require())
                .param("account", accountId)
                .param("version", current.version)
                .update()
        check(deleted == 1) { "the row was locked, so the conditional delete must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_map.clear",
                entityType = MAP,
                entityId = accountId,
                before = mapOf("account" to account.code, "rubro" to rubro.code),
            ),
        )
    }

    private class AccountFacts(
        val code: String,
    )

    private class OwnRow(
        val rubroId: UUID,
        val version: Long,
    )

    private fun accountFacts(id: UUID): AccountFacts? =
        jdbc
            .sql("SELECT code FROM account WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> AccountFacts(rs.getString("code")) }
            .optional()
            .orElse(null)

    private fun ownRow(
        accountId: UUID,
        lock: Boolean,
    ): OwnRow? =
        jdbc
            .sql(
                "SELECT rubro_id, version FROM account_cash_flow_rubro WHERE tenant_id = :tenant AND account_id = :account" +
                    if (lock) " FOR UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("account", accountId)
            .query { rs, _ -> OwnRow(rs.getObject("rubro_id", UUID::class.java), rs.getLong("version")) }
            .optional()
            .orElse(null)

    private fun mapRow(accountId: UUID): CashFlowMapRow = checkNotNull(reads.map().firstOrNull { it.accountId == accountId })

    /** The fields whose value another rubro of the company holds: the code, and the name whatever the case (BR-TRE-017). */
    private fun takenFields(
        code: String?,
        name: String,
        except: UUID?,
    ): List<FieldError> {
        fun exists(
            condition: String,
            value: String,
        ): Boolean {
            val statement =
                jdbc
                    .sql(
                        "SELECT EXISTS (SELECT 1 FROM cash_flow_rubro WHERE tenant_id = :tenant AND $condition" +
                            (if (except != null) " AND id <> :except" else "") + ")",
                    ).param("tenant", TenantContext.require())
                    .param("value", value)
            return (if (except != null) statement.param("except", except) else statement)
                .query(Boolean::class.java)
                .single()
        }
        return listOfNotNull(
            FieldError(CODE, FieldErrorCode.NOT_UNIQUE).takeIf { code != null && exists("code = :value", code) },
            FieldError(NAME, FieldErrorCode.NOT_UNIQUE).takeIf { exists("lower(name) = lower(:value)", name) },
        )
    }

    private fun duplicateOf(duplicate: DuplicateKeyException): ApiException {
        val field = if (duplicate.message.orEmpty().contains("cash_flow_rubro_name_uq")) NAME else CODE
        return ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, FieldErrorCode.NOT_UNIQUE)))
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    companion object {
        const val CODE = "code"
        const val NAME = "name"
        const val ACTIVITY = "activity"
        const val ACTIVE = "active"
        const val RUBRO_ID = "rubroId"
        const val RUBRO = "cash_flow_rubro"
        const val MAP = "cash_flow_map"
    }
}
