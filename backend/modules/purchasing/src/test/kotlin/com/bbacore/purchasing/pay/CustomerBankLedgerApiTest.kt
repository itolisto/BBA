package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * UC-CLI-003 E4, BR-CLI-012: a customer's own account is never a bank account's ledger account, active or not. In `purchasing`
 * because `treasury`, whose bank accounts answer `ledger.api.AccountHolds`, is not reachable from `partners`' tests (as
 * TC-PAY-003-31 for the suppliers).
 */
class CustomerBankLedgerApiTest : AbstractApiTest() {
    @Test
    fun `TC-CLI-003-10 a bank account's ledger account is never a customer's own account`() {
        val c = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })
        // The IVA debit role on an asset account of the IVA credit group (BR-TRE-007 keeps banks out of the subledger groups only),
        // and two bank accounts beside it, one closed.
        c.role("VAT_DEBIT", Codes.OTHER_VAT)
        c.bankAccount("112020106", "BI IVA", true)
        c.bankAccount("112020107", "BAC IVA", false)
        val seller = signedIn(c.tenant, "customer.read", "customer.create")
        listOf("112020106", "112020107").forEachIndexed { index, code ->
            val refused =
                seller.post(
                    "/api/v1/customers",
                    """{"legalName":"Banco al lado","nit":"8810${index}0$index","vatDebitAccountId":"${c.account(code)}"}""",
                    key(),
                )
            refused.andExpect(status().isBadRequest)
            assertEquals(listOf("vatDebitAccountId" to "REFERENCE_NOT_ALLOWED"), refused.fieldErrors(), code)
        }
        // The control: a sibling no bank account holds.
        val ok =
            seller
                .post(
                    "/api/v1/customers",
                    """{"legalName":"Al lado sin banco","nit":"88109999","vatDebitAccountId":"${c.account("112020104")}"}""",
                    key(),
                ).andExpect(status().isCreated)
        assertEquals("112020104", ok.read<String>("$.vatDebitAccount.code"))
    }
}
