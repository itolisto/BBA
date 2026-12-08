package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * T-PRICE stage 4 (R-21 b, provisional; BR-INV-015 as revised): a catalogue node's sales account per branch, set with the node
 * (UC-INV-013, UC-INV-014), listed with it (UC-INV-012), and a controlled account like the node's own (the database's
 * `item_class_branch_account_guard`, and `system_account_item_guard` replaced). The bank side is tested in `purchasing`, which
 * sees treasury; the sale's credit account in `integrations` (TC-SAL-003-57).
 */
class ItemClassBranchAccountApiTest : AbstractApiTest() {
    private val path = "/api/v1/item-classes"

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
        val region = TestDimensions.region(tenant, "09")
        val b1 = TestDimensions.branch(tenant, region, "0901")
        val b2 = TestDimensions.branch(tenant, region, "0902")
        val admin = signedIn(tenant, PRODUCT_READ, "item_class.create", "item_class.update", "item_account.update")

        init {
            role("SALES", "411010101")
            role("RECEIVABLES", "112010102")
        }

        fun account(code: String): UUID = chart.getValue(code)

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.prepareStatement(sql).use { s -> s.executeUpdate() } }

        fun role(
            role: String,
            code: String,
        ) = owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${account(code)}')")

        fun pairs(vararg pairs: Pair<UUID, String>) =
            pairs.joinToString(",", "[", "]") { (branch, code) -> """{"branchId":"$branch","salesAccountId":"${account(code)}"}""" }

        fun rows(node: String): List<Pair<Any?, Any?>> =
            TestTenants
                .query(
                    tenant,
                    "SELECT b.code AS branch, a.code AS account FROM item_class_branch_account x JOIN branch b ON b.id = x.branch_id " +
                        "JOIN account a ON a.id = x.sales_account_id WHERE x.node_id = '$node' ORDER BY b.code",
                ).map { it["branch"] to it["account"] }
    }

    @Test
    fun `TC-INV-013-11 a node created with its sales accounts per branch, listed by branch code`() {
        val c = Company()
        val body = """{"code":"SO","name":"Souvenirs","branchSalesAccounts":${c.pairs(c.b2 to "411010203", c.b1 to "411010201")}}"""
        val created = c.admin.post(path, body, key()).andExpect(status().isCreated)
        val id: String = created.read("$.id")
        assertEquals(listOf("0901", "0902"), created.read<List<String>>("$.branchSalesAccounts[*].branch.code"))
        assertEquals(listOf("411010201", "411010203"), created.read<List<String>>("$.branchSalesAccounts[*].salesAccount.code"))
        assertEquals(listOf("0901" to "411010201", "0902" to "411010203"), c.rows(id))
        val listed = c.admin.get(path, "q" to "SO").andExpect(status().isOk)
        assertEquals(listOf("411010201", "411010203"), listed.read<List<String>>("$.items[0].branchSalesAccounts[*].salesAccount.code"))
        val audit =
            TestTenants.query(c.tenant, "SELECT \"after\"::text AS a FROM audit_event WHERE action = 'item_class.create'").single()["a"]
        assertTrue(audit.toString().contains(c.account("411010203").toString()), audit.toString())

        // Without `item_account.update` a node naming one is refused; a branch twice, an unknown branch, an inactive one.
        val clerk = signedIn(c.tenant, PRODUCT_READ, "item_class.create")
        clerk
            .post(path, """{"code":"S2","name":"Otro","branchSalesAccounts":${c.pairs(c.b1 to "411010201")}}""", key())
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("item_account.update"))
        val twice = c.pairs(c.b1 to "411010201", c.b1 to "411010203")
        c.admin
            .post(path, """{"code":"S3","name":"Otro","branchSalesAccounts":$twice}""", key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("branchSalesAccounts[1].branchId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
        c.admin
            .post(path, """{"code":"S4","name":"Otro","branchSalesAccounts":${c.pairs(UUID.randomUUID() to "411010201")}}""", key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("branchSalesAccounts[0].branchId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        TestDimensions.setActive(c.tenant, "branch", c.b2, false)
        c.admin
            .post(path, """{"code":"S5","name":"Otro","branchSalesAccounts":${c.pairs(c.b2 to "411010201")}}""", key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_INACTIVE"))
    }

    @Test
    fun `TC-INV-014-11 the sales accounts per branch changed as a set, only what changes written`() {
        val c = Company()
        val body = """{"code":"SO","name":"Souvenirs","branchSalesAccounts":${c.pairs(c.b1 to "411010201", c.b2 to "411010203")}}"""
        val id: String =
            c.admin
                .post(path, body, key())
                .andExpect(status().isCreated)
                .read("$.id")
        val createdAt = { branch: UUID ->
            TestTenants
                .query(
                    c.tenant,
                    "SELECT created_at FROM item_class_branch_account WHERE branch_id = '$branch'",
                ).single()["created_at"]
        }
        val keptAt = createdAt(c.b1)

        // The same set again: nothing changes (A1), the version stays.
        val same = c.admin.patch("$path/$id", """{"branchSalesAccounts":${c.pairs(c.b2 to "411010203", c.b1 to "411010201")}}""", "\"1\"")
        assertEquals(1, same.andExpect(status().isOk).read<Int>("$.version"))

        // 0902 re-pointed: a change of the branch accounts alone raises the version and is audited; 0901's row is not rewritten.
        val changed =
            c.admin
                .patch("$path/$id", """{"branchSalesAccounts":${c.pairs(c.b1 to "411010201", c.b2 to "411010204")}}""", "\"1\"")
                .andExpect(status().isOk)
        assertEquals(2, changed.read<Int>("$.version"))
        assertEquals(listOf("0901" to "411010201", "0902" to "411010204"), c.rows(id))
        assertEquals(keptAt, createdAt(c.b1))
        assertEquals(
            1,
            TestTenants
                .query(
                    c.tenant,
                    "SELECT 1 FROM audit_event WHERE action = 'item_class.update' AND \"after\" -> 'branchSalesAccounts' IS NOT NULL",
                ).size,
        )

        // A controlled account (the RECEIVABLES role's group) is refused with its field; `[]` removes them all.
        c.admin
            .patch("$path/$id", """{"branchSalesAccounts":${c.pairs(c.b1 to "112010103")}}""", "\"2\"")
            .expectError(422, "INV_ITEM_ACCOUNT_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.field").value("branchSalesAccounts[0].salesAccountId"))
        val cleared = c.admin.patch("$path/$id", """{"branchSalesAccounts":[]}""", "\"2\"").andExpect(status().isOk)
        assertEquals(0, cleared.read<List<Any>>("$.branchSalesAccounts").size)
        assertEquals(emptyList<Pair<Any?, Any?>>(), c.rows(id))
        // Without `item_account.update` a change of them is refused; a name change alone is not.
        val clerk = signedIn(c.tenant, PRODUCT_READ, "item_class.update")
        clerk
            .patch("$path/$id", """{"branchSalesAccounts":${c.pairs(c.b1 to "411010201")}}""", "\"3\"")
            .expectError(403, "AUTH_FORBIDDEN")
        clerk.patch("$path/$id", """{"name":"Recuerdos"}""", "\"3\"").andExpect(status().isOk)
    }

    @Test
    fun `TC-INV-013-12 the database keeps a branch account controlled, and a role off it`() {
        val c = Company()
        val node = UUID.randomUUID()
        c.owner("INSERT INTO item_class (id, tenant_id, code, name) VALUES ('$node', '${c.tenant}', 'SO', 'Souvenirs')")

        fun insert(code: String) =
            c.owner(
                "INSERT INTO item_class_branch_account (tenant_id, node_id, branch_id, sales_account_id, created_by) " +
                    "VALUES ('${c.tenant}', '$node', '${c.b1}', '${c.account(code)}', '${UUID.randomUUID()}')",
            )
        // The RECEIVABLES role's group, even for the owner.
        refused("23514", "its sales account is a controlled account") { insert("112010103") }
        insert("411010201")
        // Never updated: replaced by delete and insert.
        refused("23514", "never updated") {
            c.owner("UPDATE item_class_branch_account SET sales_account_id = '${c.account("411010203")}' WHERE node_id = '$node'")
        }
        // A role other than SALES cannot name it (the database, and the API first with COA_ACCOUNT_HELD).
        refused("23514", "held by a catalogue node or a product") { c.role("CASH", "411010201") }
        signedIn(c.tenant, "account.read", "account.update")
            .put("/api/v1/system-accounts/COST_OF_SALES", """{"accountId":"${c.account("411010201")}"}""", "\"0\"")
            .expectError(422, "COA_ACCOUNT_HELD")
            .andExpect(jsonPath("$.params.holder").value("ITEM_ACCOUNT"))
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
