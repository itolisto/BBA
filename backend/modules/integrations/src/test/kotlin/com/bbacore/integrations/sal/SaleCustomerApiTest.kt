package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The customers' side of the sales (UC-CLI-001 A3, UC-CLI-002 A3, UC-CLI-008 E5) and the stored balance C-005. */
class SaleCustomerApiTest : SaleTestBase() {
    private fun SalesCompany.stop(
        customer: UUID,
        status: String,
        by: com.bbacore.testsupport.TestClient,
    ): ResultActions {
        val version = by.get("/api/v1/customers/$customer").read<Number>("$.version")
        return by.post("/api/v1/customers/$customer/stop", """{"status":"$status","reason":"Motivo de prueba"}""", ifMatch(version))
    }

    @Test
    fun `TC-SAL-003-53 the receiver's identification kind (T-AR, BR-CLI-002)`() {
        val c = company()
        // A person identified by a CUI, one starting with 0 (provisional, N-22); a company on a NIT; the consumer final.
        val person = c.customer(cui = "0101234567890")
        val company = c.customer()
        val toPerson = c.issued(c.body(listOf(c.line(c.service)), customer = person))
        val toCompany = c.issued(c.body(listOf(c.line(c.service)), customer = company))
        val toConsumer = c.issued(c.cash(listOf(c.line(c.service, 1000, 10_000))))
        c
            .sale(toPerson)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.receiver.nit").value("0101234567890"))
            .andExpect(jsonPath("$.receiver.idKind").value("CUI"))
        c.sale(toCompany).andExpect(jsonPath("$.receiver.idKind").value("NIT"))
        c.sale(toConsumer).andExpect(jsonPath("$.receiver.nit").value("CF")).andExpect(jsonPath("$.receiver.idKind").value("CF"))
        // The certifier gets the kind with the identification.
        assertEquals("CUI" to "0101234567890", certifier.receiverOf(UUID.fromString(toPerson)))
        assertEquals("CF" to "CF", certifier.receiverOf(UUID.fromString(toConsumer)))
        // The list shows it too, and the audit event names it.
        c.accountant
            .get("/api/v1/sales", "customerId" to person.toString())
            .andExpect(jsonPath("$.items[0].receiver.idKind").value("CUI"))
        assertTrue(auditEvents(c.tenant, "sale.issue").any { it.after!!.contains("\"receiverIdKind\": \"CUI\"") })
    }

    @Test
    fun `TC-SAL-003-21 customer balances on the list and the page (UC-CLI-001 A3, UC-CLI-002 A3)`() {
        val c = company()
        val customer = c.customer()
        c.issued(c.body(listOf(c.line(c.service, 1_000, 1_100_000)), customer = customer))
        c.issued(c.body(listOf(c.line(c.service, 1_000, 100_000)), customer = customer))
        c.issued(c.body(listOf(c.line(c.service)), customer = customer, condition = "CONTADO"))
        val voided = c.issued(c.body(listOf(c.line(c.service, 1_000, 50_000)), customer = customer))
        c.void(voided).andExpect(status().isOk)
        val other = c.customer()
        c.issued(c.body(listOf(c.line(c.service, 1_000, 30_000)), customer = other))
        // Another tenant's sales are in no figure.
        val elsewhere = company()
        elsewhere.issued(elsewhere.body(listOf(elsewhere.line(elsewhere.service, 1_000, 70_000))))

        val reader = signedIn(c.tenant, "customer.read", SALE_READ)
        val list = reader.get("/api/v1/customers", "size" to "200").andExpect(status().isOk)
        assertEquals(1_200_000, list.read<List<Number>>("$.items[?(@.id == '$customer')].receivablesBalance").single().toInt())
        assertEquals(1_230_000, list.read<Number>("$.receivablesTotal").toInt())
        assertEquals(0, list.read<List<Number>>("$.items[?(@.id == '${c.finalConsumer}')].receivablesBalance").single().toInt())
        assertEquals(1_200_000, reader.get("/api/v1/customers/$customer").read<Number>("$.receivablesBalance").toInt())
        assertEquals(1_200_000, c.balance(customer))
        val blind = signedIn(c.tenant, "customer.read")
        val hidden = blind.get("/api/v1/customers", "size" to "200")
        assertTrue(hidden.read<List<Any?>>("$.items[*].receivablesBalance").all { it == null })
        assertNull(hidden.read<Any?>("$.receivablesTotal"))
        assertNull(blind.get("/api/v1/customers/$customer").read<Any?>("$.receivablesBalance"))
    }

    @Test
    fun `TC-SAL-003-22 a customer with a balance cannot be stopped (UC-CLI-008 E5)`() {
        val c = company()
        val manager = signedIn(c.tenant, "customer.read", "customer.block")
        val customer = c.customer()
        val sale = c.issued(c.body(listOf(c.line(c.service, 1_000, 1_100_000)), customer = customer))
        listOf("INACTIVO", "BLOQUEADO").forEach {
            c.stop(customer, it, manager).expectError(409, "CLI_HAS_BALANCE").also { answer ->
                assertEquals(1_100_000, answer.read<Number>("$.params.balance").toInt())
            }
        }
        assertTrue(auditEvents(c.tenant, "customer.stop").isEmpty())
        c.void(sale).andExpect(status().isOk)
        c.stop(customer, "INACTIVO", manager).andExpect(status().isOk).also { assertEquals("INACTIVO", it.read<String>("$.status")) }

        // A credit sale and a deactivation at once: one waits for the other, never a deadlock.
        val second = c.customer()
        val version = manager.get("/api/v1/customers/$second").read<Number>("$.version")
        val results =
            concurrently(
                { c.issue(c.body(listOf(c.line(c.service, 1_000, 10_000)), customer = second)) },
                { manager.post("/api/v1/customers/$second/stop", """{"status":"INACTIVO","reason":"Cierre"}""", ifMatch(version)) },
            )
        val (sold, stopped) = results
        assertTrue(
            (sold.first == 201 && stopped.first == 409 && stopped.second == "CLI_HAS_BALANCE") ||
                (stopped.first == 200 && sold.first == 422 && sold.second == "SAL_CUSTOMER_NOT_ACTIVE"),
            "$results",
        )
    }

    @Test
    fun `TC-CLI-013-02 a balance holds a customer in the clean-up's proposal (BR-CLI-015)`() {
        val c = company()
        val owing = c.customer(segment = "ANTERIOR")
        val free = c.customer(segment = "ANTERIOR")
        c.issued(c.body(listOf(c.line(c.service, 1_000, 250_000)), customer = owing))
        val blind = signedIn(c.tenant, "customer.read", "customer.block")
        val hidden = blind.get("/api/v1/customers/cleanup-proposal").andExpect(status().isOk)
        assertEquals("HAS_BALANCE", hidden.read<List<String?>>("$.items[?(@.id == '$owing')].holdReason").single())
        assertNull(hidden.read<List<String?>>("$.items[?(@.id == '$free')].holdReason").single())
        assertTrue(hidden.read<List<Any?>>("$.items[*].balance").all { it == null })
        val reader = signedIn(c.tenant, "customer.read", "customer.block", SALE_READ)
        val shown = reader.get("/api/v1/customers/cleanup-proposal").andExpect(status().isOk)
        assertEquals(250_000, shown.read<List<Number>>("$.items[?(@.id == '$owing')].balance").single().toInt())
        assertEquals(0, shown.read<List<Number>>("$.items[?(@.id == '$free')].balance").single().toInt())
    }

    @Test
    fun `TC-CLI-014-06 a customer that owes refuses the clean-up, all or none (BR-CLI-015, BR-CLI-009)`() {
        val c = company()
        val owing = c.customer(segment = "ANTERIOR")
        val free = c.customer(segment = "ANTERIOR")
        val sale = c.issued(c.body(listOf(c.line(c.service, 1_000, 250_000)), customer = owing))
        val manager = signedIn(c.tenant, "customer.read", "customer.block")

        fun confirm() =
            manager.post(
                "/api/v1/customers/cleanup",
                """{"customerIds":["$owing","$free"],"reason":"Clientes sin movimiento"}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            )
        val refused = confirm().andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CLI_CLEANUP_REFUSED"))
        val customers = refused.read<List<Map<String, String>>>("$.params.customers")
        assertEquals(listOf("HAS_BALANCE"), customers.map { it["reason"] })
        assertEquals(listOf(free, owing).map { manager.get("/api/v1/customers/$it").read<String>("$.status") }, listOf("ACTIVO", "ACTIVO"))
        assertTrue(auditEvents(c.tenant, "customer.stop").isEmpty())
        // Once the sale is voided nothing is owed, and both are stopped.
        c.void(sale).andExpect(status().isOk)
        confirm().andExpect(status().isOk).andExpect(jsonPath("$.stopped").value(2))
    }

    @Test
    fun `TC-SAL-003-27 the customer's counter matches its sales (C-005)`() {
        val c = company()
        val customers = List(3) { c.customer() }

        fun check() {
            customers.forEach { customer ->
                val live =
                    c
                        .query(
                            "SELECT coalesce(sum(total), 0) AS t FROM sale WHERE customer_id = ? AND status = 'EMITIDA' AND condition = 'CREDITO'",
                            customer,
                        ).single()["t"]
                assertEquals((live as Number).toLong(), c.balance(customer))
            }
            assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        }
        val sales = mutableListOf<String>()
        customers.forEachIndexed { i, customer ->
            sales += c.issued(c.body(listOf(c.line(c.service, 1_000, 10_000L * (i + 1))), customer = customer))
            check()
        }
        // Two at once on one customer: serialised on its lock.
        val both =
            concurrently(
                { c.issue(c.body(listOf(c.line(c.service, 1_000, 5_000)), customer = customers[0])) },
                { c.issue(c.body(listOf(c.line(c.service, 1_000, 6_000)), customer = customers[0])) },
            )
        assertEquals(listOf(201, 201), both.map { it.first })
        check()
        sales += c.issued(c.body(listOf(c.line(c.service, 1_000, 7_000)), customer = customers[2]))
        c.issued(c.body(listOf(c.line(c.service)), customer = customers[1], condition = "CONTADO"))
        c.issued(c.cash())
        check()
        c.void(sales[0]).andExpect(status().isOk)
        c.void(sales[3]).andExpect(status().isOk)
        check()
        mode(SimulatedMode.REJECT)
        c.issued(c.body(listOf(c.line(c.service, 1_000, 9_000)), customer = customers[1]))
        check()
        assertEquals(11_000, c.balance(customers[0])) // its first sale voided; the two at once live
    }

    @Test
    fun `a sale and an edit of its customer at once never deadlock (the partners' lock rule)`() {
        val c = company()
        val customer = c.customer()
        val editor = signedIn(c.tenant, "customer.read", "customer.update")
        repeat(3) { round ->
            val version = editor.get("/api/v1/customers/$customer").read<Number>("$.version")
            val results =
                concurrently(
                    { c.issue(c.body(listOf(c.line(c.service, 1_000, 1_000)), customer = customer)) },
                    { editor.patch("/api/v1/customers/$customer", """{"phone":"5555-000$round"}""", "\"$version\"") },
                )
            assertEquals(201, results[0].first, "$results")
            assertEquals(200, results[1].first, "$results")
        }
    }

    /** Runs [actions] at once and answers their HTTP statuses and codes, in order. */
    private fun concurrently(vararg actions: () -> ResultActions): List<Pair<Int, String?>> {
        val pool = Executors.newFixedThreadPool(actions.size)
        val start = CountDownLatch(1)
        try {
            val futures =
                actions.map { action ->
                    pool.submit<Pair<Int, String?>> {
                        start.await()
                        val result = action()
                        val status = result.andReturn().response.status
                        status to if (status >= 400) result.read<String>("$.code") else null
                    }
                }
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }
}
