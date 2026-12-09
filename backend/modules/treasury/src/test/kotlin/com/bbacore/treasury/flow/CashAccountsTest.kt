package com.bbacore.treasury.flow

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestTenants
import com.bbacore.treasury.api.CashAccounts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

/**
 * `treasury.api.CashAccounts` (slice 18e, F-1 b): the posting accounts under group 111, in any status, of the tenant bound, and no
 * other. The figures of "Caja y bancos" (UC-REP-003, UC-REP-008) are tested where they are shown; this is the set they read.
 */
class CashAccountsTest : AbstractApiTest() {
    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var cashAccounts: CashAccounts

    @Test
    fun `the cash is every posting account under 111, whatever its status`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        val chartA = LedgerSeed.chart(a)
        val chartB = LedgerSeed.chart(b)
        val expected =
            LedgerSeed.chartRows
                .filter { it.role == "POSTING" && it.code.startsWith("111") }
                .map { it.code }
                .sorted()
        assertTrue(expected.size >= 4, "the chart has several accounts of the cash: $expected")
        TestTenants.asOwner(a) {
            it.createStatement().executeUpdate(
                "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '${expected.first()}'",
            )
        }
        val seenByA = tenantTransaction.execute(a) { cashAccounts.all() }
        assertEquals(expected, seenByA.map { it.code }, "by code, the inactive one included, no group")
        assertEquals(expected.map { chartA.getValue(it) }, seenByA.map { it.id })
        val seenByB = tenantTransaction.execute(b) { cashAccounts.all() }
        assertEquals(expected.map { chartB.getValue(it) }, seenByB.map { it.id }, "each company's own accounts")
        assertTrue(seenByA.none { it.code == "111" || it.code == "11101" }, "a grouping account is not cash")
        assertTrue(tenantTransaction.execute(TestTenants.create()) { cashAccounts.all() }.isEmpty(), "a company with no chart has none")
    }
}
