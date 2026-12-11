package com.bbacore.sales.bil

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.sales.api.BillsToReviewCount
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * What `sales` answers the modules below it about batch billing (slice 21a): payroll's `AttendanceHolds` (UC-PRL-016 E4), partners'
 * `ContractReferences` (UC-CLI-023, UC-CLI-024, UC-CLI-015 as revised) and the count of `sales.api.BillsToReview` (UC-REP-004).
 * `billedThrough` reads `EMITIDA` pre-invoices, which slice 21b's emission writes: here it answers none.
 */
class BillingHoldsTest : BillingTestBase() {
    @Autowired private lateinit var holds: BillingHolds

    @Autowired private lateinit var tenants: TenantTransaction

    @Test
    fun `the holds, the references and the count`() {
        val s = Standard()
        val unbilledPost = s.c.post(s.c.contract(s.customer, "CT-9", frequency = null), 1)
        val extraPost = s.c.post(s.c.contract(s.customer, "CT-8", frequency = null), 1)
        s.c.preparer
            .post(
                EXTRAS,
                """{"contractLineId":"$extraPost","workDate":"2026-11-20","hours":8000,"reference":"OS-1"}""",
                BillingCompany.key(),
            ).andExpect(status().isCreated)
        val id = s.generate().andExpect(status().isCreated).billId()
        val preparer = s.c.idOf(s.c.preparer)
        val other = UUID.randomUUID()
        tenants.execute(s.c.tenant) {
            assertTrue(holds.holds(LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 20)))
            assertFalse(holds.holds(LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 30)))
            assertEquals(
                setOf(s.postA, s.postB, s.rental, extraPost),
                holds.namedLines(listOf(s.postA, s.postB, s.rental, extraPost, unbilledPost)),
            )
            assertEquals(setOf(s.contract.id), holds.namedContracts(listOf(s.contract.id, UUID.randomUUID())))
            assertNull(holds.billedThrough(s.postA))
            assertEquals(BillsToReviewCount(0, 1), holds.count(preparer))
            assertEquals(BillsToReviewCount(1, 1), holds.count(other))
        }
        s.c.preparer
            .post("$BILLS/$id/discard", """{"reason":"Horas mal cargadas"}""", ifMatch(1))
            .andExpect(status().isOk)
        tenants.execute(s.c.tenant) {
            assertFalse(holds.holds(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 15)), "a discarded pre-invoice holds nothing")
            assertEquals(setOf(s.postA), holds.namedLines(listOf(s.postA)), "a line once billed stays named, whatever the status")
            assertEquals(BillsToReviewCount(0, 0), holds.count(other))
        }
        tenants.execute(company().tenant) {
            assertFalse(holds.holds(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 15)))
            assertEquals(emptySet<UUID>(), holds.namedLines(listOf(s.postA)))
        }
    }
}
