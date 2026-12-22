package com.bbacore.partners.cli

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.PendingCount
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.pending
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.hamcrest.Matchers.contains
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
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-CLI-001..009: customers and their approval (ADR-0017 amendment 4, BR-CLI, BR-APR-002). The database's guards: [CustomerDatabaseTest]. */
class CustomerApiTest : CustomerTestBase() {
    @Autowired private lateinit var approvals: Approvals

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun Company.patch(
        id: String,
        json: String,
        by: TestClient = assistant,
    ): ResultActions = by.patch("$path/$id", json, "\"${version(id)}\"")

    /** A credit, exempt and verified body: every sensitive field of BR-CLI-004 has a value a change can move off. */
    private val creditExempt
        get() =
            """"creditEnabled":true,"creditLimit":100000,"creditDays":30,"vatExempt":true,"exemptionDocument":"EX-1",""" +
                """"exemptionValidUntil":"${today.plusYears(1)}""""

    // UC-CLI-001

    @Test
    fun `TC-CLI-001-02 body, default order and total, TC-CLI-001-03 sort by name and an invalid sort`() {
        val c = Company()
        val zeta = c.request(name = "Zeta, S.A.")
        val alfa1 = c.request(name = "Alfa, S.A.")
        val alfa2 = c.request(name = "Alfa, S.A.")
        val list = c.assistant.get(path).andExpect(status().isOk)
        assertEquals(
            listOf("CLI-$year-000001", "CLI-$year-000002", "CLI-$year-000003", "CLI-$year-000004"),
            list.read<List<String>>("$.items[*].code"),
        )
        assertEquals(4, list.read<Int>("$.page.total"))
        assertEquals(false, list.read<Boolean>("$.page.hasNext"))
        val consumer = JsonPath.read<Map<String, Any?>>(list.body(), "$.items[0]")
        listOf(
            "id",
            "code",
            "status",
            "finalConsumer",
            "legalName",
            "tradeName",
            "nit",
            "idKind",
            "customerType",
            "segment",
            "employeeCode",
            "contactName",
            "email",
            "phone",
            "address",
            "fiscalVerified",
            "creditEnabled",
            "creditLimit",
            "creditDays",
            "vatExempt",
            "exemptionDocument",
            "exemptionValidUntil",
            "vatWithholdingAgent",
            "associate",
            "receivablesAccount",
            "salesAccount",
            "vatDebitAccount",
            "defaultBranch",
            "costCenter",
            "businessLine",
            "project",
            "stopReason",
            "stoppedAt",
            "stoppedBy",
            "round",
            "version",
            "createdAt",
            "createdBy",
            "updatedAt",
            "updatedBy",
        ).forEach { assertTrue(it in consumer, "field $it") }
        assertEquals(c.finalConsumer, consumer["id"])
        assertEquals(true, consumer["finalConsumer"])
        assertEquals("PUBLICO", consumer["segment"], "BR-CLI-007 as revised")
        assertEquals("NIT", consumer["idKind"])
        assertEquals(false, consumer["associate"], "derived from the segment")
        assertNull(consumer["round"], "the consumer final has no round")
        assertTrue("receivablesAccount" in consumer && consumer["receivablesAccount"] == null, "a null field is sent as null")
        assertNull(consumer["rounds"], "rounds only in UC-CLI-002")
        assertEquals(1, list.read<Int>("$.items[1].round.number"))

        val ascending = c.assistant.get(path, "sort" to "legalName").read<List<String>>("$.items[*].id")
        assertEquals(listOf(alfa1, alfa2, c.finalConsumer, zeta), ascending, "the tie keeps the id order")
        val descending = c.assistant.get(path, "sort" to "-legalName").read<List<String>>("$.items[*].id")
        assertEquals(listOf(zeta, c.finalConsumer, alfa1, alfa2), descending)
        c.assistant.get(path, "sort" to "nit").expectError(400, "SORT_FIELD_INVALID")
    }

    @Test
    fun `TC-CLI-001-20 the round's people are named and the wait is dated (BR-AUD-005, UX-6)`() {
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
        assertNull(items.getValue(decided)["waitingSince"], "an approved customer waits for nobody")
    }

    @Test
    fun `TC-CLI-001-04 search and status, TC-CLI-001-05 invalid parameters, TC-CLI-001-06 no permission`() {
        val c = Company()
        val lake = c.request(name = "Corporación Hotelera del Lago, S.A.", fields = """"tradeName":"Hotel del Lago"""")
        val k = c.request(nit = "1234567-K")
        val active = c.active()
        val inactive = c.active()
        val blocked = c.active()
        c.stop(inactive, "INACTIVO").andExpect(status().isOk)
        c.stop(blocked, "BLOQUEADO").andExpect(status().isOk)
        assertEquals(listOf(lake), c.assistant.get(path, "q" to "LAGO").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(lake), c.assistant.get(path, "q" to "hotelera").read<List<String>>("$.items[*].id"), "accents ignored")
        assertEquals(listOf(k), c.assistant.get(path, "q" to "1234567k").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(c.finalConsumer), c.assistant.get(path, "q" to "cf").read<List<String>>("$.items[*].id"))
        val stopped = c.assistant.get(path, "status" to "INACTIVO", "status" to "BLOQUEADO")
        assertEquals(listOf(inactive, blocked), stopped.read<List<String>>("$.items[*].id"))
        assertEquals(2, stopped.read<Int>("$.page.total"))
        val one = c.assistant.get(path, "status" to "ACTIVO", "size" to "1")
        assertEquals(listOf(c.finalConsumer), one.read<List<String>>("$.items[*].id"))
        assertEquals(2, one.read<Int>("$.page.total"), "the consumer final and $active")
        assertEquals(true, one.read<Boolean>("$.page.hasNext"))

        c.assistant
            .get(path, "status" to "BORRADOR")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("status"))
        c.assistant
            .get(path, "q" to "x".repeat(51))
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("q"))
        c.assistant.get(path, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        c.assistant
            .get(path, "foo" to "1")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("foo"))
        signedIn(c.tenant, "supplier.read")
            .get(path)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(READ))
    }

    @Test
    fun `TC-CLI-001-07 tenant isolation, TC-CLI-002-03 not found and tenant isolation`() {
        val a = Company()
        val b = Company()
        val ofA = a.request()
        val ofB = b.request()
        val list = b.assistant.get(path)
        assertEquals(listOf(b.finalConsumer, ofB), list.read<List<String>>("$.items[*].id"), "only B's, its own consumer final among them")
        assertEquals(2, list.read<Int>("$.page.total"))
        b.assistant.get("$path/$ofA").expectError(404, "RESOURCE_NOT_FOUND")
        b.assistant.get("$path/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        b.assistant.get("$path/abc").expectError(404, "RESOURCE_NOT_FOUND")
        // RLS alone, as the application role with no tenant condition in the query: B sees none of A's rows, and cannot write one.
        assertEquals(emptyList<Any>(), asApp(b.tenant, "SELECT id FROM customer WHERE id = '$ofA'").getOrThrow())
        assertEquals(2, asApp(b.tenant, "SELECT id FROM customer").getOrThrow().size)
        assertEquals(1, asApp(a.tenant, "SELECT id FROM customer WHERE id = '$ofA'").getOrThrow().size, "the same query in A finds it")
        assertEquals(
            emptyList<Any>(),
            asApp(b.tenant, "UPDATE customer SET phone = 'x', version = version + 1 WHERE id = '$ofA' RETURNING id").getOrThrow(),
        )
    }

    // UC-CLI-002

    @Test
    fun `TC-CLI-002-02 body with rounds, TC-CLI-002-04 no permission`() {
        val c = Company()
        val id = c.active()
        c.patch(id, """{"creditEnabled":true,"creditLimit":500000,"creditDays":15}""").andExpect(status().isOk)
        val answer =
            c.reviewer
                .get("$path/$id")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"${c.version(id)}\""))
        assertEquals(listOf(2, 1), answer.read<List<Int>>("$.rounds[*].number"))
        assertEquals(listOf("OPEN", "APPROVED"), answer.read<List<String>>("$.rounds[*].status"))
        assertEquals(listOf("SUBMIT"), answer.read<List<String>>("$.rounds[0].steps[*].kind"))
        assertEquals(listOf("SUBMIT", "VALIDATE", "APPROVE"), answer.read<List<String>>("$.rounds[1].steps[*].kind"))
        assertTrue(answer.read<List<String?>>("$.rounds[1].steps[*].actor.name").all { it != null })
        assertEquals(2, answer.read<Int>("$.round.number"))
        signedIn(c.tenant, "supplier.read")
            .get("$path/$id")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(READ))
    }

    @Test
    fun `TC-CLI-002-06 the consumer final`() {
        val c = Company()
        c.assistant
            .get("$path/${c.finalConsumer}")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.finalConsumer").value(true))
            .andExpect(jsonPath("$.code").value("CLI-$year-000001"))
            .andExpect(jsonPath("$.nit").value("CF"))
            .andExpect(jsonPath("$.legalName").value("Consumidor Final"))
            .andExpect(jsonPath("$.customerType").value("CONSUMIDOR_FINAL"))
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.creditEnabled").value(false))
            .andExpect(jsonPath("$.creditLimit").value(0))
            .andExpect(jsonPath("$.vatExempt").value(false))
            .andExpect(jsonPath("$.rounds.length()").value(0))
            .andExpect(jsonPath("$.round").isEmpty)
            .andExpect(jsonPath("$.receivablesAccount").isEmpty)
            .andExpect(jsonPath("$.salesAccount").isEmpty)
            .andExpect(jsonPath("$.vatDebitAccount").isEmpty)
            .andExpect(jsonPath("$.defaultBranch").isEmpty)
            .andExpect(jsonPath("$.project").isEmpty)
    }

    // UC-CLI-003

    @Test
    fun `TC-CLI-003-02 created with defaults, TC-CLI-003-03 audit event`() {
        val c = Company()
        val caller = c.idOf(c.assistant)
        val answer =
            create(c.assistant, """{"legalName":"Corporación Hotelera del Lago, S.A.","nit":"5678123-4","segment":"INSTITUCIONAL"}""")
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.segment").value("INSTITUCIONAL"))
                .andExpect(jsonPath("$.idKind").value("NIT"))
                .andExpect(jsonPath("$.employeeCode").isEmpty)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.code").value("CLI-$year-000002"))
                .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
                .andExpect(jsonPath("$.finalConsumer").value(false))
                .andExpect(jsonPath("$.nit").value("56781234"))
                .andExpect(jsonPath("$.customerType").value("EMPRESA"))
                .andExpect(jsonPath("$.creditEnabled").value(false))
                .andExpect(jsonPath("$.creditLimit").value(0))
                .andExpect(jsonPath("$.creditDays").value(0))
                .andExpect(jsonPath("$.vatExempt").value(false))
                .andExpect(jsonPath("$.exemptionDocument").isEmpty)
                .andExpect(jsonPath("$.fiscalVerified").value(false))
                .andExpect(jsonPath("$.receivablesAccount").isEmpty)
                .andExpect(jsonPath("$.round.number").value(1))
                .andExpect(jsonPath("$.round.status").value("OPEN"))
                .andExpect(jsonPath("$.round.submittedBy.id").value(caller))
                .andExpect(jsonPath("$.round.validatedBy").isEmpty)
        val id = UUID.fromString(answer.read<String>("$.id"))
        assertEquals("/api/v1/customers/$id", answer.andReturn().response.getHeader("Location"))
        val round = c.query("SELECT step_count, subject_type FROM approval_round WHERE subject_id = ?", id).single()
        assertEquals(2, round["step_count"])
        assertEquals("CUSTOMER", round["subject_type"])
        val steps =
            c.query(
                "SELECT s.kind, s.actor_id FROM approval_step s JOIN approval_round r ON r.id = s.round_id WHERE r.subject_id = ?",
                id,
            )
        assertEquals(listOf("SUBMIT" to UUID.fromString(caller)), steps.map { it["kind"] to it["actor_id"] })
        val event = auditEvents(c.tenant, "customer.create").single()
        assertEquals(id, event.entityId)
        assertEquals("customer", event.entityType)
        assertTrue(
            event.after!!.contains("CLI-$year-000002") && event.after!!.contains("56781234") && event.after!!.contains("Hotelera"),
            event.after,
        )
    }

    @Test
    fun `TC-CLI-003-04 invalid body, TC-CLI-003-12 no permission`() {
        val c = Company()
        val refused =
            create(
                c.assistant,
                """{"nit":"12-AB","email":"x","creditDays":400,"customerType":"PARTICULAR","status":"ACTIVO","finalConsumer":true,""" +
                    """"exemptionValidUntil":"2026-02-30"}""",
            ).expectError(400, "VALIDATION_FAILED")
        listOf(
            "legalName" to "REQUIRED",
            "segment" to "REQUIRED",
            "nit" to "INVALID_FORMAT",
            "email" to "INVALID_FORMAT",
            "creditDays" to "OUT_OF_RANGE",
            "customerType" to "NOT_ALLOWED_VALUE",
            "status" to "UNKNOWN_FIELD",
            "finalConsumer" to "UNKNOWN_FIELD",
            "exemptionValidUntil" to "INVALID_FORMAT",
        ).forEach { assertTrue(it in refused.fieldErrors(), "$it in ${refused.fieldErrors()}") }
        listOf("CF", "c.f.").forEach { nit ->
            assertEquals(
                setOf("nit" to "NOT_ALLOWED_VALUE"),
                create(c.assistant, body(nit)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
                nit,
            )
        }
        assertEquals(
            setOf("customerType" to "NOT_ALLOWED_VALUE"),
            create(
                c.assistant,
                body(nextNit(), """"customerType":"CONSUMIDOR_FINAL""""),
            ).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(1L, c.query("SELECT last_value FROM number_sequence WHERE type = 'CLI'").single()["last_value"], "no number taken")
        signedIn(c.tenant, READ)
            .post(path, body(nextNit()), mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(CREATE))
    }

    @Test
    fun `TC-CLI-003-05 NIT already used, not a supplier's, also two at once`() {
        val c = Company()
        c.request(nit = "56781234")
        assertEquals(
            setOf("nit" to "NOT_UNIQUE"),
            create(c.assistant, body("5678123-4")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // Leading zeros are not part of the NIT (BR-CLI-002, the user 2026-11-24): the same NIT, and stored without them.
        assertEquals(
            setOf("nit" to "NOT_UNIQUE"),
            create(c.assistant, body("00-5678123-4")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        val zeros = c.request(nit = "0004455667-k")
        c.assistant.get("$path/$zeros").andExpect(jsonPath("$.nit").value("4455667K"))
        listOf("000", "0K", "05", "0CF").forEach { nit ->
            assertEquals(
                setOf("nit" to "INVALID_FORMAT"),
                create(c.assistant, body(nit)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
                nit,
            )
        }
        signedIn(c.tenant, "supplier.read", "supplier.create")
            .post(
                "/api/v1/suppliers",
                """{"legalName":"Proveedor","nit":"11112222","isrRegime":"UTILIDADES","vatRegime":"GENERAL_12"}""",
                mapOf(
                    "Idempotency-Key" to UUID.randomUUID().toString(),
                ),
            ).andExpect(status().isCreated)
        c.request(nit = "11112222") // customers and suppliers are separate masters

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
        // The consumer final 1, then 2, 3, 4 and the winner 5: the refusals took no number.
        c.request().let { c.assistant.get("$path/$it").andExpect(jsonPath("$.code").value("CLI-$year-000006")) }
    }

    @Test
    fun `TC-CLI-003-06 credit terms`() {
        val c = Company()
        assertEquals(
            setOf("creditLimit" to "OUT_OF_RANGE"),
            create(c.assistant, body(nextNit(), """"creditEnabled":true,"creditLimit":0,"creditDays":30"""))
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].params.min").value(1))
                .fieldErrors(),
        )
        assertEquals(
            setOf("creditDays" to "OUT_OF_RANGE"),
            create(c.assistant, body(nextNit(), """"creditEnabled":true,"creditLimit":100"""))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("creditLimit" to "OUT_OF_RANGE"),
            create(c.assistant, body(nextNit(), """"creditEnabled":false,"creditLimit":100"""))
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].params.max").value(0))
                .fieldErrors(),
        )
        create(c.assistant, body(nextNit(), """"creditEnabled":true,"creditLimit":5000000,"creditDays":30"""))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.creditLimit").value(5000000))
            .andExpect(jsonPath("$.creditDays").value(30))
    }

    @Test
    fun `TC-CLI-003-07 exemption needs its document`() {
        val c = Company()
        assertEquals(
            setOf("exemptionDocument" to "REQUIRED", "exemptionValidUntil" to "REQUIRED"),
            create(c.assistant, body(nextNit(), """"vatExempt":true""")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("exemptionValidUntil" to "REQUIRED"),
            create(
                c.assistant,
                body(nextNit(), """"vatExempt":true,"exemptionDocument":"EX-9""""),
            ).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("exemptionValidUntil" to "NOT_ALLOWED_VALUE"),
            create(c.assistant, body(nextNit(), """"vatExempt":false,"exemptionValidUntil":"2027-12-31""""))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        create(c.assistant, body(nextNit(), """"vatExempt":true,"exemptionDocument":"EX-9","exemptionValidUntil":"2027-12-31""""))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.exemptionDocument").value("EX-9"))
            .andExpect(jsonPath("$.exemptionValidUntil").value("2027-12-31"))
    }

    @Test
    fun `TC-CLI-003-08 accounts and dimensions`() {
        val c = Company()
        val chart = c.chart("RECEIVABLES" to "112010102", "SALES" to "411010101")
        TestTenants.asOwner(c.tenant) {
            it.createStatement().executeUpdate("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '112010103'")
        }
        val center = TestDimensions.costCenter(c.tenant, "09", active = false)
        val region = TestDimensions.region(c.tenant, "01")
        val branch = TestDimensions.branch(c.tenant, region, "0101", active = false)
        val refused =
            create(
                c.assistant,
                body(
                    nextNit(),
                    """"receivablesAccountId":"${chart.getValue("112010103")}","salesAccountId":"${chart.getValue("4110101")}",""" +
                        """"costCenterId":"$center","defaultBranchId":"$branch","vatDebitAccountId":"${UUID.randomUUID()}",""" +
                        """"projectId":"${UUID.randomUUID()}"""",
                ),
            ).expectError(400, "VALIDATION_FAILED")
        assertEquals(
            setOf(
                "receivablesAccountId" to "REFERENCE_INACTIVE",
                "salesAccountId" to "REFERENCE_NOT_ALLOWED",
                "costCenterId" to "REFERENCE_INACTIVE",
                "defaultBranchId" to "REFERENCE_INACTIVE",
                "vatDebitAccountId" to "REFERENCE_NOT_FOUND",
                "projectId" to "REFERENCE_NOT_FOUND",
            ),
            refused.fieldErrors(),
        )
        assertEquals(1L, c.query("SELECT last_value FROM number_sequence WHERE type = 'CLI'").single()["last_value"], "no number taken")
        val line = TestDimensions.businessLine(c.tenant, "02")
        val ok = c.request(""""receivablesAccountId":"${chart.getValue("112010101")}","businessLineId":"$line"""")
        c.assistant
            .get("$path/$ok")
            .andExpect(jsonPath("$.receivablesAccount.code").value("112010101"))
            .andExpect(jsonPath("$.receivablesAccount.status").value("ACTIVE"))
            .andExpect(jsonPath("$.businessLine.code").value("02"))
            .andExpect(jsonPath("$.businessLine.active").value(true))
    }

    @Test
    fun `TC-CLI-003-10 the accounts stand beside their role's, the IVA debit account is its role's`() {
        val c = Company()
        val chart = c.chart()

        fun refused(
            field: String,
            code: String,
        ) = assertEquals(
            setOf(field to "REFERENCE_NOT_ALLOWED"),
            create(
                c.assistant,
                body(nextNit(), """"$field":"${chart.getValue(code)}""""),
            ).expectError(400, "VALIDATION_FAILED").fieldErrors(),
            "$field $code",
        )
        // No role set: nothing to be beside.
        refused("receivablesAccountId", "112010102")
        c.role(chart, "RECEIVABLES", "112010102")
        c.role(chart, "SALES", "411010101")
        c.role(chart, "VAT_DEBIT", "211020201")
        c.role(chart, "ISR_WITHHELD", "211020204")
        val beside = c.request(""""receivablesAccountId":"${chart.getValue("112010101")}"""")
        refused("receivablesAccountId", "111010101") // outside the group
        refused("salesAccountId", "411010201") // another group of sales
        refused("vatDebitAccountId", "211020204") // beside, but another role's
        // The IVA debit account is the role's account itself: one beside it is refused (narrowed by the user 2026-11-24).
        refused("vatDebitAccountId", "211020202")
        val vat = c.request(""""vatDebitAccountId":"${chart.getValue("211020201")}","salesAccountId":"${chart.getValue("411010101")}"""")
        c.assistant
            .get("$path/$vat")
            .andExpect(jsonPath("$.vatDebitAccount.code").value("211020201"))
            .andExpect(jsonPath("$.salesAccount.code").value("411010101"))
        // A change (UC-CLI-004) is checked the same way, and nothing is saved.
        val version = c.version(beside)
        val changed =
            c.assistant.patch("$path/$beside", """{"receivablesAccountId":"${chart.getValue("111010101")}"}""", "\"$version\"")
        assertEquals(setOf("receivablesAccountId" to "REFERENCE_NOT_ALLOWED"), changed.expectError(400, "VALIDATION_FAILED").fieldErrors())
        assertEquals(version, c.version(beside))
        val ivaBeside =
            c.assistant.patch(
                "$path/$vat",
                """{"vatDebitAccountId":"${chart.getValue("211020202")}"}""",
                "\"${c.version(vat)}\"",
            )
        assertEquals(setOf("vatDebitAccountId" to "REFERENCE_NOT_ALLOWED"), ivaBeside.expectError(400, "VALIDATION_FAILED").fieldErrors())
    }

    @Test
    fun `TC-CLI-003-11 idempotent replay`() {
        val c = Company()
        val key = UUID.randomUUID().toString()
        val json = body(nextNit())
        val first: String = create(c.assistant, json, key).andExpect(status().isCreated).read("$.id")
        val again: String = create(c.assistant, json, key).andExpect(status().isCreated).read("$.id")
        assertEquals(first, again)
        create(c.assistant, body(nextNit()), key).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(2, c.assistant.get(path).read<Int>("$.page.total"), "the consumer final and one customer")
        assertEquals(2L, c.query("SELECT last_value FROM number_sequence WHERE type = 'CLI'").single()["last_value"], "one number taken")
        c.assistant.post(path, body(nextNit())).expectError(400, "VALIDATION_FAILED")
    }

    // UC-CLI-004

    @Test
    fun `TC-CLI-004-02 a change in place, TC-CLI-004-09 nothing changes`() {
        val c = Company()
        val id = c.active()
        val round = c.roundId(id)
        val before = c.version(id).toInt()
        c
            .patch(id, """{"phone":"2222-0000","customerType":"FUNDACION"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.customerType").value("FUNDACION"))
            .andExpect(jsonPath("$.version").value(before + 1))
        assertEquals(round, c.roundId(id))
        assertEquals(3, c.query("SELECT 1 FROM approval_step WHERE round_id = ?", round).size, "no new step")
        assertTrue(auditEvents(c.tenant, "customer.update").single().after!!.contains("\"restartsApproval\": false"))

        c.assistant
            .patch(
                "$path/$id",
                "{}",
                "\"${before + 1}\"",
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(before + 1))
        c.assistant.patch("$path/$id", """{"phone":"2222-0000"}""", "\"${before + 1}\"").andExpect(jsonPath("$.version").value(before + 1))
        assertEquals(1, auditEvents(c.tenant, "customer.update").size)
        assertEquals(3, c.query("SELECT 1 FROM approval_step WHERE round_id = ?", round).size)
    }

    @Test
    fun `TC-CLI-004-16 the withholding agent mark is a sensitive change, audited (BR-CLI-017, BR-CLI-004)`() {
        val c = Company()
        val id = c.active()
        val before = c.version(id).toInt()
        c.assistant
            .get("$path/$id")
            .andExpect(jsonPath("$.vatWithholdingAgent").value(false))
        c
            .patch(id, """{"vatWithholdingAgent":true}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
            .andExpect(jsonPath("$.vatWithholdingAgent").value(true))
            .andExpect(jsonPath("$.version").value(before + 1))
        assertEquals(listOf("APPROVED", "OPEN"), c.rounds(id), "an approved customer goes back to its approval (BR-CLI-004)")
        val event = auditEvents(c.tenant, "customer.update").single()
        assertTrue(event.after!!.contains("vatWithholdingAgent"), event.after)
        assertTrue(event.after!!.contains("\"restartsApproval\": true"), event.after)
        assertEquals(
            true,
            c.query("SELECT vat_withholding_agent FROM customer WHERE id = ?", UUID.fromString(id)).single()["vat_withholding_agent"],
        )
        c.assistant.patch("$path/$id", """{"vatWithholdingAgent":"si"}""", "\"${before + 1}\"").expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-CLI-004-03 each sensitive field restarts`() {
        val c = Company()
        val chart = c.chart("RECEIVABLES" to "112010102", "SALES" to "411010101", "VAT_DEBIT" to "211020201")
        val region = TestDimensions.region(c.tenant, "01")
        val branch = TestDimensions.branch(c.tenant, region, "0101")
        val center = TestDimensions.costCenter(c.tenant, "01")
        val line = TestDimensions.businessLine(c.tenant, "01")
        val project = TestDimensions.project(c.tenant, "301")
        val caller = c.idOf(c.assistant)
        val changes =
            listOf(
                """"nit":"${nextNit()}"""",
                """"creditEnabled":false""",
                """"creditLimit":200000""",
                """"creditDays":45""",
                """"vatExempt":false""",
                """"exemptionDocument":"EX-2"""",
                """"exemptionValidUntil":"${today.plusYears(2)}"""",
                """"receivablesAccountId":"${chart.getValue("112010101")}"""",
                """"salesAccountId":"${chart.getValue("411010101")}"""",
                """"vatDebitAccountId":"${chart.getValue("211020201")}"""",
                """"defaultBranchId":"$branch"""",
                """"costCenterId":"$center"""",
                """"businessLineId":"$line"""",
                """"projectId":"$project"""",
                // T-AR (BR-CLI-004 as revised): the segment (in place of slice 12d's associate), the employee code and the id kind.
                """"segment":"SOCIO","employeeCode":"${nextCode()}"""",
                """"employeeCode":"${nextCode()}"""",
                """"idKind":"CUI","customerType":"PERSONA","nit":"0101234567890"""",
            )
        changes.forEach { change ->
            val id = c.active(creditExempt)
            c
                .patch(id, "{$change}")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
                .andExpect(jsonPath("$.round.number").value(2))
                .andExpect(jsonPath("$.round.status").value("OPEN"))
                .andExpect(jsonPath("$.round.submittedBy.id").value(caller))
            assertEquals(listOf("APPROVED", "OPEN"), c.rounds(id), change)
        }
        val events = auditEvents(c.tenant, "customer.update")
        assertEquals(changes.size, events.size)
        assertTrue(events.all { it.after!!.contains("\"restartsApproval\": true") })
        assertTrue(events[7].after!!.contains("112010101"), "an account is named by its code: ${events[7].after}")
    }

    @Test
    fun `TC-CLI-004-04 the fiscal mark - on restarts, off does not, the NIT clears it`() {
        val c = Company()
        val off = c.active()
        c
            .patch(off, """{"fiscalVerified":false}""")
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.fiscalVerified").value(false))
            .andExpect(jsonPath("$.round.number").value(1))
        c
            .patch(off, """{"fiscalVerified":true}""")
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.fiscalVerified").value(true))
            .andExpect(jsonPath("$.round.number").value(2))
        val nit = c.active()
        c
            .patch(nit, """{"nit":"${nextNit()}"}""")
            .andExpect(jsonPath("$.fiscalVerified").value(false))
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
        val again = c.active()
        c
            .patch(again, """{"nit":"${nextNit()}","fiscalVerified":true}""")
            .andExpect(jsonPath("$.fiscalVerified").value(true))
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
        val inactive = c.active()
        c.patch(inactive, """{"fiscalVerified":false}""").andExpect(status().isOk)
        c.stop(inactive, "INACTIVO").andExpect(status().isOk)
        c
            .patch(inactive, """{"fiscalVerified":true}""")
            .expectError(409, "CLI_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("INACTIVO"))
    }

    @Test
    fun `TC-CLI-004-14 a change of the legal name clears the fiscal mark in place`() {
        // BR-CLI-011 as revised by the user on 2026-11-24: the legal name clears "perfil fiscal verificado" like the NIT; the name is
        // not sensitive, so the customer stays ACTIVO; marking it again in the same change is switching it on, which is (BR-CLI-004).
        val c = Company()
        val cleared = c.active()
        val round = c.roundId(cleared)
        c
            .patch(cleared, """{"legalName":"Nombre corregido, S.A."}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.fiscalVerified").value(false))
            .andExpect(jsonPath("$.status").value("ACTIVO"))
        assertEquals(round, c.roundId(cleared), "no new round")
        assertTrue(auditEvents(c.tenant, "customer.update").single().after!!.contains("\"restartsApproval\": false"))
        val kept = c.active()
        c
            .patch(kept, """{"legalName":"Otro nombre, S.A.","fiscalVerified":true}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.fiscalVerified").value(true))
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
        // The trade name is not what the RTU names: the mark stays.
        val trade = c.active()
        c.patch(trade, """{"tradeName":"Otro comercial"}""").andExpect(jsonPath("$.fiscalVerified").value(true))
        // A stopped customer's name changes in place too, clearing the mark.
        val inactive = c.active()
        c.stop(inactive, "INACTIVO").andExpect(status().isOk)
        c
            .patch(inactive, """{"legalName":"Inactivo renombrado, S.A."}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.fiscalVerified").value(false))
            .andExpect(jsonPath("$.status").value("INACTIVO"))
    }

    @Test
    fun `TC-CLI-004-05 edit during a round binds the editor`() {
        val c = Company()
        val editor = signedIn(c.tenant, READ, UPDATE, REVIEW)
        val id = c.request()
        val round = c.roundId(id)
        c.patch(id, """{"phone":"5555-0000"}""", by = editor).andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
        assertEquals(round, c.roundId(id))
        c
            .validate(id, by = editor)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("EDITOR"))
            .andExpect(jsonPath("$.params.step").value("VALIDATE"))
        assertEquals(
            listOf("SUBMIT", "EDIT"),
            c.query("SELECT kind FROM approval_step WHERE round_id = ? ORDER BY occurred_at, id", round).map { it["kind"] },
        )
    }

    @Test
    fun `TC-CLI-004-06 sensitive change during a round, TC-CLI-004-07 rejected customer resubmitted`() {
        val c = Company()
        val id = c.request(""""creditEnabled":true,"creditLimit":100000,"creditDays":30""")
        c.validate(id).andExpect(status().isOk)
        c
            .patch(id, """{"creditDays":10}""")
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
        assertEquals(listOf("SUPERSEDED", "OPEN"), c.rounds(id))

        val rejected = c.request()
        c.reviewer.post("$path/$rejected/reject", """{"reason":"Falta RTU"}""", ifMatch(c.version(rejected))).andExpect(status().isOk)
        c
            .patch(rejected, """{"address":"Corregida"}""")
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
        assertTrue(auditEvents(c.tenant, "customer.update").last().after!!.contains("\"restartsApproval\": true"))
    }

    @Test
    fun `TC-CLI-004-08 stale and missing If-Match, TC-CLI-004-10 not found, code, status and the flag refused`() {
        val a = Company()
        val id = a.request()
        a.assistant.patch("$path/$id", """{"phone":"1"}""", "\"1\"").andExpect(status().isOk)
        a.assistant
            .patch("$path/$id", """{"phone":"2"}""", "\"1\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))
        a.assistant.patch("$path/$id", """{"phone":"2"}""").expectError(428, "VERSION_REQUIRED")
        // E1 (no test case of its own): a reader cannot change it.
        signedIn(a.tenant, READ)
            .patch("$path/$id", """{"phone":"2"}""", "\"2\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(UPDATE))
        assertEquals(1, auditEvents(a.tenant, "customer.update").size)
        val b = Company()
        b.assistant.patch("$path/$id", """{"phone":"3"}""", "\"2\"").expectError(404, "RESOURCE_NOT_FOUND")
        listOf(
            """{"code":"CLI-2026-000009"}""" to "code",
            """{"status":"ACTIVO"}""" to "status",
            """{"finalConsumer":true}""" to "finalConsumer",
        ).forEach { (json, field) ->
            assertEquals(
                setOf(field to "UNKNOWN_FIELD"),
                a.assistant
                    .patch("$path/$id", json, "\"2\"")
                    .expectError(400, "VALIDATION_FAILED")
                    .fieldErrors(),
            )
        }
        a.assistant
            .get("$path/$id")
            .andExpect(jsonPath("$.phone").value("1"))
            .andExpect(jsonPath("$.version").value(2))
    }

    @Test
    fun `TC-CLI-004-11 a stopped customer keeps its stop`() {
        val c = Company()
        listOf("INACTIVO", "BLOQUEADO").forEach { stop ->
            val id = c.active()
            c.stop(id, stop).andExpect(status().isOk)
            c
                .patch(id, """{"creditEnabled":true,"creditLimit":100,"creditDays":1}""")
                .expectError(409, "CLI_STATUS_INVALID")
                .andExpect(jsonPath("$.params.status").value(stop))
            c.patch(id, """{"phone":"2"}""").andExpect(jsonPath("$.status").value(stop)).andExpect(jsonPath("$.phone").value("2"))
        }
    }

    @Test
    fun `TC-CLI-004-12 the merged record is checked`() {
        val c = Company()
        val cash = c.active()
        assertEquals(
            setOf("creditLimit" to "OUT_OF_RANGE", "creditDays" to "OUT_OF_RANGE"),
            c.patch(cash, """{"creditEnabled":true}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        c
            .patch(cash, """{"creditEnabled":true,"creditLimit":100000,"creditDays":15}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
        val exempt = c.active(creditExempt)
        assertEquals(
            setOf("exemptionDocument" to "REQUIRED"),
            c.patch(exempt, """{"exemptionDocument":null}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        c
            .patch(exempt, """{"vatExempt":false}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.vatExempt").value(false))
            .andExpect(jsonPath("$.exemptionDocument").isEmpty)
            .andExpect(jsonPath("$.exemptionValidUntil").isEmpty)
        // A3: credit switched off zeroes the limit and the days.
        val credit = c.active(creditExempt)
        c
            .patch(credit, """{"creditEnabled":false}""")
            .andExpect(jsonPath("$.creditLimit").value(0))
            .andExpect(jsonPath("$.creditDays").value(0))
    }

    @Test
    fun `TC-CLI-004-13 the consumer final`() {
        val c = Company()
        val id = c.finalConsumer
        c
            .patch(id, """{"phone":"2300-0000","tradeName":"Mostrador"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.round").isEmpty)
            .andExpect(jsonPath("$.phone").value("2300-0000"))
        val version = c.version(id)
        c
            .patch(id, """{"nit":"1234567"}""")
            .expectError(409, "CLI_FINAL_CONSUMER_FIXED")
            .andExpect(jsonPath("$.params.fields").value(contains("nit")))
        c
            .patch(id, """{"creditEnabled":true,"creditLimit":100,"creditDays":1}""")
            .expectError(409, "CLI_FINAL_CONSUMER_FIXED")
            .andExpect(jsonPath("$.params.fields").value(contains("creditEnabled", "creditLimit", "creditDays")))
        c
            .patch(id, """{"salesAccountId":"${UUID.randomUUID()}","legalName":"X"}""")
            .expectError(409, "CLI_FINAL_CONSUMER_FIXED")
            .andExpect(jsonPath("$.params.fields").value(contains("legalName", "salesAccountId")))
        // T-AR (BR-CLI-013, BR-CLI-007 as revised): its segment PUBLICO is fixed, and the database refuses a change too.
        c
            .patch(id, """{"segment":"SOCIO","employeeCode":"E-9"}""")
            .expectError(409, "CLI_FINAL_CONSUMER_FIXED")
            .andExpect(jsonPath("$.params.fields").value(contains("segment", "employeeCode")))
        // Slice 14f (BR-CLI-017): the consumer final is never a withholding agent.
        c
            .patch(id, """{"vatWithholdingAgent":true}""")
            .expectError(409, "CLI_FINAL_CONSUMER_FIXED")
            .andExpect(jsonPath("$.params.fields").value(contains("vatWithholdingAgent")))
        assertEquals(version, c.version(id), "nothing changed by the refusals")
        assertEquals(1, auditEvents(c.tenant, "customer.update").size)
        assertEquals(0, c.query("SELECT 1 FROM approval_round WHERE subject_id = ?", UUID.fromString(id)).size)
    }

    // UC-CLI-005

    @Test
    fun `TC-CLI-005-02 validated, TC-CLI-005-05 wrong status`() {
        val c = Company()
        val id = c.request()
        val requester = c.idOf(c.assistant)
        val reviewer = c.idOf(c.reviewer)
        c
            .validate(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("PENDIENTE_APROBACION"))
            .andExpect(jsonPath("$.round.validatedBy.id").value(reviewer))
            .andExpect(jsonPath("$.version").value(2))
        assertEquals(
            listOf("SUBMIT" to UUID.fromString(requester), "VALIDATE" to UUID.fromString(reviewer)),
            c.query("SELECT kind, actor_id FROM approval_step WHERE round_id = ? ORDER BY occurred_at, id", c.roundId(id)).map {
                it["kind"] to it["actor_id"]
            },
        )
        assertEquals(1, auditEvents(c.tenant, "customer.validate").size)
        val active = c.active()
        listOf(active, c.finalConsumer).forEach {
            c.validate(it).expectError(409, "CLI_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("ACTIVO"))
        }
    }

    @Test
    fun `TC-CLI-005-03 not qualified`() {
        val c = Company()
        // The exemption ended yesterday and the mark is off; the business date comes from the application's clock.
        val expired =
            create(
                c.assistant,
                """{"legalName":"Fundación Sin Requisitos","nit":"${nextNit()}","segment":"INSTITUCIONAL","vatExempt":true,""" +
                    """"exemptionDocument":"EX-3",""" +
                    """"exemptionValidUntil":"${today.minusDays(1)}"}""",
            ).andExpect(status().isCreated).read<String>("$.id")
        c
            .validate(expired)
            .expectError(422, "CLI_NOT_QUALIFIED")
            .andExpect(jsonPath("$.params.missing").value(contains("FISCAL_VERIFIED", "EXEMPTION_EXPIRED")))
        val lastDay = c.request(""""vatExempt":true,"exemptionDocument":"EX-4","exemptionValidUntil":"$today"""")
        c.validate(lastDay).andExpect(status().isOk)
    }

    @Test
    fun `TC-CLI-005-04 submitter cannot validate, TC-CLI-005-06 stale version, no permission, not found`() {
        val c = Company()
        val own = c.request(by = c.admin)
        c
            .validate(own, by = c.admin)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.assistant
            .get(
                "$path/$own",
            ).andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.version").value(1))
        val id = c.request()
        c.reviewer.post("$path/$id/validate", null, ifMatch("0")).expectError(412, "VERSION_CONFLICT")
        c.assistant
            .post("$path/$id/validate", null, ifMatch("1"))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(REVIEW))
        Company().reviewer.post("$path/$id/validate", null, ifMatch("1")).expectError(404, "RESOURCE_NOT_FOUND")
        c.reviewer.post("$path/$id/validate").expectError(428, "VERSION_REQUIRED")
    }

    // UC-CLI-006

    @Test
    fun `TC-CLI-006-02 approved, TC-CLI-006-04 wrong status, TC-CLI-006-05 stale version, no permission`() {
        val c = Company()
        val id = c.request()
        c.approve(id).expectError(409, "CLI_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("PENDIENTE_VALIDACION"))
        c.validate(id).andExpect(status().isOk)
        c.manager.post("$path/$id/approve", null, ifMatch("0")).expectError(412, "VERSION_CONFLICT")
        c.reviewer
            .post("$path/$id/approve", null, ifMatch(c.version(id)))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(APPROVE))
        c
            .approve(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.round.status").value("APPROVED"))
        assertTrue(c.query("SELECT closed_at FROM approval_round WHERE id = ?", c.roundId(id)).single()["closed_at"] != null)
        assertEquals(1, auditEvents(c.tenant, "customer.approve").size)
    }

    @Test
    fun `TC-CLI-006-07 final approval checks the qualification again`() {
        // UC-CLI-006 E5 (security review of 7a, L2): the mark switched off in place during the round, or cleared by a change of the
        // legal name, and an exemption that ended after the validation stop the approval before its step is written.
        val c = Company()
        listOf("""{"fiscalVerified":false}""", """{"legalName":"Nombre nuevo, S.A."}""").forEach { change ->
            val id = c.request()
            c.validate(id).andExpect(status().isOk)
            c.patch(id, change).andExpect(status().isOk).andExpect(jsonPath("$.status").value("PENDIENTE_APROBACION"))
            c.approve(id).expectError(422, "CLI_NOT_QUALIFIED").andExpect(jsonPath("$.params.missing").value(contains("FISCAL_VERIFIED")))
            assertEquals(listOf("OPEN"), c.rounds(id))
            assertTrue(c.query("SELECT 1 FROM approval_step WHERE round_id = ? AND kind = 'APPROVE'", c.roundId(id)).isEmpty())
        }
        val lastDay = c.request(""""vatExempt":true,"exemptionDocument":"EX-5","exemptionValidUntil":"$today"""")
        c.validate(lastDay).andExpect(status().isOk)
        // The next day the exemption has ended; the sessions of yesterday have too, so a new approver signs in.
        clock.advance(Duration.ofDays(1))
        val approver = signedIn(c.tenant, READ, APPROVE)
        val version = approver.get("$path/$lastDay").read<Int>("$.version").toString()
        approver
            .post("$path/$lastDay/approve", null, ifMatch(version))
            .expectError(422, "CLI_NOT_QUALIFIED")
            .andExpect(jsonPath("$.params.missing").value(contains("EXEMPTION_EXPIRED")))
        assertEquals(listOf("OPEN"), c.rounds(lastDay))
        assertTrue(auditEvents(c.tenant, "customer.approve").isEmpty())
    }

    /** What the approval engine's read of the open rounds counts for [person] at [next] (slice 11a-2, UC-REP-004's lines). */
    private fun Company.pendingFor(
        person: TestClient,
        next: StepKind,
    ): PendingCount =
        tenantTransaction
            .execute(tenant) { approvals.open(setOf(SubjectType.CUSTOMER), UUID.fromString(idOf(person))) }
            .pending(SubjectType.CUSTOMER, next)

    /**
     * `approval.api.Approvals.open` (slice 11a-2, for UC-REP-004's customer lines): the round a person may take at its step is the one
     * the endpoints accept from them, and the ones it leaves out are refused for segregation (BR-APR-002): the submitter, an editor,
     * and at the final approval the validator.
     */
    @Test
    fun `the open rounds a person may take are the steps the customer endpoints accept from them`() {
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

    /** The list's row of [id] as [by] sees it (UC-CLI-001), `barred` and `round` included. */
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
    fun `TC-CLI-001-11 barred marks what segregation keeps the session from, the server still refuses`() {
        val c = Company()
        val submitter = c.admin
        val editor = signedIn(c.tenant, READ, UPDATE, REVIEW, APPROVE)
        val validator = signedIn(c.tenant, READ, REVIEW, APPROVE)
        val id = c.request(by = submitter)
        editor.patch("$path/$id", """{"phone":"1"}""", "\"${c.version(id)}\"").andExpect(status().isOk)

        assertEquals("SUBMITTER", row(submitter, id).barredRole())
        assertEquals("EDITOR", row(editor, id).barredRole())
        assertNull(row(validator, id).barredRole())
        assertNull(row(c.reviewer, id).barredRole())
        assertNull(row(c.assistant, id).barredRole(), "no permission to validate: the missing action says so, not a bar")
        assertNull(row(c.manager, id).barredRole(), "the approver cannot validate: not a bar of segregation")
        assertNull(row(validator, c.finalConsumer).barredRole(), "the consumer final has no round")
        val round = row(validator, id)["round"] as Map<*, *>
        assertEquals(c.idOf(submitter), (round["submittedBy"] as Map<*, *>)["id"])
        assertEquals("Usuario de prueba", (round["submittedBy"] as Map<*, *>)["name"])
        assertNull(round["validatedBy"])
        assertNotNull(round["submittedAt"], "the instant the round was opened")
        assertEquals(round["submittedAt"], row(validator, id)["waitingSince"])
        c.validate(id, by = submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.validate(id, by = editor).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.validate(id, by = validator).andExpect(status().isOk)

        assertEquals("SUBMITTER", row(submitter, id).barredRole())
        assertEquals("EDITOR", row(editor, id).barredRole())
        assertEquals("VALIDATOR", row(validator, id).barredRole())
        assertNull(row(c.manager, id).barredRole())
        assertNull(row(c.reviewer, id).barredRole(), "the reviewer cannot approve: no permission, no bar")
        assertEquals(c.idOf(validator), ((row(c.manager, id)["round"] as Map<*, *>)["validatedBy"] as Map<*, *>)["id"])
        c.approve(id, by = validator).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("VALIDATOR"))
        c.approve(id, by = c.manager).andExpect(status().isOk)

        assertNull(row(submitter, id).barredRole())
        assertNull(row(validator, id)["waitingSince"])
        assertNotNull((row(validator, id)["round"] as Map<*, *>)["submittedAt"])
    }

    @Test
    fun `TC-CLI-006-03 three people`() {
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
            .approve(validatedByAdmin, by = c.admin)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("VALIDATOR"))

        val edited = c.request()
        c.validate(edited).andExpect(status().isOk)
        c.patch(edited, """{"phone":"1"}""", by = c.admin).andExpect(jsonPath("$.status").value("PENDIENTE_APROBACION"))
        c.approve(edited, by = c.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.approve(edited).andExpect(status().isOk)
    }

    // UC-CLI-007

    @Test
    fun `TC-CLI-007-02 rejected at review, TC-CLI-007-03 rejected at approval`() {
        val c = Company()
        val id = c.request()
        c.reviewer
            .post("$path/$id/reject", """{"reason":"La constancia de exención no corresponde al NIT."}""", ifMatch(c.version(id)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("RECHAZADO"))
            .andExpect(jsonPath("$.round.status").value("REJECTED"))
        assertEquals(
            "La constancia de exención no corresponde al NIT.",
            c.query("SELECT reason FROM approval_step WHERE kind = 'REJECT'").single()["reason"],
        )
        val event = auditEvents(c.tenant, "customer.reject").single()
        assertEquals("WARNING", event.severity)
        assertTrue(event.after!!.contains("constancia"))

        val later = c.request()
        c.validate(later).andExpect(status().isOk)
        c.manager
            .post("$path/$later/reject", """{"reason":"No conviene"}""", ifMatch(c.version(later)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("RECHAZADO"))
    }

    @Test
    fun `TC-CLI-007-04 permission by status, TC-CLI-007-05 no reason, own request, TC-CLI-007-06 wrong status, stale version`() {
        val c = Company()
        val review = c.request()
        val reader = signedIn(c.tenant, READ)
        listOf(review, UUID.randomUUID().toString()).forEach {
            reader
                .post("$path/$it/reject", """{"reason":"x"}""", ifMatch("1"))
                .expectError(403, "AUTH_FORBIDDEN")
                .andExpect(jsonPath("$.params.permission").value(REVIEW))
        }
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
        c.assistant.get("$path/$review").andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))

        listOf("{}", """{"reason":"  "}""", """{"reason":null}""").forEach {
            assertEquals(
                setOf("reason" to "REQUIRED"),
                c.reviewer
                    .post("$path/$review/reject", it, ifMatch(c.version(review)))
                    .expectError(400, "VALIDATION_FAILED")
                    .fieldErrors(),
            )
        }
        val ownReviewer = signedIn(c.tenant, READ, CREATE, REVIEW)
        val own = c.request(by = ownReviewer)
        ownReviewer
            .post("$path/$own/reject", """{"reason":"x"}""", ifMatch(c.version(own)))
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.step").value("REJECT"))

        val active = c.active()
        c.reviewer.post("$path/$active/reject", """{"reason":"x"}""", ifMatch(c.version(active))).expectError(409, "CLI_STATUS_INVALID")
        c.reviewer.post("$path/$review/reject", """{"reason":"x"}""", ifMatch("0")).expectError(412, "VERSION_CONFLICT")
    }

    // UC-CLI-008

    @Test
    fun `TC-CLI-008-02 deactivated and blocked, no holder`() {
        val c = Company()
        val manager = c.idOf(c.manager)
        val inactive = c.active()
        c.manager
            .post("$path/$inactive/stop", """{"status":"INACTIVO","reason":"Sin ventas"}""", ifMatch(c.version(inactive)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("INACTIVO"))
            .andExpect(jsonPath("$.stopReason").value("Sin ventas"))
            .andExpect(jsonPath("$.stoppedBy").value(manager))
            .andExpect(jsonPath("$.stoppedAt").isNotEmpty)
        val blocked = c.active()
        c.manager
            .post("$path/$blocked/stop", """{"status":"BLOQUEADO","reason":"Cheques rechazados"}""", ifMatch(c.version(blocked)))
            .andExpect(jsonPath("$.status").value("BLOQUEADO"))
        val events = auditEvents(c.tenant, "customer.stop")
        assertEquals(listOf("WARNING", "WARNING"), events.map { it.severity })
        assertTrue(events.last().after!!.contains("BLOQUEADO") && events.last().after!!.contains("Cheques"))
    }

    @Test
    fun `TC-CLI-008-03 invalid body, wrong status, TC-CLI-008-04 stale version, no permission, not found`() {
        val c = Company()
        val active = c.active()
        assertEquals(
            setOf("reason" to "REQUIRED", "status" to "NOT_ALLOWED_VALUE"),
            c.manager
                .post(
                    "$path/$active/stop",
                    """{"status":"BAJA"}""",
                    ifMatch(c.version(active)),
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("reason" to "REQUIRED"),
            c.manager
                .post(
                    "$path/$active/stop",
                    """{"status":"INACTIVO"}""",
                    ifMatch(c.version(active)),
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        val pending = c.request()
        c
            .stop(
                pending,
                "INACTIVO",
            ).expectError(409, "CLI_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("PENDIENTE_VALIDACION"))
        c.manager.post("$path/$active/stop", """{"status":"INACTIVO","reason":"x"}""", ifMatch("0")).expectError(412, "VERSION_CONFLICT")
        c
            .stop(active, "INACTIVO", by = c.reviewer)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(BLOCK))
        Company()
            .manager
            .post(
                "$path/$active/stop",
                """{"status":"INACTIVO","reason":"x"}""",
                ifMatch("3"),
            ).expectError(404, "RESOURCE_NOT_FOUND")
        c.assistant.get("$path/$active").andExpect(jsonPath("$.status").value("ACTIVO"))
    }

    // UC-CLI-009

    @Test
    fun `TC-CLI-009-02 from INACTIVO at once, TC-CLI-009-03 from BLOQUEADO through approval`() {
        val c = Company()
        val inactive = c.active()
        c.stop(inactive, "INACTIVO").andExpect(status().isOk)
        val round = c.roundId(inactive)
        c.manager
            .post("$path/$inactive/reactivate", null, ifMatch(c.version(inactive)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACTIVO"))
            .andExpect(jsonPath("$.stopReason").isEmpty)
            .andExpect(jsonPath("$.stoppedAt").isEmpty)
            .andExpect(jsonPath("$.stoppedBy").isEmpty)
        assertEquals(round, c.roundId(inactive), "no new round")
        val event = auditEvents(c.tenant, "customer.reactivate").single()
        assertTrue(event.before!!.contains("INACTIVO") && event.after!!.contains("ACTIVO"))

        val blocked = c.active()
        c.stop(blocked, "BLOQUEADO").andExpect(status().isOk)
        val manager = c.idOf(c.manager)
        c.manager
            .post("$path/$blocked/reactivate", null, ifMatch(c.version(blocked)))
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
            .andExpect(jsonPath("$.round.submittedBy.id").value(manager))
            .andExpect(jsonPath("$.stopReason").isEmpty)
        val reviewingManager = signedIn(c.tenant, READ, REVIEW, BLOCK)
        val other = c.active()
        c.stop(other, "BLOQUEADO").andExpect(status().isOk)
        reviewingManager.post("$path/$other/reactivate", null, ifMatch(c.version(other))).andExpect(status().isOk)
        c
            .validate(other, by = reviewingManager)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        assertEquals(listOf("APPROVED", "OPEN"), c.rounds(blocked))
    }

    @Test
    fun `TC-CLI-009-04 wrong status, TC-CLI-009-05 stale version, no permission, not found`() {
        val c = Company()
        val pending = c.request()
        val rejected = c.request()
        c.reviewer.post("$path/$rejected/reject", """{"reason":"x"}""", ifMatch(c.version(rejected))).andExpect(status().isOk)
        val active = c.active()
        listOf(pending, rejected, active, c.finalConsumer).forEach {
            c.manager.post("$path/$it/reactivate", null, ifMatch(c.version(it))).expectError(409, "CLI_STATUS_INVALID")
        }
        c.stop(active, "INACTIVO").andExpect(status().isOk)
        c.manager.post("$path/$active/reactivate", null, ifMatch("0")).expectError(412, "VERSION_CONFLICT")
        c.assistant
            .post("$path/$active/reactivate", null, ifMatch(c.version(active)))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(BLOCK))
        Company().manager.post("$path/$active/reactivate", null, ifMatch("1")).expectError(404, "RESOURCE_NOT_FOUND")
    }
}
