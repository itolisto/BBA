package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 19a stage 2: an asset from a supplier invoice's `ACTIVO_FIJO` line (UC-PAY-003 and UC-PAY-004 as revised, BR-AST-005,
 * BR-AST-007, BR-AST-013) and its completion (UC-AST-004, BR-AST-006), with purchasing's real API and assets' real
 * `purchasing.api.FixedAssetIntake`.
 */
class FixedAssetCompleteApiTest : AbstractApiTest() {
    private val assets = "/api/v1/fixed-assets"
    private val june10: LocalDate = LocalDate.of(2026, 6, 10)

    private fun company() = InvoiceCompany { tenant, perms -> signedIn(tenant, *perms) }

    @BeforeEach
    fun midJune() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
    }

    private fun body(
        k: InvoiceCompany,
        classCode: String = "COMP",
        branch: UUID = k.c.b1,
        costCenter: UUID = k.c.cc06,
        start: String = "2026-07",
        extra: String = "",
    ) = """{"classId":"${k.c.classes.getValue(classCode)}","branchId":"$branch","costCenterId":"$costCenter","startMonth":"$start"$extra}"""

    @Test
    fun `TC-AST-004-02 posting an invoice creates one pending asset per unit`() {
        val k = company()
        // Three laptops at Q1,000.00 each IVA included, and a GASTO line that creates nothing.
        val invoice = k.invoice(listOf(k.expenseLine(11_200), k.assetLine(3, 100_000)), june10)
        val created = k.assetsOf(invoice)
        assertEquals(3, created.size)
        val base = k.lineBase(invoice, 2)
        // BR-AST-005: the base divided by the units, the last unit taking the remaining cents.
        val share = base / 3
        assertEquals(listOf(share, share, base - 2 * share), created.map { it["cost"] as Long })
        assertTrue(created.all { it["status"] == "PENDIENTE" && (it["invoice_line_no"] as Number).toInt() == 2 })
        assertTrue(created.all { (it["acquisition_date"] as java.sql.Date).toLocalDate() == june10 })
        assertTrue(created.all { it["class_id"] == k.c.classes.getValue("COMP") && it["rate_bp"] == 3333 })
        assertEquals(listOf("AF-2026-000001", "AF-2026-000002", "AF-2026-000003"), created.map { it["code"] }.sortedBy { it as String })
        assertEquals(3, auditEvents(k.tenant, "fixed_asset.create").size)

        // TC-AST-002-10 (UC-AST-002): the tab "Por completar" and the invoice's assets.
        k.c.admin
            .get(assets, "status" to "PENDIENTE")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.page.total").value(3))
            .andExpect(jsonPath("$.items[0].origin").value("FACTURA"))
            .andExpect(jsonPath("$.items[0].branch").doesNotExist())
            .andExpect(jsonPath("$.items[0].costCenter").doesNotExist())
        k.c.admin
            .get(assets, "invoiceId" to invoice.toString())
            .andExpect(jsonPath("$.page.total").value(3))
        k.c.admin
            .get(assets, "invoiceId" to UUID.randomUUID().toString())
            .andExpect(jsonPath("$.page.total").value(0))
        k.c.admin
            .get(assets, "invoiceId" to "x")
            .andExpect(status().isBadRequest)
        // TC-AST-003-05 (UC-AST-003): its origin invoice.
        val id = created[0]["id"] as UUID
        k.c.admin
            .get("$assets/$id")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("PENDIENTE"))
            .andExpect(jsonPath("$.invoice.id").value(invoice.toString()))
            .andExpect(jsonPath("$.invoice.number").value("CMP-2026-000001"))
            .andExpect(jsonPath("$.invoice.lineNo").value(2))
            .andExpect(jsonPath("$.invoice.supplierName").value("Compudata, S.A."))
            .andExpect(jsonPath("$.startMonth").doesNotExist())
            .andExpect(jsonPath("$.firstMonth").doesNotExist())
            .andExpect(jsonPath("$.description").value("Laptop Lenovo"))
        // UC-AST-010: a pending asset is in the book (its invoice posted it to the class's asset account).
        k.c.admin
            .get("$assets/book", "date" to "2026-06-30")
            .andExpect(status().isOk)
            // The classes in code order: CAM, COMP, ...
            .andExpect(jsonPath("$.classes[1].class.code").value("COMP"))
            .andExpect(jsonPath("$.classes[1].assets.length()").value(3))
            .andExpect(jsonPath("$.classes[1].assets[0].status").value("PENDIENTE"))
    }

    @Test
    fun `TC-AST-004-09 a late invoice's asset keeps the invoice date, its entry today`() {
        // Slice 13b (BR-JRN-018; ADR-0023 amendment 1, point 6, accepted as built, provisional on card a-77): May is closed, the
        // invoice dated in May posts on June 15; its asset's acquisition date is the invoice's, so May's asset book lists it.
        val k = company()
        k.c.closeMonth(2026, 5)
        val may20 = LocalDate.of(2026, 5, 20)
        val invoice = k.invoice(listOf(k.assetLine(1, 100_000)), may20)
        val entry =
            TestTenants
                .query(k.tenant, "SELECT entry_date, document_date FROM journal_entry WHERE document_id = ?", invoice)
                .single()
        assertEquals(listOf("2026-06-15", may20.toString()), listOf(entry["entry_date"], entry["document_date"]).map { it.toString() })
        val created = k.assetsOf(invoice).single()
        assertEquals(may20, (created["acquisition_date"] as java.sql.Date).toLocalDate())
        assertEquals("PENDIENTE", created["status"])
        k.c.admin
            .get("$assets/book", "date" to "2026-05-31")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.classes[1].class.code").value("COMP"))
            .andExpect(jsonPath("$.classes[1].assets.length()").value(1))
    }

    @Test
    fun `TC-AST-004-01 a pending asset completed`() {
        val k = company()
        val invoice = k.invoice(listOf(k.assetLine(1, 560_000)), june10)
        val id = k.assetsOf(invoice).single()["id"] as UUID
        k.c.admin
            .post(
                "$assets/$id/complete",
                body(k, extra = ""","businessLineId":"${k.c.line01}","description":" Laptop Lenovo T14 """"),
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.branch.code").value("0101"))
            .andExpect(jsonPath("$.costCenter.code").value("06"))
            .andExpect(jsonPath("$.businessLine.code").value("01"))
            .andExpect(jsonPath("$.startMonth").value("2026-07"))
            .andExpect(jsonPath("$.firstMonth").value("2026-07"))
            .andExpect(jsonPath("$.rateBp").value(3333))
            .andExpect(jsonPath("$.description").value("Laptop Lenovo T14"))
            .andExpect(jsonPath("$.invoice.lineNo").value(1))
        val events = auditEvents(k.tenant, "fixed_asset.complete")
        assertEquals(1, events.size)
        assertTrue(events[0].after!!.contains("\"startMonth\": \"2026-07\""), events[0].after)
        // The start month in the acquisition month, without a business line, on another asset.
        val second = k.assetsOf(k.invoice(listOf(k.assetLine(1, 560_000)), june10)).single()["id"] as UUID
        k.c.admin
            .post("$assets/$second/complete", body(k, start = "2026-06"), mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.businessLine").doesNotExist())
            .andExpect(jsonPath("$.description").value("Laptop Lenovo"))
    }

    @Test
    fun `TC-AST-004-03 refusals`() {
        val k = company()
        val invoice = k.invoice(listOf(k.assetLine(2, 560_000)), june10)
        val (id, other) = k.assetsOf(invoice).map { it["id"] as UUID }
        val ifMatch = mapOf("If-Match" to "\"1\"")
        // E1: the permission.
        signedIn(k.tenant, ASSET_READ).post("$assets/$id/complete", body(k), ifMatch).andExpect(status().isForbidden)
        // E2: the body, every fault at once.
        k.c.admin
            .post("$assets/$id/complete", """{"classId":"x","startMonth":"2026-13","extra":1}""", ifMatch)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'branchId')].code").value("REQUIRED"))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'startMonth')].code").value("INVALID_FORMAT"))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'extra')]").exists())
        // E3: an asset of another company, or none.
        val stranger = company()
        stranger.c.admin
            .post("$assets/$id/complete", body(stranger), ifMatch)
            .andExpect(status().isNotFound)
        k.c.admin
            .post("$assets/${UUID.randomUUID()}/complete", body(k), ifMatch)
            .andExpect(status().isNotFound)
        // The version.
        k.c.admin
            .post("$assets/$id/complete", body(k), mapOf("If-Match" to "\"7\""))
            .andExpect(status().isPreconditionFailed)
        // E5 (BR-AST-007): another class than its account's.
        k.c.admin
            .post("$assets/$id/complete", body(k, classCode = "MOB"), ifMatch)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("AST_CLASS_ACCOUNT_MISMATCH"))
            .andExpect(
                jsonPath("$.params.classId").value(
                    k.c.classes
                        .getValue("COMP")
                        .toString(),
                ),
            )
        // E6: values that do not exist or are inactive.
        TestDimensions.setActive(k.tenant, "cost_center", k.c.cc03, false)
        k.c.admin
            .post("$assets/$id/complete", body(k, branch = UUID.randomUUID(), costCenter = k.c.cc03), ifMatch)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'branchId')].code").value("REFERENCE_NOT_FOUND"))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'costCenterId')].code").value("REFERENCE_INACTIVE"))
        // E7: the start month before the acquisition month.
        k.c.admin
            .post("$assets/$id/complete", body(k, start = "2026-05"), ifMatch)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("startMonth"))
            .andExpect(jsonPath("$.fieldErrors[0].params.min").value("2026-06"))
        // E8: the dimension the class's expense account requires.
        k.c.requireOnExpense("COMP", "require_business_line")
        k.c.admin
            .post("$assets/$id/complete", body(k), ifMatch)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("AST_DIMENSION_REQUIRED"))
            .andExpect(jsonPath("$.params.dimension").value("BUSINESS_LINE"))
        // E9: the first month's period closed.
        k.c.closeMonth(2026, 6)
        k.c.admin
            .post("$assets/$id/complete", body(k, start = "2026-06", extra = ""","businessLineId":"${k.c.line01}""""), ifMatch)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("JRN_PERIOD_CLOSED"))
        assertEquals("PENDIENTE", k.c.row(id, "status")["status"])
        // E4: only a pending asset.
        k.c.admin
            .post("$assets/$other/complete", body(k, extra = ""","businessLineId":"${k.c.line01}""""), ifMatch)
            .andExpect(status().isOk)
        k.c.admin
            .post("$assets/$other/complete", body(k, extra = ""","businessLineId":"${k.c.line01}""""), mapOf("If-Match" to "\"2\""))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_NOT_PENDING"))
            .andExpect(jsonPath("$.params.status").value("ACTIVO"))
    }

    @Test
    fun `TC-AST-005-13 an invoice asset keeps its invoice's figures and is voided only with it`() {
        val k = company()
        val invoice = k.invoice(listOf(k.assetLine(1, 560_000)), june10)
        val id = k.assetsOf(invoice).single()["id"] as UUID
        // A pending asset is completed, never changed.
        k.c.admin
            .patch("$assets/$id", """{"serial":"SN-9"}""", "\"1\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("PENDIENTE"))
        k.c.admin
            .post("$assets/$id/complete", body(k), mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        k.c.admin
            .patch(
                "$assets/$id",
                """{"cost":1,"acquisitionDate":"2026-06-01","classId":"${k.c.classes.getValue("MOB")}","rateBp":2000}""",
                "\"2\"",
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors.length()").value(4))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
            .andExpect(jsonPath("$.fieldErrors[0].params.origin").value("FACTURA"))
        k.c.admin
            .patch("$assets/$id", """{"status":"ANULADO","reason":"Error"}""", "\"2\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.origin").value("FACTURA"))
        k.c.admin
            .patch("$assets/$id", """{"serial":"SN-9","custodian":"Tecnología","startMonth":"2026-08"}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.serial").value("SN-9"))
            .andExpect(jsonPath("$.startMonth").value("2026-08"))
    }

    @Test
    fun `TC-AST-004-04 and TC-PAY-004-17 the invoice's void sets its assets ANULADO`() {
        val k = company()
        val invoice = k.invoice(listOf(k.assetLine(2, 560_000)), june10)
        val (pending, completed) = k.assetsOf(invoice).map { it["id"] as UUID }
        k.c.admin
            .post("$assets/$completed/complete", body(k), mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        k.void(invoice).andExpect(status().isOk)
        val after = k.assetsOf(invoice)
        assertTrue(after.all { it["status"] == "ANULADO" }, after.toString())
        val row = k.c.row(pending, "void_reason, voided_by, voided_at")
        assertEquals("Registrada por error", row["void_reason"])
        assertNotNull(row["voided_by"])
        assertEquals(2, auditEvents(k.tenant, "fixed_asset.void").size)
        k.c.admin
            .post("$assets/$pending/complete", body(k), mapOf("If-Match" to "\"2\""))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_NOT_PENDING"))
        // An invoice without asset lines voids as before.
        k.void(k.invoice(listOf(k.expenseLine(11_200)), june10)).andExpect(status().isOk)
    }

    @Test
    fun `TC-AST-004-07 and TC-PAY-004-18 an invoice whose asset has a live depreciation is not voided`() {
        val k = company()
        val invoice = k.invoice(listOf(k.assetLine(1, 560_000)), june10)
        val id = k.assetsOf(invoice).single()["id"] as UUID
        k.c.admin
            .post("$assets/$id/complete", body(k, start = "2026-06"), mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        val generator = signedIn(k.tenant, ASSET_READ, DEP_POST)
        val run =
            generator
                .post("/api/v1/depreciation-runs", """{"year":2026,"month":6}""", key())
                .andExpect(status().isCreated)
                .read("$.id")
        k
            .void(invoice)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_DEPRECIATED"))
            .andExpect(jsonPath("$.params.code").value("AF-2026-000001"))
        // Its run voided first (by another person), the invoice is voided with its asset.
        signedIn(k.tenant, ASSET_READ, DEP_VOID)
            .post("/api/v1/depreciation-runs/$run/void", """{"reason":"Factura anulada"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        k.void(invoice).andExpect(status().isOk)
        assertEquals("ANULADO", k.assetsOf(invoice).single()["status"])
    }

    @Test
    fun `TC-AST-004-08 the database refuses the void of an invoice whose asset has a live depreciation, whoever writes it`() {
        val k = company()
        val invoice = k.invoice(listOf(k.assetLine(1, 560_000)), june10)
        val id = k.assetsOf(invoice).single()["id"] as UUID
        k.c.admin
            .post("$assets/$id/complete", body(k, start = "2026-06"), mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        signedIn(k.tenant, ASSET_READ, DEP_POST)
            .post("/api/v1/depreciation-runs", """{"year":2026,"month":6}""", key())
            .andExpect(status().isCreated)
        val voided = "void_reason = 'X', voided_at = now(), voided_by = '${UUID.randomUUID()}', version = version + 1"
        // A void that skips purchasing's service: the invoice alone is refused at commit (supplier_invoice_fixed_asset_tg: its asset
        // still lives); with its asset voided too, the asset's freeze refuses it first (fixed_asset_depreciated_tg). Either way no
        // path voids an invoice whose asset has a live depreciation (BR-AST-013).
        val alone =
            TestTenants.ownerAttempt(
                k.tenant,
                "SET CONSTRAINTS ALL DEFERRED",
                "SET CONSTRAINTS supplier_invoice_fixed_asset_tg IMMEDIATE",
                "UPDATE supplier_invoice SET status = 'ANULADA', $voided WHERE id = '$invoice'",
            )
        assertTrue(alone != null && alone.contains("a voided invoice has no live fixed asset"), alone)
        val withAsset =
            TestTenants.ownerAttempt(
                k.tenant,
                "UPDATE fixed_asset SET status = 'ANULADO', $voided WHERE invoice_id = '$invoice'",
                "UPDATE supplier_invoice SET status = 'ANULADA', $voided WHERE id = '$invoice'",
            )
        assertTrue(withAsset != null && withAsset.contains("keeps its figures and is not voided"), withAsset)
        // The manual journal void refuses a document's entry (JRN_ENTRY_BELONGS_TO_DOCUMENT), so the service is the one way in.
        assertEquals("ACTIVO", k.assetsOf(invoice).single()["status"])
    }

    @Test
    fun `TC-AST-004-05 the database keeps an invoice asset in step with its line`() {
        val k = company()
        val invoice = k.invoice(listOf(k.expenseLine(11_200), k.assetLine(2, 560_000)), june10)
        val (id, _) = k.assetsOf(invoice).map { it["id"] as UUID }

        // Each statement runs as the owner in a transaction rolled back, the deferred checks made immediate, so each refusal is
        // told by its own message.
        fun refused(
            fragment: String,
            vararg sql: String,
        ) {
            val error = TestTenants.ownerAttempt(k.tenant, "SET CONSTRAINTS ALL IMMEDIATE", *sql)
            assertNotNull(error, sql.joinToString())
            assertTrue(error!!.contains(fragment), "$fragment not in: $error")
        }
        val v = "version = version + 1"
        val voided = "void_reason = 'X', voided_at = now(), voided_by = '${UUID.randomUUID()}'"
        val place = "branch_id = '${k.c.b1}', cost_center_id = '${k.c.cc01}', start_month = '2026-06-01'"
        // The guard: a pending asset changes only by its completion or its void; an invoice asset keeps its line's figures.
        refused("a PENDIENTE asset changes only", "UPDATE fixed_asset SET description = 'Otro', $v WHERE id = '$id'")
        refused("keeps its invoice line's cost", "UPDATE fixed_asset SET status = 'ACTIVO', $place, cost = cost + 1, $v WHERE id = '$id'")
        refused("fixed_asset_completed_ck", "UPDATE fixed_asset SET status = 'ACTIVO', $v WHERE id = '$id'")
        refused("invoice line and creation never change", "UPDATE fixed_asset SET invoice_line_no = 1, $v WHERE id = '$id'")
        refused("ANULADO exactly when its invoice is", "UPDATE fixed_asset SET status = 'ANULADO', $voided, $v WHERE id = '$id'")
        // The deferred check: a third asset on a line of two units; an asset on the GASTO line.
        val classId = k.c.classes.getValue("COMP")
        val account = k.c.chart.getValue("121010103")

        fun insert(
            lineNo: Int,
            code: String,
        ) = "INSERT INTO fixed_asset (tenant_id, id, code, description, origin, invoice_id, invoice_line_no, status, acquisition_date, " +
            "cost, asset_account_id, class_id, rate_bp) VALUES ('${k.tenant}', '${UUID.randomUUID()}', '$code', 'X', 'FACTURA', " +
            "'$invoice', $lineNo, 'PENDIENTE', '$june10', 1, '$account', '$classId', 3333)"
        refused("at most its units", insert(2, "AF-2026-000901"))
        refused("names an ACTIVO_FIJO line", insert(1, "AF-2026-000902"))
        // An opening asset may not name an invoice line.
        refused(
            "fixed_asset_invoice_ck",
            "INSERT INTO fixed_asset (tenant_id, id, code, description, origin, invoice_id, invoice_line_no, status, acquisition_date, " +
                "cost, asset_account_id, class_id, rate_bp, branch_id, cost_center_id, start_month) VALUES ('${k.tenant}', " +
                "'${UUID.randomUUID()}', 'AF-2026-000903', 'X', 'CARGA_INICIAL', '$invoice', 2, 'ACTIVO', '$june10', 1, '$account', " +
                "'$classId', 3333, '${k.c.b1}', '${k.c.cc01}', '2026-06-01')",
        )
        // The class's asset account does not change while a pending asset names it.
        refused(
            "its asset account does not change",
            "UPDATE fixed_asset_class SET asset_account_id = '${k.c.chart.getValue(InvoiceCompany.EXPENSE)}', $v WHERE id = '$classId'",
        )
        // The invoice's void that skips its assets is refused at commit, whoever writes it (supplier_invoice_fixed_asset_tg).
        refused(
            "a voided invoice has no live fixed asset",
            "SET CONSTRAINTS ALL DEFERRED",
            "SET CONSTRAINTS supplier_invoice_fixed_asset_tg IMMEDIATE",
            "UPDATE supplier_invoice SET status = 'ANULADA', $voided, $v WHERE id = '$invoice'",
        )
        // Positive control: the assets and their invoice voided in one transaction pass both checks (made immediate afterwards,
        // which runs them on what is pending).
        assertEquals(
            null,
            TestTenants.ownerAttempt(
                k.tenant,
                "UPDATE fixed_asset SET status = 'ANULADO', $voided, $v WHERE invoice_id = '$invoice'",
                "UPDATE supplier_invoice SET status = 'ANULADA', $voided, $v WHERE id = '$invoice'",
                "SET CONSTRAINTS fixed_asset_invoice_check_tg, supplier_invoice_fixed_asset_tg IMMEDIATE",
            ),
        )
        assertEquals(2, k.assetsOf(invoice).size)
    }
}
