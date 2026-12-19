package com.bbacore.ledger.reg

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The V338 registration (`V20261219000000__reg_v338_codes`, slice PRL-0 of T-PRL-HR) on the database: the closed lists it widens hold
 * the codes the V338 tracks need and still hold every code they had. It adds no table, row or behaviour, so the test reads the
 * catalogue. A track that restates one of these objects from older text drops a code silently; this fails instead.
 */
class RegV338CodesDatabaseTest : AbstractApiTest() {
    private fun definition(name: String): String {
        val tenant = TestTenants.create()
        return TestTenants
            .query(tenant, "SELECT pg_get_constraintdef(oid) AS def FROM pg_constraint WHERE conname = ?", name)
            .single()["def"] as String
    }

    private fun quoted(text: String) = Regex("'([A-Z_0-9]+)'").findAll(text).map { it.groupValues[1] }.toSet()

    @Test
    fun `the approval subjects of the V338 tracks are admitted with their steps and none is withdrawable`() {
        val tenant = TestTenants.create()
        val steps =
            mapOf(
                "PAYROLL_HELD_CASE" to 1,
                "PAYROLL_FILE_CHANGE" to 1,
                "ASOC_CREDIT" to 1,
                "ASOC_RELEASE" to 2,
                "ASOC_LOT_CANCEL" to 1,
            )
        val type = definition("approval_round_subject_type_ck")
        val counts = definition("approval_round_step_count_ck")
        for ((subject, count) in steps) {
            assertTrue(type.contains("'$subject'"), "approval_round_subject_type_ck lacks $subject")
            assertTrue(counts.contains("'$subject'"), "approval_round_step_count_ck lacks $subject")
            val n = TestTenants.query(tenant, "SELECT approval_subject_steps(?) AS n", subject).single()["n"] as Number
            assertEquals(count, n.toInt(), "approval_subject_steps($subject)")
        }
        // The V270 subjects and PAYROLL's two steps are kept (ADR-0017 amendment 22).
        assertTrue(quoted(type).containsAll(listOf("BUDGET_SEGMENT", "PAYROLL_CHANGE", "STORE_CREDIT_MATRIX", "PAYROLL", "SUPPLIER")))
        assertEquals(2, (TestTenants.query(tenant, "SELECT approval_subject_steps('PAYROLL') AS n").single()["n"] as Number).toInt())
        assertTrue(counts.contains("'PAYROLL'"), "PAYROLL stays in the step-count check")
        // Only the payroll run joins the withdrawable subjects (RUN-2's recall: ADR-0017 amendment 23); the new subjects do not.
        val withdrawn = definition("approval_round_withdrawn_ck")
        assertTrue(withdrawn.contains("'PAYROLL'"), "PAYROLL is withdrawable")
        for (subject in steps.keys) assertFalse(withdrawn.contains("'$subject'"), "$subject must not be withdrawable")
        assertTrue(quoted(withdrawn).containsAll(listOf("SUPPLIER_INVOICE", "PURCHASE_ORDER_REVISION", "CUSTOMER_NOTE", "SALE_NOTE")))
    }

    @Test
    fun `the role, the origin, the documents and the bank-reference kinds are admitted`() {
        val roles = definition("system_account_role_ck")
        assertTrue(roles.contains("'JUDICIAL_WITHHOLDINGS_PAYABLE'"))
        assertEquals(55, quoted(roles).size, "fifty-four roles before this registration, one added")
        assertTrue(quoted(roles).containsAll(listOf("PAYROLL_ADVANCES", "EMPLOYEE_LOANS", "VAT_WITHHELD_RECEIVED", "CASH", "YEAR_RESULT")))

        assertTrue(definition("journal_entry_origin_check").contains("'ASSOCIATION'"))
        assertTrue(quoted(definition("journal_entry_origin_check")).containsAll(listOf("MANUAL", "PAYROLL", "LEDGER", "INVENTORY")))
        val originType = definition("journal_entry_origin_type_ck")
        assertTrue(originType.contains("'ASSOCIATION'") && originType.contains("'PAYROLL'") && originType.contains("'LEDGER'"))

        val documents = definition("journal_entry_document_ck")
        val admitted =
            listOf(
                "PAYROLL_PAYMENT",
                "PAYROLL_LOT",
                "PAYROLL_BENEFIT_PAYMENT",
                "PAYROLL_CONTRIBUTION_PAYMENT",
                "PAYROLL_RUN",
                "ASSOCIATION_DISBURSEMENT",
                "ASSOCIATION_SAVING",
                "ASSOCIATION_PAYMENT",
                "ASSOCIATION_LOT",
                "YEAR_CLOSE",
                "STOCK_ADJUSTMENT",
                "SUPPLIER_REGULARISATION",
                "CASH_DEPOSIT_CONFIRMATION",
            )
        for (document in admitted) {
            assertTrue(documents.contains("'$document'"), "journal_entry_document_ck lacks $document")
        }

        val references = definition("bank_reference_document_kind_ck")
        val kinds =
            listOf("PAYROLL_PAYMENT", "PAYROLL_BENEFIT_PAYMENT", "STORE_CREDIT_BATCH", "ADVANCE_REFUND", "ASSOCIATION_DISBURSEMENT")
        for (type in kinds) {
            assertTrue(references.contains("'$type'"), "bank_reference_document_kind_ck lacks $type")
        }
    }
}
