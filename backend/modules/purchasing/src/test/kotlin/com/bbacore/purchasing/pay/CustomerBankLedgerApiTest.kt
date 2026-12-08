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
 * TC-PAY-003-31 for the suppliers). Tested on the sales account: since 2026-11-24 the own IVA debit account is only its role's
 * account, and BR-TRE-007 keeps a bank account out of the receivables group, so the sales account is the one own account with
 * siblings a bank account may sit beside.
 */
class CustomerBankLedgerApiTest : AbstractApiTest() {
    @Test
    fun `TC-CLI-003-10 a bank account's ledger account is never a customer's own account`() {
        val c = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })
        // The sales role on an asset account of the IVA credit group (BR-TRE-007 keeps banks out of the receivables, payables and
        // inventory groups only; nothing ties a role to a family), and two bank accounts beside it, one closed.
        c.role("SALES", Codes.OTHER_VAT)
        c.bankAccount("112020106", "BI IVA", true)
        c.bankAccount("112020107", "BAC IVA", false)
        val seller = signedIn(c.tenant, "customer.read", "customer.create")
        listOf("112020106", "112020107").forEachIndexed { index, code ->
            val refused =
                seller.post(
                    "/api/v1/customers",
                    """{"legalName":"Banco al lado","nit":"8810${index}0$index","segment":"INSTITUCIONAL","salesAccountId":"${c.account(
                        code,
                    )}"}""",
                    key(),
                )
            refused.andExpect(status().isBadRequest)
            assertEquals(listOf("salesAccountId" to "REFERENCE_NOT_ALLOWED"), refused.fieldErrors(), code)
        }
        // The control: a sibling no bank account holds.
        val ok =
            seller
                .post(
                    "/api/v1/customers",
                    """{"legalName":"Al lado sin banco","nit":"88109999","segment":"INSTITUCIONAL","salesAccountId":"${c.account(
                        "112020104",
                    )}"}""",
                    key(),
                ).andExpect(status().isCreated)
        assertEquals("112020104", ok.read<String>("$.salesAccount.code"))
    }
}
