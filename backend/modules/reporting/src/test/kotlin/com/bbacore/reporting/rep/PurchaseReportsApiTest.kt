package com.bbacore.reporting.rep

import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.ReportApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * The purchase reports of slice 17-rest: UC-INV-037 (BR-INV-034), UC-INV-038 and UC-INV-039 (BR-INV-035), on invoices and orders
 * recorded through purchasing's API and stock movements written as the owner role (the inventory book's tests' way).
 */
class PurchaseReportsApiTest : ReportApiTest() {
    private fun company() = Purchases { tenant, permissions -> signedIn(tenant, *permissions) }

    private fun today(): LocalDate = BusinessDate.today(clock)

    private fun ResultActions.items(): List<Map<String, Any?>> = read("$.items")

    private fun Map<String, Any?>.long(field: String): Long = (this[field] as Number).toLong()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.obj(field: String): Map<String, Any?> = this[field] as Map<String, Any?>

    // ---- fixtures ---------------------------------------------------------------------------------------------------------------

    private var codes = 0

    /** A good of the company as the owner writes it; [purchasable] and [active] true unless said; a base price of [price]. */
    private fun Purchases.item(
        minimum: Long = 0,
        coverage: Int? = null,
        kind: String = "PRODUCTO",
        purchasable: Boolean = true,
        active: Boolean = true,
        presentation: String = "UNIDAD",
        units: Int = 1,
        price: Long = 0,
        mainSupplier: UUID? = null,
        code: String = "R-${++codes}",
    ): UUID {
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO product (id, tenant_id, code, name, kind, minimum, coverage_days, purchasable, active, purchase_presentation, " +
                "units_per_presentation, main_supplier_id) VALUES ('$id', '$tenant', '$code', 'Artículo $code', '$kind', $minimum, " +
                "${coverage ?: "NULL"}, $purchasable, $active, '$presentation', $units, ${mainSupplier?.let { "'$it'" } ?: "NULL"})",
            "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$id', 0, $price)",
        )
        return id
    }

    /** Stock movements of [product] at [branch], as the owner, in date order (BR-INV-009). */
    private fun Purchases.opening(
        product: UUID,
        units: Long,
        date: LocalDate = LocalDate.of(2026, 1, 2),
        branch: UUID = this.branch,
    ) = owner(
        "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
            "VALUES ('$tenant', '$product', '$branch', '$date', 'APERTURA', ${units * 1000}, ${units * 500})",
    )

    private fun Purchases.sale(
        product: UUID,
        units: Long,
        date: LocalDate,
        voided: Boolean = false,
    ) {
        val doc = UUID.randomUUID()
        // The stock side of a sale with no sale row: its agreement check off for this one statement (the report reads movements only).
        val off = "ALTER TABLE stock_movement DISABLE TRIGGER stock_movement_sale_tg"
        val on = "ALTER TABLE stock_movement ENABLE TRIGGER stock_movement_sale_tg"
        owner(
            off,
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                "document_id, document_number) VALUES ('$tenant', '$product', '$branch', '$date', 'VENTA', ${units * 1000}, " +
                "'SALE', '$doc', 'V-1')",
            on,
        )
        if (voided) {
            owner(
                off,
                "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, document_type, " +
                    "document_id, document_number) VALUES ('$tenant', '$product', '$branch', '$date', 'ANULACION_VENTA', " +
                    "${units * 1000}, 'SALE', '$doc', 'V-1')",
                on,
            )
        }
    }

    private fun Purchases.client(vararg permissions: String): TestClient = signedIn(tenant, *permissions)

    private val replenishment = "/api/v1/replenishment"

    private fun Purchases.buyer() = client("stock.read", "purchase_order.read")

    /** An order of [lines] at [branch], created, submitted and approved in one step (R3) by two people; its id. */
    private fun Purchases.approvedOrder(
        lines: List<String>,
        branch: UUID = this.branch,
        supplier: UUID = this.supplier,
    ): String {
        val path = "/api/v1/purchase-orders"
        val creator = client("purchase_order.read", "purchase_order.create")
        val reviewer = client("purchase_order.read", "purchase_order.review")
        val body =
            """{"orderDate":"${today()}","requiredDate":"${today()}","supplierId":"$supplier","branchId":"$branch",""" +
                """"quoteReference":"COT-1","lines":[${lines.joinToString(",")}]}"""
        val id: String =
            creator.post(path, body, mapOf("Idempotency-Key" to UUID.randomUUID().toString())).andExpect(status().isCreated).read("$.id")

        fun version() = creator.get("$path/$id").read<Number>("$.version")
        creator.post("$path/$id/submit", null, mapOf("If-Match" to "\"${version()}\"")).andExpect(status().isOk)
        reviewer.post("$path/$id/review", null, mapOf("If-Match" to "\"${version()}\"")).andExpect(status().isOk)
        return id
    }

    private fun orderLine(
        product: UUID,
        units: Long,
        price: Long = 1000,
    ) = """{"kind":"INVENTARIO","productId":"$product","quantity":${units * 1000},"unitPrice":$price}"""

    // ---- UC-INV-037 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-037-02 the coverage formula`() {
        val c = company()
        val p = c.item(coverage = 30, minimum = 5_000, price = 1500)
        c.opening(p, 204)
        val t = today()
        c.sale(p, 10, t.minusDays(91)) // left out: 91 days ago
        c.sale(p, 60, t.minusDays(80))
        c.sale(p, 6, t.minusDays(70), voided = true) // counted, then its void subtracted
        c.sale(p, 60, t.minusDays(30))
        c.sale(p, 54, t.minusDays(1))
        c.sale(p, 10, t) // left out: today
        c.approvedOrder(listOf(orderLine(p, 24)))

        val answer = c.buyer().get(replenishment, "branchId" to c.branch.toString()).andExpect(status().isOk)
        val row = answer.items().single()
        assertEquals(174_000L, row.long("sales90"))
        assertEquals(10_000L, row.long("stock"))
        assertEquals(24_000L, row.long("pending"))
        assertEquals("COVERAGE", row["basis"])
        assertEquals(24_000L, row.long("suggested"), "ceil(174 × 30 / 90) = 58, less 10 in stock and 24 pending")
        assertEquals(24L, row.long("suggestedPresentations"))
        assertEquals(30, row["coverageDays"])
        assertFalse(row["low"] as Boolean)
        assertEquals(t.toString(), answer.read<String>("$.asOf"))
        assertEquals(90, answer.read<Int>("$.salesDays"))
        assertEquals(1500L, row.long("listPrice"))
    }

    @Test
    fun `TC-INV-037-03 the fallback, the low flag and who is left out`() {
        val c = company()
        val fallback = c.item(minimum = 20_000).also { c.opening(it, 5) }
        val nothing = c.item(coverage = 0).also { c.opening(it, 5) }
        val covered = c.item(minimum = 20_000).also { c.opening(it, 10) }
        val service = c.item(kind = "SERVICIO")
        val inactive = c.item(minimum = 20_000, active = false).also { c.opening(it, 5) }
        val notForPurchase = c.item(minimum = 20_000, purchasable = false).also { c.opening(it, 5) }
        val unmoved = c.item(minimum = 20_000)
        c.approvedOrder(listOf(orderLine(covered, 15)))

        val rows =
            c
                .buyer()
                .get(replenishment, "branchId" to c.branch.toString())
                .andExpect(status().isOk)
                .items()
        val ids = rows.map { it.obj("product")["id"] }
        assertEquals(listOf(fallback.toString(), covered.toString()), ids, "suggested descending")
        val first = rows.first()
        assertEquals("MINIMUM", first["basis"])
        assertEquals(15_000L, first.long("suggested"))
        assertNull(first["coverageDays"])
        assertTrue(first["low"] as Boolean)
        assertEquals(0L, rows[1].long("suggested"))
        assertTrue(rows[1]["low"] as Boolean, "low, its need covered by the order")
        listOf(nothing, service, inactive, notForPurchase, unmoved).forEach { assertFalse(it.toString() in ids) }
    }

    @Test
    fun `TC-INV-037-04 the pending is the order's`() {
        val c = company()
        val p = c.item(minimum = 100_000).also { c.opening(it, 1) }
        val order = c.approvedOrder(listOf(orderLine(p, 48, price = 1120)))
        // 30 units billed by a posted invoice of the order.
        c.accountant
            .post(
                "/api/v1/supplier-invoices",
                """{"supplierId":"${c.supplier}","dteType":"FACT","dteSeries":"A","dteNumber":"${Purchases.dte()}",""" +
                    """"invoiceDate":"${today()}","branchId":"${c.branch}","vatCredit":true,"purchaseOrderId":"$order",""" +
                    """"lines":[{"kind":"INVENTARIO","orderLineNo":1,"productId":"$p","quantity":30000,"unitPrice":1120}]}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).andExpect(status().isCreated)
        // Another branch's order and a cancelled one are not counted.
        val region = TestDimensions.region(c.tenant, "02")
        c.approvedOrder(listOf(orderLine(p, 7)), branch = TestDimensions.branch(c.tenant, region, "0201"))
        val cancelled = c.approvedOrder(listOf(orderLine(p, 9)))
        c.owner(
            "UPDATE purchase_order SET status = 'CANCELADA', cancel_reason = 'No', cancelled_at = now(), " +
                "cancelled_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$cancelled'",
        )

        val row =
            c
                .buyer()
                .get(replenishment, "branchId" to c.branch.toString())
                .andExpect(status().isOk)
                .items()
                .single()
        assertEquals(18_000L, row.long("pending"))
        val open: List<Map<String, Any?>> =
            c
                .client("supplier_invoice.post", "purchase_order.read")
                .get("/api/v1/purchase-orders/open-for-invoice", "supplierId" to c.supplier.toString())
                .andExpect(status().isOk)
                .read("$.items[?(@.id == '$order')].lines[0]")
        assertEquals((open.single()["pendingQuantity"] as Number).toLong(), row.long("pending"), "UC-PUR-010's pending of that line")
    }

    @Test
    fun `TC-INV-037-05 order, list price, presentations and the file`() {
        val c = company()
        val withBranchPrice = c.item(minimum = 30_000, code = "B", price = 900).also { c.opening(it, 6) }
        val basePrice = c.item(minimum = 30_000, code = "A", price = 1200).also { c.opening(it, 6) }
        val noPrice = c.item(minimum = 50_000, code = "C", presentation = "CAJA", units = 12).also { c.opening(it, 6) }
        // A branch price with no history row: its history check off for this one statement (the report reads the price only).
        c.owner(
            "ALTER TABLE product_branch_price DISABLE TRIGGER product_branch_price_history_tg",
            "INSERT INTO product_branch_price (tenant_id, product_id, branch_id, unit_price, created_by, updated_by) VALUES " +
                "('${c.tenant}', '$withBranchPrice', '${c.branch}', 1750, '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            "ALTER TABLE product_branch_price ENABLE TRIGGER product_branch_price_history_tg",
        )
        val buyer = c.buyer()
        val rows = buyer.get(replenishment, "branchId" to c.branch.toString()).andExpect(status().isOk).items()
        assertEquals(listOf(noPrice, basePrice, withBranchPrice).map { it.toString() }, rows.map { it.obj("product")["id"] })
        assertNull(rows[0]["listPrice"], "a base price of 0 is no price")
        assertEquals(4L, rows[0].long("suggestedPresentations"), "44 units in boxes of 12")
        assertEquals(1200L, rows[1].long("listPrice"))
        assertEquals(1750L, rows[2].long("listPrice"), "the branch's price first")

        val csv =
            buyer
                .getWith(replenishment, mapOf("Accept" to "text/csv"), "branchId" to c.branch.toString())
                .andExpect(status().isOk)
                .andReturn()
                .response
        assertTrue(csv.getHeader("Content-Disposition")!!.contains("reabastecimiento-0101-${today()}.csv"))
        val lines = String(csv.contentAsByteArray, Charsets.UTF_8).trim().split("\r\n")
        assertEquals(4, lines.size)
        assertTrue(lines[1].contains("\"C\""), lines[1])
        assertEquals(1, auditEvents(c.tenant, "report.export").size)
    }

    @Test
    fun `TC-INV-037-06 permissions, parameters and tenants`() {
        val c = company()
        val other = company()
        val stockOnly = c.client("stock.read")
        stockOnly
            .get(replenishment, "branchId" to c.branch.toString())
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("purchase_order.read"))
        c
            .client("purchase_order.read")
            .get(replenishment, "branchId" to c.branch.toString())
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("stock.read"))
        val buyer = c.buyer()
        listOf(arrayOf("branchId" to "abc"), emptyArray(), arrayOf("branchId" to c.branch.toString(), "foo" to "1")).forEach {
            buyer.get(replenishment, *it).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
        }
        buyer.get(replenishment, "branchId" to other.branch.toString()).andExpect(status().isNotFound)
    }

    // ---- UC-INV-038 -------------------------------------------------------------------------------------------------------------

    private val history = "/api/v1/purchase-history"

    private fun Purchases.historian() = client("supplier_invoice.read", "product.read")

    @Test
    fun `TC-INV-038-02 what is listed and its figures`() {
        val c = company()
        val t = today()
        val boxItem = c.item(presentation = "CAJA", units = 24)
        // Two boxes of 24 at Q268.80 a box, IVA included: the line copies the item's presentation (BR-PUR-008).
        val boxes = """{"kind":"INVENTARIO","productId":"$boxItem","quantity":2000,"unitPrice":26880}"""
        val main = c.record(listOf(boxes, c.goods(11_200), c.expense(5_600)), t.minusDays(2))
        val voided = c.record(listOf(c.goods(11_200)), t.minusDays(2)).also { c.void(it) }
        val old = c.record(listOf(c.goods(11_200)), t.minusDays(100))

        val rows =
            c
                .historian()
                .get(history)
                .andExpect(status().isOk)
                .items()
        assertEquals(listOf(main, main), rows.map { it.obj("invoice")["id"] })
        assertEquals(listOf(2, 1), rows.map { it["lineNo"] }, "newest first, then the line number descending")
        val box = rows[1]
        assertEquals("CAJA", box["presentation"])
        assertEquals(24, box["factor"])
        assertEquals(2_000L, box.long("presentationQuantity"))
        assertEquals(48_000L, box.long("quantity"))
        assertEquals(26_880L, box.long("unitPrice"), "per box, IVA included")
        assertEquals(1_000L, box.long("unitCost"), "Q10.00 a unit without IVA")
        assertFalse(rows.any { it.obj("invoice")["id"] == voided })
        val back =
            c
                .historian()
                .get(history, "from" to t.minusDays(100).toString())
                .andExpect(status().isOk)
                .items()
        assertTrue(back.any { it.obj("invoice")["id"] == old })
    }

    @Test
    fun `TC-INV-038-03 filters, order and pages`() {
        val c = company()
        val t = today()
        val s2 = c.supplier(name = "Ferretería Ñandú, S.A.")
        val second = c.item(code = "AZUCAR", price = 0)
        val a = c.record(listOf(c.goods(11_200)), t.minusDays(3))
        val b =
            c.record(
                listOf("""{"kind":"INVENTARIO","productId":"$second","quantity":1000,"unitPrice":2240}"""),
                t.minusDays(1),
                supplier = s2,
            )
        val d = c.record(listOf(c.goods(3_360)), t.minusDays(1))
        val reader = c.historian()

        fun ids(vararg query: Pair<String, String>) =
            reader
                .get(history, *query)
                .andExpect(status().isOk)
                .items()
                .map { it.obj("invoice")["id"] }
        assertEquals(setOf(b), ids("supplierId" to s2.toString()).toSet())
        assertEquals(setOf(b), ids("productId" to second.toString()).toSet())
        assertEquals(setOf(b), ids("q" to "Azúcar").toSet(), "the item's name and code, ignoring case and accents")
        val number = TestTenants.query(c.tenant, "SELECT number FROM supplier_invoice WHERE id = ?::uuid", a).single()["number"] as String
        assertEquals(listOf(a), ids("q" to number.lowercase()))
        val all = ids()
        assertEquals(a, all.last())
        assertEquals(all.reversed(), ids("sort" to "invoiceDate"))
        val pages = (1..3).flatMap { ids("size" to "1", "page" to it.toString()) }
        assertEquals(all, pages, "no line repeated across pages")
        assertTrue(d in all)
    }

    @Test
    fun `TC-INV-038-04 invalid parameters`() {
        val c = company()
        val reader = c.historian()
        val t = today()
        listOf(
            arrayOf("from" to t.toString(), "to" to t.minusDays(1).toString()),
            arrayOf("from" to t.minusYears(3).minusDays(1).toString(), "to" to t.toString()),
            arrayOf("from" to "2026-13-01"),
            arrayOf("q" to "x".repeat(101)),
            arrayOf("foo" to "1"),
        ).forEach { reader.get(history, *it).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID")) }
        reader.get(history, "sort" to "total").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("SORT_FIELD_INVALID"))
        reader.get(history, "size" to "201").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("PAGE_SIZE_INVALID"))
    }

    @Test
    fun `TC-INV-038-05 permissions and tenants`() {
        val a = company()
        a.record(listOf(a.goods(11_200)), today())
        val b = company()
        a
            .client("product.read")
            .get(history)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("supplier_invoice.read"))
        a
            .client("supplier_invoice.read")
            .get(history)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("product.read"))
        assertTrue(
            b
                .historian()
                .get(history, "productId" to a.product.toString())
                .andExpect(status().isOk)
                .items()
                .isEmpty(),
        )
    }

    // ---- UC-INV-039 -------------------------------------------------------------------------------------------------------------

    private val bySupplier = "/api/v1/reports/purchases-by-supplier"

    @Test
    fun `TC-INV-039-02 the sums per supplier`() {
        val c = company()
        val t = today()
        val from = t.withDayOfMonth(1)
        val s1 = c.supplier
        val one = c.record(listOf(c.goods(11_200)), from)
        val two = c.record(listOf(c.expense(22_400)), from)
        c.record(listOf(c.goods(11_200)), from).also { c.void(it) }
        c.record(listOf(c.goods(11_200)), from.minusDays(1))
        // S2: one invoice billing its order above the order's price, waiting for the authorisation of its difference (BR-PUR-009).
        val s2 = c.supplier(name = "Espera, S.A.")
        val order = c.approvedOrder(listOf(orderLine(c.product, 1, price = 1000)), supplier = s2)
        c.accountant
            .post(
                "/api/v1/supplier-invoices",
                """{"supplierId":"$s2","dteType":"FACT","dteSeries":"A","dteNumber":"${Purchases.dte()}",""" +
                    """"invoiceDate":"$t","branchId":"${c.branch}","vatCredit":true,"purchaseOrderId":"$order",""" +
                    """"lines":[{"kind":"INVENTARIO","orderLineNo":1,"productId":"${c.product}","quantity":1000,"unitPrice":99000}]}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.status").value("PENDIENTE_AUTORIZACION"))
        // S3: renamed between its two invoices of the range; the later one copied the new name.
        val s3 = c.supplier(name = "Antes, S.A.")
        c.record(listOf(c.goods(5_600)), from, supplier = s3)
        c.owner("UPDATE supplier SET legal_name = 'Después, S.A.', version = version + 1 WHERE id = '$s3'")
        c.record(listOf(c.goods(1_120)), t, supplier = s3)

        val answer = c.reader.get(bySupplier).andExpect(status().isOk)
        val rows = answer.items()
        assertEquals(listOf(s1.toString(), s3.toString()), rows.map { it.obj("supplier")["id"] }, "total descending")
        assertEquals(2L, rows[0].long("invoiceCount"))
        val stored = listOf(one, two).map { c.stored(it) }
        assertEquals(stored.sumOf { it["total"] as Long }, rows[0].long("total"))
        assertEquals(stored.sumOf { it["vat_total"] as Long }, rows[0].long("vat"))
        assertEquals(rows[0].long("total") - rows[0].long("vat"), rows[0].long("base"))
        assertEquals(2L, answer.read<Number>("$.summary.supplierCount").toLong())
        assertEquals(rows.sumOf { it.long("total") }, answer.read<Number>("$.summary.total").toLong())
        assertEquals("Después, S.A.", rows[1].obj("supplier")["name"], "the name its latest invoice copied")
        assertEquals(2L, rows[1].long("invoiceCount"))
        assertEquals(from.toString(), answer.read<String>("$.from"))
    }

    @Test
    fun `TC-INV-039-03 pages and file`() {
        val c = company()
        val t = today()
        val s2 = c.supplier(name = "Beta, S.A.")
        val s3 = c.supplier(name = "Alfa, S.A.")
        c.record(listOf(c.goods(30_000)), t)
        c.record(listOf(c.goods(11_200)), t, supplier = s2)
        c.record(listOf(c.goods(11_200)), t, supplier = s3)
        val page2 = c.reader.get(bySupplier, "size" to "2", "page" to "2").andExpect(status().isOk)
        assertEquals(listOf(s2.toString()), page2.items().map { it.obj("supplier")["id"] }, "the tie by name: Alfa, then Beta")
        assertFalse(page2.read<Boolean>("$.page.hasNext"))
        val csv =
            c.reader
                .getWith(bySupplier, mapOf("Accept" to "text/csv"))
                .andExpect(status().isOk)
                .andReturn()
                .response
        val lines = String(csv.contentAsByteArray, Charsets.UTF_8).trim().split("\r\n")
        assertEquals(1 + 3 + 1, lines.size)
        assertTrue(lines.last().contains("Totales"))
        assertEquals(1, auditEvents(c.tenant, "report.export").size)
    }

    @Test
    fun `TC-INV-039-04 invalid parameters, permission and tenants`() {
        val a = company()
        a.record(listOf(a.goods(11_200)), today())
        val b = company()
        val t = today()
        listOf(
            arrayOf("from" to t.toString(), "to" to t.minusDays(1).toString()),
            arrayOf("from" to t.minusYears(3).minusDays(1).toString(), "to" to t.toString()),
            arrayOf("foo" to "1"),
        ).forEach {
            a.reader
                .get(bySupplier, *it)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
        }
        a.reader
            .get(bySupplier, "size" to "201")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("PAGE_SIZE_INVALID"))
        a.client("report.read").get(bySupplier).andExpect(status().isForbidden)
        assertTrue(
            b.reader
                .get(bySupplier)
                .andExpect(status().isOk)
                .items()
                .isEmpty(),
        )
    }
}
