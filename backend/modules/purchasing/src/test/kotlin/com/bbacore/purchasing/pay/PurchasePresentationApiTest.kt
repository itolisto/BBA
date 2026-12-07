package com.bbacore.purchasing.pay

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.api.DteCandidate
import com.bbacore.purchasing.api.ReceivedDteChecks
import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 12c stage 2 (BR-PUR-008, BR-INV-016): a purchase line copies its item's presentation and factor, states its quantity in
 * presentations and its price per presentation, and stores the base quantity the stock and the order's billing count.
 */
class PurchasePresentationApiTest : AbstractApiTest() {
    private val orders = "/api/v1/purchase-orders"

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var dteChecks: ReceivedDteChecks

    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun PayCompany.boxed(
        product: UUID,
        presentation: String = "CAJA",
        units: Int = 24,
    ) = owner(
        "UPDATE product SET purchase_presentation = '$presentation', units_per_presentation = $units, version = version + 1 " +
            "WHERE id = '$product'",
    )

    @Test
    fun `TC-PUR-003-10 the line copies the card's presentation`() {
        val c = company()
        val boxed = c.product()
        c.boxed(boxed)
        val lines =
            listOf(
                c.po.inventory(boxed, 2000, 24_000),
                """{"kind":"INVENTARIO","productId":"$boxed","quantity":5000,"unitPrice":1000,"inBaseUnit":true}""",
                c.po.inventory(c.p1, 10_000, 500),
                c.po.expense(15_000),
            )
        val created = c.po.create(c.po.body(lines)).andExpect(status().isCreated)
        val id = created.read<String>("$.id")
        assertEquals(listOf("CAJA", "UNIDAD", "UNIDAD", "UNIDAD"), created.read<List<String>>("$.lines[*].presentation"))
        assertEquals(listOf(24, 1, 1, 1), created.read<List<Int>>("$.lines[*].factor"))
        assertEquals(listOf(2000, 5000, 10_000, 1000), created.read<List<Int>>("$.lines[*].quantity"))
        assertEquals(listOf(48_000, 5000, 10_000, 1000), created.read<List<Int>>("$.lines[*].baseQuantity"))
        assertEquals(listOf(48_000, 5000, 5000, 15_000), created.read<List<Int>>("$.lines[*].amount"))
        assertEquals(73_000, created.read<Int>("$.total"))
        assertEquals(
            listOf(48_000L, 5000L),
            c.query("SELECT quantity FROM purchase_order_line WHERE order_id = ?::uuid AND line_no <= 2 ORDER BY line_no", id).map {
                it["quantity"]
            },
        )

        // The card changes: the stored line keeps its copy.
        c.boxed(boxed, "PAQUETE", 6)
        val read =
            c.po.admin
                .get("$orders/$id")
                .andExpect(status().isOk)
        assertEquals(listOf("CAJA", 24), listOf(read.read<String>("$.lines[0].presentation"), read.read<Int>("$.lines[0].factor")))

        // A base quantity above the line's bound: 50 000 boxes of 24.
        c.boxed(boxed)
        val refused = c.po.create(c.po.body(listOf(c.po.inventory(boxed, 50_000_000, 100)))).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("lines[0].quantity"), refused.read<List<String>>("$.fieldErrors[*].field"))
        assertEquals(41_666_666, refused.read<Int>("$.fieldErrors[0].params.max"))
    }

    @Test
    fun `TC-PUR-010-05, TC-PAY-003-39 and TC-INT-003-14 pending in base units, an invoice in presentations`() {
        val c = company()
        val boxed = c.product()
        c.boxed(boxed)
        val order = c.approvedOrder(listOf(c.po.inventory(boxed, 2000, 24_000)))

        // TC-PAY-003-39: one box of the order's line, then 30 units in the base unit, above the 24 still pending.
        val invoice = c.record(c.body(listOf(c.inventory(boxed, 1000, 24_000, orderLine = 1)), order = order)).andExpect(status().isCreated)
        assertEquals("CAJA", invoice.read<String>("$.lines[0].presentation"))
        assertEquals(
            listOf(24, 1000, 24_000, 24_000),
            listOf("factor", "quantity", "baseQuantity", "amount").map {
                invoice.read<Int>("$.lines[0].$it")
            },
        )
        assertEquals(24_000L, c.stockOf(boxed).first)
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
        // Slice 12c stage 3 (BR-PUR-009): above the pending in base units, the invoice waits; it is discarded to go on (UC-PAY-015).
        val above =
            c
                .record(
                    c.body(
                        listOf(
                            """{"kind":"INVENTARIO","orderLineNo":1,"productId":"$boxed","quantity":30000,"unitPrice":1000,"inBaseUnit":true}""",
                        ),
                        order = order,
                    ),
                ).andExpect(status().isCreated)
        assertEquals("PENDIENTE_AUTORIZACION", above.read<String>("$.status"))
        assertEquals(listOf("QUANTITY"), above.read<List<String>>("$.differences[*].kind"), "the price per unit is the order's")
        assertEquals(24_000, above.read<Int>("$.differences[0].pending"))
        assertEquals(30_000, above.read<Int>("$.differences[0].invoiced"))
        c.accountant
            .post("$INVOICES/${above.read<String>("$.id")}/discard", """{"reason":"Cantidad de más"}""", ifMatch(1))
            .andExpect(status().isOk)

        // TC-PUR-010-05: 6 more units in the base unit; 18 pending, priced per box of 24.
        c
            .record(
                c.body(
                    listOf(
                        """{"kind":"INVENTARIO","orderLineNo":1,"productId":"$boxed","quantity":6000,"unitPrice":1000,"inBaseUnit":true}""",
                    ),
                    order = order,
                ),
            ).andExpect(status().isCreated)
        val open = c.accountant.get(OPEN_ORDERS, "supplierId" to c.supplier.toString()).andExpect(status().isOk)
        val line = "$.items[0].lines[0]"
        assertEquals("CAJA", open.read<String>("$line.presentation"))
        assertEquals(
            listOf(24, 48_000, 30_000, 18_000, 24_000, 18_000),
            listOf(
                "factor",
                "quantity",
                "invoicedQuantity",
                "pendingQuantity",
                "unitPrice",
                "pendingAmount",
            ).map { open.read<Int>("$line.$it") },
        )

        // UC-INT-003: a received DTE of the pending amount (18 units of a box of 24 at Q240.00) matches the order.
        val nit = c.query("SELECT nit FROM supplier WHERE id = ?", c.supplier).single()["nit"] as String
        val candidate = DteCandidate(UUID.randomUUID(), nit, "A1", dte(), null, c.today(), "FACT", 18_000, 1_929)
        val check = tenantTransaction.execute(c.tenant) { dteChecks.check(listOf(candidate)) }.getValue(candidate.key)
        assertEquals(listOf(UUID.fromString(order)), check.matchingOrders.map { it.id })
        assertEquals(18_000L, check.matchingOrders.single().pendingAmount)
    }
}
