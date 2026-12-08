package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 12b: a sale credits the item's sales account (since T-PRICE stage 4, R-21 b: its own, its node's for the sale's branch,
 * its node's), else the customer's own, else the role's (D3 narrowed); its cost entry debits each line's
 * item's cost account and credits its product's fixed inventory account, one pair per line; the lines that name an item carry its
 * business line (UC-SAL-003 "Revision 12b"; BR-SAL-014, BR-SAL-015, BR-INV-015, BR-DIM-002 as revised).
 */
class ItemPostingSaleApiTest : SaleTestBase() {
    /** A class naming [sales] and [cost] and the business line [line], as the owner. */
    private fun SalesCompany.node(
        sales: String?,
        cost: String?,
        line: UUID?,
    ): UUID {
        val id = UUID.randomUUID()
        val code = "K${(1000..9999).random()}"

        fun ref(value: Any?) = value?.let { "'$it'" } ?: "NULL"
        owner(
            "INSERT INTO item_class (id, tenant_id, code, name, level, path, sales_account_id, cost_account_id, business_line_id) " +
                "VALUES ('$id', '$tenant', '$code', 'Clase $code', 1, '$code', ${ref(sales?.let { account(it) })}, " +
                "${ref(cost?.let { account(it) })}, ${ref(line)})",
        )
        return id
    }

    /** A family under [parent] naming nothing, as the owner: its items resolve through it to the class. */
    private fun SalesCompany.family(parent: UUID): UUID {
        val id = UUID.randomUUID()
        val code = "F${(100..999).random()}"
        owner(
            "INSERT INTO item_class (id, tenant_id, code, name, level, parent_id, path) SELECT '$id', tenant_id, '$code', 'Familia', 2, " +
                "id, path || '/$code' FROM item_class WHERE id = '$parent'",
        )
        return id
    }

    private fun SalesCompany.classify(
        product: UUID,
        node: UUID,
    ) = owner("UPDATE product SET class_id = '$node', version = version + 1 WHERE id = '$product'")

    /** The lines of the sale's live entry of [purpose]: code, debit, credit, business line. */
    private fun SalesCompany.lines(
        sale: String,
        purpose: String,
    ): List<List<Any?>> =
        query(
            "SELECT a.code, l.debit, l.credit, l.business_line_id FROM journal_entry e JOIN journal_entry_line l ON l.entry_id = e.id " +
                "JOIN account a ON a.id = l.account_id WHERE e.document_id = ?::uuid AND e.document_purpose = ? ORDER BY l.line_no",
            sale,
            purpose,
        ).map { listOf(it["code"], it["debit"], it["credit"], it["business_line_id"]) }

    private fun SalesCompany.cost(
        sale: String,
        line: Int,
    ): Long = query("SELECT cost FROM sale_line WHERE sale_id = ?::uuid AND line_no = ?", sale, line).single()["cost"] as Long

    @Test
    fun `TC-SAL-003-31 a sale posts each line on its item's accounts, with the item's business line`() {
        val c = company()
        val bl1 = TestDimensions.businessLine(c.tenant, "71")
        val bl2 = TestDimensions.businessLine(c.tenant, "72")
        val node = c.node("411010101", "511010201", bl1)
        // A: in the class, its stock fixed on the role's account by its opening. B: no class, its own inventory account before its
        // opening, so its stock is fixed there. S: a service in the class.
        // A sits on a family under the class, so its accounts and business line come through the family to the class.
        val a = c.product().also { c.classify(it, c.family(node)) }.also { c.opening(it) }
        val b = c.product()
        c.owner("UPDATE product SET inventory_account_id = '${c.account("113020101")}', version = version + 1 WHERE id = '$b'")
        c.opening(b)
        val s = c.product("SERVICIO", 10_000).also { c.classify(it, node) }

        val sale =
            c.issued(
                c.body(listOf(c.line(a, 1000), c.line(b, 2000), c.line(s, 1000)), extra = """"businessLineId":"$bl2""""),
            )
        val main = c.lines(sale, "MAIN")
        assertEquals(listOf(Codes.RECEIVABLES, "411010101", Codes.SALES, "411010101", Codes.VAT_DEBIT), main.map { it[0] })
        assertEquals(listOf(bl2, bl1, bl2, bl1, bl2), main.map { it[3] })
        val (costA, costB) = c.cost(sale, 1) to c.cost(sale, 2)
        assertEquals(
            listOf(
                listOf("511010201", costA, 0L, bl1),
                listOf(Codes.INVENTORY, 0L, costA, bl1),
                listOf(Codes.COST, costB, 0L, bl2),
                listOf("113020101", 0L, costB, bl2),
            ),
            c.lines(sale, "COST"),
        )

        // T-PRICE stage 4 (R-21 b, D3 narrowed): the item's account (here its class's) comes before the customer's own, which
        // applies only to an item whose account would be the role's (B, with no class).
        val own = c.customer(sales = Codes.SALES_SIBLING)
        val second = c.issued(c.body(listOf(c.line(a, 1000), c.line(s, 1000), c.line(b, 1000)), customer = own))
        assertEquals(
            listOf("411010101", "411010101", Codes.SALES_SIBLING),
            c
                .lines(second, "MAIN")
                .drop(1)
                .take(3)
                .map { it[0] },
        )

        // The class's business line deactivated: the item's lines carry the sale's (BR-DIM-002, only an active default).
        c.owner("UPDATE business_line SET active = false, version = version + 1 WHERE id = '$bl1'")
        val third = c.issued(c.body(listOf(c.line(a, 1000)), extra = """"businessLineId":"$bl2""""))
        assertEquals(listOf(bl2, bl2, bl2), c.lines(third, "MAIN").map { it[3] })
        assertEquals(listOf(bl2, bl2), c.lines(third, "COST").map { it[3] })

        // E10: an item whose class names no cost account while the role names none.
        c.role("COST_OF_SALES", null)
        c.issue(c.body(listOf(c.line(b, 1000)))).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
        c.issue(c.body(listOf(c.line(a, 1000)))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-003-54 a line credits its node's sales account for the sale's branch`() {
        val c = company()
        // The class names 411010101 and, for the sale's branch, 411010206; its family names nothing.
        val node = c.node("411010101", null, null)
        val family = c.family(node)
        c.owner(
            "INSERT INTO item_class_branch_account (tenant_id, node_id, branch_id, sales_account_id, created_by) VALUES " +
                "('${c.tenant}', '$node', '${c.b1}', '${c.account("411010206")}', '${UUID.randomUUID()}')",
        )
        val s = c.product("SERVICIO", 10_000).also { c.classify(it, family) }
        val own = c.customer(sales = Codes.SALES_SIBLING)
        val sale = c.issued(c.body(listOf(c.line(s, 1000)), customer = own))
        // The node's account for the branch, before the class's own and the customer's own.
        assertEquals("411010206", c.lines(sale, "MAIN")[1][0])
        // The family names its own sales account: the nearest node wins, before the class's branch account.
        c.owner("UPDATE item_class SET sales_account_id = '${c.account("411010101")}', version = version + 1 WHERE id = '$family'")
        assertEquals("411010101", c.lines(c.issued(c.body(listOf(c.line(s, 1000)))), "MAIN")[1][0])
    }

    @Test
    fun `TC-SAL-003-32 the database proves each cost credit on its product's fixed inventory account`() {
        val c = company()
        val sale = c.issued(c.body(listOf(c.line(c.service), c.line(c.goods, 1000))))
        val t = c.tenant
        assertNull(c.ownerError("SELECT sale_line_inventory_agrees('$t', '$sale', 2::smallint)"))
        val message =
            c.ownerError(
                "ALTER TABLE product DISABLE TRIGGER product_guard_tg",
                "UPDATE product SET inventory_account_id = '${c.account("113020401")}', version = version + 1 WHERE id = '${c.goods}'",
                "SELECT sale_line_inventory_agrees('$t', '$sale', 2::smallint)",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("BR-SAL-015"), message)
        // A service line is not checked.
        assertNull(c.ownerError("SELECT sale_line_inventory_agrees('$t', '$sale', 1::smallint)"))
    }

    @Test
    fun `TC-SAL-004-12 a void mirrors the item's accounts and business lines`() {
        val c = company()
        val bl1 = TestDimensions.businessLine(c.tenant, "71")
        val a = c.product().also { c.classify(it, c.node("411010101", "511010201", bl1)) }.also { c.opening(it) }
        val sale = c.issued(c.body(listOf(c.line(a, 1000))))
        c.owner("UPDATE item_class SET sales_account_id = NULL, cost_account_id = NULL, business_line_id = NULL, version = version + 1")
        certifier.reset()
        c.void(sale).andExpect(status().isOk)

        fun lines(entry: Any?) =
            c.query(
                "SELECT account_id, debit, credit, business_line_id FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no",
                entry,
            )
        val voided = c.entries(sale).filter { it["status"] == "VOIDED" }
        assertEquals(2, voided.size)
        voided.forEach { entry ->
            val original = lines(entry["id"]).map { listOf(it["account_id"], it["credit"], it["debit"], it["business_line_id"]) }
            val reversal = lines(entry["reversed_by"]).map { listOf(it["account_id"], it["debit"], it["credit"], it["business_line_id"]) }
            assertEquals(original, reversal)
        }
        val fixed = c.query("SELECT inventory_account_id FROM product WHERE id = ?", a).single()["inventory_account_id"]
        assertEquals(c.account(Codes.INVENTORY), fixed)
    }
}
