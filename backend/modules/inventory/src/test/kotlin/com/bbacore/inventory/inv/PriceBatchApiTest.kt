package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** T-PRICE stage 2: a price batch's preview (UC-INV-041) and publication (UC-INV-042), its history filter (UC-INV-026), BR-INV-040. */
class PriceBatchApiTest : AbstractApiTest() {
    private val batches = "/api/v1/price-batches"
    private val preview = "/api/v1/price-batches/preview"
    private val history = "/api/v1/price-changes"
    private val number = Regex("^MP-[0-9]{4}-[0-9]{6}$")

    private fun company() = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }

    private fun base(price: Long) = """"priceTiers":[{"fromQuantity":0,"unitPrice":$price}]"""

    private fun node(
        c: InventoryCompany,
        code: String,
        parent: String? = null,
    ): String =
        signedIn(c.tenant, PRODUCT_READ, "item_class.create")
            .post(
                "/api/v1/item-classes",
                """{"code":"$code","name":"Nodo $code"${parent?.let { ""","parentId":"$it"""" } ?: ""}}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    private fun inClass(klass: String) = """"classId":"$klass""""

    private fun margin(
        product: String,
        version: Long,
        bp: Int = 2500,
    ) = """{"productId":"$product","version":$version,"method":"MARGIN","marginBp":$bp,"costSource":"AVERAGE"}"""

    private fun typed(
        product: String,
        version: Long,
        price: Long,
    ) = """{"productId":"$product","version":$version,"unitPrice":$price}"""

    private fun batch(
        branch: UUID?,
        vararg lines: String,
        reason: String = "Ajuste de márgenes",
        confirm: Boolean = false,
    ) = """{${branch?.let { """"branchId":"$it",""" } ?: ""}"reason":"$reason","confirmBelowCost":$confirm,"lines":[${lines.joinToString(
        ",",
    )}]}"""

    private fun count(
        tenant: UUID,
        sql: String,
    ): Long {
        var n = 0L
        TestTenants.asOwner(tenant) { connection ->
            connection.prepareStatement(sql).use { st -> st.executeQuery().use { rs -> rs.next().also { n = rs.getLong(1) } } }
        }
        return n
    }

    // ---- UC-INV-041 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-041-01 the preview of a margin and of typed prices, by node and by ids`() {
        val c = company()
        val klass = node(c, "AB")
        val family = node(c, "BEB", klass)
        val water = c.product("${base(1100)},${inClass(family)}", code = "B-1")
        val juice = c.product("${base(2000)},${inClass(klass)}", code = "B-2")
        val other = c.product(base(500), code = "Z-1")
        c.opening(water, c.b1, 10, 800)
        // By the class (its family's product included, the other left out), 25 % on the branch's average cost.
        val answer =
            c.admin
                .post(preview, """{"branchId":"${c.b1}","method":"MARGIN","marginBp":2500,"costSource":"AVERAGE","nodeId":"$klass"}""")
                .andExpect(status().isOk)
        assertEquals(listOf("B-1", "B-2"), answer.read<List<String>>("$.lines[*].product.code"))
        assertEquals(1195, answer.read<Int>("$.lines[0].proposedPrice"))
        assertEquals(1100, answer.read<Int>("$.lines[0].currentPrice"))
        assertEquals(0, answer.read<Int>("$.lines[0].version"))
        assertEquals(800, answer.read<Int>("$.lines[0].costBasis"))
        // net 1 067 (1 195 ÷ 1.12), gain 267, margin 2 502 bp: yellow on the default rule (20 % to 30 %).
        assertEquals(1067, answer.read<Int>("$.lines[0].netPrice"))
        assertEquals(267, answer.read<Int>("$.lines[0].gain"))
        assertEquals(2502, answer.read<Int>("$.lines[0].marginBp"))
        assertEquals("YELLOW", answer.read<String>("$.lines[0].light"))
        assertEquals(false, answer.read<Boolean>("$.lines[0].belowCost"))
        assertEquals("INV_MARGIN_COST_MISSING", answer.read<String>("$.lines[1].problem"))
        assertNull(answer.read<Any?>("$.lines[1].proposedPrice"))
        assertEquals(1, answer.read<Int>("$.problemCount"))
        // Typed prices by ids for the base list: the typed one proposed, the other at its current price, the product's version.
        val typedAnswer =
            c.admin
                .post(
                    preview,
                    """{"method":"TYPED","productIds":["$other","$water"],"prices":[{"productId":"$water","unitPrice":700}]}""",
                ).andExpect(status().isOk)
        assertNull(typedAnswer.read<Any?>("$.branch"))
        assertEquals(listOf("B-1", "Z-1"), typedAnswer.read<List<String>>("$.lines[*].product.code"))
        assertEquals(listOf(700, 500), typedAnswer.read<List<Int>>("$.lines[*].proposedPrice"))
        assertEquals(c.version(water).toInt(), typedAnswer.read<Int>("$.lines[0].version"))
        // 700 at 5 % off is 665, 594 net, below the cost of 800 at the branch the base applies to.
        assertEquals(true, typedAnswer.read<Boolean>("$.lines[0].belowCost"))
        assertEquals(1, typedAnswer.read<Int>("$.belowCostCount"))
        assertEquals("RED", typedAnswer.read<String>("$.lines[0].light"))
        // Nothing was written.
        assertEquals(0, count(c.tenant, "SELECT count(*) FROM price_batch"))
    }

    @Test
    fun `TC-INV-041-02 a preview's faults`() {
        val c = company()
        val p = c.product(base(1000))
        val faults =
            c.admin
                .post(preview, """{"method":"TYPED","marginBp":100,"productIds":["$p","$p"],"q":"x","otro":1}""")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("otro", "marginBp", "productIds[1]", "productIds"), faults.fieldNames().toSet())
        c.admin.post(preview, """{"method":"TYPED"}""").expectError(400, "VALIDATION_FAILED")
        c.admin
            .post(preview, """{"method":"MARGIN","marginBp":100,"costSource":"AVERAGE","productIds":["$p"],"prices":[]}""")
            .expectError(400, "VALIDATION_FAILED")
        val many = (1..501).joinToString(",") { "\"${UUID.randomUUID()}\"" }
        c.admin
            .post(preview, """{"method":"TYPED","productIds":[$many]}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        signedIn(c.tenant, PRODUCT_READ, SALE_PRICE_UPDATE)
            .post(preview, """{"method":"TYPED","productIds":["$p"]}""")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("stock_cost.read"))
        signedIn(c.tenant, PRODUCT_READ, STOCK_COST_READ)
            .post(preview, """{"method":"TYPED","productIds":["$p"]}""")
            .expectError(403, "AUTH_FORBIDDEN")
        c.admin
            .post(preview, """{"branchId":"${UUID.randomUUID()}","method":"TYPED","productIds":["$p"]}""")
            .expectError(404, "RESOURCE_NOT_FOUND")
        c.admin
            .post(preview, """{"method":"TYPED","nodeId":"${UUID.randomUUID()}"}""")
            .expectError(404, "RESOURCE_NOT_FOUND")
        // Another company's product is a line of its own with its problem.
        val other = company().product(base(1000))
        val answer = c.admin.post(preview, """{"method":"TYPED","productIds":["$p","$other"]}""").andExpect(status().isOk)
        assertEquals(listOf(null, "RESOURCE_NOT_FOUND"), answer.read<List<String?>>("$.lines[*].problem"))
    }

    // ---- UC-INV-042 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-042-01 a branch batch numbered, all its rows in the history, a replay`() {
        val c = company()
        val water = c.product(base(1100), code = "B-1")
        val juice = c.product(base(2000), code = "B-2")
        c.opening(water, c.b1, 10, 800)
        c.admin.put("/api/v1/products/$juice/branch-prices/${c.b1}", """{"unitPrice":2100,"reason":"Precio de zona"}""", "\"0\"")
        val headers = key()
        val body = batch(c.b1, margin(water, 0), typed(juice, 1, 2300))
        val published =
            c.admin
                .post(batches, body, headers)
                .andExpect(status().isCreated)
        val mp = published.read<String>("$.number")
        assertTrue(number.matches(mp), mp)
        assertTrue(mp.endsWith("-000001"), mp)
        published.andExpect(header().string("Location", "/api/v1/price-changes?batchNumber=$mp"))
        assertEquals(2, published.read<Int>("$.lineCount"))
        assertEquals(listOf(1195, 2300), published.read<List<Int>>("$.lines[*].after"))
        assertEquals(listOf(null, 2100), published.read<List<Int?>>("$.lines[*].before"))
        assertEquals(listOf(1, 2), published.read<List<Int>>("$.lines[*].version"))
        assertEquals(listOf("MARGIN", "TYPED"), published.read<List<String>>("$.lines[*].method"))
        // The history: one row per line, named by the batch, with its reason; the filter by number.
        val rows = c.admin.get(history, "batchNumber" to mp)
        assertEquals(2, rows.read<List<Any>>("$.items").size)
        assertEquals(listOf(mp, mp), rows.read<List<String>>("$.items[*].batchNumber"))
        assertEquals(setOf("Ajuste de márgenes"), rows.read<List<String>>("$.items[*].reason").toSet())
        assertEquals(
            1,
            c.admin.get(history, "productId" to juice, "branchId" to c.b1.toString()).let {
                it.read<List<String?>>("$.items[*].batchNumber").count { n -> n == mp }
            },
        )
        val list = c.admin.get("/api/v1/sale-prices", "branchId" to c.b1.toString())
        assertEquals(listOf(1195, 2300), list.read<List<Int>>("$.items[*].listPrice"))
        val event = auditEvents(c.tenant, "price_batch.publish").single()
        assertTrue(event.after!!.contains(mp) && event.after!!.contains("B-2"), event.after)
        // A replay answers the same batch and writes nothing; the next batch takes the next number.
        val again = c.admin.post(batches, body, headers).andExpect(status().isCreated)
        assertEquals(mp, again.read<String>("$.number"))
        assertEquals(1, count(c.tenant, "SELECT count(*) FROM price_batch"))
        val next = c.admin.post(batches, batch(c.b1, typed(water, 1, 1300)), key()).andExpect(status().isCreated)
        assertTrue(next.read<String>("$.number").endsWith("-000002"))
    }

    @Test
    fun `TC-INV-042-02 a base batch replaces the base price and keeps the tiers above it`() {
        val c = company()
        val p = c.product(""""priceTiers":[{"fromQuantity":0,"unitPrice":1500},{"fromQuantity":12000,"unitPrice":1300}]""")
        c.opening(p, c.b2, 10, 800)
        val version = c.version(p).toLong()
        val published = c.admin.post(batches, batch(null, margin(p, version, 3000)), key()).andExpect(status().isCreated)
        assertNull(published.read<Any?>("$.branch"))
        // ceil(800 × 11 200 / 7 000) = 1 280.
        assertEquals(1280, published.read<Int>("$.lines[0].after"))
        assertEquals(version + 1, published.read<Int>("$.lines[0].version").toLong())
        val tiers = c.admin.get("/api/v1/products/$p").read<List<Map<String, Any>>>("$.priceTiers")
        assertEquals(listOf(1280, 1300), tiers.map { (it["unitPrice"] as Number).toInt() })
        val row = c.admin.get(history, "productId" to p, "branchId" to "BASE")
        assertEquals(published.read<String>("$.number"), row.read<String>("$.items[0].batchNumber"))
        assertEquals(800, row.read<Int>("$.items[0].costBasis"))
    }

    @Test
    fun `TC-INV-042-03 a refused line refuses the batch, below cost needs one confirmation`() {
        val c = company()
        val water = c.product(base(1100), code = "B-1")
        val juice = c.product(base(2000), code = "B-2")
        val inactive = c.product(base(900), code = "B-3")
        c.admin.patch("/api/v1/products/$inactive", """{"active":false}""", "\"${c.version(inactive)}\"").andExpect(status().isOk)
        c.opening(water, c.b1, 10, 800)
        // A stale version on the second line: nothing written, no number taken.
        c.admin
            .post(batches, batch(c.b1, typed(water, 0, 1200), typed(juice, 3, 2200)), key())
            .expectError(422, "INV_PRICE_BATCH_LINE_REFUSED")
            .andExpect(jsonPath("$.params.line").value(1))
            .andExpect(jsonPath("$.params.productId").value(juice))
            .andExpect(jsonPath("$.params.reason").value("VERSION_CONFLICT"))
            .andExpect(jsonPath("$.params.reasonParams.current").value(0))
        c.admin
            .post(batches, batch(c.b1, margin(juice, 0)), key())
            .expectError(422, "INV_PRICE_BATCH_LINE_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("INV_MARGIN_COST_MISSING"))
        c.admin
            .post(batches, batch(c.b1, typed(inactive, 0, 1000)), key())
            .expectError(422, "INV_PRICE_BATCH_LINE_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("INV_PRODUCT_NOT_FOR_SALE"))
        c.admin
            .post(batches, batch(c.b1, typed(UUID.randomUUID().toString(), 0, 1000)), key())
            .expectError(422, "INV_PRICE_BATCH_LINE_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("RESOURCE_NOT_FOUND"))
        assertEquals(0, count(c.tenant, "SELECT count(*) FROM price_batch"))
        assertEquals(0, count(c.tenant, "SELECT count(*) FROM number_sequence WHERE type = 'MP'"))
        // Below cost: refused with its lines, then published with one confirmation and marked.
        c.admin
            .post(batches, batch(c.b1, typed(juice, 0, 2200), typed(water, 0, 700)), key())
            .expectError(409, "INV_PRICE_BELOW_COST")
            .andExpect(jsonPath("$.params.lines[0].line").value(1))
            .andExpect(jsonPath("$.params.lines[0].productId").value(water))
            .andExpect(jsonPath("$.params.lines[0].branches[0].averageCost").value(800))
        val confirmed =
            c.admin
                .post(batches, batch(c.b1, typed(juice, 0, 2200), typed(water, 0, 700), confirm = true), key())
                .andExpect(status().isCreated)
        assertEquals(1, confirmed.read<Int>("$.belowCostCount"))
        assertEquals(listOf(false, true), confirmed.read<List<Boolean>>("$.lines[*].belowCost"))
        // Every line at its price already: nothing to publish.
        c.admin
            .post(batches, batch(c.b1, typed(juice, 1, 2200)), key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("lines"))
        // A line at its price among others is left out of the batch.
        val partial = c.admin.post(batches, batch(c.b1, typed(juice, 1, 2200), typed(water, 1, 1250)), key()).andExpect(status().isCreated)
        assertEquals(1, partial.read<Int>("$.lineCount"))
    }

    @Test
    fun `TC-INV-042-04 a batch's faults`() {
        val c = company()
        val p = c.product(base(1000))
        val faults =
            c.admin
                .post(
                    batches,
                    """{"reason":"abc","lines":[{"productId":"$p","version":0,"method":"MARGIN","unitPrice":5,"marginBp":10000},""" +
                        """{"productId":"$p","version":-1,"unitPrice":0,"costSource":"AVERAGE"}]}""",
                    key(),
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(
            setOf(
                "reason",
                "lines[0].unitPrice",
                "lines[0].marginBp",
                "lines[0].costSource",
                "lines[1].version",
                "lines[1].unitPrice",
                "lines[1].costSource",
                "lines[1].productId",
            ),
            faults.fieldNames().toSet(),
        )
        c.admin.post(batches, """{"reason":"Ajuste","lines":[]}""", key()).expectError(400, "VALIDATION_FAILED")
        c.admin.post(batches, batch(null, typed(p, 1, 1200))).expectError(400, "VALIDATION_FAILED")
        signedIn(c.tenant, PRODUCT_READ, SALE_PRICE_UPDATE)
            .post(batches, batch(null, typed(p, 1, 1200)), key())
            .expectError(403, "AUTH_FORBIDDEN")
        c.admin.post(batches, batch(UUID.randomUUID(), typed(p, 0, 1200)), key()).expectError(404, "RESOURCE_NOT_FOUND")
        TestDimensions.setActive(c.tenant, "branch", c.b3, false)
        c.admin
            .post(batches, batch(c.b3, typed(p, 0, 1200)), key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_INACTIVE"))
        c.admin.get(history, "batchNumber" to "MP-26-1").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-INV-042-05 tenant isolation`() {
        val a = company()
        val b = company()
        val p = a.product(base(1000))
        val mp =
            a.admin
                .post(
                    batches,
                    batch(null, typed(p, a.version(p).toLong(), 1200)),
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.number")
        b.admin
            .post(batches, batch(null, typed(p, 1, 1300)), key())
            .expectError(422, "INV_PRICE_BATCH_LINE_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("RESOURCE_NOT_FOUND"))
        assertEquals(
            0,
            b.admin
                .get(history, "batchNumber" to mp)
                .read<List<Any>>("$.items")
                .size,
        )
        // Each company numbers its own batches.
        val q = b.product(base(1000))
        val own = b.admin.post(batches, batch(null, typed(q, b.version(q).toLong(), 1200)), key()).andExpect(status().isCreated)
        assertEquals(mp, own.read<String>("$.number"))
    }

    @Test
    fun `TC-INV-042-06 the database proves a batch's rows`() {
        val c = company()
        val p = c.product(base(1000))
        val mp =
            c.admin
                .post(batches, batch(c.b1, typed(p, 0, 1200)), key())
                .andExpect(status().isCreated)
                .read<String>("$.number")
        val user = UUID.randomUUID()
        listOf("UPDATE price_batch SET reason = 'Otra razón'", "DELETE FROM price_batch").forEach { sql ->
            assertThrows<Exception>(sql) {
                TestTenants.asOwner(c.tenant) { connection -> connection.prepareStatement(sql).use { it.executeUpdate() } }
            }
        }

        fun row(
            batch: String,
            reason: String = "Ajuste de márgenes",
            by: UUID = user,
        ) = "INSERT INTO product_price_change (id, tenant_id, product_id, branch_id, before_prices, after_prices, reason, below_cost, " +
            "changed_by, changed_at, method, batch_id) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$p', '${c.b1}', '[]', '[]', " +
            "'$reason', false, '$by', now(), 'TYPED', $batch)"

        fun newBatch(
            id: UUID,
            lines: Int,
        ) = "INSERT INTO price_batch (id, tenant_id, number, branch_id, reason, line_count, below_cost_count, created_by, created_at) " +
            "VALUES ('$id', '${c.tenant}', 'MP-2026-900001', '${c.b1}', 'Ajuste de márgenes', $lines, 0, '$user', now())"
        // A row into the batch of an earlier transaction.
        assertBatchGuard { asApp(c.tenant, row("(SELECT id FROM price_batch WHERE number = '$mp')")) }
        // A batch whose count, or a row's reason, does not match its rows; then one that does.
        val id = UUID.randomUUID()
        assertBatchGuard { asApp(c.tenant, newBatch(id, 2), row("'$id'")) }
        assertBatchGuard { asApp(c.tenant, newBatch(id, 1), row("'$id'", reason = "Otra razón")) }
        assertBatchGuard { asApp(c.tenant, newBatch(id, 1), row("'$id'", by = UUID.randomUUID())) }
        asApp(c.tenant, newBatch(id, 1), row("'$id'"))
    }

    @Test
    fun `TC-INV-042-07 a batch of 500 lines in one transaction`() {
        val c = company()
        val user = UUID.randomUUID()
        // 500 goods of the company with stock at the branch, written as the owner (the seeds' way): a creation's history is not
        // needed for the owner's tiers.
        TestTenants.asOwner(c.tenant) { connection ->
            connection.createStatement().use {
                it.execute(
                    "INSERT INTO product (tenant_id, code, name, kind, unit) SELECT '${c.tenant}', 'V-' || lpad(g::text, 4, '0'), " +
                        "'Volumen ' || g, 'PRODUCTO', 'unidad' FROM generate_series(1, 500) g",
                )
                it.execute(
                    "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) SELECT tenant_id, id, 0, 1500 " +
                        "FROM product WHERE tenant_id = '${c.tenant}' AND code LIKE 'V-%'",
                )
                it.execute(
                    "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
                        "SELECT tenant_id, id, '${c.b1}', DATE '2026-01-02', 'APERTURA', 10000, 8000 FROM product " +
                        "WHERE tenant_id = '${c.tenant}' AND code LIKE 'V-%'",
                )
            }
        }
        val ids = mutableListOf<String>()
        TestTenants.asOwner(c.tenant) { connection ->
            connection.prepareStatement("SELECT id FROM product WHERE code LIKE 'V-%' ORDER BY code").use { st ->
                st.executeQuery().use { rs -> while (rs.next()) ids += rs.getString(1) }
            }
        }
        assertEquals(500, ids.size)
        val previewStarted = System.nanoTime()
        val proposal =
            c.admin
                .post(preview, """{"branchId":"${c.b1}","method":"MARGIN","marginBp":2500,"costSource":"AVERAGE","q":"V-"}""")
                .andExpect(status().isOk)
        val previewMs = (System.nanoTime() - previewStarted) / 1_000_000
        assertEquals(500, proposal.read<Int>("$.lineCount"))
        val body = batch(c.b1, *ids.map { margin(it, 0) }.toTypedArray())
        val started = System.nanoTime()
        val published = c.admin.post(batches, body, key()).andExpect(status().isCreated)
        val publishMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(500, published.read<Int>("$.lineCount"))
        assertEquals(500, count(c.tenant, "SELECT count(*) FROM product_price_change WHERE batch_id IS NOT NULL"))
        // A 501st product makes the selection too long.
        TestTenants.asOwner(c.tenant) { connection ->
            connection.createStatement().use {
                it.execute(
                    "INSERT INTO product (tenant_id, code, name, kind, unit) VALUES ('${c.tenant}', 'V-0501', 'Volumen 501', 'PRODUCTO', 'unidad')",
                )
                it.execute(
                    "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) SELECT tenant_id, id, 0, 1500 " +
                        "FROM product WHERE tenant_id = '${c.tenant}' AND code = 'V-0501'",
                )
            }
        }
        c.admin
            .post(preview, """{"branchId":"${c.b1}","method":"TYPED","q":"V-"}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("q"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        // The measure the user asked for (answer 4 (a)): printed for the report; bounded loosely so a slow machine still passes.
        println("TC-INV-042-07: preview of 500 lines $previewMs ms, publish of 500 lines $publishMs ms (user $user)")
        assertTrue(publishMs < 30_000, "publish took $publishMs ms")
    }

    @Test
    fun `TC-INV-026-04 the history by batch number`() {
        val c = company()
        val p = c.product(base(1000))
        val q = c.product(base(2000))
        c.admin.put("/api/v1/products/$q/branch-prices/${c.b1}", """{"unitPrice":2100,"reason":"Precio de zona"}""", "\"0\"")
        val mp =
            c.admin
                .post(batches, batch(c.b1, typed(p, 0, 1200)), key())
                .andExpect(status().isCreated)
                .read<String>("$.number")
        val rows = c.admin.get(history, "batchNumber" to mp)
        assertEquals(listOf(p), rows.read<List<String>>("$.items[*].product.id"))
        val single = c.admin.get(history, "productId" to q, "branchId" to c.b1.toString())
        assertNull(single.read<Any?>("$.items[0].batchNumber"))
        assertEquals(
            0,
            c.admin
                .get(history, "batchNumber" to "MP-2026-999999")
                .read<List<Any>>("$.items")
                .size,
        )
    }

    /** [block] is refused by the batch's guards (BR-INV-040), not by another check. */
    private fun assertBatchGuard(block: () -> Unit) {
        val refused = assertThrows<Exception> { block() }
        assertTrue(generateSequence<Throwable>(refused) { it.cause }.any { "BR-INV-040" in (it.message ?: "") }, refused.message)
    }

    /** [sql] in one transaction as the application role with [tenant] bound, committed: the deferred checks run. */
    private fun asApp(
        tenant: UUID,
        vararg sql: String,
    ) {
        PostgresTestContainer.appConnection().use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, tenant.toString())
                it.execute()
            }
            try {
                connection.createStatement().use { st -> sql.forEach { st.execute(it) } }
                connection.commit()
            } catch (failure: Exception) {
                connection.rollback()
                throw failure
            }
        }
    }
}
