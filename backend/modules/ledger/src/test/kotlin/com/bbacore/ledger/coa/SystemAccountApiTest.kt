package com.bbacore.ledger.coa

import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID

/** UC-COA-006 List the system accounts; UC-COA-007 Change a system account (BR-COA-007). */
class SystemAccountApiTest : CoaApiTest() {
    private val path = "/api/v1/system-accounts"
    private val roles =
        listOf(
            "CASH",
            "BANK",
            "RECEIVABLES",
            "VAT_CREDIT",
            "INVENTORY",
            "SUPPLIERS",
            "SUPPLIERS_FOREIGN",
            "VAT_DEBIT",
            "SALES",
            "SALES_RETURNS",
            "COST_OF_SALES",
            "CASH_DIFFERENCE",
            "CARD_RECEIVABLES",
            "CARD_FEES",
            "ISR_WITHHELD",
            "ASSET_WRITE_OFF",
            "INVENTORY_ADJUSTMENT",
            "ASSET_SALE_REVENUE",
            "ASSET_SALE_COST",
            "FUEL_IDP",
            "CASH_SHORTAGE_RECEIVABLE",
            "CASH_OVERAGE",
            "ISR_PAYABLE",
            "ISR_ANNUAL_PAYABLE",
            "ISR_PREPAYMENT",
            "ISO_PAYABLE",
            "VAT_SPECIAL_WITHHELD",
            "ADVANCES",
            "CASH_IN_TRANSIT",
            "SUPPLIER_DEBIT_BALANCES",
            "DUCA_PAYABLE",
            "CUSTOMER_ADVANCES",
            "VAT_WITHHELD_RECEIVED",
            "PAYROLL_SALARIES",
            "PAYROLL_SEVERANCE",
            "PAYROLL_VACATION",
            "PAYROLL_AGUINALDO",
            "PAYROLL_BONO14",
            "PAYROLL_INCENTIVE_BONUS",
            "PAYROLL_EMPLOYER_CONTRIBUTIONS",
            "SALARIES_PAYABLE",
            "IGSS_EMPLOYEE_PAYABLE",
            "IGSS_EMPLOYER_PAYABLE",
            "IRTRA_PAYABLE",
            "ISR_SALARIES_WITHHELD",
            "PROVISION_AGUINALDO",
            "PROVISION_BONO14",
            "PROVISION_SEVERANCE",
            "PROVISION_VACATION",
            "YEAR_RESULT",
            "PAYROLL_ADVANCES",
            "PAYROLL_COMMISSIONS",
            "EMPLOYEE_LOANS",
            "ASSOCIATION_FEES_PAYABLE",
            "JUDICIAL_WITHHOLDINGS_PAYABLE",
            "CUSTOMER_REFUNDS_PAYABLE",
        )

    private fun body(id: Any?) = """{"accountId":${id?.let { "\"$it\"" }}}"""

    @Test
    fun `TC-COA-006-02 body and order, TC-COA-007-02 set, change, clear, TC-COA-007-03 audit event`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        val client = signedIn(tenant, read, update)
        val caller: String = client.get("/api/v1/me").read("$.user.id")

        client
            .put("$path/CASH", body(chart.getValue("111010101")), "\"0\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.account.code").value("111010101"))
            .andExpect(jsonPath("$.account.status").value("ACTIVE"))
            .andExpect(jsonPath("$.updatedBy").value(caller))
        val list = client.get(path).andExpect(status().isOk).body()
        assertEquals(roles, JsonPath.read<List<String>>(list, "$.items[*].role"))
        assertEquals(listOf("111010101"), JsonPath.read<List<String>>(list, "$.items[?(@.role=='CASH')].account.code"))
        assertEquals(listOf(0), JsonPath.read<List<Int>>(list, "$.items[?(@.role=='BANK')].version"))
        assertEquals(listOf(null), JsonPath.read<List<Any?>>(list, "$.items[?(@.role=='BANK')].account"))
        assertEquals(false, JsonPath.read<Boolean>(list, "$.page.hasNext"))

        client.put("$path/CASH", body(chart.getValue("111020101")), "\"1\"").andExpect(header().string("ETag", "\"2\""))
        client
            .put(
                "$path/CASH",
                body(null),
                "\"2\"",
            ).andExpect(header().string("ETag", "\"3\""))
            .andExpect(jsonPath("$.account").value(null as Any?))

        val events = auditEvents(tenant, "system_account.update")
        assertEquals(3, events.size)
        assertTrue(
            events[0].before!!.contains("\"account\": null") && events[0].after!!.contains("\"account\": \"111010101\""),
            events[0].after,
        )
        assertTrue(events[0].after!!.contains("\"role\": \"CASH\""), events[0].after)
    }

    @Test
    fun `TC-COA-007-04 grouping and inactive accounts, TC-COA-007-05 unknown account and another tenant's`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        TestTenants.asOwner(
            tenant,
        ) { it.createStatement().executeUpdate("UPDATE account SET status = 'INACTIVE' WHERE code = '111010102'") }
        val client = signedIn(tenant, read, update)

        client
            .put(
                "$path/CASH",
                body(chart.getValue("11101")),
                "\"0\"",
            ).expectError(422, "COA_ACCOUNT_NOT_POSTING")
            .andExpect(jsonPath("$.params.account").value("11101"))
        client
            .put(
                "$path/CASH",
                body(chart.getValue("111010102")),
                "\"0\"",
            ).expectError(422, "COA_ACCOUNT_INACTIVE")
            .andExpect(jsonPath("$.params.account").value("111010102"))
        val foreign = ChartFixture.loadSmall(TestTenants.create()).getValue("111010101")
        val bodies =
            listOf(UUID.randomUUID(), foreign).map {
                client
                    .put("$path/CASH", body(it), "\"0\"")
                    .expectError(400, "VALIDATION_FAILED")
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("accountId"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
                    .body()
                    .substringBefore("traceId")
            }
        assertEquals(1, bodies.distinct().size)
        assertEquals(0, TestTenants.query(tenant, "SELECT 1 FROM system_account").size)
    }

    @Test
    fun `TC-COA-007-06 stale and missing version, TC-COA-007-07 nothing changes`() {
        val tenant = TestTenants.create()
        val cash = ChartFixture.load(tenant).getValue("111010101")
        val client = signedIn(tenant, read, update)
        client.put("$path/CASH", body(cash), "\"0\"").andExpect(status().isOk)

        client.put("$path/CASH", body(cash), "\"0\"").expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        client.put("$path/CASH", body(cash), null).expectError(428, "VERSION_REQUIRED")
        client.put("$path/CASH", body(cash), "\"1\"").andExpect(status().isOk).andExpect(jsonPath("$.version").value(1))
        assertEquals(1, auditEvents(tenant, "system_account.update").size)
    }

    @Test
    fun `TC-COA-007-08 unknown role and invalid body, TC-COA-006-03 invalid parameters and no permission, TC-COA-007-09`() {
        val tenant = TestTenants.create()
        ChartFixture.loadSmall(tenant)
        val client = signedIn(tenant, read, update)

        client.put("$path/PETTY_CASH", body(null), "\"0\"").expectError(404, "RESOURCE_NOT_FOUND")
        client.put("$path/CASH", "{}", "\"0\"").andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        client.put("$path/CASH", """{"accountId":"x"}""", "\"0\"").andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        client
            .put(
                "$path/CASH",
                """{"accountId":null,"x":1}""",
                "\"0\"",
            ).andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        client.get(path, "sort" to "role").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("sort"))
        signedIn(
            tenant,
            "journal.read",
        ).get(path).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("account.read"))
        signedIn(
            tenant,
            read,
        ).put(
            "$path/CASH",
            body(null),
            "\"0\"",
        ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("account.update"))
        signedIn(tenant, read, update)
            .apply {
                sendXsrfHeader = false
            }.put("$path/CASH", body(null), "\"0\"")
            .expectError(403, "CSRF_TOKEN_INVALID")
    }

    @Test
    fun `TC-COA-007-10 the database keeps the rule`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        TestTenants.asOwner(
            tenant,
        ) { it.createStatement().executeUpdate("UPDATE account SET status = 'INACTIVE' WHERE code = '111010102'") }
        val (group, inactive, cash, bank) = listOf("11101", "111010102", "111010101", "111020101").map { chart.getValue(it) }

        /** The SQLState a statement as the owner fails with, or null when it succeeds. */
        fun owner(sql: String): String? =
            runCatching { TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) } }
                .exceptionOrNull()
                ?.let { (it as SQLException).sqlState }

        fun insert(account: java.util.UUID) =
            owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', 'CASH', '$account')")
        val check = "23514"
        assertEquals(check, insert(group), "a grouping account")
        assertEquals(check, insert(inactive), "an inactive account")
        assertEquals(null, insert(cash))
        assertEquals("23505", insert(bank), "a second row for the role")

        val where = "WHERE role = 'CASH'"
        assertEquals(check, owner("UPDATE system_account SET account_id = '$group', version = version + 1 $where"), "to a grouping account")
        assertEquals(
            check,
            owner("UPDATE system_account SET account_id = '$inactive', version = version + 1 $where"),
            "to an inactive account",
        )
        assertEquals(check, owner("UPDATE system_account SET role = 'BANK', version = version + 1 $where"), "the role")
        assertEquals(check, owner("UPDATE system_account SET account_id = NULL $where"), "the version must go up")
        assertEquals(null, owner("UPDATE system_account SET account_id = NULL, version = version + 1 $where"))
        // The other side: an account a role names stays an active posting account.
        assertEquals(null, owner("UPDATE system_account SET account_id = '$cash', version = version + 1 $where"))
        assertEquals(
            check,
            owner("UPDATE account SET status = 'INACTIVE' WHERE code = '111010101'"),
            "the named account cannot be deactivated",
        )
        assertEquals(null, owner("UPDATE account SET status = 'INACTIVE' WHERE code = '111020101'"), "an account no role names can")
    }

    @Test
    fun `TC-COA-007-12 two first changes at once`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        val client = signedIn(tenant, read, update)
        val pool =
            java.util.concurrent.Executors
                .newSingleThreadExecutor()
        try {
            com.bbacore.testsupport.PostgresTestContainer.ownerConnection().use { first ->
                first.autoCommit = false
                first.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, tenant.toString())
                    it.execute()
                }
                // A first change of CASH in progress, not committed.
                first.createStatement().executeUpdate(
                    "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', 'CASH', '${chart.getValue("111010101")}')",
                )
                // ...and changed again, so its version is 2: the answer must read it, not guess it.
                first.createStatement().executeUpdate(
                    "UPDATE system_account SET account_id = '${chart.getValue("111020101")}', version = version + 1 " +
                        "WHERE role = 'CASH'",
                )
                val second =
                    pool.submit<Pair<Int, String>> {
                        client.put("$path/CASH", body(chart.getValue("111010101")), "\"0\"").andReturn().response.let {
                            it.status to
                                it.contentAsString
                        }
                    }
                Thread.sleep(HOLD_MILLIS)
                assertTrue(!second.isDone, "the second waits for the first")
                first.commit()
                val (code, answer) = second.get(30, java.util.concurrent.TimeUnit.SECONDS)
                assertEquals(412, code, answer)
                assertTrue(answer.contains("VERSION_CONFLICT") && answer.contains("\"current\":2"), answer)
            }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(
            listOf(
                "111020101",
            ),
            TestTenants.query(tenant, "SELECT a.code FROM system_account s JOIN account a ON a.id = s.account_id").map {
                it["code"]
            },
        )
    }

    private companion object {
        const val HOLD_MILLIS = 500L
    }

    @Test
    fun `TC-COA-006-04 tenant isolation, TC-COA-007-11`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        signedIn(a, read, update).put("$path/CASH", body(ChartFixture.loadSmall(a).getValue("111010101")), "\"0\"").andExpect(status().isOk)
        val bCash = ChartFixture.loadSmall(b).getValue("111010101")
        val client = signedIn(b, read, update)

        client.get(path).andExpect(jsonPath("$.items[0].account").value(null as Any?))
        client.put("$path/CASH", body(bCash), "\"0\"").andExpect(status().isOk).andExpect(jsonPath("$.version").value(1))
        assertEquals(1, TestTenants.query(a, "SELECT 1 FROM system_account").size)
    }

    @Test
    fun `TC-COA-006-06 the roles of payroll's advances, commissions, loans and fees close the list`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        val client = signedIn(tenant, read, update)
        val list = client.get(path).andExpect(status().isOk).body()
        val listed = JsonPath.read<List<String>>(list, "$.items[*].role")
        assertEquals(56, listed.size)
        assertEquals(
            listOf(
                "PAYROLL_ADVANCES",
                "PAYROLL_COMMISSIONS",
                "EMPLOYEE_LOANS",
                "ASSOCIATION_FEES_PAYABLE",
                "JUDICIAL_WITHHOLDINGS_PAYABLE",
            ),
            listed.dropLast(1).takeLast(5),
        )
        // T-REF stage 4 (BR-SAL-050): the refunds' payable closes the list.
        assertEquals("CUSTOMER_REFUNDS_PAYABLE", listed.last())
        assertEquals(listOf(0), JsonPath.read<List<Int>>(list, "$.items[?(@.role=='PAYROLL_ADVANCES')].version"))
        client.put("$path/PAYROLL_ADVANCES", body(chart.getValue("111020101")), "\"0\"").andExpect(status().isOk)
        listOf("PAYROLL_COMMISSIONS" to "612010102", "EMPLOYEE_LOANS" to "112040101", "ASSOCIATION_FEES_PAYABLE" to "211020301").forEach {
            client.put("$path/${it.first}", body(chart.getValue(it.second)), "\"0\"").andExpect(status().isOk)
        }
    }

    @Test
    fun `TC-COA-007-14 one role per account`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        val client = signedIn(tenant, read, update)
        val (cash, bank, sales) = listOf("111010101", "111020101", "411010101").map { chart.getValue(it) }
        client.put("$path/CASH", body(cash), "\"0\"").andExpect(status().isOk)
        client
            .put("$path/CASH_DIFFERENCE", body(cash), "\"0\"")
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("COA_ACCOUNT_ROLE_TAKEN"))
            .andExpect(jsonPath("$.params.account").value("111010101"))
            .andExpect(jsonPath("$.params.role").value("CASH"))
        // Two changes naming one account at once: the account's lock makes them take turns.
        val other = signedIn(tenant, read, update)
        val pool =
            java.util.concurrent.Executors
                .newFixedThreadPool(2)
        val start = java.util.concurrent.CountDownLatch(1)
        val answers =
            try {
                listOf(client to "SALES", other to "SALES_RETURNS")
                    .map { (who, role) ->
                        pool.submit<Int> {
                            start.await()
                            who
                                .put("$path/$role", body(sales), "\"0\"")
                                .andReturn()
                                .response.status
                        }
                    }.also { start.countDown() }
                    .map { it.get(60, java.util.concurrent.TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }
        assertEquals(listOf(200, 422), answers.sorted())
        // A2: swapping CASH and BANK goes through "no account".
        client.put("$path/BANK", body(bank), "\"0\"").andExpect(status().isOk)
        client.put("$path/CASH", body(null), "\"1\"").andExpect(status().isOk)
        client.put("$path/BANK", body(cash), "\"1\"").andExpect(status().isOk)
        client.put("$path/CASH", body(bank), "\"2\"").andExpect(status().isOk)
        val list = client.get(path).body()
        assertEquals(listOf("111020101"), JsonPath.read<List<String>>(list, "$.items[?(@.role=='CASH')].account.code"))
        assertEquals(listOf("111010101"), JsonPath.read<List<String>>(list, "$.items[?(@.role=='BANK')].account.code"))
        // The database refuses a second role on one account for the owner too.
        val state =
            runCatching {
                TestTenants.asOwner(tenant) {
                    it.createStatement().executeUpdate(
                        "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', 'INVENTORY', '$bank')",
                    )
                }
            }.exceptionOrNull()?.let { (it as SQLException).sqlState }
        assertEquals("23505", state)
    }

    @Test
    fun `TC-COA-007-16 the suppliers from abroad`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        val client = signedIn(tenant, read, update)
        val foreign = chart.getValue("211010105")
        client
            .put("$path/SUPPLIERS_FOREIGN", body(foreign), "\"0\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.account.code").value("211010105"))
        val listed = JsonPath.read<List<String>>(client.get(path).body(), "$.items[*].role")
        assertEquals(listed.indexOf("SUPPLIERS") + 1, listed.indexOf("SUPPLIERS_FOREIGN"), "listed after SUPPLIERS")
        client
            .put("$path/SUPPLIERS", body(foreign), "\"0\"")
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("COA_ACCOUNT_ROLE_TAKEN"))
            .andExpect(jsonPath("$.params.role").value("SUPPLIERS_FOREIGN"))
        // The role check names the seventeen roles, no other.
        val state =
            runCatching {
                TestTenants.asOwner(tenant) {
                    it.createStatement().executeUpdate(
                        "INSERT INTO system_account (tenant_id, role, account_id) " +
                            "VALUES ('$tenant', 'SUPPLIERS_FOREIGNX', '${chart.getValue("211010104")}')",
                    )
                }
            }.exceptionOrNull()?.let { (it as SQLException).sqlState }
        assertEquals("23514", state)
    }
}
