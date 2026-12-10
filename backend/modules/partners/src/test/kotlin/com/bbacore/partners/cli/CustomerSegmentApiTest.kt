package com.bbacore.partners.cli

import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * T-AR stage 1: the customer's segment, its employee code and a CUI in place of the NIT (BR-CLI-013, BR-CLI-002 and BR-CLI-004 as
 * revised), through UC-CLI-001, UC-CLI-003 and UC-CLI-004. Every name and code here is invented.
 */
class CustomerSegmentApiTest : CustomerTestBase() {
    private fun Company.patch(
        id: String,
        json: String,
        by: TestClient = assistant,
    ): ResultActions = by.patch("$path/$id", json, "\"${version(id)}\"")

    private val credit = """"creditEnabled":true,"creditLimit":100000,"creditDays":30"""

    @Test
    fun `TC-CLI-003-13 the segment, credit by segment and the employee code`() {
        val c = Company()
        // Each segment a person may choose; ANTERIOR is never chosen.
        val choices = listOf("SOCIO" to """"employeeCode":"${nextCode()}"""", "EMPLEADO" to "", "PUBLICO" to "", "INSTITUCIONAL" to "")
        choices.forEach { (segment, extra) ->
            val fields = """"segment":"$segment"""" + (if (extra.isEmpty()) "" else ",$extra")
            create(c.assistant, body(nextNit(), fields)).andExpect(status().isCreated).andExpect(jsonPath("$.segment").value(segment))
        }
        assertEquals(
            setOf("segment" to "NOT_ALLOWED_VALUE"),
            create(c.assistant, body(nextNit(), """"segment":"ANTERIOR"""")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("segment" to "NOT_ALLOWED_VALUE"),
            create(c.assistant, body(nextNit(), """"segment":"OTRO"""")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // EMPLEADO and PUBLICO are cash only; SOCIO and INSTITUCIONAL may have credit.
        listOf("EMPLEADO", "PUBLICO").forEach { segment ->
            create(c.assistant, body(nextNit(), """"segment":"$segment",$credit"""))
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("creditEnabled"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
                .andExpect(jsonPath("$.fieldErrors[0].params.segment").value(segment))
        }
        create(c.assistant, body(nextNit(), """"segment":"SOCIO","employeeCode":"${nextCode()}",$credit"""))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.associate").value(true))
        // A SOCIO carries its employee code, unique in the company.
        assertEquals(
            setOf("employeeCode" to "REQUIRED"),
            create(c.assistant, body(nextNit(), """"segment":"SOCIO"""")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        val code = nextCode()
        c
            .request(""""segment":"SOCIO","employeeCode":"  $code  """")
            .let { c.assistant.get("$path/$it").andExpect(jsonPath("$.employeeCode").value(code)) }
        assertEquals(
            setOf("employeeCode" to "NOT_UNIQUE"),
            create(c.assistant, body(nextNit(), """"segment":"SOCIO","employeeCode":"$code""""))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("employeeCode" to "TOO_LONG"),
            create(c.assistant, body(nextNit(), """"segment":"EMPLEADO","employeeCode":"${"9".repeat(21)}""""))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        // Another company may use the same code.
        Company().request(""""segment":"SOCIO","employeeCode":"$code"""")
        // Two requests at once with one employee code: the unique index decides, on the code's field.
        val shared = nextCode()
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val answers =
            try {
                // The NITs are taken before the threads start: `nextNit` is not thread-safe, and one NIT twice is the other refusal.
                listOf(c.assistant to nextNit(), signedIn(c.tenant, READ, CREATE) to nextNit())
                    .map { (client, nit) ->
                        pool.submit<String> {
                            start.await()
                            create(client, body(nit, """"segment":"SOCIO","employeeCode":"$shared"""")).body()
                        }
                    }.also { start.countDown() }
                    .map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }
        assertEquals(1, answers.count { "\"employeeCode\":\"$shared\"" in it }, answers.toString())
        assertEquals(1, answers.count { "NOT_UNIQUE" in it && "employeeCode" in it }, answers.toString())
    }

    @Test
    fun `TC-CLI-003-14 a CUI in place of the NIT, for a person`() {
        val c = Company()
        val person = """"customerType":"PERSONA","idKind":"CUI""""
        val cui =
            create(c.assistant, body("0101 23456 7890", person, name = "Persona Ejemplo Uno"))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.nit").value("0101234567890")) // a CUI keeps its leading zero
                .andExpect(jsonPath("$.idKind").value("CUI"))
                .read<String>("$.id")
        assertEquals(
            setOf("nit" to "NOT_UNIQUE"),
            create(c.assistant, body("0101-23456-7890", person)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // Unique per kind: the same 13 digits as a NIT are another customer's key.
        create(c.assistant, body("2012345678901", """"customerType":"PERSONA""""))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.idKind").value("NIT"))
        create(c.assistant, body("2012345678901", person)).andExpect(status().isCreated)
        // Not 13 digits, a letter, or a CUI for a company.
        listOf("12345", "02012345678901", "0101234567K90").forEach { text ->
            assertEquals(
                setOf("nit" to "INVALID_FORMAT"),
                create(c.assistant, body(text, person)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
                text,
            )
        }
        assertEquals(
            setOf("idKind" to "NOT_ALLOWED_VALUE"),
            create(c.assistant, body("0101234567891", """"idKind":"CUI"""")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("idKind" to "NOT_ALLOWED_VALUE"),
            create(c.assistant, body(nextNit(), """"idKind":"DPI"""")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // The search finds the CUI as typed.
        assertEquals(listOf(cui), c.assistant.get(path, "q" to "0101 2345").read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-CLI-004-15 a change of segment, code or id kind`() {
        val c = Company()
        // Leaving ANTERIOR is a sensitive change; going back is refused; repeating it is no change.
        val old = c.anterior(credit)
        c.assistant.get("$path/$old").andExpect(jsonPath("$.segment").value("ANTERIOR"))
        val version = c.version(old)
        c.patch(old, """{"segment":"ANTERIOR"}""").andExpect(status().isOk).andExpect(jsonPath("$.version").value(version.toInt()))
        c
            .patch(old, """{"segment":"INSTITUCIONAL"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.segment").value("INSTITUCIONAL"))
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
            .andExpect(jsonPath("$.round.number").value(2))
        assertEquals(
            setOf("segment" to "NOT_ALLOWED_VALUE"),
            c.patch(old, """{"segment":"ANTERIOR"}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // An ANTERIOR customer keeps the credit it had (the user's decision 6, 2026-12-08) and gains none while ANTERIOR; its limit
        // still changes; a change to a cash segment needs credit off in the same change.
        val cashOld = c.anterior()
        c
            .patch(cashOld, "{$credit}")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("creditEnabled"))
            .andExpect(jsonPath("$.fieldErrors[0].params.segment").value("ANTERIOR"))
        c.patch(cashOld, """{"segment":"INSTITUCIONAL",$credit}""").andExpect(status().isOk)
        val creditOld = c.anterior(credit)
        c.patch(creditOld, """{"creditLimit":200000}""").andExpect(status().isOk).andExpect(jsonPath("$.segment").value("ANTERIOR"))
        assertEquals(
            setOf("creditEnabled" to "NOT_ALLOWED_VALUE"),
            c.patch(creditOld, """{"segment":"PUBLICO"}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        c
            .patch(creditOld, """{"segment":"PUBLICO","creditEnabled":false}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.creditLimit").value(0))
        // A change to SOCIO needs the code; a SOCIO's code cannot be cleared; another's code is refused.
        val taken = nextCode()
        c.active(""""segment":"SOCIO","employeeCode":"$taken"""")
        val buyer = c.active()
        assertEquals(
            setOf("employeeCode" to "REQUIRED"),
            c.patch(buyer, """{"segment":"SOCIO"}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("employeeCode" to "NOT_UNIQUE"),
            c.patch(buyer, """{"segment":"SOCIO","employeeCode":"$taken"}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // An associate the migration made SOCIO without a code saves its other fields; sending the segment asks for the code.
        val migrated = c.active()
        check(owner(c.tenant, "UPDATE customer SET segment = 'SOCIO', version = version + 1 WHERE id = '$migrated'") == null)
        c.patch(migrated, """{"tradeName":"Socio sin código"}""").andExpect(status().isOk)
        assertEquals(
            setOf("employeeCode" to "REQUIRED"),
            c.patch(migrated, """{"segment":"SOCIO"}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        val socio = c.active(""""segment":"SOCIO","employeeCode":"${nextCode()}"""")
        assertEquals(
            setOf("employeeCode" to "REQUIRED"),
            c.patch(socio, """{"employeeCode":null}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // The id kind alone reads the stored NIT again: a NIT of 8 digits is no CUI.
        val company = c.active(""""customerType":"PERSONA"""")
        assertEquals(
            setOf("nit" to "INVALID_FORMAT"),
            c.patch(company, """{"idKind":"CUI"}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        c
            .patch(company, """{"idKind":"CUI","nit":"2202 34567 8901"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.nit").value("2202345678901"))
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
        // A person on a CUI cannot become a company while it keeps the CUI.
        assertEquals(
            setOf("idKind" to "NOT_ALLOWED_VALUE"),
            c.patch(company, """{"customerType":"EMPRESA"}""").expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        val audit = auditEvents(c.tenant, "customer.update")
        assertTrue(audit.any { it.after!!.contains("\"segment\": \"INSTITUCIONAL\"") }, audit.map { it.after }.toString())
    }

    @Test
    fun `TC-CLI-001-08 segment filter and the employee code in the search`() {
        val c = Company()
        // Letters a to j only: the search also reads the digits and K of the text as a NIT to find inside other customers' NITs, so a
        // random code with digits could match one of them (it failed once in a full gate, 2026-12-10).
        val code = "SOC-${(1..6).map { ('a'..'j').random() }.joinToString("")}"
        val socio = c.request(""""segment":"SOCIO","employeeCode":"$code"""")
        val employee = c.request(""""segment":"EMPLEADO"""")
        val old = c.anterior()
        val institutional = c.request()
        assertEquals(listOf(socio), c.assistant.get(path, "segment" to "SOCIO").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(c.finalConsumer, employee),
            c.assistant.get(path, "segment" to "PUBLICO", "segment" to "EMPLEADO").read<List<String>>("$.items[*].id"),
        )
        val tile = c.assistant.get(path, "segment" to "ANTERIOR", "size" to "1")
        assertEquals(listOf(old), tile.read<List<String>>("$.items[*].id"))
        assertEquals(1, tile.read<Int>("$.page.total"))
        assertEquals(listOf(institutional), c.assistant.get(path, "segment" to "INSTITUCIONAL").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(socio), c.assistant.get(path, "q" to code.lowercase()).read<List<String>>("$.items[*].id"))
        c.assistant
            .get(path, "segment" to "ASOCIADO")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("segment"))
    }
}
