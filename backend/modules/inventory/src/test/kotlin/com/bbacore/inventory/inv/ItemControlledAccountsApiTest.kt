package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Slice 12a stage 3: the accounts a catalogue node or a product names are controlled (BR-INV-015). Here the role direction
 * (UC-COA-007 E6, through `ledger.api.ControlledAccounts`, which inventory answers) and the item side's database guard; the bank
 * account, the bank movement and the supplier invoice line are tested in `purchasing`, which sees treasury too.
 */
class ItemControlledAccountsApiTest : AbstractApiTest() {
    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val chart: Map<String, UUID> = LedgerSeed.chart(tenant)

        fun account(code: String): UUID = chart.getValue(code)

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.prepareStatement(sql).use { s -> s.executeUpdate() } }

        /** A class (level 1) naming [column] = [code], as the owner; its id. */
        fun node(
            code: String,
            column: String,
            account: String,
        ): UUID {
            val id = UUID.randomUUID()
            val named = account(account)
            owner("INSERT INTO item_class (id, tenant_id, code, name, $column) VALUES ('$id', '$tenant', '$code', 'Nodo', '$named')")
            return id
        }

        /** A product naming [column] = [code], as the owner; its id. */
        fun product(
            code: String,
            column: String,
            account: String,
        ): UUID {
            val id = UUID.randomUUID()
            val named = account(account)
            // With its base price tier in the same transaction (BR-INV-006, a deferred check).
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.execute(
                        "INSERT INTO product (id, tenant_id, code, name, kind, $column) " +
                            "VALUES ('$id', '$tenant', '$code', 'Producto', 'PRODUCTO', '$named')",
                    )
                    st.execute(
                        "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$id', 0, 100)",
                    )
                }
            }
            return id
        }

        fun role(
            role: String,
            code: String,
        ) = owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${account(code)}')")
    }

    @Test
    fun `TC-COA-007-15 a role cannot name an account a node or a product names under another kind`() {
        val c = Company()
        val node = c.node("AB", "sales_account_id", "411010202")
        c.product("P-1", "cost_account_id", "511010101")
        val accountant = signedIn(c.tenant, "account.read", "account.update")

        fun put(
            role: String,
            code: String,
        ) = accountant.put("/api/v1/system-accounts/$role", """{"accountId":"${c.account(code)}"}""", "\"0\"")
        put("COST_OF_SALES", "411010202")
            .expectError(422, "COA_ACCOUNT_HELD")
            .andExpect(jsonPath("$.params.account").value("411010202"))
            .andExpect(jsonPath("$.params.holder").value("ITEM_ACCOUNT"))
        put("SALES", "511010101").expectError(422, "COA_ACCOUNT_HELD").andExpect(jsonPath("$.params.holder").value("ITEM_ACCOUNT"))
        // An inactive node still holds its accounts (it can be reactivated).
        c.owner("UPDATE item_class SET active = false, version = version + 1 WHERE id = '$node'")
        put("CASH", "411010202").expectError(422, "COA_ACCOUNT_HELD")
        assertEquals(0, TestTenants.query(c.tenant, "SELECT 1 FROM system_account").size)

        // The database refuses the same for the owner.
        refused("23514", "held by a catalogue node or a product") { c.role("RECEIVABLES", "411010202") }
        refused("23514", "held by a catalogue node or a product") { c.role("INVENTORY", "511010101") }

        // The role of the item's own kind may name it.
        put("SALES", "411010202").andExpect(status().isOk)
        put("COST_OF_SALES", "511010101").andExpect(status().isOk)
    }

    @Test
    fun `TC-INV-013-09 the database refuses a controlled account to a node or a product, even to the owner`() {
        val c = Company()
        c.role("RECEIVABLES", "112010102")
        c.role("SALES", "411010101")
        c.owner(
            "INSERT INTO bank_account (tenant_id, name, bank_name, account_type, account_number, ledger_account_id) VALUES " +
                "('${c.tenant}', 'G&T', 'G&T Continental', 'MONETARIA', '1', '${c.account("111020104")}')",
        )
        refused("23514", "inventory account is a controlled account") { c.node("AB", "inventory_account_id", "112010101") }
        refused("23514", "inventory account is a controlled account") { c.node("BC", "inventory_account_id", "111020104") }
        refused("23514", "cost account is a controlled account") { c.product("P-1", "cost_account_id", "411010101") }

        // The role of the kind's own may share it; only a newly named account is checked, so another change passes.
        val goods = c.product("P-2", "sales_account_id", "411010101")
        c.owner("UPDATE product SET name = 'Otro nombre', version = version + 1 WHERE id = '$goods'")
        refused("23514", "inventory account is a controlled account") {
            c.owner("UPDATE product SET inventory_account_id = '${c.account("111020104")}', version = version + 1 WHERE id = '$goods'")
        }
        val node = c.node("CD", "inventory_account_id", "113020101")
        refused("23514", "sales account is a controlled account") {
            c.owner("UPDATE item_class SET sales_account_id = '${c.account("112010103")}', version = version + 1 WHERE id = '$node'")
        }
    }

    @Test
    fun `TC-INV-013-10 a role named while a node names the account is seen after the lock`() {
        val c = Company()
        val admin = signedIn(c.tenant, PRODUCT_READ, "item_class.create", "item_account.update")
        val cash = c.account("111010102")
        val pool = Executors.newSingleThreadExecutor()
        try {
            PostgresTestContainer.ownerConnection().use { connection ->
                connection.autoCommit = false
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, c.tenant.toString())
                    it.execute()
                }
                // As UC-COA-007 does: the account FOR NO KEY UPDATE, then the role's row, uncommitted.
                connection.createStatement().use {
                    it.execute("SELECT 1 FROM account WHERE id = '$cash' FOR NO KEY UPDATE")
                    it.execute("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'CASH', '$cash')")
                }

                fun waiting(): Int =
                    connection.createStatement().use { st ->
                        st.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted").use { rs ->
                            rs.next()
                            rs.getInt(1)
                        }
                    }
                val before = waiting()
                val future =
                    pool.submit<ResultActions> {
                        admin.post("/api/v1/item-classes", """{"code":"AB","name":"Abarrotes","inventoryAccountId":"$cash"}""", key())
                    }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                while (waiting() <= before) {
                    check(System.nanoTime() < deadline) { "the node never waited for the account" }
                    Thread.sleep(10)
                }
                connection.commit()
                future
                    .get(60, TimeUnit.SECONDS)
                    .expectError(422, "INV_ITEM_ACCOUNT_NOT_ALLOWED")
                    .andExpect(jsonPath("$.params.reason").value("OTHER_ROLE"))
            }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(0, TestTenants.query(c.tenant, "SELECT 1 FROM item_class").size)
    }

    /** [block] fails with the database's [state] and a message containing [text]: not any failure. */
    private fun refused(
        state: String,
        text: String,
        block: () -> Unit,
    ) {
        val failure = runCatching(block).exceptionOrNull()
        val refusal = generateSequence(failure) { it.cause }.filterIsInstance<java.sql.SQLException>().firstOrNull()
        assertTrue(refusal != null, "the database should have refused it, but got $failure")
        assertEquals(state, refusal!!.sqlState, refusal.message)
        assertTrue(refusal.message!!.contains(text), "expected '$text' in: ${refusal.message}")
    }
}
