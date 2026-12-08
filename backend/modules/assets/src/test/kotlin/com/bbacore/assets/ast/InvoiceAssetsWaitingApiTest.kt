package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 12c × slice 19a: a supplier invoice with an `ACTIVO_FIJO` line that differs from its order waits for the authorisation of
 * its differences (UC-PAY-003 A5, BR-PAY-021) and creates its assets only when it posts (BR-AST-005): authorised (UC-PAY-012),
 * compared again (UC-PAY-014), never while it waits, is rejected (UC-PAY-013) or is discarded (UC-PAY-015). Purchasing's own tests
 * (TC-PAY-012-09) ask a stub; these run purchasing's real API against assets' real `purchasing.api.FixedAssetIntake`.
 */
class InvoiceAssetsWaitingApiTest : AbstractApiTest() {
    private val june10: LocalDate = LocalDate.of(2026, 6, 10)

    private fun company() = InvoiceCompany { tenant, perms -> signedIn(tenant, *perms) }

    @BeforeEach
    fun midJune() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
    }

    /** Order line 1 a GASTO of Q150.00, line 2 [units] laptops at Q1,000.00 each; an order line names no account (BR-AST-007). */
    private fun InvoiceCompany.order(units: Int = 2): String =
        approvedOrder(
            listOf(
                """{"kind":"GASTO","description":"Instalación","quantity":1000,"unitPrice":15000}""",
                """{"kind":"ACTIVO_FIJO","description":"Laptop","quantity":${units * 1000},"unitPrice":100000}""",
            ),
            june10,
        )

    /**
     * An invoice of [order]: the GASTO at the order's price (invoice line 1) and [units] laptops at [unitPrice] each (invoice line 2,
     * so the asset's line number is its place among every line, not among the asset lines); its id and status.
     */
    private fun InvoiceCompany.bill(
        order: String,
        units: Int = 2,
        unitPrice: Long = 110_000,
    ): Pair<UUID, String> {
        val created =
            record(listOf(expenseLine(15_000, orderLine = 1), assetLine(units, unitPrice, orderLine = 2)), june10, order)
                .andExpect(status().isCreated)
        return UUID.fromString(created.read("$.id")) to created.read("$.status")
    }

    /** No asset names [invoice], whatever its status (BR-AST-005: a waiting invoice has none). */
    private fun InvoiceCompany.noAssets(invoice: UUID) =
        assertEquals(0, TestTenants.query(tenant, "SELECT id FROM fixed_asset WHERE invoice_id = ?", invoice).size)

    /** The invoice's assets are exactly [units] PENDIENTE assets of its line 2, dated the invoice date, costing the line's base. */
    private fun InvoiceCompany.oneSet(
        invoice: UUID,
        units: Int,
    ) {
        val assets = assetsOf(invoice)
        assertEquals(units, assets.size, assets.toString())
        assertTrue(assets.all { it["status"] == "PENDIENTE" && (it["invoice_line_no"] as Number).toInt() == 2 }, assets.toString())
        assertTrue(assets.all { (it["acquisition_date"] as java.sql.Date).toLocalDate() == june10 }, assets.toString())
        assertEquals(lineBase(invoice, 2), assets.sumOf { it["cost"] as Long })
    }

    @Test
    fun `TC-PAY-012-10 a waiting invoice's assets are created when its authorisation posts it, once`() {
        val k = company()
        val (id, status) = k.bill(k.order())
        assertEquals("PENDIENTE_AUTORIZACION", status)
        k.noAssets(id)
        k
            .authorize(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CONTABILIZADA"))
        k.oneSet(id, units = 2)
        assertEquals(2, auditEvents(k.tenant, "fixed_asset.create").size)
        // A second authorisation is refused: the invoice no longer waits, and no second set is created.
        k
            .authorize(id)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("PAY_INVOICE_STATUS_INVALID"))
        k.oneSet(id, units = 2)
    }

    @Test
    fun `TC-PAY-015-05 a rejected, then discarded, invoice creates no asset`() {
        val k = company()
        val (id, _) = k.bill(k.order())
        k
            .reject(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DIFERENCIA_RECHAZADA"))
        k.noAssets(id)
        k
            .discard(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DESCARTADA"))
        k.noAssets(id)
        assertEquals(0, auditEvents(k.tenant, "fixed_asset.create").size)
    }

    @Test
    fun `TC-PAY-014-09 an invoice compared again posts and creates exactly one set`() {
        val k = company()
        val order = k.order()
        // A first invoice bills one of the order's two laptops at its price and posts: one asset of its own.
        val (first, posted) = k.bill(order, units = 1, unitPrice = 100_000)
        assertEquals("CONTABILIZADA", posted)
        k.oneSet(first, units = 1)
        // A second one bills two more, one above the order's quantity: it waits, with no asset.
        val (second, waits) = k.bill(order, units = 2, unitPrice = 100_000)
        assertEquals("PENDIENTE_AUTORIZACION", waits)
        k.noAssets(second)
        // E2: compared while its differences are unchanged, it still waits; still none.
        k
            .compare(second)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("PAY_INVOICE_STATUS_INVALID"))
        k.noAssets(second)
        // The first invoice voided (its assets ANULADO, BR-AST-013), the second fits the order now: compared again, it posts.
        k.void(first).andExpect(status().isOk)
        assertTrue(k.assetsOf(first).all { it["status"] == "ANULADO" })
        k
            .compare(second)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CONTABILIZADA"))
        k.oneSet(second, units = 2)
        // Compared once more, it is refused (it no longer waits) and creates nothing more.
        k.compare(second).andExpect(status().isConflict)
        k.oneSet(second, units = 2)
        assertEquals(3, auditEvents(k.tenant, "fixed_asset.create").size)
    }

    @Test
    fun `TC-PAY-014-10 a rejected invoice compared again waits in a new round, then its authorisation creates one set`() {
        val k = company()
        val (id, _) = k.bill(k.order())
        k.reject(id).andExpect(status().isOk)
        // A2: its differences stand, so it waits again in a new round; no asset.
        k
            .compare(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("PENDIENTE_AUTORIZACION"))
        k.noAssets(id)
        k.authorize(id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("CONTABILIZADA"))
        k.oneSet(id, units = 2)
        assertEquals(2, auditEvents(k.tenant, "fixed_asset.create").size)
    }
}
