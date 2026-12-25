package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * UC-SAL-009 TC-16, 17, 19, 20, 21: what receipts change in the built use cases (increment 7b-2): the sale's balance, `open` and
 * `receipts` (UC-SAL-001, UC-SAL-002), the void of a collected sale (UC-SAL-004 A7), the customer's balance C-005 and
 * its stop (UC-CLI-008), and the writers of one sale or customer at once.
 */
class ReceiptSaleApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-009-16 at once - two receipts of one sale, a receipt and the sale's void, a receipt and a credit sale or a stop`() {
        val c = company()
        val d = desk(c)
        // Two receipts of the whole sale.
        val sale = d.sale(100_000)
        val second = signedIn(c.tenant, RECEIPT_READ, RECEIPT_CREATE, SALE_READ, CASH_OPERATE)
        val pair =
            d.concurrently(
                { d.record(d.body(listOf(sale to 100_000L))) },
                { d.record(d.body(listOf(sale to 100_000L)), by = second) },
            )
        assertEquals(listOf(201, 422), pair.map { it.httpStatus() }.sorted())
        pair.single { it.httpStatus() == 422 }.expectError(422, "SAL_RECEIPT_ABOVE_BALANCE").also {
            assertEquals(0, it.read<Number>("$.params.balance").toInt())
        }
        assertEquals(0L, d.saleBalance(sale))

        // A receipt of a sale and the sale's void.
        val voidable = d.sale(50_000)
        val version = c.version(voidable)
        val (recorded, voided) = d.concurrently({ d.record(d.body(listOf(voidable to 50_000L))) }, { c.void(voidable, version = version) })
        // The void passes in either order: a receipt recorded first is moved to what is owed; one that waited is refused.
        assertEquals(200, voided.httpStatus(), voided.body())
        if (recorded.httpStatus() == 201) {
            assertEquals(50_000L, owed(c, voidable))
        } else {
            recorded.expectError(409, "SAL_SALE_NOT_COLLECTABLE").also {
                assertTrue(it.read<String>("$.params.felStatus") in setOf("ANULACION_PENDIENTE", "ANULADO"), it.body())
            }
            assertEquals(0L, owed(c, voidable))
        }

        // A receipt of a customer and a new credit sale to it: both go through, one after the other.
        val open = d.sale(30_000)
        val (receipt, issued) =
            d.concurrently({ d.record(d.body(listOf(open to 30_000L))) }, { c.issue(c.body(listOf(c.line(c.service, 1000, 20_000)))) })
        assertEquals(201, receipt.httpStatus(), receipt.body())
        assertEquals(201, issued.httpStatus(), issued.body())

        // A receipt in full and a deactivation of the customer.
        val customer = c.customer()
        val only = d.sale(40_000, customer = customer)
        val manager = signedIn(c.tenant, "customer.read", "customer.block")
        val customerVersion = manager.get("/api/v1/customers/$customer").read<Number>("$.version")
        val (paid, stopped) =
            d.concurrently(
                { d.record(d.body(listOf(only to 40_000L), customer = customer)) },
                {
                    manager.post(
                        "/api/v1/customers/$customer/stop",
                        """{"status":"INACTIVO","reason":"Cierre"}""",
                        ifMatch(customerVersion),
                    )
                },
            )
        assertEquals(201, paid.httpStatus(), paid.body())
        if (stopped.httpStatus() != 200) stopped.expectError(409, "CLI_HAS_BALANCE")
        // No pair deadlocked, and no sale's receipts exceed its total.
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertTrue(
            c
                .query(
                    "SELECT s.id FROM sale s JOIN receipt_application x ON x.sale_id = s.id JOIN receipt r ON r.id = x.receipt_id " +
                        "WHERE r.status = 'CONTABILIZADO' GROUP BY s.id, s.total HAVING sum(x.amount) > s.total",
                ).isEmpty(),
        )
    }

    @Test
    fun `TC-SAL-010-11 at once - the last balance, a receipt's void and a new receipt, a receipt and the sale's void`() {
        val c = company()
        val d = desk(c)
        val second = signedIn(c.tenant, RECEIPT_READ, RECEIPT_CREATE, SALE_READ, CASH_OPERATE)

        fun consistent() {
            // No overpayment, a posted receipt only on a live certified sale or on a voided one that moved it to what is owed, and
            // C-005 equal to its drift check's figure.
            assertTrue(
                c
                    .query(
                        "SELECT s.id FROM sale s JOIN receipt_application x ON x.sale_id = s.id JOIN receipt r ON r.id = x.receipt_id " +
                            "WHERE r.status = 'CONTABILIZADO' GROUP BY s.tenant_id, s.id, s.total, s.status, s.fel_status " +
                            "HAVING sum(x.amount) > s.total OR (s.fel_status <> 'CERTIFICADO' AND (s.fel_status <> 'ANULADO' OR " +
                            "sum(x.amount) <> (SELECT coalesce(sum(m.amount), 0) FROM customer_refund_movement m " +
                            "WHERE m.tenant_id = s.tenant_id AND m.sale_id = s.id)))",
                    ).isEmpty(),
            )
            assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        }

        repeat(3) {
            // Two receipts racing for the last 40 000 of a sale already collected 60 000: one gets it.
            val sale = d.sale(100_000)
            d.recorded(d.body(listOf(sale to 60_000L)))
            val pair =
                d.concurrently(
                    { d.record(d.body(listOf(sale to 40_000L))) },
                    { d.record(d.body(listOf(sale to 40_000L)), by = second) },
                )
            assertEquals(listOf(201, 422), pair.map { it.httpStatus() }.sorted())
            pair.single { it.httpStatus() == 422 }.expectError(422, "SAL_RECEIPT_ABOVE_BALANCE").also {
                assertEquals(0, it.read<Number>("$.params.balance").toInt())
            }
            assertEquals(0L, d.saleBalance(sale))
            consistent()

            // A receipt's void and a new receipt of the same sale in full: the void always goes through; the new receipt only
            // when the void came first.
            val full = d.sale(80_000)
            val first = d.recorded(d.body(listOf(full to 80_000L)))
            val (voided, recorded) =
                d.concurrently(
                    { d.void(first, version = 1) },
                    { d.record(d.body(listOf(full to 80_000L)), by = second) },
                )
            assertEquals(200, voided.httpStatus(), voided.body())
            if (recorded.httpStatus() == 201) {
                assertEquals(0L, d.saleBalance(full))
            } else {
                recorded.expectError(422, "SAL_RECEIPT_ABOVE_BALANCE")
                assertEquals(80_000L, d.saleBalance(full))
            }
            consistent()

            // A receipt and the sale's void: the void always passes; the receipt only when it came first, and its money is then owed.
            val voidable = d.sale(50_000)
            val version = c.version(voidable)
            val (receipt, saleVoid) =
                d.concurrently({ d.record(d.body(listOf(voidable to 50_000L))) }, { c.void(voidable, version = version) })
            assertEquals(200, saleVoid.httpStatus(), saleVoid.body())
            if (receipt.httpStatus() == 201) {
                assertEquals(50_000L, owed(c, voidable))
            } else {
                receipt.expectError(409, "SAL_SALE_NOT_COLLECTABLE")
                assertEquals(0L, owed(c, voidable))
            }
            consistent()
        }
    }

    @Test
    fun `TC-SAL-009-17 a collected sale is voided and its money is owed to the customer (UC-SAL-004 A7)`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(649_600)
        val receipt = d.recorded(d.body(listOf(sale to 300_000L)))
        certifier.reset()
        c.void(sale, by = d.finance).andExpect(status().isOk).also { assertEquals("ANULADO", it.read<String>("$.felStatus")) }
        assertEquals(1, certifier.cancelCount)
        assertEquals(300_000L, owed(c, sale))
        // The receipt stays posted and applied; the customer owes nothing of the voided sale.
        assertEquals("CONTABILIZADO", c.query("SELECT status FROM receipt WHERE id = ?::uuid", receipt).single()["status"])
        assertEquals(0L, c.balance())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    /** What the movements say is owed to the customer on [sale] (BR-SAL-050). */
    private fun owed(
        c: SalesCompany,
        sale: String,
    ): Long =
        c.query("SELECT coalesce(sum(amount), 0) AS n FROM customer_refund_movement WHERE sale_id = ?::uuid", sale).single()["n"].long()

    @Test
    fun `TC-SAL-009-19 the customer's counter matches its sales and receipts (C-005)`() {
        val c = company()
        val d = desk(c)
        val customers = List(3) { c.customer() }
        val sales = customers.map { customer -> List(2) { d.sale(100_000L + it * 10_000, customer = customer) } }

        fun check() {
            customers.forEach { customer ->
                val expected =
                    c
                        .query(
                            "SELECT coalesce((SELECT sum(total) FROM sale WHERE customer_id = ? AND status = 'EMITIDA' " +
                                "AND condition = 'CREDITO'), 0) " +
                                "- coalesce((SELECT sum(amount) FROM receipt WHERE customer_id = ? AND status = 'CONTABILIZADO'), 0) AS n",
                            customer,
                            customer,
                        ).single()["n"]
                assertEquals(expected.long(), c.balance(customer), "customer $customer")
            }
            assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        }
        check()
        val other = signedIn(c.tenant, RECEIPT_READ, RECEIPT_CREATE, SALE_READ, CASH_OPERATE)
        val (one, two) =
            d.concurrently(
                { d.record(d.body(listOf(sales[0][0] to 50_000L), customer = customers[0])) },
                { d.record(d.body(listOf(sales[0][1] to 60_000L), customer = customers[0]), by = other) },
            )
        assertEquals(listOf(201, 201), listOf(one.httpStatus(), two.httpStatus()))
        check()
        val banked = d.recorded(d.body(listOf(sales[1][0] to 100_000L), customer = customers[1], form = "TRANSFERENCIA", bank = c.bank))
        check()
        d.recorded(d.body(listOf(sales[2][0] to 10_000L, sales[2][1] to 20_000L), customer = customers[2]))
        check()
        d.void(banked).andExpect(status().isOk)
        check()
        d.sale(70_000, customer = customers[1])
        check()
        c.void(sales[1][1], by = d.finance).andExpect(status().isOk)
        check()
        // UC-SAL-006 at today totals each customer at its stored balance.
        val rows = d.treasurer.get(RECEIVABLES, "size" to "200").read<List<Map<String, Any?>>>("$.items")
        customers.forEach { customer ->
            assertEquals(c.balance(customer), rows.single { (it["customer"] as Map<*, *>)["id"] == customer.toString() }["total"].long())
        }
    }

    @Test
    fun `TC-SAL-009-20 a customer collected in full can be stopped (UC-CLI-008)`() {
        val c = company()
        val d = desk(c)
        val customer = c.customer()
        val sale = d.sale(1_100_000, customer = customer)
        val manager = signedIn(c.tenant, "customer.read", "customer.block")

        fun stop() =
            manager.post(
                "/api/v1/customers/$customer/stop",
                """{"status":"INACTIVO","reason":"Cierre"}""",
                ifMatch(manager.get("/api/v1/customers/$customer").read<Number>("$.version")),
            )
        stop().expectError(409, "CLI_HAS_BALANCE").also { assertEquals(1_100_000, it.read<Number>("$.params.balance").toInt()) }
        d.record(d.body(listOf(sale to 1_100_000L), customer = customer)).andExpect(status().isCreated)
        stop().andExpect(status().isOk).also { assertEquals("INACTIVO", it.read<String>("$.status")) }
    }

    @Test
    fun `TC-SAL-009-21 the sale's balance, open and receipts (UC-SAL-001, UC-SAL-002)`() {
        val c = company()
        val d = desk(c)
        val full = d.sale(100_000)
        val part = d.sale(200_000)
        val none = d.sale(300_000)
        val cash = c.issued(c.cash(listOf(c.line(c.service, 1000, 40_000)), customer = c.credit))
        val versions = listOf(full, part, none).associateWith { c.version(it) }
        val earlier = d.recorded(d.body(listOf(full to 100_000L, part to 50_000L)))
        val later = d.recorded(d.body(listOf(part to 30_000L)))
        val voided = d.recorded(d.body(listOf(none to 25_000L)))
        d.void(voided).andExpect(status().isOk)

        fun ids(vararg q: Pair<String, String>) =
            d.treasurer
                .get(SALES, "customerId" to c.credit.toString(), *q)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
                .toSet()
        val items = d.treasurer.get(SALES, "customerId" to c.credit.toString()).read<List<Map<String, Any?>>>("$.items")
        assertEquals(
            mapOf(full to 0L, part to 120_000L, none to 300_000L, cash to 0L),
            items.associate { it["id"] as String to it["balance"].long() },
        )
        assertEquals(setOf(part, none), ids("open" to "true"))
        assertEquals(setOf(full, cash), ids("open" to "false"))
        assertEquals(setOf(part, none), ids("open" to "true", "sort" to "dueDate"))
        d.treasurer.get(SALES, "open" to "x").expectError(400, "QUERY_PARAM_INVALID").also {
            assertEquals("open", it.read<String>("$.params.param"))
        }
        val seen = d.treasurer.get("$SALES/$part").andExpect(status().isOk)
        assertEquals(listOf(later, earlier), seen.read<List<String>>("$.receipts[*].id"), "newest first: same date, then number descending")
        assertEquals(listOf(30_000, 50_000), seen.read<List<Number>>("$.receipts[*].amount").map { it.toInt() })
        assertNull(c.seller.get("$SALES/$part").read<Any?>("$.receipts"))
        assertEquals(
            120_000,
            c.seller
                .get("$SALES/$part")
                .read<Number>("$.balance")
                .toInt(),
        )
        val third = d.treasurer.get("$SALES/$none")
        assertEquals(listOf("ANULADO"), third.read<List<String>>("$.receipts[*].status"))
        assertEquals(300_000, third.read<Number>("$.balance").toInt())
        versions.forEach { (sale, version) -> assertEquals(version, c.version(sale), "a receipt does not write the sale") }
    }
}
