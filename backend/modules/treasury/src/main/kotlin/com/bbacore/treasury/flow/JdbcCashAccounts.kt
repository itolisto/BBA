package com.bbacore.treasury.flow

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.CashAccount
import com.bbacore.treasury.api.CashAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** [CashAccounts] over the chart: the tenant's posting accounts under group 111, in the caller's transaction. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcCashAccounts(
    private val jdbc: JdbcClient,
) : CashAccounts {
    override fun all(): List<CashAccount> =
        jdbc
            .sql(CashAccounts.SQL)
            .param("tenant", TenantContext.require())
            .query { rs, _ -> CashAccount(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name")) }
            .list()
}
