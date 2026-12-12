package com.bbacore.treasury.rec

import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.AccountStatementStatus
import com.bbacore.treasury.api.StatementStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * `treasury.api.StatementStatus` (slice 23c): for each active bank account the newest live statement, through
 * `bank_statement_account_idx (tenant_id, bank_account_id, year, month, id)`, one index probe per account (a company holds a handful).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcStatementStatus(
    private val jdbc: JdbcClient,
) : StatementStatus {
    override fun latestPerActiveAccount(): List<AccountStatementStatus> =
        jdbc
            .sql(
                "SELECT a.id, a.name, a.bank_name, s.year, s.month, s.status, s.created_at FROM bank_account a " +
                    "LEFT JOIN LATERAL (SELECT x.year, x.month, x.status, x.created_at FROM bank_statement x " +
                    "WHERE x.tenant_id = a.tenant_id AND x.bank_account_id = a.id AND x.status <> 'DESCARTADO' " +
                    "ORDER BY x.year DESC, x.month DESC, x.id DESC LIMIT 1) s ON true " +
                    "WHERE a.tenant_id = :tenant AND a.active ORDER BY a.name, a.id",
            ).param("tenant", TenantContext.require())
            .query { rs, _ ->
                AccountStatementStatus(
                    bankAccountId = rs.getObject("id", UUID::class.java),
                    name = rs.getString("name"),
                    bankName = rs.getString("bank_name"),
                    year = rs.getObject("year", java.lang.Integer::class.java)?.toInt(),
                    month = rs.getObject("month", java.lang.Integer::class.java)?.toInt(),
                    status = rs.getString("status"),
                    importedAt = rs.instantOrNull("created_at"),
                )
            }.list()
}
