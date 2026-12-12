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

/**
 * UC-TRE-036..039, UC-TRE-041..043: the cash-flow commitments, a moved date's clearing and the minimum reserve (slice 14g,
 * BR-TRE-021..023). UC-TRE-040 and the fulfilment by a sale or a supplier document are tested in `sales` and `purchasing`, which
 * answer `treasury.api.CashFlowOpenItems`.
 */
class CashFlowPlanApiTest : AbstractApiTest() {
    private val commitments = "/api/v1/cash-flow/commitments"
    private val settings = "/api/v1/cash-flow/settings"

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
        val editor: TestClient = signedIn(tenant, "cash_flow_plan.read", "cash_flow_plan.update")
        val reader: TestClient = signedIn(tenant, "cash_flow_plan.read")
        val payroll: UUID = rubro("NOMINA")
        val collections: UUID = rubro("COBROS")

        fun rubro(
            code: String,
            active: Boolean = true,
        ): UUID {
            val id = UUID.randomUUID()
            owner(
                "INSERT INTO cash_flow_rubro (id, tenant_id, code, name, activity, active) " +
                    "VALUES ('$id', '$tenant', '$code', 'Rubro $code', 'OPERACION', $active)",
            )
            return id
        }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().use { s -> s.execute(sql) } }

        fun body(
            direction: String = "SALIDA",
            rubro: UUID = payroll,
            description: String = "Aguinaldo diciembre",
            amount: Long = 4_000_000,
            date: String = "2026-12-15",
            counterparty: String? = null,
        ): String =
            """{"direction":"$direction","rubroId":"$rubro","description":"$description","amount":$amount,"expectedDate":"$date",""" +
                """"counterparty":${counterparty?.let { "\"$it\"" } ?: "null"}}"""

        fun create(
            body: String = body(),
            by: TestClient = editor,
        ): ResultActions = by.post(commitments, body, key())

        fun created(body: String = body()): String = create(body).andExpect(status().isCreated).read("$.id")

        fun close(
            id: String,
            body: String,
            version: String = "\"1\"",
            by: TestClient = editor,
        ): ResultActions = by.post("$commitments/$id/close", body, mapOf("If-Match" to version))

        val periods: Map<Int, UUID> = LedgerSeed.openYear(tenant, 2026)
        private val treasurer = signedIn(tenant, "bank.read", "bank_movement.create", "account.read", "dimension.read")
        private val voider = signedIn(tenant, "bank.read", "bank_movement.void")
        private val bank: UUID =
            UUID.randomUUID().also {
                owner(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                        "VALUES ('$it', '$tenant', 'BI Monetaria', 'Banco Industrial', 'MONETARIA', '000-1', " +
                        "'${accounts.getValue("111020101")}', true)",
                )
            }

        /** A bank movement recorded through UC-TRE-007, voided through UC-TRE-008 by another person when [voided]. */
        fun movement(
            reference: String,
            voided: Boolean = false,
        ): UUID {
            val id =
                treasurer
                    .post(
                        "/api/v1/bank-movements",
                        """{"kind":"DEPOSITO","bankAccountId":"$bank","date":"2026-03-10","amount":500000,""" +
                            """"bankReference":"$reference","concept":"Prueba","counterpartAccountId":"${accounts.getValue(
                                "111020115",
                            )}"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            if (voided) {
                voider
                    .post("/api/v1/bank-movements/$id/void", """{"reason":"Error de registro"}""", mapOf("If-Match" to "\"1\""))
                    .andExpect(status().isOk)
            }
            return UUID.fromString(id)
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

    // ---- UC-TRE-036 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-036-01 the list, its filters and order`() {
        val c = Company()
        val bonus = c.created(c.body(date = "2026-12-15"))
        val rent = c.created(c.body(date = "2026-12-15", description = "Alquiler"))
        val income = c.created(c.body(direction = "ENTRADA", rubro = c.collections, date = "2026-12-01", description = "Cobro contrato"))
        c.close(income, """{"status":"CANCELADO","reason":"No se firmó"}""").andExpect(status().isOk)
        c.editor
            .patch("$commitments/$bonus", """{"amount":4500000,"reason":"Incluye bono"}""", "\"1\"")
            .andExpect(status().isOk)
        val all = c.reader.get(commitments).andExpect(status().isOk)
        val tied = listOf(bonus, rent).sorted()
        assertEquals(listOf(income) + tied, all.read<List<String>>("$.items[*].id"))
        val changes = c.reader.get(commitments).read<List<Map<String, Any?>>>("$.items[?(@.id == '$bonus')].changes[0]")
        assertEquals(4_000_000, changes.single()["oldAmount"])
        assertEquals(4_500_000, changes.single()["newAmount"])
        assertEquals("Incluye bono", changes.single()["reason"])
        assertEquals(tied, c.reader.get(commitments, "status" to "PLANIFICADO").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(income), c.reader.get(commitments, "direction" to "ENTRADA").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(income), c.reader.get(commitments, "rubroId" to c.collections.toString()).read<List<String>>("$.items[*].id"))
        assertEquals(
            tied,
            c.reader.get(commitments, "from" to "2026-12-10", "to" to "2026-12-31").read<List<String>>("$.items[*].id"),
        )
        assertEquals(tied.reversed() + income, c.reader.get(commitments, "sort" to "-expectedDate").read<List<String>>("$.items[*].id"))
        val first = c.reader.get(commitments, "size" to "1")
        assertEquals(true, first.read<Boolean>("$.page.hasNext"))
        assertEquals(listOf(income), first.read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-TRE-036-02 bad parameters`() {
        val c = Company()
        for ((name, value) in listOf("status" to "X", "direction" to "OUT", "rubroId" to "x", "from" to "2026-13-01", "q" to "a")) {
            c.reader
                .get(commitments, name to value)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(name))
        }
        c.reader
            .get(commitments, "from" to "2026-12-02", "to" to "2026-12-01")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("from"))
        c.reader.get(commitments, "sort" to "amount").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get(commitments, "size" to "500").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-TRE-036-03 permission, tenant`() {
        val a = Company()
        val b = Company()
        b.created()
        signedIn(a.tenant, "report.read").get(commitments).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(
            0,
            a.reader
                .get(commitments)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    // ---- UC-TRE-037 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-037-01 create`() {
        val c = Company()
        val key = key()
        val body = c.body(counterparty = "Planilla ASTRA")
        val created =
            c.editor
                .post(commitments, body, key)
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals("PLANIFICADO", created.read<String>("$.status"))
        assertEquals("NOMINA", created.read<String>("$.rubro.code"))
        assertEquals("Planilla ASTRA", created.read<String>("$.counterparty"))
        assertNull(created.read<Any?>("$.document"))
        val id = created.read<String>("$.id")
        c.editor
            .post(commitments, body, key)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.id").value(id))
        assertEquals(1, TestTenants.query(c.tenant, "SELECT 1 FROM cash_flow_commitment").size)
        val event = auditEvents(c.tenant, "cash_flow_commitment.create").single()
        assertEquals("cash_flow_commitment", event.entityType)
        assertTrue(event.after.orEmpty().contains("NOMINA"), event.after)
        assertEquals("INFO", event.severity)
    }

    @Test
    fun `TC-TRE-037-02 invalid body, unknown and inactive rubro`() {
        val a = Company()
        val b = Company()
        val invalid =
            a
                .create(
                    """{"direction":"OUT","rubroId":"x","description":"","amount":0,"expectedDate":"2025-12-31","counterparty":"${"x".repeat(
                        121,
                    )}",""" +
                        """"other":1}""",
                ).expectError(400, "VALIDATION_FAILED")
        assertTrue(
            invalid.fieldNames().containsAll(
                listOf("direction", "rubroId", "description", "amount", "expectedDate", "counterparty", "other"),
            ),
            invalid.fieldNames().toString(),
        )
        assertEquals(
            listOf("REQUIRED"),
            a
                .create("{}")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes()
                .distinct()
                .take(1),
        )
        assertEquals(
            listOf("REFERENCE_NOT_FOUND"),
            a.create(a.body(rubro = b.payroll)).expectError(400, "VALIDATION_FAILED").fieldCodes(),
        )
        val closed = a.rubro("VIEJO", active = false)
        a
            .create(a.body(rubro = closed))
            .expectError(422, "TRE_RUBRO_INACTIVE")
            .andExpect(jsonPath("$.params.rubroId").value(closed.toString()))
        assertEquals(0, TestTenants.query(a.tenant, "SELECT 1 FROM cash_flow_commitment").size)
    }

    @Test
    fun `TC-TRE-037-03 permission, tenant, the database`() {
        val c = Company()
        c.create(by = c.reader).expectError(403, "AUTH_FORBIDDEN")
        val closed = c.rubro("VIEJO", active = false)

        fun refused(
            sql: String,
            text: String,
        ) {
            val failure = assertThrows(SQLException::class.java) { c.owner(sql) }
            assertTrue(failure.message.orEmpty().contains(text), "$sql: ${failure.message}")
        }

        fun insert(
            rubro: UUID,
            extra: String = "",
            values: String = "",
        ) = "INSERT INTO cash_flow_commitment (id, tenant_id, direction, rubro_id, description, amount, expected_date, created_by$extra) " +
            "VALUES (gen_random_uuid(), '${c.tenant}', 'SALIDA', '$rubro', 'X', 100, DATE '2026-12-01', '${UUID.randomUUID()}'$values)"
        refused(insert(closed), "inactive rubro")
        refused(
            insert(
                c.payroll,
                ", status, document_type, document_id, document_number, closed_at, closed_by",
                ", 'CUMPLIDO', 'SALE', '${UUID.randomUUID()}', 'VTA-1', now(), '${UUID.randomUUID()}'",
            ),
            "inserted planned",
        )
        // The close's check, reached by an update the guard lets through: a planned row fulfilled with no document nor closer.
        val planned = c.created()
        refused(
            "UPDATE cash_flow_commitment SET status = 'CUMPLIDO', version = version + 1 WHERE id = '$planned'",
            "cash_flow_commitment_close_ck",
        )
    }

    // ---- UC-TRE-038 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-038-01 change the amount with its reason`() {
        val c = Company()
        val id = c.created()
        val changed =
            c.editor
                .patch("$commitments/$id", """{"amount":4500000,"reason":"Incluye bono"}""", "\"1\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals(4_500_000, changed.read<Int>("$.amount"))
        assertEquals(2, changed.read<Int>("$.changes[0].version"))
        assertEquals("2026-12-15", changed.read<String>("$.changes[0].newDate"))
        val event = auditEvents(c.tenant, "cash_flow_commitment.update").single()
        assertTrue(event.after.orEmpty().contains("Incluye bono"), event.after)
    }

    @Test
    fun `TC-TRE-038-02 no reason, the description alone, nothing changes`() {
        val c = Company()
        val id = c.created()
        assertEquals(
            listOf("reason"),
            c.editor
                .patch("$commitments/$id", """{"expectedDate":"2026-12-20"}""", "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldNames(),
        )
        val renamed =
            c.editor
                .patch(
                    "$commitments/$id",
                    """{"description":"Aguinaldo","counterparty":"Planilla","rubroId":"${c.collections}"}""",
                    "\"1\"",
                ).andExpect(status().isOk)
        assertEquals(0, renamed.read<List<Any>>("$.changes").size)
        assertEquals("COBROS", renamed.read<String>("$.rubro.code"))
        c.editor
            .patch("$commitments/$id", """{"description":"Aguinaldo"}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
        assertEquals(1, auditEvents(c.tenant, "cash_flow_commitment.update").size)
        assertEquals(
            listOf("direction"),
            c.editor
                .patch("$commitments/$id", """{"direction":"ENTRADA"}""", "\"2\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldNames(),
        )
        val closed = c.rubro("VIEJO", active = false)
        c.editor.patch("$commitments/$id", """{"rubroId":"$closed"}""", "\"2\"").expectError(422, "TRE_RUBRO_INACTIVE")
    }

    @Test
    fun `TC-TRE-038-03 closed, stale, tenant, the database`() {
        val a = Company()
        val b = Company()
        val id = a.created()
        a.editor.patch("$commitments/$id", """{"description":"Otro"}""", "\"5\"").expectError(412, "VERSION_CONFLICT")
        a.editor.patch("$commitments/$id", """{"description":"Otro"}""").expectError(428, "VERSION_REQUIRED")
        b.editor.patch("$commitments/$id", """{"description":"Otro"}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        val failure =
            assertThrows(SQLException::class.java) {
                a.owner("UPDATE cash_flow_commitment SET expected_date = DATE '2026-12-31', version = version + 1")
            }
        assertTrue(failure.message.orEmpty().contains("BR-TRE-021"), failure.message)

        fun change(
            newAmount: Long,
            oldAmount: Long = 4_000_000,
        ) = "INSERT INTO cash_flow_commitment_change (id, tenant_id, commitment_id, version, old_amount, new_amount, old_date, " +
            "new_date, reason, changed_at, changed_by) VALUES (gen_random_uuid(), '${a.tenant}', '$id', 2, $oldAmount, $newAmount, " +
            "DATE '2026-12-15', DATE '2026-12-15', 'Ajuste', now(), '${UUID.randomUUID()}')"
        // A change record no update made: refused at commit by the deferred agreement trigger.
        val stray = assertThrows(SQLException::class.java) { a.owner(change(4_500_000)) }
        assertTrue(stray.message.orEmpty().contains("belongs to the update"), stray.message)
        val bounds = assertThrows(SQLException::class.java) { a.owner(change(0)) }
        assertTrue(bounds.message.orEmpty().contains("cash_flow_commitment_change_bounds_ck"), bounds.message)
        assertEquals(0, TestTenants.query(a.tenant, "SELECT 1 FROM cash_flow_commitment_change").size)
        a.close(id, """{"status":"CANCELADO","reason":"Ya no aplica"}""").andExpect(status().isOk)
        a.editor
            .patch("$commitments/$id", """{"description":"Otro"}""", "\"2\"")
            .expectError(409, "TRE_COMMITMENT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("CANCELADO"))
        val frozen =
            assertThrows(SQLException::class.java) {
                a.owner("UPDATE cash_flow_commitment SET description = 'X', version = version + 1")
            }
        assertTrue(frozen.message.orEmpty().contains("never changes"), frozen.message)
        val deleted = assertThrows(SQLException::class.java) { a.owner("DELETE FROM cash_flow_commitment") }
        assertTrue(deleted.message.orEmpty().contains("never deleted"), deleted.message)
    }

    // ---- UC-TRE-039 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-039-01 fulfilled by a bank movement`() {
        val c = Company()
        val id = c.created()
        val movement = c.movement("BOL-77")
        val closed =
            c
                .close(id, """{"status":"CUMPLIDO","documentType":"BANK_MOVEMENT","documentId":"$movement"}""")
                .andExpect(status().isOk)
        assertEquals("CUMPLIDO", closed.read<String>("$.status"))
        assertEquals("BOL-77", closed.read<String>("$.document.number"))
        assertEquals("BANK_MOVEMENT", closed.read<String>("$.document.type"))
        assertTrue(
            auditEvents(c.tenant, "cash_flow_commitment.close")
                .single()
                .after
                .orEmpty()
                .contains("BOL-77"),
        )
        val voided = c.movement("BOL-78", voided = true)
        val other = c.created()
        assertEquals(
            listOf("REFERENCE_NOT_FOUND"),
            c
                .close(other, """{"status":"CUMPLIDO","documentType":"BANK_MOVEMENT","documentId":"$voided"}""")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        // No owner of sales documents is wired in treasury's own tests: such a document is no live document here.
        c
            .close(other, """{"status":"CUMPLIDO","documentType":"SALE","documentId":"${UUID.randomUUID()}"}""")
            .expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-TRE-039-03 cancel, closed twice`() {
        val c = Company()
        val id = c.created()
        val cancelled = c.close(id, """{"status":"CANCELADO","reason":"Se pagó en noviembre"}""").andExpect(status().isOk)
        assertEquals("Se pagó en noviembre", cancelled.read<String>("$.cancelReason"))
        assertEquals(cancelled.read<String>("$.closedBy"), cancelled.read<String>("$.updatedBy"))
        c
            .close(id, """{"status":"CANCELADO","reason":"Otra vez"}""", "\"2\"")
            .expectError(409, "TRE_COMMITMENT_STATUS_INVALID")
        c.close(id, """{"status":"CANCELADO","reason":"Otra vez"}""").expectError(412, "VERSION_CONFLICT")
    }

    @Test
    fun `TC-TRE-039-04 invalid body, tenant`() {
        val a = Company()
        val b = Company()
        val id = a.created()
        val theirs = b.movement("BOL-9")
        assertEquals(
            listOf("reason"),
            a
                .close(id, """{"status":"CUMPLIDO","documentType":"BANK_MOVEMENT","documentId":"${UUID.randomUUID()}","reason":"x"}""")
                .expectError(400, "VALIDATION_FAILED")
                .fieldNames(),
        )
        assertEquals(listOf("reason"), a.close(id, """{"status":"CANCELADO"}""").expectError(400, "VALIDATION_FAILED").fieldNames())
        assertEquals(
            listOf("status"),
            a.close(id, """{"status":"PLANIFICADO","reason":"x"}""").expectError(400, "VALIDATION_FAILED").fieldNames(),
        )
        assertEquals(
            listOf("REFERENCE_NOT_FOUND"),
            a
                .close(id, """{"status":"CUMPLIDO","documentType":"BANK_MOVEMENT","documentId":"$theirs"}""")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        b.close(id, """{"status":"CANCELADO","reason":"x"}""").expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-TRE-040, UC-TRE-041 (the paths; the moves themselves in sales and purchasing) -----------------------------------

    @Test
    fun `TC-TRE-040-02 an unknown type or document`() {
        val c = Company()
        val path = "/api/v1/cash-flow/expected-dates"
        val body = """{"expectedDate":"2026-12-20","reason":"Acordado"}"""
        c.editor.put("$path/RECEIPT/${UUID.randomUUID()}", body, "\"0\"").expectError(404, "RESOURCE_NOT_FOUND")
        c.editor.put("$path/SALE/x", body, "\"0\"").expectError(404, "RESOURCE_NOT_FOUND")
        c.editor.put("$path/SALE/${UUID.randomUUID()}", body, "\"0\"").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.put("$path/SALE/${UUID.randomUUID()}", body, "\"0\"").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-TRE-041-01 clear`() {
        val c = Company()
        val path = "/api/v1/cash-flow/expected-dates/SALE"
        val sale = UUID.randomUUID()
        // A moved date written as the owner: the document's own module is not wired in treasury's tests (UC-TRE-040 is tested there).
        c.owner(
            "INSERT INTO cash_flow_expected_date (id, tenant_id, document_type, document_id, expected_date, reason, created_by) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', 'SALE', '$sale', DATE '2026-12-20', 'Acordado', '${UUID.randomUUID()}')",
        )
        c.editor
            .delete("$path/$sale", "\"2\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        c.editor.delete("$path/$sale").expectError(428, "VERSION_REQUIRED")
        c.reader.delete("$path/$sale", "\"1\"").expectError(403, "AUTH_FORBIDDEN")
        Company().editor.delete("$path/$sale", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        c.editor.delete("$path/$sale", "\"1\"").andExpect(status().isNoContent)
        assertEquals(0, TestTenants.query(c.tenant, "SELECT 1 FROM cash_flow_expected_date").size)
        assertTrue(
            auditEvents(c.tenant, "cash_flow_expected_date.clear")
                .single()
                .before
                .orEmpty()
                .contains("2026-12-20"),
        )
        c.editor.delete("$path/$sale", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-TRE-041-02 nothing to clear, stale, tenant`() {
        val a = Company()
        val b = Company()
        val path = "/api/v1/cash-flow/expected-dates/SUPPLIER_INVOICE"
        a.editor.delete("$path/${UUID.randomUUID()}", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        val invoice = UUID.randomUUID()
        b.owner(
            "INSERT INTO cash_flow_expected_date (id, tenant_id, document_type, document_id, expected_date, reason, created_by) " +
                "VALUES (gen_random_uuid(), '${b.tenant}', 'SUPPLIER_INVOICE', '$invoice', DATE '2026-12-20', 'Acordado', " +
                "'${UUID.randomUUID()}')",
        )
        a.editor.delete("$path/$invoice", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        b.editor.delete("$path/$invoice", "\"0\"").expectError(412, "VERSION_CONFLICT")
        assertEquals(1, TestTenants.query(b.tenant, "SELECT 1 FROM cash_flow_expected_date").size)
    }

    // ---- UC-TRE-042, UC-TRE-043 --------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-042-01 none set, permission, tenant`() {
        val a = Company()
        val b = Company()
        b.editor.put(settings, """{"minimumReserve":2500000}""", "\"0\"").andExpect(status().isOk)
        a.reader
            .get(settings)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"0\""))
            .andExpect(jsonPath("$.minimumReserve").doesNotExist())
            .andExpect(jsonPath("$.version").value(0))
        a.reader.get(settings, "x" to "1").expectError(400, "QUERY_PARAM_INVALID")
        signedIn(a.tenant, "report.read").get(settings).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-TRE-043-01 set, change, clear`() {
        val c = Company()
        c.editor
            .put(settings, """{"minimumReserve":2500000}""", "\"0\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.minimumReserve").value(2_500_000))
            .andExpect(header().string("ETag", "\"1\""))
        c.editor.put(settings, """{"minimumReserve":3000000}""", "\"1\"").andExpect(jsonPath("$.version").value(2))
        c.editor.put(settings, """{"minimumReserve":3000000}""", "\"2\"").andExpect(jsonPath("$.version").value(2))
        c.editor
            .put(settings, """{"minimumReserve":null}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(3))
        assertEquals(null, c.reader.get(settings).read<Any?>("$.minimumReserve"))
        val events = auditEvents(c.tenant, "cash_flow_setting.update")
        assertEquals(3, events.size)
        assertTrue(events.all { it.severity == "WARNING" })
    }

    @Test
    fun `TC-TRE-043-02 invalid, stale, permission, tenant`() {
        val a = Company()
        val b = Company()
        b.editor.put(settings, """{"minimumReserve":100}""", "\"0\"").andExpect(status().isOk)
        assertEquals(listOf("OUT_OF_RANGE"), a.editor.put(settings, """{"minimumReserve":-1}""", "\"0\"").fieldCodes())
        assertEquals(listOf("REQUIRED"), a.editor.put(settings, """{}""", "\"0\"").fieldCodes())
        a.editor.put(settings, """{"minimumReserve":100}""", "\"0\"").andExpect(status().isOk)
        a.editor.put(settings, """{"minimumReserve":200}""", "\"0\"").expectError(412, "VERSION_CONFLICT")
        a.editor.put(settings, """{"minimumReserve":200}""").expectError(428, "VERSION_REQUIRED")
        a.reader.put(settings, """{"minimumReserve":200}""", "\"1\"").expectError(403, "AUTH_FORBIDDEN")
        assertEquals(100, b.reader.get(settings).read<Int>("$.minimumReserve"))
    }
}
