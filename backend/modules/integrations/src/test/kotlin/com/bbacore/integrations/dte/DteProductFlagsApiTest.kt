package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

/** TC-INT-004-18 (slice 12a-2 stage 2, BR-INV-017): a received DTE recorded through UC-PAY-003 with a product not for purchase. */
class DteProductFlagsApiTest : DteTestBase() {
    @Test
    fun `TC-INT-004-18 a received DTE recorded with a product not for purchase`() {
        val c = company()
        val s = c.supplier()
        val product = UUID.randomUUID()
        c.owner(
            "INSERT INTO product (id, tenant_id, code, name, kind, purchasable) VALUES ('$product', '${c.tenant}', 'NOBUY-1', 'x', " +
                "'PRODUCTO', false)",
            "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('${c.tenant}', '$product', 0, 1)",
        )
        val series = unique("F")
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = series, number = "1", date = date)))
        val line = """{"kind":"INVENTARIO","productId":"$product","quantity":1000,"unitPrice":112000}"""
        val refused =
            c
                .record(batch, rows[0], c.recordBody(s, series, "1", date, lines = line))
                .expectError(422, "INV_PRODUCT_NOT_FOR_PURCHASE")
        assertEquals("NOBUY-1", refused.read<String>("$.params.product"))
        assertEquals(1, refused.read<Int>("$.params.lineNo"))
        assertEquals("PENDIENTE", c.storedStatus(rows[0]), "the row stays to record")
        assertEquals(0L, c.invoiceCount())
    }
}
