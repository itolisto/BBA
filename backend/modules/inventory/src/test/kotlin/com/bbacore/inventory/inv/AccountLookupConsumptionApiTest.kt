package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-COA-010 `purpose=CONSUMPTION` against UC-INV-032: the lookup of `ledger` and the request of `inventory` ask one function
 * (`ledger.api.ConsumptionAccounts`), so they agree on every account of the chart. Departure from the design row: no bank account's ledger
 * account is built, because the database refuses a bank account on an expense account (`bank_account_guard`, BR-TRE-002); the
 * `AccountHolds` question is still asked of every candidate and treasury's own tests answer it.
 */
class AccountLookupConsumptionApiTest : AbstractApiTest() {
    @Test
    fun `TC-COA-010-07 purpose CONSUMPTION is UC-INV-032's test`() {
        val c = AdjustmentCompany({ tenant, permissions -> signedIn(tenant, *permissions) })
        // The role INVENTORY_ADJUSTMENT names 612010158; a subledger role on 6130101's account puts its group out; an item class' cost
        // account and an inactive account are out too. (A bank account's ledger account is an asset account, which the database
        // guarantees, so the `AccountHolds` question is asked of every candidate and answered by treasury's own tests.)
        c.owner(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'SUPPLIERS', '${c.account("613010101")}')",
            "INSERT INTO item_class (id, tenant_id, code, name, cost_account_id) VALUES " +
                "('${UUID.randomUUID()}', '${c.tenant}', 'AB', 'Nodo', '${c.account("612010112")}')",
            "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '612010110'",
        )
        val consumable = c.stocked(quantity = 1_000_000_000, value = 1_000_000, fields = """"consumable":true""")
        val cashier = signedIn(c.tenant, "account.lookup", "stock_adjustment.create")

        val offered =
            cashier
                .get("/api/v1/account-lookup", "purpose" to "CONSUMPTION", "size" to "200")
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].code")
        assertTrue(offered.isNotEmpty() && "612010109" in offered, "the plain expense accounts are offered")
        val excluded = setOf("612010158", "613010101", "613010102", "612010112", "612010110", "6120101", "113010201")
        assertTrue(offered.none { it in excluded }, "none of the refused accounts is offered: $offered")

        fun request(code: String) =
            c.request(
                c.body("CONSUMO_INTERNO", listOf(AdjLine(consumable, 1_000)), extra = """"consumptionAccountId":"${c.account(code)}""""),
            )
        offered.forEach { request(it).andExpect(status().isCreated) }
        // Each excluded account is refused for its own reason, and never one the lookup offers.
        val reasons =
            mapOf(
                "612010158" to "SYSTEM_ROLE",
                "613010101" to "SYSTEM_ROLE",
                "613010102" to "SUBLEDGER_GROUP",
                "612010112" to "ITEM_ACCOUNT",
                "612010110" to "INACTIVE",
                "6120101" to "NOT_POSTING",
                "113010201" to "NOT_EXPENSE",
            )
        reasons.forEach { (code, reason) ->
            request(code)
                .andExpect(status().isUnprocessableEntity)
                .andExpect(jsonPath("$.code").value("INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED"))
                .andExpect(jsonPath("$.params.reason").value(reason))
        }
        // The two paths agree on the whole chart: the accounts the request refuses are exactly those the lookup leaves out.
        val everyPostingExpense =
            c
                .rows("SELECT code FROM account WHERE family = 'EXPENSE' AND role = 'POSTING' AND status = 'ACTIVE' ORDER BY code")
                .map { it["code"] as String }
        val refusedByRequest = everyPostingExpense.filter { it !in offered }
        assertTrue(refusedByRequest.isNotEmpty() && everyPostingExpense.size > offered.size)
        refusedByRequest.forEach { code ->
            request(code)
                .andExpect(status().isUnprocessableEntity)
                .andExpect(jsonPath("$.code").value("INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED"))
        }
        // hasNext is right when the allowed accounts exceed one page.
        val firstPage = cashier.get("/api/v1/account-lookup", "purpose" to "CONSUMPTION", "size" to "10").andExpect(status().isOk)
        firstPage.andExpect(jsonPath("$.page.hasNext").value(offered.size > 10))
        assertEquals(offered.take(10), firstPage.read<List<String>>("$.items[*].code"))
        val last =
            cashier.get(
                "/api/v1/account-lookup",
                "purpose" to "CONSUMPTION",
                "size" to "10",
                "page" to "${(offered.size - 1) / 10 + 1}",
            )
        last.andExpect(jsonPath("$.page.hasNext").value(false))
    }
}
