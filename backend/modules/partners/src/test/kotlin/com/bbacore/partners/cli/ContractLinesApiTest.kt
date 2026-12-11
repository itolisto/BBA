package com.bbacore.partners.cli

import com.bbacore.partners.StubContractReferences
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 20b (BR-BIL-005, BR-BIL-006): UC-CLI-015 as revised (a contract's frequency, branch and project; a named contract ended),
 * UC-CLI-023 (a contract's lines), UC-CLI-024 (a line's dated rates) and UC-CLI-025 (the list of service contracts).
 */
class ContractLinesApiTest : CustomerTestBase() {
    private inner class Setup(
        val c: Company = Company(),
    ) {
        val customer: String = c.active()
        val region: UUID = TestDimensions.region(c.tenant, "01")
        val branch: UUID = TestDimensions.branch(c.tenant, region, "0101")
        val project: UUID = TestDimensions.project(c.tenant, "001")
        val service: UUID = product(c.tenant, "SERVICIO")
        val pricer: TestClient = signedIn(c.tenant, READ, UPDATE, SALE_PRICE)

        fun contracts(
            body: String,
            by: TestClient = c.assistant,
        ) = by.put("$path/$customer/contracts", """{"contracts":[$body]}""", "\"${c.version(customer)}\"")

        fun contract(
            reference: String,
            project: UUID? = this.project,
            frequency: String? = "MENSUAL",
            to: String? = null,
        ) = """{"reference":"$reference","unit":"U","frequency":${frequency?.let { "\"$it\"" }},"branchId":"$branch",""" +
            """"projectId":${project?.let { "\"$it\"" }},"validTo":${to?.let { "\"$it\"" }}}"""

        fun contractId(reference: String): String =
            c.assistant
                .get("$path/$customer")
                .read<List<String>>("$.contracts[?(@.reference == '$reference')].id")
                .single()

        fun lines(
            contractId: String,
            body: String,
            by: TestClient = c.assistant,
        ) = by.put("$path/$customer/contracts/$contractId/lines", """{"lines":[$body]}""", "\"${c.version(customer)}\"")

        fun rate(
            contractId: String,
            lineId: String,
            from: LocalDate,
            rate: Long,
            by: TestClient = pricer,
        ) = by.post("$path/$customer/contracts/$contractId/lines/$lineId/rates", """{"validFrom":"$from","rate":$rate}""", emptyMap())
    }

    private fun post(
        id: String? = null,
        product: UUID,
        description: String = "Garita",
    ) = """{"id":${id?.let { "\"$it\"" }},"kind":"PUESTO","productId":"$product","description":"$description","schedule":"24x24",""" +
        """"shiftHours":24000,"monthlyHours":360000,"quantity":null}"""

    private fun rental(
        id: String? = null,
        product: UUID,
    ) = """{"id":${id?.let { "\"$it\"" }},"kind":"RENTA","productId":"$product","quantity":2000}"""

    /** A product of the company, as the owner role; its id. */
    private fun product(
        tenant: UUID,
        kind: String,
        active: Boolean = true,
    ): UUID {
        val id = UUID.randomUUID()
        val code = "S-${id.toString().take(8).uppercase()}"
        val refused =
            owner(
                tenant,
                "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, consumable, active) VALUES ('$id', '$tenant', " +
                    "'$code', 'Servicio $code', '$kind', false, false, $active); INSERT INTO product_price_tier (tenant_id, product_id, " +
                    "from_quantity, unit_price) VALUES ('$tenant', '$id', 0, 4500)",
            )
        check(refused == null) { "product refused: $refused" }
        return id
    }

    @Test
    fun `TC-CLI-023-02 replaced by id, numbers kept`() {
        val s = Setup()
        s.contracts(s.contract("CT-1")).andExpect(status().isOk)
        val contract = s.contractId("CT-1")
        val first =
            s
                .lines(
                    contract,
                    listOf(
                        post(product = s.service),
                        post(product = s.service, description = "Portón"),
                        rental(product = s.service),
                    ).joinToString(","),
                ).andExpect(status().isOk)
                .andExpect(jsonPath("$.lines.length()").value(3))
        assertEquals(listOf(1, 2, 3), first.read<List<Int>>("$.lines[*].number"))
        val ids = first.read<List<String>>("$.lines[*].id")
        val version = s.c.version(s.customer).toInt()
        val second =
            s
                .lines(
                    contract,
                    post(ids[0], s.service, "Garita norte") + "," + rental(ids[2], s.service) + "," + post(product = s.service),
                ).andExpect(status().isOk)
        assertEquals(listOf(1, 3, 4), second.read<List<Int>>("$.lines[*].number"))
        assertEquals(ids[0], second.read<String>("$.lines[0].id"))
        assertEquals("Garita norte", second.read<String>("$.lines[0].description"))
        assertEquals(2, second.read<Int>("$.lines[0].version"))
        assertNull(second.read<Any?>("$.lines[2].rate"))
        assertEquals((version + 1).toString(), s.c.version(s.customer))
        assertEquals(2, auditEvents(s.c.tenant, "customer.contract_lines").size)
        // The number of a deleted line is never given again: the database refuses it, the owner included (TC-CLI-023-06).
        assertEquals(
            CHECK,
            owner(
                s.c.tenant,
                "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, quantity) VALUES " +
                    "('${UUID.randomUUID()}', '${s.c.tenant}', '$contract', 2, 'RENTA', '${s.service}', 1000)",
            ),
        )
    }

    @Test
    fun `TC-CLI-023-03 a referenced line is ended`() {
        val s = Setup()
        s.contracts(s.contract("CT-1")).andExpect(status().isOk)
        val contract = s.contractId("CT-1")
        val ids =
            s
                .lines(contract, post(product = s.service) + "," + rental(product = s.service))
                .andExpect(status().isOk)
                .read<List<String>>("$.lines[*].id")
        s.rate(contract, ids[0], today, 10_500).andExpect(status().isCreated)
        StubContractReferences.NAMED_LINES += UUID.fromString(ids[0])
        val after = s.lines(contract, rental(ids[1], s.service)).andExpect(status().isOk)
        assertEquals(listOf(1, 2), after.read<List<Int>>("$.lines[*].number"))
        assertEquals(today.toString(), after.read<String>("$.lines[0].validTo"))
        assertEquals(true, after.read<Boolean>("$.lines[0].ended"))
        assertEquals(10_500, after.read<Int>("$.lines[0].rate.rate"))
        assertTrue(auditEvents(s.c.tenant, "customer.contract_lines").last().after!!.contains("\"ended\": [1]"))
        // Left out again, the ended line stays as it is and is not ended twice; changed, it is refused.
        s.lines(contract, rental(ids[1], s.service)).andExpect(status().isOk)
        assertEquals(
            setOf("lines[0].id" to "NOT_ALLOWED_VALUE"),
            s.lines(contract, post(ids[0], s.service, "Otra")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
    }

    @Test
    fun `TC-CLI-023-04 kinds and project`() {
        val s = Setup()
        s.contracts(s.contract("CT-1") + "," + s.contract("CT-2", project = null)).andExpect(status().isOk)
        val contract = s.contractId("CT-1")
        val good = product(s.c.tenant, "PRODUCTO")
        s
            .lines(contract, """{"kind":"PUESTO","productId":"${s.service}","schedule":"24x24","shiftHours":24000}""")
            .expectError(422, "CLI_CONTRACT_LINE_KIND_INVALID")
            .andExpect(jsonPath("$.params.line").value(1))
            .andExpect(jsonPath("$.params.reason").value("FIELDS"))
        s
            .lines(contract, """{"kind":"RENTA","productId":"${s.service}","quantity":1000,"shiftHours":8000}""")
            .expectError(422, "CLI_CONTRACT_LINE_KIND_INVALID")
            .andExpect(jsonPath("$.params.reason").value("FIELDS"))
        s
            .lines(contract, rental(product = s.service) + "," + rental(product = good))
            .expectError(422, "CLI_CONTRACT_LINE_KIND_INVALID")
            .andExpect(jsonPath("$.params.line").value(2))
            .andExpect(jsonPath("$.params.reason").value("NOT_SERVICE"))
        s
            .lines(s.contractId("CT-2"), post(product = s.service))
            .expectError(422, "CLI_CONTRACT_PROJECT_REQUIRED")
            .andExpect(jsonPath("$.params.contract").value("CT-2"))
        assertEquals(0, auditEvents(s.c.tenant, "customer.contract_lines").size)
    }

    @Test
    fun `TC-CLI-023-05 body, kept lines, status, version, tenancy`() {
        val s = Setup()
        s.contracts(s.contract("CT-1")).andExpect(status().isOk)
        val contract = s.contractId("CT-1")
        val id = s.lines(contract, post(product = s.service)).andExpect(status().isOk).read<String>("$.lines[0].id")
        val other = product(s.c.tenant, "SERVICIO")
        assertEquals(
            setOf("lines[1].id" to "NOT_UNIQUE"),
            s.lines(contract, post(id, s.service) + "," + post(id, s.service)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("lines[0].kind" to "NOT_ALLOWED_VALUE"),
            s.lines(contract, rental(id, s.service)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("lines[0].productId" to "NOT_ALLOWED_VALUE"),
            s.lines(contract, post(id, other)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        s
            .lines(contract, (1..101).joinToString(",") { rental(product = s.service) })
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        s.c.assistant
            .put("$path/${s.customer}/contracts/$contract/lines", """{"lines":[]}""", "\"0\"")
            .expectError(412, "VERSION_CONFLICT")
        s.lines(UUID.randomUUID().toString(), "").expectError(404, "RESOURCE_NOT_FOUND")
        val b = Setup()
        b.contracts(b.contract("CT-B")).andExpect(status().isOk)
        s.lines(b.contractId("CT-B"), "").expectError(404, "RESOURCE_NOT_FOUND")
        s.c.stop(s.customer, "INACTIVO").andExpect(status().isOk)
        s.lines(contract, "").expectError(409, "CLI_STATUS_INVALID")
    }

    @Test
    fun `TC-CLI-023-06 the database keeps the lines`() {
        val s = Setup()
        s.contracts(s.contract("CT-1")).andExpect(status().isOk)
        val contract = s.contractId("CT-1")
        val line = s.lines(contract, post(product = s.service)).andExpect(status().isOk).read<String>("$.lines[0].id")
        val t = s.c.tenant
        // A post with a quantity; a kind changed; a good as item; a rate changed.
        assertEquals(
            CHECK,
            owner(
                t,
                "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, schedule, shift_hours, " +
                    "monthly_hours, quantity) VALUES ('${UUID.randomUUID()}', '$t', '$contract', 2, 'PUESTO', '${s.service}', 'x', 1, 1, 1)",
            ),
        )
        assertEquals(CHECK, owner(t, "UPDATE customer_contract_line SET kind = 'RENTA', version = version + 1 WHERE id = '$line'"))
        assertEquals(
            CHECK,
            owner(
                t,
                "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, quantity) VALUES " +
                    "('${UUID.randomUUID()}', '$t', '$contract', 2, 'RENTA', '${product(t, "PRODUCTO")}', 1000)",
            ),
        )
        // A contract with a post loses its project: refused at commit.
        assertEquals(CHECK, owner(t, "UPDATE customer_contract SET project_id = NULL, version = version + 1 WHERE id = '$contract'"))
        // The counter moves alone only from a line's insert: a direct raise without the version is refused.
        assertEquals(CHECK, owner(t, "UPDATE customer_contract SET last_line_number = 9 WHERE id = '$contract'"))
        s.rate(contract, line, today, 10_000).andExpect(status().isCreated)
        assertEquals(CHECK, owner(t, "UPDATE customer_contract_rate SET rate = 1 WHERE contract_line_id = '$line'"))
        assertTrue(asApp(t, "DELETE FROM customer_contract_rate WHERE contract_line_id = '$line'").isFailure)
        // A customer moved out of INSTITUCIONAL: its lines are not written.
        assertEquals(null, owner(t, "UPDATE customer SET segment = 'PUBLICO', version = version + 1 WHERE id = '${s.customer}'"))
        assertEquals(CHECK, owner(t, "UPDATE customer_contract_line SET description = 'x', version = version + 1 WHERE id = '$line'"))
    }

    @Test
    fun `TC-CLI-023-07 UC-CLI-015 as revised`() {
        val s = Setup()
        s.contracts(s.contract("CT-1") + "," + s.contract("CT-2") + "," + s.contract("CT-3")).andExpect(status().isOk)
        val ct1 = s.contractId("CT-1")
        s.lines(s.contractId("CT-3"), post(product = s.service)).andExpect(status().isOk)
        s
            .contracts(s.contract("CT-1") + "," + s.contract("CT-2") + "," + s.contract("CT-3", project = null))
            .expectError(422, "CLI_CONTRACT_PROJECT_REQUIRED")
            .andExpect(jsonPath("$.params.contract").value("CT-3"))
        // A frequency needs a branch; an unknown frequency.
        assertEquals(
            setOf("contracts[0].frequency" to "NOT_ALLOWED_VALUE", "contracts[1].branchId" to "REQUIRED"),
            s
                .contracts(
                    """{"reference":"X","unit":"U","frequency":"SEMANAL"},{"reference":"Y","unit":"U","frequency":"MENSUAL"}""",
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        StubContractReferences.NAMED_CONTRACTS += UUID.fromString(ct1)
        val after = s.contracts(s.contract("CT-3")).andExpect(status().isOk)
        assertEquals(listOf("CT-1", "CT-3"), after.read<List<String>>("$.contracts[*].reference"))
        assertEquals(today.toString(), after.read<String>("$.contracts[0].validTo"))
        assertEquals(true, after.read<Boolean>("$.contracts[0].ended"))
        assertEquals("MENSUAL", after.read<String>("$.contracts[1].frequency"))
        assertEquals("0101", after.read<String>("$.contracts[1].branch.code"))
        assertEquals("001", after.read<String>("$.contracts[1].project.code"))
        val event = auditEvents(s.c.tenant, "customer.contracts").last()
        assertTrue(event.after!!.contains("\"ended\": [\"CT-1\"]"))
        assertTrue(event.before!!.contains("\"deleted\": [\"CT-2\"]") && !event.after!!.contains("CT-2"))
    }

    @Test
    fun `TC-CLI-024-01 rates by date`() {
        val s = Setup()
        s.contracts(s.contract("CT-1")).andExpect(status().isOk)
        val contract = s.contractId("CT-1")
        val line = s.lines(contract, post(product = s.service)).andExpect(status().isOk).read<String>("$.lines[0].id")
        val first = today.withDayOfMonth(1)
        s.rate(contract, line, first.minusMonths(1), 10_500).andExpect(status().isCreated)
        s.rate(contract, line, first, 11_500).andExpect(status().isCreated)
        val answer =
            s
                .rate(contract, line, first.plusMonths(1), 12_000)
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.line.rate.rate").value(11_500))
                .andExpect(jsonPath("$.line.upcoming[0].rate").value(12_000))
        assertEquals(listOf(12_000, 11_500, 10_500), answer.read<List<Int>>("$.rates[*].rate"))
        assertEquals(3, auditEvents(s.c.tenant, "customer.contract_rate").size)
        s.c.assistant
            .get("/api/v1/customer-contracts?date=${first.minusDays(1)}")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].lines[0].rate.rate").value(10_500))
    }

    @Test
    fun `TC-CLI-024-02 before the billed periods`() {
        val s = Setup()
        s.contracts(s.contract("CT-1")).andExpect(status().isOk)
        val contract = s.contractId("CT-1")
        val line = s.lines(contract, post(product = s.service)).andExpect(status().isOk).read<String>("$.lines[0].id")
        val billed = today.withDayOfMonth(15)
        StubContractReferences.BILLED[UUID.fromString(line)] = billed
        s
            .rate(contract, line, billed, 10_000)
            .expectError(422, "CLI_RATE_BEFORE_BILLED")
            .andExpect(jsonPath("$.params.billedThrough").value(billed.toString()))
        s.rate(contract, line, billed.plusDays(1), 10_000).andExpect(status().isCreated)
    }

    @Test
    fun `TC-CLI-024-03 and TC-CLI-024-04 permissions, body, status, tenancy`() {
        val s = Setup()
        s.contracts(s.contract("CT-1")).andExpect(status().isOk)
        val contract = s.contractId("CT-1")
        val line = s.lines(contract, post(product = s.service)).andExpect(status().isOk).read<String>("$.lines[0].id")
        s.rate(contract, line, today, 10_000, by = s.c.assistant).expectError(403, "AUTH_FORBIDDEN").andExpect(
            jsonPath("$.params.permission").value(SALE_PRICE),
        )
        s.rate(contract, line, today, 10_000, by = signedIn(s.c.tenant, READ, SALE_PRICE)).expectError(403, "AUTH_FORBIDDEN").andExpect(
            jsonPath("$.params.permission").value(UPDATE),
        )
        s.rate(contract, line, today, 10_000).andExpect(status().isCreated)
        assertEquals(
            setOf("validFrom" to "NOT_UNIQUE"),
            s.rate(contract, line, today, 10_500).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("rate" to "OUT_OF_RANGE"),
            s.rate(contract, line, today.plusDays(1), 0).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        s.rate(contract, UUID.randomUUID().toString(), today, 1).expectError(404, "RESOURCE_NOT_FOUND")
        val b = Setup()
        b.contracts(b.contract("CT-B")).andExpect(status().isOk)
        s.rate(b.contractId("CT-B"), line, today, 1).expectError(404, "RESOURCE_NOT_FOUND")
        s.c.stop(s.customer, "INACTIVO").andExpect(status().isOk)
        s.rate(contract, line, today.plusDays(2), 10_000).expectError(409, "CLI_STATUS_INVALID")
    }

    @Test
    fun `TC-CLI-025-01 and TC-CLI-025-02 the list`() {
        val s = Setup()
        s
            .contracts(s.contract("CT-B") + "," + s.contract("CT-A") + "," + s.contract("CT-OLD", to = today.minusMonths(1).toString()))
            .andExpect(status().isOk)
        val list =
            s.c.assistant
                .get("/api/v1/customer-contracts")
                .andExpect(status().isOk)
        assertEquals(listOf("CT-A", "CT-B"), list.read<List<String>>("$.items[*].reference"))
        assertEquals(s.customer, list.read<String>("$.items[0].customer.id"))
        val all =
            s.c.assistant
                .get("/api/v1/customer-contracts?inForce=false")
                .andExpect(status().isOk)
        assertEquals(listOf("CT-A", "CT-B", "CT-OLD"), all.read<List<String>>("$.items[*].reference"))
        s.c.assistant
            .get("/api/v1/customer-contracts?frequency=SEMANAL")
            .expectError(400, "QUERY_PARAM_INVALID")
        s.c.assistant
            .get("/api/v1/customer-contracts?sort=rate")
            .expectError(400, "SORT_FIELD_INVALID")
        signedIn(s.c.tenant, UPDATE).get("/api/v1/customer-contracts").expectError(403, "AUTH_FORBIDDEN")
        Setup()
            .c.assistant
            .get("/api/v1/customer-contracts")
            .andExpect(jsonPath("$.items.length()").value(0))
    }

    private companion object {
        const val SALE_PRICE = "sale_price.update"
    }
}
