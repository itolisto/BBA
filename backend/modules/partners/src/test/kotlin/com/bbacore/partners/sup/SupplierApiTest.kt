package com.bbacore.partners.sup

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.PendingCount
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.pending
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-SUP-001..009: suppliers and their approval (ADR-0017, BR-SUP, BR-APR-002). */
class SupplierApiTest : AbstractApiTest() {
    @Autowired private lateinit var approvals: Approvals

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private val path = "/api/v1/suppliers"
    private val year get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala"))).year

    /** A company with its four people: the assistant requests, the reviewer validates, the manager approves and stops. */
    private inner class Company(
        val tenant: UUID = TestTenants.create(),
    ) {
        val assistant = signedIn(tenant, READ, CREATE, UPDATE)
        val reviewer = signedIn(tenant, READ, REVIEW)
        val manager = signedIn(tenant, READ, APPROVE, BLOCK)
        val admin = signedIn(tenant, READ, CREATE, UPDATE, REVIEW, APPROVE, BLOCK)

        fun idOf(client: TestClient): String = client.get("/api/v1/me").read("$.user.id")

        /** A supplier requested by [by] with [fields] over a qualified body; returns its id. */
        fun request(
            fields: String = "",
            by: TestClient = assistant,
            nit: String = nextNit(),
            name: String = "Proveedor $nit, S.A.",
        ): String = create(by, body(nit, fields, name)).andExpect(status().isCreated).read("$.id")

        fun version(id: String): String = assistant.get("$path/$id").read<Int>("$.version").toString()

        fun validate(
            id: String,
            by: TestClient = reviewer,
        ): ResultActions = by.post("$path/$id/validate", null, ifMatch(version(id)))

        fun approve(
            id: String,
            by: TestClient = manager,
        ): ResultActions = by.post("$path/$id/approve", null, ifMatch(version(id)))

        /** A supplier taken to ACTIVO by three people. */
        fun active(fields: String = ""): String {
            val id = request(fields)
            validate(id).andExpect(status().isOk)
            approve(id).andExpect(status().isOk)
            return id
        }
    }

    private var nits = 4_000_000L

    private fun nextNit(): String = "${nits++}1"

    /**
     * A body that passes BR-SUP-006: every mark, payment by cheque (no bank check), inventory purchases (no debit account); the two
     * regimes, required since slice T-SUP, unless [fields] sends them.
     */
    private fun body(
        nit: String,
        fields: String = "",
        name: String = "Proveedor $nit, S.A.",
    ): String =
        """{"legalName":"$name","nit":"$nit","fiscalVerified":true,"legalDocsReviewed":true,"dueDiligenceDone":true,""" +
            """"conflictOfInterestReviewed":true,"paymentMethod":"CHEQUE"""" + regimes(fields) +
            (if (fields.isEmpty()) "" else ",$fields") + "}"

    /** The regimes a request needs since slice T-SUP (BR-SUP-008 as revised), unless [fields] sends one. */
    private fun regimes(fields: String): String =
        if ("\"isrRegime\"" in fields || "\"vatRegime\"" in fields) "" else ""","isrRegime":"UTILIDADES","vatRegime":"GENERAL_12""""

    /** A supplier from abroad that passes BR-SUP-006 (slice T-SUP, BR-SUP-022). */
    private fun foreignBody(
        foreignTaxId: String,
        fields: String = "",
        country: String = "US",
    ): String =
        """{"origin":"EXTERIOR","country":"$country","foreignTaxId":"$foreignTaxId","legalName":"Supplier $foreignTaxId Inc.",""" +
            """"isrRegime":"NO_RESIDENTE","vatRegime":"NO_APLICA","fiscalVerified":true,"legalDocsReviewed":true,""" +
            """"dueDiligenceDone":true,"conflictOfInterestReviewed":true,"paymentMethod":"CHEQUE"""" +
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

    private fun ResultActions.fieldCodes(): List<String> = JsonPath.read<List<String>>(body(), "$.fieldErrors[*].code")

    private fun ResultActions.fieldNames(): List<String> = JsonPath.read<List<String>>(body(), "$.fieldErrors[*].field")

    private fun ResultActions.errors(): Set<Pair<String, String>> = fieldNames().zip(fieldCodes()).toSet()

    /** The SQLState of a statement run as the owner with [tenant] bound, or null when it succeeds. */
    private fun owner(
        tenant: UUID,
        sql: String,
    ): String? =
        runCatching { TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) } }
            .exceptionOrNull()
            ?.let { (it as SQLException).sqlState }

    /** The V41 chart in [tenant] with [roles] naming accounts by code, as the owner role; the ids by code. */
    private fun chartWithRoles(
        tenant: UUID,
        vararg roles: Pair<String, String>,
    ): Map<String, UUID> {
        val chart = LedgerSeed.chart(tenant)
        roles.forEach { (role, code) -> role(tenant, chart, role, code) }
        return chart
    }

    /** [role] names the account [code] of [chart] in [tenant], as the owner role. */
    private fun role(
        tenant: UUID,
        chart: Map<String, UUID>,
        role: String,
        code: String,
    ) = TestTenants.asOwner(tenant) {
        it.createStatement().executeUpdate(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')",
        )
    }

    private fun roundId(
        tenant: UUID,
        supplier: String,
    ): UUID =
        TestTenants
            .query(
                tenant,
                "SELECT current_round_id FROM supplier WHERE id = ?",
                UUID.fromString(supplier),
            ).single()["current_round_id"] as UUID

    // UC-SUP-001

    @Test
    fun `TC-SUP-001-02 body, default order and total, TC-SUP-001-03 sort by name and an invalid sort`() {
        val c = Company()
        val first = c.request(nit = "20000001", name = "Zeta, S.A.")
        val second = c.request(nit = "20000002", name = "Alfa, S.A.")
        val third = c.request(nit = "20000003", name = "Alfa, S.A.")
        val list = c.assistant.get(path).andExpect(status().isOk)
        assertEquals(listOf("PRV-$year-000001", "PRV-$year-000002", "PRV-$year-000003"), list.read<List<String>>("$.items[*].code"))
        assertEquals(3, list.read<Int>("$.page.total"))
        assertEquals(false, list.read<Boolean>("$.page.hasNext"))
        val item = JsonPath.read<Map<String, Any?>>(list.body(), "$.items[0]")
        listOf("legalName", "nit", "status", "round", "creditLimit", "creditDays", "bankAccountType", "version", "createdAt").forEach {
            assertTrue(it in item, "field $it")
        }
        assertTrue("debitAccount" in item && item["debitAccount"] == null, "a null field is sent as null")
        assertNull(item["rounds"], "rounds only in UC-SUP-002")
        assertEquals(listOf(second, third, first), c.assistant.get(path, "sort" to "legalName").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(first, second, third), c.assistant.get(path, "sort" to "-legalName").read<List<String>>("$.items[*].id"))
        c.assistant.get(path, "sort" to "nit").expectError(400, "SORT_FIELD_INVALID")
    }

    @Test
    fun `TC-SUP-001-04 search and status, TC-SUP-001-05 invalid parameters, TC-SUP-001-06 no permission`() {
        val c = Company()
        c.request(nit = "1234567-K", name = "Distribuidora La Económica, S.A.")
        val active = c.active()
        val stopped = c.active()
        c.manager
            .post("$path/$stopped/deactivate", """{"status":"BLOQUEADO","reason":"Revisión"}""", ifMatch(c.version(stopped)))
            .andExpect(status().isOk)
        assertEquals(
            1,
            c.assistant
                .get(path, "q" to "ECONOMICA")
                .read<List<String>>("$.items[*].id")
                .size,
        )
        assertEquals(
            1,
            c.assistant
                .get(path, "q" to "1234567k")
                .read<List<String>>("$.items[*].id")
                .size,
        )
        assertEquals(
            listOf(stopped),
            c.assistant.get(path, "status" to "INACTIVO", "status" to "BLOQUEADO").read<List<String>>("$.items[*].id"),
        )
        val one = c.assistant.get(path, "status" to "ACTIVO", "size" to "1")
        assertEquals(listOf(active), one.read<List<String>>("$.items[*].id"))
        assertEquals(1, one.read<Int>("$.page.total"))
        assertEquals(3, c.assistant.get(path, "size" to "1").read<Int>("$.page.total"))

        c.assistant
            .get(
                path,
                "status" to "BAJA",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("status"))
        c.assistant.get(path, "q" to "x".repeat(51)).expectError(400, "QUERY_PARAM_INVALID")
        c.assistant.get(path, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        c.assistant.get(path, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
        signedIn(
            c.tenant,
            "account.read",
        ).get(path).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(READ))
    }

    @Test
    fun `TC-SUP-001-07 tenant isolation, TC-SUP-002-03 not found`() {
        val a = Company()
        val b = Company()
        val ofA = a.request()
        b.request()
        val list = b.assistant.get(path)
        assertTrue(ofA !in list.read<List<String>>("$.items[*].id"))
        assertEquals(1, list.read<Int>("$.page.total"))
        b.assistant.get("$path/$ofA").expectError(404, "RESOURCE_NOT_FOUND")
        b.assistant.get("$path/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        b.assistant.get("$path/abc").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-SUP-001-20 the round's people are named and the wait is dated (BR-AUD-005, UX-6)`() {
        val c = Company()
        val waiting = c.request()
        val validated = c.request()
        c.validate(validated).andExpect(status().isOk)
        val decided = c.active()
        val list = c.reviewer.get(path).andExpect(status().isOk)
        val items = list.read<List<Map<String, Any?>>>("$.items").associateBy { it["id"] as String }
        val assistant = c.idOf(c.assistant)

        @Suppress("UNCHECKED_CAST")
        fun round(id: String) = items.getValue(id)["round"] as Map<String, Any?>

        @Suppress("UNCHECKED_CAST")
        fun person(
            id: String,
            field: String,
        ) = round(id)[field] as Map<String, Any?>?
        assertEquals(assistant, person(waiting, "submittedBy")?.get("id"))
        assertNotNull(person(waiting, "submittedBy")?.get("name"), "the name comes with the id")
        assertNull(person(waiting, "validatedBy"), "nobody validated it yet")
        assertEquals(c.idOf(c.reviewer), person(validated, "validatedBy")?.get("id"))
        assertNotNull(person(validated, "validatedBy")?.get("name"))
        assertNotNull(round(waiting)["submittedAt"])
        assertNotNull(items.getValue(waiting)["waitingSince"], "an open round is waiting since its submission")
        assertEquals(round(waiting)["submittedAt"], items.getValue(waiting)["waitingSince"])
        assertNull(items.getValue(decided)["waitingSince"], "an approved supplier waits for nobody")
    }

    @Test
    fun `TC-SUP-001-12 the origin filter and a foreign tax id searched`() {
        val c = Company()
        val local = c.request()
        val foreign = create(c.assistant, foreignBody("AB123")).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(listOf(foreign), c.assistant.get(path, "origin" to "EXTERIOR").read<List<String>>("$.items[*].id"))
        val locals = c.assistant.get(path, "origin" to "LOCAL")
        assertEquals(listOf(local), locals.read<List<String>>("$.items[*].id"))
        assertEquals(1, locals.read<Int>("$.page.total"))
        assertEquals(listOf(foreign), c.assistant.get(path, "q" to "ab-123").read<List<String>>("$.items[*].id"))
        c.assistant
            .get(path, "origin" to "X")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("origin"))
        c.assistant.get(path, "origin" to "LOCAL", "origin" to "EXTERIOR").expectError(400, "QUERY_PARAM_INVALID")
    }

    // UC-SUP-002

    @Test
    fun `TC-SUP-002-02 body with rounds, TC-SUP-002-04 no permission`() {
        val c = Company()
        val id = c.active()
        c.assistant.patch("$path/$id", """{"creditDays":45}""", "\"${c.version(id)}\"").andExpect(status().isOk)
        val answer =
            c.reviewer
                .get("$path/$id")
                .andExpect(status().isOk)
                .andExpect(header().exists("ETag"))
        assertEquals(listOf(2, 1), answer.read<List<Int>>("$.rounds[*].number"))
        assertEquals(listOf("OPEN", "APPROVED"), answer.read<List<String>>("$.rounds[*].status"))
        assertEquals(listOf("SUBMIT"), answer.read<List<String>>("$.rounds[0].steps[*].kind"))
        assertEquals(listOf("SUBMIT", "VALIDATE", "APPROVE"), answer.read<List<String>>("$.rounds[1].steps[*].kind"))
        assertTrue(answer.read<List<String?>>("$.rounds[1].steps[*].actor.name").all { it != null })
        assertEquals(2, answer.read<Int>("$.round.number"))
        signedIn(c.tenant, "account.read").get("$path/$id").expectError(403, "AUTH_FORBIDDEN")
    }

    // UC-SUP-003

    @Test
    fun `TC-SUP-003-02 created with defaults, TC-SUP-003-03 audit event`() {
        val c = Company()
        val caller = c.idOf(c.assistant)
        val answer =
            create(
                c.assistant,
                """{"legalName":"Distribuidora La Económica, S.A.","nit":"4587123-6","bankAccountNumber":"000-1",""" +
                    """"isrRegime":"UTILIDADES","vatRegime":"GENERAL_12"}""",
            ).andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.code").value("PRV-$year-000001"))
                .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
                .andExpect(jsonPath("$.nit").value("45871236"))
                .andExpect(jsonPath("$.origin").value("LOCAL"))
                .andExpect(jsonPath("$.country").value("GT"))
                .andExpect(jsonPath("$.foreignTaxId").value(null as Any?))
                .andExpect(jsonPath("$.creditDays").value(0))
                .andExpect(jsonPath("$.currency").value("GTQ"))
                .andExpect(jsonPath("$.paymentMethod").value("CHEQUE"))
                .andExpect(jsonPath("$.bankAccountType").value("MONETARIA"))
                .andExpect(jsonPath("$.isrRegime").value("UTILIDADES"))
                .andExpect(jsonPath("$.vatRegime").value("GENERAL_12"))
                .andExpect(jsonPath("$.isrWithholdingMode").value("NO_APLICA"))
                .andExpect(jsonPath("$.usualPurchaseType").value("INVENTARIO"))
                .andExpect(jsonPath("$.fiscalVerified").value(false))
                .andExpect(jsonPath("$.creditLimit").value(0))
                .andExpect(jsonPath("$.round.number").value(1))
                .andExpect(jsonPath("$.round.status").value("OPEN"))
                .andExpect(jsonPath("$.round.submittedBy.id").value(caller))
        val id = UUID.fromString(answer.read<String>("$.id"))
        val steps =
            TestTenants.query(
                c.tenant,
                "SELECT s.kind, s.actor_id FROM approval_step s JOIN approval_round r ON r.id = s.round_id WHERE r.subject_id = ?",
                id,
            )
        assertEquals(listOf("SUBMIT"), steps.map { it["kind"] })
        val event = auditEvents(c.tenant, "supplier.create").single()
        assertEquals(id, event.entityId)
        assertTrue(event.after!!.contains("PRV-$year-000001") && event.after!!.contains("45871236"), event.after)
    }

    @Test
    fun `TC-SUP-003-04 invalid body, TC-SUP-003-08 no permission`() {
        val c = Company()
        val refused =
            create(c.assistant, """{"nit":"12-AB","email":"x","creditDays":400,"currency":"EUR","status":"ACTIVO"}""")
                .expectError(400, "VALIDATION_FAILED")
        val errors = refused.fieldNames().zip(refused.fieldCodes()).toSet()
        listOf(
            "legalName" to "REQUIRED",
            "nit" to "INVALID_FORMAT",
            "email" to "INVALID_FORMAT",
            "creditDays" to "OUT_OF_RANGE",
            "currency" to "NOT_ALLOWED_VALUE",
            "status" to "UNKNOWN_FIELD",
            "isrRegime" to "REQUIRED",
            "vatRegime" to "REQUIRED",
        ).forEach { assertTrue(it in errors, "$it in $errors") }
        assertTrue("nit" to "REQUIRED" !in errors, "a NIT refused for its format is not also missing")
        assertEquals(0, TestTenants.query(c.tenant, "SELECT 1 FROM number_sequence WHERE type = 'PRV'").size, "no number taken")
        signedIn(c.tenant, READ)
            .post(path, body(nextNit()), mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(CREATE))
    }

    @Test
    fun `TC-SUP-003-05 NIT already used, also two at once`() {
        val c = Company()
        c.request(nit = "45871236")
        create(
            c.assistant,
            body("4587123-6"),
        ).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
        // Leading zeros are not part of the NIT (BR-SUP-007, the user 2026-11-24): the same NIT, and stored without them.
        create(c.assistant, body("0045871236"))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
        val zeros = c.request(nit = "00-1234567-k")
        c.assistant.get("$path/$zeros").andExpect(jsonPath("$.nit").value("1234567K"))
        create(c.assistant, body("1234567K")).expectError(400, "VALIDATION_FAILED")
        listOf("000", "0K", "05").forEach { nit ->
            create(c.assistant, body(nit))
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        }

        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val answers =
            try {
                listOf(c.assistant, signedIn(c.tenant, READ, CREATE))
                    .map { client ->
                        pool.submit<Int> {
                            start.await()
                            create(client, body("77777777")).andReturn().response.status
                        }
                    }.also { start.countDown() }
                    .map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }
        assertEquals(listOf(201, 400), answers.sorted())
        c.request().let { c.assistant.get("$path/$it").andExpect(jsonPath("$.code").value("PRV-$year-000004")) }
    }

    @Test
    fun `TC-SUP-003-06 accounts and cost centre`() {
        val c = Company()
        val chart = chartWithRoles(c.tenant, "SUPPLIERS" to "211010101")
        TestTenants.asOwner(
            c.tenant,
        ) { it.createStatement().executeUpdate("UPDATE account SET status = 'INACTIVE' WHERE code = '111010102'") }
        val center = TestDimensions.costCenter(c.tenant, "09", active = false)
        val refused =
            create(
                c.assistant,
                body(
                    nextNit(),
                    """"debitAccountId":"${chart.getValue("11101")}","vatCreditAccountId":"${chart.getValue("111010102")}",""" +
                        """"suggestedCostCenterId":"$center","paymentAccountId":"${UUID.randomUUID()}"""",
                ),
            ).expectError(400, "VALIDATION_FAILED")
        assertEquals(
            setOf(
                "debitAccountId" to "REFERENCE_NOT_ALLOWED",
                "vatCreditAccountId" to "REFERENCE_INACTIVE",
                "suggestedCostCenterId" to "REFERENCE_INACTIVE",
                "paymentAccountId" to "REFERENCE_NOT_FOUND",
            ),
            refused.fieldNames().zip(refused.fieldCodes()).toSet(),
        )
        val ok = c.request(fields = """"payablesAccountId":"${chart.getValue("211010101")}"""")
        c.assistant.get("$path/$ok").andExpect(jsonPath("$.payablesAccount.code").value("211010101"))
    }

    @Test
    fun `TC-SUP-003-07 idempotent replay`() {
        val c = Company()
        val key = UUID.randomUUID().toString()
        val json = body(nextNit())
        val first: String = create(c.assistant, json, key).andExpect(status().isCreated).read("$.id")
        val again: String = create(c.assistant, json, key).andExpect(status().isCreated).read("$.id")
        assertEquals(first, again)
        create(c.assistant, body(nextNit()), key).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, c.assistant.get(path).read<Int>("$.page.total"))
        c.assistant.post(path, body(nextNit())).expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-SUP-003-09 the database keeps the shape, TC-SUP-006-06 the database keeps ACTIVO behind approval`() {
        val c = Company()
        val id = c.request()
        val check = "23514"
        val where = "WHERE id = '$id'"
        assertEquals(
            check,
            owner(c.tenant, "UPDATE supplier SET status = 'ACTIVO', version = version + 1 $where"),
            "under review to ACTIVO",
        )
        assertEquals(check, owner(c.tenant, "UPDATE supplier SET code = 'PRV001', version = version + 1 $where"))
        assertEquals(check, owner(c.tenant, "UPDATE supplier SET nit = '12-3', version = version + 1 $where"))
        assertEquals(check, owner(c.tenant, "UPDATE supplier SET nit = '012345', version = version + 1 $where"), "a leading zero")
        assertEquals(
            check,
            owner(c.tenant, "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 $where"),
            "not validated",
        )
        c.validate(id).andExpect(status().isOk)
        assertEquals(check, owner(c.tenant, "UPDATE supplier SET status = 'ACTIVO', version = version + 1 $where"), "round still open")
        assertEquals(
            check,
            owner(c.tenant, "UPDATE supplier SET status = 'INACTIVO', stop_reason = 'x', stopped_at = now(), version = version + 1 $where"),
        )
        assertEquals(check, owner(c.tenant, "UPDATE supplier SET legal_name = 'x' $where"), "the version must go up")
        val stranger = UUID.randomUUID()
        assertEquals(
            check,
            owner(c.tenant, "UPDATE supplier SET legal_name = 'x', updated_by = '$stranger', version = version + 1 $where"),
            "a change during review by a person the round does not record",
        )
        assertTrue(owner(c.tenant, "DELETE FROM supplier $where") != null, "a supplier is never deleted")
        val round = roundId(c.tenant, id)
        assertEquals(
            check,
            owner(
                c.tenant,
                "INSERT INTO supplier (tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                    "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type) " +
                    "VALUES ('${c.tenant}', 'PRV-2026-000099', 'ACTIVO', " +
                    "'$round', 'x', '99', 'UTILIDADES', 'GENERAL_12', 'NO_APLICA', 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA')",
            ),
            "a new supplier is not ACTIVO, and the round is another's",
        )
    }

    @Test
    fun `TC-SUP-003-10 the payables account stands beside its role's, the IVA credit account is its role's`() {
        val c = Company()
        val chart = LedgerSeed.chart(c.tenant)

        fun ref(code: String) = chart.getValue(code)

        fun refused(
            field: String,
            code: String,
        ) = create(c.assistant, body(nextNit(), """"$field":"${ref(code)}"""")).expectError(400, "VALIDATION_FAILED").also {
            assertEquals(listOf(field to "REFERENCE_NOT_ALLOWED"), it.fieldNames().zip(it.fieldCodes()), "$field $code")
        }
        // No role set: nothing to be beside.
        refused("payablesAccountId", "211010101")
        refused("vatCreditAccountId", "112020101")
        role(c.tenant, chart, "SUPPLIERS", "211010101")
        role(c.tenant, chart, "VAT_CREDIT", "112020101")
        role(c.tenant, chart, "ISR_WITHHELD", "112020104")
        role(c.tenant, chart, "VAT_DEBIT", "211010103")
        // Outside the group; beside it but named by another role; the other role's group.
        refused("payablesAccountId", "612010109")
        refused("payablesAccountId", "211010103")
        refused("payablesAccountId", "112020105")
        refused("vatCreditAccountId", "112020104")
        refused("vatCreditAccountId", "211010104")
        // The IVA credit account is the role's account itself: one beside it is refused (narrowed by the user 2026-11-24).
        refused("vatCreditAccountId", "112020105")
        // The role's own account for each, and a payables account beside its role's.
        val ok =
            c.request(fields = """"payablesAccountId":"${ref("211010101")}","vatCreditAccountId":"${ref("112020101")}"""")
        c.assistant
            .get("$path/$ok")
            .andExpect(jsonPath("$.payablesAccount.code").value("211010101"))
            .andExpect(jsonPath("$.vatCreditAccount.code").value("112020101"))
        // A change (UC-SUP-004) is checked the same way, and nothing is saved.
        val version = c.version(ok)
        val changed =
            c.assistant
                .patch("$path/$ok", """{"payablesAccountId":"${ref("612010109")}"}""", "\"$version\"")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("payablesAccountId" to "REFERENCE_NOT_ALLOWED"), changed.fieldNames().zip(changed.fieldCodes()))
        assertEquals(version, c.version(ok))
        c.assistant
            .patch("$path/$ok", """{"payablesAccountId":"${ref("211010105")}"}""", "\"$version\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.payablesAccount.code").value("211010105"))
        val ivaBeside =
            c.assistant
                .patch("$path/$ok", """{"vatCreditAccountId":"${ref("112020105")}"}""", "\"${c.version(ok)}\"")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("vatCreditAccountId" to "REFERENCE_NOT_ALLOWED"), ivaBeside.fieldNames().zip(ivaBeside.fieldCodes()))
    }

    @Test
    fun `TC-SUP-003-11 a supplier from abroad, the regimes and the new defaults`() {
        val c = Company()
        create(c.assistant, foreignBody(" ab-12.3/4 ", country = "us"))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.origin").value("EXTERIOR"))
            .andExpect(jsonPath("$.country").value("US"))
            .andExpect(jsonPath("$.foreignTaxId").value("AB1234"))
            .andExpect(jsonPath("$.nit").value(null as Any?))
            .andExpect(jsonPath("$.vatRegime").value("NO_APLICA"))
            .andExpect(jsonPath("$.isrRegime").value("NO_RESIDENTE"))
            .andExpect(jsonPath("$.creditDays").value(0))
            .andExpect(jsonPath("$.paymentMethod").value("CHEQUE"))
        val event = auditEvents(c.tenant, "supplier.create").single()
        assertTrue(event.after!!.contains("EXTERIOR") && event.after!!.contains("AB1234") && event.after!!.contains("US"), event.after)
        val local = c.request()
        c.assistant
            .get("$path/$local")
            .andExpect(jsonPath("$.origin").value("LOCAL"))
            .andExpect(jsonPath("$.country").value("GT"))
        val missing =
            create(c.assistant, """{"legalName":"Sin regímenes, S.A.","nit":"${nextNit()}"}""").expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("isrRegime" to "REQUIRED", "vatRegime" to "REQUIRED"), missing.errors())
        val notApplicable =
            create(
                c.assistant,
                body(nextNit(), """"isrRegime":"UTILIDADES","vatRegime":"NO_APLICA""""),
            ).expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("vatRegime" to "NOT_ALLOWED_VALUE"), notApplicable.errors())
        notApplicable.andExpect(jsonPath("$.fieldErrors[0].params.allowed.length()").value(3))
    }

    @Test
    fun `TC-SUP-003-12 the identifiers by origin`() {
        val c = Company()

        fun errors(json: String) = create(c.assistant, json).expectError(400, "VALIDATION_FAILED").errors()

        assertEquals(setOf("foreignTaxId" to "NOT_ALLOWED_VALUE"), errors(body(nextNit(), """"foreignTaxId":"AB1"""")))
        assertEquals(setOf("country" to "NOT_ALLOWED_VALUE"), errors(body(nextNit(), """"country":"SV"""")))
        assertEquals(
            setOf("nit" to "REQUIRED"),
            errors("""{"legalName":"Sin NIT, S.A.","isrRegime":"UTILIDADES","vatRegime":"GENERAL_12"}"""),
        )
        assertEquals(setOf("nit" to "INVALID_FORMAT"), errors(body("12-AB")))
        assertEquals(setOf("nit" to "NOT_ALLOWED_VALUE"), errors(foreignBody("AB1", """"nit":"12345678"""")))
        assertEquals(setOf("country" to "NOT_ALLOWED_VALUE"), errors(foreignBody("AB2", country = "GT")))
        assertEquals(
            setOf("foreignTaxId" to "REQUIRED", "country" to "REQUIRED"),
            errors("""{"origin":"EXTERIOR","legalName":"Sin datos Inc.","isrRegime":"OTRO","vatRegime":"NO_APLICA"}"""),
        )
        assertEquals(setOf("country" to "INVALID_FORMAT"), errors(foreignBody("AB3", country = "USA")))
        assertEquals(setOf("foreignTaxId" to "INVALID_FORMAT"), errors(foreignBody("AB_1")))
        assertEquals(setOf("foreignTaxId" to "INVALID_FORMAT"), errors(foreignBody("A".repeat(31))))
        assertEquals(setOf("origin" to "NOT_ALLOWED_VALUE"), errors(body(nextNit(), """"origin":"MARTE"""")))
        assertEquals(0, TestTenants.query(c.tenant, "SELECT 1 FROM number_sequence WHERE type = 'PRV'").size, "no number taken")

        create(c.assistant, foreignBody("AB1234")).andExpect(status().isCreated)
        assertEquals(setOf("foreignTaxId" to "NOT_UNIQUE"), errors(foreignBody("AB-1234")))
        create(c.assistant, foreignBody("AB1234", country = "MX")).andExpect(status().isCreated)

        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val answers =
            try {
                listOf(c.assistant, signedIn(c.tenant, READ, CREATE))
                    .map { client ->
                        pool.submit<Pair<Int, String>> {
                            start.await()
                            create(client, foreignBody("ZZ9", country = "CA")).andReturn().response.let { it.status to it.contentAsString }
                        }
                    }.also { start.countDown() }
                    .map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }
        assertEquals(listOf(201, 400), answers.map { it.first }.sorted())
        val refused = answers.single { it.first == 400 }.second
        assertEquals(listOf("foreignTaxId"), JsonPath.read<List<String>>(refused, "$.fieldErrors[*].field"))
        assertEquals(listOf("NOT_UNIQUE"), JsonPath.read<List<String>>(refused, "$.fieldErrors[*].code"))
    }

    @Test
    fun `TC-SUP-003-13 the database keeps the origin`() {
        val c = Company()
        val local = c.request()
        val foreign = create(c.assistant, foreignBody("AB1234")).andExpect(status().isCreated).read<String>("$.id")
        val second = create(c.assistant, foreignBody("CD5678")).andExpect(status().isCreated).read<String>("$.id")
        val check = "23514"

        fun update(
            id: String,
            set: String,
        ) = owner(c.tenant, "UPDATE supplier SET $set, version = version + 1 WHERE id = '$id'")

        assertEquals(check, update(local, "foreign_tax_id = 'AB1'"))
        assertEquals(check, update(local, "nit = NULL"))
        assertEquals(check, update(local, "country = 'SV'"))
        assertEquals(check, update(local, "vat_regime = 'NO_APLICA'"))
        assertEquals(check, update(foreign, "nit = '12345678'"))
        assertEquals(check, update(foreign, "country = 'GT'"))
        assertEquals(check, update(foreign, "country = 'usa'"))
        assertEquals(check, update(foreign, "foreign_tax_id = 'ab-1'"))
        assertEquals(
            check,
            update(local, "origin = 'EXTERIOR', nit = NULL, foreign_tax_id = 'XY1', country = 'SV'"),
            "the origin never changes",
        )
        assertEquals("23505", update(second, "foreign_tax_id = 'AB1234'"))
        assertEquals(null, update(second, "country = 'MX', foreign_tax_id = 'AB1234'"), "another country")
    }

    @Test
    fun `TC-SUP-003-14 the payables account by origin`() {
        val c = Company()
        val chart = chartWithRoles(c.tenant, "SUPPLIERS" to "211010101")

        fun payables(code: String) = """"payablesAccountId":"${chart.getValue(code)}""""

        fun refused(json: String) =
            create(c.assistant, json).expectError(400, "VALIDATION_FAILED").also {
                assertEquals(setOf("payablesAccountId" to "REFERENCE_NOT_ALLOWED"), it.errors(), json)
            }

        // The role names no account yet: nothing is allowed.
        refused(foreignBody("AB1", payables("211010105")))
        role(c.tenant, chart, "SUPPLIERS_FOREIGN", "211010105")
        // The local role's account, and one beside the foreign role's: the foreign role's account itself only.
        refused(foreignBody("AB2", payables("211010101")))
        refused(foreignBody("AB3", payables("211010102")))
        create(c.assistant, foreignBody("AB4", payables("211010105")))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.payablesAccount.code").value("211010105"))
        // A local supplier may not name it: another role names it.
        refused(body(nextNit(), payables("211010105")))
    }

    /** Slice 14a, BR-SUP-010 as revised: the supplier's own ISR-withheld account is the account the role names, and no other. */
    @Test
    fun `TC-SUP-003-16 the ISR withheld account is the role's account itself`() {
        val c = Company()
        val chart = chartWithRoles(c.tenant, "SUPPLIERS" to "211010101")

        fun isr(code: String) = """"isrWithheldAccountId":"${chart.getValue(code)}""""

        fun refused(json: String) =
            create(c.assistant, json).expectError(400, "VALIDATION_FAILED").also {
                assertEquals(setOf("isrWithheldAccountId" to "REFERENCE_NOT_ALLOWED"), it.errors(), json)
            }

        // The role names no account yet: nothing is allowed.
        refused(body(nextNit(), isr("211020204")))
        role(c.tenant, chart, "ISR_WITHHELD", "211020204")
        refused(body(nextNit(), isr("211020201")))
        refused(body(nextNit(), isr("211010101")))
        create(c.assistant, body(nextNit(), isr("211020204")))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.isrWithheldAccount.code").value("211020204"))
    }

    // UC-SUP-004

    @Test
    fun `TC-SUP-004-02 a change in place, TC-SUP-004-09 nothing changes`() {
        val c = Company()
        val id = c.active()
        val round = roundId(c.tenant, id)
        val before = c.version(id).toInt()
        c.assistant
            .patch("$path/$id", """{"phone":"2222-0000","products":"Papel"}""", "\"$before\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.version").value(before + 1))
        assertEquals(round, roundId(c.tenant, id))
        assertEquals(3, TestTenants.query(c.tenant, "SELECT 1 FROM approval_step WHERE round_id = ?", round).size, "no new step")
        assertTrue(auditEvents(c.tenant, "supplier.update").single().after!!.contains("\"restartsApproval\": false"))

        c.assistant.patch("$path/$id", "{}", "\"${before + 1}\"").andExpect(jsonPath("$.version").value(before + 1))
        c.assistant.patch("$path/$id", """{"phone":"2222-0000"}""", "\"${before + 1}\"").andExpect(jsonPath("$.version").value(before + 1))
        assertEquals(1, auditEvents(c.tenant, "supplier.update").size)
    }

    /** Each of [changes] alone on a new ACTIVO supplier of [c] starts round 2 with the editor as submitter (BR-SUP-001). */
    private fun assertEachRestarts(
        c: Company,
        changes: List<String>,
    ) {
        val caller = c.idOf(c.assistant)
        changes.forEach { change ->
            val id = c.active()
            c.assistant
                .patch("$path/$id", "{$change}", "\"${c.version(id)}\"")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
                .andExpect(jsonPath("$.round.number").value(2))
                .andExpect(jsonPath("$.round.status").value("OPEN"))
                .andExpect(jsonPath("$.round.submittedBy.id").value(caller))
            val rounds =
                TestTenants.query(
                    c.tenant,
                    "SELECT number, status FROM approval_round WHERE subject_id = ? ORDER BY number",
                    UUID.fromString(id),
                )
            assertEquals(listOf("APPROVED", "OPEN"), rounds.map { it["status"] }, change)
        }
        val events = auditEvents(c.tenant, "supplier.update")
        assertEquals(changes.size, events.size)
        assertTrue(events.all { it.after!!.contains("\"restartsApproval\": true") })
    }

    @Test
    fun `TC-SUP-004-03 each sensitive field restarts`() {
        val c = Company()
        assertEachRestarts(
            c,
            listOf(
                """"nit":"${nextNit()}"""",
                """"bankName":"Banrural"""",
                """"bankAccountType":"AHORRO"""",
                """"bankAccountNumber":"9-9"""",
                """"beneficiary":"Otro"""",
                """"paymentMethod":"ACH"""",
                """"creditLimit":100""",
                """"creditDays":15""",
            ),
        )
    }

    @Test
    fun `TC-SUP-004-12 each tax field and account restarts`() {
        // The tax fields and the two accounts added to BR-SUP-001 by the user on 2026-11-23 (security review of 6c-1, M2).
        val c = Company()
        val chart = chartWithRoles(c.tenant, "SUPPLIERS" to "211010101", "VAT_CREDIT" to "112020101")
        assertEachRestarts(
            c,
            listOf(
                """"isrRegime":"OTRO"""",
                """"vatRegime":"PEQUENO"""",
                """"isrWithholdingMode":"MANUAL"""",
                """"isrPaidDirectly":true""",
                """"payablesAccountId":"${chart.getValue("211010104")}"""",
                """"vatCreditAccountId":"${chart.getValue("112020101")}"""",
            ),
        )
        // The debit account is not one of them: saved in place.
        val id = c.active()
        c.assistant
            .patch("$path/$id", """{"debitAccountId":"${chart.getValue("612010109")}"}""", "\"${c.version(id)}\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACTIVO"))
    }

    @Test
    fun `TC-SUP-004-04 marks cleared`() {
        val c = Company()
        val id = c.active(""""bankVerified":true""")
        c.assistant
            .patch(
                "$path/$id",
                """{"bankName":"Banrural"}""",
                "\"${c.version(id)}\"",
            ).andExpect(jsonPath("$.bankVerified").value(false))
        c.assistant
            .patch(
                "$path/$id",
                """{"nit":"${nextNit()}"}""",
                "\"${c.version(id)}\"",
            ).andExpect(jsonPath("$.fiscalVerified").value(false))
        c.assistant
            .patch(
                "$path/$id",
                """{"fiscalVerified":true}""",
                "\"${c.version(id)}\"",
            ).andExpect(jsonPath("$.fiscalVerified").value(true))
        c.assistant
            .patch("$path/$id", """{"nit":"${nextNit()}","fiscalVerified":true}""", "\"${c.version(id)}\"")
            .andExpect(jsonPath("$.fiscalVerified").value(true))
    }

    @Test
    fun `TC-SUP-004-05 edit during a round binds the editor`() {
        val c = Company()
        val editor = signedIn(c.tenant, READ, UPDATE, REVIEW)
        val id = c.request()
        val round = roundId(c.tenant, id)
        editor
            .patch(
                "$path/$id",
                """{"phone":"5555-0000"}""",
                "\"${c.version(id)}\"",
            ).andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
        assertEquals(round, roundId(c.tenant, id))
        c
            .validate(id, by = editor)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("EDITOR"))
            .andExpect(jsonPath("$.params.step").value("VALIDATE"))
        assertEquals(
            listOf("SUBMIT", "EDIT"),
            TestTenants
                .query(
                    c.tenant,
                    "SELECT kind FROM approval_step WHERE round_id = ? ORDER BY occurred_at, id",
                    round,
                ).map { it["kind"] },
        )
    }

    @Test
    fun `TC-SUP-004-06 sensitive change during a round, TC-SUP-004-07 rejected supplier resubmitted`() {
        val c = Company()
        val id = c.request()
        c.validate(id).andExpect(status().isOk)
        c.assistant
            .patch("$path/$id", """{"creditDays":10}""", "\"${c.version(id)}\"")
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
        assertEquals(
            listOf("SUPERSEDED", "OPEN"),
            TestTenants.query(c.tenant, "SELECT status FROM approval_round WHERE subject_id = ? ORDER BY number", UUID.fromString(id)).map {
                it["status"]
            },
        )
        c.validate(id).andExpect(status().isOk) // the round 1 validator did not submit round 2

        val rejected = c.request()
        c.reviewer.post("$path/$rejected/reject", """{"reason":"Falta RTU"}""", ifMatch(c.version(rejected))).andExpect(status().isOk)
        c.assistant
            .patch("$path/$rejected", """{"description":"Corregido"}""", "\"${c.version(rejected)}\"")
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
        assertTrue(auditEvents(c.tenant, "supplier.update").last().after!!.contains("\"restartsApproval\": true"))
    }

    @Test
    fun `TC-SUP-004-08 stale and missing If-Match, TC-SUP-004-10 not found, code and status refused`() {
        val a = Company()
        val id = a.request()
        a.assistant.patch("$path/$id", """{"phone":"1"}""", "\"1\"").andExpect(status().isOk)
        a.assistant
            .patch(
                "$path/$id",
                """{"phone":"2"}""",
                "\"1\"",
            ).expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))
        a.assistant.patch("$path/$id", """{"phone":"2"}""").expectError(428, "VERSION_REQUIRED")
        assertEquals(1, auditEvents(a.tenant, "supplier.update").size)
        val b = Company()
        b.assistant.patch("$path/$id", """{"phone":"3"}""", "\"2\"").expectError(404, "RESOURCE_NOT_FOUND")
        val refused =
            a.assistant
                .patch(
                    "$path/$id",
                    """{"code":"PRV-2026-000009","status":"ACTIVO"}""",
                    "\"2\"",
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("UNKNOWN_FIELD", "UNKNOWN_FIELD"), refused.fieldCodes())
    }

    @Test
    fun `TC-SUP-004-11 a stopped supplier keeps its stop`() {
        val c = Company()
        listOf("INACTIVO", "BLOQUEADO").forEach { stop ->
            val id = c.active()
            c.manager.post("$path/$id/deactivate", """{"status":"$stop","reason":"x"}""", ifMatch(c.version(id))).andExpect(status().isOk)
            c.assistant
                .patch("$path/$id", """{"bankAccountNumber":"1-1"}""", "\"${c.version(id)}\"")
                .expectError(409, "SUP_STATUS_INVALID")
                .andExpect(jsonPath("$.params.status").value(stop))
            c.assistant.patch("$path/$id", """{"phone":"2"}""", "\"${c.version(id)}\"").andExpect(jsonPath("$.status").value(stop))
        }
    }

    @Test
    fun `TC-SUP-004-13 a verification mark switched on restarts, switched off does not`() {
        // BR-SUP-001 as revised by the user on 2026-11-24 (security review of 6c-2, M1).
        val c = Company()
        val caller = c.idOf(c.assistant)
        listOf("bankVerified", "fiscalVerified").forEach { mark ->
            // On: an ACTIVO supplier with the mark off (switched off in place first) goes back to review.
            val id = c.active(""""bankVerified":true""")
            c.assistant
                .patch("$path/$id", """{"$mark":false}""", "\"${c.version(id)}\"")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("ACTIVO"))
                .andExpect(jsonPath("$.$mark").value(false))
                .andExpect(jsonPath("$.round.number").value(1))
            c.assistant
                .patch("$path/$id", """{"$mark":true}""", "\"${c.version(id)}\"")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
                .andExpect(jsonPath("$.$mark").value(true))
                .andExpect(jsonPath("$.round.number").value(2))
                .andExpect(jsonPath("$.round.submittedBy.id").value(caller))
            assertTrue(auditEvents(c.tenant, "supplier.update").last().after!!.contains("\"restartsApproval\": true"), mark)
        }
        // A mark switched on during a round opens a new round instead of recording an edit.
        val pending = c.request(""""bankVerified":false""")
        c.assistant
            .patch("$path/$pending", """{"bankVerified":true}""", "\"${c.version(pending)}\"")
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
        // A stopped supplier: switched on is refused until it is reactivated (E6); switched off is saved in place.
        val stopped = c.active(""""bankVerified":true""")
        c.manager
            .post("$path/$stopped/deactivate", """{"status":"INACTIVO","reason":"x"}""", ifMatch(c.version(stopped)))
            .andExpect(status().isOk)
        c.assistant
            .patch("$path/$stopped", """{"bankVerified":false}""", "\"${c.version(stopped)}\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("INACTIVO"))
        c.assistant
            .patch("$path/$stopped", """{"bankVerified":true}""", "\"${c.version(stopped)}\"")
            .expectError(409, "SUP_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("INACTIVO"))
    }

    @Test
    fun `TC-SUP-004-14 a change of a tax field clears the fiscal mark`() {
        // BR-SUP-009 as revised by the user on 2026-11-24: the tax fields, like the NIT, clear "perfil fiscal verificado".
        val c = Company()
        val changes =
            listOf(""""isrRegime":"OTRO"""", """"isrWithholdingMode":"MANUAL"""", """"isrPaidDirectly":true""", """"vatRegime":"PEQUENO"""")
        changes.forEach { change ->
            val cleared = c.active()
            c.assistant
                .patch("$path/$cleared", "{$change}", "\"${c.version(cleared)}\"")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.fiscalVerified").value(false))
                .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            // The same change marking it again keeps it (and is sensitive: a new round all the same).
            val kept = c.active()
            c.assistant
                .patch("$path/$kept", """{$change,"fiscalVerified":true}""", "\"${c.version(kept)}\"")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.fiscalVerified").value(true))
                .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
        }
        // A field that is not fiscal leaves the mark.
        val other = c.active()
        c.assistant
            .patch("$path/$other", """{"creditDays":45}""", "\"${c.version(other)}\"")
            .andExpect(jsonPath("$.fiscalVerified").value(true))
    }

    @Test
    fun `TC-SUP-004-15 a change of the legal name clears the fiscal mark in place`() {
        // BR-SUP-009 as revised by the user on 2026-11-24: the legal name clears "perfil fiscal verificado"; the name itself is not
        // sensitive, so the supplier stays ACTIVO; marking it again in the same change is switching it on, which is.
        val c = Company()
        val cleared = c.active()
        val round = roundId(c.tenant, cleared)
        c.assistant
            .patch("$path/$cleared", """{"legalName":"Nombre corregido, S.A."}""", "\"${c.version(cleared)}\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.fiscalVerified").value(false))
            .andExpect(jsonPath("$.status").value("ACTIVO"))
        assertEquals(round, roundId(c.tenant, cleared), "no new round")
        assertTrue(auditEvents(c.tenant, "supplier.update").single().after!!.contains("\"restartsApproval\": false"))
        val kept = c.active()
        c.assistant
            .patch("$path/$kept", """{"legalName":"Otro nombre, S.A.","fiscalVerified":true}""", "\"${c.version(kept)}\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.fiscalVerified").value(true))
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
        // The trade name is not what the RTU names: the mark stays.
        val trade = c.active()
        c.assistant
            .patch("$path/$trade", """{"tradeName":"Otro comercial"}""", "\"${c.version(trade)}\"")
            .andExpect(jsonPath("$.fiscalVerified").value(true))
    }

    @Test
    fun `TC-SUP-004-16 the origin never changes, the country and the foreign tax id restart`() {
        val c = Company()
        val local = c.active()
        val foreign = create(c.assistant, foreignBody("AB1234")).andExpect(status().isCreated).read<String>("$.id")
        c.validate(foreign).andExpect(status().isOk)
        c.approve(foreign).andExpect(status().isOk)
        create(c.assistant, foreignBody("CD5678", country = "MX")).andExpect(status().isCreated)

        fun patch(
            id: String,
            json: String,
        ) = c.assistant.patch("$path/$id", json, "\"${c.version(id)}\"")

        fun errors(
            id: String,
            json: String,
        ) = patch(id, json).expectError(400, "VALIDATION_FAILED").errors()

        assertEquals(setOf("origin" to "UNKNOWN_FIELD"), errors(local, """{"origin":"EXTERIOR"}"""))
        assertEquals(setOf("origin" to "UNKNOWN_FIELD"), errors(foreign, """{"origin":"EXTERIOR"}"""))
        assertEquals(setOf("nit" to "NOT_ALLOWED_VALUE"), errors(foreign, """{"nit":"12345678"}"""))
        assertEquals(setOf("foreignTaxId" to "REQUIRED"), errors(foreign, """{"foreignTaxId":null}"""))
        assertEquals(setOf("country" to "NOT_ALLOWED_VALUE"), errors(foreign, """{"country":"GT"}"""))
        assertEquals(setOf("nit" to "REQUIRED"), errors(local, """{"nit":null}"""))
        assertEquals(setOf("foreignTaxId" to "NOT_ALLOWED_VALUE"), errors(local, """{"foreignTaxId":"AB9"}"""))
        assertEquals(setOf("vatRegime" to "NOT_ALLOWED_VALUE"), errors(local, """{"vatRegime":"NO_APLICA"}"""))
        assertEquals("ACTIVO", c.assistant.get("$path/$foreign").read<String>("$.status"), "nothing changed")

        patch(foreign, """{"country":"mx"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.country").value("MX"))
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
            .andExpect(jsonPath("$.fiscalVerified").value(false))
        assertTrue(auditEvents(c.tenant, "supplier.update").any { it.after!!.contains("\"restartsApproval\": true") })
        assertEquals(setOf("foreignTaxId" to "NOT_UNIQUE"), errors(foreign, """{"foreignTaxId":"CD-5678"}"""))
    }

    // UC-SUP-005

    @Test
    fun `TC-SUP-005-02 validated, TC-SUP-005-05 wrong status`() {
        val c = Company()
        val id = c.request()
        val reviewer = c.idOf(c.reviewer)
        c
            .validate(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("PENDIENTE_APROBACION"))
            .andExpect(jsonPath("$.round.validatedBy.id").value(reviewer))
            .andExpect(jsonPath("$.version").value(2))
        assertEquals(1, auditEvents(c.tenant, "supplier.validate").size)
        val active = c.active()
        c.validate(active).expectError(409, "SUP_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("ACTIVO"))
    }

    @Test
    fun `TC-SUP-005-03 not qualified`() {
        val c = Company()
        val id =
            create(
                c.assistant,
                """{"legalName":"Sin requisitos","nit":"${nextNit()}","usualPurchaseType":"GASTO",""" +
                    """"isrRegime":"UTILIDADES","vatRegime":"GENERAL_12","paymentMethod":"TRANSFERENCIA"}""",
            ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.validate(id).expectError(422, "SUP_NOT_QUALIFIED").andExpect(
            jsonPath("$.params.missing").value(
                org.hamcrest.Matchers.contains(
                    "FISCAL_VERIFIED",
                    "LEGAL_DOCS",
                    "DUE_DILIGENCE",
                    "CONFLICT_OF_INTEREST",
                    "BANK_VERIFIED",
                    "DEBIT_ACCOUNT",
                ),
            ),
        )
        c.assistant
            .patch(
                "$path/$id",
                """{"paymentMethod":"CHEQUE","usualPurchaseType":"INVENTARIO"}""",
                "\"${c.version(id)}\"",
            ).andExpect(status().isOk)
        c.validate(id).expectError(422, "SUP_NOT_QUALIFIED").andExpect(jsonPath("$.params.missing.length()").value(4))
    }

    @Test
    fun `TC-SUP-005-04 submitter cannot validate, TC-SUP-005-06 stale version, no permission, not found`() {
        val c = Company()
        val own = c.request(by = c.admin)
        c.validate(own, by = c.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.assistant.get("$path/$own").andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
        val id = c.request()
        c.reviewer.post("$path/$id/validate", null, ifMatch("0")).expectError(412, "VERSION_CONFLICT")
        c.assistant
            .post(
                "$path/$id/validate",
                null,
                ifMatch("1"),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(REVIEW))
        Company().reviewer.post("$path/$id/validate", null, ifMatch("1")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-SUP-005-07 the database keeps the order and the segregation`() {
        val c = Company()
        val id = c.request()
        val round = roundId(c.tenant, id)
        val submitter = UUID.fromString(c.idOf(c.assistant))
        val other = UUID.fromString(c.idOf(c.reviewer))
        val check = "23514"

        fun step(
            kind: String,
            actor: UUID,
            roundId: UUID = round,
        ) = owner(
            c.tenant,
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) VALUES " +
                "('${c.tenant}', '$roundId', '$kind', '$actor', now(), ${if (kind == "REJECT") "'x'" else "NULL"})",
        )
        assertEquals(check, step("VALIDATE", submitter), "the submitter validates")
        assertEquals(check, step("APPROVE", other), "approval before validation")
        assertEquals(check, step("SUBMIT", other), "a second submission")
        assertEquals(null, step("VALIDATE", other))
        assertEquals(check, step("VALIDATE", UUID.randomUUID()), "a second validation")
        assertEquals(check, step("APPROVE", other), "the validator approves")
        assertEquals(null, step("REJECT", UUID.randomUUID()))
        assertEquals("REJECTED", TestTenants.query(c.tenant, "SELECT status FROM approval_round WHERE id = ?", round).single()["status"])
        assertEquals(check, step("EDIT", UUID.randomUUID()), "a step on a closed round")
        assertEquals(check, owner(c.tenant, "DELETE FROM approval_step WHERE round_id = '$round'"), "append-only")
        assertEquals(
            check,
            owner(c.tenant, "UPDATE approval_round SET status = 'APPROVED' WHERE id = '$round'"),
            "a closed round stays closed",
        )
        assertTrue(owner(c.tenant, "DELETE FROM approval_round WHERE id = '$round'") != null, "rounds are never deleted")

        // A round superseded with no newer one, and a new supplier on a validated round.
        val next = c.request()
        val open = roundId(c.tenant, next)
        assertEquals(check, owner(c.tenant, "UPDATE approval_round SET status = 'SUPERSEDED', closed_at = now() WHERE id = '$open'"))
        c.validate(next).andExpect(status().isOk)
        assertEquals(
            check,
            owner(
                c.tenant,
                "INSERT INTO supplier (tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                    "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type) " +
                    "VALUES ('${c.tenant}', 'PRV-2026-000098', 'PENDIENTE_VALIDACION', '$open', 'x', '98', 'UTILIDADES', " +
                    "'GENERAL_12', 'NO_APLICA', 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA')",
            ),
            "a new supplier on a round already validated (and another's)",
        )
    }

    // UC-SUP-006

    @Test
    fun `TC-SUP-006-02 approved, TC-SUP-006-04 wrong status, TC-SUP-006-05 stale version, no permission`() {
        val c = Company()
        val id = c.request()
        c.approve(id).expectError(409, "SUP_STATUS_INVALID")
        c.validate(id).andExpect(status().isOk)
        c.manager.post("$path/$id/approve", null, ifMatch("0")).expectError(412, "VERSION_CONFLICT")
        c.reviewer
            .post("$path/$id/approve", null, ifMatch(c.version(id)))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(APPROVE))
        c
            .approve(
                id,
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.round.status").value("APPROVED"))
        assertTrue(
            TestTenants.query(c.tenant, "SELECT closed_at FROM approval_round WHERE id = ?", roundId(c.tenant, id)).single()["closed_at"] !=
                null,
        )
        assertEquals(1, auditEvents(c.tenant, "supplier.approve").size)
    }

    @Test
    fun `TC-SUP-006-07 final approval checks the qualification again`() {
        // UC-SUP-006 E5 (security review of 7a, L2): a mark switched off in place during the round, or cleared by a change of the
        // legal name, stops the approval before its step is written.
        val c = Company()
        listOf("""{"fiscalVerified":false}""", """{"legalName":"Nombre nuevo, S.A."}""", """{"dueDiligenceDone":false}""")
            .forEach { change ->
                val id = c.request()
                c.validate(id).andExpect(status().isOk)
                c.assistant
                    .patch("$path/$id", change, "\"${c.version(id)}\"")
                    .andExpect(status().isOk)
                    .andExpect(jsonPath("$.status").value("PENDIENTE_APROBACION"))
                val missing = if (change.contains("dueDiligence")) "DUE_DILIGENCE" else "FISCAL_VERIFIED"
                c.approve(id).expectError(422, "SUP_NOT_QUALIFIED").andExpect(jsonPath("$.params.missing[0]").value(missing))
                val round = roundId(c.tenant, id)
                assertEquals(
                    "OPEN",
                    TestTenants.query(c.tenant, "SELECT status FROM approval_round WHERE id = ?", round).single()["status"],
                )
                assertTrue(
                    TestTenants.query(c.tenant, "SELECT 1 FROM approval_step WHERE round_id = ? AND kind = 'APPROVE'", round).isEmpty(),
                )
                c.assistant.get("$path/$id").andExpect(jsonPath("$.status").value("PENDIENTE_APROBACION"))
            }
        assertTrue(auditEvents(c.tenant, "supplier.approve").isEmpty())
    }

    /** What the approval engine's read of the open rounds counts for [person] at [next] (slice 11a-2, UC-REP-004's lines). */
    private fun Company.pendingFor(
        person: TestClient,
        next: StepKind,
    ): PendingCount =
        tenantTransaction
            .execute(tenant) { approvals.open(setOf(SubjectType.SUPPLIER), UUID.fromString(idOf(person))) }
            .pending(SubjectType.SUPPLIER, next)

    /**
     * `approval.api.Approvals.open` (slice 11a-2, for UC-REP-004's supplier lines): the round a person may take at its step is the one
     * the endpoints accept from them, and the ones it leaves out are refused for segregation (BR-APR-002): the submitter, an editor,
     * and at the final approval the validator.
     */
    @Test
    fun `the open rounds a person may take are the steps the supplier endpoints accept from them`() {
        val c = Company()
        val submitter = c.admin
        val editor = signedIn(c.tenant, READ, UPDATE, REVIEW, APPROVE)
        val validator = signedIn(c.tenant, READ, REVIEW, APPROVE)
        val approver = c.manager
        val id = c.request(by = submitter)
        editor.patch("$path/$id", """{"phone":"1"}""", "\"${c.version(id)}\"").andExpect(status().isOk)
        Company().request()

        assertEquals(PendingCount(0, 1), c.pendingFor(submitter, StepKind.VALIDATE))
        assertEquals(PendingCount(0, 1), c.pendingFor(editor, StepKind.VALIDATE))
        assertEquals(PendingCount(1, 1), c.pendingFor(validator, StepKind.VALIDATE), "another company's round never counts")
        assertEquals(PendingCount(0, 0), c.pendingFor(approver, StepKind.APPROVE))
        c.validate(id, by = submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.validate(id, by = editor).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.validate(id, by = validator).andExpect(status().isOk)

        assertEquals(PendingCount(0, 0), c.pendingFor(validator, StepKind.VALIDATE))
        assertEquals(PendingCount(0, 1), c.pendingFor(validator, StepKind.APPROVE))
        assertEquals(PendingCount(0, 1), c.pendingFor(submitter, StepKind.APPROVE))
        assertEquals(PendingCount(0, 1), c.pendingFor(editor, StepKind.APPROVE))
        assertEquals(PendingCount(1, 1), c.pendingFor(approver, StepKind.APPROVE))
        c.approve(id, by = validator).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("VALIDATOR"))
        c.approve(id, by = submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.approve(id, by = editor).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.approve(id, by = approver).andExpect(status().isOk)
        assertEquals(PendingCount(0, 0), c.pendingFor(approver, StepKind.APPROVE))
    }

    /** The list's row of [id] as [by] sees it (UC-SUP-001), `barred` and `round` included. */
    private fun row(
        by: TestClient,
        id: String,
    ): Map<String, Any?> = by.get(path, "size" to "200").read<List<Map<String, Any?>>>("$.items[?(@.id=='$id')]").single()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.barredRole(): String? = (this["barred"] as Map<String, Any?>?)?.get("role") as String?

    /**
     * BR-APR-008 (UX-19), UX-6: the list marks a row the session holds the permission for and segregation of duties bars it from, by
     * the very rule that refuses the action; the refusal stays (BR-APR-002), and a row the session lacks the permission for is not
     * marked. The round's people come with their names and the queue says since when it waits.
     */
    @Test
    fun `TC-SUP-001-14 barred marks what segregation keeps the session from, the server still refuses`() {
        val c = Company()
        val today = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala"))).toString()
        val submitter = c.admin
        val editor = signedIn(c.tenant, READ, UPDATE, REVIEW, APPROVE)
        val validator = signedIn(c.tenant, READ, REVIEW, APPROVE)
        val id = c.request(by = submitter)
        editor.patch("$path/$id", """{"phone":"1"}""", "\"${c.version(id)}\"").andExpect(status().isOk)

        // At the validation: the submitter and the editor are marked, the others are not; no permission, no mark.
        assertEquals("SUBMITTER", row(submitter, id).barredRole())
        assertEquals("EDITOR", row(editor, id).barredRole())
        assertNull(row(validator, id).barredRole())
        assertNull(row(c.reviewer, id).barredRole())
        assertNull(row(c.assistant, id).barredRole(), "no permission to validate: the missing action says so, not a bar")
        assertNull(row(c.manager, id).barredRole(), "the approver cannot validate: not a bar of segregation")
        // The round's people by name, and since when it waits (UX-6).
        val round = row(validator, id)["round"] as Map<*, *>
        assertEquals(c.idOf(submitter), (round["submittedBy"] as Map<*, *>)["id"])
        assertEquals("Usuario de prueba", (round["submittedBy"] as Map<*, *>)["name"])
        assertNull(round["validatedBy"])
        assertNotNull(round["submittedAt"], "the instant the round was opened")
        assertEquals(round["submittedAt"], row(validator, id)["waitingSince"])
        // The mark never replaces the control: the server still refuses what the list marks.
        c.validate(id, by = submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.validate(id, by = editor).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.validate(id, by = validator).andExpect(status().isOk)

        // At the approval: the validator is marked too, and the validator's name is on the round.
        assertEquals("SUBMITTER", row(submitter, id).barredRole())
        assertEquals("EDITOR", row(editor, id).barredRole())
        assertEquals("VALIDATOR", row(validator, id).barredRole())
        assertNull(row(c.manager, id).barredRole())
        assertNull(row(c.reviewer, id).barredRole(), "the reviewer cannot approve: no permission, no bar")
        assertEquals(c.idOf(validator), ((row(c.manager, id)["round"] as Map<*, *>)["validatedBy"] as Map<*, *>)["id"])
        c.approve(id, by = validator).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("VALIDATOR"))
        c.approve(id, by = c.manager).andExpect(status().isOk)

        // Decided, the row waits for nothing: no mark, no date.
        assertNull(row(submitter, id).barredRole())
        assertNull(row(validator, id)["waitingSince"])
        assertNotNull((row(validator, id)["round"] as Map<*, *>)["submittedAt"])
    }

    @Test
    fun `TC-SUP-006-03 three people`() {
        val c = Company()
        val byAdmin = c.request(by = c.admin)
        c.validate(byAdmin).andExpect(status().isOk)
        c
            .approve(
                byAdmin,
                by = c.admin,
            ).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))

        val validatedByAdmin = c.request()
        c.validate(validatedByAdmin, by = c.admin).andExpect(status().isOk)
        c
            .approve(
                validatedByAdmin,
                by = c.admin,
            ).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("VALIDATOR"))

        val edited = c.request()
        c.validate(edited).andExpect(status().isOk)
        c.admin
            .patch(
                "$path/$edited",
                """{"phone":"1"}""",
                "\"${c.version(edited)}\"",
            ).andExpect(jsonPath("$.status").value("PENDIENTE_APROBACION"))
        c.approve(edited, by = c.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.approve(edited).andExpect(status().isOk)
    }

    // UC-SUP-007

    @Test
    fun `TC-SUP-007-02 rejected at review, TC-SUP-007-03 rejected at approval`() {
        val c = Company()
        val id = c.request()
        c.reviewer
            .post("$path/$id/reject", """{"reason":"Falta la constancia del RTU."}""", ifMatch(c.version(id)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("RECHAZADO"))
            .andExpect(jsonPath("$.round.status").value("REJECTED"))
        assertEquals(
            "Falta la constancia del RTU.",
            TestTenants.query(c.tenant, "SELECT reason FROM approval_step WHERE kind = 'REJECT'").single()["reason"],
        )
        val event = auditEvents(c.tenant, "supplier.reject").single()
        assertEquals("WARNING", event.severity)
        assertTrue(event.after!!.contains("RTU"))

        val later = c.request()
        c.validate(later).andExpect(status().isOk)
        c.manager
            .post(
                "$path/$later/reject",
                """{"reason":"No conviene"}""",
                ifMatch(c.version(later)),
            ).andExpect(jsonPath("$.status").value("RECHAZADO"))
    }

    @Test
    fun `TC-SUP-007-04 permission by status, TC-SUP-007-05 no reason, own request, TC-SUP-007-06 wrong status, stale version`() {
        val c = Company()
        val review = c.request()
        c.manager
            .post("$path/$review/reject", """{"reason":"x"}""", ifMatch(c.version(review)))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(REVIEW))
        val approval = c.request()
        c.validate(approval).andExpect(status().isOk)
        c.reviewer
            .post("$path/$approval/reject", """{"reason":"x"}""", ifMatch(c.version(approval)))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(APPROVE))

        c.reviewer
            .post("$path/$review/reject", "{}", ifMatch(c.version(review)))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        c.reviewer.post("$path/$review/reject", """{"reason":"  "}""", ifMatch(c.version(review))).expectError(400, "VALIDATION_FAILED")
        val ownReviewer = signedIn(c.tenant, READ, CREATE, REVIEW)
        val own = c.request(by = ownReviewer)
        ownReviewer.post("$path/$own/reject", """{"reason":"x"}""", ifMatch(c.version(own))).expectError(422, "APR_SEGREGATION_OF_DUTIES")

        val active = c.active()
        c.reviewer.post("$path/$active/reject", """{"reason":"x"}""", ifMatch(c.version(active))).expectError(409, "SUP_STATUS_INVALID")
        c.reviewer.post("$path/$review/reject", """{"reason":"x"}""", ifMatch("0")).expectError(412, "VERSION_CONFLICT")
    }

    // UC-SUP-008

    @Test
    fun `TC-SUP-008-02 stopped, TC-SUP-008-03 invalid body and status, TC-SUP-008-04 stale version, no permission, not found`() {
        val c = Company()
        val manager = c.idOf(c.manager)
        val inactive = c.active()
        c.manager
            .post("$path/$inactive/deactivate", """{"status":"INACTIVO","reason":"Sin compras"}""", ifMatch(c.version(inactive)))
            .andExpect(jsonPath("$.status").value("INACTIVO"))
            .andExpect(jsonPath("$.stopReason").value("Sin compras"))
            .andExpect(jsonPath("$.stoppedBy").value(manager))
        val blocked = c.active()
        c.manager
            .post("$path/$blocked/deactivate", """{"status":"BLOQUEADO","reason":"Reclamo"}""", ifMatch(c.version(blocked)))
            .andExpect(jsonPath("$.status").value("BLOQUEADO"))
        val events = auditEvents(c.tenant, "supplier.deactivate")
        assertEquals(listOf("WARNING", "WARNING"), events.map { it.severity })
        assertTrue(events.last().after!!.contains("BLOQUEADO") && events.last().after!!.contains("Reclamo"))

        val active = c.active()
        val refused =
            c.manager
                .post(
                    "$path/$active/deactivate",
                    """{"status":"BAJA"}""",
                    ifMatch(c.version(active)),
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("reason" to "REQUIRED", "status" to "NOT_ALLOWED_VALUE"), refused.fieldNames().zip(refused.fieldCodes()).toSet())
        val pending = c.request()
        c.manager
            .post(
                "$path/$pending/deactivate",
                """{"status":"INACTIVO","reason":"x"}""",
                ifMatch(c.version(pending)),
            ).expectError(409, "SUP_STATUS_INVALID")
        c.manager
            .post(
                "$path/$active/deactivate",
                """{"status":"INACTIVO","reason":"x"}""",
                ifMatch("0"),
            ).expectError(412, "VERSION_CONFLICT")
        c.reviewer
            .post(
                "$path/$active/deactivate",
                """{"status":"INACTIVO","reason":"x"}""",
                ifMatch(c.version(active)),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(BLOCK))
        Company()
            .manager
            .post(
                "$path/$active/deactivate",
                """{"status":"INACTIVO","reason":"x"}""",
                ifMatch("3"),
            ).expectError(404, "RESOURCE_NOT_FOUND")
    }

    // UC-SUP-009

    @Test
    fun `TC-SUP-009-02 from INACTIVO at once, TC-SUP-009-03 from BLOQUEADO through approval`() {
        val c = Company()
        val inactive = c.active()
        c.manager
            .post(
                "$path/$inactive/deactivate",
                """{"status":"INACTIVO","reason":"x"}""",
                ifMatch(c.version(inactive)),
            ).andExpect(status().isOk)
        val round = roundId(c.tenant, inactive)
        c.manager
            .post("$path/$inactive/reactivate", null, ifMatch(c.version(inactive)))
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.stopReason").isEmpty)
        assertEquals(round, roundId(c.tenant, inactive))
        assertEquals(1, auditEvents(c.tenant, "supplier.reactivate").size)

        val blocked = c.active()
        c.manager
            .post(
                "$path/$blocked/deactivate",
                """{"status":"BLOQUEADO","reason":"x"}""",
                ifMatch(c.version(blocked)),
            ).andExpect(status().isOk)
        val manager = c.idOf(c.manager)
        c.manager
            .post("$path/$blocked/reactivate", null, ifMatch(c.version(blocked)))
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
            .andExpect(jsonPath("$.round.submittedBy.id").value(manager))
        val reviewingManager = c.admin
        c.validate(blocked, by = reviewingManager).andExpect(status().isOk)
        assertEquals(
            listOf("APPROVED", "OPEN"),
            TestTenants
                .query(
                    c.tenant,
                    "SELECT status FROM approval_round WHERE subject_id = ? ORDER BY number",
                    UUID.fromString(blocked),
                ).map {
                    it["status"]
                },
        )
    }

    @Test
    fun `TC-SUP-009-04 wrong status, TC-SUP-009-05 stale version, no permission, not found`() {
        val c = Company()
        val pending = c.request()
        val rejected = c.request()
        c.reviewer.post("$path/$rejected/reject", """{"reason":"x"}""", ifMatch(c.version(rejected))).andExpect(status().isOk)
        val active = c.active()
        listOf(pending, rejected, active).forEach {
            c.manager.post("$path/$it/reactivate", null, ifMatch(c.version(it))).expectError(409, "SUP_STATUS_INVALID")
        }
        c.manager
            .post(
                "$path/$active/deactivate",
                """{"status":"INACTIVO","reason":"x"}""",
                ifMatch(c.version(active)),
            ).andExpect(status().isOk)
        c.manager.post("$path/$active/reactivate", null, ifMatch("0")).expectError(412, "VERSION_CONFLICT")
        c.assistant.post("$path/$active/reactivate", null, ifMatch(c.version(active))).expectError(403, "AUTH_FORBIDDEN")
        Company().manager.post("$path/$active/reactivate", null, ifMatch("1")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    private companion object {
        const val READ = "supplier.read"
        const val CREATE = "supplier.create"
        const val UPDATE = "supplier.update"
        const val REVIEW = "supplier.review"
        const val APPROVE = "supplier.approve"
        const val BLOCK = "supplier.block"
    }
}
