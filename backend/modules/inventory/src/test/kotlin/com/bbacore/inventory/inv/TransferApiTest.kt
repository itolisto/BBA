package com.bbacore.inventory.inv

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.PendingCount
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.pending
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-INV-008..011: stock transfers, authorised in one step by someone else (BR-INV-005, BR-APR-002, ADR-0017 as amended). */
class TransferApiTest : AbstractApiTest() {
    private val path = "/api/v1/stock-transfers"
    private val year get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala"))).year

    @Autowired private lateinit var approvals: Approvals

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    /** UC-REP-004's transfer line for [person] from the engine's read of the open rounds (slice 11a-2). */
    private fun Company.pendingFor(person: TestClient): PendingCount {
        val id = UUID.fromString(person.get("/api/v1/me").read<String>("$.user.id"))
        return tenantTransaction
            .execute(tenant) { approvals.open(setOf(SubjectType.STOCK_TRANSFER), id) }
            .pending(SubjectType.STOCK_TRANSFER, StepKind.APPROVE)
    }

    /**
     * `approval.api.Approvals.open` (slice 11a-2, for UC-REP-004's transfer line): a transfer counts for whoever may authorise it, never
     * for whoever requested it (BR-APR-002), and the authorisation endpoint answers each person as the count says.
     */
    @Test
    fun `the transfers a person may authorise are the ones the endpoint authorises for them`() {
        val co = Company()
        val p = co.stocked()
        val own = co.request(p, 1000, by = co.manager).andExpect(status().isCreated).read<String>("$.id")
        val other = signedIn(co.tenant, PRODUCT_READ, STOCK_READ, TRANSFER_READ, TRANSFER_APPROVE)
        Company().let { it.pending(it.stocked(), 1000) }

        assertEquals(PendingCount(0, 1), co.pendingFor(co.manager))
        assertEquals(PendingCount(1, 1), co.pendingFor(other), "another company's transfer never counts")
        val barred = co.approve(own).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("SUBMITTER", JsonPath.read<String>(barred.body(), "$.params.role"))
        co.approve(own, by = other).andExpect(status().isOk)
        assertEquals(PendingCount(0, 0), co.pendingFor(other))
        assertEquals(PendingCount(0, 0), co.pendingFor(co.manager))
    }

    private inner class Company {
        val c = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }
        val tenant = c.tenant
        val requester = signedIn(tenant, PRODUCT_READ, STOCK_READ, TRANSFER_READ, TRANSFER_CREATE)
        val manager = signedIn(tenant, PRODUCT_READ, STOCK_READ, STOCK_COST_READ, TRANSFER_READ, TRANSFER_CREATE, TRANSFER_APPROVE)

        /** A product with [units] at b1 and [units2] at b2, each at [cost] cents. */
        fun stocked(
            units: Long = 30,
            cost: Long = 100,
            units2: Long = 0,
        ): String {
            val p = c.product()
            c.opening(p, c.b1, units, cost)
            if (units2 > 0) c.opening(p, c.b2, units2, cost)
            return p
        }

        fun request(
            product: String,
            quantity: Long,
            from: UUID = c.b1,
            to: UUID = c.b2,
            by: TestClient = requester,
        ): ResultActions = requestLines(listOf(product to quantity), from, to, by)

        /** A request of several lines, each a product and a quantity (UC-INV-009, revision UX-31). */
        fun requestLines(
            lines: List<Pair<String, Long>>,
            from: UUID = c.b1,
            to: UUID = c.b2,
            by: TestClient = requester,
        ): ResultActions =
            by.post(
                path,
                """{"originBranchId":"$from","destinationBranchId":"$to","lines":[""" +
                    lines.joinToString(",") { (product, quantity) -> """{"productId":"$product","quantity":$quantity}""" } + "]}",
                key(),
            )

        fun pending(
            product: String,
            quantity: Long,
            from: UUID = c.b1,
            to: UUID = c.b2,
        ): String = request(product, quantity, from, to).andExpect(status().isCreated).read("$.id")

        fun version(id: String): Int =
            manager
                .get(path)
                .read<List<Int>>("$.items[?(@.id == '$id')].version")
                .single()

        fun approve(
            id: String,
            by: TestClient = manager,
        ): ResultActions = by.post("$path/$id/approve", null, ifMatch(version(id)))

        fun reject(
            id: String,
            reason: String = "No hay transporte",
            by: TestClient = manager,
        ): ResultActions = by.post("$path/$id/reject", """{"reason":"$reason"}""", ifMatch(version(id)))

        fun quantityAt(
            product: String,
            branch: UUID,
        ): Long =
            (
                TestTenants
                    .query(
                        tenant,
                        "SELECT quantity FROM stock_balance WHERE product_id = ? AND branch_id = ?",
                        UUID.fromString(product),
                        branch,
                    ).singleOrNull()
                    ?.get("quantity") as Long?
            ) ?: 0
    }

    // ---- UC-INV-008 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-008-02 filters, sort and invalid parameters`() {
        val co = Company()
        val p = co.stocked(units = 100)
        val first = co.pending(p, 1000)
        val second = co.pending(p, 2000)
        co.approve(second).andExpect(status().isOk)
        val list = co.manager.get(path).andExpect(status().isOk)
        assertEquals(listOf("TRA-$year-000002", "TRA-$year-000001"), list.read<List<String>>("$.items[*].number"))
        assertEquals(2, list.read<Int>("$.page.total"))
        assertEquals(listOf(first), co.manager.get(path, "status" to "PENDIENTE").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf("TRA-$year-000001", "TRA-$year-000002"),
            co.manager.get(path, "sort" to "number").read<List<String>>("$.items[*].number"),
        )
        assertEquals(
            2,
            co.manager
                .get(path, "q" to "p-1")
                .read<List<Any>>("$.items")
                .size,
        )
        co.manager.get(path, "status" to "OTRO").expectError(400, "QUERY_PARAM_INVALID")
        co.manager.get(path, "sort" to "quantity").expectError(400, "SORT_FIELD_INVALID")
    }

    @Test
    fun `TC-INV-008-03 tenant isolation and no permission`() {
        val a = Company()
        val b = Company()
        a.pending(a.stocked(), 1000)
        assertEquals(
            0,
            b.manager
                .get(path)
                .read<List<Any>>("$.items")
                .size,
        )
        signedIn(a.tenant, PRODUCT_READ).get(path).expectError(403, "AUTH_FORBIDDEN")
    }

    /** BR-APR-008: the list marks what segregation bars the session from (the role), and the server still refuses. */
    @Test
    fun `TC-INV-008-05 barred marks the transfers the session requested and still refuses them`() {
        val co = Company()
        val p = co.stocked(units = 100)
        val own = co.request(p, 1000, by = co.manager).andExpect(status().isCreated).read<String>("$.id")
        val theirs = co.pending(p, 2000)
        val roleOf = {
            by: TestClient,
            id: String,
            ->
            by.get(path).read<List<String?>>("$.items[?(@.id == '$id')].barred.role").singleOrNull()
        }

        assertEquals("SUBMITTER", roleOf(co.manager, own), "the manager requested it")
        assertNull(roleOf(co.manager, theirs), "someone else's transfer may be decided")
        assertNull(roleOf(co.requester, theirs), "no permission to authorise: the permission's reason, not the mark")
        val other = signedIn(co.tenant, PRODUCT_READ, STOCK_READ, TRANSFER_READ, TRANSFER_APPROVE)
        assertNull(roleOf(other, own), "a second manager may decide it")
        co.approve(own).expectError(422, "APR_SEGREGATION_OF_DUTIES") // the mark describes, the server refuses
        co.reject(own).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        co.approve(theirs).andExpect(status().isOk)
        assertNull(roleOf(co.manager, theirs), "a decided transfer is waiting for nothing")
    }

    // ---- UC-INV-009 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-009-02 request opens a round, number, audit`() {
        val co = Company()
        val p = co.stocked()
        val created = co.request(p, 5000).andExpect(status().isCreated)
        assertEquals("TRA-$year-000001", created.read<String>("$.number"))
        assertEquals("PENDIENTE", created.read<String>("$.status"))
        assertNull(created.read<Any?>("$.value"))
        assertNull(created.read<Any?>("$.decidedBy"))
        val id = UUID.fromString(created.read("$.id"))
        val round =
            TestTenants.query(co.tenant, "SELECT subject_type, status FROM approval_round WHERE subject_id = ?", id).single()
        assertEquals("STOCK_TRANSFER", round["subject_type"])
        assertEquals("OPEN", round["status"])
        assertEquals(1, auditEvents(co.tenant, "stock_transfer.create").size)
        assertEquals(30000, co.quantityAt(p, co.c.b1), "a request moves nothing")
    }

    @Test
    fun `TC-INV-009-03 same branch, service, inactive, unknown references`() {
        val co = Company()
        val p = co.stocked()
        assertEquals(
            listOf("destinationBranchId"),
            co.request(p, 1000, co.c.b1, co.c.b1).expectError(400, "VALIDATION_FAILED").fieldNames(),
        )
        val service = co.c.product(""""kind":"SERVICIO"""")
        assertEquals(listOf("REFERENCE_NOT_ALLOWED"), co.request(service, 1000).expectError(400, "VALIDATION_FAILED").fieldCodes())
        com.bbacore.testsupport.TestDimensions
            .setActive(co.tenant, "branch", co.c.b3, false)
        assertEquals(listOf("REFERENCE_INACTIVE"), co.request(p, 1000, to = co.c.b3).expectError(400, "VALIDATION_FAILED").fieldCodes())
        val unknown = co.request(UUID.randomUUID().toString(), 1000, to = UUID.randomUUID()).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("REFERENCE_NOT_FOUND", "REFERENCE_NOT_FOUND"), unknown.fieldCodes())
        co.request(p, 0).expectError(400, "VALIDATION_FAILED")
        co.requester
            .post(path, """{"originBranchId":"x","lines":[{"productId":"$p","quantity":1.5}]}""", key())
            .expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-INV-009-04 insufficient stock at the origin`() {
        val co = Company()
        val p = co.stocked(units = 3)
        val refused = co.request(p, 3500).expectError(422, "INV_INSUFFICIENT_STOCK")
        assertEquals(3000, JsonPath.read<Number>(refused.body(), "$.params.available").toInt())
        assertEquals(3500, JsonPath.read<Number>(refused.body(), "$.params.requested").toInt())
        assertEquals("0101", JsonPath.read<String>(refused.body(), "$.params.branch"))
        co.request(p, 3000, from = co.c.b2, to = co.c.b1).expectError(422, "INV_INSUFFICIENT_STOCK")
    }

    @Test
    fun `TC-INV-009-05 idempotent replay, TC-INV-009-06 no permission`() {
        val co = Company()
        val p = co.stocked()
        val body = """{"originBranchId":"${co.c.b1}","destinationBranchId":"${co.c.b2}","lines":[{"productId":"$p","quantity":1000}]}"""
        val k = key()
        val first = co.requester.post(path, body, k).andExpect(status().isCreated)
        val again = co.requester.post(path, body, k).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.number"), again.read<String>("$.number"))
        assertEquals(1, co.manager.get(path).read<Int>("$.page.total"))
        signedIn(co.tenant, TRANSFER_READ).post(path, body, key()).expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-INV-010 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-010-02 moves stock at average cost`() {
        val co = Company()
        val p = co.c.product()
        co.c.opening(p, co.c.b1, 3, 100)
        co.c.opening(p, co.c.b1, 3, 101) // 6 units worth 603 cents: the average is not whole
        val id = co.pending(p, 4000)
        val done = co.approve(id).andExpect(status().isOk)
        assertEquals("COMPLETADO", done.read<String>("$.status"))
        assertEquals(402, done.read<Int>("$.value"), "round(603 × 4 / 6) = 402")
        assertNotNull(done.read<String>("$.completedOn"))
        assertEquals("TRA-$year-000001", done.read<String>("$.number"))
        assertNotNull(done.read<String>("$.decidedBy.id"))
        assertEquals(2000, co.quantityAt(p, co.c.b1))
        assertEquals(4000, co.quantityAt(p, co.c.b2))
        val out = co.manager.get("/api/v1/products/$p/movements", "branchId" to co.c.b1.toString()).read<Map<String, Any?>>("$.items[0]")
        assertEquals("TRASPASO_SALIDA", out["kind"])
        assertEquals(402, out["valueOut"].long()?.toInt())
        assertEquals(201, out["balanceValue"].long()?.toInt())
        val into = co.manager.get("/api/v1/products/$p/movements", "branchId" to co.c.b2.toString()).read<Map<String, Any?>>("$.items[0]")
        assertEquals("TRASPASO_ENTRADA", into["kind"])
        assertEquals(402, into["valueIn"].long()?.toInt())
        assertEquals("TRA-$year-000001", into["documentNumber"])
        // The last outflow takes the whole remaining value.
        co.approve(co.pending(p, 2000)).andExpect(status().isOk)
        assertEquals(0, co.quantityAt(p, co.c.b1))
        val value =
            TestTenants.query(
                co.tenant,
                "SELECT value FROM stock_balance WHERE product_id = ? AND branch_id = ?",
                UUID.fromString(p),
                co.c.b1,
            )
        assertEquals(0L, value.single()["value"])
        val hidden = co.requester.get(path, "status" to "COMPLETADO").andExpect(status().isOk)
        assertNull(hidden.read<List<Any?>>("$.items[*].value").first(), "a completed transfer's value needs stock_cost.read")
        val event = auditEvents(co.tenant, "stock_transfer.approve").first()
        assertEquals("WARNING", event.severity)
        // C-003: the stored balances agree with the kardex.
        assertEquals(emptyList<Any>(), TestTenants.query(co.tenant, "SELECT * FROM stock_balance_drift()"))
        // A second outflow for a completed transfer is refused (one movement of each kind per transfer).
        val done2 = UUID.fromString(done.read<String>("$.id"))
        val again =
            runCatching {
                TestTenants.asOwner(co.tenant) {
                    it.createStatement().execute(
                        "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, " +
                            "document_type, document_id, document_number) VALUES ('${co.tenant}', '$p', '${co.c.b2}', " +
                            // The transfer's own date, not CURRENT_DATE: the database's day is UTC's, a day ahead of Guatemala's after 18:00.
                            "(SELECT completed_on FROM stock_transfer WHERE id = '$done2'), " +
                            "'TRASPASO_ENTRADA', 1000, 1, 'STOCK_TRANSFER', '$done2', 'TRA-$year-000001')",
                    )
                }
            }.exceptionOrNull() as SQLException?
        assertEquals("23505", again?.sqlState)
    }

    @Test
    fun `TC-INV-010-03 requester cannot authorise`() {
        val co = Company()
        val p = co.stocked()
        val id = co.pending(p, 1000)
        val refused = co.approve(id, by = co.requester).expectError(403, "AUTH_FORBIDDEN")
        assertEquals("stock_transfer.approve", JsonPath.read<String>(refused.body(), "$.params.permission"))
        // A manager who requested it is barred by segregation, and so is the administrator.
        val own = co.request(p, 1000, by = co.manager).andExpect(status().isCreated).read<String>("$.id")
        val barred = co.approve(own).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("SUBMITTER", JsonPath.read<String>(barred.body(), "$.params.role"))
        val adminOwn = co.request(p, 1000, by = co.c.admin).andExpect(status().isCreated).read<String>("$.id")
        co.approve(adminOwn, by = co.c.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        co.reject(adminOwn, by = co.c.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals(30000, co.quantityAt(p, co.c.b1))
    }

    @Test
    fun `TC-INV-010-04 insufficient stock at authorisation`() {
        val co = Company()
        val p = co.stocked(units = 5)
        val first = co.pending(p, 4000)
        val second = co.pending(p, 4000)
        co.approve(first).andExpect(status().isOk)
        co.approve(second).expectError(422, "INV_INSUFFICIENT_STOCK")
        assertEquals(1000, co.quantityAt(p, co.c.b1))
        val list = co.manager.get(path, "status" to "PENDIENTE").andExpect(status().isOk)
        assertEquals(listOf(second), list.read<List<String>>("$.items[*].id"), "still pending, its round still open")
        val round = TestTenants.query(co.tenant, "SELECT status FROM approval_round WHERE subject_id = ?", UUID.fromString(second)).single()
        assertEquals("OPEN", round["status"])
    }

    @Test
    fun `TC-INV-010-05 wrong status, stale and missing version, not found, no permission`() {
        val co = Company()
        val p = co.stocked()
        val id = co.pending(p, 1000)
        co.manager.post("$path/$id/approve", null, ifMatch(9)).expectError(412, "VERSION_CONFLICT")
        co.manager.post("$path/$id/approve").expectError(428, "VERSION_REQUIRED")
        co.approve(id).andExpect(status().isOk)
        val again = co.approve(id).expectError(409, "INV_TRANSFER_STATUS_INVALID")
        assertEquals("COMPLETADO", JsonPath.read<String>(again.body(), "$.params.status"))
        Company().manager.post("$path/$id/approve", null, ifMatch(2)).expectError(404, "RESOURCE_NOT_FOUND")
        co.manager.post("$path/nope/approve", null, ifMatch(1)).expectError(404, "RESOURCE_NOT_FOUND")
    }

    /** The SQLState of [sql] run as the application role with the tenant bound, or null when it succeeds. Always rolled back. */
    private fun asApp(
        tenant: UUID,
        sql: String,
    ): String? =
        com.bbacore.testsupport.PostgresTestContainer.appConnection().use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, tenant.toString())
                    it.execute()
                }
                runCatching {
                    connection.createStatement().use {
                        it.execute(
                            sql,
                        )
                    }
                }.exceptionOrNull()?.let { (it as SQLException).sqlState }
            } finally {
                connection.rollback()
            }
        }

    @Test
    fun `TC-INV-010-06 the database keeps the stock`() {
        val co = Company()
        val p = co.stocked(units = 2)
        val service = co.c.product(""""kind":"SERVICIO"""")
        val t = co.tenant
        val b1 = co.c.b1

        fun movement(
            product: String,
            extra: String = "",
            date: String = "2026-03-01",
            quantityOut: Long = 1000,
        ) = "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
            "document_id, document_number$extra) VALUES ('$t', '$product', '$b1', DATE '$date', 'TRASPASO_SALIDA', $quantityOut, " +
            "'STOCK_TRANSFER', gen_random_uuid(), 'TRA-X'${if (extra.isEmpty()) "" else ", 999"})"
        assertNull(asApp(t, movement(p)), "the statement passes; its transfer is checked at commit (below)")
        assertEquals("23514", asApp(t, movement(p, quantityOut = 3000)), "BR-INV-002: an overdraft")
        assertEquals("23514", asApp(t, movement(p, date = "2025-12-31")), "BR-INV-009: before the last movement")
        assertEquals("23514", asApp(t, movement(service)), "BR-INV-003: a service")
        assertEquals("42501", asApp(t, movement(p, extra = ", value_out")), "the outflow's value is the trigger's")
        assertEquals("42501", asApp(t, movement(p, extra = ", sequence")), "the sequence is the trigger's")
        assertEquals("42501", asApp(t, "UPDATE stock_balance SET quantity = 999999 WHERE product_id = '$p'"), "balances are read only")
        assertEquals("42501", asApp(t, "UPDATE stock_movement SET quantity_in = 1 WHERE product_id = '$p'"))
        assertEquals("42501", asApp(t, "DELETE FROM stock_movement WHERE product_id = '$p'"))
        assertEquals(
            "23514",
            asApp(
                t,
                "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
                    "VALUES ('$t', '$p', '$b1', DATE '2026-03-01', 'APERTURA', 1000, 1)",
            ),
            "an opening is the seeds' only",
        )
        // An INSERT that ON CONFLICT skips writes no balance (db-reviewer B1): the stored balance follows only inserted movements.
        val existing =
            TestTenants
                .query(
                    t,
                    "SELECT id FROM stock_movement WHERE product_id = ? AND branch_id = ?",
                    UUID.fromString(p),
                    b1,
                ).single()["id"]
        assertNull(
            asApp(
                t,
                "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                    "document_id, document_number) VALUES ('$existing', '$t', '$p', '$b1', DATE '2026-03-01', 'TRASPASO_SALIDA', 2000, " +
                    "'STOCK_TRANSFER', gen_random_uuid(), 'TRA-X') ON CONFLICT DO NOTHING; " +
                    "DO $$ BEGIN IF (SELECT quantity FROM stock_balance WHERE product_id = '$p' AND branch_id = '$b1') <> 2000 THEN " +
                    "RAISE EXCEPTION 'balance moved' USING ERRCODE = 'P0001'; END IF; END $$",
            ),
            "the skipped insert left the balance as it was",
        )
        // A movement for no completed transfer is refused when the transaction commits (BR-INV-005).
        val orphan =
            com.bbacore.testsupport.PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                connection.createStatement().use { it.execute("SELECT set_config('app.tenant_id', '$t', true)") }
                runCatching {
                    connection.createStatement().use { it.execute(movement(p)) }
                    connection.commit()
                }.exceptionOrNull()
                    .also { connection.rollback() }
            }
        assertEquals("23514", (orphan as SQLException?)?.sqlState)
        // Even as the owner a movement is never changed, and a transfer never jumps to COMPLETADO.
        val id = co.pending(p, 1000)
        val owner =
            runCatching {
                TestTenants.asOwner(
                    t,
                ) { it.createStatement().executeUpdate("UPDATE stock_movement SET quantity_in = quantity_in WHERE product_id = '$p'") }
            }
        assertEquals("23514", (owner.exceptionOrNull() as SQLException?)?.sqlState)
        assertEquals(
            "23514",
            asApp(
                t,
                "UPDATE stock_transfer SET status = 'COMPLETADO', value = 0, completed_on = DATE '2026-03-01', " +
                    "version = version + 1 WHERE id = '$id'",
            ),
        )
        assertEquals(2000, co.quantityAt(p, b1))
        // Another product's movements cannot complete the transfer: the guard compares the product, number and date too.
        val other = co.stocked(units = 5)
        val round =
            TestTenants
                .query(
                    t,
                    "SELECT current_round_id FROM stock_transfer WHERE id = ?",
                    UUID.fromString(id),
                ).single()["current_round_id"]
        val wrong =
            com.bbacore.testsupport.PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                try {
                    connection.createStatement().use { st ->
                        st.execute("SELECT set_config('app.tenant_id', '$t', true)")
                        st.execute(
                            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                                "VALUES ('$t', '$round', 'APPROVE', '${UUID.randomUUID()}', now())",
                        )
                        st.execute(
                            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, " +
                                "document_type, document_id, document_number) " +
                                "VALUES ('$t', '$other', '$b1', CURRENT_DATE, 'TRASPASO_SALIDA', 1000, " +
                                "'STOCK_TRANSFER', '$id', 'TRA-$year-000001')",
                        )
                        st.execute(
                            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, " +
                                "document_type, document_id, document_number) VALUES ('$t', '$other', '${co.c.b2}', CURRENT_DATE, " +
                                "'TRASPASO_ENTRADA', 1000, 100, 'STOCK_TRANSFER', '$id', 'TRA-$year-000001')",
                        )
                    }
                    runCatching {
                        connection.createStatement().use { st ->
                            st.execute(
                                "UPDATE stock_transfer SET status = 'COMPLETADO', value = 100, completed_on = CURRENT_DATE, " +
                                    "version = version + 1, updated_at = now() WHERE id = '$id'",
                            )
                        }
                    }.exceptionOrNull()?.let { (it as SQLException).sqlState }
                } finally {
                    connection.rollback()
                }
            }
        assertEquals("23514", wrong)
    }

    @Test
    fun `TC-INV-010-07 two opposite transfers at once`() {
        val co = Company()
        val p = co.stocked(units = 10, units2 = 10)
        repeat(3) {
            val there = co.pending(p, 1000, co.c.b1, co.c.b2)
            val back = co.pending(p, 1000, co.c.b2, co.c.b1)
            val versions = listOf(there to co.version(there), back to co.version(back))
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)
            val results =
                versions.map { (id, version) ->
                    pool.submit<Int> {
                        start.await()
                        co.manager
                            .post("$path/$id/approve", null, ifMatch(version))
                            .andReturn()
                            .response.status
                    }
                }
            start.countDown()
            assertEquals(listOf(200, 200), results.map { it.get(30, TimeUnit.SECONDS) })
            pool.shutdown()
        }
        assertEquals(10000, co.quantityAt(p, co.c.b1))
        assertEquals(10000, co.quantityAt(p, co.c.b2))
    }

    @Test
    fun `TC-INV-010-08 the step count of ADR-0017`() {
        val co = Company()
        val id = co.pending(co.stocked(), 1000)
        val round = TestTenants.query(co.tenant, "SELECT id FROM approval_round WHERE subject_id = ?", UUID.fromString(id)).single()["id"]
        val actor = UUID.randomUUID()

        fun step(
            roundId: Any?,
            kind: String,
            who: UUID = actor,
        ) = asApp(
            co.tenant,
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${co.tenant}', '$roundId', '$kind', '$who', now())",
        )
        assertEquals("23514", step(round, "VALIDATE"), "a transfer round has no validation")
        val submitter =
            TestTenants
                .query(
                    co.tenant,
                    "SELECT actor_id FROM approval_step WHERE round_id = ?",
                    round,
                ).single()["actor_id"] as UUID
        assertEquals("23514", step(round, "APPROVE", submitter), "the submitter cannot approve")
        assertNull(step(round, "APPROVE"), "someone else approves in one step")
        // A supplier round still needs its validation, whatever the caller writes.
        val supplierRound = UUID.randomUUID()
        val subject = UUID.randomUUID()
        val outcome =
            com.bbacore.testsupport.PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                try {
                    connection.createStatement().use { s ->
                        s.execute("SELECT set_config('app.tenant_id', '${co.tenant}', true)")
                        s.execute(
                            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                                "VALUES ('$supplierRound', '${co.tenant}', 'SUPPLIER', '$subject', 1, now())",
                        )
                        s.execute(
                            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                                "VALUES ('${co.tenant}', '$supplierRound', 'SUBMIT', '${UUID.randomUUID()}', now())",
                        )
                    }
                    runCatching {
                        connection.createStatement().use { s ->
                            s.execute(
                                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                                    "VALUES ('${co.tenant}', '$supplierRound', 'APPROVE', '$actor', now())",
                            )
                        }
                    }.exceptionOrNull()?.let { (it as SQLException).sqlState }
                } finally {
                    connection.rollback()
                }
            }
        assertEquals("23514", outcome, "a supplier round is never one-step")
    }

    // ---- UC-INV-011 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-011-02 reject with a reason`() {
        val co = Company()
        val p = co.stocked()
        val id = co.pending(p, 1000)
        val rejected = co.reject(id, "Sin transporte esta semana").andExpect(status().isOk)
        assertEquals("RECHAZADO", rejected.read<String>("$.status"))
        assertEquals("Sin transporte esta semana", rejected.read<String>("$.rejectionReason"))
        assertNotNull(rejected.read<String>("$.decidedAt"))
        assertEquals(30000, co.quantityAt(p, co.c.b1))
        assertEquals(0, co.quantityAt(p, co.c.b2))
        val event = auditEvents(co.tenant, "stock_transfer.reject").single()
        assertEquals("WARNING", event.severity)
        assertTrue(event.after!!.contains("Sin transporte"))
    }

    @Test
    fun `TC-INV-011-03 requester cannot, reason required, wrong status`() {
        val co = Company()
        val p = co.stocked()
        val own = co.request(p, 1000, by = co.manager).andExpect(status().isCreated).read<String>("$.id")
        co.reject(own).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        val id = co.pending(p, 1000)
        co.manager.post("$path/$id/reject", """{"reason":"  "}""", ifMatch(1)).expectError(400, "VALIDATION_FAILED")
        co.manager.post("$path/$id/reject", "{}", ifMatch(1)).expectError(400, "VALIDATION_FAILED")
        co.reject(id).andExpect(status().isOk)
        co.reject(id).expectError(409, "INV_TRANSFER_STATUS_INVALID")
        co.approve(id).expectError(409, "INV_TRANSFER_STATUS_INVALID")
        co.requester.post("$path/$id/reject", """{"reason":"x"}""", ifMatch(2)).expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-INV-008..011 and UC-INV-044, revision UX-31: several lines ---------------------------------------------------------

    /** The detail of a transfer (UC-INV-044) as [by] reads it. */
    private fun Company.detail(
        id: String,
        by: TestClient = manager,
    ): ResultActions = by.get("$path/$id")

    @Test
    fun `TC-INV-009-07 several lines`() {
        val co = Company()
        val p1 = co.stocked()
        val p2 = co.stocked(units = 10)
        val created = co.requestLines(listOf(p1 to 6000L, p2 to 2500L)).andExpect(status().isCreated)
        assertEquals("TRA-$year-000001", created.read<String>("$.number"))
        assertEquals(2, created.read<Int>("$.lineCount"))
        assertEquals(6000, created.read<Int>("$.firstLine.quantity"))
        assertEquals(p1, created.read<String>("$.firstLine.product.id"))
        assertNull(created.read<Any?>("$.value"))
        assertEquals("OPEN", created.read<String>("$.round.status"))
        assertEquals(1, created.read<Int>("$.round.number"))
        val id = created.read<String>("$.id")
        val detail = co.detail(id).andExpect(status().isOk)
        assertEquals(listOf(1, 2), detail.read<List<Int>>("$.lines[*].lineNo"))
        assertEquals(listOf(p1, p2), detail.read<List<String>>("$.lines[*].product.id"))
        assertEquals(listOf(6000, 2500), detail.read<List<Int>>("$.lines[*].quantity"))
        val event = auditEvents(co.tenant, "stock_transfer.create").single()
        assertTrue(event.after!!.contains("6000") && event.after!!.contains("2500"), "one event holds both lines")
        assertEquals(0, TestTenants.query(co.tenant, "SELECT 1 FROM stock_movement WHERE document_type = 'STOCK_TRANSFER'").size)
        assertEquals(30000, co.quantityAt(p1, co.c.b1), "a request moves nothing")
        // One request one number.
        assertEquals("TRA-$year-000002", co.requestLines(listOf(p1 to 1000L)).andExpect(status().isCreated).read<String>("$.number"))
    }

    @Test
    fun `TC-INV-009-08 the lines' limits`() {
        val co = Company()
        val p = co.stocked()
        val service = co.c.product(""""kind":"SERVICIO"""")
        val line = """{"productId":"$p","quantity":1000}"""

        fun post(lines: String) =
            co.requester.post(path, """{"originBranchId":"${co.c.b1}","destinationBranchId":"${co.c.b2}",$lines}""", key())

        fun errors(lines: String) = post(lines).expectError(400, "VALIDATION_FAILED").let { it.fieldNames().zip(it.fieldCodes()) }
        assertEquals(listOf("lines" to "OUT_OF_RANGE"), errors(""""lines":[]"""))
        assertEquals(listOf("lines" to "OUT_OF_RANGE"), errors(""""lines":[${(1..101).joinToString(",") { line }}]"""))
        assertEquals(listOf("lines[1].productId" to "NOT_UNIQUE"), errors(""""lines":[$line,$line]"""))
        assertEquals(listOf("productId" to "UNKNOWN_FIELD"), errors(""""productId":"$p","lines":[$line]"""))
        assertEquals(listOf("lines[0].quantity" to "OUT_OF_RANGE"), errors(""""lines":[{"productId":"$p","quantity":0}]"""))
        assertEquals(
            listOf("lines[1].productId" to "REFERENCE_NOT_ALLOWED"),
            errors(""""lines":[$line,{"productId":"$service","quantity":1000}]"""),
        )
        assertEquals(listOf("lines" to "REQUIRED"), errors(""""x":null""").filter { it.first == "lines" })
        // Nothing above took a number: this is the first; and exactly 100 lines is the most a transfer takes.
        assertEquals("TRA-$year-000001", co.detail(co.pending(p, 1000)).andExpect(status().isOk).read<String>("$.number"))
        val hundred = (1..100).map { co.stocked(units = 1) }
        val full = co.requestLines(hundred.map { it to 1000L }).andExpect(status().isCreated)
        assertEquals(100, full.read<Int>("$.lineCount"))
        assertEquals(100, co.detail(full.read("$.id")).read<List<Any>>("$.lines").size)
    }

    @Test
    fun `TC-INV-009-09 one short line refuses all`() {
        val co = Company()
        val p1 = co.stocked()
        val p2 = co.stocked(units = 2)
        val refused = co.requestLines(listOf(p1 to 6000L, p2 to 2500L)).expectError(422, "INV_INSUFFICIENT_STOCK")
        assertEquals(2000, JsonPath.read<Number>(refused.body(), "$.params.available").toInt())
        assertEquals(2500, JsonPath.read<Number>(refused.body(), "$.params.requested").toInt())
        assertEquals(0, co.manager.get(path).read<Int>("$.page.total"))
        assertEquals(
            "TRA-$year-000001",
            co.requestLines(listOf(p1 to 6000L, p2 to 2000L)).andExpect(status().isCreated).read<String>("$.number"),
        )
    }

    @Test
    fun `TC-INV-010-09 several lines move together`() {
        val co = Company()
        val p1 = co.c.product()
        co.c.opening(p1, co.c.b1, 6, 100)
        val p2 = co.c.product()
        co.c.opening(p2, co.c.b1, 5, 200)
        val id = co.requestLines(listOf(p1 to 3000L, p2 to 2000L)).andExpect(status().isCreated).read<String>("$.id")
        val done = co.approve(id).andExpect(status().isOk)
        assertEquals("COMPLETADO", done.read<String>("$.status"))
        assertEquals(300 + 400, done.read<Int>("$.value"), "the sum of the lines")
        assertEquals("APPROVED", done.read<String>("$.round.status"))
        assertEquals(3000, co.quantityAt(p1, co.c.b1))
        assertEquals(3000, co.quantityAt(p1, co.c.b2))
        assertEquals(3000, co.quantityAt(p2, co.c.b1))
        assertEquals(2000, co.quantityAt(p2, co.c.b2))
        val movements =
            TestTenants.query(
                co.tenant,
                "SELECT kind, document_number FROM stock_movement WHERE document_type = 'STOCK_TRANSFER'",
            )
        assertEquals(4, movements.size)
        assertEquals(setOf("TRA-$year-000001"), movements.map { it["document_number"] }.toSet())
        val detail = co.detail(id).andExpect(status().isOk)
        assertEquals(listOf(300, 400), detail.read<List<Int>>("$.lines[*].value"))
        assertEquals(700, detail.read<Int>("$.value"))
        assertEquals(listOf("SUBMIT", "APPROVE"), detail.read<List<String>>("$.round.steps[*].kind"))
        val event = auditEvents(co.tenant, "stock_transfer.approve").single()
        assertTrue(event.after!!.contains("300") && event.after!!.contains("400") && event.after!!.contains("700"))
        assertEquals(emptyList<Any>(), TestTenants.query(co.tenant, "SELECT * FROM stock_balance_drift()"))
    }

    @Test
    fun `TC-INV-010-10 one short line stops all`() {
        val co = Company()
        val p1 = co.stocked()
        val p2 = co.stocked(units = 5)
        val first = co.requestLines(listOf(p1 to 1000L, p2 to 4000L)).andExpect(status().isCreated).read<String>("$.id")
        val second = co.requestLines(listOf(p1 to 1000L, p2 to 4000L)).andExpect(status().isCreated).read<String>("$.id")
        co.approve(first).andExpect(status().isOk)
        val refused = co.approve(second).expectError(422, "INV_INSUFFICIENT_STOCK")
        assertEquals(1000, JsonPath.read<Number>(refused.body(), "$.params.available").toInt())
        assertEquals(29000, co.quantityAt(p1, co.c.b1), "the first line of the refused transfer did not move")
        assertEquals(4, TestTenants.query(co.tenant, "SELECT 1 FROM stock_movement WHERE document_type = 'STOCK_TRANSFER'").size)
        assertEquals("PENDIENTE", co.detail(second).read<String>("$.status"))
        assertEquals("OPEN", co.detail(second).read<String>("$.round.status"))
    }

    @Test
    fun `TC-INV-010-12 a transfer approved twice moves its stock once`() {
        val co = Company()
        val p1 = co.stocked(units = 30)
        val p2 = co.stocked(units = 30)
        val lines = listOf(p1 to 6000L, p2 to 2500L)

        fun movements(id: String) =
            TestTenants.query(co.tenant, "SELECT kind FROM stock_movement WHERE document_id = ?::uuid ORDER BY kind, product_id", id).size

        // Repeated: the second approval finds it decided and writes nothing.
        val repeated = co.requestLines(lines).andExpect(status().isCreated).read<String>("$.id")
        val version = co.version(repeated)
        co.manager.post("$path/$repeated/approve", null, ifMatch(version)).andExpect(status().isOk)
        co.manager.post("$path/$repeated/approve", null, ifMatch(version)).expectError(412, "VERSION_CONFLICT")
        co.approve(repeated).expectError(409, "INV_TRANSFER_STATUS_INVALID")
        assertEquals(24000, co.quantityAt(p1, co.c.b1))
        assertEquals(6000, co.quantityAt(p1, co.c.b2))
        assertEquals(4, movements(repeated))

        // At once: one of the two answers 200, the other is refused; the stock moves once.
        repeat(3) {
            val id = co.requestLines(listOf(p1 to 1000L, p2 to 1000L)).andExpect(status().isCreated).read<String>("$.id")
            val current = co.version(id)
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)
            val results =
                (1..2).map {
                    pool.submit<Int> {
                        start.await()
                        co.manager
                            .post("$path/$id/approve", null, ifMatch(current))
                            .andReturn()
                            .response.status
                    }
                }
            start.countDown()
            val statuses = results.map { it.get(30, TimeUnit.SECONDS) }.sorted()
            pool.shutdown()
            assertEquals(200, statuses[0], "one approval wins: $statuses")
            assertTrue(statuses[1] in listOf(409, 412), "the other is refused with a code, never a 500: $statuses")
            assertEquals(4, movements(id))
        }
        assertEquals(21000, co.quantityAt(p1, co.c.b1))
        assertEquals(9000, co.quantityAt(p1, co.c.b2))
        assertEquals(24500, co.quantityAt(p2, co.c.b1))
    }

    @Test
    fun `TC-INV-010-13 the database stops a second movement of one transfer line`() {
        val co = Company()
        val p = co.stocked(units = 30)
        val id = co.pending(p, 6000)
        co.approve(id).andExpect(status().isOk)
        // `stock_movement_transfer_uq` (one movement per transfer, product and kind) holds even for the owner.
        val duplicate =
            runCatching {
                TestTenants.asOwner(co.tenant) {
                    it.createStatement().executeUpdate(
                        "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                            "document_id, document_number) SELECT tenant_id, product_id, branch_id, movement_date, kind, 1000, " +
                            "document_type, document_id, document_number FROM stock_movement " +
                            "WHERE document_id = '$id'::uuid AND kind = 'TRASPASO_SALIDA'",
                    )
                }
            }.exceptionOrNull()
        assertEquals("23505", (duplicate as SQLException?)?.sqlState, duplicate?.message)
        assertTrue(duplicate!!.message!!.contains("stock_movement_transfer_uq"), duplicate.message)
        assertEquals(24000, co.quantityAt(p, co.c.b1))
    }

    @Test
    fun `TC-INV-009-11 a product twice in one request is refused with a code, never a 500`() {
        val co = Company()
        val p = co.stocked()
        val twice = co.requestLines(listOf(p to 1000L, p to 2000L)).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("lines[1].productId"), twice.fieldNames())
        assertEquals(listOf("NOT_UNIQUE"), twice.fieldCodes())
        // The refusal wrote nothing and took no number; the table's own unique key is the second line of defence.
        assertEquals(0, TestTenants.query(co.tenant, "SELECT 1 FROM stock_transfer_line").size)
        val q = co.stocked()
        val id = co.requestLines(listOf(p to 1000L, q to 1000L)).andExpect(status().isCreated).read<String>("$.id")
        assertEquals("TRA-$year-000001", co.detail(id).andExpect(status().isOk).read<String>("$.number"))
        val duplicate =
            runCatching {
                TestTenants.asOwner(co.tenant) {
                    it.createStatement().executeUpdate(
                        "INSERT INTO stock_transfer_line (tenant_id, transfer_id, line_no, product_id, quantity) " +
                            "SELECT tenant_id, transfer_id, 2, product_id, 1000 FROM stock_transfer_line " +
                            "WHERE transfer_id = '$id'::uuid AND line_no = 1",
                    )
                }
            }.exceptionOrNull()
        assertEquals("23505", (duplicate as SQLException?)?.sqlState, duplicate?.message)
    }

    @Test
    fun `TC-INV-010-11 opposite transfers with shared products`() {
        val co = Company()
        val p1 = co.stocked(units = 10, units2 = 10)
        val p2 = co.stocked(units = 10, units2 = 10)
        repeat(3) {
            val there =
                co
                    .requestLines(
                        listOf(p1 to 1000L, p2 to 1000L),
                        co.c.b1,
                        co.c.b2,
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            val back =
                co
                    .requestLines(
                        listOf(p2 to 1000L, p1 to 1000L),
                        co.c.b2,
                        co.c.b1,
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            val versions = listOf(there to co.version(there), back to co.version(back))
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)
            val results =
                versions.map { (id, version) ->
                    pool.submit<Int> {
                        start.await()
                        co.manager
                            .post("$path/$id/approve", null, ifMatch(version))
                            .andReturn()
                            .response.status
                    }
                }
            start.countDown()
            assertEquals(listOf(200, 200), results.map { it.get(30, TimeUnit.SECONDS) })
            pool.shutdown()
        }
        assertEquals(10000, co.quantityAt(p1, co.c.b1))
        assertEquals(10000, co.quantityAt(p2, co.c.b2))
    }

    @Test
    fun `TC-INV-008-04 the list shows the line count and the first line, and searches every line`() {
        val co = Company()
        val p1 = co.stocked()
        val p2 = co.stocked()
        co.requestLines(listOf(p1 to 1000L, p2 to 2000L)).andExpect(status().isCreated)
        val list = co.manager.get(path).andExpect(status().isOk)
        assertEquals(2, list.read<List<Int>>("$.items[*].lineCount").single())
        assertEquals(p1, list.read<List<String>>("$.items[*].firstLine.product.id").single())
        assertEquals(1000, list.read<List<Int>>("$.items[*].firstLine.quantity").single())
        // The second line's product is found too.
        val name = co.manager.get("/api/v1/products/$p2").read<String>("$.code")
        assertEquals(
            1,
            co.manager
                .get(path, "q" to name)
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            co.manager
                .get(path, "q" to "no-such-product")
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-INV-044-02 the transfer's page`() {
        val co = Company()
        val p1 = co.stocked()
        val p2 = co.stocked()
        val id = co.requestLines(listOf(p1 to 1000L, p2 to 2000L)).andExpect(status().isCreated).read<String>("$.id")
        val pending = co.detail(id).andExpect(status().isOk)
        assertEquals("\"1\"", pending.andReturn().response.getHeader("ETag"))
        assertEquals(listOf(null, null), pending.read<List<Any?>>("$.lines[*].value"))
        assertNull(pending.read<Any?>("$.value"))
        assertEquals(listOf("SUBMIT"), pending.read<List<String>>("$.round.steps[*].kind"))
        co.approve(id).andExpect(status().isOk)
        val done = co.detail(id).andExpect(status().isOk)
        assertEquals(listOf(100, 200), done.read<List<Int>>("$.lines[*].value"))
        assertEquals(300, done.read<Int>("$.value"))
        // Without stock_cost.read no value shows, and the round's steps still do.
        val blind = co.detail(id, by = co.requester).andExpect(status().isOk)
        assertEquals(listOf(null, null), blind.read<List<Any?>>("$.lines[*].value"))
        assertNull(blind.read<Any?>("$.value"))
        assertEquals(2, blind.read<List<String>>("$.round.steps[*].kind").size)
    }

    @Test
    fun `TC-INV-044-04 not found, parameter, no permission, TC-INV-044-05 tenant isolation`() {
        val a = Company()
        val b = Company()
        val id = a.pending(a.stocked(), 1000)
        a.detail(UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
        a.detail("abc").expectError(404, "RESOURCE_NOT_FOUND")
        a.manager.get("$path/$id", "x" to "1").expectError(400, "QUERY_PARAM_INVALID")
        val refused = signedIn(a.tenant, PRODUCT_READ).get("$path/$id").expectError(403, "AUTH_FORBIDDEN")
        assertEquals("stock_transfer.read", JsonPath.read<String>(refused.body(), "$.params.permission"))
        b.detail(id).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-INV-043-01 the database keeps the lines`() {
        val co = Company()
        val p1 = co.stocked()
        val p2 = co.stocked()
        val id = co.requestLines(listOf(p1 to 1000L, p2 to 1000L)).andExpect(status().isCreated).read<String>("$.id")
        val t = co.tenant

        fun owner(sql: String): String? =
            runCatching {
                TestTenants.asOwner(
                    t,
                ) { it.createStatement().executeUpdate(sql) }
            }.exceptionOrNull()?.let { (it as SQLException).sqlState }
        assertEquals("23514", owner("DELETE FROM stock_transfer_line WHERE transfer_id = '$id'"), "a line is never deleted")
        assertEquals("42501", asApp(t, "UPDATE stock_transfer_line SET quantity = 5 WHERE transfer_id = '$id'"), "only a value is written")
        assertEquals(
            "23505",
            asApp(
                t,
                "INSERT INTO stock_transfer_line (tenant_id, transfer_id, line_no, product_id, quantity) VALUES ('$t', '$id', 2, '$p1', 1)",
            ),
            "a slot is taken once",
        )
        assertEquals(
            "23514",
            asApp(
                t,
                "INSERT INTO stock_transfer_line (tenant_id, transfer_id, line_no, product_id, quantity) VALUES ('$t', '$id', 3, '$p1', 1)",
            ),
            "no slot beyond line_count",
        )
        assertNull(
            owner("UPDATE stock_transfer_line SET value = 7 WHERE transfer_id = '$id' AND line_no = 1"),
            "a pending line is valued once",
        )
        assertEquals("23514", owner("UPDATE stock_transfer_line SET value = 8 WHERE transfer_id = '$id' AND line_no = 1"))
        assertEquals("23514", owner("UPDATE stock_transfer_line SET quantity = 8 WHERE transfer_id = '$id' AND line_no = 2"))
    }
}
