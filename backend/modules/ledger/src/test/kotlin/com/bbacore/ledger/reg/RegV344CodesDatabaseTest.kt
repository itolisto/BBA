package com.bbacore.ledger.reg

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The V344 registration of T-REF's codes (`V20261224110000__reg_v344_codes`) on the database: the closed lists it widens hold the
 * codes T-REF's stages need and still hold what they had. It adds no table, row or behaviour, so the test reads the catalogue.
 */
class RegV344CodesDatabaseTest : AbstractApiTest() {
    private fun definition(name: String): String {
        val tenant = TestTenants.create()
        return TestTenants
            .query(tenant, "SELECT pg_get_constraintdef(oid) AS def FROM pg_constraint WHERE conname = ?", name)
            .single()["def"] as String
    }

    private fun quoted(text: String) = Regex("'([A-Z_0-9]+)'").findAll(text).map { it.groupValues[1] }.toSet()

    @Test
    fun `the customer refund is an approval subject of one step that may be withdrawn`() {
        val tenant = TestTenants.create()
        assertTrue(definition("approval_round_subject_type_ck").contains("'CUSTOMER_REFUND'"))
        assertTrue(definition("approval_round_step_count_ck").contains("'CUSTOMER_REFUND'"))
        val steps = TestTenants.query(tenant, "SELECT approval_subject_steps(?) AS n", "CUSTOMER_REFUND").single()["n"] as Number
        assertEquals(1, steps.toInt())
        val withdrawn = quoted(definition("approval_round_withdrawn_ck"))
        val expected =
            listOf("CUSTOMER_REFUND", "SUPPLIER_INVOICE", "PURCHASE_ORDER_REVISION", "CUSTOMER_NOTE", "SALE_NOTE", "PAYROLL")
        assertTrue(withdrawn.containsAll(expected), "$withdrawn")
    }

    @Test
    fun `the role, the two documents and the bank-reference kinds are admitted`() {
        val roles = quoted(definition("system_account_role_ck"))
        assertTrue("CUSTOMER_REFUNDS_PAYABLE" in roles)
        assertEquals(56, roles.size, "fifty-five roles before this registration, one added")

        val documents = quoted(definition("journal_entry_document_ck"))
        val admitted = listOf("CUSTOMER_REFUND", "CUSTOMER_REFUND_TRANSFER", "SALE_NOTE", "PAYROLL_LOT", "ASSOCIATION_LOT")
        assertTrue(documents.containsAll(admitted), "$documents")

        val references = definition("bank_reference_document_kind_ck")
        for (type in listOf("CUSTOMER_REFUND", "SALE_NOTE", "ASSOCIATION_DISBURSEMENT", "STORE_CREDIT_BATCH", "RECEIPT")) {
            assertTrue(references.contains("'$type'"), "bank_reference_document_kind_ck lacks $type")
        }
    }
}
