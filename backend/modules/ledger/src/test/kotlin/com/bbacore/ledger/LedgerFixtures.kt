package com.bbacore.ledger

import com.bbacore.ledger.coa.ChartFixture
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestTenants
import java.util.UUID

/** Periods and accounts for the ledger tests, written as the owner role (the guards exempt it; the application inserts only open or future periods, UC-PER-002). */
object LedgerFixtures {
    /** The V41 chart in [tenantId]; the id of each account by its code. */
    fun chart(tenantId: UUID): Map<String, UUID> = ChartFixture.load(tenantId)

    /** Opens [year] for [tenantId]: twelve open periods. The id of each by month. */
    fun openYear(
        tenantId: UUID,
        year: Int,
    ): Map<Int, UUID> = LedgerSeed.openYear(tenantId, year)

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

    /** Reopens one period directly, as the owner role, a fixture exempt from BR-PER-009's request (the use cases: UC-PER-004, 005). */
    fun reopenPeriod(
        tenantId: UUID,
        periodId: UUID,
    ) = TestTenants.asOwner(tenantId) { connection ->
        connection
            .prepareStatement(
                "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 WHERE id = ?",
            ).use { statement ->
                statement.setObject(1, periodId)
                statement.executeUpdate()
            }
    }

    /** Sets one period's status directly, as the owner role (a `FUTURE` month is inserted so by UC-PER-002). */
    fun setStatus(
        tenantId: UUID,
        periodId: UUID,
        status: String,
    ) = TestTenants.asOwner(tenantId) { connection ->
        connection.createStatement().execute("ALTER TABLE accounting_period DISABLE TRIGGER accounting_period_guard_tg")
        try {
            connection
                .prepareStatement("UPDATE accounting_period SET status = ?, version = version + 1 WHERE id = ?")
                .use { statement ->
                    statement.setString(1, status)
                    statement.setObject(2, periodId)
                    statement.executeUpdate()
                }
        } finally {
            connection.createStatement().execute("ALTER TABLE accounting_period ENABLE TRIGGER accounting_period_guard_tg")
        }
    }

    /** A completed run of the weekly balance check with [differences] (0: `OK`), stored as the job stores it. */
    fun balanceCheckRun(
        tenantId: UUID,
        differences: Int,
        ranAt: java.time.Instant = java.time.Instant.now(),
    ) = TestTenants.asOwner(tenantId) { connection ->
        connection
            .prepareStatement(
                "INSERT INTO balance_check_run (tenant_id, ran_at, status, rows_checked, differences) VALUES (?, ?, ?, 10, ?)",
            ).use { statement ->
                statement.setObject(1, tenantId)
                statement.setObject(2, java.sql.Timestamp.from(ranAt))
                statement.setString(3, if (differences == 0) "OK" else "DIFFERENCES")
                statement.setInt(4, differences)
                statement.executeUpdate()
            }
    }
}
