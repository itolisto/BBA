package com.bbacore.integrations.sal

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-TRE-040 and UC-TRE-039 for the sales (slice 14g): `sales`' `SaleCashFlowItems` answers treasury's `CashFlowOpenItems` for a
 * credit sale (an open receivable whose expected date moves) and the sales and receipts that may fulfil a commitment. Here with the
 * other sales tests, which need the simulated certifier of `integrations`.
 */
class SaleCashFlowItemsApiTest : SaleTestBase() {
    private val dates = "/api/v1/cash-flow/expected-dates/SALE"
    private val commitments = "/api/v1/cash-flow/commitments"

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    @Test
    fun `TC-TRE-040-01 move a credit sale's expected date`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        val planner = signedIn(c.tenant, "cash_flow_plan.read", "cash_flow_plan.update")
        val moved =
            planner
                .put("$dates/$sale", """{"expectedDate":"2027-02-01","reason":"El cliente paga a fin de mes"}""", "\"0\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertTrue(moved.read<String>("$.number").startsWith("VTA-"))
        assertEquals("SALE", moved.read<String>("$.documentType"))
        assertEquals(
            c.query("SELECT due_date::text AS d FROM sale WHERE id = ?::uuid", sale).single()["d"],
            moved.read<String>("$.dueDate"),
        )
        val event = auditEvents(c.tenant, "cash_flow_expected_date.set").single()
        assertTrue(event.after.orEmpty().contains("2027-02-01"), event.after)
    }

    @Test
    fun `TC-TRE-040-02 a collected sale is not open, another company's is unknown`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        d.recorded(d.body(listOf(sale to 100_000L)))
        val planner = signedIn(c.tenant, "cash_flow_plan.read", "cash_flow_plan.update")
        val body = """{"expectedDate":"2027-02-01","reason":"Acordado"}"""
        planner.put("$dates/$sale", body, "\"0\"").expectError(422, "TRE_OPEN_ITEM_NOT_OPEN")
        val half = d.sale(100_000)
        d.recorded(d.body(listOf(half to 40_000L)))
        planner.put("$dates/$half", body, "\"0\"").andExpect(status().isOk)
        val other = company()
        signedIn(other.tenant, "cash_flow_plan.read", "cash_flow_plan.update")
            .put("$dates/$sale", body, "\"0\"")
            .expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-TRE-040-03 invalid, stale, permission`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        val planner = signedIn(c.tenant, "cash_flow_plan.read", "cash_flow_plan.update")
        planner.put("$dates/$sale", """{"expectedDate":"2027-02-01"}""", "\"0\"").expectError(400, "VALIDATION_FAILED")
        val body = """{"expectedDate":"2027-02-01","reason":"Acordado"}"""
        planner.put("$dates/$sale", body, "\"0\"").andExpect(status().isOk)
        planner
            .put("$dates/$sale", body, "\"0\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        signedIn(c.tenant, "cash_flow_plan.read").put("$dates/$sale", body, "\"1\"").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-TRE-039-02 fulfilled by a credit sale and by a receipt`() {
        val c = company()
        val d = desk(c)
        val rubro = UUID.randomUUID()
        c.owner(
            "INSERT INTO cash_flow_rubro (id, tenant_id, code, name, activity) VALUES ('$rubro', '${c.tenant}', 'COBROS', " +
                "'Cobros', 'OPERACION')",
        )
        val planner = signedIn(c.tenant, "cash_flow_plan.read", "cash_flow_plan.update")

        fun close(
            type: String,
            id: String,
        ): ResultActions {
            val commitment =
                planner
                    .post(
                        commitments,
                        """{"direction":"ENTRADA","rubroId":"$rubro","description":"Cobro previsto","amount":100000,""" +
                            """"expectedDate":"2027-01-10"}""",
                        mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            return planner.post(
                "$commitments/$commitment/close",
                """{"status":"CUMPLIDO","documentType":"$type","documentId":"$id"}""",
                mapOf("If-Match" to "\"1\""),
            )
        }
        val sale = d.sale(100_000)
        assertTrue(close("SALE", sale).andExpect(status().isOk).read<String>("$.document.number").startsWith("VTA-"))
        val receipt = d.recorded(d.body(listOf(sale to 100_000L)))
        assertTrue(close("RECEIPT", receipt).andExpect(status().isOk).read<String>("$.document.number").startsWith("REC-"))
        close("RECEIPT", sale).expectError(400, "VALIDATION_FAILED")
    }
}
