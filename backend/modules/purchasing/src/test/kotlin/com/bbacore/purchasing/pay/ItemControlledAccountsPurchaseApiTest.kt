package com.bbacore.purchasing.pay

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.api.DteCandidate
import com.bbacore.purchasing.api.ReceivedDteChecks
import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 12a stage 3: an account a catalogue node or a product names, or one in the group (same parent) of an account one names as
 * inventory, is not a bank account's ledger account (TC-TRE-003-07, BR-TRE-007), the other side of a bank movement (TC-TRE-007-11,
 * BR-TRE-005), the account of an expense line of a supplier invoice (TC-PAY-003-35, BR-PAY-009), nor a received DTE's expense
 * account (TC-INT-003-13, BR-INT-005): BR-INV-015 as built, through `ledger.api.ControlledAccounts`. Here, where purchasing sees
 * inventory and treasury both.
 */
class ItemControlledAccountsPurchaseApiTest : AbstractApiTest() {
    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var dteChecks: ReceivedDteChecks

    /** A company whose products name, as the owner: 113020101 as inventory, 411010202 as sales, 511010101 as cost, and 112040104 as
     * inventory (so its group, 1120401, is controlled too). */
    private fun company(): PayCompany {
        val c = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })
        val (first, second) = c.product() to c.product()
        c.owner(
            "UPDATE product SET inventory_account_id = '${c.account("113020101")}', sales_account_id = '${c.account("411010202")}', " +
                "cost_account_id = '${c.account("511010101")}', version = version + 1 WHERE id = '$first'",
            "UPDATE product SET inventory_account_id = '${c.account("112040104")}', version = version + 1 WHERE id = '$second'",
        )
        return c
    }

    @Test
    fun `TC-TRE-003-07 a bank account's ledger account is not an item's controlled account`() {
        val c = company()
        val treasurer = signedIn(c.tenant, "bank.read", "bank_account.create")

        fun create(code: String) =
            treasurer.post(
                "/api/v1/bank-accounts",
                """{"name":"Cuenta $code","bankName":"G&T Continental","accountType":"MONETARIA","accountNumber":"$code",""" +
                    """"ledgerAccountId":"${c.account(code)}"}""",
                key(),
            )
        listOf("113020101", "112040105").forEach { code ->
            val refused = create(code).expectError(400, "VALIDATION_FAILED")
            assertEquals(listOf("ledgerAccountId" to "REFERENCE_NOT_ALLOWED"), refused.fieldErrors(), code)
        }
        create("111020104").andExpect(status().isCreated)
        // The database refuses it to the owner too (bank_account_item_guard).
        val message =
            c.ownerError(
                "INSERT INTO bank_account (tenant_id, name, bank_name, account_type, account_number, ledger_account_id) VALUES " +
                    "('${c.tenant}', 'X', 'Y', 'MONETARIA', '9', '${c.account("112040106")}')",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("BR-INV-015"), message)
    }

    @Test
    fun `TC-TRE-004-07 a bank account's new ledger account is not an item's controlled account`() {
        val c = company()
        val treasurer = signedIn(c.tenant, "bank.read", "bank_account.create", "bank_account.update")
        val id =
            treasurer
                .post(
                    "/api/v1/bank-accounts",
                    """{"name":"G&T","bankName":"G&T Continental","accountType":"MONETARIA","accountNumber":"77",""" +
                        """"ledgerAccountId":"${c.account("111020104")}"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        listOf("113020101", "112040105").forEach { code ->
            val refused =
                treasurer
                    .patch("/api/v1/bank-accounts/$id", """{"ledgerAccountId":"${c.account(code)}"}""", "\"1\"")
                    .expectError(400, "VALIDATION_FAILED")
            assertEquals(listOf("ledgerAccountId" to "REFERENCE_NOT_ALLOWED"), refused.fieldErrors(), code)
        }
        treasurer
            .patch(
                "/api/v1/bank-accounts/$id",
                """{"ledgerAccountId":"${c.account("111020105")}"}""",
                "\"1\"",
            ).andExpect(status().isOk)
        // The database refuses the change to the owner too.
        val message =
            c.ownerError(
                "UPDATE bank_account SET ledger_account_id = '${c.account("113020101")}', version = version + 1 WHERE id = '$id'",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("BR-INV-015"), message)
    }

    @Test
    fun `TC-TRE-007-11 a bank movement's other side is not an item's controlled account`() {
        val c = company()
        val treasurer = signedIn(c.tenant, "bank.read", "bank_movement.create")

        fun record(code: String) =
            treasurer.post(
                "/api/v1/bank-movements",
                """{"kind":"NOTA_DEBITO_BANCARIA","bankAccountId":"${c.bank}","date":"${c.today()}","amount":4500,""" +
                    """"bankReference":"ND-$code","concept":"Prueba","counterpartAccountId":"${c.account(code)}"}""",
                key(),
            )
        listOf("511010101", "411010202", "112040102").forEach { code ->
            val refused = record(code).expectError(400, "VALIDATION_FAILED")
            assertEquals(listOf("counterpartAccountId" to "REFERENCE_NOT_ALLOWED"), refused.fieldErrors(), code)
        }
        record(Codes.OTHER_EXPENSE).andExpect(status().isCreated)
    }

    @Test
    fun `TC-TRE-003-08 a bank account's ledger account is not a node's sales account for a branch`() {
        val c = company()
        val node = UUID.randomUUID()
        c.owner(
            "INSERT INTO item_class (id, tenant_id, code, name) VALUES ('$node', '${c.tenant}', 'SO', 'Souvenirs')",
            "INSERT INTO item_class_branch_account (tenant_id, node_id, branch_id, sales_account_id, created_by) VALUES " +
                "('${c.tenant}', '$node', '${c.b1}', '${c.account("111020105")}', '${UUID.randomUUID()}')",
        )
        // T-PRICE stage 4 (R-21 b): the application answers first (`ControlledAccounts.controlledAmong`), the database backs it.
        // A branch's sales account is an income account (`ItemAccountRules`, NATURE) and a bank's ledger account an asset one
        // (BR-TRE-002): only the owner names an asset account for a branch, as above, so the refusal checked is BR-INV-015's.
        val refused =
            signedIn(c.tenant, "bank.read", "bank_account.create")
                .post(
                    "/api/v1/bank-accounts",
                    """{"name":"Cuenta SO","bankName":"G&T Continental","accountType":"MONETARIA","accountNumber":"77",""" +
                        """"ledgerAccountId":"${c.account("111020105")}"}""",
                    key(),
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("ledgerAccountId" to "REFERENCE_NOT_ALLOWED"), refused.fieldErrors())
        val message =
            c.ownerError(
                "INSERT INTO bank_account (tenant_id, name, bank_name, account_type, account_number, ledger_account_id) VALUES " +
                    "('${c.tenant}', 'X', 'Y', 'MONETARIA', '9', '${c.account("111020105")}')",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("BR-INV-015"), message)
    }

    @Test
    fun `TC-PAY-003-35 an expense line's account is not an item's controlled account`() {
        val c = company()
        listOf("511010101", "112040102").forEach { code ->
            val refused = c.record(c.body(listOf(c.expense(11_200, account = code)))).expectError(400, "VALIDATION_FAILED")
            assertEquals(listOf("lines[0].accountId" to "REFERENCE_NOT_ALLOWED"), refused.fieldErrors(), code)
        }
        c.record(c.body(listOf(c.expense(11_200)))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-INT-003-13 a received DTE's expense account is not an item's controlled account`() {
        val c = company()
        val controlled = c.supplier(debit = "511010101")
        val ordinary = c.supplier(debit = Codes.EXPENSE)

        fun findings(supplier: UUID): List<String> {
            val nit = c.query("SELECT nit FROM supplier WHERE id = ?", supplier).single()["nit"] as String
            val candidate = DteCandidate(UUID.randomUUID(), nit, "A1", dte(), null, c.today(), "FACT", 11_200, 1_200)
            val check = tenantTransaction.execute(c.tenant) { dteChecks.check(listOf(candidate)) }.getValue(candidate.key)
            return checkNotNull(check.expense).findings.map { it.code }
        }
        assertEquals(listOf("DEBIT_ACCOUNT_NOT_ALLOWED"), findings(controlled))
        assertEquals(emptyList<String>(), findings(ordinary))
    }
}
