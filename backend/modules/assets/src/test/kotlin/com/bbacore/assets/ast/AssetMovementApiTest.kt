package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal const val ASSET_MOVE = "fixed_asset.move"

/** UC-AST-011..014 (slice 19b stage 1): an asset's transfer, requested and approved or rejected by another (BR-AST-014, BR-AST-016). */
class AssetMovementApiTest : AbstractApiTest() {
    private val movements = "/api/v1/fixed-asset-movements"
    private val assets = "/api/v1/fixed-assets"

    @BeforeEach
    fun midJune() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
    }

    private inner class Movers {
        val c = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }
        val requester: TestClient = signedIn(c.tenant, ASSET_READ, ASSET_MOVE)
        val approver: TestClient = signedIn(c.tenant, ASSET_READ, ASSET_MOVE)
        val reader: TestClient = signedIn(c.tenant, ASSET_READ)

        fun transfer(
            asset: UUID,
            branch: UUID = c.b2,
            costCenter: UUID = c.cc03,
            custodian: String? = null,
            reason: String = "Reasignado a Xela",
            by: TestClient = requester,
        ) = by.post(
            movements,
            """{"assetId":"$asset","kind":"TRASLADO","reason":"$reason","toBranchId":"$branch","toCostCenterId":"$costCenter"""" +
                (custodian?.let { ""","toCustodian":"$it"""" } ?: "") + "}",
            key(),
        )

        fun requested(
            asset: UUID,
            custodian: String? = null,
        ): String = transfer(asset, custodian = custodian).andExpect(status().isCreated).read("$.id")

        fun movementRow(
            id: String,
            columns: String,
        ): Map<String, Any?> =
            TestTenants.query(c.tenant, "SELECT $columns FROM fixed_asset_movement WHERE id = ?", UUID.fromString(id)).single()
    }

    // ---- UC-AST-011 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-011-01 a transfer requested`() {
        val m = Movers()
        val id = m.c.asset(custodian = "Contabilidad")
        m
            .transfer(id, custodian = "Operaciones Xela")
            .andExpect(status().isCreated)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.code").value("MAF-2026-000001"))
            .andExpect(jsonPath("$.kind").value("TRASLADO"))
            .andExpect(jsonPath("$.status").value("PENDIENTE"))
            .andExpect(jsonPath("$.asset.id").value(id.toString()))
            .andExpect(jsonPath("$.from.branch.code").value("0101"))
            .andExpect(jsonPath("$.from.costCenter.code").value("01"))
            .andExpect(jsonPath("$.from.custodian").value("Contabilidad"))
            .andExpect(jsonPath("$.to.branch.code").value("0201"))
            .andExpect(jsonPath("$.to.costCenter.code").value("03"))
            .andExpect(jsonPath("$.to.custodian").value("Operaciones Xela"))
            .andExpect(jsonPath("$.reason").value("Reasignado a Xela"))
            .andExpect(jsonPath("$.mayDecide").value(false))
            .andExpect(jsonPath("$.barredReason").value("REQUESTER"))
            .andExpect(jsonPath("$.effectiveDate").value(nullValue()))
        // The asset has not moved; its round is open, submitted by the requester.
        assertEquals(m.c.b1, m.c.row(id, "branch_id")["branch_id"])
        val round =
            TestTenants
                .query(m.c.tenant, "SELECT status, step_count FROM approval_round WHERE subject_type = 'FIXED_ASSET_MOVEMENT'")
                .single()
        assertEquals("OPEN", round["status"])
        assertEquals(1, (round["step_count"] as Number).toInt())
        val events = auditEvents(m.c.tenant, "fixed_asset_movement.request")
        assertEquals(1, events.size)
        assertTrue(events[0].after!!.contains("\"assetCode\": \"AF-2026-000001\""), events[0].after)
    }

    @Test
    fun `TC-AST-011-02 validation`() {
        val m = Movers()
        val id = m.c.asset()
        val tooLong = "x".repeat(501)
        listOf(
            """{"kind":"TRASLADO","reason":"x","toBranchId":"${m.c.b2}","toCostCenterId":"${m.c.cc03}"}""" to ("assetId" to "REQUIRED"),
            """{"assetId":"$id","kind":"PRESTAMO","reason":"x","toBranchId":"${m.c.b2}","toCostCenterId":"${m.c.cc03}"}""" to
                ("kind" to "NOT_ALLOWED_VALUE"),
            """{"assetId":"$id","kind":"TRASLADO","toBranchId":"${m.c.b2}","toCostCenterId":"${m.c.cc03}"}""" to ("reason" to "REQUIRED"),
            """{"assetId":"$id","kind":"TRASLADO","reason":"x","toCostCenterId":"${m.c.cc03}"}""" to ("toBranchId" to "REQUIRED"),
            """{"assetId":"$id","kind":"TRASLADO","reason":"x","toBranchId":"${m.c.b2}"}""" to ("toCostCenterId" to "REQUIRED"),
            """{"assetId":"$id","kind":"TRASLADO","reason":"$tooLong","toBranchId":"${m.c.b2}","toCostCenterId":"${m.c.cc03}"}""" to
                ("reason" to "TOO_LONG"),
            """{"assetId":"$id","kind":"TRASLADO","reason":"x","toBranchId":"${m.c.b2}","toCostCenterId":"${m.c.cc03}","code":"MAF"}""" to
                ("code" to "UNKNOWN_FIELD"),
        ).forEach { (body, error) ->
            m.requester
                .post(movements, body, key())
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.fieldErrors[?(@.field == '${error.first}')].code", hasItem(error.second)))
        }
        assertEquals(0, TestTenants.query(m.c.tenant, "SELECT id FROM fixed_asset_movement").size)
    }

    @Test
    fun `TC-AST-011-03 the destination's references`() {
        val m = Movers()
        val id = m.c.asset()
        TestDimensions.setActive(m.c.tenant, "cost_center", m.c.cc06, false)
        m
            .transfer(id, branch = UUID.randomUUID(), costCenter = m.c.cc06)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'toBranchId')].code", hasItem("REFERENCE_NOT_FOUND")))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'toCostCenterId')].code", hasItem("REFERENCE_INACTIVE")))
    }

    @Test
    fun `TC-AST-011-04 the same location`() {
        val m = Movers()
        val id = m.c.asset(branch = m.c.b1, costCenter = m.c.cc01)
        m
            .transfer(id, branch = m.c.b1, costCenter = m.c.cc01)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("AST_TRANSFER_SAME_LOCATION"))
        // Another cost centre at the same branch is a transfer.
        m.transfer(id, branch = m.c.b1, costCenter = m.c.cc03).andExpect(status().isCreated)
    }

    @Test
    fun `TC-AST-011-05 only an ACTIVO asset`() {
        val m = Movers()
        val voided = m.c.asset()
        m.c.owner(
            "UPDATE fixed_asset SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '$voided'",
        )
        m
            .transfer(voided)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("ANULADO"))
        m.transfer(UUID.randomUUID()).andExpect(status().isNotFound)
        // A pending asset (an invoice's, not yet completed) answers the same.
        val k = InvoiceCompany { tenant, perms -> signedIn(tenant, *perms) }
        val invoice = k.invoice(listOf(k.assetLine(1, 560_000)), LocalDate.of(2026, 6, 10))
        val pending = k.assetsOf(invoice).single()["id"] as UUID
        signedIn(k.tenant, ASSET_READ, ASSET_MOVE)
            .post(
                movements,
                """{"assetId":"$pending","kind":"TRASLADO","reason":"x","toBranchId":"${k.c.b2}","toCostCenterId":"${k.c.cc03}"}""",
                key(),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("PENDIENTE"))
    }

    @Test
    fun `TC-AST-011-06 a movement already waiting`() {
        val m = Movers()
        val id = m.c.asset()
        val first = m.requested(id)
        m
            .transfer(id, by = m.approver)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_PENDING"))
            .andExpect(jsonPath("$.params.movementId").value(first))
            .andExpect(jsonPath("$.params.code").value("MAF-2026-000001"))
    }

    @Test
    fun `TC-AST-011-07 the permission`() {
        val m = Movers()
        val id = m.c.asset()
        m.transfer(id, by = m.reader).andExpect(status().isForbidden)
        m.transfer(id, by = m.c.admin).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-AST-011-08 another company's asset`() {
        val m = Movers()
        val other = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }
        val theirs = other.asset()
        m.transfer(theirs).andExpect(status().isNotFound)
        m.transfer(m.c.asset(), branch = other.b2).andExpect(status().isBadRequest)
    }

    @Test
    fun `TC-AST-011-09 a replayed key`() {
        val m = Movers()
        val id = m.c.asset()
        val headers = key()
        val body =
            """{"assetId":"$id","kind":"TRASLADO","reason":"Reasignado","toBranchId":"${m.c.b2}","toCostCenterId":"${m.c.cc03}"}"""
        val first =
            m.requester
                .post(movements, body, headers)
                .andExpect(status().isCreated)
                .read("$.id")
        m.requester
            .post(movements, body, headers)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.id").value(first))
        m.requester
            .post(movements, body.replace("Reasignado", "Otro"), headers)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
        assertEquals(1, TestTenants.query(m.c.tenant, "SELECT id FROM fixed_asset_movement").size)
    }

    @Test
    fun `TC-AST-011-10 the database refuses a movement out of its shape, whoever writes it`() {
        val m = Movers()
        val id = m.c.asset(custodian = "Contabilidad")
        val user = UUID.randomUUID()

        fun attempt(
            status: String = "PENDIENTE",
            fromBranch: UUID = m.c.b1,
            toBranch: UUID = m.c.b2,
            toCenter: UUID = m.c.cc03,
            custodian: String = "'Contabilidad'",
            ownRound: Boolean = true,
        ): String? {
            val movement = UUID.randomUUID()
            val round = UUID.randomUUID()
            val subject = if (ownRound) movement else UUID.randomUUID()
            return TestTenants.ownerAttempt(
                m.c.tenant,
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, status, opened_at) " +
                    "VALUES ('$round', '${m.c.tenant}', 'FIXED_ASSET_MOVEMENT', '$subject', 1, 'OPEN', now())",
                "INSERT INTO approval_step (id, tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${UUID.randomUUID()}', '${m.c.tenant}', '$round', 'SUBMIT', '$user', now())",
                "INSERT INTO fixed_asset_movement (id, tenant_id, code, asset_id, kind, status, reason, round_id, requested_by, " +
                    "requested_at, from_branch_id, from_cost_center_id, from_custodian, to_branch_id, to_cost_center_id, created_by) " +
                    "VALUES ('$movement', '${m.c.tenant}', 'MAF-2026-00000${(1..9).random()}', '$id', 'TRASLADO', '$status', 'x', " +
                    "'$round', '$user', now(), '$fromBranch', '${m.c.cc01}', $custodian, '$toBranch', '$toCenter', '$user')",
            )
        }
        // The shape the service writes passes (ownerAttempt rolls every attempt back).
        assertEquals(null, attempt())
        val refusals =
            listOf(
                attempt(status = "APROBADO"),
                attempt(fromBranch = m.c.b2),
                attempt(custodian = "NULL"),
                attempt(toBranch = m.c.b1, toCenter = m.c.cc01),
                attempt(ownRound = false),
            )
        assertTrue(refusals.all { it != null }, refusals.toString())
    }

    // ---- UC-AST-012 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-012-01 the default order and who may decide`() {
        val m = Movers()
        val a1 = m.c.asset()
        val a2 = m.c.asset()
        val first = m.requested(a1)
        clock.setTo(Instant.parse("2026-06-15T18:05:00Z"))
        val second = m.requested(a2)
        m.approver
            .get(movements)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].id").value(second))
            .andExpect(jsonPath("$.items[1].id").value(first))
            .andExpect(jsonPath("$.items[0].mayDecide").value(true))
            .andExpect(jsonPath("$.items[0].barredReason").value(nullValue()))
            .andExpect(jsonPath("$.page.total").value(2))
        m.requester
            .get(movements)
            .andExpect(jsonPath("$.items[0].mayDecide").value(false))
            .andExpect(jsonPath("$.items[0].barredReason").value("REQUESTER"))
        m.reader
            .get(movements)
            .andExpect(jsonPath("$.items[0].mayDecide").value(false))
            .andExpect(jsonPath("$.items[0].barredReason").value("PERMISSION"))
        // A tie on the request time is broken by the id, the larger first.
        clock.setTo(Instant.parse("2026-06-15T18:10:00Z"))
        // PostgreSQL orders uuids byte by byte, which is their hex text's order.
        val tied = listOf(m.requested(m.c.asset()), m.requested(m.c.asset())).sortedDescending()
        m.approver
            .get(movements)
            .andExpect(jsonPath("$.items[0].id").value(tied[0]))
            .andExpect(jsonPath("$.items[1].id").value(tied[1]))
            .andExpect(jsonPath("$.items[2].id").value(second))
        m.approver
            .get(movements, "sort" to "code")
            .andExpect(jsonPath("$.items[0].code").value("MAF-2026-000001"))
        // A decided movement carries no bar.
        m.approver.post("$movements/$first/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        m.requester
            .get(movements, "status" to "APROBADO")
            .andExpect(jsonPath("$.items[0].mayDecide").value(false))
            .andExpect(jsonPath("$.items[0].barredReason").value(nullValue()))
    }

    @Test
    fun `TC-AST-012-02 filters`() {
        val m = Movers()
        val a1 = m.c.asset()
        val a2 = m.c.asset(branch = m.c.b2, costCenter = m.c.cc03)
        val first = m.requested(a1)
        val second = m.transfer(a2, branch = m.c.b2, costCenter = m.c.cc06).andExpect(status().isCreated).read("$.id")
        m.approver.post("$movements/$first/reject", """{"reason":"No procede"}""", mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        m.reader
            .get(movements, "status" to "PENDIENTE")
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].id").value(second))
        m.reader
            .get(movements, "status" to "PENDIENTE", "status" to "RECHAZADO", "kind" to "TRASLADO")
            .andExpect(jsonPath("$.items.length()").value(2))
        m.reader
            .get(movements, "assetId" to a1.toString())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].status").value("RECHAZADO"))
            .andExpect(jsonPath("$.items[0].rejectReason").value("No procede"))
        // The branch of the origin or of the destination: both go to 0201.
        m.reader.get(movements, "branchId" to m.c.b2.toString()).andExpect(jsonPath("$.items.length()").value(2))
        m.reader.get(movements, "branchId" to m.c.b1.toString()).andExpect(jsonPath("$.items.length()").value(1))
        m.reader.get(movements, "from" to "2026-06-15", "to" to "2026-06-15").andExpect(jsonPath("$.items.length()").value(2))
        m.reader.get(movements, "from" to "2026-06-16").andExpect(jsonPath("$.items.length()").value(0))
        listOf("status" to "X", "kind" to "BAJA_X", "assetId" to "x", "from" to "2026-13-01", "to" to "2026-06-01").forEach {
            val query = if (it.first == "to") arrayOf("from" to "2026-06-15", it) else arrayOf(it)
            m.reader
                .get(movements, *query)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(it.first))
        }
    }

    @Test
    fun `TC-AST-012-03 an invalid sort field`() {
        val m = Movers()
        m.reader
            .get(movements, "sort" to "reason")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("SORT_FIELD_INVALID"))
    }

    @Test
    fun `TC-AST-012-04 another company's movements`() {
        val m = Movers()
        m.requested(m.c.asset())
        val other = Movers()
        other.reader
            .get(movements)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(0))
        other.reader.get(movements, "assetId" to m.c.asset().toString()).andExpect(jsonPath("$.items.length()").value(0))
    }

    @Test
    fun `TC-AST-002-11 and TC-AST-003-08 an asset's waiting movement and its movements`() {
        val m = Movers()
        val id = m.c.asset()
        val other = m.c.asset()
        val movement = m.requested(id)
        m.reader
            .get(assets, "sort" to "code")
            .andExpect(jsonPath("$.items[0].pendingMovement.id").value(movement))
            .andExpect(jsonPath("$.items[0].pendingMovement.code").value("MAF-2026-000001"))
            .andExpect(jsonPath("$.items[0].pendingMovement.kind").value("TRASLADO"))
            .andExpect(jsonPath("$.items[1].pendingMovement").value(nullValue()))
        m.approver
            .get("$assets/$id")
            .andExpect(jsonPath("$.pendingMovement.id").value(movement))
            .andExpect(jsonPath("$.movements.length()").value(1))
            .andExpect(jsonPath("$.movements[0].mayDecide").value(true))
        m.approver.post("$movements/$movement/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        m.reader
            .get("$assets/$id")
            .andExpect(jsonPath("$.pendingMovement").value(nullValue()))
            .andExpect(jsonPath("$.branch.code").value("0201"))
            .andExpect(jsonPath("$.movements[0].status").value("APROBADO"))
            .andExpect(jsonPath("$.movements[0].effectiveDate").value("2026-06-15"))
        m.reader.get("$assets/$other").andExpect(jsonPath("$.movements.length()").value(0))
    }

    // ---- UC-AST-013 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-013-01 a transfer approved moves the asset`() {
        val m = Movers()
        val id = m.c.asset(custodian = "Contabilidad", businessLine = m.c.line01)
        val movement = m.requested(id, custodian = "Operaciones Xela")
        m.approver
            .post("$movements/$movement/approve", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("APROBADO"))
            .andExpect(jsonPath("$.effectiveDate").value("2026-06-15"))
            .andExpect(jsonPath("$.decidedBy").value(m.c.idOf(m.approver).toString()))
            .andExpect(jsonPath("$.mayDecide").value(false))
        val row = m.c.row(id, "branch_id, cost_center_id, custodian, business_line_id, last_movement_id, version")
        assertEquals(m.c.b2, row["branch_id"])
        assertEquals(m.c.cc03, row["cost_center_id"])
        assertEquals("Operaciones Xela", row["custodian"])
        assertEquals(m.c.line01, row["business_line_id"])
        assertEquals(UUID.fromString(movement), row["last_movement_id"])
        assertEquals(2L, row["version"])
        val events = auditEvents(m.c.tenant, "fixed_asset_movement.approve")
        assertEquals(1, events.size)
        assertTrue(events[0].before!!.contains("\"custodian\": \"Contabilidad\""), events[0].before)
        assertTrue(events[0].after!!.contains("\"custodian\": \"Operaciones Xela\""), events[0].after)
        // Without a custodian the asset keeps its own; a second transfer back to the origin.
        val back = m.transfer(id, branch = m.c.b1, costCenter = m.c.cc01).andExpect(status().isCreated).read("$.id")
        m.approver.post("$movements/$back/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        val after = m.c.row(id, "branch_id, custodian, last_movement_id")
        assertEquals(m.c.b1, after["branch_id"])
        assertEquals("Operaciones Xela", after["custodian"])
        assertEquals(UUID.fromString(back), after["last_movement_id"])
    }

    @Test
    fun `TC-AST-013-02 the requester does not decide`() {
        val m = Movers()
        val movement = m.requested(m.c.asset())
        m.requester
            .post("$movements/$movement/approve", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        m.requester
            .post("$movements/$movement/reject", """{"reason":"No"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
        m.reader.post("$movements/$movement/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isForbidden)
        assertEquals("PENDIENTE", m.movementRow(movement, "status")["status"])
    }

    @Test
    fun `TC-AST-013-03 versions`() {
        val m = Movers()
        val movement = m.requested(m.c.asset())
        m.approver
            .post("$movements/$movement/approve", null, mapOf("If-Match" to "\"7\""))
            .andExpect(status().isPreconditionFailed)
            .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        m.approver
            .post("$movements/$movement/approve")
            .andExpect(status().isPreconditionRequired)
            .andExpect(jsonPath("$.code").value("VERSION_REQUIRED"))
    }

    @Test
    fun `TC-AST-013-04 a decided movement`() {
        val m = Movers()
        val movement = m.requested(m.c.asset())
        m.approver.post("$movements/$movement/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        m.approver
            .post("$movements/$movement/approve", null, mapOf("If-Match" to "\"2\""))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("APROBADO"))
        m.approver
            .post("$movements/$movement/reject", """{"reason":"Tarde"}""", mapOf("If-Match" to "\"2\""))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_STATUS_INVALID"))
    }

    @Test
    fun `TC-AST-013-05 a destination inactivated since the request`() {
        val m = Movers()
        val movement = m.requested(m.c.asset())
        TestDimensions.setActive(m.c.tenant, "branch", m.c.b2, false)
        m.approver
            .post("$movements/$movement/approve", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("toBranchId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_INACTIVE"))
        assertEquals("PENDIENTE", m.movementRow(movement, "status")["status"])
        // It is rejected instead.
        m.approver
            .post(
                "$movements/$movement/reject",
                """{"reason":"Sucursal cerrada"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
    }

    @Test
    fun `TC-AST-013-06 the database moves an asset only by its approved transfer, whoever writes it`() {
        val m = Movers()
        val id = m.c.asset()
        // A direct move, with no movement.
        val direct =
            TestTenants.ownerAttempt(
                m.c.tenant,
                "UPDATE fixed_asset SET branch_id = '${m.c.b2}', version = version + 1 WHERE id = '$id'",
            )
        assertTrue(direct != null && direct.contains("moves only by an approved transfer"), direct)
        // A pending movement named by the asset.
        val movement = m.requested(id)
        val pending =
            TestTenants.ownerAttempt(
                m.c.tenant,
                "UPDATE fixed_asset SET branch_id = '${m.c.b2}', cost_center_id = '${m.c.cc03}', last_movement_id = '$movement', " +
                    "version = version + 1 WHERE id = '$id'",
            )
        assertTrue(pending != null && pending.contains("applies to its ACTIVO asset when it is approved"), pending)
        // The movement approved with its round still open.
        val open =
            TestTenants.ownerAttempt(
                m.c.tenant,
                "UPDATE fixed_asset_movement SET status = 'APROBADO', decided_by = '${UUID.randomUUID()}', decided_at = now(), " +
                    "effective_date = current_date, version = version + 1 WHERE id = '$movement'",
            )
        assertTrue(open != null && open.contains("its decision is its round's"), open)
        // Approved, but somewhere other than its destination; or approved without moving the asset (the deferred check).
        m.approver.post("$movements/$movement/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        val elsewhere =
            TestTenants.ownerAttempt(
                m.c.tenant,
                "UPDATE fixed_asset SET branch_id = '${m.c.b1}', version = version + 1 WHERE id = '$id'",
            )
        assertTrue(elsewhere != null && elsewhere.contains("moves only by an approved transfer"), elsewhere)
        // The movement applied again in a later transaction (not decided in it).
        val second = m.transfer(id, branch = m.c.b1, costCenter = m.c.cc01).andExpect(status().isCreated).read("$.id")
        m.approver.post("$movements/$second/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        val replay =
            TestTenants.ownerAttempt(
                m.c.tenant,
                "UPDATE fixed_asset SET branch_id = '${m.c.b2}', cost_center_id = '${m.c.cc03}', last_movement_id = '$movement', " +
                    "version = version + 1 WHERE id = '$id'",
            )
        assertTrue(replay != null && replay.contains("applies to its ACTIVO asset when it is approved"), replay)
        val third = m.transfer(id).andExpect(status().isCreated).read("$.id")
        val round = m.movementRow(third, "round_id")["round_id"]
        val decider = UUID.randomUUID()
        val unapplied =
            TestTenants.ownerAttempt(
                m.c.tenant,
                "INSERT INTO approval_step (id, tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${UUID.randomUUID()}', '${m.c.tenant}', '$round', 'APPROVE', '$decider', now())",
                "UPDATE fixed_asset_movement SET status = 'APROBADO', decided_by = '$decider', decided_at = now(), " +
                    "effective_date = current_date, version = version + 1 WHERE id = '$third'",
                "SET CONSTRAINTS ALL IMMEDIATE",
            )
        assertTrue(unapplied != null && unapplied.contains("an approved movement is applied to its asset"), unapplied)

        // A transfer that names no custodian keeps the asset's: approved and applied with the custodian changed, refused; without, passes.
        fun applied(custodian: String) =
            TestTenants.ownerAttempt(
                m.c.tenant,
                "INSERT INTO approval_step (id, tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${UUID.randomUUID()}', '${m.c.tenant}', '$round', 'APPROVE', '$decider', now())",
                "UPDATE fixed_asset_movement SET status = 'APROBADO', decided_by = '$decider', decided_at = now(), " +
                    "effective_date = current_date, version = version + 1 WHERE id = '$third'",
                "UPDATE fixed_asset SET branch_id = '${m.c.b2}', cost_center_id = '${m.c.cc03}', custodian = $custodian, " +
                    "last_movement_id = '$third', version = version + 1 WHERE id = '$id'",
            )
        val custodianChanged = applied("'Otro custodio'")
        assertTrue(custodianChanged != null && custodianChanged.contains("from its origin to its destination"), custodianChanged)
        assertEquals(null, applied("custodian"))
        assertEquals(m.c.b1, m.c.row(id, "branch_id")["branch_id"])
    }

    @Test
    fun `TC-AST-013-07 and TC-AST-014-03 another company's movement`() {
        val m = Movers()
        val movement = m.requested(m.c.asset())
        val other = Movers()
        other.approver.post("$movements/$movement/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isNotFound)
        other.approver
            .post("$movements/$movement/reject", """{"reason":"x"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isNotFound)
        m.approver.post("$movements/not-an-id/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isNotFound)
    }

    // ---- UC-AST-014 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-014-01 a transfer rejected`() {
        val m = Movers()
        val id = m.c.asset()
        val movement = m.requested(id)
        m.approver
            .post("$movements/$movement/reject", """{"reason":" El activo sigue en uso "}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("RECHAZADO"))
            .andExpect(jsonPath("$.rejectReason").value("El activo sigue en uso"))
            .andExpect(jsonPath("$.effectiveDate").value(nullValue()))
        val row = m.c.row(id, "branch_id, last_movement_id, version")
        assertEquals(m.c.b1, row["branch_id"])
        assertEquals(null, row["last_movement_id"])
        assertEquals(1L, row["version"])
        assertEquals(1, auditEvents(m.c.tenant, "fixed_asset_movement.reject").size)
        val round = TestTenants.query(m.c.tenant, "SELECT status FROM approval_round WHERE subject_id = ?", UUID.fromString(movement))
        assertEquals("REJECTED", round.single()["status"])
        // Requested again (BR-AST-016: a new movement, never a second round).
        m.transfer(id).andExpect(status().isCreated).andExpect(jsonPath("$.code").value("MAF-2026-000002"))
    }

    @Test
    fun `TC-AST-014-02 the reason`() {
        val m = Movers()
        val movement = m.requested(m.c.asset())
        listOf("{}" to "REQUIRED", """{"reason":"   "}""" to "REQUIRED", """{"reason":"${"x".repeat(501)}"}""" to "TOO_LONG").forEach {
            m.approver
                .post("$movements/$movement/reject", it.first, mapOf("If-Match" to "\"1\""))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value(it.second))
        }
    }

    // ---- the voids an asset's waiting movement holds -----------------------------------------------------------------------------

    @Test
    fun `TC-AST-005-17 an opening asset is not voided while a movement waits`() {
        val m = Movers()
        val id = m.c.asset()
        val movement = m.requested(id)
        m.c.admin
            .patch("$assets/$id", """{"status":"ANULADO","reason":"Cargado por error"}""", "\"1\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_PENDING"))
            .andExpect(jsonPath("$.params.movementId").value(movement))
        // Its other data still changes (BR-AST-016).
        m.c.admin
            .patch("$assets/$id", """{"custodian":"Bodega"}""", "\"1\"")
            .andExpect(status().isOk)
        val direct =
            TestTenants.ownerAttempt(
                m.c.tenant,
                "UPDATE fixed_asset SET status = 'ANULADO', void_reason = 'x', voided_at = now(), version = version + 1 WHERE id = '$id'",
            )
        assertTrue(direct != null && direct.contains("not voided while a movement of it waits"), direct)
    }

    @Test
    fun `TC-AST-004-10 and TC-PAY-004-19 an invoice whose asset has a movement waiting is not voided`() {
        val k = InvoiceCompany { tenant, perms -> signedIn(tenant, *perms) }
        val invoice = k.invoice(listOf(k.assetLine(1, 560_000)), LocalDate.of(2026, 6, 10))
        val id = k.assetsOf(invoice).single()["id"] as UUID
        val comp = k.c.classes.getValue("COMP")
        val body = """{"classId":"$comp","branchId":"${k.c.b1}","costCenterId":"${k.c.cc06}","startMonth":"2026-07"}"""
        k.c.admin
            .post("$assets/$id/complete", body, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        val requester = signedIn(k.tenant, ASSET_READ, ASSET_MOVE)
        val movement =
            requester
                .post(
                    movements,
                    """{"assetId":"$id","kind":"TRASLADO","reason":"x","toBranchId":"${k.c.b2}","toCostCenterId":"${k.c.cc03}"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        k
            .void(invoice)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_PENDING"))
            .andExpect(jsonPath("$.params.code").value("MAF-2026-000001"))
        // Decided first, the invoice voids with its asset.
        signedIn(k.tenant, ASSET_READ, ASSET_MOVE)
            .post("$movements/$movement/reject", """{"reason":"Factura a anular"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        k.void(invoice).andExpect(status().isOk)
        assertEquals("ANULADO", k.assetsOf(invoice).single()["status"])
    }
}
