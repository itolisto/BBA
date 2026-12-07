package com.bbacore.reporting.fin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import java.util.UUID

/**
 * Every report reads one snapshot (docs/reviews/2026-11-19-reports-sql.md, R5): its opening, lines and totals are separate
 * statements and must agree. The level is asked from the database inside the report's own transaction, through a spy on the
 * reads every report but the journal book starts with (the journal book carries the same annotation and has no such read). Its own
 * application context.
 */
class ReportSnapshotApiTest : ReportApiTest() {
    @MockitoSpyBean
    @Autowired
    private lateinit var data: FinData

    @Autowired private lateinit var jdbc: JdbcClient

    @Test
    fun `TC-FIN-001-02 every report and every export reads in one repeatable read snapshot`() {
        val w = World()
        w.post("2026-03-05", CASH, SALES, 1_000)
        val seen = mutableListOf<String>()
        val level = { jdbc.sql("SELECT current_setting('transaction_isolation')").query(String::class.java).single() }
        // The bean is a proxy around the spy: stub the spy itself.
        val spy: FinData = AopTestUtils.getUltimateTargetObject(data)
        Mockito
            .doAnswer {
                seen += level()
                it.callRealMethod()
            }.`when`(spy)
            .accountsByCode()
        Mockito
            .doAnswer {
                seen += level()
                it.callRealMethod()
            }.`when`(spy)
            .account(ArgumentMatchers.any(UUID::class.java) ?: UUID.randomUUID())
        val months = arrayOf("from" to "2026-01", "to" to "2026-12")
        val ledgerDays = arrayOf("from" to "2026-01-01", "to" to "2026-12-31")
        val ledger = arrayOf("accountId" to w.id(CASH).toString(), "from" to "2026-01-01", "to" to "2026-12-31")

        w.json("trial-balance", *ledgerDays)
        w.json("income-statement", *months)
        w.json("balance-sheet", "asOf" to "2026-12")
        w.json("equity-changes", *months)
        w.json("general-ledger", *ledger)
        w.csv("trial-balance", *ledgerDays)
        w.csv("income-statement", *months)
        w.csv("balance-sheet", "asOf" to "2026-12")
        w.csv("equity-changes", *months)
        w.csv("general-ledger", *ledger)

        assertEquals(List(10) { "repeatable read" }, seen)
    }
}
