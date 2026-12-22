package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * UC-INV-033: an adjustment approved by another person moves the stock and posts its entry `AJ` (slice 17-adj; BR-INV-030..032,
 * BR-APR-002, BR-JRN-014), and the database keeps it.
 */
class StockAdjustmentApprovalApiTest : AbstractApiTest() {
    private fun company(adjustmentRole: Boolean = true) =
        AdjustmentCompany({ tenant, permissions -> signedIn(tenant, *permissions) }, adjustmentRole)

    private fun AdjustmentCompany.exit(
        product: String,
        quantity: Long = 6_000,
        reason: String = "PRODUCTO_DANADO",
        by: TestClient = requester,
    ) = requested(reason, listOf(AdjLine(product, quantity)), by)

    private fun AdjustmentCompany.movements(id: String) =
        rows(
            "SELECT kind, product_id, movement_date, quantity_in, quantity_out, value_in, value_out FROM stock_movement " +
                "WHERE document_type = 'STOCK_ADJUSTMENT' AND document_id = ? ORDER BY product_id",
            UUID.fromString(id),
        )

    private val inventory = "113010201"

    @Test
    fun `TC-INV-033-02 an exit at the average, its entry and audit`() {
        val c = company()
        val p = c.stocked()
        val id = c.exit(p)
        val approved =
            c
                .approve(id)
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.status").value("APLICADO"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.appliedOn").value(c.today.toString()))
                .andExpect(jsonPath("$.valueOut").value(1_260))
                .andExpect(jsonPath("$.valueIn").value(0))
                .andExpect(jsonPath("$.lines[0].value").value(1_260))
                .andExpect(jsonPath("$.lines[0].available").doesNotExist())
                .andExpect(jsonPath("$.round.status").value("APPROVED"))
                .andExpect(jsonPath("$.round.steps[1].kind").value("APPROVE"))
        val move = c.movements(id).single()
        assertEquals("AJUSTE_SALIDA", move["kind"])
        assertEquals(c.today, (move["movement_date"] as java.sql.Date).toLocalDate())
        assertEquals(listOf(6_000L, 1_260L), listOf(move["quantity_out"].long(), move["value_out"].long()))
        assertEquals(54_000L to 11_340L, c.balance(p))
        c.base.admin
            .get("/api/v1/products/$p/movements", "branchId" to c.b1.toString())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[?(@.kind == 'AJUSTE_SALIDA')].documentType").value("STOCK_ADJUSTMENT"))

        val entry =
            c
                .rows(
                    "SELECT e.number, e.type, e.origin, e.document_type, e.document_purpose, e.entry_date, e.reference, e.status " +
                        "FROM journal_entry e JOIN stock_adjustment a ON a.entry_id = e.id WHERE a.id = ?",
                    UUID.fromString(id),
                ).single()
        assertEquals(approved.read<String>("$.entry.number"), entry["number"])
        assertEquals(
            listOf("AJ", "INVENTORY", "STOCK_ADJUSTMENT", "MAIN", "POSTED"),
            listOf("type", "origin", "document_type", "document_purpose", "status").map { entry[it] },
        )
        assertEquals(approved.read<String>("$.number"), entry["reference"])
        // No void: the journal refuses it as any document's entry, though AJ is also a manual entry's class (BR-JRN-014).
        signedIn(c.tenant, "journal.void")
            .post(
                "/api/v1/journal-entries/${approved.read<String>("$.entry.id")}/void",
                """{"reason":"Ajuste equivocado"}""",
                ifMatch(1),
            ).expectError(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
        assertEquals(listOf(listOf(inventory, 0L, 1_260L, null), listOf(ADJUSTMENT_ACCOUNT, 1_260L, 0L, null)), c.entryLines(id))
        assertEquals(
            1L,
            c.count(
                "SELECT count(*) FROM journal_entry_line l JOIN stock_adjustment a ON a.entry_id = l.entry_id " +
                    "WHERE a.id = ? AND l.branch_id = a.branch_id AND l.project_id IS NULL AND l.debit > 0",
                UUID.fromString(id),
            ),
        )
        val event = auditEvents(c.tenant, "stock_adjustment.approve").single()
        assertEquals("WARNING", event.severity)
        assertTrue(event.after!!.contains(entry["number"] as String), event.after)
    }

    @Test
    fun `TC-INV-033-03 entries, a missing value, the first movement`() {
        val c = company()
        val p = c.stocked()
        val fresh = c.product()
        val supplier = c.supplier()
        val id =
            c.requested(
                "REGALIA_PROVEEDOR",
                listOf(AdjLine(p, 1_000, 500), AdjLine(fresh, 2_000)),
                extra = """"supplierId":"$supplier"""",
            )
        c.approve(id).expectError(422, "INV_ADJUSTMENT_VALUE_REQUIRED").andExpect(jsonPath("$.params.line").value(2))
        c
            .approve(id, body = """{"lines":[{"lineNo":1,"value":9}]}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("lines[0].value"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        c
            .approve(id, body = """{"lines":[{"lineNo":2,"value":700}]}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.valueIn").value(1_200))
            .andExpect(jsonPath("$.lines[1].value").value(700))
        assertEquals(listOf("AJUSTE_ENTRADA", "AJUSTE_ENTRADA"), c.movements(id).map { it["kind"] })
        assertEquals(2_000L to 700L, c.balance(fresh))
        assertNotNull(
            c.rows("SELECT inventory_account_id FROM product WHERE id = ?", UUID.fromString(fresh)).single()["inventory_account_id"],
        )
        assertEquals(
            listOf(listOf(inventory, 500L, 0L, null), listOf(inventory, 700L, 0L, null), listOf(ADJUSTMENT_ACCOUNT, 0L, 1_200L, null)),
            c.entryLines(id),
        )
    }

    @Test
    fun `TC-INV-033-04 internal consumption and an exchange`() {
        val c = company()
        val node = c.base.node("C1", inventory)
        val consumable = c.stocked(fields = """"consumable":true""")
        val consumption =
            c.requested(
                "CONSUMO_INTERNO",
                listOf(AdjLine(consumable, 6_000)),
                extra = """"consumptionAccountId":"${c.account(CONSUMPTION_ACCOUNT)}","costCenterId":"${c.costCenter}"""",
            )
        c.approve(consumption).andExpect(status().isOk)
        assertEquals(
            listOf(listOf(inventory, 0L, 1_260L, null), listOf(CONSUMPTION_ACCOUNT, 1_260L, 0L, null)),
            c.entryLines(consumption),
        )
        assertEquals(
            2L,
            c.count(
                "SELECT count(*) FROM journal_entry_line l JOIN stock_adjustment a ON a.entry_id = l.entry_id WHERE a.id = ? " +
                    "AND l.cost_center_id = a.cost_center_id",
                UUID.fromString(consumption),
            ),
        )

        val supplier = """"supplierId":"${c.supplier()}""""
        // Two sides that differ: the difference on the role's account.
        val out = c.stocked()
        val differ =
            c.requested(
                "CAMBIO_PROVEEDOR",
                listOf(AdjLine(out, 6_000, direction = "SALIDA"), AdjLine(c.product(), 1_000, 2_000, "ENTRADA")),
                extra = supplier,
            )
        c.approve(differ).andExpect(status().isOk)
        assertEquals(
            listOf(listOf(inventory, 0L, 1_260L, null), listOf(inventory, 2_000L, 0L, null), listOf(ADJUSTMENT_ACCOUNT, 0L, 740L, null)),
            c.entryLines(differ),
        )
        // Two sides worth the same: no line on the role's account (A2).
        val equal =
            c.requested(
                "CAMBIO_PROVEEDOR",
                listOf(AdjLine(c.stocked(), 6_000, direction = "SALIDA"), AdjLine(c.product(), 1_000, 1_260, "ENTRADA")),
                extra = supplier,
            )
        c.approve(equal).andExpect(status().isOk)
        assertEquals(listOf(listOf(inventory, 0L, 1_260L, null), listOf(inventory, 1_260L, 0L, null)), c.entryLines(equal))
        // The same values on two business lines: each balances on its own (BR-INV-031).
        val lined =
            c.requested(
                "CAMBIO_PROVEEDOR",
                listOf(AdjLine(c.stocked(node = node), 6_000, direction = "SALIDA"), AdjLine(c.product(), 1_000, 1_260, "ENTRADA")),
                extra = supplier,
            )
        c.approve(lined).andExpect(status().isOk)
        assertEquals(
            listOf(
                listOf(inventory, 0L, 1_260L, c.line),
                listOf(inventory, 1_260L, 0L, null),
                listOf(ADJUSTMENT_ACCOUNT, 1_260L, 0L, c.line),
                listOf(ADJUSTMENT_ACCOUNT, 0L, 1_260L, null),
            ),
            c.entryLines(lined),
        )
        // An exit's value rounds half up (2 cents for 3 units, one unit out: 0.67 is 1), and the last unit takes what is left.
        val odd = c.stocked(quantity = 3_000, value = 2)
        c.approve(c.exit(odd, quantity = 1_000)).andExpect(status().isOk).andExpect(jsonPath("$.valueOut").value(1))
        assertEquals(2_000L to 1L, c.balance(odd))
        val whole = c.stocked(quantity = 3_000, value = 7)
        c.approve(c.exit(whole, quantity = 3_000)).andExpect(status().isOk).andExpect(jsonPath("$.valueOut").value(7))
        assertEquals(0L to 0L, c.balance(whole))
        // An adjustment of no value posts nothing: an exit whose average rounds to nothing.
        val cheap = c.stocked(quantity = 3_000, value = 1)
        val nothing = c.exit(cheap, quantity = 1_000)
        c
            .approve(nothing)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.valueOut").value(0))
            .andExpect(jsonPath("$.entry").doesNotExist())
        assertEquals(2_000L to 1L, c.balance(cheap))
    }

    /** BR-APR-008: the list and the page mark what segregation bars the session from, and the server still refuses. */
    @Test
    fun `TC-INV-030-05 barred marks the adjustments the session requested and still refuses them`() {
        val c = company()
        val p = c.stocked()
        val own = c.exit(p, by = c.approver)
        val theirs = c.exit(p)
        val role = {
            by: TestClient,
            id: String,
            ->
            by.get(ADJUSTMENTS).read<List<String?>>("$.items[?(@.id == '$id')].barred.role").singleOrNull()
        }

        assertEquals("SUBMITTER", role(c.approver, own), "the approver requested it")
        assertNull(role(c.approver, theirs))
        assertNull(role(c.admin, own), "another approver may decide it")
        assertNull(role(c.accountant, own), "without the approving permission the mark is the permission's, not this field's")
        c.approver.get("$ADJUSTMENTS/$own").andExpect(jsonPath("$.barred.role").value("SUBMITTER"))
        c.approve(own, by = c.approver).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        c.reject(own, by = c.approver).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        c.approve(theirs).andExpect(status().isOk)
        assertNull(role(c.approver, theirs), "a decided adjustment waits for nothing")
    }

    @Test
    fun `TC-INV-033-05 the requester cannot approve`() {
        val c = company()
        val p = c.stocked()
        listOf(c.admin, c.approver).forEach { who ->
            val id = c.exit(p, by = who)
            c.approve(id, by = who).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            c.approver
                .get(
                    "$ADJUSTMENTS/$id",
                ).andExpect(jsonPath("$.status").value("PENDIENTE"))
                .andExpect(jsonPath("$.round.status").value("OPEN"))
        }
        assertEquals(0L, c.count("SELECT count(*) FROM stock_movement WHERE document_type = 'STOCK_ADJUSTMENT'"))
        assertEquals(0L, c.count("SELECT count(*) FROM journal_entry WHERE type = 'AJ'"))
    }

    @Test
    fun `TC-INV-033-06 checked again at the approval`() {
        val c = company()
        val p = c.stocked()
        val first = c.exit(p, quantity = 40_000)
        val second = c.exit(p, quantity = 40_000)
        c.approve(first).andExpect(status().isOk)
        c
            .approve(second)
            .expectError(422, "INV_INSUFFICIENT_STOCK")
            .andExpect(jsonPath("$.params.available").value(20_000))

        val inactive = c.stocked()
        val ofInactive = c.exit(inactive)
        c.owner("UPDATE product SET active = false, version = version + 1 WHERE id = '$inactive'")
        c
            .approve(ofInactive)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("lines[0].productId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_INACTIVE"))

        val consumable = c.stocked(fields = """"consumable":true""")
        val consumption =
            c.requested(
                "CONSUMO_INTERNO",
                listOf(AdjLine(consumable, 1_000)),
                extra = """"consumptionAccountId":"${c.account(CONSUMPTION_ACCOUNT)}"""",
            )
        c.owner("UPDATE product SET consumable = false, version = version + 1 WHERE id = '$consumable'")
        c.approve(consumption).expectError(422, "INV_PRODUCT_NOT_FOR_CONSUMPTION")
        listOf(second, ofInactive, consumption).forEach {
            assertEquals("PENDIENTE", c.rows("SELECT status FROM stock_adjustment WHERE id = ?", UUID.fromString(it)).single()["status"])
        }

        val noRole = company(adjustmentRole = false)
        noRole
            .approve(noRole.exit(noRole.stocked()))
            .expectError(422, "INV_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("INVENTORY_ADJUSTMENT"))

        val closed = company()
        val pending = closed.exit(closed.stocked())
        closed.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 " +
                "WHERE year = ${closed.today.year} AND month = ${closed.today.monthValue}",
        )
        closed.approve(pending).expectError(409, "JRN_PERIOD_CLOSED")
        assertEquals(0L, closed.count("SELECT count(*) FROM stock_movement WHERE document_type = 'STOCK_ADJUSTMENT'"))
    }

    @Test
    fun `TC-INV-033-07 wrong status, bad values, stale version, not found, no permission`() {
        val c = company()
        val p = c.stocked()
        val applied = c.exit(p)
        c.approve(applied).andExpect(status().isOk)
        val rejected = c.exit(p)
        c.reject(rejected).andExpect(status().isOk)
        c
            .approve(
                applied,
                version = 2,
            ).expectError(409, "INV_ADJUSTMENT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("APLICADO"))
        c.approve(rejected, version = 2).expectError(409, "INV_ADJUSTMENT_STATUS_INVALID")

        val pending = c.exit(p)
        c.approve(pending, body = """{"lines":[{"lineNo":1,"value":5}]}""").expectError(400, "VALIDATION_FAILED")
        c.approve(pending, version = 0).expectError(412, "VERSION_CONFLICT")
        c.approver.post("$ADJUSTMENTS/$pending/approve").expectError(428, "VERSION_REQUIRED")
        val other = company()
        other.approve(pending).expectError(404, "RESOURCE_NOT_FOUND")
        c.approve(pending, by = c.requester).expectError(403, "AUTH_FORBIDDEN")
        c.approver.get("$ADJUSTMENTS/$pending").andExpect(jsonPath("$.version").value(1))
    }

    @Test
    fun `TC-INV-033-08 the database keeps it`() {
        val c = company()
        val t = c.tenant
        val p = c.stocked()
        val applied = c.exit(p)
        c.approve(applied).andExpect(status().isOk)
        val pending = c.exit(p)

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val error = TestTenants.ownerAttempt(t, *sql)
            assertTrue(error.orEmpty().contains(expect), "expected «$expect», got: $error")
        }

        refused(
            "UPDATE stock_adjustment SET status = 'APLICADO', applied_on = '${c.today}', value_in = 0, value_out = 0, " +
                "updated_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$pending'",
            expect = "APLICADO only with its round approved by the updater",
        )
        refused(
            "UPDATE stock_adjustment_line SET value = value + 1 WHERE adjustment_id = '$applied'",
            expect = "only a pending adjustment's missing value is set, once",
        )
        refused("DELETE FROM stock_adjustment_line WHERE adjustment_id = '$pending'", expect = "a line is never deleted")
        refused(
            "UPDATE stock_adjustment SET notes = 'x', version = version + 1 WHERE id = '$applied'",
            expect = "only the status and the decision's columns change",
        )
        refused(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                "document_id, " +
                "document_number) VALUES ('$t', '$p', '${c.b1}', '${c.today}', 'AJUSTE_SALIDA', 1000, 'STOCK_TRANSFER', " +
                "'${UUID.randomUUID()}', 'TRA-X')",
            expect = "stock_movement_document_kind_ck",
        )
        refused(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                "document_id, " +
                "document_number) SELECT tenant_id, '$p', branch_id, '${c.today}', 'AJUSTE_SALIDA', 5000, 'STOCK_ADJUSTMENT', id, number " +
                "FROM stock_adjustment WHERE id = '$pending'",
            "SET CONSTRAINTS ALL IMMEDIATE",
            expect = "each line moves once on the approval's date",
        )
        // An entry AJ naming an adjustment that does not name it back: the applied one's entry copied, lines and all.
        val forged = UUID.randomUUID()
        val source = "(SELECT entry_id FROM stock_adjustment WHERE id = '$applied')"
        refused(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'AJ' AND year = ${c.today.year}",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose) " +
                "SELECT '$forged', tenant_id, 'AJ-${c.today.year}-' || lpad((SELECT last_value FROM number_sequence " +
                "WHERE type = 'AJ' AND year = ${c.today.year})::text, 6, '0'), type, origin, entry_date, period_id, status, currency, " +
                "total, line_count, reference, created_at, created_by, updated_at, updated_by, document_type, '$pending', " +
                "document_purpose FROM journal_entry WHERE id = $source",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id) " +
                "SELECT tenant_id, '$forged', line_no, account_id, debit, credit, branch_id, cost_center_id FROM journal_entry_line " +
                "WHERE entry_id = $source",
            "SET CONSTRAINTS ALL IMMEDIATE",
            expect = "is that adjustment's entry",
        )
        val round = c.rows("SELECT current_round_id, created_by FROM stock_adjustment WHERE id = ?", UUID.fromString(pending)).single()
        refused(
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "VALUES ('$t', '${round["current_round_id"]}', 'VALIDATE', '${UUID.randomUUID()}', now())",
            expect = "has no validation",
        )
        refused(
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "VALUES ('$t', '${round["current_round_id"]}', 'APPROVE', '${round["created_by"]}', now())",
            expect = "BR-APR-002",
        )
        // The application role writes an adjustment's movement only with its adjustment.
        val error =
            PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                try {
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                        it.setString(1, t.toString())
                        it.execute()
                    }
                    runCatching {
                        connection.createStatement().use {
                            it.execute(
                                "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_in, " +
                                    "value_in, document_type, document_id, document_number) VALUES ('${UUID.randomUUID()}', '$t', '$p', " +
                                    "'${c.b1}', '${c.today}', 'AJUSTE_ENTRADA', 1000, 1, 'STOCK_ADJUSTMENT', '${UUID.randomUUID()}', 'AJI-X')",
                            )
                            it.execute("SET CONSTRAINTS ALL IMMEDIATE")
                        }
                    }.exceptionOrNull()?.message
                } finally {
                    connection.rollback()
                }
            }
        assertTrue(error.orEmpty().contains("needs its adjustment"), error)
        assertEquals(54_000L to 11_340L, c.balance(p))
    }

    @Test
    fun `TC-INV-033-09 two approvals at once`() {
        val c = company()
        val p = c.stocked()
        val ids = listOf(c.exit(p, quantity = 40_000), c.exit(p, quantity = 40_000))
        val approvers = listOf(c.approver, c.admin)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val answers =
            ids.indices
                .map { i ->
                    pool.submit<Int> {
                        start.await()
                        c
                            .approve(ids[i], by = approvers[i])
                            .andReturn()
                            .response.status
                    }
                }.also { start.countDown() }
                .map { it.get(60, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(listOf(200, 422), answers.sorted())
        val (quantity, value) = c.balance(p)
        assertEquals(20_000L, quantity)
        val moved =
            c
                .rows(
                    "SELECT sum(quantity_in - quantity_out) AS q, sum(value_in - value_out) AS v FROM stock_movement WHERE product_id = ?",
                    UUID.fromString(p),
                ).single()
        assertEquals(quantity to value, moved["q"].long() to moved["v"].long())
    }

    @Test
    fun `TC-INV-033-10 an adjustment's movement blocks an opening's load and void`() {
        val c = company()
        val p = c.product()
        val load = c.base.load(listOf(Triple(p, 60_000L, 12_600L)))
        c.approve(c.exit(p)).andExpect(status().isOk)
        c.base.other
            .post("$OPENINGS/$load/void", """{"reason":"Carga equivocada"}""", ifMatch(1))
            .expectError(409, "INV_OPENING_MOVED")
        val entered = c.product()
        c
            .approve(c.requested("SOBRANTE_CONTEO", listOf(AdjLine(entered, 1_000, 100)), extra = """"countReference":"c""""))
            .andExpect(status().isOk)
        c.base.record(c.base.body(listOf(Triple(entered, 1_000L, 100L)))).expectError(409, "INV_OPENING_HAS_MOVEMENTS")
        assertNull(c.rows("SELECT voided_at FROM stock_opening WHERE id = ?", UUID.fromString(load)).single()["voided_at"])
    }
}
