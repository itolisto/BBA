package com.bbacore.payroll.prl.settlement

import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * V338 HR-5 stage 1 (BR-PRL-082; UC-PRL-036..038): the finiquito draft, computed and checked. Every person is invented and every amount
 * worked by hand (the arithmetic itself is `SettlementComputationTest`). The "long" file is hired 2020-03-15 and its last day is
 * 2026-12-15: the aguinaldo's cycle holds 15 of 365 days (Q12 000.00 x 15 / 365 = Q493.15), Bono 14's 168 of 365 (Q5 523.29), the
 * vacation 276 of 365 days of the anniversary year (6 342 thousandths pending, Q760.60 at Q3 600.00 / 30) and the severance is
 * Q3 500.00 a month times 6 years and 276/365 (Q23 646.58).
 */
class SettlementApiTest : AbstractApiTest() {
    private val files = "/api/v1/payroll/employees"
    private val drafts = "/api/v1/payroll/settlement-drafts"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_900_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create")
        val approver = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val payer = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.READ)
        val reader = signedIn(tenant, PrlPermissions.READ)
        val writerOnly = signedIn(tenant, PrlPermissions.EMPLOYEE)
        val nobody = signedIn(tenant, "employee.read")
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")

        init {
            LedgerSeed.openYear(tenant, 2026)
            listOf(
                "PROVISION_AGUINALDO" to "231010201",
                "PROVISION_BONO14" to "231010202",
                "PROVISION_SEVERANCE" to "231010203",
                "PROVISION_VACATION" to "231010204",
            ).forEach { (role, code) ->
                owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')")
            }
        }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        fun refusedWith(sql: String): String =
            (runCatching { owner(sql) }.exceptionOrNull() as java.sql.SQLException?)?.message ?: error("not refused: $sql")

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        /** A file of an invented employee with verified bank details, hired on [hire] (moved there as the owner role when it is early). */
        fun file(
            code: String,
            hire: String = "2020-03-15",
        ): String {
            val partner =
                hr
                    .post(
                        "/api/v1/employees",
                        """{"name":"Empleado Demo $code","cui":"${cuis++}","bankName":"Banco demo","bankAccountType":"MONETARIA",""" +
                            """"bankAccountNumber":"00$cuis"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            val file =
                hr
                    .post(
                        files,
                        """{"employeeId":"$partner","employeeCode":"$code","scheme":"TURNOS","frequency":"QUINCENAL",""" +
                            """"position":"Puesto demo","hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                            """"branchId":"$branch","monthlySalary":400228,"costCentreId":"$costCentre","businessLineId":"$businessLine"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            owner(
                "UPDATE employee SET bank_verified = true, updated_by = '${UUID.randomUUID()}', updated_at = now(), " +
                    "version = version + 1 WHERE id = '$partner'",
            )
            if (hire != "2026-02-01") moveHire(file, hire)
            return file
        }

        /** The hire date moved earlier behind the request flow's back, as the owner role (a later hire is refused by the file's guard). */
        fun moveHire(
            file: String,
            hire: String,
        ) = owner("UPDATE payroll_employee SET hire_date = '$hire', version = version + 1 WHERE id = '$file'")

        fun bank(): UUID =
            UUID.randomUUID().also {
                owner(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, " +
                        "active, currency) VALUES ('$it', '$tenant', 'Cuenta demo', 'Banco', 'MONETARIA', '${++cuis}', " +
                        "'${chart.getValue("111020101")}', true, 'GTQ')",
                )
            }

        /** A severance application of [amount] against an opening of [opening], authorised by another person; paid when [pay]. */
        fun severance(
            file: String,
            opening: Long,
            amount: Long,
            pay: Boolean,
            bank: UUID? = null,
        ): String {
            val hire = query("SELECT hire_date::text AS d FROM payroll_employee WHERE id = ?", UUID.fromString(file)).single()["d"]
            val openingId =
                hr
                    .post(
                        "$files/$file/benefit-openings",
                        """{"benefit":"INDEMNIZACION","cycleStart":"$hire","amount":$opening,"reference":"Saldo inicial"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            approver
                .post(
                    "/api/v1/payroll/benefit-openings/$openingId/approve",
                    null,
                    mapOf("If-Match" to "\"1\""),
                ).andExpect(status().isOk)
            val id =
                hr
                    .post(
                        "$files/$file/benefit-applications",
                        """{"benefit":"INDEMNIZACION","amount":$amount,"date":"2026-11-15","reference":"Solicitud escrita"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            approver.post("/api/v1/payroll/benefit-applications/$id/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
            if (pay) {
                payer
                    .post(
                        "/api/v1/payroll/benefit-applications/$id/payment",
                        """{"bankAccountId":"${checkNotNull(
                            bank,
                        )}","date":"2026-12-01","method":"TRANSFERENCIA","reference":"TRF-${++cuis}"}""",
                        key(),
                    ).andExpect(status().isCreated)
            }
            return id
        }

        fun save(
            file: String,
            body: String = body(),
            version: Int? = null,
            client: TestClient = hr,
        ): ResultActions = client.put("$files/$file/settlement-draft", body, version?.let { "\"$it\"" })
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.fieldCodes(): Map<String, String> =
        JsonPath.read<List<Map<String, Any>>>(body(), "$.fieldErrors").associate { it["field"] as String to it["code"] as String }

    /** The typed figures of the "long" file's draft; [changes] replaces fields of the default body. */
    private fun body(vararg changes: Pair<String, Any?>): String {
        val values =
            linkedMapOf<String, Any?>(
                "lastDay" to "2026-12-15",
                "cause" to "DESPIDO_INJUSTIFICADO",
                "severanceDecision" to "SI",
                "basis" to "Expediente de prueba, criterio revisado",
                "aguinaldoBase" to 1_200_000,
                "aguinaldoPaid" to 0,
                "bono14Base" to 1_200_000,
                "bono14Paid" to 0,
                "vacationCarryDays" to 0,
                "vacationAnnualDays" to 15_000,
                "vacationUsedDays" to 5_000,
                "vacationBase" to 360_000,
                "severanceBase" to 300_000,
                "averageMonths" to 6,
                "aguinaldoInAverage" to 150_000,
                "bono14InAverage" to 150_000,
                "severancePaidOutside" to 0,
            )
        changes.forEach { (name, value) ->
            if (value == null &&
                name.startsWith("-")
            ) {
                values.remove(name.drop(1))
            } else {
                values[name] = value
            }
        }
        return values.entries.joinToString(",", "{", "}") { (name, value) ->
            "\"$name\":" +
                (if (value is String) "\"$value\"" else "$value")
        }
    }

    private fun line(
        response: ResultActions,
        concept: String,
    ): Map<String, Any?> =
        response
            .read<List<Map<String, Any?>>>("$.computation.lines")
            .single { it["concept"] == concept }

    // ---- UC-PRL-036 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-036-01 the first save, then a replacement`() {
        val c = Company()
        val file = c.file("FQ-1")
        val first = c.save(file).andExpect(status().isOk).andExpect(header().string("ETag", "\"1\""))
        assertEquals(49_315, line(first, "AGUINALDO")["earned"].toString().toInt())
        assertEquals(552_329, line(first, "BONO14")["earned"].toString().toInt())
        val vacation = line(first, "VACACION")
        assertEquals(6_342, vacation["quantity"].toString().toInt())
        assertEquals(76_110, vacation["earned"].toString().toInt())
        assertEquals(2_364_658, line(first, "INDEMNIZACION")["earned"].toString().toInt())
        first
            .andExpect(jsonPath("$.computation.total").value(3_042_412))
            .andExpect(jsonPath("$.computation.subtotal").value(false))
            .andExpect(jsonPath("$.computation.needsReview").value(false))
            .andExpect(jsonPath("$.employeeCode").value("FQ-1"))
            .andExpect(jsonPath("$.employeeName").value("Empleado Demo FQ-1"))
            .andExpect(jsonPath("$.fileStatus").value("ACTIVO"))
            .andExpect(jsonPath("$.version").value(1))
        assertEquals(1, auditEvents(c.tenant, "payroll_settlement_draft.save").size)

        // The second save replaces every figure at the version read.
        val second =
            c
                .save(file, body("severanceDecision" to "NO", "aguinaldoBase" to 0, "bono14Base" to 0, "vacationBase" to 0), version = 1)
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.aguinaldoBase").value(0))
                .andExpect(jsonPath("$.severanceDecision").value("NO"))
                .andExpect(jsonPath("$.computation.total").value(0))
        assertEquals(0, line(second, "INDEMNIZACION")["earned"].toString().toInt())
        c.reader
            .get("$files/$file/settlement-draft")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(2))
        val events = auditEvents(c.tenant, "payroll_settlement_draft.save")
        assertEquals(2, events.size)
        assertTrue(events[1].before!!.contains("aguinaldoBase"), "the second event carries the figures before")
        assertTrue(events.none { it.after!!.contains("Expediente de prueba") }, "the free text of the basis stays out of the audit")
        assertEquals(
            1,
            c
                .query("SELECT count(*) AS n FROM payroll_settlement_draft")
                .single()["n"]
                .toString()
                .toInt(),
        )
    }

    @Test
    fun `TC-PRL-036-02 a stale, missing or unexpected version`() {
        val c = Company()
        val file = c.file("FQ-2")
        c.save(file, version = 1).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(0))
        c.save(file).andExpect(status().isOk)
        c.save(file, body("basis" to "Segunda versión"), version = 1).andExpect(status().isOk)
        c.save(file).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(2))
        c.save(file, version = 1).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(2))
        c.hr.put("$files/$file/settlement-draft", body(), "2").andExpect(status().isBadRequest)
        c.reader.get("$files/$file/settlement-draft").andExpect(jsonPath("$.basis").value("Segunda versión"))
    }

    @Test
    fun `TC-PRL-036-03 every field error`() {
        val c = Company()
        val file = c.file("FQ-3")
        val codes =
            c
                .save(
                    file,
                    body(
                        "-lastDay" to null,
                        "averageMonths" to 7,
                        "vacationAnnualDays" to 14_000,
                        "cause" to "OTRO",
                        "basis" to "ab",
                        "aguinaldoBase" to -1,
                        "severanceDecision" to "TAL VEZ",
                        "bono14Paid" to 100_000_001,
                        "foo" to 1,
                    ),
                ).andExpect(status().isBadRequest)
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes()
        assertEquals("REQUIRED", codes["lastDay"])
        assertEquals("OUT_OF_RANGE", codes["averageMonths"])
        assertEquals("OUT_OF_RANGE", codes["vacationAnnualDays"])
        assertEquals("NOT_ALLOWED_VALUE", codes["cause"])
        assertEquals("TOO_SHORT", codes["basis"])
        assertEquals("OUT_OF_RANGE", codes["aguinaldoBase"])
        assertEquals("NOT_ALLOWED_VALUE", codes["severanceDecision"])
        assertEquals("OUT_OF_RANGE", codes["bono14Paid"])
        assertEquals("UNKNOWN_FIELD", codes["foo"])
        c
            .save(
                file,
                body("lastDay" to "2020-03-14"),
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("lastDay"))
        c.save(file, body("lastDay" to "2026-02-30")).expectError(400, "VALIDATION_FAILED")
        assertEquals(
            0,
            c
                .query("SELECT count(*) AS n FROM payroll_settlement_draft")
                .single()["n"]
                .toString()
                .toInt(),
        )
    }

    @Test
    fun `TC-PRL-036-04 what was paid exceeds what the cycle earned`() {
        val c = Company()
        val file = c.file("FQ-4")
        // The aguinaldo earned is Q493.15 (49 315 cents): exactly that paid is allowed, a cent more is not.
        c
            .save(file, body("aguinaldoPaid" to 49_316))
            .expectError(422, "PRL_SETTLEMENT_INVALID")
            .andExpect(jsonPath("$.params.reason").value("APPLIED_EXCEEDS_EARNED"))
            .andExpect(jsonPath("$.params.concept").value("AGUINALDO"))
        c
            .save(file, body("bono14Paid" to 552_330))
            .expectError(422, "PRL_SETTLEMENT_INVALID")
            .andExpect(jsonPath("$.params.reason").value("APPLIED_EXCEEDS_EARNED"))
            .andExpect(jsonPath("$.params.concept").value("BONO14"))
        assertEquals(
            0,
            c
                .query("SELECT count(*) AS n FROM payroll_settlement_draft")
                .single()["n"]
                .toString()
                .toInt(),
        )
        val edge = c.save(file, body("aguinaldoPaid" to 49_315, "bono14Paid" to 552_329)).andExpect(status().isOk)
        assertEquals(0, line(edge, "AGUINALDO")["pending"].toString().toInt())
    }

    @Test
    fun `TC-PRL-036-05 vacation days used above those available`() {
        val c = Company()
        val file = c.file("FQ-5")
        // Available: 15 000 x 276 / 365 = 11 342.46 thousandths.
        c
            .save(file, body("vacationUsedDays" to 12_000))
            .expectError(422, "PRL_SETTLEMENT_INVALID")
            .andExpect(jsonPath("$.params.reason").value("VACATION_NEGATIVE"))
        c
            .save(file, body("vacationUsedDays" to 11_342))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.computation.lines[2].quantity").value(0))
    }

    @Test
    fun `TC-PRL-036-06 the months and the base of the severance`() {
        val c = Company()
        val recent = c.file("FQ-6A", hire = "2026-02-01")
        val long = c.file("FQ-6B")
        // 89 days worked by 2026-04-30: at most 3 months (and a tenth).
        val worked = arrayOf("lastDay" to "2026-04-30", "vacationUsedDays" to 0)
        c
            .save(recent, body(*worked, "averageMonths" to 6))
            .expectError(422, "PRL_SETTLEMENT_INVALID")
            .andExpect(jsonPath("$.params.reason").value("MONTHS_INVALID"))
        c
            .save(long, body("averageMonths" to 5))
            .expectError(422, "PRL_SETTLEMENT_INVALID")
            .andExpect(jsonPath("$.params.reason").value("MONTHS_INVALID"))
        c
            .save(long, body("severanceBase" to 0))
            .expectError(422, "PRL_SETTLEMENT_INVALID")
            .andExpect(jsonPath("$.params.reason").value("BASE_MISSING"))
        c.save(recent, body(*worked, "averageMonths" to 3)).andExpect(status().isOk)
        // With NO the severance is not computed: no months, no base needed.
        c.save(long, body("severanceDecision" to "NO", "averageMonths" to 5, "severanceBase" to 0)).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-036-07 another company's file and the permission`() {
        val a = Company()
        val b = Company()
        val foreign = b.file("FQ-7B")
        a.save(foreign).expectError(404, "RESOURCE_NOT_FOUND")
        a.hr.get("$files/$foreign/settlement-draft").expectError(404, "RESOURCE_NOT_FOUND")
        val own = a.file("FQ-7A")
        a
            .save(
                own,
                client = a.reader,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.employee"))
        a.save(own, client = a.nobody).expectError(403, "AUTH_FORBIDDEN")
        a.save(own, client = a.writerOnly).andExpect(status().isOk)
        a.writerOnly
            .get(
                "$files/$own/settlement-draft",
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.read"))
        assertEquals(
            0,
            b
                .query("SELECT count(*) AS n FROM payroll_settlement_draft")
                .single()["n"]
                .toString()
                .toInt(),
        )
        assertEquals(
            1,
            a
                .query("SELECT count(*) AS n FROM payroll_settlement_draft")
                .single()["n"]
                .toString()
                .toInt(),
        )
        b.save(foreign).andExpect(status().isOk)
        a.reader.get(drafts).andExpect(jsonPath("$.page.total").value(1))
    }

    @Test
    fun `TC-PRL-036-08 a file that is already BAJA`() {
        val c = Company()
        val file = c.file("FQ-8")
        val etag =
            c.hr
                .get("$files/$file")
                .andReturn()
                .response
                .getHeader("ETag")!!
        c.hr
            .post("$files/$file/termination", """{"terminationDate":"2026-12-15","reason":"Renuncia"}""", mapOf("If-Match" to etag))
            .andExpect(status().isOk)
        c.save(file).andExpect(status().isOk).andExpect(jsonPath("$.fileStatus").value("BAJA"))
        c.reader.get("$files/$file/settlement-draft").andExpect(jsonPath("$.fileStatus").value("BAJA"))
    }

    @Test
    fun `TC-PRL-036-09 severance already paid is netted`() {
        val c = Company()
        val file = c.file("FQ-9")
        val bank = c.bank()
        // A paid application of Q2 000.00, then one authorised and not paid (Q300.00), which is not netted.
        c.severance(file, opening = 250_000, amount = 200_000, pay = true, bank = bank)
        val waiting =
            c.hr
                .post(
                    "$files/$file/benefit-applications",
                    """{"benefit":"INDEMNIZACION","amount":30000,"date":"2026-11-16","reference":"Otra solicitud"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.approver
            .post(
                "/api/v1/payroll/benefit-applications/$waiting/approve",
                null,
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)

        // SI with Q500.00 paid outside: 2 364 658 - 250 000 = 2 114 658.
        val netted =
            c
                .save(file, body("severancePaidOutside" to 50_000))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.computation.severanceCashPaid").value(200_000))
                .andExpect(jsonPath("$.computation.severancePaidOutside").value(50_000))
                .andExpect(jsonPath("$.computation.total").value(49_315 + 552_329 + 76_110 + 2_114_658))
                .andExpect(jsonPath("$.computation.needsReview").value(false))
        assertEquals(250_000, line(netted, "INDEMNIZACION")["paid"].toString().toInt())
        assertEquals(2_114_658, line(netted, "INDEMNIZACION")["pending"].toString().toInt())

        // The paid exceeds the severance: the net is negative, saved and flagged, not refused.
        val over =
            c
                .save(file, body("severancePaidOutside" to 3_000_000), version = 1)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.computation.needsReview").value(true))
        assertEquals(2_364_658 - 3_200_000, line(over, "INDEMNIZACION")["pending"].toString().toInt())
        assertEquals(49_315 + 552_329 + 76_110 + 2_364_658 - 3_200_000, over.read<Int>("$.computation.total"))

        // NO: the line earns 0 and the paid severance still shows, so the net is negative and flagged.
        val no =
            c
                .save(file, body("severanceDecision" to "NO", "severancePaidOutside" to 50_000), version = 2)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.computation.needsReview").value(true))
                .andExpect(jsonPath("$.computation.subtotal").value(false))
        assertEquals(0, line(no, "INDEMNIZACION")["earned"].toString().toInt())
        assertEquals(250_000, line(no, "INDEMNIZACION")["paid"].toString().toInt())
        assertEquals(-250_000, line(no, "INDEMNIZACION")["pending"].toString().toInt())

        // PENDIENTE: nothing is netted, the paid severance shows, the total is a subtotal.
        val pending =
            c
                .save(file, body("severanceDecision" to "PENDIENTE", "severancePaidOutside" to 50_000), version = 3)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.computation.subtotal").value(true))
                .andExpect(jsonPath("$.computation.needsReview").value(false))
                .andExpect(jsonPath("$.computation.total").value(49_315 + 552_329 + 76_110))
        assertEquals(250_000, line(pending, "INDEMNIZACION")["paid"].toString().toInt())
        assertEquals(0, line(pending, "INDEMNIZACION")["pending"].toString().toInt())
    }

    @Test
    fun `TC-PRL-036-10 nothing else is written`() {
        val c = Company()
        val file = c.file("FQ-10")
        val bank = c.bank()
        c.severance(file, opening = 100_000, amount = 100_000, pay = true, bank = bank)

        fun counts() =
            listOf(
                "journal_entry",
                "journal_entry_line",
                "payroll_benefit_application",
                "payroll_benefit_opening",
                "payroll_run",
                "payroll_payment",
                "payroll_salary",
            ).map {
                it to
                    c
                        .query("SELECT count(*) AS n FROM $it")
                        .single()["n"]
                        .toString()
                        .toInt()
            } +
                (
                    "file" to
                        c
                            .query(
                                "SELECT version FROM payroll_employee WHERE id = ?",
                                UUID.fromString(file),
                            ).single()["version"]
                            .toString()
                            .toInt()
                )
        val before = counts()
        c.save(file).andExpect(status().isOk)
        c.save(file, body("severanceDecision" to "NO"), version = 1).andExpect(status().isOk)
        assertEquals(before, counts())
    }

    // ---- UC-PRL-037 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-037-01 the draft and its table`() {
        val c = Company()
        val file = c.file("FR-1")
        c.save(file).andExpect(status().isOk)
        val read =
            c.reader
                .get("$files/$file/settlement-draft")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        read
            .andExpect(jsonPath("$.hireDate").value("2020-03-15"))
            .andExpect(jsonPath("$.lastDay").value("2026-12-15"))
            .andExpect(jsonPath("$.vacationBase").value(360_000))
        val lines = read.read<List<Map<String, Any?>>>("$.computation.lines")
        assertEquals(listOf("AGUINALDO", "BONO14", "VACACION", "INDEMNIZACION"), lines.map { it["concept"] })
        lines.forEach { assertEquals(it["earned"].toString().toLong() - it["paid"].toString().toLong(), it["pending"].toString().toLong()) }
        assertEquals(lines.sumOf { it["pending"].toString().toLong() }, read.read<Number>("$.computation.total").toLong())
        val aguinaldo = lines.first()
        assertEquals("2026-12-01", aguinaldo["periodStart"])
        assertEquals(15, aguinaldo["days"].toString().toInt())
        assertEquals(365, aguinaldo["cycleDays"].toString().toInt())
        val severance = lines.last()
        assertEquals(6, severance["years"].toString().toInt())
        assertEquals(276, severance["days"].toString().toInt())
        assertEquals(350_000, severance["base"].toString().toInt())
    }

    @Test
    fun `TC-PRL-037-02 no draft, another company's file, no permission`() {
        val a = Company()
        val b = Company()
        val file = a.file("FR-2")
        a.reader.get("$files/$file/settlement-draft").expectError(404, "RESOURCE_NOT_FOUND")
        a.reader.get("$files/not-an-id/settlement-draft").expectError(404, "RESOURCE_NOT_FOUND")
        a.save(file).andExpect(status().isOk)
        b.reader.get("$files/$file/settlement-draft").expectError(404, "RESOURCE_NOT_FOUND")
        a.nobody.get("$files/$file/settlement-draft").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PRL-037-03 a draft that no longer computes`() {
        val c = Company()
        val file = c.file("FR-3", hire = "2026-02-01")
        // 89 days worked: 3 months are valid.
        c.save(file, body("lastDay" to "2026-04-30", "vacationUsedDays" to 0, "averageMonths" to 3)).andExpect(status().isOk)
        // The hire moves back years: from then on only 6 months are valid, and the stored draft says so instead of failing.
        c.moveHire(file, "2020-03-15")
        c.reader
            .get("$files/$file/settlement-draft")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.computation").doesNotExist())
            .andExpect(jsonPath("$.computationError.reason").value("MONTHS_INVALID"))
            .andExpect(jsonPath("$.averageMonths").value(3))
        c.reader
            .get(drafts)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].total").doesNotExist())
            .andExpect(jsonPath("$.items[0].employeeCode").value("FR-3"))
    }

    // ---- UC-PRL-038 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-038-01 filters, sort, totals and the permission`() {
        val c = Company()
        val other = Company()
        val bank = c.bank()
        val first = c.file("FL-1")
        val second = c.file("FL-2")
        val third = c.file("FL-3")
        c.severance(first, opening = 250_000, amount = 200_000, pay = true, bank = bank)
        c.save(first).andExpect(status().isOk)
        c.save(second, body("severanceDecision" to "PENDIENTE")).andExpect(status().isOk)
        c.save(third, body("severanceDecision" to "NO", "cause" to "RENUNCIA")).andExpect(status().isOk)
        val etag =
            c.hr
                .get("$files/$third")
                .andReturn()
                .response
                .getHeader("ETag")!!
        c.hr
            .post("$files/$third/termination", """{"terminationDate":"2026-12-15","reason":"Renuncia"}""", mapOf("If-Match" to etag))
            .andExpect(status().isOk)
        other.save(other.file("FL-9")).andExpect(status().isOk)

        val all =
            c.reader
                .get(drafts)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.page.total").value(3))
        assertEquals(listOf("FL-3", "FL-2", "FL-1"), all.read<List<String>>("$.items[*].employeeCode"))
        val items = all.read<List<Map<String, Any?>>>("$.items")
        val byCode = items.associateBy { it["employeeCode"] }
        // Each total is UC-PRL-037's: FL-1 pays Q2 000.00 of severance already, FL-2 is a subtotal, FL-3 owes none and flags the paid... none.
        assertEquals(49_315 + 552_329 + 76_110 + 2_164_658, byCode.getValue("FL-1")["total"].toString().toInt())
        assertEquals(false, byCode.getValue("FL-1")["needsReview"])
        assertEquals(true, byCode.getValue("FL-2")["subtotal"])
        assertEquals(49_315 + 552_329 + 76_110, byCode.getValue("FL-2")["total"].toString().toInt())
        assertEquals("BAJA", byCode.getValue("FL-3")["fileStatus"])
        assertEquals("Empleado Demo FL-1", byCode.getValue("FL-1")["employeeName"])
        for (item in items) {
            val one =
                c.reader
                    .get("$files/${item["employeeId"]}/settlement-draft")
                    .read<Number>("$.computation.total")
                    .toLong()
            assertEquals(one, item["total"].toString().toLong())
        }

        c.reader.get(drafts, "severanceDecision" to "NO").andExpect(jsonPath("$.page.total").value(1))
        c.reader.get(drafts, "severanceDecision" to "NO", "severanceDecision" to "PENDIENTE").andExpect(jsonPath("$.page.total").value(2))
        c.reader.get(drafts, "fileStatus" to "BAJA").andExpect(jsonPath("$.items[0].employeeCode").value("FL-3"))
        assertEquals(
            listOf("FL-1", "FL-2", "FL-3"),
            c.reader.get(drafts, "sort" to "employeeCode").read<List<String>>("$.items[*].employeeCode"),
        )
        assertEquals(
            listOf("FL-3", "FL-2", "FL-1"),
            c.reader.get(drafts, "sort" to "-employeeCode").read<List<String>>("$.items[*].employeeCode"),
        )
        c.reader
            .get(
                drafts,
                "size" to "2",
            ).andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.page.hasNext").value(true))
        c.reader.get(drafts, "severanceDecision" to "TAL").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get(drafts, "fileStatus" to "INACTIVO").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get(drafts, "sort" to "basis").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get(drafts, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        c.reader.get(drafts, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
        c.nobody
            .get(drafts)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.read"))
    }

    // ---- the database -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-036-13 the database's guard and checks`() {
        val c = Company()
        val file = c.file("FQ-13")
        val other = c.file("FQ-13B")

        fun insert(
            fileId: String,
            vararg changes: Pair<String, String>,
        ): String {
            val values =
                linkedMapOf(
                    "id" to "'${UUID.randomUUID()}'",
                    "tenant_id" to "'${c.tenant}'",
                    "payroll_employee_id" to "'$fileId'",
                    "last_day" to "'2026-12-15'",
                    "cause" to "'RENUNCIA'",
                    "severance_decision" to "'NO'",
                    "basis" to "'Expediente demo'",
                    "aguinaldo_base" to "0",
                    "aguinaldo_paid" to "0",
                    "bono14_base" to "0",
                    "bono14_paid" to "0",
                    "vacation_carry_days" to "0",
                    "vacation_annual_days" to "15000",
                    "vacation_used_days" to "0",
                    "vacation_base" to "0",
                    "severance_base" to "0",
                    "average_months" to "6",
                    "aguinaldo_in_average" to "0",
                    "bono14_in_average" to "0",
                    "severance_paid_outside" to "0",
                    "saved_by" to "'${UUID.randomUUID()}'",
                    "saved_at" to "now()",
                    "created_by" to "'${UUID.randomUUID()}'",
                    "updated_at" to "now()",
                    "updated_by" to "NULL",
                    "version" to "1",
                )
            changes.forEach { values[it.first] = it.second }
            // The guard keeps the last save equal to the last update (BR-PRL-082).
            if (values["updated_by"] == "NULL") values["updated_by"] = values.getValue("saved_by")
            return "INSERT INTO payroll_settlement_draft (${values.keys.joinToString()}) VALUES (${values.values.joinToString()})"
        }
        assertTrue(c.refusedWith(insert(file, "version" to "2")).contains("version 1"))
        assertTrue(c.refusedWith(insert(file, "last_day" to "'2020-03-14'")).contains("hire date"))
        assertTrue(c.refusedWith(insert(file, "average_months" to "7")).contains("payroll_settlement_draft_months_ck"))
        assertTrue(c.refusedWith(insert(file, "vacation_annual_days" to "14999")).contains("payroll_settlement_draft_annual_ck"))
        assertTrue(c.refusedWith(insert(file, "severance_paid_outside" to "1000000001")).contains("payroll_settlement_draft_outside_ck"))
        assertTrue(c.refusedWith(insert(file, "severance_decision" to "'QUIZA'")).contains("payroll_settlement_draft_decision_ck"))
        assertTrue(c.refusedWith(insert(file, "saved_at" to "now() + interval '1 day'")).contains("last save"))
        assertTrue(c.refusedWith(insert(UUID.randomUUID().toString())).contains("hire date"))
        c.owner(insert(file))
        assertTrue(c.refusedWith(insert(file)).contains("payroll_settlement_draft_file_uq"))

        fun update(set: String) = "UPDATE payroll_settlement_draft SET $set WHERE payroll_employee_id = '$file'"
        assertTrue(c.refusedWith(update("basis = 'Otro texto'")).contains("version goes up by one"))
        assertTrue(c.refusedWith(update("payroll_employee_id = '$other', version = version + 1")).contains("never change"))
        assertTrue(c.refusedWith(update("created_by = '${UUID.randomUUID()}', version = version + 1")).contains("never change"))
        assertTrue(c.refusedWith(update("last_day = '2020-01-01', version = version + 1")).contains("hire date"))
        assertTrue(c.refusedWith("DELETE FROM payroll_settlement_draft").isNotEmpty())
        assertTrue(c.refusedWith("TRUNCATE payroll_settlement_draft").isNotEmpty())
        // Another company sees none of it (row level security, forced).
        assertEquals(
            0,
            Company()
                .query("SELECT count(*) AS n FROM payroll_settlement_draft")
                .single()["n"]
                .toString()
                .toInt(),
        )
    }
}
