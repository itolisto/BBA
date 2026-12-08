package com.bbacore.purchasing.pur

import com.bbacore.approval.api.SubjectType
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * UC-APR-001: a purchase order's plan against the database's levels. The list itself (TC-APR-001-02, TC-APR-001-03) is tested in
 * `reporting`, the lowest module with every subject module on its classpath since slice 18c's `BUDGET`.
 */
class ApprovalPlanApiTest : AbstractApiTest() {
    /**
     * Orders on each side of each bound the declaration names: the database's `approval_level` (`V20261123120100`) puts each in the
     * declared tier, and its round opens with that tier's number of steps (`approval_subject_steps()`).
     */
    @Test
    fun `TC-APR-001-05 a purchase order's tiers are the database's`() {
        val plan = PurchaseOrderApprovalPlans().plans().single { it.subjectType == SubjectType.PURCHASE_ORDER }
        val bounds = plan.tiers.mapNotNull { it.upTo }
        assertEquals(listOf(LEVEL_1_LIMIT, LEVEL_2_LIMIT), bounds)
        val c = PurchasingCompany(clock) { tenant, permissions -> signedIn(tenant, *permissions) }
        for (total in bounds.flatMap { listOf(it, it + 1) }) {
            val id = c.pending(total)
            val tier = plan.tiers.indexOfFirst { it.upTo == null || total <= it.upTo!! }
            val level = c.query("SELECT approval_level FROM purchase_order WHERE id = ?", UUID.fromString(id)).single()["approval_level"]
            assertEquals(tier + 1, (level as Number).toInt(), "approval_level of a total of $total")
            assertEquals(plan.tiers[tier].steps.size, (c.roundOf(id)["step_count"] as Number).toInt(), "steps of a total of $total")
        }
    }
}
