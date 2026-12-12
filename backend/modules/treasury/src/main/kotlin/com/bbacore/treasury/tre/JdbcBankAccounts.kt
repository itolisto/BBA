package com.bbacore.treasury.tre

import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccountRef
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.util.UUID

/** `treasury.api.BankAccounts` over `bank_account`, in the caller's transaction (UseCase-TRE.md, "Read by other modules"). */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcBankAccounts(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) : BankAccounts {
    override fun find(
        ids: Collection<UUID>,
        forShare: Boolean,
    ): Map<UUID, BankAccountRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT $COLUMNS FROM bank_account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id" +
                    if (forShare) " FOR SHARE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> ref(rs) }
            .list()
            .associateBy { it.id }
    }

    override fun active(currency: String): List<BankAccountRef> =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM bank_account WHERE tenant_id = :tenant AND active AND currency = :currency ORDER BY name, id",
            ).param("tenant", TenantContext.require())
            .param("currency", currency)
            .query { rs, _ -> ref(rs) }
            .list()

    override fun markUsed(
        id: UUID,
        ledgerAccountId: UUID,
        actor: UUID,
    ): BankAccountRef? {
        val account =
            jdbc
                .sql("SELECT $COLUMNS FROM bank_account WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ -> ref(rs) }
                .optional()
                .orElse(null) ?: return null
        // Checked before the write: a closed account with no movements frees its ledger account (BR-TRE-002), so marking one whose
        // ledger account another account took since would break bank_account_ledger_account_uq instead of answering a code.
        if (!account.active || account.ledgerAccountId != ledgerAccountId || account.hasMovements) return account
        val updated =
            jdbc
                .sql(
                    "UPDATE bank_account SET has_movements = true, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND NOT has_movements",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", actor)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .update()
        check(updated == 1) { "the bank account was locked, so the conditional update must find it" }
        return account.copy(hasMovements = true)
    }

    private fun ref(rs: ResultSet) =
        BankAccountRef(
            id = rs.getObject("id", UUID::class.java),
            name = rs.getString("name"),
            bankName = rs.getString("bank_name"),
            accountNumber = rs.getString("account_number"),
            currency = rs.getString("currency"),
            ledgerAccountId = rs.getObject("ledger_account_id", UUID::class.java),
            active = rs.getBoolean("active"),
            hasMovements = rs.getBoolean("has_movements"),
            bankCode = rs.getString("bank_code"),
        )

    private companion object {
        const val COLUMNS = "id, name, bank_name, account_number, currency, ledger_account_id, active, has_movements, bank_code"
    }
}
