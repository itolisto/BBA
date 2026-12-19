package com.bbacore.ledger.reg

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The V270 registration (`V20261214000000__reg_v270_codes`) on the database: the closed lists it widens hold the codes the three V270
 * tracks need and still hold the codes they had. It adds no table, row or behaviour, so the test reads the catalogue. A track that
 * restates one of these objects from older text drops a code silently; this fails instead.
 */
class RegV270CodesDatabaseTest : AbstractApiTest() {
    private fun definition(name: String): String {
        val tenant = TestTenants.create()
        return TestTenants
            .query(tenant, "SELECT pg_get_constraintdef(oid) AS def FROM pg_constraint WHERE conname = ?", name)
            .single()["def"] as String
    }

    private fun quoted(text: String) = Regex("'([A-Z_0-9]+)'").findAll(text).map { it.groupValues[1] }.toSet()

    @Test
    fun `the approval subjects of the V270 tracks are admitted with one step`() {
        val tenant = TestTenants.create()
        val subjects = listOf("BUDGET_SEGMENT", "PAYROLL_CHANGE", "STORE_CREDIT_MATRIX")
        val type = definition("approval_round_subject_type_ck")
        val steps = definition("approval_round_step_count_ck")
        for (subject in subjects) {
            assertTrue(type.contains("'$subject'"), "approval_round_subject_type_ck lacks $subject")
            assertTrue(steps.contains("'$subject'"), "approval_round_step_count_ck lacks $subject")
            val n = TestTenants.query(tenant, "SELECT approval_subject_steps(?) AS n", subject).single()["n"] as Number
            assertEquals(1, n.toInt(), "approval_subject_steps($subject)")
        }
        // The subjects of the parity sprint are kept, and PAYROLL goes to two steps with T-PRL's P1 (ADR-0017 amendment 22,
        // V20261214510000__apr_payroll_two_steps).
        assertTrue(quoted(type).containsAll(listOf("SUPPLIER", "SAT_PAYMENT", "PAYROLL", "YEAR_CLOSE", "SALE_NOTE")))
        val payroll = TestTenants.query(tenant, "SELECT approval_subject_steps('PAYROLL') AS n").single()["n"] as Number
        assertEquals(2, payroll.toInt())
        // None of the three is withdrawable (each list says so).
        val withdrawn = definition("approval_round_withdrawn_ck")
        for (subject in subjects) assertFalse(withdrawn.contains("'$subject'"), "$subject must not be withdrawable")
    }

    @Test
    fun `the roles, the payroll benefit document and the bank-reference kinds are admitted`() {
        val roles = definition("system_account_role_ck")
        val added = listOf("PAYROLL_ADVANCES", "PAYROLL_COMMISSIONS", "EMPLOYEE_LOANS", "ASSOCIATION_FEES_PAYABLE", "VAT_WITHHELD_RECEIVED")
        for (role in added) {
            assertTrue(roles.contains("'$role'"), "system_account_role_ck lacks $role")
        }
        // 54 roles after this registration; V20261219000000__reg_v338_codes adds more (RegV338CodesDatabaseTest holds the count).
        assertTrue(quoted(roles).size >= 54, "fifty roles before this registration, four added")
        assertTrue(definition("journal_entry_document_ck").contains("'PAYROLL_BENEFIT_PAYMENT'"))
        val references = definition("bank_reference_document_kind_ck")
        for (type in listOf("PAYROLL_PAYMENT", "PAYROLL_BENEFIT_PAYMENT", "STORE_CREDIT_BATCH", "ADVANCE_REFUND")) {
            assertTrue(references.contains("'$type'"), "bank_reference_document_kind_ck lacks $type")
        }
    }
}
