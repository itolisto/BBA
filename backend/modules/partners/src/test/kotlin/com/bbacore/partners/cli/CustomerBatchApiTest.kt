package com.bbacore.partners.cli

import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * UC-CLI-010..012 and UC-CLI-016..018: the associates' roster batch (BR-CLI-014). Every name, code and document here is invented: never an associate's
 * from the prototype.
 */
class CustomerBatchApiTest : CustomerTestBase() {
    private val batches = "/api/v1/customer-batches"

    private var cuis = 9_900_000_000_000L

    /** A CUI of 13 digits (synthetic). */
    private fun nextCui(): String = (cuis++).toString()

    /** A roster row: a verified person by CUI on cash, unless [fields] says otherwise. */
    private fun row(
        code: String = nextCode(),
        cui: String = nextCui(),
        fields: String = "",
        name: String = "Persona $code Ejemplo",
    ): String =
        """{"employeeCode":"$code","legalName":"$name","idKind":"CUI","nit":"$cui","fiscalVerified":true""" +
            (if (fields.isEmpty()) "" else ",$fields") + "}"

    private fun Company.load(
        rows: List<String>,
        by: TestClient = assistant,
        label: String = "Planilla de prueba",
        key: String = UUID.randomUUID().toString(),
    ): ResultActions = by.post(batches, """{"sourceLabel":"$label","rows":[${rows.joinToString(",")}]}""", mapOf("Idempotency-Key" to key))

    /** A batch of [count] fresh rows loaded by the assistant; its id. */
    private fun Company.batch(count: Int = 3): String = load((1..count).map { row() }).andExpect(status().isCreated).read("$.id")

    private fun Company.token(batch: String): String =
        assistant
            .get("$batches/$batch")
            .andReturn()
            .response
            .getHeader("ETag")!!

    private fun Company.members(batch: String): List<Map<String, Any?>> = assistant.get("$batches/$batch").read("$.members")

    private fun Company.decide(
        batch: String,
        action: String,
        by: TestClient,
        body: String? = null,
        ifMatch: String = token(batch),
    ): ResultActions = by.post("$batches/$batch/$action", body, mapOf("If-Match" to ifMatch))

    // UC-CLI-010

    @Test
    fun `TC-CLI-010-02 loaded`() {
        val c = Company()
        val loaded =
            c
                .load(
                    listOf(
                        row(code = "E-1", fields = """"creditLimit":300000,"creditDays":30"""),
                        """{"employeeCode":"E-2","legalName":"Otra Persona Ejemplo","nit":"${nextNit()}","fiscalVerified":true}""",
                        row(code = "E-3", fields = """"fiscalVerified":false""").replace(""""fiscalVerified":true,""", ""),
                    ),
                ).andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
        val id = loaded.read<String>("$.id")
        assertEquals(3, loaded.read<Int>("$.rowCount"))
        assertEquals(3, loaded.read<Int>("$.atValidation"))
        assertEquals(3, loaded.read<Int>("$.counts.pendingValidation"))
        assertTrue("\"members\"" !in loaded.body(), "the load answers the batch without its members")

        val rows =
            c.query(
                "SELECT employee_code, segment, customer_type, status, id_kind, credit_enabled, credit_limit, credit_days, " +
                    "fiscal_verified, batch_id, current_round_id FROM customer WHERE batch_id = ? ORDER BY employee_code",
                UUID.fromString(id),
            )
        assertEquals(listOf("E-1", "E-2", "E-3"), rows.map { it["employee_code"] })
        rows.forEach {
            assertEquals("SOCIO", it["segment"])
            assertEquals("PERSONA", it["customer_type"])
            assertEquals("PENDIENTE_VALIDACION", it["status"])
        }
        assertEquals(listOf("CUI", "NIT", "CUI"), rows.map { it["id_kind"] })
        assertEquals(listOf(true, false, false), rows.map { it["credit_enabled"] }, "credit only with a limit and days")
        assertEquals(300000L, rows[0]["credit_limit"])
        assertEquals(listOf(true, true, false), rows.map { it["fiscal_verified"] })
        val assistantId = UUID.fromString(c.idOf(c.assistant))
        rows.forEach { member ->
            val steps = c.query("SELECT kind, actor_id FROM approval_step WHERE round_id = ?", member["current_round_id"])
            assertEquals(listOf("SUBMIT" to assistantId), steps.map { it["kind"] to it["actor_id"] }, "round 1, submitted by the loader")
        }
        val audit =
            c.query(
                "SELECT action, count(*) AS n FROM audit_event WHERE action IN ('customer.create', 'customer_batch.create') GROUP BY action",
            )
        assertEquals(mapOf("customer.create" to 3L, "customer_batch.create" to 1L), audit.associate { it["action"] to it["n"] })
        val member = c.assistant.get("$path/${c.members(id).first()["id"]}").read<String>("$.batchId")
        assertEquals(id, member, "UC-CLI-002 names the batch")
    }

    @Test
    fun `TC-CLI-010-03 invalid rows refuse the batch`() {
        val c = Company()
        val refused =
            c
                .load(
                    listOf(
                        """{"employeeCode":"E-1","idKind":"CUI","nit":"${nextCui()}"}""",
                        row(cui = "123456789012"),
                        row(fields = """"segment":"EMPLEADO""""),
                    ),
                ).andExpect(status().isBadRequest)
                .fieldErrors()
        assertTrue("rows[0].legalName" to "REQUIRED" in refused, "$refused")
        assertTrue("rows[1].nit" to "INVALID_FORMAT" in refused, "$refused")
        assertTrue("rows[2].segment" to "UNKNOWN_FIELD" in refused, "$refused")
        // The body's checks refuse first; the record's (BR-CLI-003) only on a well-formed body, still by row.
        val terms = c.load(listOf(row(), row(fields = """"creditLimit":100000"""))).andExpect(status().isBadRequest).fieldErrors()
        assertTrue(terms.isNotEmpty() && terms.all { it.first.startsWith("rows[1].") }, "$terms")
        assertEquals(0L, c.query("SELECT count(*) AS n FROM customer_batch").single()["n"])
        assertEquals(1L, c.query("SELECT count(*) AS n FROM customer").single()["n"], "the consumer final only")
    }

    @Test
    fun `TC-CLI-010-04 repeats refuse the batch`() {
        val c = Company()
        c.load(listOf(row(code = "E-9"))).andExpect(status().isCreated)
        val cui = nextCui()
        val refused =
            c
                .load(
                    listOf(
                        row(code = "E-1"),
                        row(code = "E-1"),
                        row(code = "E-9"),
                        row(code = "E-4", cui = cui),
                        row(code = "E-5", cui = "${cui.substring(0, 4)}-${cui.substring(4)}"),
                    ),
                ).andExpect(status().isBadRequest)
                .fieldErrors()
        assertEquals(
            setOf(
                "rows[1].employeeCode" to "NOT_UNIQUE",
                "rows[2].employeeCode" to "NOT_UNIQUE",
                "rows[4].nit" to "NOT_UNIQUE",
            ),
            refused,
        )
        assertEquals(1L, c.query("SELECT count(*) AS n FROM customer_batch").single()["n"])
    }

    @Test
    fun `TC-CLI-010-05 limits, key and permission`() {
        val c = Company()
        assertTrue("rows" to "TOO_SHORT" in c.load(emptyList()).andExpect(status().isBadRequest).fieldErrors())
        assertTrue("rows" to "TOO_LONG" in c.load((1..501).map { row() }).andExpect(status().isBadRequest).fieldErrors())
        assertTrue("sourceLabel" to "REQUIRED" in c.load(listOf(row()), label = "").andExpect(status().isBadRequest).fieldErrors())
        val key = UUID.randomUUID().toString()
        val rows = listOf(row())
        val first = c.load(rows, key = key).andExpect(status().isCreated).read<String>("$.id")
        val again = c.load(rows, key = key).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, again, "the stored answer")
        assertEquals(1L, c.query("SELECT count(*) AS n FROM customer_batch").single()["n"])
        c.load(listOf(row()), by = c.reviewer).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-CLI-010-06 the database keeps the batch`() {
        val c = Company()
        val batch = c.batch(1)
        val member = c.members(batch).single()["id"]
        assertTrue(asApp(c.tenant, "UPDATE customer_batch SET source_label = 'x' WHERE id = '$batch'").isFailure, "no update grant")
        assertTrue(asApp(c.tenant, "UPDATE customer SET batch_id = NULL WHERE id = '$member'").isFailure, "no update grant on batch_id")
        assertEquals("23514", owner(c.tenant, "UPDATE customer_batch SET source_label = 'x' WHERE id = '$batch'"), "frozen")
        assertNotNull(owner(c.tenant, "DELETE FROM customer_batch WHERE id = '$batch'"))
        assertEquals("23514", owner(c.tenant, "UPDATE customer SET batch_id = NULL, version = version + 1 WHERE id = '$member'"))
        val lone = UUID.randomUUID()
        assertEquals(
            "23514",
            owner(
                c.tenant,
                "INSERT INTO customer_batch (id, tenant_id, source_label, row_count) VALUES ('$lone', '${c.tenant}', 'Sola', 1)",
            ),
            "a batch of no member is refused at commit",
        )
        val other = UUID.randomUUID()
        assertEquals(
            "23514",
            owner(
                c.tenant,
                "INSERT INTO customer_batch (id, tenant_id, source_label, row_count) VALUES ('$other', '${c.tenant}', 'Otra', 1); " +
                    "INSERT INTO customer (tenant_id, code, status, legal_name, nit, segment, customer_type, batch_id) " +
                    "VALUES ('${c.tenant}', 'CLI-X', 'PENDIENTE_VALIDACION', 'X', '1', 'EMPLEADO', 'PERSONA', '$other')",
            ),
            "a member is a SOCIO person",
        )
        assertEquals(
            "23514",
            owner(
                c.tenant,
                "INSERT INTO customer (tenant_id, code, status, legal_name, nit, segment, customer_type, batch_id) " +
                    "VALUES ('${c.tenant}', 'CLI-Y', 'PENDIENTE_VALIDACION', 'Y', '2', 'SOCIO', 'PERSONA', '$batch')",
            ),
            "only into a batch of its own transaction",
        )
    }

    @Test
    fun `TC-CLI-010-07 and TC-CLI-012-07 500 rows`() {
        val c = Company()
        val batch = c.load((1..500).map { row() }).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(500, c.members(batch).size)
        c
            .decide(batch, "validate", c.reviewer)
            .andExpect(status().isOk)
            .read<Int>("$.acted")
            .let { assertEquals(500, it) }
    }

    // UC-CLI-011

    @Test
    fun `TC-CLI-011-01 the list's order, a tie and the counts`() {
        val c = Company()
        val first = c.batch(2)
        val second = c.batch(1)
        val third = c.batch(1)
        // A tie on created_at: the batch is frozen, so the fixture lifts its guard for its one statement (as DepreciationRunApiTest).
        val tied = Instant.parse("2026-01-02T15:00:00Z")
        check(
            owner(
                c.tenant,
                "ALTER TABLE customer_batch DISABLE TRIGGER customer_batch_no_update_tg; " +
                    "UPDATE customer_batch SET created_at = '$tied' WHERE id IN ('$second', '$third'); " +
                    "ALTER TABLE customer_batch ENABLE TRIGGER customer_batch_no_update_tg",
            ) == null,
        )
        val members = c.members(first)
        c.validate(members[0]["id"] as String).andExpect(status().isOk)
        val list = c.assistant.get(batches).andExpect(status().isOk)
        val tie = listOf(second, third).sortedDescending()
        assertEquals(listOf(first) + tie, list.read<List<String>>("$.items[*].id"), "the newest first, the tie by id descending")
        assertEquals(3, list.read<Int>("$.page.total"))
        assertEquals(1, list.read<Int>("$.items[0].atValidation"))
        assertEquals(1, list.read<Int>("$.items[0].atApproval"))
        assertEquals(1, list.read<Int>("$.items[0].counts.pendingApproval"))
        assertEquals(1, list.read<Int>("$.items[0].counts.pendingValidation"))
        assertTrue("\"members\"" !in list.body(), "the list carries no members")
        c.assistant
            .get(batches, "sort" to "createdAt")
            .read<List<String>>("$.items[*].id")
            .let { assertEquals(tie.reversed() + first, it, "ascending, the tie by id ascending") }
    }

    @Test
    fun `TC-CLI-011-02 sort and permission`() {
        val c = Company()
        c.batch(1)
        c.assistant.get(batches, "sort" to "-rowCount").expectError(400, "SORT_FIELD_INVALID")
        signedIn(c.tenant).get(batches).expectError(403, "AUTH_FORBIDDEN")
    }

    // UC-CLI-016

    @Test
    fun `TC-CLI-016-01 a batch's members and token`() {
        val c = Company()
        val batch =
            c
                .load(
                    listOf(row(code = "E-3"), row(code = "E-1"), row(code = "E-2")),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val members = c.members(batch)
        assertEquals(listOf("E-1", "E-2", "E-3"), members.map { it["employeeCode"] }, "by employee code")
        c.patch(members[1]["id"] as String, """{"phone":"5555-0000"}""").andExpect(status().isOk)
        c.validate(members[2]["id"] as String).andExpect(status().isOk)
        val read = c.assistant.get("$batches/$batch").andExpect(status().isOk)
        assertEquals(listOf("VALIDATION", null, "APPROVAL"), read.read<List<String?>>("$.members[*].batchStep"))
        val versions = read.read<List<Int>>("$.members[*].version").sum()
        assertEquals("\"$versions\"", read.andReturn().response.getHeader("ETag"))
        c.patch(members[0]["id"] as String, """{"phone":"5555-0001"}""").andExpect(status().isOk)
        assertEquals("\"${versions + 1}\"", c.token(batch))
    }

    @Test
    fun `TC-CLI-016-02 permission and not found`() {
        val c = Company()
        val batch = c.batch(1)
        signedIn(c.tenant).get("$batches/$batch").expectError(403, "AUTH_FORBIDDEN")
        Company().assistant.get("$batches/$batch").expectError(404, "RESOURCE_NOT_FOUND")
        c.assistant.get("$batches/not-a-uuid").expectError(404, "RESOURCE_NOT_FOUND")
    }

    private fun Company.patch(
        id: String,
        json: String,
    ): ResultActions = assistant.patch("$path/$id", json, "\"${version(id)}\"")

    // UC-CLI-012

    @Test
    fun `TC-CLI-012-02 validated in bulk`() {
        val c = Company()
        val batch = c.batch(3)
        val answer = c.decide(batch, "validate", c.reviewer).andExpect(status().isOk)
        assertEquals(3, answer.read<Int>("$.acted"))
        assertEquals(emptyList<Any>(), answer.read<List<Any>>("$.leftOut"))
        assertEquals(3, answer.read<Int>("$.batch.atApproval"))
        val reviewerId = UUID.fromString(c.idOf(c.reviewer))
        c.members(batch).forEach { member ->
            assertEquals("PENDIENTE_APROBACION", member["status"])
            assertEquals(2, member["version"])
            val steps =
                c.query(
                    "SELECT kind, actor_id FROM approval_step WHERE round_id = ? ORDER BY occurred_at",
                    c.roundId(member["id"] as String),
                )
            assertEquals(listOf("SUBMIT", "VALIDATE"), steps.map { it["kind"] })
            assertEquals(reviewerId, steps[1]["actor_id"])
        }
        assertEquals("\"6\"", answer.andReturn().response.getHeader("ETag"))
        val audit =
            c.query(
                "SELECT action, count(*) AS n FROM audit_event WHERE action IN ('customer.validate', 'customer_batch.validate') GROUP BY action",
            )
        assertEquals(mapOf("customer.validate" to 3L, "customer_batch.validate" to 1L), audit.associate { it["action"] to it["n"] })
    }

    @Test
    fun `TC-CLI-012-03 changed members go on alone`() {
        val c = Company()
        val batch = c.batch(3)
        val members = c.members(batch)
        c.patch(members[0]["id"] as String, """{"phone":"5555-0002"}""").andExpect(status().isOk)
        c.patch(members[1]["id"] as String, """{"employeeCode":"${nextCode()}"}""").andExpect(status().isOk)
        assertEquals(listOf("SUPERSEDED", "OPEN"), c.rounds(members[1]["id"] as String), "a sensitive change: round 2")
        val answer = c.decide(batch, "validate", c.reviewer).andExpect(status().isOk)
        assertEquals(1, answer.read<Int>("$.acted"))
        assertEquals(listOf("CHANGED", "CHANGED"), answer.read<List<String>>("$.leftOut[*].reason"))
        val after = c.members(batch).associate { it["id"] to it["status"] }
        assertEquals("PENDIENTE_VALIDACION", after[members[0]["id"]])
        assertEquals("PENDIENTE_APROBACION", after[members[2]["id"]])
    }

    @Test
    fun `TC-CLI-012-04 not qualified`() {
        val c = Company()
        val batch =
            c
                .load(listOf(row(), row(code = "E-77").replace(""""fiscalVerified":true""", """"fiscalVerified":false""")))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val refused = c.decide(batch, "validate", c.reviewer).expectError(422, "CLI_NOT_QUALIFIED")
        assertEquals(listOf("FISCAL_VERIFIED"), refused.read<List<String>>("$.params.members[0].missing"))
        assertEquals(1, refused.read<List<Any>>("$.params.members").size)
        assertTrue(c.members(batch).all { it["status"] == "PENDIENTE_VALIDACION" }, "nothing changed")
    }

    @Test
    fun `TC-CLI-012-05 segregation, the loader`() {
        val c = Company()
        val own = c.load(listOf(row()), by = c.admin).andExpect(status().isCreated).read<String>("$.id")
        c
            .decide(own, "validate", c.admin)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .read<String>("$.params.role")
            .let { assertEquals("SUBMITTER", it) }
        assertTrue(c.members(own).all { it["status"] == "PENDIENTE_VALIDACION" }, "nothing changed")
    }

    @Test
    fun `TC-CLI-012-06 token, permission, not found`() {
        val c = Company()
        val batch = c.batch(2)
        c
            .decide(batch, "validate", c.reviewer, ifMatch = "\"0\"")
            .expectError(412, "VERSION_CONFLICT")
            .read<Int>("$.params.current")
            .let { assertEquals(2, it) }
        c.reviewer.post("$batches/$batch/validate").expectError(428, "VERSION_REQUIRED")
        c.decide(batch, "validate", c.manager).expectError(403, "AUTH_FORBIDDEN")
        val stranger = Company()
        stranger.reviewer.post("$batches/$batch/validate", null, mapOf("If-Match" to "\"2\"")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    // UC-CLI-017

    @Test
    fun `TC-CLI-017-02 approved in bulk, one validated alone`() {
        val c = Company()
        val batch = c.batch(3)
        c.validate(c.members(batch)[0]["id"] as String).andExpect(status().isOk)
        val validated = c.decide(batch, "validate", c.reviewer).andExpect(status().isOk)
        assertEquals(2, validated.read<Int>("$.acted"))
        assertEquals(listOf("STATUS"), validated.read<List<String>>("$.leftOut[*].reason"))
        val approved = c.decide(batch, "approve", c.manager).andExpect(status().isOk)
        assertEquals(3, approved.read<Int>("$.acted"))
        assertTrue(c.members(batch).all { it["status"] == "ACTIVO" })
        c.members(batch).forEach { assertEquals(listOf("APPROVED"), c.rounds(it["id"] as String)) }
        val audit = c.query("SELECT count(*) AS n FROM audit_event WHERE action = 'customer.approve'").single()["n"]
        assertEquals(3L, audit)
    }

    @Test
    fun `TC-CLI-017-03 segregation, the validator`() {
        val c = Company()
        val batch = c.batch(2)
        c.decide(batch, "validate", c.admin).andExpect(status().isOk)
        c
            .decide(batch, "approve", c.admin)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .read<String>("$.params.role")
            .let { assertEquals("VALIDATOR", it) }
        assertTrue(c.members(batch).all { it["status"] == "PENDIENTE_APROBACION" }, "nothing changed")
    }

    @Test
    fun `TC-CLI-017-04 nothing at the step, permission`() {
        val c = Company()
        val batch = c.batch(2)
        c
            .decide(batch, "approve", c.manager)
            .expectError(409, "CLI_STATUS_INVALID")
            .read<String>("$.params.step")
            .let { assertEquals("APPROVAL", it) }
        c.decide(batch, "validate", c.reviewer).andExpect(status().isOk)
        c.decide(batch, "approve", c.reviewer).expectError(403, "AUTH_FORBIDDEN")
    }

    // UC-CLI-018

    @Test
    fun `TC-CLI-018-01 reject in bulk, TC-CLI-018-02 its body and permission`() {
        val c = Company()
        val batch = c.batch(2)
        c.decide(batch, "reject", c.manager, """{"step":"VALIDATION","reason":"No"}""").expectError(403, "AUTH_FORBIDDEN")
        val answer =
            c
                .decide(
                    batch,
                    "reject",
                    c.reviewer,
                    """{"step":"VALIDATION","reason":"Planilla equivocada"}""",
                ).andExpect(status().isOk)
        assertEquals(2, answer.read<Int>("$.acted"))
        c.members(batch).forEach { member ->
            assertEquals("RECHAZADO", member["status"])
            assertEquals(listOf("REJECTED"), c.rounds(member["id"] as String))
        }
        c
            .decide(batch, "reject", c.manager, """{"step":"APPROVAL","reason":"No"}""")
            .expectError(409, "CLI_STATUS_INVALID")
            .read<String>("$.params.step")
            .let { assertEquals("APPROVAL", it) }
        val invalid = c.decide(batch, "reject", c.reviewer, """{"step":"OTRO"}""").andExpect(status().isBadRequest).fieldErrors()
        assertEquals(setOf("step" to "NOT_ALLOWED_VALUE", "reason" to "REQUIRED"), invalid)
    }

    @Test
    fun `TC-CLI-018-03 segregation, the loader`() {
        val c = Company()
        val own = c.load(listOf(row()), by = c.admin).andExpect(status().isCreated).read<String>("$.id")
        c
            .decide(own, "reject", c.admin, """{"step":"VALIDATION","reason":"Propio"}""")
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .read<String>("$.params.role")
            .let { assertEquals("SUBMITTER", it) }
        assertTrue(c.members(own).all { it["status"] == "PENDIENTE_VALIDACION" }, "nothing changed")
    }
}
