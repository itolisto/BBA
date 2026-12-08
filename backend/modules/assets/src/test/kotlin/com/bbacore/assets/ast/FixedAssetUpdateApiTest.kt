package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-AST-005: change an asset, or void a mistaken opening asset (BR-AST-002, BR-AST-006, BR-AST-008). */
class FixedAssetUpdateApiTest : AbstractApiTest() {
    private val assets = "/api/v1/fixed-assets"

    private fun company() = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }

    private fun today() = LocalDate.ofInstant(clock.instant(), ZoneId.of("America/Guatemala"))

    @Test
    fun `TC-AST-005-02 change and audit`() {
        val c = company()
        val id = c.asset(serial = "SN-1", custodian = "Contabilidad")
        c.admin
            .patch("$assets/$id", """{"description":" Laptop Lenovo ","serial":null,"custodian":"Tecnología"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.version").value(2))
            .andExpect(jsonPath("$.description").value("Laptop Lenovo"))
            .andExpect(jsonPath("$.serial").value(nullValue()))
            .andExpect(jsonPath("$.custodian").value("Tecnología"))
        val events = auditEvents(c.tenant, "fixed_asset.update")
        assertEquals(1, events.size)
        assertEquals(id, events[0].entityId)
        assertTrue(events[0].before!!.contains("\"serial\": \"SN-1\""), events[0].before)
        assertTrue(events[0].after!!.contains("\"custodian\": \"Tecnología\""), events[0].after)
        assertTrue(!events[0].after!!.contains("rateBp"), events[0].after)
    }

    @Test
    fun `TC-AST-005-03 class, rate and amounts`() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
        val c = company()
        LedgerSeed.openYear(c.tenant, 2026)
        val id = c.asset("COMP", cost = 1_200_000)
        val mob = c.classes.getValue("MOB")
        c.admin
            .patch("$assets/$id", """{"classId":"$mob"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.class.code").value("MOB"))
            .andExpect(jsonPath("$.assetAccount.code").value("121010102"))
            .andExpect(jsonPath("$.accumulatedAccount.code").value("121010186"))
            .andExpect(jsonPath("$.rateBp").value(2000))
        c.admin
            .patch("$assets/$id", """{"rateBp":1500}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.rateBp").value(1500))
        c.admin
            .patch("$assets/$id", """{"rateBp":2500}""", "\"3\"")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("rateBp"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value(2000))
        c.admin
            .patch("$assets/$id", """{"cost":1000000,"openingAccumulated":400000,"depreciatedThrough":"2025-12"}""", "\"3\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.cost").value(1_000_000))
            .andExpect(jsonPath("$.accumulated").value(400_000))
            .andExpect(jsonPath("$.bookValue").value(600_000))
            .andExpect(jsonPath("$.firstMonth").value("2026-01"))
    }

    @Test
    fun `TC-AST-005-04 validation`() {
        val c = company()
        val id = c.asset(cost = 1_000_000, accumulated = 300_000, through = "2025-10", acquired = LocalDate.of(2025, 1, 10))
        val tomorrow = today().plusDays(1)
        listOf(
            """{"description":null}""" to ("description" to "REQUIRED"),
            """{"code":"AF-2026-000009"}""" to ("code" to "UNKNOWN_FIELD"),
            """{"branchId":"${c.b2}"}""" to ("branchId" to "UNKNOWN_FIELD"),
            """{"costCenterId":"${c.cc03}"}""" to ("costCenterId" to "UNKNOWN_FIELD"),
            """{"status":"ACTIVO","reason":"x"}""" to ("status" to "NOT_ALLOWED_VALUE"),
            """{"status":"ANULADO"}""" to ("reason" to "REQUIRED"),
            """{"status":"ANULADO","reason":"x","custodian":"y"}""" to ("status" to "NOT_ALLOWED_VALUE"),
            """{"reason":"x"}""" to ("reason" to "NOT_ALLOWED_VALUE"),
            """{"startMonth":"2026-13"}""" to ("startMonth" to "INVALID_FORMAT"),
            """{"startMonth":"2024-12"}""" to ("startMonth" to "OUT_OF_RANGE"),
            """{"openingAccumulated":1000001}""" to ("openingAccumulated" to "OUT_OF_RANGE"),
            """{"openingAccumulated":0}""" to ("depreciatedThrough" to "NOT_ALLOWED_VALUE"),
            """{"depreciatedThrough":null}""" to ("depreciatedThrough" to "REQUIRED"),
            """{"depreciatedThrough":"2024-12"}""" to ("depreciatedThrough" to "OUT_OF_RANGE"),
            """{"acquisitionDate":"$tomorrow"}""" to ("acquisitionDate" to "OUT_OF_RANGE"),
            """{"cost":0}""" to ("cost" to "OUT_OF_RANGE"),
            """{"cost":12.5}""" to ("cost" to "INVALID_FORMAT"),
            """{"rateBp":0}""" to ("rateBp" to "OUT_OF_RANGE"),
            """{"serial":"${"x".repeat(61)}"}""" to ("serial" to "TOO_LONG"),
        ).forEach { (body, error) ->
            c.admin
                .patch("$assets/$id", body, "\"1\"")
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem(error.first)))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == '${error.first}')].code", hasItem(error.second)))
        }
        assertEquals(1L, c.row(id, "version")["version"])
    }

    @Test
    fun `TC-AST-005-05 references`() {
        val c = company()
        val id = c.asset("COMP")
        c.owner("UPDATE fixed_asset_class SET active = false, version = version + 1 WHERE code = 'OTR'")
        val inactiveLine = TestDimensions.businessLine(c.tenant, "09", active = false)
        listOf(
            """{"classId":"${UUID.randomUUID()}"}""" to ("classId" to "REFERENCE_NOT_FOUND"),
            """{"classId":"${c.classes.getValue("OTR")}"}""" to ("classId" to "REFERENCE_INACTIVE"),
            """{"businessLineId":"$inactiveLine"}""" to ("businessLineId" to "REFERENCE_INACTIVE"),
            """{"businessLineId":"${UUID.randomUUID()}"}""" to ("businessLineId" to "REFERENCE_NOT_FOUND"),
        ).forEach { (body, error) ->
            c.admin
                .patch("$assets/$id", body, "\"1\"")
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.fieldErrors[0].field").value(error.first))
                .andExpect(jsonPath("$.fieldErrors[0].code").value(error.second))
        }
    }

    @Test
    fun `TC-AST-005-06 dimension required`() {
        val c = company()
        c.requireOnExpense("MOB", "require_business_line")
        c.requireOnExpense("LAV", "require_project")
        val mob = c.asset("MOB", businessLine = c.line01)
        c.admin
            .patch("$assets/$mob", """{"businessLineId":null}""", "\"1\"")
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("AST_DIMENSION_REQUIRED"))
            .andExpect(jsonPath("$.params.dimension").value("BUSINESS_LINE"))
        c.admin
            .patch("$assets/$mob", """{"classId":"${c.classes.getValue("LAV")}"}""", "\"1\"")
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.params.dimension").value("PROJECT"))
        // A change of another field does not ask again.
        c.admin.patch("$assets/$mob", """{"custodian":"Bodega"}""", "\"1\"").andExpect(status().isOk)
        assertEquals(c.line01, c.row(mob, "business_line_id")["business_line_id"])
    }

    @Test
    fun `TC-AST-005-07 closed and missing periods`() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
        val c = company()
        LedgerSeed.openYear(c.tenant, 2026)
        c.closeMonth(2026, 1)
        val id = c.asset(cost = 1_200_000, accumulated = 100_000, through = "2025-11", acquired = LocalDate.of(2025, 1, 10))
        c.admin
            .patch("$assets/$id", """{"depreciatedThrough":"2025-12"}""", "\"1\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("JRN_PERIOD_CLOSED"))
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(1))
        c.admin
            .patch("$assets/$id", """{"depreciatedThrough":"2025-10"}""", "\"1\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("JRN_PERIOD_MISSING"))
            .andExpect(jsonPath("$.params.year").value(2025))
            .andExpect(jsonPath("$.params.month").value(11))
        // Fully depreciated: nothing left to depreciate, so the closed month is not held.
        c.admin
            .patch("$assets/$id", """{"openingAccumulated":1200000,"depreciatedThrough":"2025-12"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.firstMonth").value(nullValue()))
        // A first month after the current one is not checked.
        val later = c.asset(acquired = LocalDate.of(2026, 6, 1))
        c.admin
            .patch("$assets/$later", """{"startMonth":"2027-02"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.firstMonth").value("2027-02"))
    }

    @Test
    fun `TC-AST-005-08 void a mistaken opening asset`() {
        val c = company()
        val id = c.asset()
        c.admin
            .patch("$assets/$id", """{"status":"ANULADO","reason":"Cargado dos veces"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ANULADO"))
            .andExpect(jsonPath("$.voidReason").value("Cargado dos veces"))
            .andExpect(jsonPath("$.voidedBy").exists())
            .andExpect(jsonPath("$.voidedByName").exists())
            .andExpect(jsonPath("$.voidedAt").exists())
            .andExpect(jsonPath("$.version").value(2))
        c.admin
            .patch("$assets/$id", """{"custodian":"x"}""", "\"2\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("ANULADO"))
        val events = auditEvents(c.tenant, "fixed_asset.void")
        assertEquals(1, events.size)
        assertEquals("WARNING", events[0].severity)
        assertTrue(events[0].after!!.contains("Cargado dos veces"))
        // The guard refuses, as the owner: a change of an ANULADO asset, a branch move of an ACTIVO one, a status back to ACTIVO.
        val active = c.asset()
        val refusedVoided =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE fixed_asset SET custodian = 'y', version = version + 1 WHERE id = '$id'",
            )
        val refusedMove =
            TestTenants.ownerAttempt(c.tenant, "UPDATE fixed_asset SET branch_id = '${c.b2}', version = version + 1 WHERE id = '$active'")
        val refusedBack =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE fixed_asset SET status = 'ACTIVO', void_reason = NULL, voided_at = NULL, voided_by = NULL, " +
                    "version = version + 1 WHERE id = '$id'",
            )
        assertTrue(refusedVoided != null && refusedVoided.contains("fixed_asset"), refusedVoided)
        assertTrue(refusedMove != null && refusedMove.contains("fixed_asset"), refusedMove)
        assertTrue(refusedBack != null && refusedBack.contains("fixed_asset"), refusedBack)
        val refusedVoidWithCost =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE fixed_asset SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                    "cost = cost + 1, version = version + 1 WHERE id = '$active'",
            )
        assertTrue(refusedVoidWithCost != null && refusedVoidWithCost.contains("a void changes nothing"), refusedVoidWithCost)
    }

    @Test
    fun `TC-AST-005-15 the loader does not void what it loaded`() {
        val c = company()
        // E13 (BR-APR-007, the user's decision 2026-12-08): the administrator who loaded it, holding every asset permission.
        val loader = c.idOf(c.admin)
        val id = c.asset(createdBy = loader)
        c.admin
            .patch("$assets/$id", """{"status":"ANULADO","reason":"Cargado dos veces"}""", "\"1\"")
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("JRN_VOID_BY_AUTHOR"))
            .andExpect(jsonPath("$.params.document").value("FIXED_ASSET"))
        assertEquals("ACTIVO", c.row(id, "status")["status"])
        assertEquals(0, auditEvents(c.tenant, "fixed_asset.void").size)
        // The loader still changes it; the database refuses the loader's void whoever writes it (fixed_asset_void_author_tg).
        c.admin
            .patch("$assets/$id", """{"custodian":"Tecnología"}""", "\"1\"")
            .andExpect(status().isOk)
        val voided = "status = 'ANULADO', void_reason = 'x', voided_at = now(), version = version + 1"
        val refused = TestTenants.ownerAttempt(c.tenant, "UPDATE fixed_asset SET $voided, voided_by = '$loader' WHERE id = '$id'")
        assertTrue(refused != null && refused.contains("does not void it"), refused)
        assertEquals(
            null,
            TestTenants.ownerAttempt(c.tenant, "UPDATE fixed_asset SET $voided, voided_by = '${UUID.randomUUID()}' WHERE id = '$id'"),
        )
        // Another holder of fixed_asset.update voids it.
        signedIn(c.tenant, ASSET_READ, ASSET_UPDATE)
            .patch("$assets/$id", """{"status":"ANULADO","reason":"Cargado dos veces"}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ANULADO"))
    }

    @Test
    fun `TC-AST-005-12 the asset guard breaks each invariant`() {
        val c = company()
        val id = c.asset("COMP", cost = 1_000_000)
        val mobAccount = c.chart.getValue("121010102")

        fun update(set: String) = TestTenants.ownerAttempt(c.tenant, "UPDATE fixed_asset SET $set WHERE id = '$id'")

        fun expect(
            message: String?,
            part: String,
        ) = assertTrue(message != null && message.contains(part), message)
        expect(update("asset_account_id = '$mobAccount', version = version + 1"), "BR-AST-006")
        expect(update("rate_bp = 4000, version = version + 1"), "BR-AST-002")
        expect(update("code = 'AF-2026-999999', version = version + 1"), "never change")
        expect(update("origin = 'FACTURA', version = version + 1"), "never change")
        expect(update("custodian = 'x', version = version + 2"), "version goes up by one")
        expect(update("custodian = 'x'"), "version goes up by one")
        expect(
            update("opening_accumulated = cost + 1, depreciated_through = '2025-12-01', version = version + 1"),
            "fixed_asset_opening_ck",
        )
        // An insert into an inactive class, or ANULADO from the start.
        c.owner("UPDATE fixed_asset_class SET active = false, version = version + 1 WHERE code = 'OTR'")
        val otr = c.classes.getValue("OTR")
        val otrAccount = c.chart.getValue("121010109")

        fun insert(
            classId: UUID,
            account: UUID,
            extra: String = "",
            values: String = "",
        ) = TestTenants.ownerAttempt(
            c.tenant,
            "INSERT INTO fixed_asset (tenant_id, code, description, origin, acquisition_date, cost, asset_account_id, class_id, " +
                "rate_bp, branch_id, cost_center_id, start_month$extra) VALUES ('${c.tenant}', 'AF-2026-000099', 'x', 'CARGA_INICIAL', " +
                "'2025-01-10', 100000, '$account', '$classId', 1000, '${c.b1}', '${c.cc01}', '2025-01-01'$values)",
        )
        expect(insert(otr, otrAccount), "inactive")
        expect(
            insert(
                c.classes.getValue("COMP"),
                c.chart.getValue("121010103"),
                ", status, void_reason, voided_at, voided_by",
                ", 'ANULADO', 'x', now(), '${UUID.randomUUID()}'",
            ),
            "starts ACTIVO",
        )
        assertTrue(insert(c.classes.getValue("COMP"), c.chart.getValue("121010103")) == null)
    }

    @Test
    fun `TC-AST-005-09 nothing changes`() {
        val c = company()
        val id = c.asset(custodian = "Contabilidad")
        c.admin
            .patch("$assets/$id", """{"custodian":"Contabilidad","rateBp":3333}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
        assertEquals(0, auditEvents(c.tenant, "fixed_asset.update").size)
    }

    @Test
    fun `TC-AST-005-10 stale and missing version`() {
        val c = company()
        val id = c.asset()
        c.admin.patch("$assets/$id", """{"custodian":"a"}""", "\"1\"").andExpect(status().isOk)
        c.admin
            .patch("$assets/$id", """{"custodian":"b"}""", "\"1\"")
            .andExpect(status().isPreconditionFailed)
            .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
            .andExpect(jsonPath("$.params.current").value(2))
        c.admin
            .patch("$assets/$id", """{"custodian":"b"}""")
            .andExpect(status().isPreconditionRequired)
            .andExpect(jsonPath("$.code").value("VERSION_REQUIRED"))
    }

    @Test
    fun `TC-AST-005-11 no permission and tenant isolation`() {
        val a = company()
        val b = company()
        val id = a.asset(custodian = "Original")
        signedIn(a.tenant, ASSET_READ)
            .patch("$assets/$id", """{"custodian":"x"}""", "\"1\"")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value(ASSET_UPDATE))
        b.admin.patch("$assets/$id", """{"custodian":"x"}""", "\"1\"").andExpect(status().isNotFound)
        assertEquals("Original", a.row(id, "custodian")["custodian"])
    }
}
