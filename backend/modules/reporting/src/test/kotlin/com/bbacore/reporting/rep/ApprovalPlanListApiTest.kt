package com.bbacore.reporting.rep

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * UC-APR-001: the approval plans. Here because `reporting` is the lowest module with every subject module on its classpath
 * (`assets` since slice 19b, `inventory`, `ledger`, `partners`, `purchasing` and, since slice 18c, itself), so the list is the application's whole; `approval`
 * alone declares none. A purchase order's tiers against the database are `purchasing`'s `ApprovalPlanApiTest` (TC-APR-001-05).
 */
class ApprovalPlanListApiTest : AbstractApiTest() {
    private val path = "/api/v1/approval-plans"

    @Test
    fun `TC-APR-001-02 and TC-APR-001-06 the list, with the store-credit matrix plan`() {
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
                "FIXED_ASSET_MOVEMENT",
                "ASOC_CREDIT",
                "ASOC_LOT_CANCEL",
                "ASOC_RELEASE",
                "STOCK_ADJUSTMENT",
                "STOCK_TRANSFER",
                "PERIOD_REOPEN",
                "YEAR_CLOSE",
                "CUSTOMER",
                "STORE_CREDIT_MATRIX",
                "SUPPLIER",
                "PAYROLL",
                "PAYROLL_CHANGE",
                "PAYROLL_FILE_CHANGE",
                "PAYROLL_HELD_CASE",
                "EXPENSE_REPORT",
                "IMPORT_CLOSE",
                "PAYMENT",
                "PURCHASE_ORDER",
                "PURCHASE_ORDER_REVISION",
                "SAT_PAYMENT",
                "SUPPLIER_INVOICE",
                "SUPPLIER_REGULARISATION",
                "BUDGET",
                "BUDGET_SEGMENT",
                "CUSTOMER_NOTE",
                "CUSTOMER_REFUND",
                "SALE_NOTE",
            ),
            json.read<List<String>>("$.items[*].subjectType"),
        )
        assertEquals(
            listOf(
                "assets",
                "association",
                "association",
                "association",
                "inventory",
                "inventory",
                "ledger",
                "ledger",
                "partners",
                "partners",
                "partners",
                "payroll",
                "payroll",
                "payroll",
                "payroll",
                "purchasing",
                "purchasing",
                "purchasing",
                "purchasing",
                "purchasing",
                "purchasing",
                "purchasing",
                "purchasing",
                "reporting",
                "reporting",
                "sales",
                "sales",
                "sales",
            ),
            json.read<List<String>>("$.items[*].module"),
        )

        // The purchase order: three tiers of its total (BR-PUR-001); since R3 one step up to Q25,000 (the review approves the first,
        // the authorisation the second), two above.
        val order = "$.items[18]"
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

        // TC-APR-001-06: the store-credit matrix's plan (T-AR slice A1, BR-CLI-020): one approval by another person.
        val matrix = "$.items[9]"
        assertEquals("STORE_CREDIT_MATRIX", json.read<String>("$matrix.subjectType"))
        assertEquals(listOf("store_credit_matrix.prepare"), json.read<List<String>>("$matrix.submitPermissions"))
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$matrix.tiers[0].steps[*].kind"))
        assertEquals(listOf("store_credit_matrix.approve"), json.read<List<String>>("$matrix.tiers[0].steps[0].permissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$matrix.segregation"))
        assertEquals(listOf("BR-APR-001", "BR-APR-002", "BR-CLI-020"), json.read<List<String>>("$matrix.rules"))

        // A supplier: one tier, a validation and an approval, and the seven bars an edit during the round adds to.
        val supplier = "$.items[10]"
        assertEquals(listOf(null), json.read<List<Int?>>("$supplier.tiers[*].upTo"))
        assertEquals(listOf("supplier.review", "supplier.approve"), json.read<List<String>>("$supplier.tiers[0].steps[*].permissions[0]"))
        assertEquals(listOf("supplier.create", "supplier.update", "supplier.block"), json.read<List<String>>("$supplier.submitPermissions"))
        assertEquals(7, json.read<List<String>>("$supplier.segregation").size)

        // A payment: one step for any amount (BR-PAY-017).
        // Slice 20d, T-PRL P1: a payroll run, a review by a holder of `payroll.review` then an approval by a holder of `payroll.approve`,
        // for any amount (BR-PRL-030); its preparer and the editors (the period's validator) barred from both.
        val payroll = "$.items[11]"
        assertEquals(listOf(null), json.read<List<Int?>>("$payroll.tiers[*].upTo"))
        assertEquals(listOf("VALIDATE", "APPROVE"), json.read<List<String>>("$payroll.tiers[0].steps[*].kind"))
        assertEquals(listOf("payroll.review", "payroll.approve"), json.read<List<String>>("$payroll.tiers[0].steps[*].permissions[0]"))
        assertEquals(listOf("payroll.prepare"), json.read<List<String>>("$payroll.submitPermissions"))

        // T-PRL P3 (BR-PRL-042): a pay change, one step for any amount by another holder of `payroll_change.approve`.
        assertEquals(listOf(null), json.read<List<Int?>>("$.items[12].tiers[*].upTo"))
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$.items[12].tiers[0].steps[*].kind"))
        assertEquals(listOf("payroll_change.approve"), json.read<List<String>>("$.items[12].tiers[0].steps[0].permissions"))
        assertEquals(listOf("payroll.employee"), json.read<List<String>>("$.items[12].submitPermissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$.items[12].segregation"))
        // V338 HR-3 (BR-PRL-077, ADR-0017 amendment 24): a file change, the same one step for any amount, in its own subject type.
        assertEquals("PAYROLL_FILE_CHANGE", json.read<String>("$.items[13].subjectType"))
        assertEquals(listOf("payroll_change.approve"), json.read<List<String>>("$.items[13].tiers[0].steps[0].permissions"))
        assertEquals(listOf("payroll.employee"), json.read<List<String>>("$.items[13].submitPermissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$.items[13].segregation"))
        // T-PRL-RUN RUN-1 (BR-PRL-052): a held case, the accountant's answer submits, the manager's release approves, the answerer and the
        // run's makers (the editors) barred.
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$.items[14].tiers[0].steps[*].kind"))
        assertEquals(listOf("payroll.approve"), json.read<List<String>>("$.items[14].tiers[0].steps[0].permissions"))
        assertEquals(listOf("payroll.review"), json.read<List<String>>("$.items[14].submitPermissions"))
        assertEquals(
            listOf("SUBMITTER_NOT_APPROVE", "EDITOR_NOT_APPROVE", "SUBMITTER_NOT_REJECT", "EDITOR_NOT_REJECT"),
            json.read<List<String>>("$.items[14].segregation"),
        )
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$.items[17].tiers[0].steps[*].kind"))
        assertEquals(listOf("payment.approve"), json.read<List<String>>("$.items[17].tiers[0].steps[0].permissions"))
        assertEquals(listOf("payment.prepare"), json.read<List<String>>("$.items[17].submitPermissions"))

        // Slice 12c: an approved order's revision, the order's tiers by its revised total (BR-PUR-010); a waiting supplier invoice,
        // one step for any amount, its recorder barred (BR-PAY-022).
        assertEquals(json.read<Any>("$order.tiers"), json.read<Any>("$.items[19].tiers"))
        assertEquals(listOf("purchase_order.create"), json.read<List<String>>("$.items[19].submitPermissions"))
        assertEquals(listOf(null), json.read<List<Int?>>("$.items[21].tiers[*].upTo"))
        assertEquals(listOf("supplier_invoice.approve"), json.read<List<String>>("$.items[21].tiers[0].steps[0].permissions"))
        assertEquals(listOf("supplier_invoice.post"), json.read<List<String>>("$.items[21].submitPermissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$.items[21].segregation"))

        // Slice 13a: the period reopening, one step by another holder of `period.reopen` (BR-PER-009), its requester barred.
        assertEquals(listOf(null), json.read<List<Int?>>("$.items[6].tiers[*].upTo"))
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$.items[6].tiers[0].steps[*].kind"))
        assertEquals(listOf("period.reopen"), json.read<List<String>>("$.items[6].tiers[0].steps[0].permissions"))
        assertEquals(listOf("period.reopen"), json.read<List<String>>("$.items[6].submitPermissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$.items[6].segregation"))

        // Slice 14d-2: a supplier's regularisation note, one step by a holder of `supplier_regularisation.approve` other than its requester.
        val note = "$.items[22]"
        assertEquals(listOf("supplier_regularisation.approve"), json.read<List<String>>("$note.tiers[0].steps[0].permissions"))
        assertEquals(listOf("supplier_regularisation.request"), json.read<List<String>>("$note.submitPermissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$note.segregation"))

        // Slice 18c: the budget, one step by a holder of `budget.approve` other than its creator, who submits it (BR-REP-016).
        val budget = "$.items[23]"
        assertEquals(listOf(null), json.read<List<Int?>>("$budget.tiers[*].upTo"))
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$budget.tiers[0].steps[*].kind"))
        assertEquals(listOf("budget.approve"), json.read<List<String>>("$budget.tiers[0].steps[0].permissions"))
        assertEquals(listOf("budget.prepare"), json.read<List<String>>("$budget.submitPermissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$budget.segregation"))
        assertEquals(listOf("BR-APR-001", "BR-APR-002", "BR-REP-016"), json.read<List<String>>("$budget.rules"))

        // V270, T-BUD B2: a budget segment, one step by a holder of `budget.approve` who is none of its editors (BR-REP-031).
        val segment = "$.items[24]"
        assertEquals("BUDGET_SEGMENT", json.read<String>("$segment.subjectType"))
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$segment.tiers[0].steps[*].kind"))
        assertEquals(listOf("budget.approve"), json.read<List<String>>("$segment.tiers[0].steps[0].permissions"))
        assertEquals(listOf("budget_segment.prepare", "budget.prepare"), json.read<List<String>>("$segment.submitPermissions"))
        assertEquals(
            listOf("SUBMITTER_NOT_APPROVE", "EDITOR_NOT_APPROVE", "SUBMITTER_NOT_REJECT", "EDITOR_NOT_REJECT"),
            json.read<List<String>>("$segment.segregation"),
        )

        // Slice 17-adj: a stock adjustment, one step by a holder of `stock_adjustment.approve` (BR-INV-030), its requester barred.
        val adjustment = "$.items[4]"
        assertEquals(listOf(null), json.read<List<Int?>>("$adjustment.tiers[*].upTo"))
        assertEquals(listOf("APPROVE"), json.read<List<String>>("$adjustment.tiers[0].steps[*].kind"))
        assertEquals(listOf("stock_adjustment.approve"), json.read<List<String>>("$adjustment.tiers[0].steps[0].permissions"))
        assertEquals(listOf("stock_adjustment.create"), json.read<List<String>>("$adjustment.submitPermissions"))
        assertEquals(listOf("SUBMITTER_NOT_APPROVE", "SUBMITTER_NOT_REJECT"), json.read<List<String>>("$adjustment.segregation"))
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

    @Test
    fun `TC-APR-001-07 inUse follows the active profiles of the company`() {
        val tenant = TestTenants.create()
        // A profile that opens purchase orders, one that could open suppliers but is inactive, and the reader's own.
        TestUsers.createProfile(tenant, "COMPRAS_X", "purchase_order.create")
        val inactive = TestUsers.createProfile(tenant, "PROV_X", "supplier.create")
        TestTenants.asOwner(tenant) { connection ->
            connection.prepareStatement("UPDATE profile SET active = false, version = version + 1 WHERE id = ?").use {
                it.setObject(1, inactive)
                it.executeUpdate()
            }
        }
        val inUse =
            JsonPath.parse(
                signedIn(tenant, "approval_plan.read")
                    .get(path)
                    .andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsString,
            )
        val types = inUse.read<List<String>>("$.items[*].subjectType")
        val flags = inUse.read<List<Boolean>>("$.items[*].inUse")
        val byType = types.zip(flags).toMap()
        assertEquals(types.size, byType.size)
        assertEquals(true, byType["PURCHASE_ORDER"])
        assertEquals(false, byType["SUPPLIER"], "a plan only an inactive profile can open is not in use")
        assertEquals(false, byType["ASOC_CREDIT"])
        assertEquals(false, byType["BUDGET"], "no profile of this company grants a budget's submit permission")
    }
}
