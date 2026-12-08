package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-INV-030, 031, 032 and 034: the stock adjustments listed, seen, requested and rejected (slice 17-adj; BR-INV-030..032). */
class StockAdjustmentApiTest : AbstractApiTest() {
    private fun company(adjustmentRole: Boolean = true) =
        AdjustmentCompany({ tenant, permissions -> signedIn(tenant, *permissions) }, adjustmentRole)

    private fun AdjustmentCompany.damaged(
        product: String,
        quantity: Long = 6_000,
        by: TestClient = requester,
    ) = requested("PRODUCTO_DANADO", listOf(AdjLine(product, quantity)), by)

    @Test
    fun `TC-INV-032-02 a request opens a round, takes a number, audits`() {
        val c = company()
        val p = c.stocked()
        val q = c.stocked(fields = """"consumable":true""")
        val supplier = c.supplier()
        val bodies =
            listOf(
                c.body("REGALIA_PROVEEDOR", listOf(AdjLine(p, 1_000, 500)), extra = """"supplierId":"$supplier""""),
                c.body("SOBRANTE_CONTEO", listOf(AdjLine(p, 1_000)), extra = """"countReference":"Conteo 12""""),
                c.body("PRODUCTO_VENCIDO", listOf(AdjLine(p, 1_000))),
                c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1_000))),
                c.body("FALTANTE_CONTEO", listOf(AdjLine(p, 1_000)), extra = """"countReference":"Conteo 12""""),
                c.body(
                    "CAMBIO_PROVEEDOR",
                    listOf(AdjLine(p, 1_000, direction = "SALIDA"), AdjLine(q, 1_000, 300, "ENTRADA")),
                    extra = """"supplierId":"$supplier"""",
                ),
                c.body(
                    "CONSUMO_INTERNO",
                    listOf(AdjLine(q, 1_000)),
                    extra = """"consumptionAccountId":"${c.account(CONSUMPTION_ACCOUNT)}","costCenterId":"${c.costCenter}"""",
                ),
            )
        val numbers =
            bodies.map { body ->
                val created =
                    c
                        .request(body)
                        .andExpect(status().isCreated)
                        .andExpect(header().string("ETag", "\"1\""))
                        .andExpect(jsonPath("$.status").value("PENDIENTE"))
                        .andExpect(jsonPath("$.round.status").value("OPEN"))
                        .andExpect(jsonPath("$.round.steps[0].kind").value("SUBMIT"))
                val id = created.read<String>("$.id")
                assertEquals("/api/v1/stock-adjustments/$id", created.andReturn().response.getHeader("Location"))
                created.read<String>("$.number")
            }
        val year = c.today.year
        assertEquals((1..7).map { "AJI-$year-${"%06d".format(it)}" }, numbers)
        assertEquals(0L, c.count("SELECT count(*) FROM stock_movement WHERE document_type = 'STOCK_ADJUSTMENT'"), "no stock moves")
        assertEquals(0L, c.count("SELECT count(*) FROM journal_entry WHERE type = 'AJ'"), "no entry posts")
        val events = auditEvents(c.tenant, "stock_adjustment.request")
        assertEquals(7, events.size)
        assertTrue(events.none { it.after!!.contains("value") || it.after!!.contains("500") }, "no value reaches the request's audit")
        // The request is the round's submission, by the requester.
        assertEquals(
            7L,
            c.count(
                "SELECT count(*) FROM stock_adjustment a JOIN approval_step s ON s.round_id = a.current_round_id " +
                    "WHERE s.kind = 'SUBMIT' AND s.actor_id = a.created_by",
            ),
        )
    }

    @Test
    fun `TC-INV-032-03 invalid bodies`() {
        val c = company()
        val p = c.stocked()
        val q = c.stocked()

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) {
            val answer = c.request(body).expectError(400, "VALIDATION_FAILED")
            val got = answer.fieldNames().zip(answer.fieldCodes())
            expected.forEach { assertTrue(it in got, "expected $it in $got for $body") }
        }
        refused("""{"lines":[]}""", "branchId" to "REQUIRED", "reason" to "REQUIRED", "lines" to "OUT_OF_RANGE")
        refused(c.body("ROBO", listOf(AdjLine(p, 1))), "reason" to "INVALID_FORMAT")
        refused(c.body("REGALIA_PROVEEDOR", listOf(AdjLine(p, 1))), "supplierId" to "REQUIRED")
        refused(c.body("SOBRANTE_CONTEO", listOf(AdjLine(p, 1))), "countReference" to "REQUIRED")
        refused(c.body("CONSUMO_INTERNO", listOf(AdjLine(p, 1))), "consumptionAccountId" to "REQUIRED")
        refused(
            c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1)), extra = """"supplierId":"${UUID.randomUUID()}","countReference":"x""""),
            "supplierId" to "NOT_ALLOWED_VALUE",
            "countReference" to "NOT_ALLOWED_VALUE",
        )
        refused(
            c.body("SOBRANTE_CONTEO", listOf(AdjLine(p, 1)), extra = """"countReference":"${"x".repeat(61)}""""),
            "countReference" to "TOO_LONG",
        )
        refused(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1)), extra = """"notes":"a\nb""""), "notes" to "INVALID_FORMAT")
        refused(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 0))), "lines[0].quantity" to "OUT_OF_RANGE")
        refused(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1, 100))), "lines[0].value" to "NOT_ALLOWED_VALUE")
        refused(c.body("SOBRANTE_CONTEO", listOf(AdjLine(p, 1, 0)), extra = """"countReference":"c""""), "lines[0].value" to "OUT_OF_RANGE")
        refused(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1, direction = "ENTRADA"))), "lines[0].direction" to "NOT_ALLOWED_VALUE")
        refused(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1, direction = "ARRIBA"))), "lines[0].direction" to "INVALID_FORMAT")
        refused(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1), AdjLine(p, 2))), "lines[1].productId" to "NOT_UNIQUE")
        val supplier = """"supplierId":"${UUID.randomUUID()}""""
        refused(c.body("CAMBIO_PROVEEDOR", listOf(AdjLine(p, 1)), extra = supplier), "lines[0].direction" to "REQUIRED")
        refused(
            c.body("CAMBIO_PROVEEDOR", listOf(AdjLine(p, 1, direction = "SALIDA"), AdjLine(q, 1, direction = "SALIDA")), extra = supplier),
            "lines" to "NOT_ALLOWED_VALUE",
        )
        refused(
            c.body("PRODUCTO_DANADO", (1..101).map { AdjLine(UUID.randomUUID().toString(), 1) }),
            "lines" to "OUT_OF_RANGE",
        )
        refused(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1))).replace("}]}", ""","price":1}]}"""), "lines[0].price" to "UNKNOWN_FIELD")
        assertEquals(0L, c.count("SELECT count(*) FROM stock_adjustment"))
    }

    @Test
    fun `TC-INV-032-04 references`() {
        val c = company()
        val p = c.stocked()
        val inactive = c.stocked()
        c.owner("UPDATE product SET active = false, version = version + 1 WHERE id = '$inactive'")
        val service = c.product(""""kind":"SERVICIO"""")
        val closedBranch = TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "02"), "0201", active = false)
        val closedCenter = TestDimensions.costCenter(c.tenant, "09", active = false)
        val foreign = AdjustmentCompany({ tenant, permissions -> signedIn(tenant, *permissions) }).supplier()

        fun codes(body: String) = c.request(body).expectError(400, "VALIDATION_FAILED").let { it.fieldNames().zip(it.fieldCodes()) }
        assertEquals(listOf("branchId" to "REFERENCE_INACTIVE"), codes(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1)), closedBranch)))
        assertEquals(
            listOf("costCenterId" to "REFERENCE_INACTIVE"),
            codes(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1)), extra = """"costCenterId":"$closedCenter"""")),
        )
        assertEquals(
            listOf("branchId" to "REFERENCE_NOT_FOUND"),
            codes(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1)), UUID.randomUUID())),
        )
        assertEquals(
            listOf("lines[0].productId" to "REFERENCE_INACTIVE", "lines[1].productId" to "REFERENCE_NOT_ALLOWED"),
            codes(c.body("SOBRANTE_CONTEO", listOf(AdjLine(inactive, 1), AdjLine(service, 1)), extra = """"countReference":"c"""")),
        )
        assertEquals(
            listOf("supplierId" to "REFERENCE_NOT_FOUND"),
            codes(c.body("REGALIA_PROVEEDOR", listOf(AdjLine(p, 1, 1)), extra = """"supplierId":"$foreign"""")),
        )
    }

    @Test
    fun `TC-INV-032-05 internal consumption`() {
        val c = company()
        val consumable = c.stocked(fields = """"consumable":true""")
        val not = c.stocked()

        fun body(
            product: String,
            account: String,
        ) = c.body("CONSUMO_INTERNO", listOf(AdjLine(product, 1_000)), extra = """"consumptionAccountId":"${c.account(account)}"""")

        c
            .request(body(not, CONSUMPTION_ACCOUNT))
            .expectError(422, "INV_PRODUCT_NOT_FOR_CONSUMPTION")
            .andExpect(jsonPath("$.params.line").value(1))
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '612010110'")
        mapOf(
            "6120101" to "NOT_POSTING",
            "612010110" to "INACTIVE",
            "113010201" to "NOT_EXPENSE",
            ADJUSTMENT_ACCOUNT to "SYSTEM_ROLE",
        ).forEach { (account, reason) ->
            c
                .request(body(consumable, account))
                .expectError(422, "INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED")
                .andExpect(jsonPath("$.params.reason").value(reason))
        }
        c.request(body(consumable, CONSUMPTION_ACCOUNT)).andExpect(status().isCreated)
        assertEquals(1L, c.count("SELECT last_value FROM number_sequence WHERE type = 'AJI'"), "no number taken by a refusal")
    }

    @Test
    fun `TC-INV-032-06 not enough stock`() {
        val c = company()
        val p = c.stocked(quantity = 6_000, value = 1_200)
        val none = c.product()
        c
            .request(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 6_001))))
            .expectError(422, "INV_INSUFFICIENT_STOCK")
            .andExpect(jsonPath("$.params.available").value(6_000))
            .andExpect(jsonPath("$.params.requested").value(6_001))
        c.request(c.body("PRODUCTO_DANADO", listOf(AdjLine(none, 1)))).expectError(422, "INV_INSUFFICIENT_STOCK")
        c.request(c.body("SOBRANTE_CONTEO", listOf(AdjLine(none, 1_000)), extra = """"countReference":"c"""")).andExpect(status().isCreated)
        c.request(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 6_000)))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-INV-032-07 idempotent replay and no permission`() {
        val c = company()
        val p = c.stocked()
        val headers = key()
        val body = c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 1_000)))
        val first = c.request(body, headers = headers).andExpect(status().isCreated).read<String>("$.id")
        val second = c.request(body, headers = headers).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, second)
        c.request(c.body("PRODUCTO_DANADO", listOf(AdjLine(p, 2_000))), headers = headers).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        val reader = signedIn(c.tenant, ADJ_READ)
        c.request(body, by = reader).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(ADJ_CREATE))
        assertEquals(1L, c.count("SELECT count(*) FROM stock_adjustment"))
        assertEquals(1L, c.count("SELECT last_value FROM number_sequence WHERE type = 'AJI'"), "one number taken")
    }

    @Test
    fun `TC-INV-032-08 a requested product keeps its kind`() {
        val c = company()
        val p = c.product()
        c.requested("SOBRANTE_CONTEO", listOf(AdjLine(p, 1_000, 100)), extra = """"countReference":"c"""")
        c.base.admin
            .patch("/api/v1/products/$p", """{"kind":"SERVICIO"}""", "\"1\"")
            .expectError(409, "INV_PRODUCT_HAS_HISTORY")
            .andExpect(jsonPath("$.params.history[0]").value("STOCK_ADJUSTMENT"))
        val error = TestTenants.ownerAttempt(c.tenant, "UPDATE product SET kind = 'SERVICIO', version = version + 1 WHERE id = '$p'")
        assertTrue(error.orEmpty().contains("keeps its kind (BR-INV-010)"), error)
        assertEquals("PRODUCTO", c.rows("SELECT kind FROM product WHERE id = ?", UUID.fromString(p)).single()["kind"])
    }

    @Test
    fun `TC-INV-030-02 filters, sort and invalid parameters`() {
        val c = company()
        val p = c.stocked()
        val supplier = c.supplier()
        val damaged = c.damaged(p)
        val gift = c.requested("REGALIA_PROVEEDOR", listOf(AdjLine(p, 1_000, 100)), extra = """"supplierId":"$supplier"""")
        val counted = c.requested("SOBRANTE_CONTEO", listOf(AdjLine(p, 1_000, 100)), extra = """"countReference":"Conteo anual"""")
        val exchange =
            c.requested(
                "CAMBIO_PROVEEDOR",
                listOf(AdjLine(p, 1_000, direction = "SALIDA"), AdjLine(c.product(), 1_000, 100, "ENTRADA")),
                extra = """"supplierId":"$supplier"""",
            )
        val atB2 = c.requested("SOBRANTE_CONTEO", listOf(AdjLine(p, 1_000, 100)), branch = c.b2, extra = """"countReference":"c"""")
        c.approve(gift).andExpect(status().isOk)
        c.reject(counted).andExpect(status().isOk)

        fun ids(vararg query: Pair<String, String>): List<String> =
            c.requester
                .get(ADJUSTMENTS, *query)
                .andExpect(status().isOk)
                .read("$.items[*].id")
        assertEquals(listOf(atB2, exchange, counted, gift, damaged), ids(), "number descending by default")
        assertEquals(listOf(damaged, gift, counted, exchange, atB2), ids("sort" to "requestedOn"), "a tie on the date by id")
        assertEquals(listOf(gift), ids("status" to "APLICADO"))
        assertEquals(listOf(atB2, exchange, damaged), ids("status" to "PENDIENTE"))
        assertEquals(listOf(counted, gift), ids("status" to "APLICADO", "status" to "RECHAZADO"))
        assertEquals(listOf(atB2, counted), ids("reason" to "SOBRANTE_CONTEO"))
        assertEquals(listOf(exchange, damaged), ids("direction" to "SALIDA"), "an exchange either way")
        assertEquals(listOf(atB2, exchange, counted, gift), ids("direction" to "ENTRADA"))
        assertEquals(listOf(atB2), ids("branchId" to c.b2.toString()))
        assertEquals(listOf(counted), ids("q" to "conteo ANUAL"))
        val number = c.requester.get("$ADJUSTMENTS/$damaged").read<String>("$.number")
        assertEquals(listOf(damaged), ids("q" to number))
        assertEquals(5, ids("from" to c.today.toString(), "to" to c.today.toString()).size)
        assertEquals(0, ids("from" to c.today.plusDays(1).toString()).size)

        c.requester.get(ADJUSTMENTS, "sort" to "value").expectError(400, "SORT_FIELD_INVALID")
        c.requester.get(ADJUSTMENTS, "status" to "X").expectError(400, "QUERY_PARAM_INVALID")
        c.requester
            .get(ADJUSTMENTS, "from" to c.today.toString(), "to" to c.today.minusDays(1).toString())
            .expectError(400, "QUERY_PARAM_INVALID")
        c.requester.get(ADJUSTMENTS, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-INV-030-03 who sees the values`() {
        val c = company()
        val p = c.stocked()
        val id = c.damaged(p)
        c.approve(id).andExpect(status().isOk)

        fun valueOut(by: TestClient) = by.get(ADJUSTMENTS).read<Any?>("$.items[0].valueOut").long()
        assertEquals(1_260L, valueOut(c.requester), "its own request")
        assertEquals(1_260L, valueOut(c.reviewer), "stock_adjustment.approve")
        assertEquals(1_260L, valueOut(c.accountant), "stock_cost.read")
        assertNull(valueOut(c.other))
        assertTrue(
            c.other
                .get(ADJUSTMENTS)
                .body()
                .contains("\"valueOut\":null"),
            "the key present, its value hidden",
        )
    }

    @Test
    fun `TC-INV-030-04 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        a.damaged(a.stocked())
        val mine = b.damaged(b.stocked())
        assertEquals(listOf(mine), b.requester.get(ADJUSTMENTS).read<List<String>>("$.items[*].id"))
        signedIn(b.tenant, STOCK_READ)
            .get(ADJUSTMENTS)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(ADJ_READ))
    }

    @Test
    fun `TC-INV-031-02 a pending adjustment's lines`() {
        val c = company()
        val p = c.stocked()
        val q = c.stocked()
        val supplier = c.supplier()
        val id =
            c.requested(
                "CAMBIO_PROVEEDOR",
                listOf(AdjLine(p, 6_000, direction = "SALIDA"), AdjLine(q, 1_000, direction = "ENTRADA")),
                extra = """"supplierId":"$supplier"""",
            )
        c.approver
            .get("$ADJUSTMENTS/$id")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.lines[0].available").value(60_000))
            .andExpect(jsonPath("$.lines[0].averageCost").value(210))
            .andExpect(jsonPath("$.lines[0].estimatedValue").value(1_260))
            .andExpect(jsonPath("$.lines[0].value").doesNotExist())
            .andExpect(jsonPath("$.lines[1].value").doesNotExist())
            .andExpect(jsonPath("$.lines[1].estimatedValue").doesNotExist())
            .andExpect(jsonPath("$.round.status").value("OPEN"))
            .andExpect(jsonPath("$.round.steps.length()").value(1))
            .andExpect(jsonPath("$.round.steps[0].kind").value("SUBMIT"))
            .andExpect(jsonPath("$.supplier.id").value(supplier))
            .andExpect(jsonPath("$.valueIn").doesNotExist())
    }

    @Test
    fun `TC-INV-031-03 who sees the values on the page`() {
        val c = company()
        val p = c.stocked()
        val id = c.requested("SOBRANTE_CONTEO", listOf(AdjLine(p, 1_000, 700)), extra = """"countReference":"c"""")

        fun page(by: TestClient) = by.get("$ADJUSTMENTS/$id").andExpect(status().isOk)
        listOf(c.reviewer, c.requester).forEach {
            page(it)
                .andExpect(jsonPath("$.canSeeValues").value(true))
                .andExpect(jsonPath("$.lines[0].value").value(700))
                .andExpect(jsonPath("$.lines[0].averageCost").value(210))
                .andExpect(jsonPath("$.lines[0].available").value(60_000))
        }
        page(c.other)
            .andExpect(jsonPath("$.canSeeValues").value(false))
            .andExpect(jsonPath("$.lines[0].value").doesNotExist())
            .andExpect(jsonPath("$.lines[0].averageCost").doesNotExist())
            .andExpect(jsonPath("$.lines[0].available").value(60_000))
    }

    @Test
    fun `TC-INV-031-04 not found and no permission`() {
        val a = company()
        val b = company()
        val theirs = a.damaged(a.stocked())
        b.requester.get("$ADJUSTMENTS/$theirs").expectError(404, "RESOURCE_NOT_FOUND")
        b.requester.get("$ADJUSTMENTS/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        b.requester.get("$ADJUSTMENTS/not-a-uuid").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(a.tenant, STOCK_READ).get("$ADJUSTMENTS/$theirs").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-INV-034-02 reject, round, audit`() {
        val c = company()
        val p = c.stocked()
        val id = c.damaged(p)
        c
            .reject(id, reason = "  No hay evidencia  ")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("RECHAZADO"))
            .andExpect(jsonPath("$.version").value(2))
            .andExpect(jsonPath("$.rejectionReason").value("No hay evidencia"))
            .andExpect(jsonPath("$.round.status").value("REJECTED"))
            .andExpect(jsonPath("$.round.steps[1].kind").value("REJECT"))
            .andExpect(jsonPath("$.round.steps[1].reason").value("No hay evidencia"))
            .andExpect(jsonPath("$.decidedBy").exists())
        val event = auditEvents(c.tenant, "stock_adjustment.reject").single()
        assertEquals("WARNING", event.severity)
        assertEquals(0L, c.count("SELECT count(*) FROM stock_movement WHERE document_type = 'STOCK_ADJUSTMENT'"))
        assertEquals(60_000L to 12_600L, c.balance(p))
    }

    @Test
    fun `TC-INV-034-03 refusals`() {
        val c = company()
        val p = c.stocked()
        val own = c.damaged(p, by = c.approver)
        c.reject(own).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        val id = c.damaged(p)
        c.approver
            .post("$ADJUSTMENTS/$id/reject", "{}", ifMatch(1))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        c.reject(id, reason = "x".repeat(501)).expectError(400, "VALIDATION_FAILED").let {
            assertEquals(listOf("TOO_LONG"), it.fieldCodes())
        }
        c.reject(id, version = 0).expectError(412, "VERSION_CONFLICT")
        c.reject(id, by = c.requester).expectError(403, "AUTH_FORBIDDEN")
        val applied = c.damaged(p)
        c.approve(applied).andExpect(status().isOk)
        c.reject(applied, version = 2).expectError(409, "INV_ADJUSTMENT_STATUS_INVALID")
        assertEquals(
            listOf("APLICADO", "PENDIENTE", "PENDIENTE"),
            c.rows("SELECT status FROM stock_adjustment ORDER BY number DESC").map { it["status"] },
        )
        assertTrue(auditEvents(c.tenant, "stock_adjustment.reject").isEmpty(), "nothing rejected")
    }
}
