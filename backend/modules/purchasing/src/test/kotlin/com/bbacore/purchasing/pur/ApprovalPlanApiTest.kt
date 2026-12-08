package com.bbacore.purchasing.pur

import com.bbacore.approval.api.SubjectType
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-APR-001: the approval plans. Here because `purchasing` is the lowest module with every subject module on its classpath
 * (`partners`, `inventory` and itself), so the list is the application's whole; `approval` alone declares none.
 */
class ApprovalPlanApiTest : AbstractApiTest() {
    private val path = "/api/v1/approval-plans"

    @Test
    fun `TC-APR-001-02 the list`() {
        val body =
            signedIn(TestTenants.create(), "approval_plan.read")
                .get(path)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.page.hasNext").value(false))
                .andReturn()
                .response.contentAsString
        val json = JsonPath.parse(body)
        assertEquals(
            listOf(
                "STOCK_TRANSFER",
                "PERIOD_REOPEN",
                "CUSTOMER",
                "SUPPLIER",
                "PAYMENT",
                "PURCHASE_ORDER",
                "PURCHASE_ORDER_REVISION",
                "SUPPLIER_INVOICE",
            ),
            json.read<List<String>>("$.items[*].subjectType"),
        )
        assertEquals(
            listOf("inventory", "ledger", "partners", "partners", "purchasing", "purchasing", "purchasing", "purchasing"),
            json.read<List<String>>("$.items[*].module"),
        )

        // The purchase order: three tiers of its total (BR-PUR-001); since R3 one step up to Q25,000 (the review approves the first,
        // the authorisation the second), two above.
        val order = "$.items[5]"
        assertEquals(listOf(500_000, 2_500_000, null), json.read<List<Int?>>("$order.tiers[*].upTo"))
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$order.tiers[0].steps[*].kind"))
        assertEquals(listOf("purchase_order.review"), json.read<List<String>>("$order.tiers[0].steps[0].permissions"))
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$order.tiers[1].steps[*].kind"))
        assertEquals(listOf("purchase_order.approve"), json.read<List<String>>("$order.tiers[1].steps[0].permissions"))
        assertEquals(listOf("VALIDATE", "APPROVE"), json.read<List<String>>("$order.tiers[2].steps[*].kind"))
        assertEquals(
            listOf("purchase_order.approve", "purchase_order.approve_unlimited"),
            json.read<List<String>>("$order.tiers[2].steps[1].permissions"),
        )
        assertEquals(listOf("purchase_order.create"), json.read<List<String>>("$order.submitPermissions"))
        assertEquals(
            listOf(
                "SUBMITTER_NOT_VALIDATE",
                "SUBMITTER_NOT_APPROVE",
                "VALIDATOR_NOT_APPROVE",
                "SUBMITTER_NOT_REJECT",
                "VALIDATOR_NOT_REJECT_AT_APPROVAL",
            ),
            json.read<List<String>>("$order.segregation"),
        )
        assertEquals(listOf("BR-APR-001", "BR-APR-002", "BR-PUR-001", "BR-PUR-002"), json.read<List<String>>("$order.rules"))

        // A supplier: one tier, a validation and an approval, and the seven bars an edit during the round adds to.
        val supplier = "$.items[3]"
        assertEquals(listOf(null), json.read<List<Int?>>("$supplier.tiers[*].upTo"))
        assertEquals(listOf("supplier.review", "supplier.approve"), json.read<List<String>>("$supplier.tiers[0].steps[*].permissions[0]"))
        assertEquals(listOf("supplier.create", "supplier.update", "supplier.block"), json.read<List<String>>("$supplier.submitPermissions"))
        assertEquals(7, json.read<List<String>>("$supplier.segregation").size)

        // A payment: one step for any amount (BR-PAY-017).
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$.items[4].tiers[0].steps[*].kind"))
        assertEquals(listOf("payment.approve"), json.read<List<String>>("$.items[4].tiers[0].steps[0].permissions"))
        assertEquals(listOf("payment.prepare"), json.read<List<String>>("$.items[4].submitPermissions"))

        // Slice 12c: an approved order's revision, the order's tiers by its revised total (BR-PUR-010); a waiting supplier invoice,
        // one step for any amount, its recorder barred (BR-PAY-022).
        assertEquals(json.read<Any>("$order.tiers"), json.read<Any>("$.items[6].tiers"))
        assertEquals(listOf("purchase_order.create"), json.read<List<String>>("$.items[6].submitPermissions"))
        assertEquals(listOf(null), json.read<List<Int?>>("$.items[7].tiers[*].upTo"))
        assertEquals(listOf("supplier_invoice.approve"), json.read<List<String>>("$.items[7].tiers[0].steps[0].permissions"))
        assertEquals(listOf("supplier_invoice.post"), json.read<List<String>>("$.items[7].submitPermissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$.items[7].segregation"))

        // Slice 13a: the period reopening, one step by another holder of `period.reopen` (BR-PER-009), its requester barred.
        assertEquals(listOf(null), json.read<List<Int?>>("$.items[1].tiers[*].upTo"))
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$.items[1].tiers[0].steps[*].kind"))
        assertEquals(listOf("period.reopen"), json.read<List<String>>("$.items[1].tiers[0].steps[0].permissions"))
        assertEquals(listOf("period.reopen"), json.read<List<String>>("$.items[1].submitPermissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$.items[1].segregation"))
    }

    @Test
    fun `TC-APR-001-03 a parameter, no permission`() {
        signedIn(TestTenants.create(), "approval_plan.read")
            .get(path, "sort" to "module")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value("sort"))
        signedIn(TestTenants.create(), "purchase_order.read")
            .get(path)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("approval_plan.read"))
    }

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
