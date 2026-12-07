package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/** UC-AST-001, UC-AST-002, UC-AST-003: the classes, the register and an asset (BR-AST-001, BR-AST-008, BR-AST-012). */
class FixedAssetReadApiTest : AbstractApiTest() {
    private val classes = "/api/v1/fixed-asset-classes"
    private val assets = "/api/v1/fixed-assets"

    private fun company() = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }

    // ---- UC-AST-001 ----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-001-02 the classes with their accounts in code order`() {
        val c = company()
        c.asset("COMP")
        val voided = c.asset("COMP")
        c.owner(
            "UPDATE fixed_asset SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '$voided'",
        )
        c.admin
            .get(classes)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[*].code", contains("CAM", "COMP", "HERR", "INM", "LAV", "MOB", "MOTO", "OTR", "VEH")))
            .andExpect(jsonPath("$.items[1].rateBp").value(3333))
            .andExpect(jsonPath("$.items[1].name").value("Equipo de computación"))
            .andExpect(jsonPath("$.items[1].assetAccount.code").value("121010103"))
            .andExpect(jsonPath("$.items[1].assetAccount.name").value("Equipo de Computación"))
            .andExpect(jsonPath("$.items[1].accumulatedAccount.code").value("121010187"))
            .andExpect(jsonPath("$.items[1].expenseAccount.code").value("612010146"))
            .andExpect(jsonPath("$.items[1].active").value(true))
            .andExpect(jsonPath("$.items[1].assetCount").value(1))
            .andExpect(jsonPath("$.items[0].assetCount").value(0))
            .andExpect(jsonPath("$.page.hasNext").value(false))
            .andExpect(jsonPath("$.page.size").value(9))
    }

    @Test
    fun `TC-AST-001-03 filter and sort`() {
        val c = company()
        c.owner("UPDATE fixed_asset_class SET active = false, version = version + 1 WHERE code = 'OTR'")
        c.admin
            .get(classes, "active" to "false")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[*].code", contains("OTR")))
        c.admin
            .get(classes, "sort" to "-name")
            .andExpect(jsonPath("$.items[0].name").value("Vehículos"))
            .andExpect(jsonPath("$.items[8].name").value("Camiones de transporte"))
        c.admin
            .get(classes, "sort" to "rate")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("SORT_FIELD_INVALID"))
        c.admin
            .get(classes, "page" to "2")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value("page"))
        c.admin
            .get(classes, "active" to "si")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.params.param").value("active"))
    }

    @Test
    fun `TC-AST-001-04 the class guard refuses what BR-AST-001 refuses`() {
        val c = company()
        val a = c.chart
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '121020101'")

        fun insert(
            code: String,
            asset: String,
            accumulated: String,
            expense: String,
        ) = "INSERT INTO fixed_asset_class (tenant_id, code, name, rate_bp, asset_account_id, accumulated_account_id, " +
            "expense_account_id) VALUES ('${c.tenant}', '$code', 'Clase', 1000, '${a.getValue(asset)}', '${a.getValue(accumulated)}', " +
            "'${a.getValue(expense)}')"
        // An inactive account; a group account; COMP's asset account again; two equal accounts.
        val inactive = TestTenants.ownerAttempt(c.tenant, insert("X1", "121020101", "121010185", "612010144"))
        val group = TestTenants.ownerAttempt(c.tenant, insert("X2", "1210101", "121010185", "612010144"))
        val shared = TestTenants.ownerAttempt(c.tenant, insert("X3", "121010103", "121010185", "612010144"))
        val equal = TestTenants.ownerAttempt(c.tenant, insert("X4", "121010185", "121010185", "612010144"))
        assertTrue(inactive != null && inactive.contains("fixed_asset_class"), inactive)
        assertTrue(group != null && group.contains("fixed_asset_class"), group)
        assertTrue(shared != null && shared.contains("fixed_asset_class_asset_account_uq"), shared)
        assertTrue(equal != null && equal.contains("fixed_asset_class"), equal)
        // While an ACTIVO asset names the class: its asset account does not change, its rate does not fall below the asset's.
        c.asset("COMP", rateBp = 3000)
        val comp = c.classes.getValue("COMP")
        val moved =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE fixed_asset_class SET asset_account_id = '${a.getValue("121020101")}', version = version + 1 WHERE id = '$comp'",
            )
        val lowered =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE fixed_asset_class SET rate_bp = 2500, version = version + 1 WHERE id = '$comp'",
            )
        val kept =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE fixed_asset_class SET rate_bp = 3000, version = version + 1 WHERE id = '$comp'",
            )
        assertTrue(moved != null && moved.contains("BR-AST-006"), moved)
        assertTrue(lowered != null && lowered.contains("BR-AST-002"), lowered)
        assertTrue(kept == null, kept)
    }

    @Test
    fun `TC-AST-001-05 no permission`() {
        val c = company()
        signedIn(c.tenant, "account.read")
            .get(classes)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value(ASSET_READ))
    }

    @Test
    fun `TC-AST-001-06 tenant isolation`() {
        val a = company()
        val b = company()
        b.admin
            .get(classes)
            .andExpect(jsonPath("$.items[*].id", hasSize<Any>(9)))
            .andExpect(jsonPath("$.items[?(@.id == '${a.classes.getValue("COMP")}')]", hasSize<Any>(0)))
            .andExpect(jsonPath("$.items[?(@.id == '${b.classes.getValue("COMP")}')]", hasSize<Any>(1)))
    }

    // ---- UC-AST-002 ----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-002-03 body and default order`() {
        val c = company()
        val hilux =
            c.asset(
                "VEH",
                "Pick-up Toyota Hilux 2023",
                LocalDate.of(2023, 3, 15),
                28_500_000,
                15_675_000,
                "2025-12",
                "2023-04",
                c.b1,
                c.cc03,
                c.line01,
                previousCode = "ANT-0001",
                serial = "MR0FB8",
                custodian = "Gerencia",
            )
        c.asset("COMP", "Servidor")
        val voided = c.asset("MOB", "Escritorios")
        c.owner(
            "UPDATE fixed_asset SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '$voided'",
        )
        c.admin
            .get(assets)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[*].code", contains("AF-2026-000001", "AF-2026-000002", "AF-2026-000003")))
            .andExpect(jsonPath("$.page.total").value(3))
            .andExpect(jsonPath("$.items[0].id").value(hilux.toString()))
            .andExpect(jsonPath("$.items[0].previousCode").value("ANT-0001"))
            .andExpect(jsonPath("$.items[0].origin").value("CARGA_INICIAL"))
            .andExpect(jsonPath("$.items[0].status").value("ACTIVO"))
            .andExpect(jsonPath("$.items[0].class.code").value("VEH"))
            .andExpect(jsonPath("$.items[0].class.rateBp").value(2000))
            .andExpect(jsonPath("$.items[0].branch.code").value("0101"))
            .andExpect(jsonPath("$.items[0].branch.name").value("ASTRA Zona 12"))
            .andExpect(jsonPath("$.items[0].costCenter.code").value("03"))
            .andExpect(jsonPath("$.items[0].businessLine.code").value("01"))
            .andExpect(jsonPath("$.items[0].acquisitionDate").value("2023-03-15"))
            .andExpect(jsonPath("$.items[0].cost").value(28_500_000))
            .andExpect(jsonPath("$.items[0].accumulated").value(15_675_000))
            .andExpect(jsonPath("$.items[0].bookValue").value(12_825_000))
            .andExpect(jsonPath("$.items[0].version").value(1))
            .andExpect(jsonPath("$.items[1].businessLine").value(nullValue()))
            .andExpect(jsonPath("$.items[2].status").value("ANULADO"))
    }

    @Test
    fun `TC-AST-002-04 filters`() {
        val c = company()
        val one =
            c.asset(
                "COMP",
                "Computadora portátil",
                branch = c.b1,
                costCenter = c.cc01,
                serial = "SN-ÁBC",
                custodian = "Logística Muñoz",
            )
        val two = c.asset("MOB", "Escritorio ejecutivo", branch = c.b2, costCenter = c.cc03, previousCode = "EQ-100%")
        val three = c.asset("MOB", "Silla", branch = c.b2, costCenter = c.cc06)
        c.owner(
            "UPDATE fixed_asset SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '$three'",
        )

        fun ids(vararg query: Pair<String, String>) =
            c.admin
                .get(assets, *query)
                .andExpect(status().isOk)
                .read("$.items[*].id")

        assertTrue(ids("status" to "ACTIVO") == "[\"$one\",\"$two\"]")
        assertTrue(ids("status" to "ACTIVO", "status" to "ANULADO") == "[\"$one\",\"$two\",\"$three\"]")
        assertTrue(ids("classId" to c.classes.getValue("MOB").toString()) == "[\"$two\",\"$three\"]")
        assertTrue(ids("branchId" to c.b1.toString()) == "[\"$one\"]")
        assertTrue(ids("costCenterId" to c.cc06.toString()) == "[\"$three\"]")
        assertTrue(ids("q" to "portatil") == "[\"$one\"]")
        assertTrue(ids("q" to "sn-abc") == "[\"$one\"]")
        assertTrue(ids("q" to "LOGISTICA") == "[\"$one\"]")
        assertTrue(ids("q" to "munoz") == "[\"$one\"]")
        assertTrue(ids("q" to "eq-100") == "[\"$two\"]")
        assertTrue(ids("q" to "100%") == "[\"$two\"]")
        assertTrue(ids("q" to "1%0") == "[]")
        c.admin
            .get(assets, "q" to "silla", "status" to "ACTIVO")
            .andExpect(jsonPath("$.page.total").value(0))
    }

    @Test
    fun `TC-AST-002-05 sorts`() {
        val c = company()
        val a = c.asset(branch = c.b2, costCenter = c.cc01, acquired = LocalDate.of(2024, 5, 1))
        val b = c.asset(branch = c.b1, costCenter = c.cc03, acquired = LocalDate.of(2024, 5, 1))
        val d = c.asset(branch = c.b1, costCenter = c.cc01, acquired = LocalDate.of(2023, 1, 1))
        val e = c.asset(branch = c.b1, costCenter = c.cc01, acquired = LocalDate.of(2025, 1, 1))
        assertTrue(c.admin.get(assets, "sort" to "location").read("$.items[*].id") == "[\"$d\",\"$e\",\"$b\",\"$a\"]")
        val byDate = c.admin.get(assets, "sort" to "-acquisitionDate").read("$.items[*].id")
        val tie = listOf(a, b).sortedByDescending { it.toString() } // a tie by the id, in the last key's direction
        assertTrue(byDate == "[\"$e\",\"${tie[0]}\",\"${tie[1]}\",\"$d\"]", byDate)
        c.admin
            .get(assets, "sort" to "cost")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("SORT_FIELD_INVALID"))
    }

    @Test
    fun `TC-AST-002-06 paging`() {
        val c = company()
        repeat(5) { c.asset() }
        val seen = mutableListOf<String>()
        listOf(Triple("1", 2, true), Triple("2", 2, true), Triple("3", 1, false)).forEach { (page, count, next) ->
            val result =
                c.admin
                    .get(assets, "size" to "2", "page" to page)
                    .andExpect(jsonPath("$.items", hasSize<Any>(count)))
                    .andExpect(jsonPath("$.page.hasNext").value(next))
                    .andExpect(jsonPath("$.page.total").value(5))
            seen += result.read("$.items[*].code").removeSurrounding("[", "]").split(",")
        }
        assertTrue(seen.distinct().size == 5, seen.toString())
    }

    @Test
    fun `TC-AST-002-07 invalid parameters`() {
        val c = company()
        listOf(
            listOf("status" to "PERDIDO") to "status",
            listOf("classId" to "x") to "classId",
            listOf("q" to "x".repeat(51)) to "q",
            listOf("branchId" to UUID.randomUUID().toString(), "branchId" to UUID.randomUUID().toString()) to "branchId",
            listOf("foo" to "1") to "foo",
        ).forEach { (query, param) ->
            c.admin
                .get(assets, *query.toTypedArray())
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(param))
        }
        c.admin.get(assets, "size" to "500").andExpect(status().isBadRequest)
    }

    @Test
    fun `TC-AST-002-08 no permission`() {
        val c = company()
        signedIn(c.tenant, "account.read")
            .get(assets)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value(ASSET_READ))
    }

    @Test
    fun `TC-AST-002-09 tenant isolation`() {
        val a = company()
        val b = company()
        a.asset()
        val mine = b.asset()
        assertTrue(b.admin.get(assets).read("$.items[*].id") == "[\"$mine\"]")
        b.admin.get(assets, "classId" to a.classes.getValue("COMP").toString()).andExpect(jsonPath("$.page.total").value(0))
    }

    // ---- UC-AST-003 ----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-003-02 body`() {
        val c = company()
        val server =
            c.asset(
                "COMP",
                "Servidor de archivos",
                LocalDate.of(2024, 6, 20),
                4_200_000,
                2_099_790,
                "2025-12",
                "2024-07",
                c.b1,
                c.cc06,
                reference = "FAC 33-0912",
            )
        val full = c.asset("MOB", cost = 100_000, accumulated = 100_000, through = "2025-06")
        val fresh = c.asset("MOB", acquired = LocalDate.of(2026, 2, 3), start = "2026-03")
        c.admin
            .get("$assets/$server")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.reference").value("FAC 33-0912"))
            .andExpect(jsonPath("$.class.code").value("COMP"))
            .andExpect(jsonPath("$.rateBp").value(3333))
            .andExpect(jsonPath("$.assetAccount.code").value("121010103"))
            .andExpect(jsonPath("$.accumulatedAccount.code").value("121010187"))
            .andExpect(jsonPath("$.expenseAccount.code").value("612010146"))
            .andExpect(jsonPath("$.costCenter.code").value("06"))
            .andExpect(jsonPath("$.startMonth").value("2024-07"))
            .andExpect(jsonPath("$.openingAccumulated").value(2_099_790))
            .andExpect(jsonPath("$.depreciatedThrough").value("2025-12"))
            .andExpect(jsonPath("$.firstMonth").value("2026-01"))
            .andExpect(jsonPath("$.accumulated").value(2_099_790))
            .andExpect(jsonPath("$.bookValue").value(2_100_210))
            .andExpect(jsonPath("$.depreciation", hasSize<Any>(0)))
            .andExpect(jsonPath("$.voidReason").value(nullValue()))
            .andExpect(jsonPath("$.voidedByName").value(nullValue()))
            .andExpect(jsonPath("$.createdAt").exists())
            .andExpect(jsonPath("$.version").value(1))
        c.admin
            .get("$assets/$full")
            .andExpect(jsonPath("$.firstMonth").value(nullValue()))
            .andExpect(jsonPath("$.bookValue").value(0))
        c.admin
            .get("$assets/$fresh")
            .andExpect(jsonPath("$.firstMonth").value("2026-03"))
            .andExpect(jsonPath("$.depreciatedThrough").value(nullValue()))
    }

    @Test
    fun `TC-AST-003-03 not found`() {
        val c = company()
        c.admin
            .get("$assets/${UUID.randomUUID()}")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
        c.admin.get("$assets/abc").andExpect(status().isNotFound)
    }

    @Test
    fun `TC-AST-003-04 no permission and tenant isolation`() {
        val a = company()
        val b = company()
        val asset = a.asset()
        b.admin.get("$assets/$asset").andExpect(status().isNotFound)
        signedIn(a.tenant, "account.read").get("$assets/$asset").andExpect(status().isForbidden)
    }
}
