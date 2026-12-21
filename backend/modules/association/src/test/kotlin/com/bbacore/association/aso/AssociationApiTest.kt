package com.bbacore.association.aso

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-ASO-001..014 (T-ASOC S1, ADR-0030): the association's settings, members, payroll instructions, rates and authorisation matrix.
 * Every member, bank and person here is invented ("Asociado demo N", `example.test`).
 */
class AssociationApiTest : AbstractApiTest() {
    private val base = "/api/v1/association"
    private val today get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    /** An association (settings row) with its operator, a verifier, a Board member, a reader and the chart's two accounts. */
    private inner class Org(
        enabled: Boolean = true,
        val tenant: UUID = TestTenants.create(),
    ) {
        val operator = signedIn(tenant, READ, CREATE, UPDATE, BANK_READ)
        val verifier = signedIn(tenant, READ, VERIFY, BANK_READ)
        val board = signedIn(tenant, READ, POLICY, SETTINGS)
        val reader = signedIn(tenant, READ)
        val accounts: Map<String, UUID> = LedgerSeed.ownChart(tenant)
        private var employer = 1

        init {
            if (enabled) enable()
        }

        fun enable() =
            TestTenants.asOwner(tenant) { c ->
                c.prepareStatement("INSERT INTO association_settings (tenant_id) VALUES (?)").use {
                    it.setObject(1, tenant)
                    it.executeUpdate()
                }
            }

        fun version(
            path: String,
            by: TestClient = reader,
        ): String = "\"" + by.get(path).read<Int>("$.version") + "\""

        fun member(
            by: TestClient = operator,
            fields: String = "",
            name: String = "Asociado demo $employer",
        ): String =
            by
                .post(
                    "$base/members",
                    """{"employerCode":"E-${employer++}","name":"$name"${if (fields.isEmpty()) "" else ",$fields"}}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        fun active(by: TestClient = operator): String =
            member(by, """"status":"ACTIVO","hiredOn":"2019-01-10","affiliatedOn":"2020-02-15"""")

        fun bank(
            id: String,
            number: String = "0001234567",
            by: TestClient = operator,
        ): ResultActions =
            by.put("$base/members/$id/bank", """{"bankCode":"BI","bankAccountType":"MONETARIA","bankAccountNumber":"$number"}""", etag(id))

        fun etag(id: String) = version("$base/members/$id")

        fun instruction(
            id: String,
            month: String = "2026-01",
            fields: String = """"state":"HABILITADA","baseSalary":1000000,"ordinaryBps":500""",
        ) = operator.post("$base/members/$id/instructions", """{"effectiveMonth":"$month",$fields}""", key())

        fun exec(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.asOwner(tenant) { c ->
            c.prepareStatement(sql).use { st ->
                parameters.forEachIndexed { i, v -> st.setObject(i + 1, v) }
                st.executeUpdate()
            }
        }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.code(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun band(
        answer: ResultActions,
        name: String,
    ): Map<String, Any?> = answer.read<List<Map<String, Any?>>>("$.bands").single { it["band"] == name }

    private fun seat(
        answer: ResultActions,
        name: String,
    ): Map<String, Any?> = answer.read<List<Map<String, Any?>>>("$.seats").single { it["seat"] == name }

    // UC-ASO-001

    @Test
    fun `TC-ASO-001-01 a company without settings is not an association`() {
        val org = Org(enabled = false)
        org.reader
            .get("$base/settings")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.enabled").value(false))
        org.reader.get("$base/members").code(409, "ASO_NOT_ENABLED")
        org.reader.get("$base/rates").code(409, "ASO_NOT_ENABLED")
        org.reader.get("$base/matrix").code(409, "ASO_NOT_ENABLED")
        org.operator.post("$base/members", """{"employerCode":"E-1","name":"Asociado demo"}""", key()).code(409, "ASO_NOT_ENABLED")
    }

    @Test
    fun `TC-ASO-001-02 the settings of an association, its defaults and the caller's seats`() {
        val org = Org()
        val seated = signedIn(org.tenant, READ, "association_release.sign_treasury")
        val answer =
            org.reader
                .get("$base/settings")
                .andExpect(status().isOk)
                .andExpect(header().exists("ETag"))
        assertEquals(true, answer.read<Boolean>("$.enabled"))
        assertEquals(0, answer.read<Int>("$.approvalLimit"))
        assertEquals(9, answer.read<List<Any>>("$.accounts").size)
        assertNull(answer.read<Any?>("$.accounts[0].account"))
        assertEquals(emptyList<String>(), answer.read<List<String>>("$.seats"))
        assertEquals(listOf("association_release.sign_treasury"), seated.get("$base/settings").read<List<String>>("$.seats"))
        signedIn(org.tenant, "account.read").get("$base/settings").code(403, "AUTH_FORBIDDEN")
    }

    // UC-ASO-002

    @Test
    fun `TC-ASO-002-01 a default account is set and changed`() {
        val org = Org()
        val path = "$base/settings/accounts/SAVINGS_ORDINARY"
        val first = org.board.put(path, """{"accountId":"${org.accounts.getValue("41102")}"}""", org.version("$base/settings"))
        first
            .andExpect(
                status().isOk,
            ).andExpect(jsonPath("$.accounts[0].account.code").value("41102"))
            .andExpect(header().string("ETag", "\"2\""))
        org.board
            .put(path, """{"accountId":"${org.accounts.getValue("51101")}"}""", "\"2\"")
            .andExpect(jsonPath("$.accounts[0].account.code").value("51101"))
        assertEquals(1, org.query("SELECT 1 FROM association_account_default WHERE key = 'SAVINGS_ORDINARY'").size)
        assertEquals(2, auditEvents(org.tenant, "association_settings.accounts").size)
        assertEquals(2, org.query("SELECT 1 FROM association_log WHERE event = 'association_settings.accounts'").size)
    }

    @Test
    fun `TC-ASO-002-02 an account that is not an active posting account, an unknown key, a stale version`() {
        val org = Org()
        val version = org.version("$base/settings")
        val path = "$base/settings/accounts/SAVINGS_ORDINARY"
        org.board
            .put(path, """{"accountId":"${org.accounts.getValue("41101")}"}""", version)
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_ALLOWED"))
        org.board
            .put(path, """{"accountId":"${UUID.randomUUID()}"}""", version)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        org.board
            .put(
                "$base/settings/accounts/NOPE",
                """{"accountId":"${org.accounts.getValue("41102")}"}""",
                version,
            ).code(404, "RESOURCE_NOT_FOUND")
        org.board.put(path, """{"accountId":"${org.accounts.getValue("41102")}"}""", "\"9\"").code(412, "VERSION_CONFLICT")
        org.reader.put(path, """{"accountId":"${org.accounts.getValue("41102")}"}""", version).code(403, "AUTH_FORBIDDEN")
    }

    // UC-ASO-003

    @Test
    fun `TC-ASO-003-01 the list in name order, a tie by id, filters and the total`() {
        val org = Org()
        val zoila = org.member(name = "Zoila demo")
        val ana = org.member(name = "Ana demo")
        val active = org.active()
        val list = org.reader.get("$base/members").andExpect(status().isOk)
        assertEquals(listOf("Ana demo", "Asociado demo 3", "Zoila demo"), list.read<List<String>>("$.items[*].name"))
        assertEquals(3, list.read<Int>("$.page.total"))
        assertEquals(listOf(active), org.reader.get("$base/members", "status" to "ACTIVO").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(zoila), org.reader.get("$base/members", "q" to "zoi").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(ana), org.reader.get("$base/members", "q" to "ASO-$NUM_YEAR-000002").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf("Zoila demo", "Asociado demo 3", "Ana demo"),
            org.reader.get("$base/members", "sort" to "-name").read<List<String>>("$.items[*].name"),
        )
    }

    @Test
    fun `TC-ASO-003-02 bad filters, another company's members and no permission`() {
        val org = Org()
        org.member()
        org.reader.get("$base/members", "status" to "NOPE").code(400, "QUERY_PARAM_INVALID")
        org.reader.get("$base/members", "sort" to "salary").code(400, "SORT_FIELD_INVALID")
        assertTrue(
            Org()
                .reader
                .get("$base/members")
                .read<List<Any>>("$.items")
                .isEmpty(),
        )
        signedIn(org.tenant, "account.read").get("$base/members").code(403, "AUTH_FORBIDDEN")
    }

    // UC-ASO-004

    @Test
    fun `TC-ASO-004-01 the bank account is masked without bank_read`() {
        val org = Org()
        val id = org.active()
        org.bank(id).andExpect(status().isOk)
        assertEquals("0001234567", org.operator.get("$base/members/$id").read<String>("$.bank.accountNumber"))
        val masked = org.reader.get("$base/members/$id").andExpect(status().isOk)
        assertEquals("****4567", masked.read<String>("$.bank.accountNumber"))
        // A short number never shows its first four characters (BR-ASO-004).
        val short = org.active()
        org.bank(short, number = "123456").andExpect(status().isOk)
        assertEquals("****56", org.reader.get("$base/members/$short").read<String>("$.bank.accountNumber"))
        assertEquals("123456", org.operator.get("$base/members/$short").read<String>("$.bank.accountNumber"))
        org.bank(short, number = "1234").code(400, "VALIDATION_FAILED")
        assertEquals("Banco Industrial", masked.read<String>("$.bank.bankName"))
        assertFalse(masked.read<Boolean>("$.bank.verified"))
    }

    @Test
    fun `TC-ASO-004-02 another company's member and a bad id are not found`() {
        val org = Org()
        val id = org.member()
        Org().reader.get("$base/members/$id").code(404, "RESOURCE_NOT_FOUND")
        org.reader.get("$base/members/not-an-id").code(404, "RESOURCE_NOT_FOUND")
    }

    // UC-ASO-005

    @Test
    fun `TC-ASO-005-01 members are numbered ASO-YYYY-NNNNNN from the year counter`() {
        val org = Org()
        org.member()
        val second =
            org.operator
                .post("$base/members", """{"employerCode":"E-77","name":"Asociado demo","status":"POR_CONFIRMAR"}""", key())
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals("ASO-$NUM_YEAR-000002", second.read<String>("$.number"))
        assertEquals("POR_CONFIRMAR", second.read<String>("$.status"))
        assertEquals(1, auditEvents(org.tenant, "association_member.create").count { it.after!!.contains("ASO-$NUM_YEAR-000002") })
        assertEquals(
            1,
            Org().let {
                it.member()
                it.query("SELECT 1 FROM association_member").size
            },
        )
    }

    @Test
    fun `TC-ASO-005-02 the employer code and the legacy code are unique`() {
        val org = Org()
        org.operator
            .post(
                "$base/members",
                """{"employerCode":"E-1","legacyCode":"L-1","name":"Asociado demo"}""",
                key(),
            ).andExpect(status().isCreated)
        org.operator
            .post("$base/members", """{"employerCode":"E-1","name":"Asociado demo B"}""", key())
            .code(409, "ASO_EMPLOYER_CODE_DUPLICATE")
            .andExpect(jsonPath("$.params.field").value("employerCode"))
        org.operator
            .post("$base/members", """{"employerCode":"E-2","legacyCode":"L-1","name":"Asociado demo B"}""", key())
            .code(409, "ASO_EMPLOYER_CODE_DUPLICATE")
            .andExpect(jsonPath("$.params.field").value("legacyCode"))
    }

    @Test
    fun `TC-ASO-005-03 the status and the dates agree`() {
        val org = Org()

        var n = 100

        fun create(fields: String) =
            org.operator.post("$base/members", """{"employerCode":"E-${n++}","name":"Asociado demo",$fields}""", key())

        create(
            """"status":"ACTIVO"""",
        ).code(422, "ASO_MEMBER_DATES_INVALID").andExpect(jsonPath("$.params.rule").value("AFFILIATION_REQUIRED"))
        create(""""status":"ACTIVO","hiredOn":"2021-01-01","affiliatedOn":"2020-01-01"""").code(422, "ASO_MEMBER_DATES_INVALID")
        create(""""status":"ACTIVO","affiliatedOn":"${today.plusDays(1)}"""").code(422, "ASO_MEMBER_DATES_INVALID")
        create(""""status":"INACTIVO","affiliatedOn":"2020-01-01"""").andExpect(jsonPath("$.params.rule").value("LEAVING_REQUIRED"))
        create(""""status":"POR_CONFIRMAR","leftOn":"2021-01-01"""").andExpect(jsonPath("$.params.rule").value("LEAVING_ONLY_INACTIVE"))
        create(""""status":"ACTIVO","hiredOn":"2019-01-01","affiliatedOn":"2020-01-01"""").andExpect(status().isCreated)
    }

    @Test
    fun `TC-ASO-005-04 the body is validated`() {
        val org = Org()
        org.operator
            .post("$base/members", """{"name":"Asociado demo","bankCode":"BI"}""", key())
            .code(400, "VALIDATION_FAILED")
        org.operator.post("$base/members", """{"employerCode":"","name":""}""", key()).code(400, "VALIDATION_FAILED")
        org.reader.post("$base/members", """{"employerCode":"E-1","name":"Asociado demo"}""", key()).code(403, "AUTH_FORBIDDEN")
    }

    // UC-ASO-006

    @Test
    fun `TC-ASO-006-01 a member changes under If-Match`() {
        val org = Org()
        val id = org.member()
        val answer =
            org.operator
                .patch(
                    "$base/members/$id",
                    """{"position":"Analista","area":null,"affiliatedOn":"2020-03-01","status":"ACTIVO"}""",
                    "\"1\"",
                ).andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("Analista", answer.read<String>("$.position"))
        assertEquals("ACTIVO", answer.read<String>("$.status"))
        org.operator.patch("$base/members/$id", """{"position":"Analista"}""", "\"2\"").andExpect(header().string("ETag", "\"2\""))
        org.operator.patch("$base/members/$id", """{"position":"Jefe"}""", "\"1\"").code(412, "VERSION_CONFLICT")
        assertEquals(1, auditEvents(org.tenant, "association_member.update").size)
    }

    @Test
    fun `TC-ASO-006-02 leaving suspends the instruction from the leaving month`() {
        val org = Org()
        val id = org.active()
        org.instruction(id, "2026-01").andExpect(status().isCreated)
        org.operator
            .patch("$base/members/$id", """{"status":"INACTIVO","leftOn":"2026-04-10"}""", org.etag(id))
            .andExpect(status().isOk)
            .andExpect(
                jsonPath("$.instruction.state").value("SUSPENDIDA"),
            ).andExpect(jsonPath("$.instruction.effectiveMonth").value("2026-04"))
        assertEquals(2, org.query("SELECT 1 FROM association_payroll_instruction").size)
        org.instruction(id, "2026-05").code(422, "ASO_MEMBER_NOT_ACTIVE")
    }

    @Test
    fun `TC-ASO-006-03 refusals`() {
        val org = Org()
        val id = org.member()
        val other = org.member(fields = """"legacyCode":"L-9"""")
        org.operator.patch("$base/members/$id", """{"status":"ACTIVO"}""", "\"1\"").code(422, "ASO_MEMBER_DATES_INVALID")
        org.operator.patch("$base/members/$id", """{"legacyCode":"L-9"}""", "\"1\"").code(409, "ASO_EMPLOYER_CODE_DUPLICATE")
        org.operator.patch("$base/members/$id", """{"name":null}""", "\"1\"").code(400, "VALIDATION_FAILED")
        org.operator.patch("$base/members/${UUID.randomUUID()}", """{"area":"X"}""", "\"1\"").code(404, "RESOURCE_NOT_FOUND")
        org.operator.patch("$base/members/$other", """{"area":"X"}""", null).code(428, "VERSION_REQUIRED")
        org.reader.patch("$base/members/$id", """{"area":"X"}""", "\"1\"").code(403, "AUTH_FORBIDDEN")
    }

    // UC-ASO-007

    @Test
    fun `TC-ASO-007-01 the bank details are set, changed and cleared`() {
        val org = Org()
        val id = org.member()
        val set = org.bank(id).andExpect(status().isOk)
        assertEquals("Banco Industrial", set.read<String>("$.bank.bankName"))
        assertNotNull(set.read<String>("$.bank.setBy"))
        org.operator
            .put("$base/members/$id/bank", """{"bankCode":null,"bankAccountType":null,"bankAccountNumber":null}""", org.etag(id))
            .andExpect(jsonPath("$.bank").doesNotExist())
        assertEquals(2, auditEvents(org.tenant, "association_member.bank_set").size)
    }

    @Test
    fun `TC-ASO-007-02 the details are whole, from the list of banks, a number of digits`() {
        val org = Org()
        val id = org.member()
        org.operator
            .put("$base/members/$id/bank", """{"bankCode":"BI"}""", org.etag(id))
            .code(400, "VALIDATION_FAILED")
            .also { assertEquals(listOf("bankAccountNumber", "bankAccountType"), it.read<List<String>>("$.fieldErrors[*].field").sorted()) }
        org.operator
            .put(
                "$base/members/$id/bank",
                """{"bankCode":"NOPE","bankAccountType":"MONETARIA","bankAccountNumber":"123456"}""",
                org.etag(id),
            ).code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        org.bank(id, number = "12345").code(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        org.bank(id, number = "12-3456 7890").andExpect(status().isOk)
        org.reader
            .put(
                "$base/members/$id/bank",
                """{"bankCode":"BI","bankAccountType":"AHORRO","bankAccountNumber":"1234"}""",
                org.etag(id),
            ).code(403, "AUTH_FORBIDDEN")
    }

    // UC-ASO-008

    @Test
    fun `TC-ASO-008-01 another person verifies the bank details`() {
        val org = Org()
        val id = org.active()
        org.bank(id)
        val verified = org.verifier.post("$base/members/$id/bank/verify", null, mapOf("If-Match" to org.etag(id))).andExpect(status().isOk)
        assertTrue(verified.read<Boolean>("$.bank.verified"))
        assertNotNull(verified.read<String>("$.bank.verifiedBy"))
        assertEquals(1, auditEvents(org.tenant, "association_member.bank_verify").size)
    }

    @Test
    fun `TC-ASO-008-02 not by whoever set the details, and a change clears the verification`() {
        val org = Org()
        val id = org.active()
        val both = signedIn(org.tenant, READ, UPDATE, VERIFY)
        both.put(
            "$base/members/$id/bank",
            """{"bankCode":"BI","bankAccountType":"MONETARIA","bankAccountNumber":"0001234567"}""",
            org.etag(id),
        )
        both
            .post("$base/members/$id/bank/verify", null, mapOf("If-Match" to org.etag(id)))
            .code(422, "ASO_BANK_VERIFIER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.reason").value("setBy"))
        org.verifier.post("$base/members/$id/bank/verify", null, mapOf("If-Match" to org.etag(id))).andExpect(status().isOk)
        org.bank(id, number = "0009999999").andExpect(jsonPath("$.bank.verified").value(false))
    }

    @Test
    fun `TC-ASO-008-03 refused in its states`() {
        val org = Org()
        val none = org.active()
        val verify = { id: String, by: TestClient -> by.post("$base/members/$id/bank/verify", null, mapOf("If-Match" to org.etag(id))) }
        verify(none, org.verifier).code(422, "ASO_BANK_MISSING")
        val id = org.active()
        org.bank(id)
        verify(id, org.verifier).andExpect(status().isOk)
        verify(id, org.verifier).code(409, "ASO_BANK_ALREADY_VERIFIED")
        verify(id, org.operator).code(403, "AUTH_FORBIDDEN")
        org.verifier.post("$base/members/$id/bank/verify", null, mapOf("If-Match" to "\"99\"")).code(412, "VERSION_CONFLICT")
    }

    @Test
    fun `TC-ASO-008-06 the database does not take a verifier for another person when nobody is recorded as having set the details`() {
        val org = Org()
        val id = org.active()
        val other = UUID.randomUUID()
        // With the guard off the details are written with no `bank_set_by`; the guard, back on, refuses the verification all the same.
        val noSetter =
            arrayOf(
                "ALTER TABLE association_member DISABLE TRIGGER association_member_guard_tg",
                "UPDATE association_member SET bank_code = 'BI', bank_name = 'Banco Industrial', bank_account_type = 'MONETARIA', " +
                    "bank_account_number = '0001234567' WHERE id = '$id'",
                "ALTER TABLE association_member ENABLE TRIGGER association_member_guard_tg",
            )
        val verify = "UPDATE association_member SET bank_verified_by = '$other', bank_verified_at = now() WHERE id = '$id'"
        assertTrue(TestTenants.ownerAttempt(org.tenant, *noSetter, verify)!!.contains("another person than whoever set them"))
    }

    @Test
    fun `TC-ASO-008-04 the database keeps BR-ASO-004 (association_member_guard)`() {
        val org = Org()
        val id = org.active()
        val person = UUID.randomUUID()
        val other = UUID.randomUUID()
        val set =
            "UPDATE association_member SET bank_code = 'BI', bank_name = 'Banco Industrial', bank_account_type = 'MONETARIA', " +
                "bank_account_number = '0001234567', updated_by = '$person' WHERE id = '$id'"
        assertNull(TestTenants.ownerAttempt(org.tenant, set))
        assertTrue(
            TestTenants
                .ownerAttempt(
                    org.tenant,
                    set,
                    "UPDATE association_member SET bank_verified_by = '$person', bank_verified_at = now() WHERE id = '$id'",
                )!!
                .contains("another person"),
        )
        assertNull(
            TestTenants.ownerAttempt(
                org.tenant,
                set,
                "UPDATE association_member SET bank_verified_by = '$other', bank_verified_at = now() WHERE id = '$id'",
            ),
        )
        assertTrue(
            TestTenants
                .ownerAttempt(
                    org.tenant,
                    set,
                    "UPDATE association_member SET bank_account_number = '0009999999', bank_verified_by = '$other', bank_verified_at = now() WHERE id = '$id'",
                )!!
                .contains("cannot change and be verified"),
        )
        assertTrue(
            TestTenants
                .ownerAttempt(
                    org.tenant,
                    "UPDATE association_member SET status = 'INACTIVO' WHERE id = '$id'",
                )!!
                .contains("leaving date"),
        )
        assertTrue(
            TestTenants
                .ownerAttempt(
                    org.tenant,
                    "UPDATE association_member SET left_on = '2021-01-01' WHERE id = '$id'",
                )!!
                .contains("only on an INACTIVO"),
        )
        assertTrue(
            TestTenants
                .ownerAttempt(
                    org.tenant,
                    "UPDATE association_member SET bank_code = 'BI' WHERE id = '$id'",
                )!!
                .contains("association_member_bank_whole_ck"),
        )
    }

    // UC-ASO-009

    @Test
    fun `TC-ASO-009-01 an enabled instruction and its projection`() {
        val org = Org()
        val id = org.active()
        val created =
            org
                .instruction(
                    id,
                    "2026-03",
                    """"state":"HABILITADA","baseSalary":1000050,"ordinaryBps":500,"extraMode":"PORCENTAJE","extraBps":1000,"otherAmount":2500,"otherLabel":"Seguro"""",
                ).andExpect(status().isCreated)
        assertEquals(50003, created.read<Int>("$.ordinary"))
        assertEquals(100005, created.read<Int>("$.extraordinary"))
        assertEquals(30002, created.read<Int>("$.employerContribution"))
        assertEquals(50003 + 100005 + 2500, created.read<Int>("$.deduction"))
        org
            .instruction(
                id,
                "2026-04",
                """"state":"HABILITADA","baseSalary":500000,"ordinaryBps":300,"extraMode":"MONTO_FIJO","extraAmount":10000""",
            ).andExpect(jsonPath("$.deduction").value(15000 + 10000))
        assertEquals("2026-04", org.reader.get("$base/members/$id").read<String>("$.instruction.effectiveMonth"))
        assertEquals(2, auditEvents(org.tenant, "association_instruction.create").size)
    }

    @Test
    fun `TC-ASO-009-02 the limits of an instruction`() {
        val org = Org()
        val id = org.active()

        fun limit(
            fields: String,
            expected: String,
        ) = org.instruction(id, fields = fields).code(422, "ASO_INSTRUCTION_LIMITS").andExpect(jsonPath("$.params.limit").value(expected))
        limit(""""state":"HABILITADA","baseSalary":1000000,"ordinaryBps":299""", "ORDINARY_MIN")
        limit(""""state":"HABILITADA","baseSalary":1000000,"ordinaryBps":300,"extraMode":"PORCENTAJE","extraBps":2701""", "EXTRA_CAP")
        limit(""""state":"HABILITADA","baseSalary":1000000,"ordinaryBps":300,"extraMode":"MONTO_FIJO","extraAmount":270001""", "EXTRA_CAP")
        limit(""""state":"HABILITADA","baseSalary":1000000,"ordinaryBps":300,"otherAmount":100""", "OTHER_LABEL")
        limit(""""state":"HABILITADA","baseSalary":1000000,"ordinaryBps":10000,"otherAmount":1,"otherLabel":"X"""", "TOTAL_OVER_SALARY")
        org.instruction(id, fields = """"state":"HABILITADA","baseSalary":0,"ordinaryBps":500""").code(400, "VALIDATION_FAILED")
        org
            .instruction(
                id,
                fields = """"state":"HABILITADA","baseSalary":1000000,"ordinaryBps":300,"extraMode":"MONTO_FIJO","otherAmount":0""",
            ).code(400, "VALIDATION_FAILED")
        org
            .instruction(
                id,
                fields = """"state":"HABILITADA","baseSalary":1000000,"ordinaryBps":300,"extraMode":"MONTO_FIJO","extraAmount":270000""",
            ).andExpect(status().isCreated)
    }

    @Test
    fun `TC-ASO-009-03 a month never before the last one, an active member, a month from the affiliation`() {
        val org = Org()
        val id = org.active()
        org.instruction(id, "2026-05").andExpect(status().isCreated)
        org.instruction(id, "2026-04").code(422, "ASO_INSTRUCTION_MONTH_BACKWARDS").andExpect(jsonPath("$.params.last").value("2026-05"))
        org.instruction(id, "2026-05").andExpect(status().isCreated)
        org.instruction(id, "2020-01").code(422, "ASO_MEMBER_DATES_INVALID")
        val pending = org.member()
        org.instruction(pending).code(422, "ASO_MEMBER_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("POR_CONFIRMAR"))
        org.instruction(pending, fields = """"state":"PENDIENTE"""").andExpect(status().isCreated)
        org.instruction(id, "2026-5").code(400, "VALIDATION_FAILED")
        org.reader
            .post(
                "$base/members/$id/instructions",
                """{"effectiveMonth":"2026-06","state":"PENDIENTE"}""",
                key(),
            ).code(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-ASO-009-04 the database keeps BR-ASO-005 (association_instruction_guard)`() {
        val org = Org()
        val id = org.active()
        val insert =
            { month: String, state: String, salary: Int, bps: Int ->
                "INSERT INTO association_payroll_instruction (tenant_id, member_id, effective_month, state, base_salary, ordinary_bps) " +
                    "VALUES ('${org.tenant}', '$id', '$month', '$state', $salary, $bps)"
            }
        assertNull(TestTenants.ownerAttempt(org.tenant, insert("2026-05", "HABILITADA", 1000, 300)))
        assertTrue(
            TestTenants
                .ownerAttempt(
                    org.tenant,
                    insert("2026-05", "HABILITADA", 1000, 300),
                    insert("2026-04", "HABILITADA", 1000, 300),
                )!!
                .contains("before the last"),
        )
        assertTrue(
            TestTenants
                .ownerAttempt(
                    org.tenant,
                    insert("2026-05", "HABILITADA", 1000, 299),
                )!!
                .contains("association_instruction_enabled_ck"),
        )
        assertTrue(
            TestTenants.ownerAttempt(org.tenant, insert("2020-01", "HABILITADA", 1000, 300))!!.contains("an enabled instruction needs"),
        )
    }

    // UC-ASO-010

    @Test
    fun `TC-ASO-010-01 the history, the latest month first, with the projections`() {
        val org = Org()
        val id = org.active()
        org.instruction(id, "2026-01")
        org.instruction(id, "2026-03", """"state":"SUSPENDIDA"""")
        org.instruction(id, "2026-02", """"state":"PENDIENTE"""").code(422, "ASO_INSTRUCTION_MONTH_BACKWARDS")
        val history = org.reader.get("$base/members/$id/instructions").andExpect(status().isOk)
        assertEquals(listOf("2026-03", "2026-01"), history.read<List<String>>("$.items[*].effectiveMonth"))
        assertEquals(listOf(0, 50000), history.read<List<Int>>("$.items[*].ordinary"))
        org.reader.get("$base/members/${UUID.randomUUID()}/instructions").code(404, "RESOURCE_NOT_FOUND")
        Org().reader.get("$base/members/$id/instructions").code(404, "RESOURCE_NOT_FOUND")
    }

    // UC-ASO-011

    @Test
    fun `TC-ASO-011-01 the rates table at a date, with the history`() {
        val org = Org()
        org.exec(
            "INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason) VALUES (?, 'HASTA_100K', 1450, '2026-01-01', 'Base inicial', 'Base')",
            org.tenant,
        )
        org.exec(
            "INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason) VALUES (?, 'TRAMO_100K_101K', NULL, '2026-01-01', 'Base inicial', 'Base')",
            org.tenant,
        )
        val answer = org.reader.get("$base/rates", "date" to "2026-06-01").andExpect(status().isOk)
        assertEquals(1450, band(answer, "HASTA_100K")["rateBps"])
        assertEquals(true, band(answer, "HASTA_100K")["formalisable"])
        assertNull(band(answer, "TRAMO_100K_101K")["rateBps"])
        assertEquals(false, band(answer, "TRAMO_100K_101K")["formalisable"])
        assertEquals(5, answer.read<List<Any>>("$.bands").size)
        assertNull(band(org.reader.get("$base/rates", "date" to "2025-12-31"), "HASTA_100K")["rateBps"])
        assertEquals(2, answer.read<List<Any>>("$.history").size)
    }

    @Test
    fun `TC-ASO-011-02 a bad date and no permission`() {
        val org = Org()
        org.reader.get("$base/rates", "date" to "01/02/2026").code(400, "QUERY_PARAM_INVALID")
        signedIn(org.tenant, "account.read").get("$base/rates").code(403, "AUTH_FORBIDDEN")
    }

    // UC-ASO-012

    private fun rate(
        org: Org,
        band: String = "HASTA_100K",
        bps: Int,
        on: LocalDate = today,
        act: String = "Acta 1",
    ) = org.board.post(
        "$base/rates",
        """{"band":"$band","rateBps":$bps,"effectiveOn":"$on","actReference":"$act","reason":"Acuerdo de prueba"}""",
        key(),
    )

    @Test
    fun `TC-ASO-012-01 an agreement is recorded and becomes the rate in force`() {
        val org = Org()
        val first = rate(org, bps = 1450).andExpect(status().isCreated)
        assertNull(first.read<Int?>("$.previousBps"))
        val second = rate(org, bps = 1400, on = today.plusDays(10), act = "Acta 2").andExpect(status().isCreated)
        assertEquals(1450, second.read<Int>("$.previousBps"))
        assertEquals(1450, band(org.reader.get("$base/rates"), "HASTA_100K")["rateBps"])
        assertEquals(
            1400,
            band(org.reader.get("$base/rates", "date" to today.plusDays(10).toString()), "HASTA_100K")["rateBps"],
        )
        assertEquals(2, auditEvents(org.tenant, "association_rate.create").size)
    }

    @Test
    fun `TC-ASO-012-02 an unchanged rate, a later agreement, a repeated one, a past date, an unknown band`() {
        val org = Org()
        rate(org, bps = 1450).andExpect(status().isCreated)
        rate(org, bps = 1450, act = "Acta 2").code(422, "ASO_RATE_UNCHANGED").andExpect(jsonPath("$.params.rateBps").value(1450))
        rate(org, bps = 1400, on = today.plusDays(30), act = "Acta 3").andExpect(status().isCreated)
        rate(org, bps = 1300, on = today.plusDays(5), act = "Acta 4").code(409, "ASO_RATE_LATER_AGREEMENT")
        rate(org, bps = 1500, on = today.plusDays(30), act = "Acta 3").code(409, "ASO_RATE_AGREEMENT_DUPLICATE")
        rate(org, bps = 1300, on = today.minusDays(1), act = "Acta 5").code(400, "VALIDATION_FAILED")
        rate(org, band = "NOPE", bps = 1300, act = "Acta 6").code(400, "VALIDATION_FAILED")
        org.board
            .post(
                "$base/rates",
                """{"band":"VEHICULO","rateBps":0,"effectiveOn":"$today","actReference":"A","reason":"R"}""",
                key(),
            ).code(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-ASO-012-03 only the Board records an agreement, and the database refuses an earlier one`() {
        val org = Org()
        org.operator
            .post(
                "$base/rates",
                """{"band":"VEHICULO","rateBps":900,"effectiveOn":"$today","actReference":"A","reason":"R"}""",
                key(),
            ).code(403, "AUTH_FORBIDDEN")
        val insert = { on: String, act: String ->
            "INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason) VALUES ('${org.tenant}', 'VEHICULO', 900, '$on', '$act', 'R')"
        }
        assertTrue(TestTenants.ownerAttempt(org.tenant, insert("2027-02-01", "A"), insert("2027-01-01", "B"))!!.contains("later agreement"))
    }

    // UC-ASO-013

    @Test
    fun `TC-ASO-013-01 the matrix lists the officers of each seat`() {
        val org = Org()
        val president = signedIn(org.tenant, READ, "association_release.sign_presidency")
        signedIn(org.tenant, READ, "association_credit.approve", "association_credit.approve_unlimited")
        val answer =
            org.reader
                .get("$base/matrix")
                .andExpect(status().isOk)
                .andExpect(header().exists("ETag"))
        val officers = { name: String -> seat(answer, name)["officers"] as List<*> }
        assertEquals(1, officers("PRESIDENCIA").size)
        assertEquals(president.get("/api/v1/me").read<String>("$.user.id"), (officers("PRESIDENCIA").single() as Map<*, *>)["userId"])
        assertEquals(0, officers("TESORERIA").size)
        assertEquals(1, officers("JUNTA").size)
        assertEquals(1, officers("GERENCIA").size)
        assertEquals("association_credit.approve", answer.read<String>("$.routing.upToLimit"))
        assertEquals(0, answer.read<Int>("$.limit.amount"))
    }

    @Test
    fun `TC-ASO-013-02 the matrix needs the permission and an association`() {
        signedIn(Org().tenant, "account.read").get("$base/matrix").code(403, "AUTH_FORBIDDEN")
    }

    // UC-ASO-014

    @Test
    fun `TC-ASO-014-01 the limit changes with its act reference and is flagged in the log`() {
        val org = Org()
        val answer =
            org.board
                .put("$base/matrix/limit", """{"approvalLimit":5000000,"actReference":"Acta 12"}""", org.version("$base/matrix"))
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals(5_000_000, answer.read<Int>("$.limit.amount"))
        assertEquals("Acta 12", answer.read<String>("$.limit.reference"))
        assertEquals(true, org.query("SELECT flag FROM association_log WHERE event = 'association_settings.limit'").single()["flag"])
        assertEquals(1, auditEvents(org.tenant, "association_settings.limit").size)
        assertEquals(5_000_000, org.reader.get("$base/settings").read<Int>("$.approvalLimit"))
    }

    @Test
    fun `TC-ASO-014-02 refusals`() {
        val org = Org()
        val version = org.version("$base/matrix")
        org.board.put("$base/matrix/limit", """{"approvalLimit":-1,"actReference":"A"}""", version).code(400, "VALIDATION_FAILED")
        org.board.put("$base/matrix/limit", """{"approvalLimit":100}""", version).code(400, "VALIDATION_FAILED")
        org.board.put("$base/matrix/limit", """{"approvalLimit":100,"actReference":"A"}""", "\"9\"").code(412, "VERSION_CONFLICT")
        org.operator.put("$base/matrix/limit", """{"approvalLimit":100,"actReference":"A"}""", version).code(403, "AUTH_FORBIDDEN")
        org.board.put("$base/matrix/limit", """{"approvalLimit":0,"actReference":"A"}""", version).andExpect(status().isOk)
    }

    private companion object {
        const val READ = "association_member.read"
        const val CREATE = "association_member.create"
        const val UPDATE = "association_member.update"
        const val VERIFY = "association_member.verify"
        const val BANK_READ = "association_member.bank_read"
        const val POLICY = "association_policy.update"
        const val SETTINGS = "association_settings.update"
    }
}
