package com.bbacore.app

import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.ConsumptionAccounts
import com.bbacore.ledger.api.ControlledAccounts
import com.bbacore.testsupport.AbstractIntegrationTest
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest

/**
 * BR-INV-032's test (`ledger.api.ConsumptionAccounts`) asks every implementation of `AccountHolds` and `ControlledAccounts` it finds. An
 * empty list would silently stop refusing a bank account's or an item's account (an upper module missing from the wiring), so the whole
 * application must hold both: `treasury`'s bank accounts and `inventory`'s item accounts (UC-COA-010, UC-INV-032 E5).
 */
@SpringBootTest(classes = [BbaApplication::class])
class ConsumptionAccountsWiringTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var consumption: ConsumptionAccounts

    @Autowired
    private lateinit var holds: List<AccountHolds>

    @Autowired
    private lateinit var controlled: List<ControlledAccounts>

    @Test
    fun `the consumption test sees the bank accounts' and the items' holders`() {
        assertNotNull(consumption)
        assertTrue(
            holds.any { it.javaClass.simpleName.contains("BankAccountHolds") },
            "treasury's bank accounts answer AccountHolds: $holds",
        )
        assertTrue(
            controlled.any { it.javaClass.simpleName.contains("ItemControlledAccounts") },
            "inventory's item accounts answer ControlledAccounts: $controlled",
        )
    }
}
