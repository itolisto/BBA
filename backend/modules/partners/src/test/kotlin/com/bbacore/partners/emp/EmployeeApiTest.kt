package com.bbacore.partners.emp

import com.bbacore.partners.api.EmployeeBankDetails
import com.bbacore.partners.api.Employees
import com.bbacore.partners.api.RegisterEmployee
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.ResultMatcher
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-SUP-010..015: the employee record EMP (BR-SUP-023, BR-APR-002; slice 14b stage 4). Every employee here is invented. */
class EmployeeApiTest : AbstractApiTest() {
    @Autowired private lateinit var employees: Employees

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private val path = "/api/v1/employees"

    /** The page's ids in order (Spring's `jsonPath(...).value(list)` reads an indefinite path as null). */
    private fun ids(expected: List<String>) =
        ResultMatcher { assertEquals(expected, JsonPath.read<List<String>>(it.response.contentAsString, "$.items[*].id")) }

    private val year get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala"))).year

    /** A company with its accountant (registers and changes), its finance manager (verifies and stops) and a reader. */
    private inner class Company(
        val tenant: UUID = TestTenants.create(),
    ) {
        val accountant = signedIn(tenant, READ, CREATE, UPDATE)
        val manager = signedIn(tenant, READ, VERIFY, BLOCK)
        val reader = signedIn(tenant, READ)

        fun idOf(client: TestClient): String = client.get("/api/v1/me").read("$.user.id")

        /** An employee registered by [by] with [fields] over a body with a name, a CUI and bank details; returns its id. */
        fun register(
            fields: String = "",
            by: TestClient = accountant,
            cui: String = nextCui(),
            name: String = "Colaborador demo ${cui.takeLast(4)}",
            bank: Boolean = true,
        ): String = create(by, body(cui, name, fields, bank)).andExpect(status().isCreated).read("$.id")

        fun version(id: String): String = reader.get("$path/$id").read<Int>("$.version").toString()

        fun verify(
            id: String,
            by: TestClient = manager,
        ): ResultActions = by.post("$path/$id/verify-bank", null, ifMatch(version(id)))

        fun status(
            id: String,
            status: String,
            reason: String = "Motivo de prueba",
            by: TestClient = manager,
        ): ResultActions = by.post("$path/$id/status", """{"status":"$status","reason":"$reason"}""", ifMatch(version(id)))

        fun change(
            id: String,
            json: String,
            by: TestClient = accountant,
        ): ResultActions = by.patch("$path/$id", json, "\"${version(id)}\"")

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)
    }

    private var cuis = 1_000_000_000_000L

    /** A new invented CUI of 13 digits. */
    private fun nextCui(): String = (cuis++).toString()

    private fun body(
        cui: String,
        name: String,
        fields: String = "",
        bank: Boolean = true,
    ): String =
        """{"name":"$name","cui":"$cui"""" +
            (if (bank) ""","bankName":"Banco demo","bankAccountType":"MONETARIA","bankAccountNumber":"0001234567"""" else "") +
            (if (fields.isEmpty()) "" else ",$fields") + "}"

    private fun create(
        client: TestClient,
        json: String,
        key: String = UUID.randomUUID().toString(),
    ): ResultActions = client.post(path, json, mapOf("Idempotency-Key" to key))

    private fun ifMatch(version: String) = mapOf("If-Match" to "\"$version\"")

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.errors(): Set<Pair<String, String>> =
        JsonPath
            .read<List<String>>(body(), "$.fieldErrors[*].field")
            .zip(JsonPath.read<List<String>>(body(), "$.fieldErrors[*].code"))
            .toSet()

    private fun counter(c: Company): Long? =
        c
            .query("SELECT last_value FROM number_sequence WHERE type = 'EMP' AND year = ?", year)
            .singleOrNull()
            ?.get("last_value") as Long?

    // UC-SUP-010

    @Test
    fun `TC-SUP-010-01 default order, a tie and the total`() {
        val c = Company()
        val first = c.register(name = "Zoila demo")
        val second = c.register(name = "Ana demo")
        val third = c.register(name = "Ana demo")

        c.reader
            .get(path)
            .andExpect(status().isOk)
            .andExpect(ids(listOf(first, second, third)))
            .andExpect(jsonPath("$.page.total").value(3))
            .andExpect(jsonPath("$.page.hasNext").value(false))
        val ties = listOf(second, third).sorted()
        c.reader.get(path, "sort" to "name").andExpect(ids(ties + first))
        c.reader.get(path, "sort" to "-code").andExpect(ids(listOf(third, second, first)))
        c.reader
            .get(path, "size" to "1")
            .andExpect(ids(listOf(first)))
            .andExpect(jsonPath("$.page.hasNext").value(true))
            .andExpect(jsonPath("$.page.total").value(3))
    }

    @Test
    fun `TC-SUP-010-02 the filters`() {
        val c = Company()
        val accented = c.register(name = "José Pérez demo", cui = "2999888777661", fields = """"nit":"1234567-8"""")
        val plain = c.register(name = "Otro demo")
        val inactive = c.register(name = "Inactivo demo")
        c.status(inactive, "INACTIVO").andExpect(status().isOk)
        c.verify(plain).andExpect(status().isOk)

        fun ids(vararg query: Pair<String, String>): List<String> = c.reader.get(path, *query).read("$.items[*].id")

        assertEquals(listOf(accented), ids("q" to "jose perez"))
        assertEquals(listOf(accented), ids("q" to "88877766"))
        assertEquals(listOf(accented), ids("q" to "1234567-8"))
        val code: String = c.reader.get("$path/$plain").read("$.code")
        assertEquals(listOf(plain), ids("q" to code))
        assertEquals(listOf(inactive), ids("status" to "INACTIVO"))
        assertEquals(listOf(plain), ids("bankVerified" to "true"))
        c.reader.get(path, "bankVerified" to "false", "status" to "ACTIVO").andExpect(jsonPath("$.page.total").value(1))
    }

    @Test
    fun `TC-SUP-010-03 invalid parameters`() {
        val c = Company()
        c.reader.get(path, "sort" to "cui").expectError(400, "SORT_FIELD_INVALID")
        for ((param, query) in listOf(
            "status" to arrayOf("status" to "X"),
            "bankVerified" to arrayOf("bankVerified" to "si"),
            "q" to arrayOf("q" to "a", "q" to "b"),
            "foo" to arrayOf("foo" to "1"),
        )) {
            c.reader
                .get(path, *query)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(param))
        }
        c.reader.get(path, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-SUP-010-04 tenant isolation and permission`() {
        val a = Company()
        val b = Company()
        a.register()
        val mine = b.register()
        b.reader.get(path).andExpect(ids(listOf(mine)))
        signedIn(b.tenant, "supplier.read")
            .get(path)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(READ))
    }

    // UC-SUP-011

    @Test
    fun `TC-SUP-011-01 the employee, and the api other modules read`() {
        val c = Company()
        val user = c.idOf(c.reader)
        val id = c.register(fields = """"nit":"12345678","userId":"$user"""")

        c.reader
            .get("$path/$id")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.code").value("EMP-$year-000001"))
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.nit").value("12345678"))
            .andExpect(jsonPath("$.bankName").value("Banco demo"))
            .andExpect(jsonPath("$.bankAccountType").value("MONETARIA"))
            .andExpect(jsonPath("$.bankAccountNumber").value("****4567"))
            .andExpect(jsonPath("$.bankCode").value(null as Any?))
            .andExpect(jsonPath("$.bankDetailsSetBy").value(c.idOf(c.accountant)))
            .andExpect(jsonPath("$.bankVerified").value(false))
            .andExpect(jsonPath("$.statusReason").value(null as Any?))
            .andExpect(jsonPath("$.user.id").value(user))

        val employee = UUID.fromString(id)
        val (found, shared, locked, many) =
            tenantTransaction.execute(c.tenant) {
                listOf(
                    employees.find(employee),
                    employees.share(employee),
                    employees.lock(employee),
                    employees.byIds(listOf(employee))[employee],
                )
            }
        for (ref in listOf(found, shared, locked, many)) {
            assertNotNull(ref)
            assertEquals("EMP-$year-000001", ref!!.code)
            assertEquals("0001234567", ref.bankAccountNumber)
            assertEquals("12345678", ref.nit)
            assertFalse(ref.bankVerified)
        }
        val stranger = Company()
        assertNull(tenantTransaction.execute(stranger.tenant) { employees.find(employee) })
        assertTrue(tenantTransaction.execute(stranger.tenant) { employees.byIds(listOf(employee)) }.isEmpty())
    }

    @Test
    fun `TC-SUP-012-12 register and findByCui for payroll's Alta (V338 HR-1)`() {
        val c = Company()
        val actor = UUID.fromString(c.idOf(c.accountant))
        val cui = nextCui()
        val bank = EmployeeBankDetails("Banco demo", "AHORRO", "9876543210")
        val ref = tenantTransaction.execute(c.tenant) { employees.register(RegisterEmployee("Empleado Demo 01", cui, bank, actor)) }
        assertEquals("EMP-$year-000001", ref.code)
        assertEquals("ACTIVO", ref.status)
        assertEquals("Empleado Demo 01", ref.name)
        assertEquals("9876543210", ref.bankAccountNumber)
        assertFalse(ref.bankVerified)
        assertEquals(
            actor.toString(),
            c.query("SELECT bank_details_set_by::text AS who FROM employee WHERE id = ?", ref.id).single()["who"],
            "the actor set the details",
        )
        assertEquals(
            1L,
            c.query("SELECT count(*) AS n FROM audit_event WHERE action = 'employee.create' AND entity_id = ?", ref.id).single()["n"],
            "the partner's own audit event",
        )
        assertEquals(ref.id, tenantTransaction.execute(c.tenant) { employees.findByCui(cui) }?.id)
        assertNull(tenantTransaction.execute(c.tenant) { employees.findByCui(nextCui()) })
        assertNull(tenantTransaction.execute(Company().tenant) { employees.findByCui(cui) }, "another company's employee is not found")
        val taken =
            runCatching {
                tenantTransaction.execute(
                    c.tenant,
                ) { employees.register(RegisterEmployee("Empleado Demo 02", cui, null, actor)) }
            }
        assertTrue(taken.exceptionOrNull() is ApiException, "a CUI another employee has: VALIDATION_FAILED, NOT_UNIQUE on cui")
        val without =
            tenantTransaction.execute(
                c.tenant,
            ) { employees.register(RegisterEmployee("Empleado Demo 03", nextCui(), null, actor)) }
        assertNull(without.bankName)
    }

    @Test
    fun `TC-SUP-011-02 not found and permission`() {
        val a = Company()
        val b = Company()
        val theirs = a.register()
        b.reader.get("$path/$theirs").expectError(404, "RESOURCE_NOT_FOUND")
        b.reader.get("$path/abc").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(a.tenant, "supplier.read").get("$path/$theirs").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-SUP-011-03 the account number whole only for who changes or verifies it`() {
        val c = Company()
        val id = c.register()
        val blocker = signedIn(c.tenant, READ, BLOCK)

        // A reader alone, in the list and the page, and in the answer of a status change: masked as the audit's.
        c.reader.get("$path/$id").andExpect(jsonPath("$.bankAccountNumber").value("****4567"))
        assertEquals(listOf("****4567"), c.reader.get(path).read<List<String>>("$.items[*].bankAccountNumber"))
        c.status(id, "INACTIVO", by = blocker).andExpect(status().isOk).andExpect(jsonPath("$.bankAccountNumber").value("****4567"))
        c.status(id, "ACTIVO", "Reingreso", by = blocker).andExpect(status().isOk)

        // `employee.update` or `employee.verify`: whole, in the list, the page and the answers.
        for (client in listOf(c.accountant, c.manager)) {
            client.get("$path/$id").andExpect(jsonPath("$.bankAccountNumber").value("0001234567"))
            assertEquals(listOf("0001234567"), client.get(path).read<List<String>>("$.items[*].bankAccountNumber"))
        }
        c.verify(id).andExpect(status().isOk).andExpect(jsonPath("$.bankAccountNumber").value("0001234567"))
        c
            .change(id, """{"bankAccountNumber":"0009990001"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bankAccountNumber").value("0009990001"))
        c.reader.get("$path/$id").andExpect(jsonPath("$.bankAccountNumber").value("****0001"))
        // An employee without details reads null for everyone.
        c.reader.get("$path/${c.register(bank = false)}").andExpect(jsonPath("$.bankAccountNumber").value(null as Any?))
    }

    // UC-SUP-012

    @Test
    fun `TC-SUP-012-01 registered, then the same request again`() {
        val c = Company()
        val key = UUID.randomUUID().toString()
        val json = body("1000 00000 0101", "Colaborador demo 1", """"nit":"0123-456-7"""")

        val first =
            create(c.accountant, json, key)
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.code").value("EMP-$year-000001"))
                .andExpect(jsonPath("$.status").value("ACTIVO"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.cui").value("1000000000101"))
                .andExpect(jsonPath("$.nit").value("1234567"))
                .andExpect(jsonPath("$.bankDetailsSetBy").value(c.idOf(c.accountant)))
                .andExpect(jsonPath("$.bankVerified").value(false))
                .read<String>("$.id")
        create(c.accountant, json, key).andExpect(status().isCreated).andExpect(jsonPath("$.id").value(first))
        assertEquals(1L, counter(c))

        val events = auditEvents(c.tenant, "employee.create")
        assertEquals(1, events.size)
        assertEquals("employee", events.single().entityType)
        val after: Map<String, Any?> = JsonPath.read(events.single().after, "$")
        assertEquals("****4567", after["bankAccountNumber"])
        assertEquals("EMP-$year-000001", after["code"])
    }

    @Test
    fun `TC-SUP-012-02 every field error at once`() {
        val c = Company()
        create(c.accountant, """{"cui":"123456789012","nit":"12A","bankAccountType":"CORRIENTE","bankName":"Banco","foo":1}""")
            .expectError(400, "VALIDATION_FAILED")
            .also {
                val errors = it.errors()
                assertTrue("name" to "REQUIRED" in errors, errors.toString())
                assertTrue("cui" to "INVALID_FORMAT" in errors, errors.toString())
                assertTrue("nit" to "INVALID_FORMAT" in errors, errors.toString())
                assertTrue("bankAccountType" to "NOT_ALLOWED_VALUE" in errors, errors.toString())
                assertTrue("foo" to "UNKNOWN_FIELD" in errors, errors.toString())
            }
        create(c.accountant, """{"name":"Colaborador demo","cui":"${nextCui()}","bankName":"Banco"}""")
            .expectError(400, "VALIDATION_FAILED")
            .also {
                assertEquals(setOf("bankAccountType" to "REQUIRED", "bankAccountNumber" to "REQUIRED"), it.errors())
            }
        assertEquals(0, c.query("SELECT id FROM employee").size)
        assertNull(counter(c))
    }

    @Test
    fun `TC-SUP-012-03 a taken CUI and user`() {
        val c = Company()
        val user = c.idOf(c.reader)
        val cui = nextCui()
        c.register(cui = cui, fields = """"userId":"$user"""")

        create(c.accountant, body(cui, "Otro demo"))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("cui" to "NOT_UNIQUE"), it.errors()) }
        create(c.accountant, body(nextCui(), "Otro demo", """"userId":"${UUID.randomUUID()}""""))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("userId" to "REFERENCE_NOT_FOUND"), it.errors()) }
        create(c.accountant, body(nextCui(), "Otro demo", """"userId":"$user""""))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("userId" to "NOT_UNIQUE"), it.errors()) }
        // A user of another company is not one of this company's.
        val stranger = Company()
        create(c.accountant, body(nextCui(), "Otro demo", """"userId":"${stranger.idOf(stranger.reader)}""""))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("userId" to "REFERENCE_NOT_FOUND"), it.errors()) }

        val plain = c.register(bank = false)
        c.reader
            .get("$path/$plain")
            .andExpect(jsonPath("$.bankName").value(null as Any?))
            .andExpect(jsonPath("$.bankDetailsSetBy").value(null as Any?))
    }

    // UC-SUP-013

    @Test
    fun `TC-SUP-013-01 a change of the bank details clears their verification`() {
        val c = Company()
        val other = signedIn(c.tenant, READ, UPDATE)
        val id = c.register()
        c.verify(id).andExpect(status().isOk)

        c
            .change(id, """{"name":"Colaborador demo cambiado"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bankVerified").value(true))
        c
            .change(id, """{"bankAccountNumber":"0009998887"}""", by = other)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(4))
            .andExpect(jsonPath("$.bankVerified").value(false))
            .andExpect(jsonPath("$.bankVerifiedBy").value(null as Any?))
            .andExpect(jsonPath("$.bankDetailsSetBy").value(c.idOf(other)))

        val last = auditEvents(c.tenant, "employee.update").last()
        val before: Map<String, Any?> = JsonPath.read(last.before, "$")
        val after: Map<String, Any?> = JsonPath.read(last.after, "$")
        assertEquals("****4567", before["bankAccountNumber"])
        assertEquals("****8887", after["bankAccountNumber"])
        assertEquals(true, after["bankVerificationCleared"])
    }

    @Test
    fun `TC-SUP-013-02 the bank details all or none`() {
        val c = Company()
        val id = c.register()
        c
            .change(id, """{"bankName":null}""")
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("bankName" to "REQUIRED"), it.errors()) }
        c
            .change(id, """{"bankName":null,"bankAccountType":null,"bankAccountNumber":null}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bankAccountNumber").value(null as Any?))
            .andExpect(jsonPath("$.bankVerified").value(false))
        c
            .change(id, """{"bankName":"Banco dos","bankAccountType":"AHORRO","bankAccountNumber":"77"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bankAccountType").value("AHORRO"))
            .andExpect(jsonPath("$.bankDetailsSetBy").value(c.idOf(c.accountant)))
    }

    @Test
    fun `TC-SUP-013-03 refused or unchanged`() {
        val c = Company()
        val taken = nextCui()
        c.register(cui = taken)
        val id = c.register(name = "Colaborador demo fijo")

        c.change(id, """{"cui":"$taken"}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("cui" to "NOT_UNIQUE"), it.errors())
        }
        c.change(id, """{"name":null}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("name" to "REQUIRED"), it.errors())
        }
        c.change(id, """{"code":"EMP-2026-000009"}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("code" to "UNKNOWN_FIELD"), it.errors())
        }
        c.accountant
            .patch("$path/$id", """{"name":"Otro"}""", "\"9\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        c.accountant.patch("$path/$id", """{"name":"Otro"}""").expectError(428, "VERSION_REQUIRED")
        val events = auditEvents(c.tenant, "employee.update").size
        c
            .change(id, """{"name":"Colaborador demo fijo"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(1))
        assertEquals(events, auditEvents(c.tenant, "employee.update").size)
    }

    @Test
    fun `TC-SUP-013-04 a change of the linked user clears the verification`() {
        val c = Company()
        val both = signedIn(c.tenant, READ, UPDATE, VERIFY)
        val user = c.idOf(both)
        val id = c.register()
        c.verify(id).andExpect(status().isOk)

        // Linked after a verification: the details wait again, and the linked user does not verify them.
        c
            .change(id, """{"userId":"$user"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bankVerified").value(false))
            .andExpect(jsonPath("$.bankVerifiedBy").value(null as Any?))
            .andExpect(jsonPath("$.bankVerifiedAt").value(null as Any?))
        val event = auditEvents(c.tenant, "employee.update").last()
        assertEquals(true, JsonPath.read<Map<String, Any?>>(event.after, "$")["bankVerificationCleared"])
        c.verify(id, by = both).expectError(422, "SUP_EMPLOYEE_BANK_SELF_VERIFY").andExpect(jsonPath("$.params.reason").value("self"))
        c.verify(id).andExpect(status().isOk)

        // Unlinked by the user itself: the verification is cleared again. Verifying while unlinked is still let through (the
        // residual of V20261211120300), and linking back clears it once more, so the row is never linked and self-verified.
        c.change(id, """{"userId":null}""", by = both).andExpect(status().isOk).andExpect(jsonPath("$.bankVerified").value(false))
        c.verify(id, by = both).andExpect(status().isOk).andExpect(jsonPath("$.bankVerifiedBy").value(user))
        c.change(id, """{"userId":"$user"}""").andExpect(status().isOk).andExpect(jsonPath("$.bankVerified").value(false))
        c.verify(id, by = both).expectError(422, "SUP_EMPLOYEE_BANK_SELF_VERIFY")
    }

    @Test
    fun `TC-SUP-013-05 the database clears the verification on a change of the linked user`() {
        val c = Company()
        val a = UUID.fromString(c.idOf(c.accountant))
        val r = UUID.fromString(c.idOf(c.reader))
        val d = UUID.fromString(c.idOf(signedIn(c.tenant, READ)))
        val bump = "version = version + 1, updated_at = '2026-06-01T12:00:00Z'"
        val verified = c.register()
        c.verify(verified).andExpect(status().isOk)
        val waiting = c.register()

        fun refused(vararg sql: String): String? = TestTenants.ownerAttempt(c.tenant, *sql)

        // Writers neither the old nor the new linked user, so only the new arm decides.
        assertNotNull(refused("UPDATE employee SET user_id = '$d', updated_by = '$a', $bump WHERE id = '$verified'"))
        assertNotNull(refused("UPDATE employee SET user_id = '$d', bank_verified = true, updated_by = '$r', $bump WHERE id = '$waiting'"))
        assertNull(refused("UPDATE employee SET user_id = '$d', bank_verified = false, updated_by = '$a', $bump WHERE id = '$waiting'"))
        val cleared =
            TestTenants.asOwner(c.tenant) { connection ->
                connection.createStatement().use { st ->
                    st.executeUpdate(
                        "UPDATE employee SET user_id = '$d', bank_verified = false, updated_by = '$a', $bump WHERE id = '$verified'",
                    )
                    st.executeQuery("SELECT bank_verified, bank_verified_by, bank_verified_at FROM employee WHERE id = '$verified'").use {
                        it.next()
                        Triple(it.getBoolean(1), it.getObject(2), it.getObject(3))
                    }
                }
            }
        assertEquals(Triple(false, null, null), cleared)
        // Unlinked the same way; with no link change the verification is never cleared alone (V20261211120000).
        assertNull(refused("UPDATE employee SET user_id = NULL, bank_verified = false, updated_by = '$a', $bump WHERE id = '$verified'"))
        c.verify(waiting).andExpect(status().isOk)
        assertNotNull(refused("UPDATE employee SET bank_verified = false, updated_by = '$a', $bump WHERE id = '$waiting'"))
    }

    // UC-SUP-014

    @Test
    fun `TC-SUP-014-01 verified by another person`() {
        val c = Company()
        val id = c.register()
        c
            .verify(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.bankVerified").value(true))
            .andExpect(jsonPath("$.bankVerifiedBy").value(c.idOf(c.manager)))
            .andExpect(jsonPath("$.bankVerifiedAt").isString)
            .andExpect(jsonPath("$.version").value(2))
        val event = auditEvents(c.tenant, "employee.verify_bank").single()
        val after: Map<String, Any?> = JsonPath.read(event.after, "$")
        assertEquals("****4567", after["bankAccountNumber"])
        assertEquals(c.idOf(c.accountant), after["bankDetailsSetBy"])
    }

    @Test
    fun `TC-SUP-014-02 not by whoever last set them`() {
        val c = Company()
        val everything = signedIn(c.tenant, READ, CREATE, UPDATE, VERIFY, BLOCK)
        val id = c.register(by = everything)
        c
            .verify(id, by = everything)
            .expectError(422, "SUP_EMPLOYEE_BANK_SELF_VERIFY")
            .andExpect(jsonPath("$.params.reason").value("setBy"))
            .andExpect(jsonPath("$.params.setBy").value(c.idOf(everything)))

        // B changes the details: B may not verify them now, and A may.
        val other = signedIn(c.tenant, READ, UPDATE, VERIFY)
        c.change(id, """{"bankAccountNumber":"0005554443"}""", by = other).andExpect(status().isOk)
        c.verify(id, by = other).expectError(422, "SUP_EMPLOYEE_BANK_SELF_VERIFY")
        c.verify(id, by = everything).andExpect(status().isOk).andExpect(jsonPath("$.bankVerified").value(true))
    }

    @Test
    fun `TC-SUP-014-06 never by the employee's own user`() {
        val c = Company()
        // The manager is the employee; the accountant set the details, so only the link bars the manager.
        val id = c.register(fields = """"userId":"${c.idOf(c.manager)}"""")
        c
            .verify(id)
            .expectError(422, "SUP_EMPLOYEE_BANK_SELF_VERIFY")
            .andExpect(jsonPath("$.params.reason").value("self"))
            .andExpect(jsonPath("$.params.setBy").doesNotExist())
        assertEquals(0, auditEvents(c.tenant, "employee.verify_bank").size)
        c.verify(id, by = signedIn(c.tenant, READ, VERIFY)).andExpect(status().isOk).andExpect(jsonPath("$.bankVerified").value(true))
    }

    @Test
    fun `TC-SUP-014-03 refused in its states`() {
        val c = Company()
        c.verify(c.register(bank = false)).expectError(422, "SUP_EMPLOYEE_BANK_MISSING")
        val verified = c.register()
        c.verify(verified).andExpect(status().isOk)
        c.verify(verified).expectError(409, "SUP_EMPLOYEE_BANK_ALREADY_VERIFIED")
        val inactive = c.register()
        c.status(inactive, "INACTIVO").andExpect(status().isOk)
        c.verify(inactive).expectError(409, "SUP_EMPLOYEE_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("INACTIVO"))
        val id = c.register()
        c.verify(id, by = c.reader).expectError(403, "AUTH_FORBIDDEN")
        c.manager.post("$path/$id/verify-bank", null, ifMatch("9")).expectError(412, "VERSION_CONFLICT")
    }

    @Test
    fun `TC-SUP-014-04 the database keeps BR-SUP-023`() {
        val c = Company()
        val a = UUID.fromString(c.idOf(c.accountant))
        val b = UUID.fromString(c.idOf(c.manager))
        val id = c.register()
        val now = "'2026-06-01T12:00:00Z'"
        val bump = "version = version + 1, updated_at = $now"

        fun refused(vararg sql: String): String? = TestTenants.ownerAttempt(c.tenant, *sql)

        fun insert(extra: String): String =
            "INSERT INTO employee (id, tenant_id, code, name, cui, bank_name, bank_account_type, bank_account_number, created_by, " +
                "updated_by$extra) VALUES (gen_random_uuid(), '${c.tenant}', 'EMP-2026-999999', 'Demo', '${nextCui()}', 'Banco', " +
                "'AHORRO', '1', '$a', '$a'"

        // An insert is ACTIVO, unverified, at version 1; its setter is its creator whatever the writer sends.
        assertNotNull(refused(insert(", status, bank_verified, bank_verified_by") + ", 'ACTIVO', true, '$b')"))
        assertNotNull(refused(insert(", status") + ", 'INACTIVO')"))
        val forged = UUID.randomUUID()
        val stamped =
            TestTenants.asOwner(c.tenant) { connection ->
                connection.createStatement().use { st ->
                    st.executeUpdate(
                        insert(", status, bank_details_set_by, bank_details_set_at") + ", 'ACTIVO', '$forged', '2000-01-01T00:00:00Z')",
                    )
                    st.executeQuery("SELECT bank_details_set_by FROM employee WHERE code = 'EMP-2026-999999'").use { rows ->
                        rows.next()
                        rows.getObject(1, UUID::class.java)
                    }
                }
            }
        assertEquals(a, stamped)

        // The verification: never by the setter, never with a change of the details, never undone but by one, only while ACTIVO.
        assertNotNull(refused("UPDATE employee SET bank_verified = true, updated_by = '$a', $bump WHERE id = '$id'"))
        assertNotNull(
            refused("UPDATE employee SET bank_verified = true, bank_account_number = '2', updated_by = '$b', $bump WHERE id = '$id'"),
        )
        assertNull(refused("UPDATE employee SET bank_verified = true, updated_by = '$b', $bump WHERE id = '$id'"))
        assertNotNull(
            refused(
                "UPDATE employee SET bank_verified = true, updated_by = '$b', $bump WHERE id = '$id'",
                "UPDATE employee SET bank_verified = false, updated_by = '$b', $bump WHERE id = '$id'",
            ),
        )
        assertNotNull(
            refused(
                "UPDATE employee SET status = 'INACTIVO', status_reason = 'Baja', updated_by = '$b', $bump WHERE id = '$id'",
                "UPDATE employee SET bank_verified = true, updated_by = '$b', $bump WHERE id = '$id'",
            ),
        )
        // A change of the account clears the verification and stamps its writer, whatever the writer sends.
        val after =
            TestTenants.asOwner(c.tenant) { connection ->
                connection.createStatement().use { st ->
                    st.executeUpdate("UPDATE employee SET bank_verified = true, updated_by = '$b', $bump WHERE id = '$id'")
                    st.executeUpdate(
                        "UPDATE employee SET bank_account_number = '3', bank_verified_by = '$a', bank_details_set_by = '$a', " +
                            "updated_by = '$b', $bump WHERE id = '$id'",
                    )
                    st.executeQuery("SELECT bank_verified, bank_verified_by, bank_details_set_by FROM employee WHERE id = '$id'").use {
                        it.next()
                        Triple(it.getBoolean(1), it.getObject(2, UUID::class.java), it.getObject(3, UUID::class.java))
                    }
                }
            }
        assertEquals(Triple(false, null, b), after)

        // Never by the employee's own user (2026-12-11): linked before, linked or unlinked by this very update; another may.
        val linked = c.register()
        val unlinked = c.register()
        c.change(linked, """{"userId":"$b"}""").andExpect(status().isOk)
        assertNotNull(refused("UPDATE employee SET bank_verified = true, updated_by = '$b', $bump WHERE id = '$linked'"))
        assertNotNull(refused("UPDATE employee SET user_id = NULL, bank_verified = true, updated_by = '$b', $bump WHERE id = '$linked'"))
        assertNotNull(
            refused(
                "UPDATE employee SET user_id = NULL, updated_by = '$a', $bump WHERE id = '$linked'",
                "UPDATE employee SET user_id = '$b', bank_verified = true, updated_by = '$b', $bump WHERE id = '$unlinked'",
            ),
        )
        val third = UUID.fromString(c.idOf(c.reader))
        assertNull(refused("UPDATE employee SET bank_verified = true, updated_by = '$third', $bump WHERE id = '$linked'"))

        // A status change has a reason of its own; a reason changes only with the status; nothing is deleted.
        assertNotNull(refused("UPDATE employee SET status = 'INACTIVO', updated_by = '$b', $bump WHERE id = '$id'"))
        assertNotNull(
            refused(
                "UPDATE employee SET status = 'INACTIVO', status_reason = 'Baja', updated_by = '$b', $bump WHERE id = '$id'",
                "UPDATE employee SET status = 'ACTIVO', status_reason = 'Reingreso', updated_by = '$b', $bump WHERE id = '$id'",
                "UPDATE employee SET status = 'INACTIVO', updated_by = '$b', $bump WHERE id = '$id'",
            ),
        )
        assertNotNull(refused("UPDATE employee SET status_reason = 'Otro', updated_by = '$b', $bump WHERE id = '$id'"))
        assertNotNull(refused("DELETE FROM employee WHERE id = '$id'"))

        // The application role cannot write the traces at all.
        val denied =
            PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                try {
                    connection.createStatement().use { st ->
                        st.execute("SELECT set_config('app.tenant_id', '${c.tenant}', true)")
                        runCatching { st.executeUpdate("UPDATE employee SET bank_details_set_by = '$b' WHERE id = '$id'") }
                            .exceptionOrNull()
                            ?.message
                    }
                } finally {
                    connection.rollback()
                }
            }
        assertTrue(denied?.contains("permission denied") == true, denied)
    }

    // UC-SUP-015

    @Test
    fun `TC-SUP-015-01 deactivated and reactivated`() {
        val c = Company()
        val id = c.register()
        c
            .status(id, "INACTIVO", "Baja laboral")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("INACTIVO"))
            .andExpect(jsonPath("$.statusReason").value("Baja laboral"))
            .andExpect(jsonPath("$.statusChangedBy").value(c.idOf(c.manager)))
        c.change(id, """{"name":"Colaborador demo inactivo"}""").andExpect(status().isOk)
        c
            .status(id, "ACTIVO", "Reingreso")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.statusReason").value("Reingreso"))
        assertEquals("WARNING", auditEvents(c.tenant, "employee.deactivate").single().severity)
        assertEquals("INFO", auditEvents(c.tenant, "employee.reactivate").single().severity)
    }

    @Test
    fun `TC-SUP-015-02 refused`() {
        val c = Company()
        val id = c.register()
        c.status(id, "ACTIVO").expectError(409, "SUP_EMPLOYEE_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("ACTIVO"))
        c.manager
            .post("$path/$id/status", """{"status":"INACTIVO"}""", ifMatch(c.version(id)))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("reason" to "REQUIRED"), it.errors()) }
        c.status(id, "BAJA").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("status" to "NOT_ALLOWED_VALUE"), it.errors())
        }
        val licensed = c.register()
        c.status(licensed, "INACTIVO", "Licencia").andExpect(status().isOk)
        c.status(licensed, "ACTIVO", "Licencia").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("reason" to "NOT_UNIQUE"), it.errors())
        }
        c.status(id, "INACTIVO", by = c.accountant).expectError(403, "AUTH_FORBIDDEN")
        c.manager
            .post("$path/$id/status", """{"status":"INACTIVO","reason":"Baja"}""", ifMatch("9"))
            .expectError(412, "VERSION_CONFLICT")
    }

    private companion object {
        const val READ = "employee.read"
        const val CREATE = "employee.create"
        const val UPDATE = "employee.update"
        const val VERIFY = "employee.verify"
        const val BLOCK = "employee.block"
    }
}
