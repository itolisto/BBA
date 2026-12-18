package com.bbacore.purchasing.pur

import com.bbacore.purchasing.pay.Codes
import com.bbacore.purchasing.pay.FIXED_ASSET
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-PUR-001..005: purchase orders, their drafts and their submission (BR-PUR-001..003, 006, 007; ADR-0017, amendment 2). */
class PurchaseOrderApiTest : AbstractApiTest() {
    private fun company() = PurchasingCompany(clock) { tenant, permissions -> signedIn(tenant, *permissions) }

    // ---- UC-PUR-001 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-001-02 body and default order`() {
        val c = company()
        val yesterday = c.today().minusDays(1)
        val old = c.draft(orderDate = yesterday)
        val second = c.draft()
        val third = c.draft()
        val list = c.reader.get(PATH).andExpect(status().isOk)
        assertEquals(listOf(third, second, old), list.read<List<String>>("$.items[*].id"))
        assertFalse(list.read<Boolean>("$.page.hasNext"))
        assertNull(list.read<Map<String, Any?>>("$.page")["total"], "no total")
        val item = "$.items[0]"
        assertEquals("BORRADOR", list.read<String>("$item.status"))
        assertEquals(c.today().toString(), list.read<String>("$item.orderDate"))
        assertEquals(c.supplier.toString(), list.read<String>("$item.supplier.id"))
        assertEquals("ACTIVO", list.read<String>("$item.supplier.status"))
        assertNotNull(list.read<String>("$item.supplier.nit"))
        assertEquals("0101", list.read<String>("$item.branch.code"))
        assertTrue(list.read<Boolean>("$item.branch.active"))
        assertNull(list.read<Any?>("$item.costCenter"))
        assertEquals("COT-1", list.read<String>("$item.quoteReference"))
        assertEquals("GTQ", list.read<String>("$item.currency"))
        assertEquals(10_000, list.read<Number>("$item.total").toLong())
        assertEquals(1, list.read<Int>("$item.lineCount"))
        assertEquals(1, list.read<Int>("$item.approvalLevel"))
        assertEquals(c.idOf(c.buyer).toString(), list.read<String>("$item.creator.id"))
        assertNotNull(list.read<String>("$item.creator.name"))
        assertNull(list.read<Any?>("$item.round"))
        assertNull(list.read<Any?>("$item.cancelReason"))
        assertNull(list.read<Any?>("$item.cancelledBy"))
        assertEquals(1, list.read<Int>("$item.version"))
        val keys = list.read<Map<String, Any?>>(item).keys
        assertTrue(keys.containsAll(listOf("requiredDate", "notes", "cancelledAt", "createdAt", "createdBy", "updatedAt", "updatedBy")))
        val numbers = list.read<List<String>>("$.items[*].number")
        assertTrue(numbers[0] > numbers[1], "the same date: number descending")
    }

    @Test
    fun `TC-PUR-001-03 sort and invalid sort`() {
        val c = company()
        val a = c.draft(30_000)
        val b = c.draft(10_000)
        val d = c.draft(20_000)
        val e = c.draft(20_000)
        assertEquals(
            listOf(b) + listOf(d, e).sorted() + a,
            c.reader.get(PATH, "sort" to "total").read<List<String>>("$.items[*].id"),
        )
        assertEquals(listOf(e, d, b, a), c.reader.get(PATH, "sort" to "-number").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(a, b, d, e), c.reader.get(PATH, "sort" to "orderDate").read<List<String>>("$.items[*].id"))
        val refused = c.reader.get(PATH, "sort" to "supplier").expectError(400, "SORT_FIELD_INVALID")
        assertEquals(listOf("number", "orderDate", "total"), refused.read<List<String>>("$.params.allowed"))
    }

    @Test
    fun `TC-PUR-001-04 filters`() {
        val c = company()
        val other = c.supplier()
        val draft = c.draft()
        val pending = c.pending()
        val authorising = c.reviewed()
        val approved = c.approved()
        val otherSupplier =
            c.create(c.body(supplier = other, branch = c.b2, orderDate = c.today().minusDays(2))).read<String>("$.id")

        fun ids(vararg q: Pair<String, String>) =
            c.reader
                .get(PATH, *q)
                .read<List<String>>("$.items[*].id")
                .toSet()
        assertEquals(
            setOf(pending, authorising),
            ids("status" to "PENDIENTE_REVISION", "status" to "PENDIENTE_AUTORIZACION"),
        )
        assertEquals(setOf(otherSupplier), ids("supplierId" to other.toString()))
        assertEquals(setOf(otherSupplier), ids("branchId" to c.b2.toString()))
        assertEquals(
            setOf(otherSupplier),
            ids("from" to c.today().minusDays(3).toString(), "to" to c.today().minusDays(1).toString()),
        )
        assertEquals(setOf(draft, pending, authorising, approved), ids("from" to c.today().toString()))
        val number = c.admin.get("$PATH/$pending").read<String>("$.number")
        assertEquals(setOf(pending), ids("q" to number.takeLast(6).lowercase()))
        assertEquals(setOf(pending), ids("q" to number.lowercase()))
        val one = c.reader.get(PATH, "size" to "1")
        assertEquals(1, one.read<List<Any>>("$.items").size)
        assertTrue(one.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-PUR-001-05 invalid parameters`() {
        val c = company()
        listOf(
            "status" to "ANULADA",
            "supplierId" to "abc",
            "branchId" to "abc",
            "from" to "2026-13-01",
            "q" to "x".repeat(51),
            "foo" to "1",
        ).forEach { (name, value) ->
            val refused = c.reader.get(PATH, name to value).expectError(400, "QUERY_PARAM_INVALID")
            assertEquals(name, refused.read<String>("$.params.param"))
        }
        c.reader
            .get(PATH, "from" to "2026-02-01", "to" to "2026-01-01")
            .expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get(PATH, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-PUR-001-06 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val aNumber = a.admin.get("$PATH/${a.draft()}").read<String>("$.number")
        val bOrder = b.draft()
        assertEquals(listOf(bOrder), b.reader.get(PATH).read<List<String>>("$.items[*].id"))
        assertEquals(
            0,
            b.reader
                .get(PATH, "supplierId" to a.supplier.toString())
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(listOf(bOrder), b.reader.get(PATH, "q" to aNumber).read<List<String>>("$.items[*].id"), "B's own number only")
        signedIn(a.tenant, "supplier.read")
            .get(PATH)
            .expectError(403, "AUTH_FORBIDDEN")
            .read<String>("$.params.permission")
            .let { assertEquals(READ, it) }
    }

    /** R3 (BR-PUR-001 as revised 2026-12-07): the trays list the orders by the step they wait for, from the round's own count. */
    @Test
    fun `TC-PUR-001-07 the trays by the step awaited`() {
        val c = company()
        val one = c.pending(500_000)
        val two = c.pending(2_500_000)
        val three = c.pending(2_500_001)
        val validated = c.reviewed(2_500_001)
        c.draft()
        c.approved()
        company().pending(1_000_000)

        fun ids(vararg q: Pair<String, String>) =
            c.reader
                .get(PATH, *q)
                .read<List<String>>("$.items[*].id")
                .toSet()
        assertEquals(setOf(one, three), ids("awaiting" to "REVIEW"))
        assertEquals(setOf(two, validated), ids("awaiting" to "AUTHORIZATION"))
        assertEquals(setOf(two), ids("awaiting" to "AUTHORIZATION", "status" to "PENDIENTE_REVISION"))
        c.approve(two).andExpect(status().isOk)
        assertEquals(setOf(validated), ids("awaiting" to "AUTHORIZATION"))
        c.reader.get(PATH, "awaiting" to "APPROVE").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get(PATH, "awaiting" to "REVIEW", "awaiting" to "AUTHORIZATION").expectError(400, "QUERY_PARAM_INVALID")
    }

    // ---- UC-PUR-002 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-002-02 body with lines and rounds`() {
        val c = company()
        val id =
            c
                .create(c.body(listOf(c.inventory(c.p1, 12_000, 45_000), c.expense(150_000, "Fumigación"))))
                .read<String>("$.id")
        c.submit(id).andExpect(status().isOk)
        // R3: a level-2 order (Q6,900.00) is approved in one step, by the authorisation.
        c.approve(id).andExpect(status().isOk)
        val answer =
            c.reader
                .get("$PATH/$id")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"3\""))
        assertEquals(listOf(1, 2), answer.read<List<Int>>("$.lines[*].lineNo"))
        assertEquals(listOf(540_000L, 150_000L), answer.read<List<Number>>("$.lines[*].amount").map { it.toLong() })
        assertEquals(c.p1.toString(), answer.read<String>("$.lines[0].product.id"))
        assertNull(answer.read<Any?>("$.lines[1].product"))
        assertEquals(1, answer.read<List<Any>>("$.rounds").size)
        assertEquals("APPROVED", answer.read<String>("$.rounds[0].status"))
        assertEquals(1, answer.read<Int>("$.rounds[0].stepCount"))
        assertEquals(listOf("SUBMIT", "APPROVE"), answer.read<List<String>>("$.rounds[0].steps[*].kind"))
        assertTrue(answer.read<List<String?>>("$.rounds[0].steps[*].actor.name").all { it != null })
        assertEquals(c.idOf(c.manager).toString(), answer.read<String>("$.round.closedBy"))
        assertNull(answer.read<String?>("$.round.validatedBy"))
        assertEquals(c.idOf(c.buyer).toString(), answer.read<String>("$.round.submittedBy"))
    }

    @Test
    fun `TC-PUR-002-03 not found and tenant isolation, TC-PUR-002-04 no permission`() {
        val a = company()
        val b = company()
        val id = a.draft()
        b.reader.get("$PATH/$id").expectError(404, "RESOURCE_NOT_FOUND")
        b.reader.get("$PATH/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        b.reader.get("$PATH/abc").expectError(404, "RESOURCE_NOT_FOUND")
        val refused = signedIn(a.tenant, "supplier.read").get("$PATH/$id").expectError(403, "AUTH_FORBIDDEN")
        assertEquals(READ, refused.read<String>("$.params.permission"))
    }

    // ---- UC-PUR-003 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-003-02 created, amounts and level`() {
        val c = company()
        val created =
            c
                .create(
                    c.body(
                        listOf(c.inventory(c.p1, 12_000, 45_000), c.expense(150_000, "Servicio de fumigación de bodega")),
                        requiredDate = c.today().plusDays(7),
                        extra = """"notes":"Entrega en bodega central."""",
                    ),
                ).andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
        val id = created.read<String>("$.id")
        assertEquals("$PATH/$id", created.andReturn().response.getHeader("Location"))
        assertEquals("OC-${c.today().year}-000001", created.read<String>("$.number"))
        assertEquals("BORRADOR", created.read<String>("$.status"))
        assertEquals(listOf(540_000L, 150_000L), created.read<List<Number>>("$.lines[*].amount").map { it.toLong() })
        assertEquals(690_000, created.read<Number>("$.total").toLong())
        assertEquals(2, created.read<Int>("$.approvalLevel"))
        assertEquals(2, created.read<Int>("$.lineCount"))
        assertNull(created.read<Any?>("$.round"))
        assertEquals(emptyList<Any>(), created.read<List<Any>>("$.rounds"))
        assertEquals("Entrega en bodega central.", created.read<String>("$.notes"))
        assertEquals(0, c.rounds(id))
    }

    @Test
    fun `TC-PUR-003-03 rounding and level limits`() {
        val c = company()
        val half =
            c
                .create(
                    c.body(
                        listOf(
                            """{"kind":"GASTO","description":"x","accountId":"${c.chart.getValue(
                                Codes.EXPENSE,
                            )}","quantity":1500,"unitPrice":333}""",
                        ),
                    ),
                ).andExpect(status().isCreated)
        assertEquals(500, half.read<Number>("$.lines[0].amount").toLong())
        val zero =
            c
                .create(
                    c.body(listOf("""{"kind":"GASTO","description":"x","quantity":1,"unitPrice":1}""")),
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("lines[0]" to "OUT_OF_RANGE"), zero.fieldErrors())
        assertEquals(
            listOf(1, 2, 2, 3),
            listOf(500_000L, 500_001L, 2_500_000L, 2_500_001L).map { total ->
                c.create(c.body(listOf(c.expense(total)))).andExpect(status().isCreated).read<Int>("$.approvalLevel")
            },
        )
    }

    @Test
    fun `TC-PUR-002-06 TC-PUR-003-13 the order's business line, its lines' accounts and cells`() {
        val c = company()
        val line = TestDimensions.businessLine(c.tenant, "21")
        val itemLine = TestDimensions.businessLine(c.tenant, "22")
        // p1 names its inventory account and its own business line; p2 names none (no system role either): BR-PUR-027, A1.
        c.owner(
            "UPDATE product SET inventory_account_id = '${c.chart.getValue("113020101")}', business_line_id = '$itemLine', " +
                "version = version + 1 WHERE id = '${c.p1}'",
        )
        val created =
            c
                .create(
                    c.body(
                        listOf(
                            c.inventory(c.p1, 12_000, 1000),
                            c.inventory(c.p2, 1000, 1000),
                            c.expense(15_000),
                            c.expense(5_000, account = Codes.OTHER_EXPENSE),
                        ),
                        extra = """"businessLineId":"$line","costCenterId":"${c.cc}"""",
                    ),
                ).andExpect(status().isCreated)
        val id = created.read<String>("$.id")
        assertEquals("21", created.read<String>("$.businessLine.code"))
        assertTrue(created.read<Boolean>("$.businessLine.active"))
        // Each line's cell: the item's account and line else the order's; a GASTO line's account and the order's line; the cost
        // centre always the order's.
        val answer = c.reader.get("$PATH/$id").andExpect(status().isOk)
        assertEquals(
            listOf(
                null,
                null,
                Codes.EXPENSE,
                Codes.OTHER_EXPENSE,
            ),
            answer.read<List<Map<String, Any?>?>>("$.lines[*].account").map {
                it?.get("code")
            },
        )
        assertEquals(
            listOf("113020101", null, Codes.EXPENSE, Codes.OTHER_EXPENSE),
            answer.read<List<Map<String, Any?>?>>("$.lines[*].cell.account").map { it?.get("code") },
        )
        assertEquals(listOf("22", "21", "21", "21"), answer.read<List<String?>>("$.lines[*].cell.businessLine.code"))
        assertEquals(List(4) { "11" }, answer.read<List<String?>>("$.lines[*].cell.costCenter.code"))
        assertEquals("21", c.reader.get(PATH).read<String>("$.items[0].businessLine.code"))
        // An order with no business line and no cost centre: "Sin asignar" is null (BR-DIM-002).
        val bare = c.create(c.body(listOf(c.expense(100)))).andExpect(status().isCreated).read<String>("$.id")
        val cell = c.reader.get("$PATH/$bare").read<Map<String, Any?>>("$.lines[0].cell")
        assertNull(cell["costCenter"])
        assertNull(cell["businessLine"])
        assertNull(c.reader.get("$PATH/$bare").read<Any?>("$.businessLine"))
        assertTrue(
            checkNotNull(
                auditEvents(c.tenant, "purchase_order.create")
                    .first {
                        it.entityId.toString() == id
                    }.after,
            ).contains("businessLineId"),
        )
        // The database: an inventory line names no account.
        assertEquals(
            "23514",
            c.ownerState(
                "INSERT INTO purchase_order_line (tenant_id, order_id, line_no, kind, product_id, quantity, unit_price, account_id) " +
                    "VALUES ('${c.tenant}', '$bare', 2, 'INVENTARIO', '${c.p1}', 1000, 100, '${c.chart.getValue(Codes.EXPENSE)}')",
            ),
        )
    }

    @Test
    fun `TC-PUR-003-14 a line's account and the business line are checked`() {
        val c = company()
        c.assetClass()
        val expenseId = c.chart.getValue(Codes.EXPENSE)
        val inventory = """{"kind":"INVENTARIO","productId":"${c.p1}","accountId":"$expenseId","quantity":1000,"unitPrice":100}"""

        fun refused(
            code: String,
            vararg lines: String,
        ) = c.create(c.body(lines.toList())).expectError(422, code)
        // E7: a GASTO or ACTIVO_FIJO line without its account; the first such line.
        val required = refused("PUR_LINE_ACCOUNT_REQUIRED", c.expense(100), c.expense(100, account = null), c.expense(100, account = null))
        assertEquals(2, required.read<Int>("$.params.lineNo"))
        // E8: an account on an inventory line; an account the invoice would refuse; one no asset class names.
        val inventoryAccount = refused("PUR_LINE_ACCOUNT_NOT_ALLOWED", c.expense(100), inventory)
        assertEquals(
            listOf(2, "NOT_FOR_INVENTORY"),
            listOf(inventoryAccount.read<Int>("$.params.lineNo"), inventoryAccount.read<String>("$.params.reason")),
        )
        val group = refused("PUR_LINE_ACCOUNT_NOT_ALLOWED", c.expense(100, account = Codes.GROUP))
        assertEquals("EXPENSE_ACCOUNT", group.read<String>("$.params.reason"))
        val notAsset = refused("PUR_LINE_ACCOUNT_NOT_ALLOWED", c.asset(account = Codes.EXPENSE))
        assertEquals("ASSET_ACCOUNT", notAsset.read<String>("$.params.reason"))
        assertEquals(1, notAsset.read<Int>("$.params.lineNo"))
        // E3: an account that does not exist or is another company's, a business line that does not exist or is inactive.
        val foreign = company().chart.getValue(Codes.EXPENSE)
        listOf(UUID.randomUUID(), foreign).forEach { id ->
            val body = c.body(listOf("""{"kind":"GASTO","description":"x","accountId":"$id","quantity":1000,"unitPrice":100}"""))
            assertEquals(
                listOf("lines[0].accountId" to "REFERENCE_NOT_FOUND"),
                c.create(body).expectError(400, "VALIDATION_FAILED").fieldErrors(),
            )
        }
        val inactive = TestDimensions.businessLine(c.tenant, "99", active = false)
        assertEquals(
            listOf("businessLineId" to "REFERENCE_INACTIVE"),
            c.create(c.body(extra = """"businessLineId":"$inactive"""")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            listOf("businessLineId" to "REFERENCE_NOT_FOUND"),
            c.create(c.body(extra = """"businessLineId":"${UUID.randomUUID()}"""")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertNull(c.lastNumber(), "no number taken")
        // Accepted: an asset account of an active class, an expense account.
        c.create(c.body(listOf(c.asset(account = FIXED_ASSET), c.expense(100)))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PUR-003-04 audit event`() {
        val c = company()
        val id = c.draft(700_000)
        val event = auditEvents(c.tenant, "purchase_order.create").single()
        assertEquals(UUID.fromString(id), event.entityId)
        assertEquals("purchase_order", event.entityType)
        val after = checkNotNull(event.after)
        listOf("\"number\"", "\"supplier\"", "\"branch\"", "\"total\": 700000", "\"approvalLevel\": 2", "\"lineCount\": 1").forEach {
            assertTrue(after.contains(it), "$it in $after")
        }
        assertFalse(after.contains("lines"))
    }

    @Test
    fun `TC-PUR-003-12 an asset line in whole units`() {
        val c = company()

        fun asset(quantity: Long) = """{"kind":"ACTIVO_FIJO","description":"Laptop","quantity":$quantity,"unitPrice":100}"""

        fun refused(body: String) = c.create(body).expectError(400, "VALIDATION_FAILED").fieldErrors()
        // BR-AST-007 (slice 19a stage 2): whole units, 1 to 100, so an approved order never fails at invoicing.
        assertEquals(listOf("lines[0].quantity" to "NOT_ALLOWED_VALUE"), refused(c.body(listOf(asset(2500)))))
        assertEquals(listOf("lines[0].quantity" to "OUT_OF_RANGE"), refused(c.body(listOf(asset(101_000)))))
        c.assetClass()
        c.create(c.body(listOf(c.asset(units = 3)))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PUR-003-05 invalid body`() {
        val c = company()
        val t = c.today()

        fun refused(body: String) = c.create(body).expectError(400, "VALIDATION_FAILED").fieldErrors()
        assertEquals(
            listOf("lines" to "REQUIRED"),
            refused("""{"orderDate":"$t","requiredDate":"$t","supplierId":"${c.supplier}","branchId":"${c.b1}"}"""),
        )
        assertEquals(listOf("lines" to "OUT_OF_RANGE"), refused(c.body(emptyList())))
        assertEquals(listOf("lines" to "OUT_OF_RANGE"), refused(c.body(List(51) { c.expense(100) })))
        assertEquals(
            listOf("lines[0].productId" to "REQUIRED"),
            refused(c.body(listOf("""{"kind":"INVENTARIO","quantity":1000,"unitPrice":100}"""))),
        )
        assertEquals(
            setOf("lines[0].productId" to "NOT_ALLOWED_VALUE", "lines[0].description" to "REQUIRED"),
            refused(c.body(listOf("""{"kind":"GASTO","productId":"${c.p1}","quantity":1000,"unitPrice":100}"""))).toSet(),
        )
        assertEquals(
            listOf("lines[0].quantity" to "OUT_OF_RANGE"),
            refused(c.body(listOf("""{"kind":"GASTO","description":"x","quantity":0,"unitPrice":100}"""))),
        )
        assertEquals(
            listOf("lines[0].unitPrice" to "OUT_OF_RANGE"),
            refused(c.body(listOf("""{"kind":"GASTO","description":"x","quantity":1000,"unitPrice":1000000000001}"""))),
        )
        assertEquals(
            listOf("lines[0]" to "OUT_OF_RANGE"),
            refused(c.body(listOf("""{"kind":"GASTO","description":"x","quantity":1000000000,"unitPrice":1000000000000}"""))),
        )
        val early = c.create(c.body(requiredDate = t.minusDays(1))).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("requiredDate" to "OUT_OF_RANGE"), early.fieldErrors())
        assertEquals(t.toString(), early.read<String>("$.fieldErrors[0].params.min"))
        val tomorrow = c.create(c.body(orderDate = t.plusDays(1))).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("orderDate" to "OUT_OF_RANGE"), tomorrow.fieldErrors())
        assertEquals(t.toString(), tomorrow.read<String>("$.fieldErrors[0].params.max"))
        val ancient = c.create(c.body(orderDate = java.time.LocalDate.of(1999, 12, 31))).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("orderDate" to "OUT_OF_RANGE"), ancient.fieldErrors())
        assertEquals("2000-01-01", ancient.read<String>("$.fieldErrors[0].params.min"))
        assertEquals(listOf("currency" to "NOT_ALLOWED_VALUE"), refused(c.body(extra = """"currency":"USD"""")))
        assertEquals(listOf("status" to "UNKNOWN_FIELD"), refused(c.body(extra = """"status":"APROBADA"""")))
        assertEquals(listOf("quoteReference" to "TOO_LONG"), refused(c.body(quote = "x".repeat(61))))
        assertEquals(
            listOf("lines[0].kind" to "NOT_ALLOWED_VALUE"),
            refused(c.body(listOf("""{"kind":"OTRO","description":"x","quantity":1000,"unitPrice":100}"""))),
        )
        assertEquals(
            setOf("lines[0].amount" to "UNKNOWN_FIELD", "lines[0].lineNo" to "UNKNOWN_FIELD"),
            refused(
                c.body(listOf("""{"kind":"GASTO","description":"x","quantity":1000,"unitPrice":100,"amount":100,"lineNo":1}""")),
            ).toSet(),
        )
        assertNull(c.lastNumber(), "no number taken")
        c.create(c.body(extra = """"currency":"GTQ"""")).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PUR-003-06 references`() {
        val c = company()
        val pendingSupplier = c.supplier("PENDIENTE_VALIDACION")
        val inactiveSupplier = c.supplier().also { c.stopSupplier(it, "INACTIVO") }
        val region = c.query("SELECT region_id FROM branch WHERE id = ?", c.b1).single()["region_id"] as UUID
        val inactiveBranch = TestDimensions.branch(c.tenant, region, "0199", active = false)
        val inactiveCenter = TestDimensions.costCenter(c.tenant, "19", active = false)
        val inactiveProduct = c.product().also { c.setProductActive(it, false) }
        val service = c.product("SERVICIO")

        fun refused(body: String) = c.create(body).expectError(400, "VALIDATION_FAILED").fieldErrors()
        assertEquals(listOf("supplierId" to "REFERENCE_INACTIVE"), refused(c.body(supplier = pendingSupplier)))
        assertEquals(listOf("supplierId" to "REFERENCE_INACTIVE"), refused(c.body(supplier = inactiveSupplier)))
        assertEquals(listOf("branchId" to "REFERENCE_INACTIVE"), refused(c.body(branch = inactiveBranch)))
        assertEquals(listOf("costCenterId" to "REFERENCE_INACTIVE"), refused(c.body(extra = """"costCenterId":"$inactiveCenter"""")))
        assertEquals(listOf("lines[0].productId" to "REFERENCE_INACTIVE"), refused(c.body(listOf(c.inventory(inactiveProduct)))))
        assertEquals(listOf("lines[0].productId" to "REFERENCE_NOT_ALLOWED"), refused(c.body(listOf(c.inventory(service)))))
        assertEquals(
            listOf(
                "supplierId" to "REFERENCE_NOT_FOUND",
                "branchId" to "REFERENCE_NOT_FOUND",
                "costCenterId" to "REFERENCE_NOT_FOUND",
                "lines[0].productId" to "REFERENCE_NOT_FOUND",
            ),
            refused(
                c.body(
                    listOf(c.inventory(UUID.randomUUID())),
                    supplier = UUID.randomUUID(),
                    branch = UUID.randomUUID(),
                    extra = """"costCenterId":"${UUID.randomUUID()}"""",
                ),
            ),
        )
        assertNull(c.lastNumber())
        val withCenter = c.create(c.body(extra = """"costCenterId":"${c.cc}"""")).andExpect(status().isCreated)
        assertEquals("11", withCenter.read<String>("$.costCenter.code"))
    }

    @Test
    fun `TC-PUR-003-07 idempotent replay`() {
        val c = company()
        val body = c.body()
        val k = key()
        val first = c.create(body, key = k).andExpect(status().isCreated)
        val again = c.create(body, key = k).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(first.read<String>("$.number"), again.read<String>("$.number"))
        c.create(c.body(listOf(c.expense(20_000))), key = k).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        val missing = c.create(body, key = emptyMap()).expectError(400, "VALIDATION_FAILED")
        assertEquals("Idempotency-Key", missing.read<String>("$.fieldErrors[0].field"))
        assertEquals(1L, c.lastNumber())
        assertEquals(
            1,
            c.reader
                .get(PATH)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-PUR-003-08 no permission and tenant isolation`() {
        val a = company()
        val b = company()
        val refused = a.create(by = a.reviewer).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(CREATE, refused.read<String>("$.params.permission"))
        assertEquals(
            listOf("supplierId" to "REFERENCE_NOT_FOUND"),
            b.create(b.body(supplier = a.supplier)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertNull(a.lastNumber())
        assertNull(b.lastNumber())
        assertEquals(0, a.query("SELECT id FROM purchase_order").size + b.query("SELECT id FROM purchase_order").size)
    }

    // ---- UC-PUR-004 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-004-02 replaced as a whole`() {
        val c = company()
        val id =
            c.create(c.body(listOf(c.expense(100_000), c.expense(200_000), c.inventory(c.p1, 1000, 300_000)))).read<String>("$.id")
        val number = c.admin.get("$PATH/$id").read<String>("$.number")
        val changed =
            c.buyer
                .put("$PATH/$id", c.body(listOf(c.expense(100_000), c.expense(300_000))), "\"1\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals(listOf(1, 2), changed.read<List<Int>>("$.lines[*].lineNo"))
        assertEquals(400_000, changed.read<Number>("$.total").toLong())
        assertEquals(2, changed.read<Int>("$.lineCount"))
        assertEquals(1, changed.read<Int>("$.approvalLevel"))
        assertEquals(number, changed.read<String>("$.number"))
        assertEquals(2, c.query("SELECT line_no FROM purchase_order_line WHERE order_id = ?", UUID.fromString(id)).size)
        val event = auditEvents(c.tenant, "purchase_order.update").single()
        val before = checkNotNull(event.before)
        val after = checkNotNull(event.after)
        listOf("\"total\": 600000", "\"lineCount\": 3", "\"approvalLevel\": 2", "\"number\"").forEach {
            assertTrue(before.contains(it), "$it in $before")
        }
        listOf("\"total\": 400000", "\"lineCount\": 2", "\"approvalLevel\": 1").forEach { assertTrue(after.contains(it), "$it in $after") }
    }

    @Test
    fun `TC-PUR-004-09 the business line and the lines' accounts are saved, compared and audited`() {
        val c = company()
        val line = TestDimensions.businessLine(c.tenant, "21")
        val id = c.draft()
        // A1: the same body changes nothing, accounts and business line included.
        c.buyer
            .put("$PATH/$id", c.body(), "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
        // Only the business line changes: that is a change.
        val withLine =
            c.buyer
                .put("$PATH/$id", c.body(extra = """"businessLineId":"$line""""), "\"1\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("21", withLine.read<String>("$.businessLine.code"))
        // Only a line's account changes.
        val other = c.body(listOf(c.expense(10_000, account = Codes.OTHER_EXPENSE)), extra = """"businessLineId":"$line"""")
        val withAccount =
            c.buyer
                .put("$PATH/$id", other, "\"2\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"3\""))
        assertEquals(Codes.OTHER_EXPENSE, withAccount.read<String>("$.lines[0].account.code"))
        // E8, E9: a line without its account, an account on an inventory line; nothing changes.
        c.buyer.put("$PATH/$id", c.body(listOf(c.expense(100, account = null))), "\"3\"").expectError(422, "PUR_LINE_ACCOUNT_REQUIRED")
        val inventory = """{"kind":"INVENTARIO","productId":"${c.p1}","accountId":"${c.chart.getValue(
            Codes.EXPENSE,
        )}","quantity":1000,"unitPrice":100}"""
        c.buyer.put("$PATH/$id", c.body(listOf(inventory)), "\"3\"").expectError(422, "PUR_LINE_ACCOUNT_NOT_ALLOWED")
        assertEquals(3L, c.version(id))
        // The business line is cleared by omitting it.
        assertNull(
            c.buyer
                .put(
                    "$PATH/$id",
                    c.body(listOf(c.expense(10_000, account = Codes.OTHER_EXPENSE))),
                    "\"3\"",
                ).read<Any?>("$.businessLine"),
        )
        val events = auditEvents(c.tenant, "purchase_order.update")
        assertEquals(3, events.size)
        assertTrue(checkNotNull(events[0].after).contains("businessLineId") && !checkNotNull(events[0].after).contains("lineAccounts"))
        assertTrue(checkNotNull(events[1].after).contains("lineAccounts"))
    }

    private fun clearAccounts(
        c: PurchasingCompany,
        order: String,
    ) = c.owner(
        "ALTER TABLE purchase_order_line DISABLE TRIGGER USER",
        "UPDATE purchase_order_line SET account_id = NULL WHERE order_id = '$order'::uuid",
        "ALTER TABLE purchase_order_line ENABLE TRIGGER USER",
    )

    @Test
    fun `TC-PUR-004-10 a legacy draft whose GASTO line has no account is edited with one, or submitted as it is`() {
        val c = company()
        val id = c.draft()
        val legacy = c.draft()
        // A draft saved before B3 has no account on its GASTO line: the owner clears it.
        clearAccounts(c, id)
        // Saving it again must name the account (BR-PUR-026); the same body without one is refused, with it the draft is whole again.
        c.buyer.put("$PATH/$id", c.body(listOf(c.expense(100, account = null))), "\"1\"").expectError(422, "PUR_LINE_ACCOUNT_REQUIRED")
        c.buyer.put("$PATH/$id", c.body(), "\"1\"").andExpect(status().isOk)
        assertNotNull(c.query("SELECT account_id FROM purchase_order_line WHERE order_id = ?", UUID.fromString(id)).single()["account_id"])
        // UC-PUR-005 does not re-check accounts: a legacy draft still goes to review.
        clearAccounts(c, legacy)
        c.submit(legacy).andExpect(status().isOk)
    }

    @Test
    fun `TC-PUR-004-03 not the creator`() {
        val c = company()
        val id = c.draft()
        c.buyer2.put("$PATH/$id", c.body(listOf(c.expense(5))), "\"1\"").expectError(403, "PUR_NOT_DRAFT_CREATOR")
        c.admin.put("$PATH/$id", c.body(listOf(c.expense(5))), "\"1\"").expectError(403, "PUR_NOT_DRAFT_CREATOR")
        assertEquals(1L, c.version(id))
        assertEquals(0, auditEvents(c.tenant, "purchase_order.update").size)
    }

    @Test
    fun `TC-PUR-004-04 not a draft`() {
        val c = company()
        val pending = c.pending()
        val cancelled = c.draft().also { c.cancel(it, by = c.buyer).andExpect(status().isOk) }
        listOf(pending to "PENDIENTE_REVISION", cancelled to "CANCELADA").forEach { (id, status) ->
            val refused = c.buyer.put("$PATH/$id", c.body(), "\"${c.version(id)}\"").expectError(409, "PUR_ORDER_STATUS_INVALID")
            assertEquals(status, refused.read<String>("$.params.status"))
        }
    }

    @Test
    fun `TC-PUR-004-05 stale and missing If-Match, nothing changes`() {
        val c = company()
        val id = c.draft()
        val stored = c.body(listOf(c.expense(20_000)))
        c.buyer.put("$PATH/$id", stored, "\"1\"").andExpect(status().isOk)
        val events = auditEvents(c.tenant, "purchase_order.update").size
        val stale = c.buyer.put("$PATH/$id", stored, "\"1\"").expectError(412, "VERSION_CONFLICT")
        assertEquals(2, stale.read<Int>("$.params.current"))
        c.buyer.put("$PATH/$id", stored).expectError(428, "VERSION_REQUIRED")
        val same = c.buyer.put("$PATH/$id", stored, "\"2\"").andExpect(status().isOk)
        assertEquals(2, same.read<Int>("$.version"))
        assertEquals(events, auditEvents(c.tenant, "purchase_order.update").size)
    }

    @Test
    fun `TC-PUR-004-06 date in another year, invalid body`() {
        val c = company()
        val id = c.draft()
        val lastYear = java.time.LocalDate.of(c.today().year - 1, 12, 31)
        val refused =
            c.buyer
                .put("$PATH/$id", c.body(orderDate = lastYear, requiredDate = c.today()), "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("orderDate" to "OUT_OF_RANGE"), refused.fieldErrors())
        assertEquals("${c.today().year}-01-01", refused.read<String>("$.fieldErrors[0].params.min"))
        assertEquals(c.today().toString(), refused.read<String>("$.fieldErrors[0].params.max"))
        val t = c.today()
        assertEquals(
            listOf("lines" to "REQUIRED"),
            c.buyer
                .put("$PATH/$id", """{"orderDate":"$t","requiredDate":"$t","supplierId":"${c.supplier}","branchId":"${c.b1}"}""", "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            listOf("number" to "UNKNOWN_FIELD"),
            c.buyer
                .put("$PATH/$id", c.body(extra = """"number":"OC-2026-000009""""), "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(1L, c.version(id))
    }

    @Test
    fun `TC-PUR-004-07 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val id = a.draft()
        b.buyer.put("$PATH/$id", b.body(), "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        val refused = a.reviewer.put("$PATH/$id", a.body(), "\"1\"").expectError(403, "AUTH_FORBIDDEN")
        assertEquals(CREATE, refused.read<String>("$.params.permission"))
    }

    // ---- UC-PUR-005 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-005-02 submitted, step count by level`() {
        val c = company()
        val buyerId = c.idOf(c.buyer)
        // R3: one step up to Q25,000.00, two above.
        listOf(500_000L to 1, 500_001L to 1, 2_500_000L to 1, 2_500_001L to 2).forEach { (total, steps) ->
            val id = c.draft(total)
            val submitted = c.submit(id).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
            assertEquals("PENDIENTE_REVISION", submitted.read<String>("$.status"))
            assertEquals(steps, submitted.read<Int>("$.round.stepCount"))
            assertEquals(buyerId.toString(), submitted.read<String>("$.round.submittedBy"))
            val round = c.roundOf(id)
            assertEquals("OPEN", round["status"])
            assertEquals(steps, (round["step_count"] as Number).toInt())
            assertEquals(listOf("SUBMIT"), c.steps(id))
        }
        val events = auditEvents(c.tenant, "purchase_order.submit")
        assertEquals(4, events.size)
        assertTrue(events.all { checkNotNull(it.after).contains("\"total\"") && it.after!!.contains("\"approvalLevel\"") })
    }

    @Test
    fun `TC-PUR-005-03 quote reference`() {
        val c = company()
        val above = c.draft(500_001, quote = null)
        val refused = c.submit(above).expectError(422, "PUR_QUOTE_REFERENCE_REQUIRED")
        assertEquals(500_000, refused.read<Number>("$.params.threshold").toLong())
        assertEquals(500_001, refused.read<Number>("$.params.total").toLong())
        assertEquals("BORRADOR", c.status(above))
        assertEquals(0, c.rounds(above))
        c.submit(c.draft(500_000, quote = null)).andExpect(status().isOk)
    }

    @Test
    fun `TC-PUR-005-04 supplier no longer active`() {
        val c = company()
        val inactive = c.supplier()
        val back = c.supplier()
        val first = c.create(c.body(supplier = inactive)).read<String>("$.id")
        val second = c.create(c.body(supplier = back)).read<String>("$.id")
        c.stopSupplier(inactive, "INACTIVO")
        c.resubmitSupplier(back)
        val one = c.submit(first).expectError(422, "PUR_SUPPLIER_NOT_ACTIVE")
        assertEquals("INACTIVO", one.read<String>("$.params.status"))
        assertTrue(one.read<String>("$.params.supplier").startsWith("PRV-"))
        assertEquals("PENDIENTE_VALIDACION", c.submit(second).expectError(422, "PUR_SUPPLIER_NOT_ACTIVE").read<String>("$.params.status"))
        assertEquals(0, c.rounds(first) + c.rounds(second))
    }

    @Test
    fun `TC-PUR-005-05 references inactive since`() {
        val c = company()
        val id = c.create(c.body(listOf(c.expense(1000), c.inventory(c.p2)))).read<String>("$.id")
        TestDimensions.setActive(c.tenant, "branch", c.b1, false)
        assertEquals(listOf("branchId"), c.submit(id).expectError(422, "PUR_REFERENCE_INACTIVE").read<List<String>>("$.params.fields"))
        TestDimensions.setActive(c.tenant, "branch", c.b1, true)
        c.setProductActive(c.p2, false)
        assertEquals(
            listOf("lines[1].productId"),
            c.submit(id).expectError(422, "PUR_REFERENCE_INACTIVE").read<List<String>>("$.params.fields"),
        )
        assertEquals(0, c.rounds(id))
    }

    @Test
    fun `TC-PUR-005-06 not the creator, not a draft`() {
        val c = company()
        val id = c.draft()
        c.submit(id, c.buyer2).expectError(403, "PUR_NOT_DRAFT_CREATOR")
        c.submit(id, c.admin).expectError(403, "PUR_NOT_DRAFT_CREATOR")
        assertEquals("BORRADOR", c.status(id))
        val pending = c.pending()
        val refused = c.submit(pending).expectError(409, "PUR_ORDER_STATUS_INVALID")
        assertEquals("PENDIENTE_REVISION", refused.read<String>("$.params.status"))
        assertEquals(1, c.rounds(pending))
    }

    @Test
    fun `TC-PUR-005-07 stale version, not found, no permission`() {
        val a = company()
        val b = company()
        val id = a.draft()
        a.buyer.post("$PATH/$id/submit", null, ifMatch(0)).expectError(412, "VERSION_CONFLICT")
        a.buyer.post("$PATH/$id/submit").expectError(428, "VERSION_REQUIRED")
        b.buyer.post("$PATH/$id/submit", null, ifMatch(1)).expectError(404, "RESOURCE_NOT_FOUND")
        val refused = a.reviewer.post("$PATH/$id/submit", null, ifMatch(1)).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(CREATE, refused.read<String>("$.params.permission"))
        assertEquals("BORRADOR", a.status(id))
    }

    @Test
    fun `TC-PUR-005-08 the database keeps the round and the status`() {
        val c = company()
        val t = c.tenant
        val level2 = c.draft(1_000_000)
        val level3 = c.draft(2_500_001)
        val pending = c.pending()
        val other = c.pending()
        val otherRound = c.roundOf(other)["id"]

        fun round(
            subject: Any,
            steps: Int? = null,
            number: Int = 1,
        ) = "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at" +
            (if (steps == null) "" else ", step_count") + ") VALUES ('${UUID.randomUUID()}', '$t', 'PURCHASE_ORDER', '$subject', " +
            "$number, now()" + (if (steps == null) "" else ", $steps") + ")"
        // R3 (ADR-0017, amendment 5): one step up to level 2, two at level 3.
        assertEquals("23514", c.ownerState(round(level2, steps = 2)), "a level-2 order's round has one step")
        assertEquals("23514", c.ownerState(round(level3, steps = 1)), "a level-3 order's round has two steps")
        assertEquals("23514", c.ownerState(round(UUID.randomUUID())), "a round for a missing order")
        assertEquals("23514", c.ownerState(round(pending, number = 2)), "a round for an order already pending")
        assertEquals(
            "23514",
            c.ownerState(
                "UPDATE purchase_order SET status = 'PENDIENTE_REVISION', updated_by = created_by, version = version + 1 WHERE id = '$level2'",
            ),
            "pending review with no round",
        )
        assertEquals(
            "23514",
            c.ownerState(
                "UPDATE purchase_order SET status = 'PENDIENTE_REVISION', current_round_id = '$otherRound', updated_by = created_by, " +
                    "version = version + 1 WHERE id = '$level2'",
            ),
            "pending review with another order's round",
        )
        assertEquals(
            "23514",
            c.ownerState(
                "INSERT INTO purchase_order_line (tenant_id, order_id, line_no, kind, description, quantity, unit_price) " +
                    "VALUES ('$t', '$pending', 2, 'GASTO', 'x', 1000, 1)",
            ),
            "a line added to a pending order",
        )
        assertEquals(
            "23514",
            c.ownerState("UPDATE purchase_order_line SET description = 'y' WHERE order_id = '$pending'"),
            "a line updated",
        )
        assertEquals(
            "23514",
            c.ownerState("UPDATE purchase_order_line SET description = 'y' WHERE order_id = '$level2'"),
            "a line updated, even a draft's",
        )
        assertEquals("23514", c.ownerState("DELETE FROM purchase_order_line WHERE order_id = '$pending'"), "a line deleted")
        assertEquals(
            "23514",
            c.ownerState("UPDATE purchase_order SET total = total, notes = 'x', version = version + 1 WHERE id = '$pending'"),
            "a pending order's content",
        )
        assertEquals(
            "23514",
            c.ownerState(
                "UPDATE purchase_order SET total = total + 1, version = version + 1 WHERE id = '$pending'",
            ),
            "a pending order's total",
        )
        assertEquals(
            "23514",
            c.ownerState(
                "UPDATE purchase_order SET notes = 'otro', updated_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$level2'",
            ),
            "a draft changed by someone else",
        )
        assertEquals(
            "23514",
            c.ownerState(
                "UPDATE purchase_order SET total = total + 1, updated_by = created_by, version = version + 1 WHERE id = '$level2'",
            ),
            "a total that is not the sum of the lines, at commit",
        )
        assertEquals(
            "23514",
            c.ownerState(
                "INSERT INTO purchase_order_line (tenant_id, order_id, line_no, kind, description, quantity, unit_price) " +
                    "VALUES ('$t', '$level2', 2, 'GASTO', 'x', 1000, 1)",
            ),
            "a line added without its total, at commit",
        )

        // A submission whose total changes in the submitting statement keeps the round's count (db-reviewer 2026-11-23, B1), and a
        // submission is the creator's own (W3).
        fun submitAsOwner(
            order: String,
            submitter: String,
            vararg between: String,
            set: String = "",
        ): String? {
            val r = UUID.randomUUID()
            return c.ownerState(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$r', '$t', 'PURCHASE_ORDER', '$order', 1, now())",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "SELECT '$t', '$r', 'SUBMIT', $submitter, now() " +
                    "FROM purchase_order WHERE id = '$order'",
                *between,
                "UPDATE purchase_order SET status = 'PENDIENTE_REVISION', current_round_id = '$r', updated_by = created_by$set, " +
                    "version = version + 1 WHERE id = '$order'",
            )
        }

        val small = c.draft(100_000)
        assertEquals(
            "23514",
            submitAsOwner(
                small,
                "created_by",
                "DELETE FROM purchase_order_line WHERE order_id = '$small'",
                "INSERT INTO purchase_order_line (tenant_id, order_id, line_no, kind, description, quantity, unit_price) " +
                    "VALUES ('$t', '$small', 1, 'GASTO', 'x', 1000, 9000000)",
                set = ", total = 9000000",
            ),
            "a one-step round for an order submitted at level 3",
        )
        assertEquals("23514", submitAsOwner(small, "'${UUID.randomUUID()}'"), "a submission recorded for someone else")
        assertNull(submitAsOwner(small, "created_by"), "the creator's own submission at the draft's total")
        assertEquals("PENDIENTE_REVISION", c.status(small))
        // What the guards allow: the creator's change of a draft that keeps the totals.
        assertNull(
            c.ownerState("UPDATE purchase_order SET notes = 'ok', updated_by = created_by, version = version + 1 WHERE id = '$level2'"),
        )
        assertEquals("BORRADOR", c.status(level2))
        assertEquals(1, c.rounds(pending))
    }
}
