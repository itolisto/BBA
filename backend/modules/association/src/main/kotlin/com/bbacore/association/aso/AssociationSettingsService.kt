package com.bbacore.association.aso

import com.bbacore.auth.api.UserGrants
import com.bbacore.ledger.api.Accounts
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** UC-ASO-001, UC-ASO-002, UC-ASO-013, UC-ASO-014 (BR-ASO-001, BR-ASO-002, BR-ASO-016, BR-ASO-033). Plain SQL: one settings row per company. */
@Service
internal class AssociationSettingsService(
    private val jdbc: JdbcClient,
    private val ledgerAccounts: Accounts,
    private val grants: UserGrants,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val clock: Clock,
) {
    /** UC-ASO-001: 200 even when the company is not an association (`enabled` false). */
    @Transactional(readOnly = true)
    fun settings(session: CurrentSession): SettingsResponse {
        val seats = AsoPermissions.SEATS.map { it.second }.filter { it in session.permissions }
        val row =
            jdbc
                .sql("SELECT approval_limit, limit_reference, version FROM association_settings WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query { rs, _ -> Triple(rs.getLong("approval_limit"), rs.getString("limit_reference"), rs.getLong("version")) }
                .optional()
                .orElse(null) ?: return SettingsResponse(false, null, null, emptyList(), seats, null)
        return SettingsResponse(true, row.first, row.second, defaults(), seats, row.third)
    }

    /** UC-ASO-002. */
    @Transactional
    fun setDefault(
        key: String,
        accountId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SettingsResponse {
        gate.require()
        if (key !in KEYS) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val version = gate.lockSettings(expectedVersion)
        // The ledger's api answers for its own table (backend/CLAUDE.md, "One owner per table"); the row is locked shared.
        val account = ledgerAccounts.find(listOf(accountId), forShare = true)[accountId]
        val error =
            when {
                account == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                account.status != "ACTIVE" -> FieldErrorCode.REFERENCE_INACTIVE
                account.role != "POSTING" -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                else -> null
            }
        if (error != null) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError("accountId", error)))
        }
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO association_account_default (tenant_id, key, account_id, updated_at, updated_by) " +
                    "VALUES (:tenant, :key, :account, :now, :user) " +
                    "ON CONFLICT (tenant_id, key) DO UPDATE SET account_id = :account, updated_at = :now, updated_by = :user",
            ).param("tenant", TenantContext.require())
            .param("key", key)
            .param("account", accountId)
            .param("now", now)
            .param("user", session.userId)
            .update()
        bump(version, session)
        journal.record(
            session.userId,
            "association_settings.accounts",
            "ASSOCIATION_SETTINGS",
            null,
            mapOf(
                "key" to key,
                "accountId" to accountId,
            ),
        )
        return settings(session)
    }

    /** UC-ASO-013. */
    @Transactional(readOnly = true)
    fun matrix(): AuthorisationMatrixResponse {
        gate.require()
        val limit =
            jdbc
                .sql(
                    "SELECT approval_limit, limit_reference, limit_set_by, limit_set_at, version FROM association_settings WHERE tenant_id = :tenant",
                ).param("tenant", TenantContext.require())
                .query { rs, _ ->
                    LimitView(
                        rs.getLong("approval_limit"),
                        rs.getString("limit_reference"),
                        rs.getObject("limit_set_by", UUID::class.java),
                        rs.instantOrNull("limit_set_at"),
                    ) to rs.getLong("version")
                }.single()
        val seats =
            AsoPermissions.SEATS.map { (seat, code) -> SeatView(seat, code, officers(code)) }
        val routing =
            mapOf(
                "upToLimit" to AsoPermissions.CREDIT_APPROVE,
                "aboveLimit" to AsoPermissions.CREDIT_APPROVE_UNLIMITED,
            )
        return AuthorisationMatrixResponse(limit.first, routing, seats, limit.second)
    }

    /** UC-ASO-014. */
    @Transactional
    fun changeLimit(
        amount: Long,
        reference: String,
        expectedVersion: Long,
        session: CurrentSession,
    ): AuthorisationMatrixResponse {
        gate.require()
        val version = gate.lockSettings(expectedVersion)
        val before =
            jdbc
                .sql("SELECT approval_limit FROM association_settings WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query(Long::class.java)
                .single()
        jdbc
            .sql(
                "UPDATE association_settings SET approval_limit = :amount, limit_reference = :reference, limit_set_by = :user, " +
                    "limit_set_at = :now WHERE tenant_id = :tenant",
            ).param("amount", amount)
            .param("reference", reference)
            .param("user", session.userId)
            .param("now", clock.instant().toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .update()
        bump(version, session)
        journal.record(
            session.userId,
            "association_settings.limit",
            "ASSOCIATION_SETTINGS",
            null,
            mapOf("before" to before, "after" to amount, "reference" to reference),
            flag = true,
        )
        return matrix()
    }

    private fun bump(
        version: Long,
        session: CurrentSession,
    ) {
        jdbc
            .sql(
                "UPDATE association_settings SET version = :next, updated_at = :now, updated_by = :user " +
                    "WHERE tenant_id = :tenant AND version = :version",
            ).param("next", version + 1)
            .param("now", clock.instant().toSqlTimestamp())
            .param("user", session.userId)
            .param("tenant", TenantContext.require())
            .param("version", version)
            .update()
    }

    /** Every key with its account, in the key order of [KEYS]. */
    private fun defaults(): List<AccountDefaultView> {
        val set =
            jdbc
                .sql("SELECT key, account_id FROM association_account_default WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query { rs, _ -> rs.getString("key") to rs.getObject("account_id", UUID::class.java) }
                .list()
                .toMap()
        val accounts = ledgerAccounts.find(set.values)
        return KEYS.map { key -> AccountDefaultView(key, set[key]?.let { accounts[it] }?.let { AccountRef(it.id, it.code, it.name) }) }
    }

    /** The active users whose profile holds [code] (BR-ASO-033): the officers of a seat. */
    private fun officers(code: String): List<Officer> = grants.holders(code).map { Officer(it.userId, it.name) }

    companion object {
        val KEYS =
            listOf(
                "SAVINGS_ORDINARY",
                "SAVINGS_EXTRAORDINARY",
                "EMPLOYER_CONTRIBUTION",
                "EMPLOYER_RECEIVABLE",
                "LOAN_FINANCIAMIENTO",
                "LOAN_EXTRAFINANCIAMIENTO",
                "LOAN_BONO14",
                "LOAN_AGUINALDO",
                "INTEREST_INCOME",
            )
    }
}
