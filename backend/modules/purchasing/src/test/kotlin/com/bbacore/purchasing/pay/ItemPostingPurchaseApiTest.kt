package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 12b: a supplier invoice's inventory line debits its product's inventory account, fixed on the product before the entry
 * posts, and carries the item's business line (UC-PAY-003 "Revision 12b"; BR-PAY-012, BR-INV-015, BR-DIM-002 as revised).
 */
class ItemPostingPurchaseApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    /** A class naming [inventory] as its inventory account and [line] as its business line, as the owner. */
    private fun PayCompany.node(
        inventory: String?,
        line: UUID? = null,
    ): UUID {
        val id = UUID.randomUUID()
        val code = "K${(1000..9999).random()}"
        owner(
            "INSERT INTO item_class (id, tenant_id, code, name, level, path, inventory_account_id, business_line_id) VALUES " +
                "('$id', '$tenant', '$code', 'Clase $code', 1, '$code', " +
                (inventory?.let { "'${account(it)}'" } ?: "NULL") + ", " + (line?.let { "'$it'" } ?: "NULL") + ")",
        )
        return id
    }

    /** A family under [parent] naming nothing, as the owner. */
    private fun PayCompany.family(parent: UUID): UUID {
        val id = UUID.randomUUID()
        val code = "F${(100..999).random()}"
        owner(
            "INSERT INTO item_class (id, tenant_id, code, name, level, parent_id, path) SELECT '$id', tenant_id, '$code', 'Familia', 2, " +
                "id, path || '/$code' FROM item_class WHERE id = '$parent'",
        )
        return id
    }

    private fun PayCompany.classify(
        product: UUID,
        node: UUID,
    ) = owner("UPDATE product SET class_id = '$node', version = version + 1 WHERE id = '$product'")

    private fun PayCompany.fixedAccount(product: UUID): UUID? =
        query("SELECT inventory_account_id FROM product WHERE id = ?", product).single()["inventory_account_id"] as UUID?

    @Test
    fun `TC-PAY-003-36 an inventory line posts on its item's account, fixed before the entry, with the item's business line`() {
        val c = company()
        val bl1 = c.businessLine("71")
        val bl2 = c.businessLine("72")
        val node = c.node("113020101", bl1)
        c.classify(c.p1, c.family(node)) // through a family to the class
        assertNull(c.fixedAccount(c.p1))
        assertNull(c.fixedAccount(c.p2))

        val first =
            c.recorded(
                c.body(
                    listOf(c.inventory(c.p1, 1000, 1120), c.inventory(c.p2, 1000, 2240), c.expense(11_200)),
                    extra = """"businessLineId":"$bl2"""",
                ),
            )
        val lines = c.entryLines(c.entryOf(first)["id"])
        // The class's account and business line; the role's account and the invoice's business line; the rest the invoice's.
        assertEquals(listOf("113020101", "113010201", Codes.EXPENSE, Codes.VAT_CREDIT, Codes.SUPPLIERS), lines.map { it["code"] })
        assertEquals(listOf(bl1, bl2, bl2, bl2, bl2), lines.map { it["business_line_id"] })
        assertEquals(c.account("113020101"), c.fixedAccount(c.p1))
        assertEquals(c.account(Codes.INVENTORY), c.fixedAccount(c.p2))
        assertEquals("113020101", c.reader.get("$INVOICES/$first").read<String>("$.lines[0].account.code"))

        // The class names another account: the item keeps the one its stock was posted to.
        c.owner("UPDATE item_class SET inventory_account_id = '${c.account("113020401")}', version = version + 1 WHERE id = '$node'")
        val second = c.recorded(c.body(listOf(c.inventory(c.p1, 1000, 1120))))
        assertEquals("113020101", c.entryLines(c.entryOf(second)["id"]).first()["code"])

        // E11: no fixed account, no node and no role: refused, and nothing fixed.
        c.role("INVENTORY", null)
        val p3 = c.product()
        c.record(c.body(listOf(c.inventory(p3)))).expectError(422, "PAY_SYSTEM_ACCOUNT_MISSING")
        assertNull(c.fixedAccount(p3))
        // A node that names one is enough without the role.
        c.classify(p3, c.node("113020401"))
        c.record(c.body(listOf(c.inventory(p3)))).andExpect(status().isCreated)
        assertEquals(c.account("113020401"), c.fixedAccount(p3))
    }

    @Test
    fun `TC-PAY-003-37 the database proves an inventory line's debit on its product's fixed account`() {
        val c = company()
        val invoice = c.recorded(c.body(listOf(c.expense(11_200), c.inventory(c.p1))))
        val t = c.tenant
        // The line agrees as recorded; with the product's account changed behind the guard's back, it does not.
        assertNull(c.ownerError("SELECT supplier_invoice_line_inventory_agrees('$t', '$invoice', 2::smallint)"))
        val message =
            c.ownerError(
                "ALTER TABLE product DISABLE TRIGGER product_guard_tg",
                "UPDATE product SET inventory_account_id = '${c.account("113020401")}', version = version + 1 WHERE id = '${c.p1}'",
                "SELECT supplier_invoice_line_inventory_agrees('$t', '$invoice', 2::smallint)",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("BR-PAY-012"), message)
        // An expense line is not checked.
        assertNull(c.ownerError("SELECT supplier_invoice_line_inventory_agrees('$t', '$invoice', 1::smallint)"))
        assertEquals(c.account(Codes.INVENTORY), c.fixedAccount(c.p1))
    }

    @Test
    fun `TC-PAY-004-16 a void mirrors the item's accounts and business line`() {
        val c = company()
        val bl1 = c.businessLine("71")
        c.classify(c.p1, c.node("113020101", bl1))
        val invoice = c.recorded(c.body(listOf(c.inventory(c.p1))))
        c.owner(
            "UPDATE item_class SET inventory_account_id = NULL, business_line_id = NULL, version = version + 1 " +
                "WHERE id = (SELECT class_id FROM product WHERE id = '${c.p1}')",
        )
        c.voided(invoice)
        val entry = c.entryOf(invoice)
        val reversal = c.entryLines(entry["reversed_by"])
        assertEquals("113020101", reversal.first()["code"])
        assertEquals(bl1, reversal.first()["business_line_id"])
        assertEquals(c.entryLines(entry["id"]).first()["debit"], reversal.first()["credit"])
        assertEquals(c.account("113020101"), c.fixedAccount(c.p1))
    }
}
