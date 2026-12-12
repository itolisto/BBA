package com.bbacore.treasury.tre

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankMovementRef
import com.bbacore.treasury.api.BankMovements
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** `treasury.api.BankMovements` over `bank_movement`, in the caller's transaction (slice 15c, UC-SAL-029 A1). */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcBankMovements(
    private val jdbc: JdbcClient,
) : BankMovements {
    override fun find(
        id: UUID,
        forShare: Boolean,
    ): BankMovementRef? =
        jdbc
            .sql(
                "SELECT id, bank_account_id, kind, amount, counterpart_account_id, movement_date, status, concept FROM bank_movement " +
                    "WHERE tenant_id = :tenant AND id = :id" + if (forShare) " FOR SHARE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                BankMovementRef(
                    id = rs.getObject("id", UUID::class.java),
                    bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                    kind = rs.getString("kind"),
                    amount = rs.getLong("amount"),
                    counterpartAccountId = rs.getObject("counterpart_account_id", UUID::class.java),
                    date = rs.getObject("movement_date", LocalDate::class.java),
                    status = rs.getString("status"),
                    concept = rs.getString("concept"),
                )
            }.optional()
            .orElse(null)
}
