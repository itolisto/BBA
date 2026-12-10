package com.bbacore.assets.ast

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.sales.api.FixedAssetSales
import com.bbacore.sales.api.SaleAssetLine
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 19c stage 1: the sale of a fixed asset, the asset's side. An authorisation of a sale (a movement of kind `VENTA` with its
 * lowest unit price), requested and approved in one step by another holder of `fixed_asset.move` (UC-AST-011, UC-AST-013); a sale
 * invoice uses it through `sales.api.FixedAssetSales` (BR-AST-017, BR-AST-018): the disposal entry `BAJ`, the asset `VENDIDO`, and
 * the sale's void giving the asset back. Since stage 2 each sale is a real one: issued through `POST /sales` (a stub certifier
 * certifies it at once, `sales` has none and `integrations` is above `assets`) and voided through `POST /sales/{id}/void`; `prepare`
 * is read alone as the sale reads it. Clock 2026-06-15, 2026 open.
 */
@Import(StubCertifierConfig::class)
class AssetSaleApiTest : AbstractApiTest() {
    private val movements = "/api/v1/fixed-asset-movements"
    private val runs = "/api/v1/depreciation-runs"

    @Autowired private lateinit var sales: FixedAssetSales

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @BeforeEach
    fun midJune() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
    }

    /** An [AssetCompany] with 2026 open, the roles of a sale's disposal on V41's accounts, a requester, an approver and a runner. */
    private inner class Sales(
        role: Boolean = true,
    ) {
        val c = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }
        val tenant: UUID get() = c.tenant
        val requester: TestClient = signedIn(c.tenant, ASSET_READ, ASSET_MOVE)
        val approver: TestClient = signedIn(c.tenant, ASSET_READ, ASSET_MOVE)
        var runner: TestClient = signedIn(c.tenant, ASSET_READ, DEP_POST, DEP_VOID)
        val approverId: UUID = c.idOf(approver)
        val desk = SaleDesk(c) { tenant, perms -> signedIn(tenant, *perms) }

        init {
            LedgerSeed.openYear(c.tenant, 2026)
            if (role) {
                c.owner(
                    "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', 'ASSET_SALE_COST', " +
                        "'${c.chart.getValue("511020801")}')",
                )
            }
        }

        /** A COMP asset (cost 1 200 000, quota 33 330) whose opening amount covers through May 2026: June is its first month. */
        fun asset(businessLine: UUID? = null): UUID =
            c.asset(cost = 1_200_000, accumulated = 500_000, through = "2026-05", businessLine = businessLine)

        fun generate(month: Int): UUID =
            UUID.fromString(runner.post(runs, """{"year":2026,"month":$month}""", key()).andExpect(status().isCreated).read("$.id"))

        fun authorize(
            asset: UUID,
            price: Long = 700_000,
            by: TestClient = requester,
        ): ResultActions =
            by.post(
                movements,
                """{"assetId":"$asset","kind":"VENTA","reason":"Se vende por obsolescencia","price":$price}""",
                key(),
            )

        fun approve(
            id: String,
            version: Int = 1,
            by: TestClient = approver,
        ): ResultActions = by.post("$movements/$id/approve", "", mapOf("If-Match" to "\"$version\""))

        /** An authorisation requested at [price] and approved by another holder; its id. */
        fun authorized(
            asset: UUID,
            price: Long = 700_000,
        ): String {
            val id = authorize(asset, price).andExpect(status().isCreated).read("$.id")
            approve(id).andExpect(status().isOk)
            return id
        }

        fun query(
            sql: String,
            vararg params: Any?,
        ) = TestTenants.query(c.tenant, sql, *params)

        /** `FixedAssetSales.prepare` as the sale does it, in its own transaction. */
        fun prepare(
            vararg lines: Pair<UUID, Long>,
            date: String = "2026-06-15",
        ) = tenantTransaction.execute(tenant) { sales.prepare(lines.map { SaleAssetLine(it.first, it.second) }, LocalDate.parse(date)) }

        /** The sale invoice of [lines] (asset to price), issued and certified; its id. */
        fun sell(
            vararg lines: Pair<UUID, Long>,
            date: String = "2026-06-15",
        ): UUID = desk.sell(*lines, date = date)

        /** The sale invoice of [lines] as the seller sends it, for the refusals. */
        fun issue(
            vararg lines: Pair<UUID, Long>,
            date: String = "2026-06-15",
        ): ResultActions = desk.issue(*lines, date = date)

        fun voidSale(
            sale: UUID,
            reason: String = "Cliente desistió",
        ): ResultActions = desk.voidSale(sale, reason)

        fun refusal(block: () -> Unit): ApiException = assertThrows(ApiException::class.java) { block() }

        fun entryLines(id: String) =
            query(
                "SELECT a.code, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id FROM fixed_asset_movement m " +
                    "JOIN journal_entry_line l ON l.tenant_id = m.tenant_id AND l.entry_id = m.entry_id " +
                    "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id WHERE m.id = ? ORDER BY l.line_no",
                UUID.fromString(id),
            )

        fun movementRow(
            id: String,
            columns: String,
        ) = query("SELECT $columns FROM fixed_asset_movement WHERE id = ?", UUID.fromString(id)).single()
    }

    // ---- UC-AST-011 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-011-14 a sale authorisation requested`() {
        val s = Sales()
        val id = s.asset()
        s
            .authorize(id, price = 750_000)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.kind").value("VENTA"))
            .andExpect(jsonPath("$.status").value("PENDIENTE"))
            .andExpect(jsonPath("$.to").value(nullValue()))
            .andExpect(jsonPath("$.writeOff").value(nullValue()))
            .andExpect(jsonPath("$.sale.price").value(750_000))
            .andExpect(jsonPath("$.sale.authorizedUntil").value(nullValue()))
            .andExpect(jsonPath("$.sale.saleId").value(nullValue()))
            .andExpect(jsonPath("$.mayVoid").value(false))
        assertEquals("ACTIVO", s.c.row(id, "status")["status"])
        val events = auditEvents(s.tenant, "fixed_asset_movement.request")
        assertTrue(events.single().after!!.contains("\"price\": 750000"), events.single().after)
    }

    @Test
    fun `TC-AST-011-15 a sale authorisation's validation`() {
        val s = Sales()
        val id = s.asset()
        val base = """{"assetId":"$id","kind":"VENTA","reason":"x""""
        listOf(
            base + "}" to ("price" to "REQUIRED"),
            """$base,"price":0}""" to ("price" to "OUT_OF_RANGE"),
            """$base,"price":1.5}""" to ("price" to "INVALID_FORMAT"),
            """$base,"price":100,"cause":"OTRO"}""" to ("cause" to "UNKNOWN_FIELD"),
            """$base,"price":100,"toBranchId":"${s.c.b2}"}""" to ("toBranchId" to "UNKNOWN_FIELD"),
            """{"assetId":"$id","kind":"BAJA","reason":"x","cause":"OTRO","occurredOn":"2026-06-10","price":100}""" to
                ("price" to "UNKNOWN_FIELD"),
            """{"assetId":"$id","kind":"TRASLADO","reason":"x","toBranchId":"${s.c.b2}","toCostCenterId":"${s.c.cc03}","price":100}""" to
                ("price" to "UNKNOWN_FIELD"),
        ).forEach { (body, error) ->
            s.requester
                .post(movements, body, key())
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.fieldErrors[?(@.field == '${error.first}')].code", hasItem(error.second)))
        }
        assertEquals(0, s.query("SELECT id FROM fixed_asset_movement").size)
    }

    // ---- UC-AST-013 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-013-14 an approved authorisation moves nothing and counts as a movement waiting`() {
        val s = Sales()
        val id = s.asset()
        val movement = s.authorize(id).andExpect(status().isCreated).read("$.id")
        // The requester does not approve it (BR-APR-002).
        s
            .approve(movement, by = s.requester)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
        s
            .approve(movement)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("APROBADO"))
            .andExpect(jsonPath("$.effectiveDate").value("2026-06-15"))
            .andExpect(jsonPath("$.sale.price").value(700_000))
            .andExpect(jsonPath("$.sale.authorizedUntil").value("2026-07-31"))
            .andExpect(jsonPath("$.sale.entry").value(nullValue()))
            .andExpect(jsonPath("$.mayVoid").value(false))
        // It posts nothing and the asset stays as it was, ACTIVO and depreciating.
        val asset = s.c.row(id, "status, disposed_on, last_movement_id, version")
        assertEquals("ACTIVO", asset["status"])
        assertEquals(null, asset["disposed_on"])
        assertEquals(null, asset["last_movement_id"])
        assertEquals(0, s.query("SELECT id FROM journal_entry WHERE type = 'BAJ'").size)
        assertEquals("WARNING", auditEvents(s.tenant, "fixed_asset_movement.approve").single().severity)
        // BR-AST-016: while it is in force no other movement is requested, and the asset's page marks it.
        s
            .authorize(id)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_PENDING"))
            .andExpect(jsonPath("$.params.movementId").value(movement))
        s
            .requester
            .post(
                movements,
                """{"assetId":"$id","kind":"BAJA","reason":"x","cause":"OTRO","occurredOn":"2026-06-10"}""",
                key(),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_PENDING"))
        s.c.admin
            .get("/api/v1/fixed-assets/$id")
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.pendingMovement.id").value(movement))
            .andExpect(jsonPath("$.pendingMovement.kind").value("VENTA"))
        // A decided authorisation is not decided again.
        s
            .approve(movement, version = 2)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_STATUS_INVALID"))
        // It lapses after its last day: on 1 August the asset may be requested again, and the lapsed one is no longer waiting.
        clock.setTo(Instant.parse("2026-08-01T18:00:00Z"))
        val later = signedIn(s.tenant, ASSET_READ, ASSET_MOVE)
        // A lapsed authorisation is not one a sale may use (BR-AST-017) ...
        val lapsed = s.refusal { s.prepare(id to 900_000, date = "2026-08-01") }
        assertEquals(AstErrorCode.AST_SALE_NOT_AUTHORIZED, lapsed.errorCode)
        assertEquals("NONE", lapsed.params["reason"])
        // ... and no longer holds the asset, so a new one is requested.
        s.authorize(id, by = later).andExpect(status().isCreated)
    }

    @Test
    fun `TC-AST-013-15 a rejected authorisation authorises nothing`() {
        val s = Sales()
        val id = s.asset()
        val movement = s.authorize(id).andExpect(status().isCreated).read("$.id")
        s.approver
            .post("$movements/$movement/reject", """{"reason":"Aún sirve"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("RECHAZADO"))
        val refused = s.refusal { s.prepare(id to 900_000) }
        assertEquals(AstErrorCode.AST_SALE_NOT_AUTHORIZED, refused.errorCode)
        assertEquals("NONE", refused.params["reason"])
        assertEquals(id.toString(), refused.params["assetId"])
    }

    @Test
    fun `TC-AST-013-16 a sale applies the authorisation, posts the disposal and sets the asset VENDIDO`() {
        val s = Sales()
        val id = s.asset(businessLine = s.c.line01)
        s.generate(6)
        val movement = s.authorized(id, price = 700_000)
        // prepare is the sale's read: the facts of its line, nothing written.
        val fact = s.prepare(id to 800_000).single()
        assertEquals(id, fact.assetId)
        assertEquals("AF-2026-000001", fact.code)
        assertEquals(s.c.b1, fact.branchId)
        assertEquals(s.c.cc01, fact.costCenterId)
        assertEquals(s.c.line01, fact.businessLineId)
        assertEquals("ACTIVO", s.c.row(id, "status")["status"])
        val sale = s.sell(id to 700_000)
        // BR-AST-017: the accumulated depreciation and the book value debited, the cost credited, with the asset's dimensions.
        val lines = s.entryLines(movement)
        assertEquals(listOf("121010187", "511020801", "121010103"), lines.map { it["code"] })
        assertEquals(listOf(533_330L, 666_670L, 0L), lines.map { (it["debit"] as Number).toLong() })
        assertEquals(listOf(0L, 0L, 1_200_000L), lines.map { (it["credit"] as Number).toLong() })
        assertTrue(lines.all { it["branch_id"] == s.c.b1 && it["cost_center_id"] == s.c.cc01 && it["business_line_id"] == s.c.line01 })
        val entry =
            s
                .query(
                    "SELECT e.origin, e.type, e.entry_date, e.reference, e.document_type FROM journal_entry e " +
                        "JOIN fixed_asset_movement m ON m.entry_id = e.id WHERE m.id = ?",
                    UUID.fromString(movement),
                ).single()
        assertEquals(listOf("ASSETS", "BAJ", "2026-06-15", "VTA-2026-000001", "FIXED_ASSET_MOVEMENT"), entry.values.map { it.toString() })
        val row = s.movementRow(movement, "status, sale_id, sale_line_no, sale_number, sale_date, cost, accumulated, book_value")
        assertEquals("APLICADO", row["status"])
        assertEquals(sale, row["sale_id"])
        assertEquals(1, (row["sale_line_no"] as Number).toInt())
        assertEquals("VTA-2026-000001", row["sale_number"])
        assertEquals(
            listOf(1_200_000L, 533_330L, 666_670L),
            listOf("cost", "accumulated", "book_value").map { (row[it] as Number).toLong() },
        )
        val asset = s.c.row(id, "status, disposed_on, last_movement_id")
        assertEquals("VENDIDO", asset["status"])
        assertEquals("2026-06-15", asset["disposed_on"].toString())
        assertEquals(UUID.fromString(movement), asset["last_movement_id"])
        assertEquals("WARNING", auditEvents(s.tenant, "fixed_asset_movement.apply").single().severity)
        // The asset's page, the register and the movement's history say it.
        s.c.admin
            .get("/api/v1/fixed-assets/$id")
            .andExpect(jsonPath("$.status").value("VENDIDO"))
            .andExpect(jsonPath("$.disposedOn").value("2026-06-15"))
            .andExpect(jsonPath("$.movements[0].status").value("APLICADO"))
            .andExpect(jsonPath("$.movements[0].sale.saleNumber").value("VTA-2026-000001"))
            .andExpect(jsonPath("$.movements[0].sale.bookValue").value(666_670))
            .andExpect(jsonPath("$.movements[0].sale.entry.number").value("BAJ-2026-000001"))
        s.c.admin
            .get("/api/v1/fixed-assets", "status" to "VENDIDO")
            .andExpect(jsonPath("$.items[*].code", contains("AF-2026-000001")))
        s.approver
            .get(movements, "kind" to "VENTA", "status" to "APLICADO")
            .andExpect(jsonPath("$.items[*].id", contains(movement)))
        // A sold asset never changes (UC-AST-005 E4), is neither moved nor sold again, and its run is not voided (BR-AST-011).
        s.c.admin
            .patch("/api/v1/fixed-assets/$id", """{"description":"Otro"}""", "\"2\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("VENDIDO"))
        s.authorize(id).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
        // A used authorisation is not approved again and is no waiting movement.
        s.approve(movement, version = 3).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("AST_MOVEMENT_STATUS_INVALID"))
    }

    @Test
    fun `TC-AST-013-17 a sale's accounts, and the role the book value needs`() {
        val s = Sales(role = false)
        val full = s.c.asset(cost = 1_200_000, accumulated = 1_200_000, through = "2026-03")
        val fullMovement = s.authorized(full, price = 100)
        s.sell(full to 100)
        assertEquals(listOf("121010187", "121010103"), s.entryLines(fullMovement).map { it["code"] })
        assertEquals("VENDIDO", s.c.row(full, "status")["status"])
        // No depreciation yet: the sale on the day of the approval, in the asset's first month, costs the whole cost (the role is needed).
        val fresh = s.c.asset(cost = 500_000, acquired = LocalDate.of(2026, 6, 1), start = "2026-07")
        s.authorized(fresh, price = 100)
        s
            .issue(fresh to 100)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("AST_SYSTEM_ACCOUNT_MISSING"))
            .andExpect(jsonPath("$.params.role").value("ASSET_SALE_COST"))
        // The sale rolled back with it: no sale, no entry of it, and the asset and its authorisation as they were.
        assertEquals("ACTIVO", s.c.row(fresh, "status")["status"])
        assertEquals(1, s.query("SELECT id FROM journal_entry WHERE type = 'BAJ'").size)
        assertEquals(1, s.query("SELECT id FROM sale").size)
        s.c.owner(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${s.tenant}', 'ASSET_SALE_COST', " +
                "'${s.c.chart.getValue("511020801")}')",
        )
        s.sell(fresh to 100)
        assertEquals(2, s.query("SELECT id FROM journal_entry WHERE type = 'BAJ'").size)
        assertEquals(listOf("VTA-2026-000001", "VTA-2026-000002"), s.query("SELECT number FROM sale ORDER BY number").map { it["number"] })
    }

    @Test
    fun `TC-AST-013-18 a sale's refusals`() {
        val s = Sales()
        val id = s.asset()
        s.generate(6)
        // E-NONE: no authorisation at all.
        val none = s.refusal { s.prepare(id to 900_000) }
        assertEquals(AstErrorCode.AST_SALE_NOT_AUTHORIZED, none.errorCode)
        assertEquals("NONE", none.params["reason"])
        // A waiting one is no authorisation yet, and keeps the asset from being sold (BR-AST-016).
        val pending = s.authorize(id, price = 700_000).andExpect(status().isCreated).read("$.id")
        assertEquals(AstErrorCode.AST_MOVEMENT_PENDING, s.refusal { s.prepare(id to 900_000) }.errorCode)
        s.approve(pending).andExpect(status().isOk)
        // E-PRICE: below the authorised minimum; the minimum named; at it, passes.
        val low = s.refusal { s.prepare(id to 699_999) }
        assertEquals(AstErrorCode.AST_SALE_NOT_AUTHORIZED, low.errorCode)
        assertEquals("PRICE", low.params["reason"])
        assertEquals(700_000L, low.params["minimum"])
        s.prepare(id to 700_000)
        // The sale's date before the authorisation's approval is outside it.
        val before = s.refusal { s.prepare(id to 900_000, date = "2026-06-14") }
        assertEquals("NONE", before.params["reason"])
        // An asset of no company, and one named twice, are field errors of their lines.
        val unknown = s.refusal { s.prepare(id to 900_000, UUID.randomUUID() to 1) }
        assertEquals("lines[1].fixedAssetId", unknown.fieldErrors.single().field)
        assertEquals("REFERENCE_NOT_FOUND", unknown.fieldErrors.single().code)
        val twice = s.refusal { s.prepare(id to 900_000, id to 900_000) }
        assertEquals("lines[1].fixedAssetId", twice.fieldErrors.single().field)
        assertEquals("NOT_UNIQUE", twice.fieldErrors.single().code)
        // BR-AST-018: July has begun and waits for the asset's depreciation: the sale in July is refused until its run exists.
        clock.setTo(Instant.parse("2026-07-05T18:00:00Z"))
        val waiting = s.refusal { s.prepare(id to 900_000, date = "2026-07-05") }
        assertEquals(AstErrorCode.AST_DEPRECIATION_INCOMPLETE, waiting.errorCode)
        assertEquals(7, waiting.params["month"])
        s.runner = signedIn(s.tenant, ASSET_READ, DEP_POST, DEP_VOID)
        s.desk.signInAgain()
        s.generate(7)
        // A live depreciation of a month after the sale's date: the sale dated in June is refused (the asset would depreciate after it).
        val later = s.refusal { s.prepare(id to 900_000, date = "2026-06-20") }
        assertEquals(AstErrorCode.AST_ASSET_DEPRECIATED, later.errorCode)
        s.prepare(id to 900_000, date = "2026-07-05")
        // Nothing of the refusals wrote anything.
        assertEquals("ACTIVO", s.c.row(id, "status")["status"])
        assertEquals(0, s.query("SELECT id FROM journal_entry WHERE type = 'BAJ'").size)
        // An asset of a sale line is never sold with its authorisation unused twice: a sold one is no longer ACTIVO.
        s.sell(id to 900_000, date = "2026-07-05")
        val again = s.refusal { s.prepare(id to 900_000, date = "2026-07-05") }
        assertEquals(AstErrorCode.AST_ASSET_STATUS_INVALID, again.errorCode)
        assertEquals("VENDIDO", again.params["status"])
    }

    @Test
    fun `TC-AST-013-19 a sale's void gives the asset back and reverses the disposal`() {
        val s = Sales()
        val id = s.asset()
        val run = s.generate(6)
        val movement = s.authorized(id)
        val sale = s.sell(id to 800_000)
        // BR-AST-011: the June run is not voided while its asset is sold.
        val signer = signedIn(s.tenant, ASSET_READ, DEP_VOID)
        signer
            .post("$runs/$run/void", """{"reason":"Clase equivocada"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_DISPOSED"))
        // The sale's void: the certifier cancels it, and the sale's reversal gives the asset back in the same transaction.
        s.voidSale(sale).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADA"))
        val row = s.movementRow(movement, "status, void_reason, voided_by, sale_number")
        assertEquals("ANULADO", row["status"])
        assertEquals("Cliente desistió", row["void_reason"])
        assertEquals(s.desk.cancellerId, row["voided_by"])
        assertEquals("VTA-2026-000001", row["sale_number"])
        val asset = s.c.row(id, "status, disposed_on, last_movement_id")
        assertEquals("ACTIVO", asset["status"])
        assertEquals(null, asset["disposed_on"])
        assertEquals(UUID.fromString(movement), asset["last_movement_id"])
        s.c.admin
            .get("/api/v1/fixed-assets/$id")
            .andExpect(jsonPath("$.movements[0].status").value("ANULADO"))
            .andExpect(jsonPath("$.movements[0].sale.entry.status").value("VOIDED"))
            .andExpect(jsonPath("$.movements[0].sale.entry.reversalNumber").value("RV-2026-000001"))
        assertEquals("WARNING", auditEvents(s.tenant, "fixed_asset_movement.void").single().severity)
        // A sale with no asset line has nothing to void.
        tenantTransaction.execute(s.tenant) { sales.checkVoid(UUID.randomUUID(), false) }
        tenantTransaction.execute(s.tenant) { sales.voided(UUID.randomUUID(), "x", s.approverId) }
        // The used authorisation is gone: the asset needs a new one, and the run may be voided and made again.
        assertEquals("NONE", s.refusal { s.prepare(id to 900_000) }.params["reason"])
        signer.post("$runs/$run/void", """{"reason":"Clase equivocada"}""", mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        s.runner = signedIn(s.tenant, ASSET_READ, DEP_POST, DEP_VOID)
        s.generate(6)
        s.authorized(id, price = 650_000)
        s.sell(id to 650_000)
        assertEquals("VENDIDO", s.c.row(id, "status")["status"])
    }

    @Test
    fun `TC-AST-013-20 two assets in one sale, locked and applied together`() {
        val s = Sales()
        val first = s.asset()
        val second = s.asset()
        s.generate(6)
        val a = s.authorized(first, price = 500_000)
        val b = s.authorized(second, price = 600_000)
        // The second line's price is short: nothing of the first line is kept.
        s
            .issue(first to 500_000, second to 599_999)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_SALE_NOT_AUTHORIZED"))
            .andExpect(jsonPath("$.params.assetId").value(second.toString()))
        assertEquals("ACTIVO", s.c.row(first, "status")["status"])
        val sale = s.sell(first to 500_000, second to 600_000)
        assertEquals(listOf("APLICADO", "APLICADO"), listOf(a, b).map { s.movementRow(it, "status")["status"] })
        assertEquals(
            listOf(1, 2),
            listOf(a, b).map { (s.movementRow(it, "sale_line_no")["sale_line_no"] as Number).toInt() },
        )
        s.voidSale(sale, "Anulada").andExpect(status().isOk)
        assertEquals(listOf("ACTIVO", "ACTIVO"), listOf(first, second).map { s.c.row(it, "status")["status"] })
    }

    @Test
    fun `TC-AST-013-21 the book and the run's void keep a sold asset until its date`() {
        val s = Sales()
        s.asset()
        val id = s.asset()
        s.generate(6)
        s.authorized(id)
        s.sell(id to 800_000)
        val reader = signedIn(s.tenant, ASSET_READ)
        reader
            .get("/api/v1/fixed-assets/book", "date" to "2026-06-14")
            .andExpect(jsonPath("$.classes[?(@.class.code == 'COMP')].assets[*].code", contains("AF-2026-000001", "AF-2026-000002")))
        reader
            .get("/api/v1/fixed-assets/book", "date" to "2026-06-15")
            .andExpect(jsonPath("$.classes[?(@.class.code == 'COMP')].assets[*].code", contains("AF-2026-000001")))
        // The next run does not depreciate it again (July has one asset to depreciate).
        clock.setTo(Instant.parse("2026-07-03T18:00:00Z"))
        val runner = signedIn(s.tenant, ASSET_READ, DEP_POST, DEP_VOID)
        runner.post(runs, """{"year":2026,"month":7}""", key()).andExpect(status().isCreated)
        assertEquals(0, s.query("SELECT asset_id FROM depreciation_line WHERE asset_id = ? AND month = 7", id).size)
    }

    // ---- the database ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-013-22 the database keeps a sale, its asset and its entry in step, whoever writes`() {
        val s = Sales()
        val id = s.asset()
        val other = s.asset()
        s.generate(6)
        val movement = s.authorized(id)
        s.authorized(other)
        s.sell(id to 800_000)

        fun refused(
            fragment: String,
            vararg sql: String,
        ) {
            val error = TestTenants.ownerAttempt(s.tenant, "SET CONSTRAINTS ALL IMMEDIATE", *sql)
            assertNotNull(error, sql.joinToString())
            assertTrue(error!!.contains(fragment), "$fragment not in: $error")
        }
        val v = "version = version + 1"
        // An asset becomes VENDIDO only by an applied sale, and a VENDIDO asset changes only back by its void.
        refused(
            "VENDIDO only by an applied sale",
            "UPDATE fixed_asset SET status = 'VENDIDO', disposed_on = '2026-06-15', $v WHERE id = '$other'",
        )
        refused("changes only back to ACTIVO", "UPDATE fixed_asset SET description = 'x', $v WHERE id = '$id'")
        refused("changes only back to ACTIVO", "UPDATE fixed_asset SET status = 'ACTIVO', disposed_on = NULL, $v WHERE id = '$id'")
        // The applied sale's fields, price and days never change; it is voided once with its reason and nothing else.
        val voided = "status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}'"
        refused("only the decision of a movement changes", "UPDATE fixed_asset_movement SET $voided, price = 1, $v WHERE id = '$movement'")
        refused("voided once it is", "UPDATE fixed_asset_movement SET $voided, $v WHERE id = '$movement'")
        refused(
            "the reversal named by a void",
            "UPDATE journal_entry SET status = 'VOIDED', $v WHERE id = (SELECT entry_id FROM fixed_asset_movement WHERE id = '$movement')",
        )
        refused("only the decision of a movement changes", "UPDATE fixed_asset_movement SET price = 1, $v WHERE id = '$movement'")
        // A run's line of a VENDIDO asset stays live (BR-AST-011).
        refused("keeps its depreciation", "UPDATE depreciation_line SET live = false WHERE asset_id = '$id'")
        // The agreement: a sale's entry of another amount, and a live depreciation after its date (BR-AST-018's database half).
        val noGuard = "ALTER TABLE fixed_asset_movement DISABLE TRIGGER fixed_asset_movement_guard_tg"
        refused(
            "an applied sale leaves its asset VENDIDO",
            noGuard,
            "UPDATE fixed_asset_movement SET accumulated = accumulated + 1, book_value = book_value - 1, status = status " +
                "WHERE id = '$movement'",
        )
        refused(
            "no live depreciation of the asset falls in a month after",
            noGuard,
            "ALTER TABLE depreciation_line DISABLE TRIGGER USER",
            "UPDATE depreciation_line SET month = 7 WHERE asset_id = '$id'",
            "UPDATE fixed_asset_movement SET status = status WHERE id = '$movement'",
        )
        // An authorisation: a price that never changes, a last day that is never rewritten once approved, nothing applied
        // without its sale's fields, and one in force counts as a movement waiting even to a writer who skips the service.
        val waiting = s.authorized(s.asset())
        refused("only the decision of a movement changes", "UPDATE fixed_asset_movement SET price = 5, $v WHERE id = '$waiting'")
        refused(
            "a pending movement is decided once",
            "UPDATE fixed_asset_movement SET authorized_until = '2026-12-31', $v WHERE id = '$waiting'",
        )
        refused(
            "fixed_asset_movement_amounts_ck",
            "UPDATE fixed_asset_movement SET status = 'APLICADO', $v WHERE id = '$waiting'",
        )
    }

    @Test
    fun `TC-AST-013-23 the database refuses a movement beside an authorisation in force and one out of its days`() {
        val s = Sales()
        val id = s.asset()
        val other = s.asset()
        s.generate(6)
        val movement = s.authorized(id)
        val user = UUID.randomUUID()

        /** A transfer of [id] inserted as the owner with its own round, requested at [at]; null when the database accepts it. */
        fun transferAt(at: String): String? {
            val m = UUID.randomUUID()
            val round = UUID.randomUUID()
            return TestTenants.ownerAttempt(
                s.tenant,
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, status, opened_at) " +
                    "VALUES ('$round', '${s.tenant}', 'FIXED_ASSET_MOVEMENT', '$m', 1, 'OPEN', now())",
                "INSERT INTO approval_step (id, tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${UUID.randomUUID()}', '${s.tenant}', '$round', 'SUBMIT', '$user', now())",
                "INSERT INTO fixed_asset_movement (id, tenant_id, code, asset_id, kind, status, reason, round_id, requested_by, " +
                    "requested_at, from_branch_id, from_cost_center_id, from_custodian, to_branch_id, to_cost_center_id, created_by) " +
                    "VALUES ('$m', '${s.tenant}', 'MAF-2026-000099', '$id', 'TRASLADO', 'PENDIENTE', 'x', '$round', '$user', " +
                    "'$at', '${s.c.b1}', '${s.c.cc01}', NULL, '${s.c.b2}', '${s.c.cc03}', '$user')",
            )
        }
        // In force through 31 July: a movement requested on 16 June or on the last day is refused; the next day it is not.
        val inForce = transferAt("2026-06-16T18:00:00Z")
        assertNotNull(inForce)
        assertTrue(inForce!!.contains("an authorisation of a sale in force counts as a movement waiting"), inForce)
        assertNotNull(transferAt("2026-07-31T18:00:00Z"))
        assertEquals(null, transferAt("2026-08-01T18:00:00Z"))

        // An approval carries its business day and the last day of the month after it: a wrong last day is refused.
        val waiting = s.authorize(other).andExpect(status().isCreated).read("$.id")
        val round = s.movementRow(waiting, "round_id")["round_id"]
        val decider = UUID.randomUUID()

        fun approvedWith(until: String) =
            TestTenants.ownerAttempt(
                s.tenant,
                "INSERT INTO approval_step (id, tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${UUID.randomUUID()}', '${s.tenant}', '$round', 'APPROVE', '$decider', now())",
                "UPDATE fixed_asset_movement SET status = 'APROBADO', decided_by = '$decider', decided_at = '2026-06-15T18:00:00Z', " +
                    "effective_date = '2026-06-15', authorized_until = '$until', version = version + 1 WHERE id = '$waiting'",
            )
        val wrong = approvedWith("2026-12-31")
        assertNotNull(wrong)
        assertTrue(wrong!!.contains("lasts through the end of the month after its approval"), wrong)
        assertEquals(null, approvedWith("2026-07-31"))

        // An authorisation applied on a day outside its days (the sale's date after its last day) is refused, as one applied alone.
        val outside =
            TestTenants.ownerAttempt(
                s.tenant,
                "UPDATE fixed_asset_movement SET status = 'APLICADO', sale_id = '${UUID.randomUUID()}', sale_line_no = 1, " +
                    "sale_number = 'VTA-2026-000009', sale_date = '2026-08-01', cost = 1200000, accumulated = 533330, " +
                    "book_value = 666670, entry_id = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$movement'",
            )
        assertNotNull(outside)
        assertTrue(outside!!.contains("fixed_asset_movement_sale_ck") || outside.contains("within the authorisation"), outside)
    }

    // ---- UC-PAY-004 ---------------------------------------------------------------------------------------------------------------

    /** An invoice company whose one asset is completed (starts in July, so June owes no depreciation). */
    private inner class InvoiceSale {
        val k = InvoiceCompany { tenant, perms -> signedIn(tenant, *perms) }
        val invoice: UUID
        val asset: UUID
        val requester: TestClient = signedIn(k.tenant, ASSET_READ, ASSET_MOVE)
        val desk = SaleDesk(k.c) { tenant, perms -> signedIn(tenant, *perms) }

        init {
            k.c.owner(
                "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${k.tenant}', 'ASSET_SALE_COST', " +
                    "'${k.c.chart.getValue("511020801")}')",
            )
            invoice = k.invoice(listOf(k.assetLine(1, 560_000)), LocalDate.of(2026, 6, 10))
            asset = k.assetsOf(invoice).single()["id"] as UUID
            k.c.admin
                .post(
                    "/api/v1/fixed-assets/$asset/complete",
                    """{"classId":"${k.c.classes.getValue(
                        "COMP",
                    )}","branchId":"${k.c.b1}","costCenterId":"${k.c.cc06}","startMonth":"2026-07"}""",
                    mapOf("If-Match" to "\"1\""),
                ).andExpect(status().isOk)
        }

        fun authorize(): String {
            val id =
                requester
                    .post(movements, """{"assetId":"$asset","kind":"VENTA","reason":"x","price":300000}""", key())
                    .andExpect(status().isCreated)
                    .read("$.id")
            signedIn(k.tenant, ASSET_READ, ASSET_MOVE)
                .post("$movements/$id/approve", "", mapOf("If-Match" to "\"1\""))
                .andExpect(status().isOk)
            return id
        }
    }

    @Test
    fun `TC-PAY-004-21 an invoice whose asset has an authorisation of its sale in force is not voided`() {
        val v = InvoiceSale()
        val movement = v.authorize()
        v.k
            .void(v.invoice)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_PENDING"))
            .andExpect(jsonPath("$.params.movementId").value(movement))
    }

    @Test
    fun `TC-PAY-004-22 an invoice whose asset is sold is not voided until its sale is`() {
        val v = InvoiceSale()
        v.authorize()
        val sale = v.desk.sell(v.asset to 300_000)
        v.k
            .void(v.invoice)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_DISPOSED"))
            .andExpect(jsonPath("$.params.code").value("AF-2026-000001"))
        v.desk.voidSale(sale, "Anulada").andExpect(status().isOk)
        v.k.void(v.invoice).andExpect(status().isOk)
    }
}
