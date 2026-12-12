package com.bbacore.integrations.bil

import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * Migration `sal_sale_contract`: the database keeps a sale that names a contract and the pre-invoice that made it together
 * (BR-BIL-010, BR-BIL-012). Each test writes the owner role's way into the contract's or the pre-invoice's side and then runs the
 * agreement function itself in the same transaction, so the check's own text is what refuses.
 */
class ContractSaleDatabaseApiTest : SaleTestBase() {
    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun emissionDesk(c: SalesCompany = company()) = EmissionDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    @Test
    fun `TC-BIL-010-09 the database keeps the sale and its pre-invoice together`() {
        val d = emissionDesk()
        val c = d.c
        val f = d.Fleet(days = 2)
        val bill = d.reviewed(f)
        val saleId = d.emit(bill).andExpect(status().isOk).read<String>("$.results[0].sale.id")
        val t = c.tenant
        val agrees = "SELECT sale_contract_agrees('$t', '$saleId')"
        val billAgrees = "SELECT billing_bill_sale_agrees('$t', '$bill')"
        assertNull(c.ownerError(agrees, billAgrees), "the emitted sale agrees as it is")

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }
        // The contract is not the customer's, or no longer in force on the sale's date.
        refused(
            "its contract is its customer's and in force",
            "UPDATE customer_contract SET valid_to = '2026-11-01', version = version + 1 WHERE id = '${f.contract.id}'",
            agrees,
        )
        // The line's price is not the contract's rate on the sale's date, or its item not the contract line's.
        refused(
            "a contract line's line is of its contract",
            "INSERT INTO customer_contract_rate (id, tenant_id, contract_line_id, valid_from, rate) " +
                "VALUES ('${UUID.randomUUID()}', '$t', '${f.post.id}', '2026-11-10', 11000)",
            agrees,
        )
        refused(
            "a contract line's line is of its contract",
            "UPDATE customer_contract_line SET valid_to = '2026-11-01', version = version + 1 WHERE id = '${f.post.id}'",
            agrees,
        )
        // A pre-invoice annulled while its sale is live.
        refused(
            "an emitted pre-invoice's sale is live",
            "UPDATE billing_bill SET status = 'ANULADA', version = version + 1 WHERE id = '$bill'",
            billAgrees,
        )
        // The deferred triggers themselves, with the guards out of the way: the commit refuses, no function is called by hand.
        refused(
            "an emitted pre-invoice's sale is live",
            "ALTER TABLE billing_bill DISABLE TRIGGER billing_bill_guard_tg",
            "UPDATE billing_bill SET status = 'ANULADA', version = version + 1 WHERE id = '$bill'",
        )
    }
}
