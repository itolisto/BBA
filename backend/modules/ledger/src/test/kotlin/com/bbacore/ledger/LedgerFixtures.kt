package com.bbacore.ledger

import com.bbacore.ledger.coa.ChartFixture
import com.bbacore.testsupport.TestTenants
import java.util.UUID

/** Periods and accounts for the ledger tests, written as the owner role (the application cannot insert either). */
object LedgerFixtures {
    /** The V41 chart in [tenantId]; the id of each account by its code. */
    fun chart(tenantId: UUID): Map<String, UUID> = ChartFixture.load(tenantId)

    /** Opens [year] for [tenantId]: twelve open periods. The id of each by month. */
    fun openYear(
        tenantId: UUID,
        year: Int,
    ): Map<Int, UUID> =
        TestTenants.asOwner(tenantId) { connection ->
            (1..12).associateWith { month ->
                val id = UUID.randomUUID()
                connection
                    .prepareStatement("INSERT INTO accounting_period (id, tenant_id, year, month) VALUES (?, ?, ?, ?)")
                    .use { statement ->
                        statement.setObject(1, id)
                        statement.setObject(2, tenantId)
                        statement.setInt(3, year)
                        statement.setInt(4, month)
                        statement.executeUpdate()
                    }
                id
            }
        }

    /** Closes one period directly, as a fixture (the closing use case is UC-PER-003). */
    fun closePeriod(
        tenantId: UUID,
        periodId: UUID,
    ) = TestTenants.asOwner(tenantId) { connection ->
        connection
            .prepareStatement(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = ?, version = version + 1 WHERE id = ?",
            ).use { statement ->
                statement.setObject(1, UUID.randomUUID())
                statement.setObject(2, periodId)
                statement.executeUpdate()
            }
    }
}
