package com.bbacore.treasury.flow

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID

/** UC-TRE-026..031: the cash-flow rubros and the map of accounts to them (slice 18e, BR-TRE-017). */
class CashFlowMapApiTest : AbstractApiTest() {
    private val rubros = "/api/v1/cash-flow-rubros"
    private val map = "/api/v1/cash-flow-map"

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
        val editor: TestClient = signedIn(tenant, "report.read", "cash_flow_map.update")
        val reader: TestClient = signedIn(tenant, "report.read")

        fun rubro(
            code: String,
            name: String = "Rubro $code",
            activity: String = "OPERACION",
        ): String =
            editor
                .post(rubros, """{"code":"$code","name":"$name","activity":"$activity"}""", key())
                .andExpect(status().isCreated)
                .read("$.id")

        fun put(
            account: String,
            rubroId: String,
            version: String = "\"0\"",
            by: TestClient = editor,
        ): ResultActions = by.put("$map/${accounts.getValue(account)}", """{"rubroId":"$rubroId"}""", version)

        fun row(
            account: String,
            by: TestClient = reader,
        ): String {
            val items: List<Map<String, Any?>> = JsonPath.read(by.get(map).body(), "$.items[?(@.code == '$account')]")
            return JsonPath.parse(items.single()).jsonString()
        }
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.fieldCodes(): List<String> = JsonPath.read(body(), "$.fieldErrors[*].code")

    private fun ResultActions.fieldNames(): List<String> = JsonPath.read(body(), "$.fieldErrors[*].field")

    // ---- UC-TRE-026 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-026-01 the catalogue in its fixed order`() {
        val c = Company()
        val financing = c.rubro("PRESTAMOS", "Capital de préstamo", "FINANCIAMIENTO")
        val investing = c.rubro("INVERSION", "Inversión prevista", "INVERSION")
        c.rubro("COBROS", "Cobros previstos")
        val suppliers = c.rubro("PROVEEDORES", "Proveedores / compras")
        c.put("11201", suppliers).andExpect(status().isOk)
        c.put("12", investing).andExpect(status().isOk)
        c.put("1120101", suppliers).andExpect(status().isOk)
        c.put("221", financing).andExpect(status().isOk)
        val listed = c.reader.get(rubros).andExpect(status().isOk)
        assertEquals(listOf("COBROS", "PROVEEDORES", "INVERSION", "PRESTAMOS"), listed.read<List<String>>("$.items[*].code"))
        assertEquals(listOf("OPERACION", "OPERACION", "INVERSION", "FINANCIAMIENTO"), listed.read<List<String>>("$.items[*].activity"))
        assertEquals(listOf(0, 2, 1, 1), listed.read<List<Int>>("$.items[*].mappedAccounts"))
        assertEquals(4, listed.read<Int>("$.page.size"))
        assertEquals(false, listed.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-TRE-026-02 the active filter`() {
        val c = Company()
        c.rubro("COBROS")
        val closed = c.rubro("VIEJO")
        c.editor.patch("$rubros/$closed", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        assertEquals(listOf("VIEJO"), c.reader.get(rubros, "active" to "false").read<List<String>>("$.items[*].code"))
        assertEquals(listOf("COBROS"), c.reader.get(rubros, "active" to "true").read<List<String>>("$.items[*].code"))
        c.reader
            .get(
                rubros,
                "active" to "maybe",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("active"))
    }

    @Test
    fun `TC-TRE-026-03 unknown parameter, permission, tenant`() {
        val a = Company()
        val b = Company()
        a.rubro("COBROS")
        b.rubro("NOMINA", "Salarios y prestaciones")
        a.reader
            .get(rubros, "sort" to "name")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("sort"))
        signedIn(a.tenant, "bank.read").get(rubros).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(listOf("NOMINA"), b.reader.get(rubros).read<List<String>>("$.items[*].code"))
    }

    // ---- UC-TRE-027 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-027-02 own and effective`() {
        val c = Company()
        val clients = c.rubro("COBROS")
        val other = c.rubro("OTROS")
        c.put("11201", clients).andExpect(status().isOk)
        c.put("112010102", other).andExpect(status().isOk)
        val own = JsonPath.parse(c.row("112010102"))
        assertEquals("OTROS", own.read<String>("$.effective.code"))
        assertNull(own.read<String?>("$.effective.inheritedFrom"))
        assertEquals(other, own.read<String>("$.own.rubroId"))
        val sibling = JsonPath.parse(c.row("112010101"))
        assertEquals("COBROS", sibling.read<String>("$.effective.code"))
        assertEquals("11201", sibling.read<String>("$.effective.inheritedFrom"))
        assertNull(sibling.read<Any?>("$.own"))
        assertEquals("OPERACION", sibling.read<String>("$.effective.activity"))
    }

    @Test
    fun `TC-TRE-027-03 the cash takes none`() {
        val c = Company()
        val everything = c.rubro("TODO")
        c.put("11", everything).andExpect(status().isOk)
        for (code in listOf("111", "11101", "111010101", "111020101")) {
            val row = JsonPath.parse(c.row(code))
            assertEquals(true, row.read<Boolean>("$.cash"), code)
            assertNull(row.read<Any?>("$.effective"), code)
        }
        val above = JsonPath.parse(c.row("11"))
        assertEquals(false, above.read<Boolean>("$.cash"))
        assertEquals("TODO", above.read<String>("$.effective.code"))
        assertEquals("11", JsonPath.parse(c.row("11201")).read<String>("$.effective.inheritedFrom"))
    }

    @Test
    fun `TC-TRE-027-04 a company with no map`() {
        val c = Company()
        val items: List<Map<String, Any?>> = c.reader.get(map).read("$.items")
        assertEquals(LedgerSeed.chartRows.size, items.size)
        assertTrue(items.all { it["own"] == null && it["effective"] == null })
        assertEquals(LedgerSeed.chartRows.map { it.code }.sorted(), items.map { it["code"] })
    }

    @Test
    fun `TC-TRE-027-05 unknown parameter, permission, tenant`() {
        val a = Company()
        val b = Company()
        a.put("11201", a.rubro("COBROS")).andExpect(status().isOk)
        a.reader
            .get(map, "q" to "a")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("q"))
        signedIn(a.tenant, "bank.read").get(map).expectError(403, "AUTH_FORBIDDEN")
        val seen: List<Any?> = b.reader.get(map).read("$.items[*].own")
        assertTrue(seen.all { it == null })
        assertTrue(
            b.reader
                .get(map)
                .read<List<String>>("$.items[*].accountId")
                .none { it in a.accounts.values.map(UUID::toString) },
        )
    }

    // ---- UC-TRE-028 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-028-01 create`() {
        val c = Company()
        val created =
            c.editor
                .post(rubros, """{"code":"SEGUROS","name":"Seguros y fianzas","activity":"OPERACION"}""", key())
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals(true, created.read<Boolean>("$.active"))
        assertEquals(0, created.read<Int>("$.mappedAccounts"))
        assertEquals(1, created.read<Int>("$.version"))
        val event = auditEvents(c.tenant, "cash_flow_rubro.create").single()
        assertEquals("cash_flow_rubro", event.entityType)
        assertTrue(event.after!!.contains("SEGUROS") && event.actorId != null, event.after)
    }

    @Test
    fun `TC-TRE-028-02 code and name taken`() {
        val c = Company()
        c.rubro("SEGUROS", "Seguros y fianzas")
        val code = c.editor.post(rubros, """{"code":"SEGUROS","name":"Otro nombre","activity":"OPERACION"}""", key())
        assertEquals(listOf("NOT_UNIQUE"), code.expectError(400, "VALIDATION_FAILED").fieldCodes())
        assertEquals(listOf("code"), code.fieldNames())
        val name = c.editor.post(rubros, """{"code":"OTRO","name":"SEGUROS Y FIANZAS","activity":"OPERACION"}""", key())
        assertEquals(listOf("NOT_UNIQUE"), name.expectError(400, "VALIDATION_FAILED").fieldCodes())
        assertEquals(listOf("name"), name.fieldNames())
        assertEquals(
            1,
            c.reader
                .get(rubros)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-TRE-028-03 invalid body`() {
        val c = Company()

        fun post(body: String) = c.editor.post(rubros, body, key()).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("UNKNOWN_FIELD"), post("""{"code":"A1","name":"X","activity":"OPERACION","active":false}""").fieldCodes())
        assertEquals(listOf("REQUIRED"), post("""{"code":"A1","name":"X"}""").fieldCodes())
        assertEquals(listOf("NOT_ALLOWED_VALUE"), post("""{"code":"A1","name":"X","activity":"OTRA"}""").fieldCodes())
        assertEquals(listOf("INVALID_FORMAT"), post("""{"code":"seguros","name":"X","activity":"OPERACION"}""").fieldCodes())
        assertEquals(listOf("INVALID_FORMAT"), post("""{"code":"1AB","name":"X","activity":"OPERACION"}""").fieldCodes())
        assertEquals(listOf("TOO_LONG"), post("""{"code":"${"A".repeat(31)}","name":"X","activity":"OPERACION"}""").fieldCodes())
        assertEquals(
            0,
            c.reader
                .get(rubros)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-TRE-028-04 replayed key, permission, tenant`() {
        val a = Company()
        val b = Company()
        val same = key()
        val body = """{"code":"COBROS","name":"Cobros previstos","activity":"OPERACION"}"""
        val first =
            a.editor
                .post(rubros, body, same)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val replay =
            a.editor
                .post(rubros, body, same)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        assertEquals(first, replay)
        assertEquals(1, auditEvents(a.tenant, "cash_flow_rubro.create").size)
        a.reader.post(rubros, body, key()).expectError(403, "AUTH_FORBIDDEN")
        b.editor.post(rubros, body, key()).andExpect(status().isCreated)
    }

    // ---- UC-TRE-029 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-029-01 rename and move`() {
        val c = Company()
        val id = c.rubro("COBROS", "Cobros previstos")
        c.put("11201", id).andExpect(status().isOk)
        val changed =
            c.editor
                .patch("$rubros/$id", """{"name":"Cobros de clientes","activity":"INVERSION"}""", "\"1\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("Cobros de clientes", changed.read<String>("$.name"))
        assertEquals("INVERSION", changed.read<String>("$.activity"))
        assertEquals(1, changed.read<Int>("$.mappedAccounts"))
        val event = auditEvents(c.tenant, "cash_flow_rubro.update").single()
        assertTrue(
            event.before!!.contains("Cobros previstos") && event.after!!.contains("Cobros de clientes"),
            "${event.before} ${event.after}",
        )
        assertTrue(event.after!!.contains("INVERSION") && event.before!!.contains("OPERACION"))
        assertEquals(
            "INVERSION",
            JsonPath.parse(c.row("11201")).read<String>("$.effective.activity"),
            "nothing is stored: the map restates",
        )
    }

    @Test
    fun `TC-TRE-029-02 deactivate`() {
        val c = Company()
        val id = c.rubro("COBROS")
        c.put("11201", id).andExpect(status().isOk)
        c.editor
            .patch("$rubros/$id", """{"active":false}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.active").value(false))
        assertEquals("COBROS", JsonPath.parse(c.row("11201")).read<String>("$.effective.code"))
        c
            .put("12", id)
            .expectError(400, "VALIDATION_FAILED")
            .fieldCodes()
            .also { assertEquals(listOf("REFERENCE_INACTIVE"), it) }
    }

    @Test
    fun `TC-TRE-029-03 stale or missing version`() {
        val c = Company()
        val id = c.rubro("COBROS")
        c.editor.patch("$rubros/$id", """{"name":"Nuevo nombre"}""", "\"1\"").andExpect(status().isOk)
        c.editor
            .patch("$rubros/$id", """{"name":"Otro"}""", "\"1\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))
        c.editor.patch("$rubros/$id", """{"name":"Otro"}""").expectError(428, "VERSION_REQUIRED")
    }

    @Test
    fun `TC-TRE-029-04 invalid body, nothing changes`() {
        val c = Company()
        val id = c.rubro("COBROS", "Cobros previstos")
        c.editor.patch("$rubros/$id", """{"code":"OTRO"}""", "\"1\"").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("UNKNOWN_FIELD"), it.fieldCodes())
        }
        c.editor.patch("$rubros/$id", """{"activity":"OTRA"}""", "\"1\"").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("NOT_ALLOWED_VALUE"), it.fieldCodes())
        }
        c.rubro("OTRO", "Otro rubro")
        c.editor.patch("$rubros/$id", """{"name":"OTRO RUBRO"}""", "\"1\"").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("NOT_UNIQUE"), it.fieldCodes())
        }
        val same =
            c.editor
                .patch("$rubros/$id", """{"name":"Cobros previstos","activity":"OPERACION","active":true}""", "\"1\"")
                .andExpect(status().isOk)
        assertEquals(1, same.read<Int>("$.version"))
        assertEquals(0, auditEvents(c.tenant, "cash_flow_rubro.update").size)
    }

    @Test
    fun `TC-TRE-029-05 another company's rubro, permission`() {
        val a = Company()
        val b = Company()
        val id = b.rubro("COBROS")
        a.editor.patch("$rubros/$id", """{"name":"X"}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        a.reader.patch("$rubros/${a.rubro("MIO")}", """{"name":"X"}""", "\"1\"").expectError(403, "AUTH_FORBIDDEN")
        assertEquals(
            "Rubro COBROS",
            b.reader
                .get(rubros)
                .read<List<String>>("$.items[*].name")
                .single(),
        )
    }

    // ---- UC-TRE-030 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-030-01 set, then replace`() {
        val c = Company()
        val first = c.rubro("COBROS")
        val second = c.rubro("OTROS")
        val set = c.put("11201", first).andExpect(status().isOk).andExpect(header().string("ETag", "\"1\""))
        assertEquals(1, set.read<Int>("$.own.version"))
        val replaced = c.put("11201", second, "\"1\"").andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("OTROS", replaced.read<String>("$.effective.code"))
        val events = auditEvents(c.tenant, "cash_flow_map.set")
        assertEquals(2, events.size)
        assertEquals("cash_flow_map", events[0].entityType)
        assertEquals(c.accounts.getValue("11201"), events[0].entityId)
        assertTrue(events[0].after!!.contains("11201") && events[0].after!!.contains("COBROS"), events[0].after)
        assertTrue(events[1].before!!.contains("COBROS") && events[1].after!!.contains("OTROS"), "${events[1].before} ${events[1].after}")
    }

    @Test
    fun `TC-TRE-030-02 a group maps its descendants`() {
        val c = Company()
        val group = c.rubro("COBROS")
        val own = c.rubro("OTROS")
        c.put("112010102", own).andExpect(status().isOk)
        c.put("1120101", group).andExpect(status().isOk)
        assertEquals("1120101", JsonPath.parse(c.row("112010101")).read<String>("$.effective.inheritedFrom"))
        assertEquals("COBROS", JsonPath.parse(c.row("112010101")).read<String>("$.effective.code"))
        assertEquals("OTROS", JsonPath.parse(c.row("112010102")).read<String>("$.effective.code"))
        assertNull(JsonPath.parse(c.row("112010102")).read<String?>("$.effective.inheritedFrom"))
    }

    @Test
    fun `TC-TRE-030-03 the cash is refused`() {
        val c = Company()
        val id = c.rubro("TODO")
        for (code in listOf("111", "111010101", "111020101", "11101")) {
            c
                .put(code, id)
                .expectError(422, "TRE_CASH_FLOW_ACCOUNT_IS_CASH")
                .andExpect(jsonPath("$.params.code").value(code))
                .andExpect(jsonPath("$.params.accountId").value(c.accounts.getValue(code).toString()))
        }
        assertEquals(0, TestTenants.query(c.tenant, "SELECT 1 FROM account_cash_flow_rubro").size)
        c.put("11", id).andExpect(status().isOk)
        assertNull(JsonPath.parse(c.row("111010101")).read<Any?>("$.effective"), "a group above 111 does not reach the cash")
    }

    @Test
    fun `TC-TRE-030-04 rubro not usable`() {
        val c = Company()
        val closed = c.rubro("VIEJO")
        c.editor.patch("$rubros/$closed", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        assertEquals(listOf("REFERENCE_INACTIVE"), c.put("11201", closed).expectError(400, "VALIDATION_FAILED").fieldCodes())
        assertEquals(
            listOf("REFERENCE_NOT_FOUND"),
            c.put("11201", UUID.randomUUID().toString()).expectError(400, "VALIDATION_FAILED").fieldCodes(),
        )
        val none = c.editor.put("$map/${c.accounts.getValue("11201")}", "{}", "\"0\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("REQUIRED"), none.fieldCodes())
        assertEquals(listOf("rubroId"), none.fieldNames())
    }

    @Test
    fun `TC-TRE-030-05 stale or missing version, same value`() {
        val c = Company()
        val id = c.rubro("COBROS")
        c.put("11201", id).andExpect(status().isOk)
        c.put("11201", id, "\"0\"").expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        c.editor.put("$map/${c.accounts.getValue("11201")}", """{"rubroId":"$id"}""").expectError(428, "VERSION_REQUIRED")
        c.put("12", id, "\"3\"").expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(0))
        c.put("11201", id, "\"1\"").andExpect(status().isOk).andExpect(header().string("ETag", "\"1\""))
        assertEquals(1, auditEvents(c.tenant, "cash_flow_map.set").size, "no event for the same value")
    }

    @Test
    fun `TC-TRE-030-06 the database refuses a cash account`() {
        val c = Company()
        val id = c.rubro("TODO")
        val refused =
            assertThrows(SQLException::class.java) {
                TestTenants.asOwner(c.tenant) {
                    it
                        .createStatement()
                        .executeUpdate(
                            "INSERT INTO account_cash_flow_rubro (tenant_id, account_id, rubro_id) " +
                                "VALUES ('${c.tenant}', '${c.accounts.getValue("111010101")}', '$id')",
                        )
                }
            }
        assertTrue(refused.message.orEmpty().contains("BR-TRE-017"), refused.message)
        assertEquals(0, TestTenants.query(c.tenant, "SELECT 1 FROM account_cash_flow_rubro").size)
    }

    @Test
    fun `TC-TRE-030-08 the database keeps the rubro's and the map's invariants`() {
        val c = Company()
        val id = c.rubro("COBROS")
        val closed = c.rubro("VIEJO")
        c.editor.patch("$rubros/$closed", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        c.put("11201", id).andExpect(status().isOk)

        fun refused(
            sql: String,
            text: String,
        ) {
            val failure =
                assertThrows(SQLException::class.java) {
                    TestTenants.asOwner(c.tenant) { it.createStatement().executeUpdate(sql) }
                }
            assertTrue(failure.message.orEmpty().contains(text), "$sql: ${failure.message}")
        }
        refused("UPDATE cash_flow_rubro SET code = 'OTRO', version = version + 1 WHERE code = 'COBROS'", "never change")
        refused("UPDATE cash_flow_rubro SET name = 'Otro', version = version + 2 WHERE code = 'COBROS'", "version goes up by one")
        refused("UPDATE account_cash_flow_rubro SET account_id = '${c.accounts.getValue("12")}', version = version + 1", "never change")
        refused("UPDATE account_cash_flow_rubro SET version = version + 2", "version goes up by one")
        refused("UPDATE account_cash_flow_rubro SET rubro_id = '$closed', version = version + 1", "BR-TRE-017")
        refused(
            "INSERT INTO account_cash_flow_rubro (tenant_id, account_id, rubro_id) " +
                "VALUES ('${c.tenant}', '${c.accounts.getValue("12")}', '$closed')",
            "BR-TRE-017",
        )

        fun insert(
            code: String,
            name: String,
            activity: String,
        ) = "INSERT INTO cash_flow_rubro (tenant_id, code, name, activity) VALUES ('${c.tenant}', '$code', '$name', '$activity')"
        refused(insert("Z", "Z", "OPERACION"), "cash_flow_rubro_code_ck")
        refused(insert("ZZ", "Z", "OTRA"), "cash_flow_rubro_activity_ck")
        refused(insert("ZZ", "Z ", "OPERACION"), "cash_flow_rubro_name_ck")
        refused(insert("ZZ", "rubro cobros", "OPERACION"), "cash_flow_rubro_name_uq")
        val other = Company()
        refused(
            "INSERT INTO account_cash_flow_rubro (tenant_id, account_id, rubro_id) " +
                "VALUES ('${c.tenant}', '${c.accounts.getValue("12")}', '${other.rubro("COBROS")}')",
            "BR-TRE-017", // the guard reads no rubro of another company, so it is no usable rubro
        )
        // An account keeps the inactive rubro it has: only a new mapping to it is refused.
        TestTenants.asOwner(c.tenant) {
            it.createStatement().executeUpdate("UPDATE cash_flow_rubro SET active = false, version = version + 1 WHERE code = 'COBROS'")
            it.createStatement().executeUpdate("UPDATE account_cash_flow_rubro SET updated_by = NULL, version = version + 1")
        }
    }

    @Test
    fun `TC-TRE-030-07 another company's account or rubro, permission`() {
        val a = Company()
        val b = Company()
        val mine = a.rubro("COBROS")
        val theirs = b.rubro("COBROS")
        a.editor.put("$map/${b.accounts.getValue("11201")}", """{"rubroId":"$mine"}""", "\"0\"").expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(listOf("REFERENCE_NOT_FOUND"), a.put("11201", theirs).expectError(400, "VALIDATION_FAILED").fieldCodes())
        a.put("11201", mine, by = a.reader).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(0, TestTenants.query(a.tenant, "SELECT 1 FROM account_cash_flow_rubro").size)
        assertEquals(0, TestTenants.query(b.tenant, "SELECT 1 FROM account_cash_flow_rubro").size)
    }

    // ---- UC-TRE-031 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-031-01 clear`() {
        val c = Company()
        val parent = c.rubro("COBROS")
        val own = c.rubro("OTROS")
        c.put("11201", parent).andExpect(status().isOk)
        c.put("112010102", own).andExpect(status().isOk)
        c.editor.delete("$map/${c.accounts.getValue("112010102")}", "\"1\"").andExpect(status().isNoContent)
        val row = JsonPath.parse(c.row("112010102"))
        assertNull(row.read<Any?>("$.own"))
        assertEquals("COBROS", row.read<String>("$.effective.code"))
        assertEquals("11201", row.read<String>("$.effective.inheritedFrom"))
        val event = auditEvents(c.tenant, "cash_flow_map.clear").single()
        assertTrue(event.before!!.contains("OTROS") && event.before!!.contains("112010102"), event.before)
    }

    @Test
    fun `TC-TRE-031-02 nothing to clear`() {
        val c = Company()
        c.editor.delete("$map/${c.accounts.getValue("11201")}", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        c.editor.delete("$map/${UUID.randomUUID()}", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-TRE-031-03 stale or missing version, permission, tenant`() {
        val a = Company()
        val b = Company()
        val id = a.rubro("COBROS")
        a.put("11201", id).andExpect(status().isOk)
        a.editor
            .delete(
                "$map/${a.accounts.getValue("11201")}",
                "\"7\"",
            ).expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        a.editor.delete("$map/${a.accounts.getValue("11201")}").expectError(428, "VERSION_REQUIRED")
        a.reader.delete("$map/${a.accounts.getValue("11201")}", "\"1\"").expectError(403, "AUTH_FORBIDDEN")
        b.editor.delete("$map/${a.accounts.getValue("11201")}", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(1, TestTenants.query(a.tenant, "SELECT 1 FROM account_cash_flow_rubro").size)
    }
}
