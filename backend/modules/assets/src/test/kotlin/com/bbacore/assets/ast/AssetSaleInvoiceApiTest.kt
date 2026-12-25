package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * Slice 19c stage 2: the sale of a fixed asset, the sale's side (UC-SAL-002, UC-SAL-003 and UC-SAL-004 as revised; BR-AST-017). A sale
 * invoice whose lines name assets: issued at the authorised price, posting its entry `VE` to `ASSET_SALE_REVENUE`, exempt from the
 * segment rules (no discount, never counted in a cash session, the user's decision of 2026-12-09), voided with the asset given back.
 * A stub certifier stands for the simulated one (`integrations` is above `assets`). Clock 2026-06-15, 2026 open.
 */
@Import(StubCertifierConfig::class)
class AssetSaleInvoiceApiTest : AbstractApiTest() {
    private val movements = "/api/v1/fixed-asset-movements"

    @Autowired private lateinit var certifier: StubFelCertifier

    @BeforeEach
    fun midJune() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
        certifier.rejectWith = null
    }

    @AfterEach
    fun ready() {
        certifier.rejectWith = null
    }

    /** A company with 2026 open, the disposal's role, a requester and an approver, and its sale desk. */
    private inner class Setup {
        val c = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }
        val tenant: UUID get() = c.tenant
        val requester: TestClient = signedIn(c.tenant, ASSET_READ, ASSET_MOVE)
        val approver: TestClient = signedIn(c.tenant, ASSET_READ, ASSET_MOVE)
        val desk = SaleDesk(c) { tenant, perms -> signedIn(tenant, *perms) }

        init {
            LedgerSeed.openYear(c.tenant, 2026)
            desk.role("ASSET_SALE_COST", "511020801")
        }

        /** A COMP asset (cost 1 200 000, quota 33 330, opening amount through May: June is its first month). */
        fun asset(businessLine: UUID? = null): UUID =
            c.asset(cost = 1_200_000, accumulated = 500_000, through = "2026-05", businessLine = businessLine)

        fun generate(month: Int = 6) {
            signedIn(tenant, ASSET_READ, DEP_POST, DEP_VOID)
                .post("/api/v1/depreciation-runs", """{"year":2026,"month":$month}""", key())
                .andExpect(status().isCreated)
        }

        /** An authorisation requested at [price] and approved by the other holder; its id. */
        fun authorized(
            asset: UUID,
            price: Long = 700_000,
        ): String {
            val id =
                requester
                    .post(movements, """{"assetId":"$asset","kind":"VENTA","reason":"Obsoleto","price":$price}""", key())
                    .andExpect(status().isCreated)
                    .read("$.id")
            approver.post("$movements/$id/approve", "", mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
            return id
        }

        fun query(
            sql: String,
            vararg params: Any?,
        ) = TestTenants.query(tenant, sql, *params)

        fun saleRow(
            sale: UUID,
            columns: String,
        ) = query("SELECT $columns FROM sale WHERE id = ?", sale).single()

        fun errors(attempt: ResultActions) =
            attempt.andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
    }

    // ---- UC-SAL-003 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-003-62 a sale of an asset posts its revenue and the disposal, and answers its lines`() {
        val s = Setup()
        val id = s.asset(businessLine = s.c.line01)
        s.generate()
        val movement = s.authorized(id, price = 700_000)
        val sale =
            s.desk
                .issue(id to 800_000)
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.assetSale").value(true))
                .andExpect(jsonPath("$.status").value("EMITIDA"))
                .andExpect(jsonPath("$.felStatus").value("CERTIFICADO"))
                .andExpect(jsonPath("$.discountKind").value("NONE"))
                .andExpect(jsonPath("$.discount").value(0))
                .andExpect(jsonPath("$.cashSession").value(nullValue()))
                .andExpect(jsonPath("$.total").value(800_000))
                .andExpect(jsonPath("$.base").value(714_286))
                .andExpect(jsonPath("$.vat").value(85_714))
                .andExpect(jsonPath("$.goodsBase").value(714_286))
                .andExpect(jsonPath("$.servicesBase").value(0))
                .andExpect(jsonPath("$.lines[0].product").doesNotExist())
                .andExpect(jsonPath("$.lines[0].fixedAsset.id").value(id.toString()))
                .andExpect(jsonPath("$.lines[0].fixedAsset.code").value("AF-2026-000001"))
                .andExpect(jsonPath("$.lines[0].fixedAsset.description").value("Activo 1"))
                .andExpect(jsonPath("$.lines[0].quantity").value(1000))
                .andExpect(jsonPath("$.lines[0].listPrice").value(800_000))
                .andExpect(jsonPath("$.lines[0].unitPrice").value(800_000))
                .andExpect(jsonPath("$.lines[0].cost").doesNotExist())
                .read("$.id")
                .let(UUID::fromString)
        // The sale's entry: the receivable debited, the revenue on the role's account with the asset's own dimensions, the IVA.
        val lines =
            s.query(
                "SELECT a.code, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id FROM sale x " +
                    "JOIN journal_entry_line l ON l.tenant_id = x.tenant_id AND l.entry_id = x.entry_id " +
                    "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id WHERE x.id = ? ORDER BY l.line_no",
                sale,
            )
        assertEquals(listOf("112010102", "421010101", "211020201"), lines.map { it["code"] })
        assertEquals(listOf(800_000L, 0L, 0L), lines.map { (it["debit"] as Number).toLong() })
        assertEquals(listOf(0L, 714_286L, 85_714L), lines.map { (it["credit"] as Number).toLong() })
        assertEquals(s.c.line01, lines[1]["business_line_id"])
        assertEquals(s.c.cc01, lines[1]["cost_center_id"])
        assertEquals(s.c.b1, lines[1]["branch_id"])
        assertEquals(null, lines[0]["cost_center_id"])
        // The line keeps the asset's code and description, moves no stock and has no cost; the asset is sold, its movement applied.
        val line =
            s
                .query(
                    "SELECT product_id, fixed_asset_id, asset_code, product_kind, cost FROM sale_line WHERE sale_id = ?",
                    sale,
                ).single()
        assertEquals(null, line["product_id"])
        assertEquals(id, line["fixed_asset_id"])
        assertEquals("AF-2026-000001", line["asset_code"])
        assertEquals("ACTIVO_FIJO", line["product_kind"])
        assertEquals(0, s.query("SELECT id FROM stock_movement WHERE document_id = ?", sale).size)
        assertEquals("VENDIDO", s.c.row(id, "status")["status"])
        val applied =
            s
                .query(
                    "SELECT status, sale_id, sale_line_no, sale_number FROM fixed_asset_movement WHERE id = ?",
                    UUID.fromString(movement),
                ).single()
        assertEquals(
            listOf("APLICADO", sale, 1, "VTA-2026-000001"),
            listOf(applied["status"], applied["sale_id"], (applied["sale_line_no"] as Number).toInt(), applied["sale_number"]),
        )
        assertEquals(true, s.saleRow(sale, "asset_sale")["asset_sale"])
        // The disposal entry carries the sale's number; the sale's own audit event says it is a sale of assets.
        val event = auditEvents(s.tenant, "sale.issue").single()
        assertTrue(event.after!!.contains("\"assetSale\": true"), event.after)
        // The reads: the page, the list and the sales book count it as goods.
        s.desk.seller
            .get(
                "$SALES_PATH/$sale",
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.lines[0].fixedAsset.code").value("AF-2026-000001"))
        s.desk.seller
            .get(SALES_PATH)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].assetSale").value(true))
    }

    @Test
    fun `TC-SAL-003-63 an asset sale is exempt from the segment rules`() {
        val s = Setup()
        // The company's segment discounts: a SOCIO's 5 %, an INSTITUCIONAL's 8 %. None applies to an asset.
        s.c.owner(
            "INSERT INTO price_setting (id, tenant_id, socio_bp, empleado_bp, institucional_bp, created_by, updated_by) " +
                "VALUES ('${UUID.randomUUID()}', '${s.tenant}', 500, 0, 800, '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        val socio = s.desk.customer("SOCIO")
        val institution = s.desk.customer("INSTITUCIONAL")
        val first = s.asset()
        val second = s.asset()
        s.generate()
        s.authorized(first)
        s.authorized(second)
        // The seller holds no cash.operate and opened no session: a SOCIO's credit sale of an asset is not counted in one (BR-POS-004).
        s.desk
            .issue(first to 800_000, customer = socio)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.discountKind").value("NONE"))
            .andExpect(jsonPath("$.discount").value(0))
            .andExpect(jsonPath("$.discountSegment").value(nullValue()))
            .andExpect(jsonPath("$.cashSession").value(nullValue()))
            .andExpect(jsonPath("$.total").value(800_000))
        s.desk
            .issue(second to 800_000, customer = institution)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.discountKind").value("NONE"))
            .andExpect(jsonPath("$.discount").value(0))
            .andExpect(jsonPath("$.segmentRate").value(nullValue()))
            .andExpect(jsonPath("$.total").value(800_000))
        val rows = s.query("SELECT asset_sale, discount_kind, discount, cash_session_id, discount_segment FROM sale ORDER BY number")
        assertTrue(rows.all { it["asset_sale"] == true && it["discount_kind"] == "NONE" && it["cash_session_id"] == null })
        assertEquals(0, s.query("SELECT id FROM cash_session").size)
    }

    @Test
    fun `TC-SAL-003-64 the body of an asset sale, every fault in one answer`() {
        val s = Setup()
        val id = s.asset()
        val product = UUID.randomUUID()

        fun fault(
            body: String,
            vararg expected: Pair<String, String>,
        ) {
            val got =
                s.desk
                    .issueBody(body)
                    .andExpect(status().isBadRequest)
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            expected.forEach { (field, code) ->
                got.andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code", hasItem(code)))
            }
        }

        fun line(vararg extra: String) = """{"fixedAssetId":"$id"${extra.joinToString("") { ",$it" }}}"""
        val header = """"customerId":"${s.desk.customer}","saleDate":"2026-06-15","branchId":"${s.c.b1}","condition":"CREDITO""""
        // An asset line is one unit at a price: no product, no quantity, no co-signature, and the price is required.
        fault("{$header,\"lines\":[${line()}]}", "lines[0].unitPrice" to "REQUIRED")
        fault("{$header,\"lines\":[${line("\"unitPrice\":5","\"productId\":\"$product\"")}]}", "lines[0].productId" to "NOT_ALLOWED_VALUE")
        fault("{$header,\"lines\":[${line("\"unitPrice\":5","\"quantity\":2000")}]}", "lines[0].quantity" to "NOT_ALLOWED_VALUE")
        fault(
            "{$header,\"lines\":[${line("\"unitPrice\":5","\"priceCosignatureId\":\"$product\"")}]}",
            "lines[0].priceCosignatureId" to "NOT_ALLOWED_VALUE",
        )
        fault("{$header,\"lines\":[${line("\"unitPrice\":0")}]}", "lines[0].unitPrice" to "OUT_OF_RANGE")
        // An asset sale has asset lines only, and no discount, no co-signature and no quote.
        fault(
            "{$header,\"lines\":[${line("\"unitPrice\":5")},{\"productId\":\"$product\",\"quantity\":1000}]}",
            "lines[1].fixedAssetId" to "REQUIRED",
        )
        fault("{$header,\"discount\":100,\"lines\":[${line("\"unitPrice\":500")}]}", "discount" to "NOT_ALLOWED_VALUE")
        fault(
            "{$header,\"discount\":100,\"discountCosignatureId\":\"$product\",\"lines\":[${line("\"unitPrice\":500")}]}",
            "discountCosignatureId" to "NOT_ALLOWED_VALUE",
        )
        fault("{$header,\"quoteId\":\"$product\",\"lines\":[${line("\"unitPrice\":5")}]}", "quoteId" to "NOT_ALLOWED_VALUE")
        // Never in Caja, by card or at the counter: received on a bank account, or on credit.
        val cash = """"customerId":"${s.desk.customer}","saleDate":"2026-06-15","branchId":"${s.c.b1}","condition":"CONTADO""""
        fault("{$cash,\"lines\":[${line("\"unitPrice\":5")}]}", "receivedIn" to "REQUIRED")
        fault("{$cash,\"receivedIn\":{\"kind\":\"CASH\"},\"lines\":[${line("\"unitPrice\":5")}]}", "receivedIn" to "NOT_ALLOWED_VALUE")
        fault(
            "{$cash,\"receivedIn\":{\"kind\":\"CARD\",\"reference\":\"VOU-1\"},\"lines\":[${line("\"unitPrice\":5")}]}",
            "receivedIn" to "NOT_ALLOWED_VALUE",
        )
        // Slice 15b stage 3 (BR-POS-012): never a mixed payment.
        val mixed = """"receivedIn":{"kind":"MIXED","cashAmount":2,"cardAmount":3,"reference":"VOU-1"}"""
        fault("{$cash,$mixed,\"lines\":[${line("\"unitPrice\":5")}]}", "receivedIn" to "NOT_ALLOWED_VALUE")
        assertEquals(0, s.query("SELECT id FROM sale").size)
    }

    @Test
    fun `TC-SAL-003-65 an asset sale received on a bank account`() {
        val s = Setup()
        val id = s.asset()
        s.generate()
        s.authorized(id)
        s.desk
            .issueBody(
                s.desk.body(
                    listOf(s.desk.line(id, 800_000)),
                    condition = "CONTADO",
                    extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${s.desk.bank}","reference":"TRF-15B"}""",
                ),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.condition").value("CONTADO"))
            .andExpect(jsonPath("$.receivedIn.kind").value("BANK_ACCOUNT"))
            .andExpect(jsonPath("$.cashSession").value(nullValue()))
        val row = s.query("SELECT received_in, cash_session_id, asset_sale FROM sale").single()
        assertEquals(listOf("BANK_ACCOUNT", null, true), listOf(row["received_in"], row["cash_session_id"], row["asset_sale"]))
        val first =
            s.query(
                "SELECT a.code FROM sale x JOIN journal_entry_line l ON l.entry_id = x.entry_id AND l.line_no = 1 JOIN account a ON a.id = l.account_id",
            )
        assertEquals("111020101", first.single()["code"])
    }

    @Test
    fun `TC-SAL-003-66 the asset's refusals leave nothing written`() {
        val s = Setup()
        val id = s.asset()
        val sold = s.asset()
        s.generate()
        // No authorisation at all, a waiting one, an approved one at a higher price: each refused with its reason.
        s.desk
            .issue(id to 900_000)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_SALE_NOT_AUTHORIZED"))
            .andExpect(jsonPath("$.params.reason").value("NONE"))
        val movement = s.authorized(id, price = 700_000)
        s.desk
            .issue(id to 699_999)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_SALE_NOT_AUTHORIZED"))
            .andExpect(jsonPath("$.params.reason").value("PRICE"))
            .andExpect(jsonPath("$.params.minimum").value(700_000))
        // An asset unknown to the company and one named twice are field errors of their lines.
        s.desk
            .issue(id to 800_000, UUID.randomUUID() to 800_000)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'lines[1].fixedAssetId')].code", hasItem("REFERENCE_NOT_FOUND")))
        s.desk
            .issue(id to 800_000, id to 800_000)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'lines[1].fixedAssetId')].code", hasItem("NOT_UNIQUE")))
        // Nothing of the refusals wrote anything: no sale, no number used, the movement still approved and unused.
        assertEquals(0, s.query("SELECT id FROM sale").size)
        assertEquals(0, s.query("SELECT id FROM journal_entry WHERE type IN ('VE', 'BAJ')").size)
        assertEquals(
            "APROBADO",
            s.query("SELECT status FROM fixed_asset_movement WHERE id = ?", UUID.fromString(movement)).single()["status"],
        )
        // The sale then goes through, and its asset is not sold twice.
        s.desk.sell(id to 700_000)
        assertEquals("VTA-2026-000001", s.query("SELECT number FROM sale").single()["number"])
        s.desk
            .issue(id to 700_000)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("VENDIDO"))
        assertEquals(1, s.query("SELECT id FROM sale").size)
        assertEquals("ACTIVO", s.c.row(sold, "status")["status"])
    }

    @Test
    fun `TC-SAL-003-67 the sale's date is within the authorisation's days and the authorisation is in force today`() {
        val s = Setup()
        val id = s.asset()
        s.generate()
        s.authorized(id, price = 700_000)
        // Approved on 15 June: a sale dated before it is outside it; a future date is refused with the other sales' bound.
        s.desk
            .issue(id to 800_000, date = "2026-06-14")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_SALE_NOT_AUTHORIZED"))
            .andExpect(jsonPath("$.params.reason").value("NONE"))
        s.desk
            .issue(id to 800_000, date = "2026-06-16")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'saleDate')].code", hasItem("OUT_OF_RANGE")))
        // In force through 31 July. On 3 August a sale dated 31 July is within its days, but it has lapsed meanwhile: a later
        // transfer could have moved the asset, so it cannot be back-dated onto it (the user's decision of 2026-12-09, point 2).
        clock.setTo(Instant.parse("2026-08-03T18:00:00Z"))
        s.desk.signInAgain()
        s.desk
            .issue(id to 800_000, date = "2026-07-31")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_SALE_NOT_AUTHORIZED"))
            .andExpect(jsonPath("$.params.reason").value("NONE"))
        assertEquals(0, s.query("SELECT id FROM sale").size)
    }

    // ---- UC-SAL-004 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-004-14 a sale the certifier rejects gives the asset back`() {
        val s = Setup()
        val id = s.asset()
        s.generate()
        val movement = s.authorized(id)
        certifier.rejectWith = "DTE-REJECT"
        s.desk.issue(id to 800_000).andExpect(status().isCreated)
        val sale = s.query("SELECT id, status, fel_status FROM sale").single()
        assertEquals(listOf("ANULADA", "RECHAZADO"), listOf(sale["status"], sale["fel_status"]))
        // The system voided it: the asset is ACTIVO again and the authorisation used up, both entries reversed.
        assertEquals("ACTIVO", s.c.row(id, "status")["status"])
        val row = s.query("SELECT status, void_reason FROM fixed_asset_movement WHERE id = ?", UUID.fromString(movement)).single()
        assertEquals("ANULADO", row["status"])
        assertEquals("Rechazo FEL DTE-REJECT", row["void_reason"])
        assertEquals(
            listOf("VOIDED", "VOIDED"),
            s.query("SELECT status FROM journal_entry WHERE type IN ('VE', 'BAJ') ORDER BY type").map {
                it["status"]
            },
        )
        // The asset is sellable again with a new authorisation.
        certifier.rejectWith = null
        s.authorized(id)
        s.desk.sell(id to 800_000)
        assertEquals("VENDIDO", s.c.row(id, "status")["status"])
    }

    @Test
    fun `TC-SAL-004-15 a sale whose month is closed is not voided, and nothing of its asset changes`() {
        val s = Setup()
        val id = s.asset()
        s.generate()
        val movement = s.authorized(id)
        val sale = s.desk.sell(id to 800_000)
        s.c.closeMonth(2026, 6)
        s.desk
            .voidSale(sale)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("JRN_PERIOD_CLOSED"))
        assertEquals("VENDIDO", s.c.row(id, "status")["status"])
        assertEquals(
            "APLICADO",
            s.query("SELECT status FROM fixed_asset_movement WHERE id = ?", UUID.fromString(movement)).single()["status"],
        )
        assertEquals("EMITIDA", s.saleRow(sale, "status")["status"])
    }

    @Test
    fun `TC-SAL-004-16 a sale is not voided while a later month's run skipped its asset`() {
        val s = Setup()
        val id = s.asset()
        s.generate()
        s.authorized(id)
        val sale = s.desk.sell(id to 800_000)
        // July: another asset (first month July) is depreciated while the sold one is out, so the July run skipped it.
        s.c.asset(cost = 1_200_000, accumulated = 500_000, through = "2026-06")
        clock.setTo(Instant.parse("2026-07-15T18:00:00Z"))
        s.desk.signInAgain() // the earlier sessions ended past their limits
        s.generate(month = 7)
        // V344:R-76: in July June's sale is still inside its window, so E17 decides (BR-AST-019): July's run skipped the asset.
        // Nothing changes.
        s.desk
            .voidSale(sale)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_LATER_RUN_SKIPPED"))
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(7))
        assertEquals("VENDIDO", s.c.row(id, "status")["status"])
        assertEquals("EMITIDA", s.saleRow(sale, "status")["status"])
        assertEquals("CERTIFICADO", s.saleRow(sale, "fel_status")["fel_status"])
    }

    @Test
    fun `TC-SAL-004-27 an asset sale is voided in the following month while no later run skipped its asset`() {
        val s = Setup()
        val id = s.asset()
        s.generate()
        val movement = s.authorized(id)
        val sale = s.desk.sell(id to 800_000)
        clock.setTo(Instant.parse("2026-07-15T18:00:00Z"))
        s.desk.signInAgain()
        s.desk
            .voidSale(sale)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.felStatus").value("ANULADO"))
        assertEquals("ACTIVO", s.c.row(id, "status")["status"])
        assertEquals(
            "ANULADO",
            s.query("SELECT status FROM fixed_asset_movement WHERE id = ?", UUID.fromString(movement)).single()["status"],
        )
        // The sale's entry and the disposal, both reversed on June's date.
        val reversed =
            s.query(
                "SELECT e.status, r.entry_date FROM journal_entry e JOIN journal_entry r ON r.id = e.reversed_by " +
                    "WHERE e.type IN ('VE', 'BAJ') ORDER BY e.type",
            )
        assertEquals(
            listOf("VOIDED" to "2026-06-15", "VOIDED" to "2026-06-15"),
            reversed.map { it["status"] to it["entry_date"].toString() },
        )
    }

    @Test
    fun `TC-AST-005-18 an opening asset is not voided while an authorisation of its sale is in force, whoever writes`() {
        val s = Setup()
        val id = s.asset()
        val movement = s.authorized(id) // approved on 15/06/2026, in force through 31/07/2026
        s.c.admin
            .patch("/api/v1/fixed-assets/$id", """{"status":"ANULADO","reason":"Cargado por error"}""", "\"1\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_PENDING"))
            .andExpect(jsonPath("$.params.movementId").value(movement))

        // The database refuses it too, by the void's own date in Guatemala: 31/07/2026 at 23:30 there is still in force.
        fun direct(at: String) =
            TestTenants.ownerAttempt(
                s.tenant,
                "UPDATE fixed_asset SET status = 'ANULADO', void_reason = 'x', voided_at = '$at', voided_by = '${UUID.randomUUID()}', " +
                    "version = version + 1 WHERE id = '$id'",
            )
        val inForce = direct("2026-08-01T05:30:00Z")
        assertTrue(inForce != null && inForce.contains("authorisation of its sale is in force"), inForce)
        // Lapsed on the void's date (01/08/2026 in Guatemala), the authorisation no longer holds it: every guard passes (the attempt is
        // rolled back, so the asset itself stays ACTIVO).
        assertEquals(null, direct("2026-08-01T06:30:00Z"))
        assertEquals("ACTIVO", s.c.row(id, "status")["status"])
    }

    // ---- UC-AST-016 --------------------------------------------------------------------------------------------------------------

    private fun Setup.cancel(
        movement: String,
        by: TestClient,
        version: Int = 2,
        body: String = """{"reason":"Ya no se vende"}""",
    ): ResultActions = by.post("$movements/$movement/cancel", body, mapOf("If-Match" to "\"$version\""))

    @Test
    fun `TC-AST-016-01 another holder cancels an authorisation nobody used, and the asset is free`() {
        val s = Setup()
        val id = s.asset()
        s.generate()
        val movement = s.authorized(id)
        s
            .cancel(movement, s.approver)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CANCELADO"))
            .andExpect(jsonPath("$.voidReason").value("Ya no se vende"))
            .andExpect(jsonPath("$.mayCancel").value(false))
            .andExpect(jsonPath("$.version").value(3))
        val row =
            s
                .query(
                    "SELECT status, void_reason, voided_by, sale_id FROM fixed_asset_movement WHERE id = ?",
                    UUID.fromString(movement),
                ).single()
        assertEquals(listOf("CANCELADO", "Ya no se vende", null), listOf(row["status"], row["void_reason"], row["sale_id"]))
        assertNotNull(row["voided_by"])
        val event = auditEvents(s.tenant, "fixed_asset_movement.cancel").single()
        assertEquals("WARNING", event.severity)
        assertTrue(event.after!!.contains("Ya no se vende"), event.after)
        // No sale can use it; the asset takes a new request, and a sale at the new authorisation goes through.
        s.desk
            .issue(id to 800_000)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_SALE_NOT_AUTHORIZED"))
        s.authorized(id, price = 650_000)
        s.desk.sell(id to 650_000)
        assertEquals("VENDIDO", s.c.row(id, "status")["status"])
    }

    @Test
    fun `TC-AST-016-02 the requester cannot cancel their own authorisation, nor can a used or waiting one be cancelled`() {
        val s = Setup()
        val id = s.asset()
        val other = s.asset()
        s.generate()
        val movement = s.authorized(id)
        s
            .cancel(movement, s.requester)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("JRN_VOID_BY_AUTHOR"))
            .andExpect(jsonPath("$.params.document").value("FIXED_ASSET_MOVEMENT"))
        // A waiting request is not an authorisation yet.
        val waiting =
            s.requester
                .post(movements, """{"assetId":"$other","kind":"VENTA","reason":"Obsoleto","price":500000}""", key())
                .andExpect(status().isCreated)
                .read("$.id")
        s
            .cancel(waiting, s.approver, version = 1)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_STATUS_INVALID"))
        // A stale version and a missing reason.
        s
            .cancel(
                movement,
                s.approver,
                version = 1,
            ).andExpect(status().isPreconditionFailed)
            .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        s.cancel(movement, s.approver, body = """{"reason":""}""").andExpect(status().isBadRequest)
        // Once a sale used it, it is APLICADO and no longer cancellable (its way back is the sale's void).
        s.desk.sell(id to 800_000)
        s
            .cancel(movement, s.approver, version = 3)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_STATUS_INVALID"))
        assertEquals(
            "APLICADO",
            s.query("SELECT status FROM fixed_asset_movement WHERE id = ?", UUID.fromString(movement)).single()["status"],
        )
        assertEquals(0, auditEvents(s.tenant, "fixed_asset_movement.cancel").size)
    }

    // ---- the database ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-003-68 the database keeps an asset sale exempt and its line, movement and dates in step, whoever writes`() {
        val s = Setup()
        val id = s.asset()
        s.generate()
        val movement = s.authorized(id)
        val sale = s.desk.sell(id to 800_000)

        fun refused(
            fragment: String,
            vararg sql: String,
        ) {
            val error = TestTenants.ownerAttempt(s.tenant, "SET CONSTRAINTS ALL IMMEDIATE", *sql)
            assertNotNull(error, sql.joinToString())
            assertTrue(error!!.contains(fragment), "$fragment not in: $error")
        }
        val noSaleGuard = "ALTER TABLE sale DISABLE TRIGGER sale_guard_tg"
        val noLineGuard = "ALTER TABLE sale_line DISABLE TRIGGER sale_line_guard_tg"
        val noMovementGuard = "ALTER TABLE fixed_asset_movement DISABLE TRIGGER fixed_asset_movement_guard_tg"
        // Exempt, and no more: no discount, no cash session, no quote, never in Caja or by card.
        refused("sale_asset_sale_ck", noSaleGuard, "UPDATE sale SET discount_kind = 'MANUAL' WHERE id = '$sale'")
        refused("sale_asset_sale_ck", noSaleGuard, "UPDATE sale SET cash_tendered = 1 WHERE id = '$sale'")
        refused(
            "sale_asset_sale_ck",
            noSaleGuard,
            "UPDATE sale SET condition = 'CONTADO', received_in = 'CASH', cash_tendered = NULL WHERE id = '$sale'",
        )
        refused("sale_asset_sale_ck", noSaleGuard, "UPDATE sale SET quote_id = '${UUID.randomUUID()}' WHERE id = '$sale'")
        refused("sale_asset_sale_ck", noSaleGuard, "UPDATE sale SET cash_session_id = '${UUID.randomUUID()}' WHERE id = '$sale'")
        // A sale that stops being an asset sale, with its asset line, is refused: a line of an asset needs the flag.
        refused("a sale of assets has asset lines only", noSaleGuard, "UPDATE sale SET asset_sale = false WHERE id = '$sale'")
        // A line of an asset: one unit, no discount, no cost, a list price equal to its price, its code kept.
        refused("sale_line_asset_ck", noLineGuard, "UPDATE sale_line SET quantity = 2000 WHERE sale_id = '$sale'")
        refused("sale_line_asset_ck", noLineGuard, "UPDATE sale_line SET list_price = list_price + 1 WHERE sale_id = '$sale'")
        refused("sale_line_asset_ck", noLineGuard, "UPDATE sale_line SET cost = 1 WHERE sale_id = '$sale'")
        refused("sale_line_asset_ck", noLineGuard, "UPDATE sale_line SET product_id = '${UUID.randomUUID()}' WHERE sale_id = '$sale'")
        refused("sale_line_asset_code_ck", noLineGuard, "UPDATE sale_line SET asset_code = 'X' WHERE sale_id = '$sale'")
        // The movement names its sale's line: the line sells its asset at no less than the authorised price, in the sale's days.
        refused(
            "its sale line sells this asset at no less than the authorised price",
            noMovementGuard,
            "UPDATE fixed_asset_movement SET price = 900000, version = version + 1 WHERE id = '$movement'",
        )
        refused(
            "its sale line sells this asset at no less than the authorised price",
            noSaleGuard,
            noMovementGuard,
            "UPDATE sale SET stock_date = '2026-09-01' WHERE id = '$sale'",
            "UPDATE fixed_asset_movement SET status = status, version = version + 1 WHERE id = '$movement'",
        )
        // The line's snapshot of the asset's code is the asset's code.
        refused(
            "its sale line sells this asset at no less than the authorised price",
            noLineGuard,
            noMovementGuard,
            "UPDATE sale_line SET asset_code = 'AF-2026-999999' WHERE sale_id = '$sale'",
            "UPDATE fixed_asset_movement SET status = status, version = version + 1 WHERE id = '$movement'",
        )
        // A sale's asset line has exactly its asset's movement: another movement for it is refused at commit.
        refused(
            "each asset line has exactly its asset's movement",
            noMovementGuard,
            noSaleGuard,
            "ALTER TABLE fixed_asset_movement DISABLE TRIGGER fixed_asset_movement_sale_tg",
            "UPDATE fixed_asset_movement SET status = 'ANULADO', void_reason = 'x', voided_at = now(), " +
                "voided_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$movement'",
            "UPDATE sale SET status = status WHERE id = '$sale'",
        )
    }
}
