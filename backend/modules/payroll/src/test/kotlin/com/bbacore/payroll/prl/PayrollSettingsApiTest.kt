package com.bbacore.payroll.prl

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-PRL-001, UC-PRL-041 (the company's payroll settings) and UC-PRL-002 (the legal parameters in force; BR-PRL-038). */
class PayrollSettingsApiTest : AbstractApiTest() {
    private val path = "/api/v1/payroll/settings"
    private val legal = "/api/v1/payroll/legal-parameters"

    private fun body(
        divisor: Int = 240,
        frequency: String = "QUINCENAL",
    ) = """{"hourDivisor":$divisor,"defaultFrequency":"$frequency"}"""

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    // UC-PRL-001

    @Test
    fun `TC-PRL-001-01 the defaults, then the company's own`() {
        val tenant = TestTenants.create()
        val other = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.SETTINGS)
        hr
            .get(path)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"0\""))
            .andExpect(jsonPath("$.hourDivisor").value(240))
            // T-PRL P2 (R-45): the four rates are gone from the policy; the provisions are V270's exact fractions (BR-PRL-029).
            .andExpect(jsonPath("$.aguinaldoBp").doesNotExist())
            .andExpect(jsonPath("$.bono14Bp").doesNotExist())
            .andExpect(jsonPath("$.severanceBp").doesNotExist())
            .andExpect(jsonPath("$.vacationBp").doesNotExist())
            .andExpect(jsonPath("$.defaultFrequency").value("QUINCENAL"))
            .andExpect(jsonPath("$.version").value(0))
        hr.put(path, body(divisor = 208), "\"0\"").andExpect(status().isOk)
        hr
            .get(path)
            .andExpect(jsonPath("$.hourDivisor").value(208))
            .andExpect(jsonPath("$.version").value(1))
        signedIn(other, PrlPermissions.READ)
            .get(path)
            .andExpect(jsonPath("$.hourDivisor").value(240))
            .andExpect(jsonPath("$.version").value(0))
    }

    @Test
    fun `TC-PRL-001-02 no permission`() {
        signedIn(TestTenants.create(), PrlPermissions.VALIDATE)
            .get(path)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("payroll.read"))
    }

    // UC-PRL-041

    @Test
    fun `TC-PRL-041-01 first change, then a second`() {
        val tenant = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.SETTINGS)
        hr
            .put(path, body(divisor = 200), "\"0\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.version").value(1))
        hr
            .put(path, body(divisor = 200, frequency = "MENSUAL"), "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(2))
            .andExpect(jsonPath("$.defaultFrequency").value("MENSUAL"))
        // The same values again: nothing written.
        hr.put(path, body(divisor = 200, frequency = "MENSUAL"), "\"2\"").andExpect(jsonPath("$.version").value(2))
        val events = auditEvents(tenant, "payroll_settings.update")
        assertEquals(2, events.size)
        assertTrue(events[0].before!!.contains("\"hourDivisor\": 240"), events[0].before)
        assertTrue(events[0].after!!.contains("\"hourDivisor\": 200"), events[0].after)
        assertTrue(events[1].after!!.contains("MENSUAL"), events[1].after)
    }

    @Test
    fun `TC-PRL-041-02 every field error`() {
        val tenant = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.SETTINGS)
        val answer =
            hr
                .put(
                    path,
                    """{"hourDivisor":0,"aguinaldoBp":833,"bono14Bp":833,"severanceBp":972,"vacationBp":417,""" +
                        """"defaultFrequency":"SEMANAL","foo":1}""",
                    "\"0\"",
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        val fields = JsonPath.read<List<String>>(answer.body(), "$.fieldErrors[*].field").toSet()
        // The four rates are unknown fields now (UC-PRL-041, T-PRL P2).
        assertEquals(
            setOf("hourDivisor", "aguinaldoBp", "bono14Bp", "severanceBp", "vacationBp", "defaultFrequency", "foo"),
            fields,
        )
        assertTrue(
            JsonPath.read<List<String>>(answer.body(), "$.fieldErrors[?(@.field=='aguinaldoBp')].code").all { it == "UNKNOWN_FIELD" },
        )
        assertTrue(TestTenants.query(tenant, "SELECT id FROM payroll_settings").isEmpty())
        // MENSUAL_ANTICIPO is a file's frequency, never the company's default.
        hr
            .put(path, body(frequency = "MENSUAL_ANTICIPO"), "\"0\"")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("defaultFrequency"))
    }

    @Test
    fun `TC-PRL-041-03 stale version and no permission`() {
        val tenant = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.SETTINGS)
        hr.put(path, body(divisor = 200), "\"0\"").andExpect(status().isOk)
        hr.put(path, body(divisor = 201), "\"1\"").andExpect(status().isOk)
        hr
            .put(path, body(divisor = 202), "\"1\"")
            .andExpect(status().isPreconditionFailed)
            .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
            .andExpect(jsonPath("$.params.current").value(2))
        signedIn(tenant, PrlPermissions.READ)
            .put(path, body(divisor = 203), "\"2\"")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("payroll.settings"))
    }

    @Test
    fun `TC-PRL-001-03 the employer's IGSS number`() {
        val tenant = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.SETTINGS)
        hr
            .get(path)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.employerIgssNumber").doesNotExist())
            .andExpect(jsonPath("$.version").value(0))
        hr.put(path, withNumber("1234567"), "\"0\"").andExpect(status().isOk)
        hr.get(path).andExpect(jsonPath("$.employerIgssNumber").value("1234567"))
    }

    @Test
    fun `TC-PRL-041-06 the employer's IGSS number is set while empty, then only held by this PUT`() {
        val tenant = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.SETTINGS)
        // Empty: this write may set it, stored and audited.
        hr
            .put(path, withNumber("1234567"), "\"0\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.employerIgssNumber").value("1234567"))
        val events = auditEvents(tenant, "payroll_settings.update")
        assertEquals(1, events.size)
        assertTrue(events[0].after!!.contains("1234567"), events[0].after)
        // The format is checked first.
        hr
            .put(path, withNumber("12A4"), "\"1\"")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("employerIgssNumber"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        hr
            .put(path, withNumber("1".repeat(21)), "\"1\"")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("employerIgssNumber"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        // Held: another number and a clear are refused (the number changes only by an authorised `IDENTIDAD` request) ...
        hr
            .put(path, withNumber("7654321"), "\"1\"")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.fieldErrors[0].field").value("employerIgssNumber"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
            .andExpect(jsonPath("$.fieldErrors[0].params.reason").value("HELD"))
        hr
            .put(path, body(), "\"1\"")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        // ... even together with a change the PUT does allow, and nothing is written.
        hr.put(path, withNumber("7654321", divisor = 200), "\"1\"").andExpect(status().isBadRequest)
        hr
            .get(path)
            .andExpect(jsonPath("$.employerIgssNumber").value("1234567"))
            .andExpect(jsonPath("$.hourDivisor").value(240))
            .andExpect(jsonPath("$.version").value(1))
        assertEquals(1, auditEvents(tenant, "payroll_settings.update").size)
        // ... while the same number with another divisor is an ordinary change.
        hr
            .put(path, withNumber("1234567", divisor = 200), "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.employerIgssNumber").value("1234567"))
            .andExpect(jsonPath("$.hourDivisor").value(200))
            .andExpect(jsonPath("$.version").value(2))
    }

    private fun withNumber(
        number: String,
        divisor: Int = 240,
    ) = """{"hourDivisor":$divisor,"defaultFrequency":"QUINCENAL","employerIgssNumber":"$number"}"""

    // UC-PRL-002

    @Test
    fun `TC-PRL-002-01 the rows of 2026`() {
        val reader = signedIn(TestTenants.create(), PrlPermissions.READ)
        val answer = reader.get(legal, "date" to "2026-11-30").andExpect(status().isOk)
        val keys = answer.read<List<String>>("$.items[*].key")
        assertEquals(keys.sorted(), keys)
        assertTrue(keys.containsAll(com.bbacore.tax.api.LegalParameters.PAYROLL_KEYS), keys.toString())
        answer
            .andExpect(jsonPath("$.date").value("2026-11-30"))
            .andExpect(jsonPath("$.items[?(@.key == 'IGSS_LABORAL_BP')].value").value(483))
            .andExpect(jsonPath("$.items[?(@.key == 'IGSS_LABORAL_BP')].unit").value("BP"))
            .andExpect(jsonPath("$.items[?(@.key == 'SALARIO_MINIMO_CE1_NO_AGRICOLA')].value").value(400228))
            .andExpect(jsonPath("$.items[?(@.key == 'SALARIO_MINIMO_CE1_NO_AGRICOLA')].unit").value("CENTS"))
            .andExpect(jsonPath("$.missing").isEmpty)
        // Rows load pending the reviewer's signature (ADR-0012 as amended).
        assertTrue(answer.read<List<String>>("$.items[*].review").all { it == "PENDIENTE" })
    }

    @Test
    fun `TC-PRL-002-02 2027 has no minimum wage yet`() {
        val reader = signedIn(TestTenants.create(), PrlPermissions.READ)
        val answer = reader.get(legal, "date" to "2027-01-15").andExpect(status().isOk)
        val missing = answer.read<List<String>>("$.missing").toSet()
        val expected =
            setOf(
                "SALARIO_MINIMO_CE1_NO_AGRICOLA",
                "SALARIO_MINIMO_CE1_AGRICOLA",
                "SALARIO_MINIMO_CE1_EXPORTADORA",
                "SALARIO_MINIMO_CE2_NO_AGRICOLA",
                "SALARIO_MINIMO_CE2_AGRICOLA",
                "SALARIO_MINIMO_CE2_EXPORTADORA",
                "ISR_ASALARIADO_DEDUCCION_UNICA",
            )
        assertEquals(expected, missing)
        assertTrue(answer.read<List<String>>("$.items[*].key").contains("IGSS_LABORAL_BP"))
    }

    @Test
    fun `TC-PRL-002-03 invalid date, no permission`() {
        val tenant = TestTenants.create()
        signedIn(tenant, PrlPermissions.READ)
            .get(legal, "date" to "2026-13-01")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value("date"))
        signedIn(tenant, PrlPermissions.ATTENDANCE)
            .get(legal)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("payroll.read"))
    }
}
