package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-AST-006: the opening load (BR-AST-002, BR-AST-006, BR-AST-008). */
class FixedAssetLoadApiTest : AbstractApiTest() {
    private val path = "/api/v1/fixed-assets/opening-load"
    private val sha = "9f2c1b0d4e8a7c6b5a4f3e2d1c0b9a8f7e6d5c4b3a2f1e0d9c8b7a6f5e4d3c2b"

    @BeforeEach
    fun midYear() {
        // The current month is June 2026 (Guatemala) in every case.
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
    }

    private fun company() = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }

    /** One row with the fields of the use case's sample, each overridable by [fields] (a JSON fragment replacing the keys it names). */
    private fun row(vararg fields: Pair<String, Any?>): String {
        val base =
            linkedMapOf<String, Any?>(
                "classCode" to "COMP",
                "description" to "Laptop Lenovo T14",
                "serial" to "PF3XYZ",
                "custodian" to "Contabilidad",
                "previousCode" to "EQ-114",
                "reference" to "FAC 4471",
                "acquisitionDate" to "2025-02-10",
                "cost" to 1_250_000,
                "openingAccumulated" to 381_909,
                "depreciatedThrough" to "2025-12",
                "startMonth" to "2025-02",
                "rateBp" to 3333,
                "branchCode" to "0101",
                "costCenterCode" to "01",
                "businessLineCode" to null,
            )
        fields.forEach { (k, v) -> if (v == DROP) base.remove(k) else base[k] = v }
        return base.entries.joinToString(",", "{", "}") { (k, v) ->
            "\"$k\":" +
                when (v) {
                    null -> "null"
                    is String -> if (v.startsWith(RAW)) v.removePrefix(RAW) else "\"$v\""
                    else -> v.toString()
                }
        }
    }

    private fun body(
        vararg rows: String,
        file: String = """"fileName":"activos-iniciales.csv","fileSha256":"$sha",""",
    ) = "{$file\"rows\":[${rows.joinToString(",")}]}"

    private fun AssetCompany.load(
        body: String,
        by: com.bbacore.testsupport.TestClient = admin,
        headers: Map<String, String> = key(),
    ): ResultActions = by.post(path, body, headers)

    private fun count(c: AssetCompany) = TestTenants.query(c.tenant, "SELECT count(*) AS n FROM fixed_asset").single()["n"] as Long

    @Test
    fun `TC-AST-006-02 load and audit`() {
        val c = company()
        LedgerSeed.openYear(c.tenant, 2026)
        val result =
            c
                .load(
                    body(
                        row(
                            "previousCode" to "EQ-1",
                            "openingAccumulated" to 0,
                            "depreciatedThrough" to null,
                            "rateBp" to DROP,
                            "startMonth" to "2026-07",
                        ),
                        row(
                            "previousCode" to "EQ-2",
                            "classCode" to "VEH",
                            "rateBp" to 1500,
                            "branchCode" to "0201",
                            "businessLineCode" to "01",
                        ),
                    ),
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.items[0].index").value(0))
                .andExpect(jsonPath("$.items[0].code").value("AF-2026-000001"))
                .andExpect(jsonPath("$.items[1].code").value("AF-2026-000002"))
        val first = UUID.fromString(result.read("$.items[0].id"))
        val second = UUID.fromString(result.read("$.items[1].id"))
        c.admin
            .get("/api/v1/fixed-assets/$first")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.origin").value("CARGA_INICIAL"))
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.rateBp").value(3333))
            .andExpect(jsonPath("$.assetAccount.code").value("121010103"))
            .andExpect(jsonPath("$.firstMonth").value("2026-07"))
            .andExpect(jsonPath("$.createdByName").exists())
            .andExpect(jsonPath("$.previousCode").value("EQ-1"))
        c.admin
            .get("/api/v1/fixed-assets/$second")
            .andExpect(jsonPath("$.class.code").value("VEH"))
            .andExpect(jsonPath("$.assetAccount.code").value("121010108"))
            .andExpect(jsonPath("$.rateBp").value(1500))
            .andExpect(jsonPath("$.branch.code").value("0201"))
            .andExpect(jsonPath("$.businessLine.code").value("01"))
            .andExpect(jsonPath("$.openingAccumulated").value(381_909))
            .andExpect(jsonPath("$.depreciatedThrough").value("2025-12"))
        val events = auditEvents(c.tenant, "fixed_asset.load")
        assertEquals(listOf(first, second), events.map { it.entityId })
        assertTrue(events[1].after!!.contains("\"fileSha256\": \"$sha\""), events[1].after)
        assertTrue(events[1].after!!.contains("\"fileName\": \"activos-iniciales.csv\""), events[1].after)
        assertTrue(events[1].after!!.contains("\"index\": 1"), events[1].after)
        // UC-AST-005 E13 (BR-APR-007, the user's decision 2026-12-08): the loader does not take out what it loaded; another
        // holder of fixed_asset.update does.
        c.admin
            .patch("/api/v1/fixed-assets/$first", """{"status":"ANULADO","reason":"Cargado por error"}""", "\"1\"")
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("JRN_VOID_BY_AUTHOR"))
            .andExpect(jsonPath("$.params.document").value("FIXED_ASSET"))
        signedIn(c.tenant, ASSET_READ, ASSET_UPDATE)
            .patch("/api/v1/fixed-assets/$first", """{"status":"ANULADO","reason":"Cargado por error"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ANULADO"))
    }

    @Test
    fun `TC-AST-006-03 validation`() {
        val c = company()
        listOf(
            body() to ("rows" to "OUT_OF_RANGE"),
            body(*Array(201) { row() }) to ("rows" to "TOO_LONG"),
            body(row("classCode" to DROP)) to ("rows[0].classCode" to "REQUIRED"),
            body(row("description" to " ")) to ("rows[0].description" to "REQUIRED"),
            body(row("acquisitionDate" to DROP)) to ("rows[0].acquisitionDate" to "REQUIRED"),
            body(row("startMonth" to DROP)) to ("rows[0].startMonth" to "REQUIRED"),
            body(row("branchCode" to DROP)) to ("rows[0].branchCode" to "REQUIRED"),
            body(row("costCenterCode" to DROP)) to ("rows[0].costCenterCode" to "REQUIRED"),
            body(row("cost" to 0)) to ("rows[0].cost" to "OUT_OF_RANGE"),
            body(row("cost" to "${RAW}12.5")) to ("rows[0].cost" to "INVALID_FORMAT"),
            body(row("openingAccumulated" to 1_250_001)) to ("rows[0].openingAccumulated" to "OUT_OF_RANGE"),
            body(row("openingAccumulated" to 0)) to ("rows[0].depreciatedThrough" to "NOT_ALLOWED_VALUE"),
            body(row("depreciatedThrough" to null)) to ("rows[0].depreciatedThrough" to "REQUIRED"),
            body(row("startMonth" to "2025-01")) to ("rows[0].startMonth" to "OUT_OF_RANGE"),
            body(row("depreciatedThrough" to "2025-01")) to ("rows[0].depreciatedThrough" to "OUT_OF_RANGE"),
            body(
                row("acquisitionDate" to "2026-06-16", "startMonth" to "2026-06", "openingAccumulated" to 0, "depreciatedThrough" to null),
            ) to
                ("rows[0].acquisitionDate" to "OUT_OF_RANGE"),
            body(row("startMonth" to "2026-13")) to ("rows[0].startMonth" to "INVALID_FORMAT"),
            body(row("rateBp" to 0)) to ("rows[0].rateBp" to "OUT_OF_RANGE"),
            body(row("color" to "rojo")) to ("rows[0].color" to "UNKNOWN_FIELD"),
            body(row(), file = """"fileSha256":"xyz",""") to ("fileSha256" to "INVALID_FORMAT"),
        ).forEach { (b, error) ->
            c
                .load(b)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == '${error.first}')].code", hasItem(error.second)))
        }
        // Every error in one answer, each on its row's path.
        c
            .load(body(row(), row("cost" to 0), row("classCode" to DROP)))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("rows[1].cost")))
            .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("rows[2].classCode")))
        assertEquals(0L, count(c))
    }

    @Test
    fun `TC-AST-006-04 codes and rate`() {
        val c = company()
        TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "03"), "0301", active = false)
        c
            .load(
                body(
                    row("classCode" to "XX", "branchCode" to "9999", "costCenterCode" to "99", "businessLineCode" to "99"),
                    row("branchCode" to "0301"),
                    row("rateBp" to 4000),
                ),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors", hasSize<Any>(6)))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'rows[0].classCode')].code", hasItem("REFERENCE_NOT_FOUND")))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'rows[0].branchCode')].code", hasItem("REFERENCE_NOT_FOUND")))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'rows[0].costCenterCode')].code", hasItem("REFERENCE_NOT_FOUND")))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'rows[0].businessLineCode')].code", hasItem("REFERENCE_NOT_FOUND")))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'rows[1].branchCode')].code", hasItem("REFERENCE_INACTIVE")))
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'rows[2].rateBp')].params.max", hasItem(3333)))
        c.owner("UPDATE fixed_asset_class SET active = false, version = version + 1 WHERE code = 'OTR'")
        c
            .load(body(row("classCode" to "OTR")))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("rows[0].classCode"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_INACTIVE"))
        assertEquals(0L, count(c))
    }

    @Test
    fun `TC-AST-006-05 dimension required`() {
        val c = company()
        LedgerSeed.openYear(c.tenant, 2026)
        c.requireOnExpense("MOB", "require_business_line")
        c
            .load(body(row(), row("classCode" to "MOB", "rateBp" to 2000)))
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("AST_DIMENSION_REQUIRED"))
            .andExpect(jsonPath("$.params.index").value(1))
            .andExpect(jsonPath("$.params.dimension").value("BUSINESS_LINE"))
        assertEquals(0L, count(c))
        c.load(body(row(), row("classCode" to "MOB", "rateBp" to 2000, "businessLineCode" to "01"))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-AST-006-06 periods`() {
        val c = company()
        LedgerSeed.openYear(c.tenant, 2026)
        c.closeMonth(2026, 1)
        c
            .load(body(row("depreciatedThrough" to "2025-12")))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("JRN_PERIOD_CLOSED"))
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(1))
        c
            .load(body(row("depreciatedThrough" to "2025-12"), row("depreciatedThrough" to "2025-10")))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("JRN_PERIOD_MISSING"))
            .andExpect(jsonPath("$.params.year").value(2025))
            .andExpect(jsonPath("$.params.month").value(11))
        assertEquals(0L, count(c))
        // A fully depreciated asset holds no period; nor does a first month after the current one.
        c
            .load(body(row("openingAccumulated" to 1_250_000, "depreciatedThrough" to "2025-06")))
            .andExpect(status().isCreated)
        c
            .load(
                body(
                    row(
                        "acquisitionDate" to LocalDate.of(2026, 5, 2).toString(),
                        "startMonth" to "2026-08",
                        "openingAccumulated" to 0,
                        "depreciatedThrough" to null,
                    ),
                ),
            ).andExpect(status().isCreated)
        assertEquals(2L, count(c))
    }

    @Test
    fun `TC-AST-006-07 idempotent replay`() {
        val c = company()
        LedgerSeed.openYear(c.tenant, 2026)
        val headers = key()
        val first = c.load(body(row()), headers = headers).andExpect(status().isCreated).read("$.items[0].id")
        c
            .load(body(row()), headers = headers)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.items[0].id").value(first))
        c
            .load(body(row("description" to "Otra")), headers = headers)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
        assertEquals(1L, count(c))
        assertEquals(1, auditEvents(c.tenant, "fixed_asset.load").size)
    }

    @Test
    fun `TC-AST-006-08 no permission and tenant isolation`() {
        val a = company()
        val b = TestTenants.create()
        LedgerSeed.chart(b)
        val bAdmin = signedIn(b, *ALL)
        a
            .load(body(row()), by = signedIn(a.tenant, ASSET_READ))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value(ASSET_IMPORT))
        bAdmin
            .post(path, body(row()), key())
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'rows[0].classCode')].code", hasItem("REFERENCE_NOT_FOUND")))
        assertEquals(0L, count(a))
    }

    private companion object {
        val DROP = Any()
        const val RAW = "\u0000raw:"
    }
}
