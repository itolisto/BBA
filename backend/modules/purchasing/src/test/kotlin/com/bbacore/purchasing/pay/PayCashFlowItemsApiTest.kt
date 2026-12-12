package com.bbacore.purchasing.pay

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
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
 * UC-TRE-040 and UC-TRE-039 for the supplier documents (slice 14g): `PayCashFlowItems` answers treasury's
 * `CashFlowOpenItems` for the supplier invoices (an open payable whose expected date moves) and the documents that may fulfil a
 * commitment. In this module because the documents are `purchasing`'s and a test may not reach a module above its own.
 */
class PayCashFlowItemsApiTest : AbstractApiTest() {
    private val dates = "/api/v1/cash-flow/expected-dates/SUPPLIER_INVOICE"
    private val commitments = "/api/v1/cash-flow/commitments"

    private val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }

    private fun desk() = PaymentDesk(PayCompany(clock, signer), signer)

    private fun PaymentDesk.planner(): TestClient = person("cash_flow_plan.read", "cash_flow_plan.update")

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    @Test
    fun `TC-TRE-040-01 move a supplier invoice's expected date`() {
        val d = desk()
        val invoice = d.invoiceOf(112_000)
        val planner = d.planner()
        val body = """{"expectedDate":"2027-01-15","reason":"Acordado con el proveedor"}"""
        val moved =
            planner
                .put("$dates/$invoice", body, "\"0\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals("2027-01-15", moved.read<String>("$.expectedDate"))
        assertTrue(moved.read<String>("$.number").startsWith("CMP-"))
        assertEquals(
            d.c
                .query("SELECT due_date::text AS d FROM supplier_invoice WHERE id = ?::uuid", invoice)
                .single()["d"],
            moved.read<String>("$.dueDate"),
        )
        planner
            .put("$dates/$invoice", """{"expectedDate":"2027-01-20","reason":"Otra vez"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(2))
        planner.put("$dates/$invoice", body, "\"1\"").expectError(412, "VERSION_CONFLICT")
        assertEquals(2, auditEvents(d.c.tenant, "cash_flow_expected_date.set").size)
    }

    @Test
    fun `TC-TRE-040-02 a paid invoice is not open, another company's is unknown`() {
        val d = desk()
        val invoice = d.invoiceOf(50_000)
        d.posted(d.body(listOf(invoice to 50_000L)))
        val planner = d.planner()
        val body = """{"expectedDate":"2027-01-15","reason":"Acordado"}"""
        planner
            .put("$dates/$invoice", body, "\"0\"")
            .expectError(422, "TRE_OPEN_ITEM_NOT_OPEN")
            .andExpect(jsonPath("$.params.documentType").value("SUPPLIER_INVOICE"))
        val other = desk()
        other.planner().put("$dates/${d.invoiceOf(1_000)}", body, "\"0\"").expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(
            400,
            planner
                .put("$dates/${d.invoiceOf(1_000)}", """{"expectedDate":"2027-01-15"}""", "\"0\"")
                .andReturn()
                .response.status,
        )
    }

    @Test
    fun `TC-TRE-039-02 fulfilled by a supplier payment, not by a voided one`() {
        val d = desk()
        val rubro = UUID.randomUUID()
        d.c.owner(
            "INSERT INTO cash_flow_rubro (id, tenant_id, code, name, activity) VALUES ('$rubro', '${d.c.tenant}', 'PROVEEDORES', " +
                "'Proveedores', 'OPERACION')",
        )
        val planner = d.planner()

        fun commitment(): String =
            planner
                .post(
                    commitments,
                    """{"direction":"SALIDA","rubroId":"$rubro","description":"Pago a proveedor","amount":50000,""" +
                        """"expectedDate":"2027-01-10"}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
                .read("$.id")
        val payment = d.posted(d.body(listOf(d.invoiceOf(50_000) to 50_000L)))
        val closed =
            planner
                .post(
                    "$commitments/${commitment()}/close",
                    """{"status":"CUMPLIDO","documentType":"SUPPLIER_PAYMENT","documentId":"$payment"}""",
                    mapOf("If-Match" to "\"1\""),
                ).andExpect(status().isOk)
        assertTrue(closed.read<String>("$.document.number").startsWith("PAG-"), closed.body())
        val waiting = d.prepared(d.body(listOf(d.invoiceOf(20_000) to 20_000L)))
        planner
            .post(
                "$commitments/${commitment()}/close",
                """{"status":"CUMPLIDO","documentType":"SUPPLIER_PAYMENT","documentId":"$waiting"}""",
                mapOf("If-Match" to "\"1\""),
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
    }
}
