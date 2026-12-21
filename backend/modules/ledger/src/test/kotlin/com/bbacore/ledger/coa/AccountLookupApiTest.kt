package com.bbacore.ledger.coa

import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-COA-010: Look up accounts for a form's pickers (BR-AUTH-017); TC-COA-002-13 holds the chart's own endpoints closed to it. */
class AccountLookupApiTest : CoaApiTest() {
    private val lookup = "account.lookup"
    private val path = "/api/v1/account-lookup"

    private fun role(
        tenant: UUID,
        role: String,
        account: UUID,
    ) = TestTenants.asOwner(tenant) { connection ->
        connection.createStatement().use {
            it.execute("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '$account')")
        }
    }

    private fun owner(
        tenant: UUID,
        vararg sql: String,
    ) = TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }

    @Test
    fun `TC-COA-010-01 fields and rows`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        val center = TestDimensions.costCenter(tenant, "01", "Administración")
        val inactive = chart.getValue("612010110")
        val group = chart.getValue("6120101")
        val posting = chart.getValue("612010109")
        val difference = chart.getValue("612010158")
        role(tenant, "CASH_DIFFERENCE", difference)
        owner(
            tenant,
            "UPDATE account SET require_cost_center = true, default_cost_center_id = '$center' WHERE id = '$difference'",
            "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '$inactive'",
        )
        val cashier = signedIn(tenant, lookup)

        val byRole = cashier.get(path, "systemRole" to "CASH_DIFFERENCE").andExpect(status().isOk)
        assertEquals(listOf("612010158"), byRole.read<List<String>>("$.items[*].code"))
        byRole
            .andExpect(jsonPath("$.items[0].id").value(difference.toString()))
            .andExpect(jsonPath("$.items[0].name").value("Provisión de gastos Varios"))
            .andExpect(jsonPath("$.items[0].family").value("EXPENSE"))
            .andExpect(jsonPath("$.items[0].systemRoles[0]").value("CASH_DIFFERENCE"))
            .andExpect(jsonPath("$.items[0].requireCostCenter").value(true))
            .andExpect(jsonPath("$.items[0].requireBusinessLine").value(false))
            .andExpect(jsonPath("$.items[0].requireProject").value(false))
            .andExpect(jsonPath("$.items[0].defaultCostCenter.id").value(center.toString()))
            .andExpect(jsonPath("$.items[0].defaultCostCenter.code").value("01"))
            .andExpect(jsonPath("$.items[0].defaultCostCenter.name").value("Administración"))
            .andExpect(jsonPath("$.items[0].defaultCostCenter.active").value(true))
            .andExpect(jsonPath("$.items[0].defaultBusinessLine").value(null as Any?))
            .andExpect(jsonPath("$.items[0].defaultProject").value(null as Any?))
        // The same fields as UC-COA-003's answer for the account.
        val card = signedIn(tenant, "account.read").get("/api/v1/accounts/$difference").andExpect(status().isOk)
        assertEquals(card.read<Any?>("$.requireCostCenter"), byRole.read<Any?>("$.items[0].requireCostCenter"))
        assertEquals(card.read<Any?>("$.defaultCostCenter.code"), byRole.read<Any?>("$.items[0].defaultCostCenter.code"))
        val fields = byRole.read<Map<String, Any?>>("$.items[0]").keys
        listOf("version", "lineCount", "balance", "parentId", "status", "origin").forEach { assertFalse(it in fields, it) }

        val byIds =
            cashier.get(path, "id" to "$inactive", "id" to "$group", "id" to "$posting").andExpect(status().isOk)
        assertEquals(listOf("612010109"), byIds.read<List<String>>("$.items[*].code"), "no inactive or group account")
        byIds.andExpect(jsonPath("$.items[0].systemRoles.length()").value(0))
    }

    @Test
    fun `TC-COA-010-02 targeted filters and the empty page`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        role(tenant, "CASH", chart.getValue("111010101"))
        role(tenant, "SALES", chart.getValue("411010101"))
        role(tenant, "RECEIVABLES", chart.getValue("112010101"))
        val cashier = signedIn(tenant, lookup)

        assertEquals(
            listOf("111010101", "411010101"),
            cashier.get(path, "systemRole" to "CASH", "systemRole" to "SALES").read<List<String>>("$.items[*].code"),
        )
        assertEquals(
            listOf("112010101", "112010102"),
            cashier
                .get(path, "id" to "${chart.getValue("112010102")}", "id" to "${chart.getValue("112010101")}")
                .read<List<String>>("$.items[*].code"),
        )
        val consumption = cashier.get(path, "purpose" to "CONSUMPTION", "size" to "200").andExpect(status().isOk)
        assertTrue(consumption.read<List<String>>("$.items[*].code").isNotEmpty())
        assertEquals(setOf("EXPENSE"), consumption.read<List<String>>("$.items[*].family").toSet())
        // `family` and `q` narrow a targeted question.
        assertEquals(
            listOf("612010109"),
            cashier.get(path, "purpose" to "CONSUMPTION", "q" to "PAPELERIA").read<List<String>>("$.items[*].code"),
            "ignores case",
        )
        cashier.get(path, "purpose" to "CONSUMPTION", "family" to "ASSET").andExpect(jsonPath("$.items.length()").value(0))
        // The text ignores accents and case in the name (UC-COA-010 A4): a name with an upper-case accent, typed without it.
        owner(tenant, "UPDATE account SET name = 'ÁREA de Cómputo', version = version + 1 WHERE id = '${chart.getValue("612010113")}'")
        assertEquals(
            listOf("612010113"),
            cashier.get(path, "purpose" to "CONSUMPTION", "q" to "area de computo").read<List<String>>("$.items[*].code"),
        )
        // A role with no account, and a role AND a different account, answer an empty page.
        cashier
            .get(path, "systemRole" to "CASH_OVERAGE")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(0))
            .andExpect(jsonPath("$.page.hasNext").value(false))
        cashier
            .get(path, "systemRole" to "CASH", "id" to "${chart.getValue("411010101")}")
            .andExpect(jsonPath("$.items.length()").value(0))
        cashier
            .get(
                path,
                "systemRole" to "CASHX",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("systemRole"))
        cashier.get(path, "id" to "nope").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("id"))
        val tooMany = (1..101).map { "id" to "${UUID.randomUUID()}" }.toTypedArray()
        cashier.get(path, *tooMany).expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("id"))
        cashier
            .get(
                path,
                "purpose" to "OTHER",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("purpose"))
        cashier
            .get(path, "purpose" to "CONSUMPTION", "purpose" to "CONSUMPTION")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("purpose"))
    }

    @Test
    fun `TC-COA-010-03 no permission and an untargeted question`() {
        val tenant = TestTenants.create()
        ChartFixture.load(tenant)
        signedIn(tenant, "dimension.read")
            .get(path, "systemRole" to "CASH")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(lookup))
        client().get(path, "systemRole" to "CASH").expectError(401, "AUTH_UNAUTHENTICATED")
        val cashier = signedIn(tenant, lookup)
        listOf(
            emptyList(),
            listOf("family" to "EXPENSE"),
            listOf("q" to "caja"),
            listOf("page" to "1", "size" to "50"),
        ).forEach { query ->
            cashier
                .get(path, *query.toTypedArray())
                .expectError(403, "AUTH_FORBIDDEN")
                .andExpect(jsonPath("$.params.permission").value("account.read"))
        }
        // A malformed question is told before the untargeted refusal: an error never depends on the permission.
        cashier.get(path, "family" to "BAD").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("family"))
        // The same four requests answer for a holder of `account.read`.
        val accountant = signedIn(tenant, "account.read")
        listOf(emptyList(), listOf("family" to "EXPENSE"), listOf("q" to "caja"), listOf("page" to "1", "size" to "50")).forEach { query ->
            accountant.get(path, *query.toTypedArray()).andExpect(status().isOk)
        }
    }

    @Test
    fun `TC-COA-010-04 a holder of account read is accepted`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        role(tenant, "CASH", chart.getValue("111010101"))
        val accountant = signedIn(tenant, read)
        val expected =
            ChartFixture.rows
                .filter { it.role == "POSTING" && it.status == "ACTIVE" }
                .map { it.code }
                .sorted()

        val whole = mutableListOf<String>()
        var page = 1
        do {
            val answer = accountant.get(path, "size" to "100", "page" to "$page").andExpect(status().isOk)
            whole += answer.read<List<String>>("$.items[*].code")
            val more = answer.read<Boolean>("$.page.hasNext")
            page++
        } while (more)
        assertEquals(expected, whole, "every active posting account, no repeat or gap")
        assertEquals(
            setOf("EXPENSE"),
            accountant.get(path, "family" to "EXPENSE", "q" to "papeleria").read<List<String>>("$.items[*].family").toSet(),
        )
        assertEquals(
            accountant.get(path, "systemRole" to "CASH").read<List<Any?>>("$.items"),
            signedIn(tenant, lookup).get(path, "systemRole" to "CASH").read<List<Any?>>("$.items"),
            "the same fields for the role as the cashier got",
        )
    }

    @Test
    fun `TC-COA-010-05 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        val chartA = ChartFixture.load(a)
        val chartB = ChartFixture.load(b)
        role(a, "CASH", chartA.getValue("111010102"))
        role(b, "CASH", chartB.getValue("111010101"))
        val cashierB = signedIn(b, lookup)

        val mixed = cashierB.get(path, "id" to "${chartA.getValue("111010101")}", "id" to "${chartB.getValue("111010101")}")
        assertEquals(listOf(chartB.getValue("111010101").toString()), mixed.andExpect(status().isOk).read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(chartB.getValue("111010101").toString()),
            cashierB.get(path, "systemRole" to "CASH").read<List<String>>("$.items[*].id"),
        )
        cashierB
            .get(path, "id" to "${chartA.getValue("111010102")}")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(0))
    }

    @Test
    fun `TC-COA-010-06 default order, paging and an invalid sort`() {
        val tenant = TestTenants.create()
        ChartFixture.load(tenant)
        val accountant = signedIn(tenant, read)

        val first = accountant.get(path, "family" to "ASSET", "size" to "50").andExpect(jsonPath("$.page.hasNext").value(true))
        val second = accountant.get(path, "family" to "ASSET", "size" to "50", "page" to "2")
        val codes = first.read<List<String>>("$.items[*].code") + second.read<List<String>>("$.items[*].code")
        assertEquals(codes.sorted(), codes, "ordered by code as text")
        assertEquals(codes.size, codes.toSet().size, "no repeat across pages")
        assertEquals(
            ChartFixture.rows.count { it.code.startsWith("1") && it.role == "POSTING" && it.status == "ACTIVE" }.coerceAtMost(100),
            codes.size,
        )
        accountant
            .get(
                path,
                "sort" to "name",
            ).expectError(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.allowed[0]").value("code"))
        val descending = accountant.get(path, "family" to "ASSET", "sort" to "-code", "size" to "200").read<List<String>>("$.items[*].code")
        assertEquals(descending.sortedDescending(), descending)
        accountant.get(path, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }
}
