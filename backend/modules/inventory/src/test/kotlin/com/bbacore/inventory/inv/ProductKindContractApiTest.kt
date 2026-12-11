package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Backlog B-008, closed with slice 21a (UC-INV-005 E7; BR-BIL-005, BR-INV-010): an item a service contract's line names keeps its
 * kind. `partners`' real `CustomerContracts` answers through inventory's `ContractLineProductHistory` (partners sits below
 * inventory, so this module's tests run it). The contract is written as the owner role, as payroll's tests write theirs.
 */
class ProductKindContractApiTest : AbstractApiTest() {
    private val path = "/api/v1/products"

    private fun company() = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }

    private fun owner(
        tenant: UUID,
        sql: String,
    ) = TestTenants.asOwner(tenant) { it.createStatement().use { st -> st.executeUpdate(sql) } }

    /** An INSTITUCIONAL customer's (submitted, as payroll's fixture) contract with one post on [service]. */
    private fun contractLine(
        tenant: UUID,
        service: String,
    ) {
        val customer = UUID.randomUUID()
        val round = UUID.randomUUID()
        val contract = UUID.randomUUID()
        val project = TestDimensions.project(tenant, "001")
        owner(
            tenant,
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'CUSTOMER', '$customer', 1, now())",
        )
        owner(
            tenant,
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "VALUES ('$tenant', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
        )
        owner(
            tenant,
            "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, segment, " +
                "created_by, updated_by) VALUES ('$customer', '$tenant', 'CLI-2026-000001', 'PENDIENTE_VALIDACION', '$round', " +
                "'Cliente institucional demo, S.A.', '56781234', 'NIT', 'EMPRESA', 'INSTITUCIONAL', '${UUID.randomUUID()}', " +
                "'${UUID.randomUUID()}')",
        )
        owner(
            tenant,
            "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, project_id) " +
                "VALUES ('$contract', '$tenant', '$customer', 'CT-1', 'Sede', '$project')",
        )
        owner(
            tenant,
            "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, schedule, " +
                "shift_hours, monthly_hours) VALUES ('${UUID.randomUUID()}', '$tenant', '$contract', 1, 'PUESTO', '$service', " +
                "'Puesto 1', '24x24', 24000, 360000)",
        )
    }

    @Test
    fun `TC-INV-005-30 an item a contract line names keeps its kind`() {
        val c = company()
        val named = c.product(""""kind":"SERVICIO"""")
        val free = c.product(""""kind":"SERVICIO"""")
        contractLine(c.tenant, named)

        c.admin
            .patch("$path/$named", """{"kind":"PRODUCTO"}""", "\"1\"")
            .expectError(409, "INV_PRODUCT_HAS_HISTORY")
            .andExpect(jsonPath("$.params.history[0]").value("CONTRACT_LINE"))
        assertEquals(listOf("CONTRACT_LINE"), c.admin.get("$path/$named").read<List<String>>("$.history"))
        assertEquals("SERVICIO", c.admin.get("$path/$named").read<String>("$.kind"))

        // The database refuses the same change to the owner (`product_contract_line_tg`); an item no line names changes.
        refused("23514", "contract line") {
            owner(c.tenant, "UPDATE product SET kind = 'PRODUCTO', version = version + 1 WHERE id = '$named'")
        }
        c.admin.patch("$path/$free", """{"kind":"PRODUCTO"}""", "\"1\"").andExpect(status().isOk)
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
