package com.bbacore.reporting.fin

import com.bbacore.ledger.api.AccountInactivationHolds
import com.bbacore.ledger.api.InactivationHolder
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID

/**
 * BR-COA-009: the holds of UC-COA-008, answered by the modules above the ledger through `ledger.api.AccountInactivationHolds`. They
 * are tested here, which sees every module: a bank account, an item, a catalogue node and an asset class each hold their account;
 * a supplier's and a customer's own accounts are probed on an account nothing names (the statements run, and answer none).
 */
class AccountInactivationHoldsApiTest : AbstractApiTest() {
    @Autowired private lateinit var holds: List<AccountInactivationHolds>

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun holder(
        tenant: UUID,
        account: UUID,
    ): List<InactivationHolder> = tenantTransaction.execute(tenant) { holds.mapNotNull { it.holder(account) } }

    @Test
    fun `TC-COA-008-08 the modules above the ledger hold their accounts`() {
        val tenant = TestTenants.create()
        val chart = LedgerSeed.chart(tenant)

        fun owner(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach(st::execute) } }

        fun account(code: String) = chart.getValue(code)
        val free = account("111010102")
        // An account nothing names: every implementation runs its statements and answers none.
        assertEquals(emptyList<InactivationHolder>(), holder(tenant, free))

        owner(
            "INSERT INTO bank_account (tenant_id, name, bank_name, account_type, account_number, ledger_account_id) " +
                "VALUES ('$tenant', 'Cuenta Monetaria', 'Banco', 'MONETARIA', '1234567', '${account("111020101")}')",
        )
        assertEquals(listOf(InactivationHolder("BANK_ACCOUNT", "Cuenta Monetaria")), holder(tenant, account("111020101")))

        val node = UUID.randomUUID()
        owner(
            "INSERT INTO item_class (id, tenant_id, code, name, sales_account_id) VALUES ('$node', '$tenant', 'AB', 'Nodo', '${account(
                "411010202",
            )}')",
        )
        assertEquals(listOf(InactivationHolder("ITEM_CLASS", "AB")), holder(tenant, account("411010202")))

        val product = UUID.randomUUID()
        owner(
            "INSERT INTO product (id, tenant_id, code, name, kind, cost_account_id) " +
                "VALUES ('$product', '$tenant', 'P-1', 'Producto', 'PRODUCTO', '${account("511010101")}')",
            "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$product', 0, 100)",
        )
        assertEquals(listOf(InactivationHolder("ITEM", "P-1")), holder(tenant, account("511010101")))

        owner(
            "INSERT INTO fixed_asset_class " +
                "(tenant_id, code, name, rate_bp, asset_account_id, accumulated_account_id, expense_account_id) " +
                "VALUES ('$tenant', 'MOB', 'Mobiliario', 2000, '${account(
                    "121010102",
                )}', '${account("121010186")}', '${account("612010101")}')",
        )
        listOf("121010102", "121010186", "612010101").forEach {
            assertTrue(holder(tenant, account(it)).contains(InactivationHolder("ASSET_CLASS", "MOB")), it)
        }
    }
}
