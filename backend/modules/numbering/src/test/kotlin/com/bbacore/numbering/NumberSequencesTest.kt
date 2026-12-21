package com.bbacore.numbering

import com.bbacore.numbering.api.NumberSequences
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** BR-NUM-001: gap-free, never reused, per tenant, type and year, under parallel postings. */
class NumberSequencesTest : AbstractApiTest() {
    @Autowired private lateinit var numbers: NumberSequences

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private class Rollback : RuntimeException()

    @Test
    fun `numbers start at one, step by one, and are per type and year`() {
        val tenant = TestTenants.create()

        val taken =
            tenantTransaction.execute(tenant) {
                listOf(numbers.next("DI", 2026), numbers.next("DI", 2026), numbers.next("AJ", 2026), numbers.next("DI", 2027))
            }

        assertEquals(listOf("DI-2026-000001", "DI-2026-000002", "AJ-2026-000001", "DI-2027-000001"), taken)
    }

    @Test
    fun `peek shows the next number without taking it`() {
        val tenant = TestTenants.create()

        val read =
            tenantTransaction.execute(tenant) {
                val first = numbers.peek("LOT", 2026)
                val again = numbers.peek("LOT", 2026)
                val taken = numbers.next("LOT", 2026)
                Triple(first, again, taken) to numbers.peek("LOT", 2026)
            }

        assertEquals(Triple("LOT-2026-000001", "LOT-2026-000001", "LOT-2026-000001"), read.first)
        assertEquals("LOT-2026-000002", read.second)
        assertEquals("LOT-2027-000001", tenantTransaction.execute(tenant) { numbers.peek("LOT", 2027) })
    }

    @Test
    fun `a transaction that rolls back leaves no gap and no number is reused`() {
        val tenant = TestTenants.create()
        tenantTransaction.execute(tenant) { numbers.next("DI", 2026) }

        assertThrows(Rollback::class.java) {
            tenantTransaction.execute(tenant) {
                assertEquals("DI-2026-000002", numbers.next("DI", 2026))
                throw Rollback()
            }
        }

        assertEquals("DI-2026-000002", tenantTransaction.execute(tenant) { numbers.next("DI", 2026) })
    }

    @Test
    fun `tenants count apart`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        tenantTransaction.execute(a) { repeat(3) { numbers.next("DI", 2026) } }

        assertEquals("DI-2026-000001", tenantTransaction.execute(b) { numbers.next("DI", 2026) })
    }

    @Test
    fun `fifty parallel postings get fifty different numbers with no gap`() {
        val tenant = TestTenants.create()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(PARALLEL)
        val taken =
            try {
                val results =
                    (1..POSTINGS).map {
                        pool.submit<String> {
                            start.await()
                            tenantTransaction.execute(tenant) { numbers.next("DI", 2026) }
                        }
                    }
                start.countDown()
                results.map { it.get(60, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertEquals((1..POSTINGS).map { "DI-2026-%06d".format(it) }, taken.sorted())
    }

    private companion object {
        const val PARALLEL = 10
        const val POSTINGS = 50
    }
}
