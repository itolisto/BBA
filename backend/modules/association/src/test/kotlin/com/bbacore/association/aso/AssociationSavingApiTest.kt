package com.bbacore.association.aso

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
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
import java.util.concurrent.CompletableFuture

/**
 * UC-ASO-020..026 (T-ASOC S2, ADR-0030): a member's savings and contributions. Every member and person here is invented
 * ("Asociado demo N", `example.test`); the dates of the payroll records are fixed in 2025 (past, after the affiliation) and those of
 * the movements are relative to today.
 */
class AssociationSavingApiTest : AbstractApiTest() {
    private val base = "/api/v1/association"
    private val today get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    private fun day(back: Long) = today.minusDays(back).toString()

    /** An association with its operator (records), a manager (voids), an administrator (both), a reader and a stranger's company. */
    private inner class Org(
        val tenant: UUID = TestTenants.create(),
    ) {
        val operator = signedIn(tenant, READ, CREATE, UPDATE, SAVING_CREATE)
        val manager = signedIn(tenant, READ, SAVING_VOID)
        val admin = signedIn(tenant, READ, SAVING_CREATE, SAVING_VOID)
        val reader = signedIn(tenant, READ)
        private var employer = 1

        /** Who recorded the owner-role rows of `raw`: `created_by` is mandatory. */
        val operatorId: String by lazy { userId(operator) }

        init {
            TestTenants.asOwner(tenant) { c ->
                c.prepareStatement("INSERT INTO association_settings (tenant_id) VALUES (?)").use {
                    it.setObject(1, tenant)
                    it.executeUpdate()
                }
            }
            // BR-ASO-029: a record is refused where the ledger has no open month for its date: the payroll tests' fixed 2020, 2024 and 2025, and today's years.
            setOf(2020, 2024, 2025, today.year - 1, today.year).forEach { LedgerSeed.openYear(tenant, it) }
        }

        fun member(fields: String = ""): String =
            operator
                .post(
                    "$base/members",
                    """{"employerCode":"E-${employer++}","name":"Asociado demo $employer"${if (fields.isEmpty()) "" else ",$fields"}}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        fun active(): String = member(""""status":"ACTIVO","hiredOn":"2019-01-10","affiliatedOn":"2020-02-15"""")

        fun instruction(
            id: String,
            month: String,
            fields: String = """"state":"HABILITADA","baseSalary":1000000,"ordinaryBps":500""",
        ) = operator.post("$base/members/$id/instructions", """{"effectiveMonth":"$month",$fields}""", key()).andExpect(status().isCreated)

        fun payroll(
            id: String,
            date: String,
            salary: Long = 1_000_000,
            ordinary: Long = 30_000,
            extraordinary: Long = 0,
            employer: Long = 30_000,
            reason: String? = null,
            by: TestClient = operator,
        ): ResultActions {
            val note = if (reason == null) "" else ""","reason":"$reason""""
            return by.post(
                "$base/members/$id/savings/payroll",
                """{"date":"$date","reference":"Planilla","salary":$salary,"ordinary":$ordinary,"extraordinary":$extraordinary,""" +
                    """"employer":$employer$note}""",
                key(),
            )
        }

        /** The month of [date] closed by a person (the ledger's period row), as the close does. */
        fun closeMonth(date: String) =
            exec(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                    "version = version + 1 WHERE tenant_id = '$tenant' AND year = ${date.take(
                        4,
                    )} AND month = ${date.substring(5, 7).toInt()}",
            )

        fun movement(
            id: String,
            kind: String,
            date: String,
            ordinary: Long = 0,
            extraordinary: Long = 0,
            channel: String = "CAJA",
            by: TestClient = operator,
        ): ResultActions =
            by.post(
                "$base/members/$id/savings/movements",
                """{"kind":"$kind","channel":"$channel","date":"$date","reference":"Mov","ordinary":$ordinary,"extraordinary":$extraordinary}""",
                key(),
            )

        fun void(
            savingId: String,
            version: String = "\"1\"",
            reason: String = "Error de captura",
            by: TestClient = manager,
        ): ResultActions = by.post("$base/savings/$savingId/void", """{"reason":"$reason"}""", mapOf("If-Match" to version))

        fun ledger(id: String): ResultActions = reader.get("$base/members/$id/savings").andExpect(status().isOk)

        fun userId(client: TestClient): String = client.get("/api/v1/me").read("$.user.id")

        private val chart by lazy {
            LedgerSeed.ownChart(tenant)
        }

        /** Posts a deposit for real (UC-ASO-081, S6): the savings account and the bank's, so the record holds a live entry. */
        fun post(saving: String) {
            val poster = signedIn(tenant, AsoPermissions.ENTRY_READ, AsoPermissions.ENTRY_POST)
            val body = """{"ordinaryAccountId":"${chart.getValue("21")}","counterpartAccountId":"${chart.getValue("52")}"}"""
            poster.post("$base/postings/SAVING/$saving", body, key()).andExpect(status().isOk)
        }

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

        /** An owner-role insert of a record, for what the application would refuse. */
        fun raw(
            member: String,
            kind: String = "PLANILLA",
            channel: String? = null,
            date: String = "2025-05-31",
            ordinary: Long = 30_000,
            extraordinary: Long = 0,
            employer: Long = 30_000,
            salary: String = "1000000",
            flagged: Boolean = false,
            reason: String? = null,
            number: String = "AH-$NUM_YEAR-900001",
            createdBy: String? = operatorId,
        ) = "INSERT INTO association_saving (tenant_id, saving_number, member_id, kind, channel, saving_date, month, " +
            "reference, ordinary, " +
            "extraordinary, employer, salary, flagged, reason, created_by) VALUES ('$tenant', '$number', '$member', '$kind', " +
            "${channel?.let { "'$it'" } ?: "NULL"}, '$date', '${date.take(
                7,
            )}', 'Ref', $ordinary, $extraordinary, $employer, $salary, " +
            "$flagged, ${reason?.let { "'$it'" } ?: "NULL"}, ${createdBy?.let { "'$it'" } ?: "NULL"})"

        fun agree(
            bps: Int,
            on: String,
        ) = exec(
            "INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason) " +
                "VALUES (?, 'RENDIMIENTO_AHORRO', ?, ?::date, 'Acta ' || ?, 'Prueba')",
            tenant,
            bps,
            on,
            on,
        )
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.code(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.created(): ResultActions = andExpect(status().isCreated)

    // UC-ASO-020

    @Test
    fun `TC-ASO-020-01 a record that is what the instruction expects`() {
        val org = Org()
        val id = org.active()
        org.instruction(id, "2025-01")
        val answer =
            org
                .payroll(id, "2025-03-31", ordinary = 50_000)
                .created()
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals("AH-2025-000001", answer.read<String>("$.number"))
        assertEquals("PLANILLA", answer.read<String>("$.kind"))
        assertEquals("2025-03", answer.read<String>("$.month"))
        assertFalse(answer.read<Boolean>("$.flagged"))
        assertEquals("REGISTRADO", answer.read<String>("$.status"))
        assertEquals(1_000_000, answer.read<Int>("$.salary"))
        assertEquals(1, auditEvents(org.tenant, "association_saving.create").size)
        assertEquals(1, org.query("SELECT 1 FROM association_log WHERE event = 'association_saving.create' AND flag = false").size)
        // The salary is on the record and in its answers (association_member.read, which also reads the instruction's base salary);
        // no audit event and no log row carries it.
        assertTrue(auditEvents(org.tenant, "association_saving.create").none { it.after!!.contains("salary") })
        assertEquals(0, org.query("SELECT 1 FROM association_log WHERE detail::text LIKE '%salary%'").size)
    }

    @Test
    fun `TC-ASO-020-02 one live payroll record per month`() {
        val org = Org()
        val id = org.active()
        val first = org.payroll(id, "2025-03-31").created().read<String>("$.id")
        org.payroll(id, "2025-03-15").code(409, "ASO_PAYROLL_SAVING_DUPLICATE").andExpect(jsonPath("$.params.month").value("2025-03"))
        org.void(first).andExpect(status().isOk)
        val second = org.payroll(id, "2025-03-20").created()
        assertEquals("AH-2025-000002", second.read<String>("$.number"))
        assertEquals("AH-2025-000003", org.payroll(id, "2025-04-30").created().read<String>("$.number"))
    }

    @Test
    fun `TC-ASO-020-03 a difference is flagged and needs a reason`() {
        val org = Org()
        val id = org.active()
        org.instruction(id, "2025-01")
        val differences = { answer: ResultActions ->
            answer.code(422, "ASO_SAVING_DIFFERENCE_REASON").read<List<String>>("$.params.differences")
        }
        assertEquals(listOf("ORDINARY"), differences(org.payroll(id, "2025-02-28", ordinary = 60_000)))
        assertEquals(listOf("SALARY"), differences(org.payroll(id, "2025-02-28", salary = 1_100_000, ordinary = 50_000, employer = 33_000)))
        assertEquals(listOf("EMPLOYER"), differences(org.payroll(id, "2025-02-28", ordinary = 50_000, employer = 20_000)))
        assertEquals(
            listOf("EXTRAORDINARY_OVER_CAP", "EXTRAORDINARY"),
            differences(org.payroll(id, "2025-02-28", ordinary = 50_000, extraordinary = 270_001)),
        )
        val flagged = org.payroll(id, "2025-02-28", ordinary = 60_000, reason = "Aumento acordado con Recursos Humanos").created()
        assertTrue(flagged.read<Boolean>("$.flagged"))
        assertEquals("Aumento acordado con Recursos Humanos", flagged.read<String>("$.reason"))
        assertEquals(1, org.query("SELECT 1 FROM association_log WHERE event = 'association_saving.create' AND flag = true").size)
        // What the instruction expects needs none.
        org.payroll(id, "2025-03-31", ordinary = 50_000).created().andExpect(jsonPath("$.flagged").value(false))
    }

    @Test
    fun `TC-ASO-020-04 the employer's contribution is capped`() {
        val org = Org()
        val id = org.active()
        org
            .payroll(
                id,
                "2025-02-28",
                employer = 30_001,
            ).code(422, "ASO_EMPLOYER_OVER_LIMIT")
            .andExpect(jsonPath("$.params.max").value(30_000))
        org.payroll(id, "2025-02-28", employer = 30_000).created()
        org.payroll(id, "2025-03-31", employer = 0).code(422, "ASO_SAVING_DIFFERENCE_REASON")
        org
            .payroll(
                id,
                "2025-03-31",
                employer = 0,
                reason = "Sin aporte patronal este mes",
            ).created()
            .andExpect(jsonPath("$.flagged").value(true))
    }

    @Test
    fun `TC-ASO-020-05 member and date`() {
        val org = Org()
        val pending = org.member()
        org.payroll(pending, "2025-03-31").code(422, "ASO_MEMBER_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("POR_CONFIRMAR"))
        val left = org.active()
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = DATE '2024-01-01', updated_at = now() WHERE id = ?::uuid",
            left,
        )
        org.payroll(left, "2025-03-31").code(422, "ASO_MEMBER_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("INACTIVO"))
        val id = org.active()
        org
            .payroll(
                id,
                "2020-02-14",
            ).code(422, "ASO_MEMBER_DATES_INVALID")
            .andExpect(jsonPath("$.params.rule").value("SAVING_BEFORE_AFFILIATION"))
        org
            .payroll(id, today.plusDays(1).toString())
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("date"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        org.payroll(id, "2020-02-15").created()
    }

    @Test
    fun `TC-ASO-020-10 a closed month refuses the record`() {
        val org = Org()
        val id = org.active()
        org.closeMonth("2025-03-31")
        org
            .payroll(id, "2025-03-31")
            .code(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.year").value(2025))
            .andExpect(jsonPath("$.params.month").value(3))
        assertEquals(0, org.query("SELECT 1 FROM association_saving").size)
        org.payroll(id, "2025-04-30").created()
        // A month the ledger has no period for is refused the same way: nothing is left in the posting queue to wait for good.
        val early = org.member(""""status":"ACTIVO","hiredOn":"2010-01-10","affiliatedOn":"2010-02-15"""")
        org.payroll(early, "2010-03-31").code(409, "JRN_PERIOD_MISSING")
    }

    @Test
    fun `TC-ASO-020-06 the instruction in force for the record's month`() {
        val org = Org()
        val id = org.active()
        org.instruction(id, "2025-01")
        org.instruction(id, "2025-07", """"state":"HABILITADA","baseSalary":2000000,"ordinaryBps":600""")
        org.instruction(id, "2025-09", """"state":"SUSPENDIDA","baseSalary":2000000,"ordinaryBps":600""")
        org
            .payroll(
                id,
                "2025-03-31",
                salary = 1_000_000,
                ordinary = 50_000,
                employer = 30_000,
            ).created()
            .andExpect(jsonPath("$.flagged").value(false))
        org
            .payroll(
                id,
                "2025-08-31",
                salary = 2_000_000,
                ordinary = 120_000,
                employer = 60_000,
            ).created()
            .andExpect(jsonPath("$.flagged").value(false))
        // Suspended from September: no enabled instruction, so the ordinary amount is 300 bps of the salary.
        org
            .payroll(id, "2025-10-31", salary = 2_000_000, ordinary = 120_000, employer = 60_000)
            .code(422, "ASO_SAVING_DIFFERENCE_REASON")
            .andExpect(jsonPath("$.params.differences[0]").value("ORDINARY"))
        org
            .payroll(
                id,
                "2025-10-31",
                salary = 2_000_000,
                ordinary = 60_000,
                employer = 60_000,
            ).created()
            .andExpect(jsonPath("$.flagged").value(false))
        // Before the first instruction, and a member with none.
        org.payroll(id, "2024-12-31").created().andExpect(jsonPath("$.flagged").value(false))
        org.payroll(org.active(), "2025-04-30").created().andExpect(jsonPath("$.flagged").value(false))
    }

    @Test
    fun `TC-ASO-020-07 body, permission, tenant and replay`() {
        val org = Org()
        val id = org.active()
        val path = "$base/members/$id/savings/payroll"
        org.operator.post(path, "{}", key()).code(400, "VALIDATION_FAILED")
        org.payroll(id, "2025-03-31", ordinary = -1).code(400, "VALIDATION_FAILED")
        org.payroll(id, "2025-03-31", ordinary = 0, employer = 0).code(400, "VALIDATION_FAILED")
        org
            .operator
            .post(
                path,
                """{"date":"2025-03-31","reference":"R","salary":1000000,"ordinary":30000,"extraordinary":0,"employer":30000,"x":1}""",
                key(),
            ).code(400, "VALIDATION_FAILED")
        org
            .payroll(
                id,
                "2025-03-31",
                by = org.reader,
            ).code(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(SAVING_CREATE))
        org.payroll(Org().active(), "2025-03-31").code(404, "RESOURCE_NOT_FOUND")
        val body = """{"date":"2025-03-31","reference":"R","salary":1000000,"ordinary":30000,"extraordinary":0,"employer":30000}"""
        val headers = key()
        val first =
            org.operator
                .post(path, body, headers)
                .created()
                .read<String>("$.id")
        assertEquals(
            first,
            org.operator
                .post(path, body, headers)
                .created()
                .read<String>("$.id"),
        )
        assertEquals(1, org.query("SELECT 1 FROM association_saving").size)
    }

    @Test
    fun `TC-ASO-020-08 the database keeps the shape`() {
        val org = Org()
        val id = org.active()
        val inactive = org.active()
        org.payroll(id, "2025-03-31").created()

        fun refused(sql: String) = TestTenants.ownerAttempt(org.tenant, sql)
        assertTrue(refused(org.raw(id, date = "2025-03-15"))!!.contains("association_saving_payroll_month_uq"))
        assertTrue(refused(org.raw(id, channel = "CAJA"))!!.contains("association_saving_channel_kind_ck"))
        assertTrue(refused(org.raw(id, ordinary = -1))!!.contains("association_saving_signs_ck"))
        assertTrue(refused(org.raw(id, kind = "DEPOSITO", channel = "CAJA", salary = "NULL"))!!.contains("association_saving_signs_ck"))
        assertTrue(refused(org.raw(id, flagged = true))!!.contains("association_saving_flag_ck"))
        assertTrue(refused(org.raw(id, ordinary = 0, employer = 0))!!.contains("association_saving_nonzero_ck"))
        // Whoever recorded a row is always named (BR-APR-007 needs it).
        assertTrue(refused(org.raw(id, createdBy = null))!!.contains("created_by"))
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = DATE '2024-01-01', updated_at = now() WHERE id = ?::uuid",
            inactive,
        )
        assertTrue(refused(org.raw(inactive))!!.contains("is not ACTIVO"))
        assertTrue(refused(org.raw(id, date = today.plusDays(1).toString()))!!.contains("outside the member's affiliation"))
        val saving = org.query("SELECT id FROM association_saving").single()["id"]
        assertTrue(
            refused(
                "UPDATE association_saving SET ordinary = ordinary + 1, version = version + 1 WHERE id = '$saving'",
            )!!.contains("only the void"),
        )
        // S6: the entry is set with its poster and time (the application's posting), never alone, and never an entry that is not there.
        assertTrue(
            refused("UPDATE association_saving SET entry_id = gen_random_uuid(), version = version + 1 WHERE id = '$saving'")!!
                .contains("the entry is set once"),
        )
    }

    // UC-ASO-021

    @Test
    fun `TC-ASO-021-01 a deposit and a withdrawal`() {
        val org = Org()
        val id = org.active()
        val deposit = org.movement(id, "DEPOSITO", day(10), ordinary = 100_000, extraordinary = 50_000).created()
        assertEquals("DEPOSITO", deposit.read<String>("$.kind"))
        assertEquals("CAJA", deposit.read<String>("$.channel"))
        val withdrawal = org.movement(id, "RETIRO", day(5), ordinary = 30_000, channel = "BANCO").created()
        assertEquals(-30_000, withdrawal.read<Int>("$.ordinary"))
        assertEquals(0, withdrawal.read<Int>("$.employer"))
        assertNull(withdrawal.read<Any?>("$.salary"))
        val ledger = org.ledger(id)
        assertEquals(70_000, ledger.read<Int>("$.balances.ordinary"))
        assertEquals(50_000, ledger.read<Int>("$.balances.extraordinary"))
        assertEquals(2, auditEvents(org.tenant, "association_saving.create").size)
    }

    @Test
    fun `TC-ASO-021-02 a withdrawal over the balance`() {
        val org = Org()
        val id = org.active()
        org.movement(id, "DEPOSITO", day(10), ordinary = 70_000, extraordinary = 50_000).created()
        org
            .movement(id, "RETIRO", day(1), ordinary = 70_001)
            .code(422, "ASO_SAVING_BELOW_ZERO")
            .andExpect(jsonPath("$.params.kind").value("ORDINARY"))
            .andExpect(jsonPath("$.params.date").value(day(1)))
        org
            .movement(id, "RETIRO", day(1), extraordinary = 50_001)
            .code(422, "ASO_SAVING_BELOW_ZERO")
            .andExpect(jsonPath("$.params.kind").value("EXTRAORDINARY"))
        org.movement(id, "RETIRO", day(1), ordinary = 70_000, extraordinary = 50_000).created()
        assertEquals(0, org.ledger(id).read<Int>("$.balances.own"))
    }

    @Test
    fun `TC-ASO-021-03 below zero at a past date`() {
        val org = Org()
        val id = org.active()
        org.movement(id, "DEPOSITO", day(10), ordinary = 100_000).created()
        org.movement(id, "RETIRO", day(5), ordinary = 80_000).created()
        org.movement(id, "DEPOSITO", day(1), ordinary = 500_000).created()
        // Back-dated: 30 000 more from 7 days ago would leave -10 000 from the day of the 80 000 withdrawal on.
        org
            .movement(id, "RETIRO", day(7), ordinary = 30_000)
            .code(422, "ASO_SAVING_BELOW_ZERO")
            .andExpect(jsonPath("$.params.kind").value("ORDINARY"))
            .andExpect(jsonPath("$.params.date").value(day(5)))
        // Exactly zero at the end of that day is allowed, one more cent three days later is not (yesterday's deposit comes after).
        org.movement(id, "RETIRO", day(5), ordinary = 20_000).created()
        org
            .movement(
                id,
                "RETIRO",
                day(3),
                ordinary = 1,
            ).code(422, "ASO_SAVING_BELOW_ZERO")
            .andExpect(jsonPath("$.params.date").value(day(3)))
    }

    @Test
    fun `TC-ASO-021-04 within one date every record counts before the check`() {
        val org = Org()
        val id = org.active()
        org.movement(id, "RETIRO", day(0), ordinary = 50_000).code(422, "ASO_SAVING_BELOW_ZERO")
        org.movement(id, "DEPOSITO", day(0), ordinary = 50_000).created()
        org.movement(id, "RETIRO", day(0), ordinary = 50_000).created()
        assertEquals(0, org.ledger(id).read<Int>("$.balances.ordinary"))
    }

    @Test
    fun `TC-ASO-021-05 member, date, body, permission, tenant and replay`() {
        val org = Org()
        val pending = org.member()
        org.movement(pending, "DEPOSITO", day(1), ordinary = 100).code(422, "ASO_MEMBER_NOT_ACTIVE")
        val id = org.active()
        org.movement(id, "DEPOSITO", "2020-02-14", ordinary = 100).code(422, "ASO_MEMBER_DATES_INVALID")
        org.movement(id, "DEPOSITO", today.plusDays(1).toString(), ordinary = 100).code(400, "VALIDATION_FAILED")
        org.movement(id, "PLANILLA", day(1), ordinary = 100).code(400, "VALIDATION_FAILED")
        org.movement(id, "DEPOSITO", day(1), ordinary = 100, channel = "EFECTIVO").code(400, "VALIDATION_FAILED")
        org.movement(id, "DEPOSITO", day(1)).code(400, "VALIDATION_FAILED")
        org.movement(id, "DEPOSITO", day(1), ordinary = 100, by = org.reader).code(403, "AUTH_FORBIDDEN")
        org.movement(Org().active(), "DEPOSITO", day(1), ordinary = 100).code(404, "RESOURCE_NOT_FOUND")
        val body = """{"kind":"DEPOSITO","channel":"CAJA","date":"${day(1)}","reference":"R","ordinary":100}"""
        val headers = key()
        val path = "$base/members/$id/savings/movements"
        val first =
            org.operator
                .post(path, body, headers)
                .created()
                .read<String>("$.id")
        assertEquals(
            first,
            org.operator
                .post(path, body, headers)
                .created()
                .read<String>("$.id"),
        )
        assertEquals(1, org.query("SELECT 1 FROM association_saving").size)
    }

    @Test
    fun `TC-ASO-021-09 a closed month refuses a deposit and a withdrawal`() {
        val org = Org()
        val id = org.active()
        org.movement(id, "DEPOSITO", day(60), ordinary = 5_000).created()
        val closed = today.minusDays(40).toString()
        org.closeMonth(closed)
        org
            .movement(id, "DEPOSITO", closed, ordinary = 100)
            .code(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.month").value(today.minusDays(40).monthValue))
        org.movement(id, "RETIRO", closed, ordinary = 100).code(409, "JRN_PERIOD_CLOSED")
        assertEquals(1, org.query("SELECT 1 FROM association_saving").size)
        org.movement(id, "DEPOSITO", day(1), ordinary = 100).created()
    }

    @Test
    fun `TC-ASO-021-06 two withdrawals at once never overdraw`() {
        val org = Org()
        val id = org.active()
        org.movement(id, "DEPOSITO", day(5), ordinary = 100_000).created()
        val other = signedIn(org.tenant, READ, SAVING_CREATE)
        val statuses =
            listOf(org.operator, other)
                .map { client ->
                    CompletableFuture.supplyAsync {
                        org
                            .movement(
                                id,
                                "RETIRO",
                                day(1),
                                ordinary = 80_000,
                                by = client,
                            ).andReturn()
                            .response.status
                    }
                }.map { it.get() }
        assertEquals(listOf(201, 422), statuses.sorted())
        assertEquals(20_000, org.ledger(id).read<Int>("$.balances.ordinary"))
    }

    @Test
    fun `TC-ASO-021-07 the database keeps the signs`() {
        val org = Org()
        val id = org.active()

        fun refused(sql: String) = TestTenants.ownerAttempt(org.tenant, sql)
        assertTrue(
            refused(
                org.raw(id, kind = "RETIRO", channel = "CAJA", ordinary = 100, employer = 0, salary = "NULL"),
            )!!.contains("association_saving_signs_ck"),
        )
        assertTrue(
            refused(
                org.raw(id, kind = "DEPOSITO", channel = "CAJA", ordinary = -100, employer = 0, salary = "NULL"),
            )!!.contains("association_saving_signs_ck"),
        )
        assertTrue(
            refused(
                org.raw(id, kind = "DEPOSITO", channel = null, ordinary = 100, employer = 0, salary = "NULL"),
            )!!.contains("association_saving_channel_kind_ck"),
        )
        assertTrue(
            refused(
                org.raw(id, kind = "RETIRO", channel = "CAJA", ordinary = -100, employer = 5, salary = "NULL"),
            )!!.contains("association_saving_signs_ck"),
        )
        // A withdrawal as such is fine for the database: the balance is the application's check, under the member's lock.
        assertNull(refused(org.raw(id, kind = "RETIRO", channel = "CAJA", ordinary = -100, employer = 0, salary = "NULL")))
    }

    // UC-ASO-022

    @Test
    fun `TC-ASO-022-01 the ledger and its running balances`() {
        val org = Org()
        val id = org.active()
        org.payroll(id, "2025-03-31", ordinary = 50_000, extraordinary = 10_000, employer = 30_000, reason = "Ahorro acordado").created()
        org.movement(id, "DEPOSITO", "2025-04-10", ordinary = 20_000).created()
        val voided = org.movement(id, "DEPOSITO", "2025-04-15", ordinary = 7_777).created().read<String>("$.id")
        org.void(voided).andExpect(status().isOk)
        org.movement(id, "RETIRO", "2025-04-20", ordinary = 30_000, channel = "BANCO").created()
        val ledger = org.ledger(id)
        assertEquals(
            listOf("AH-2025-000001", "AH-2025-000002", "AH-2025-000003", "AH-2025-000004"),
            ledger.read<List<String>>("$.items[*].saving.number"),
        )
        assertEquals(listOf(50_000, 70_000, 70_000, 40_000), ledger.read<List<Int>>("$.items[*].balance.ordinary"))
        assertEquals(listOf("REGISTRADO", "REGISTRADO", "ANULADO", "REGISTRADO"), ledger.read<List<String>>("$.items[*].saving.status"))
        assertEquals(40_000, ledger.read<Int>("$.balances.ordinary"))
        assertEquals(10_000, ledger.read<Int>("$.balances.extraordinary"))
        assertEquals(30_000, ledger.read<Int>("$.balances.employer"))
        assertEquals(50_000, ledger.read<Int>("$.balances.own"))
        assertEquals(80_000, ledger.read<Int>("$.balances.total"))
        assertEquals(ledger.read<Int>("$.balances.total"), ledger.read<List<Int>>("$.items[*].balance.total").last())
    }

    @Test
    fun `TC-ASO-022-02 empty, not found, tenant, parameters and permission`() {
        val org = Org()
        val id = org.active()
        val empty = org.ledger(id)
        assertTrue(empty.read<List<Any>>("$.items").isEmpty())
        assertEquals(0, empty.read<Int>("$.balances.total"))
        Org().reader.get("$base/members/$id/savings").code(404, "RESOURCE_NOT_FOUND")
        org.reader.get("$base/members/not-an-id/savings").code(404, "RESOURCE_NOT_FOUND")
        org.reader.get("$base/members/$id/savings", "sort" to "date").code(400, "QUERY_PARAM_INVALID")
        signedIn(org.tenant, "account.read").get("$base/members/$id/savings").code(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-ASO-022-03 the order breaks a tie by the time recorded`() {
        val org = Org()
        val id = org.active()
        val first = org.movement(id, "DEPOSITO", "2025-04-10", ordinary = 100).created().read<String>("$.id")
        val second = org.movement(id, "DEPOSITO", "2025-04-10", ordinary = 200).created().read<String>("$.id")
        assertEquals(listOf(first, second), org.ledger(id).read<List<String>>("$.items[*].saving.id"))
    }

    // UC-ASO-023

    @Test
    fun `TC-ASO-023-01 a yield against a hand-computed figure`() {
        val org = Org()
        val id = org.active()
        org.agree(450, "2025-01-01")
        org.movement(id, "DEPOSITO", "2025-03-01", ordinary = 100_000).created()
        org.movement(id, "DEPOSITO", "2025-07-01", ordinary = 50_000).created()
        org.payroll(id, "2025-07-01", ordinary = 0, employer = 3_000, reason = "Solo aporte patronal").created()
        val answer = org.reader.post("$base/members/$id/savings/yield-simulation", """{"year":2025}""").andExpect(status().isOk)
        // By hand (checked with exact fractions): 59 days at 0, 122 days (1 Mar to 30 Jun) at 100000 and 184 days (1 Jul to 31 Dec) at 153000.
        //   sum = 122 * 100000 + 184 * 153000 = 12 200 000 + 28 152 000 = 40 352 000
        //   average = 40 352 000 / 365 = 110 553.4 -> 110 553
        //   yield = 40 352 000 * 450 / (365 * 10 000) = 4 974.9 -> 4 975; reserve 10 % = 497.5 -> 498; member 4 477
        assertEquals(365, answer.read<Int>("$.daysInYear"))
        assertEquals(365, answer.read<Int>("$.daysCounted"))
        assertEquals("2025-12-31", answer.read<String>("$.through"))
        assertEquals(40_352_000, answer.read<Int>("$.sumOfDailyBalances"))
        assertEquals(110_553, answer.read<Int>("$.averageBalance"))
        assertEquals(450, answer.read<Int>("$.rateBps"))
        assertEquals("AGREEMENT", answer.read<String>("$.rateSource"))
        assertEquals(4_975, answer.read<Int>("$.yieldAmount"))
        assertEquals(498, answer.read<Int>("$.reserve"))
        assertEquals(4_477, answer.read<Int>("$.memberShare"))
        assertEquals(0, org.query("SELECT 1 FROM association_log WHERE event LIKE '%yield%'").size)
    }

    @Test
    fun `TC-ASO-023-02 a scenario rate while there is no agreement`() {
        val org = Org()
        val id = org.active()
        org.movement(id, "DEPOSITO", "2025-01-01", ordinary = 100_000).created()
        val path = "$base/members/$id/savings/yield-simulation"
        // 365 days at 100000 = 36 500 000 cent-days: at 600 bps the yield is exactly 6 000, the reserve 600 and the member's 5 400.
        val scenario = org.reader.post(path, """{"year":2025,"scenarioRateBps":600}""").andExpect(status().isOk)
        assertEquals("SCENARIO", scenario.read<String>("$.rateSource"))
        assertEquals(6_000, scenario.read<Int>("$.yieldAmount"))
        assertEquals(600, scenario.read<Int>("$.reserve"))
        assertEquals(5_400, scenario.read<Int>("$.memberShare"))
        org.reader
            .post(path, """{"year":2025}""")
            .code(422, "ASO_RATE_UNDEFINED")
            .andExpect(jsonPath("$.params.year").value(2025))
        org.agree(450, "2025-01-01")
        val agreed = org.reader.post(path, """{"year":2025,"scenarioRateBps":600}""").andExpect(status().isOk)
        assertEquals("AGREEMENT", agreed.read<String>("$.rateSource"))
        assertEquals(450, agreed.read<Int>("$.rateBps"))
        assertEquals(4_500, agreed.read<Int>("$.yieldAmount"))
    }

    @Test
    fun `TC-ASO-023-03 the current year counts to today and a leap year has 366 days`() {
        val org = Org()
        val id = org.active()
        org.agree(450, "2020-01-01")
        val january = LocalDate.of(today.year, 1, 1).toString()
        org.movement(id, "DEPOSITO", january, ordinary = 100_000).created()
        val current = org.reader.post("$base/members/$id/savings/yield-simulation", """{"year":${today.year}}""").andExpect(status().isOk)
        assertEquals(today.toString(), current.read<String>("$.through"))
        assertEquals(today.dayOfYear, current.read<Int>("$.daysCounted"))
        assertEquals(100_000L * today.dayOfYear, current.read<Number>("$.sumOfDailyBalances").toLong())
        assertEquals(if (today.isLeapYear) 366 else 365, current.read<Int>("$.daysInYear"))
        val other = org.active()
        org.movement(other, "DEPOSITO", "2024-01-01", ordinary = 100_000).created()
        val leap = org.reader.post("$base/members/$other/savings/yield-simulation", """{"year":2024}""").andExpect(status().isOk)
        assertEquals(366, leap.read<Int>("$.daysInYear"))
        assertEquals(36_600_000, leap.read<Int>("$.sumOfDailyBalances"))
        // 36 600 000 * 450 / (366 * 10 000) = 4 500 exactly.
        assertEquals(4_500, leap.read<Int>("$.yieldAmount"))
    }

    @Test
    fun `TC-ASO-023-04 opening balance, voided records, body, permission and tenant`() {
        val org = Org()
        val id = org.active()
        org.agree(450, "2020-01-01")
        org.movement(id, "DEPOSITO", "2024-06-01", ordinary = 100_000).created()
        val voided = org.movement(id, "DEPOSITO", "2025-02-01", ordinary = 900_000).created().read<String>("$.id")
        org.void(voided).andExpect(status().isOk)
        val path = "$base/members/$id/savings/yield-simulation"
        val answer = org.reader.post(path, """{"year":2025}""").andExpect(status().isOk)
        assertEquals(36_500_000, answer.read<Int>("$.sumOfDailyBalances"))
        assertEquals(4_500, answer.read<Int>("$.yieldAmount"))
        org.reader.post(path, """{"year":${today.year + 1}}""").code(400, "VALIDATION_FAILED")
        org.reader.post(path, """{"year":1999}""").code(400, "VALIDATION_FAILED")
        org.reader.post(path, """{"year":2025,"scenarioRateBps":0}""").code(400, "VALIDATION_FAILED")
        org.reader.post(path, "{}").code(400, "VALIDATION_FAILED")
        Org().reader.post(path, """{"year":2025}""").code(404, "RESOURCE_NOT_FOUND")
        signedIn(org.tenant, "account.read").post(path, """{"year":2025}""").code(403, "AUTH_FORBIDDEN")
    }

    // UC-ASO-024

    private fun csv(answer: ResultActions): List<String> {
        val bytes = answer.andReturn().response.contentAsByteArray
        assertEquals(listOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), bytes.take(3))
        return String(bytes, Charsets.UTF_8).removePrefix("\uFEFF").split("\r\n").filter { it.isNotEmpty() }
    }

    private fun export(
        org: Org,
        month: String,
        by: TestClient = org.operator,
    ): ResultActions = by.getWith("$base/payroll-instructions/export", mapOf("Accept" to "text/csv"), "month" to month)

    @Test
    fun `TC-ASO-024-01 the month's file`() {
        val org = Org()
        val enabled = org.active()
        org.instruction(
            enabled,
            "2026-01",
            """"state":"HABILITADA","baseSalary":1000000,"ordinaryBps":500,"extraMode":"PORCENTAJE","extraBps":1000,"otherAmount":2500,"otherLabel":"Seguro"""",
        )
        val later = org.active()
        org.instruction(later, "2026-06")
        val suspended = org.active()
        org.instruction(suspended, "2026-01")
        org.instruction(suspended, "2026-02", """"state":"SUSPENDIDA","baseSalary":1000000,"ordinaryBps":500""")
        val left = org.active()
        org.instruction(left, "2026-01")
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = DATE '2026-02-01', updated_at = now() WHERE id = ?::uuid",
            left,
        )
        org.member()
        val answer =
            export(
                org,
                "2026-03",
            ).andExpect(status().isOk).andExpect { assertTrue(it.response.contentType!!.startsWith("text/csv")) }
        assertTrue(
            answer
                .andReturn()
                .response
                .getHeader("Content-Disposition")!!
                .contains("instrucciones-planilla-2026-03.csv"),
        )
        val lines = csv(answer)
        assertEquals(
            "\"Código patronal\",\"Número de asociado\",\"Nombre\",\"Mes\",\"Salario base\"," +
                "\"Ahorro ordinario\",\"Ahorro extraordinario\"," +
                "\"Otro descuento\",\"Detalle del otro descuento\",\"Total a descontar\",\"Aporte patronal\"",
            lines[0],
        )
        assertEquals(2, lines.size)
        assertTrue(lines[1].endsWith("\"2026-03\",10000.00,500.00,1000.00,25.00,\"Seguro\",1525.00,300.00"), lines[1])
        assertTrue(lines[1].contains("\"ASO-$NUM_YEAR-000001\""))
        assertEquals(1, auditEvents(org.tenant, "association_instruction.export").size)
    }

    @Test
    fun `TC-ASO-024-02 the instruction in force for the month`() {
        val org = Org()
        val id = org.active()
        org.instruction(id, "2026-01")
        org.instruction(id, "2026-07", """"state":"HABILITADA","baseSalary":2000000,"ordinaryBps":600""")
        org.instruction(id, "2026-10", """"state":"SUSPENDIDA","baseSalary":2000000,"ordinaryBps":600""")
        assertTrue(csv(export(org, "2026-06"))[1].contains(",10000.00,500.00,"))
        assertTrue(csv(export(org, "2026-08"))[1].contains(",20000.00,1200.00,"))
        assertEquals(1, csv(export(org, "2026-11")).size)
        assertEquals(1, csv(export(org, "2025-12")).size)
    }

    @Test
    fun `TC-ASO-024-03 a month, a parameter and a permission`() {
        val org = Org()
        org.operator.getWith("$base/payroll-instructions/export", mapOf("Accept" to "text/csv")).code(400, "QUERY_PARAM_INVALID")
        export(org, "2026-13").code(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("month"))
        org.operator
            .getWith("$base/payroll-instructions/export", mapOf("Accept" to "text/csv"), "month" to "2026-03", "x" to "1")
            .code(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("x"))
        export(org, "2026-03", by = org.reader).code(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-ASO-024-04 a cell that could run as a formula`() {
        val org = Org()
        val id = org.active()
        org.instruction(
            id,
            "2026-01",
            """"state":"HABILITADA","baseSalary":1000000,"ordinaryBps":500,"otherAmount":100,"otherLabel":"=SUMA(1)"""",
        )
        val lines = csv(export(org, "2026-03"))
        assertTrue(lines[1].contains("\"'=SUMA(1)\""), lines[1])
    }

    // UC-ASO-025

    @Test
    fun `TC-ASO-025-01 a record voided by another person`() {
        val org = Org()
        val id = org.active()
        val saving = org.movement(id, "DEPOSITO", day(3), ordinary = 100_000).created().read<String>("$.id")
        val voided = org.void(saving, reason = "Depósito duplicado").andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertEquals(org.userId(org.manager), voided.read<String>("$.voidedBy"))
        assertEquals("Depósito duplicado", voided.read<String>("$.voidReason"))
        assertEquals(2, voided.read<Int>("$.version"))
        assertEquals("AH-${day(3).take(4)}-000001", voided.read<String>("$.number"))
        assertEquals(0, org.ledger(id).read<Int>("$.balances.ordinary"))
        assertEquals(1, auditEvents(org.tenant, "association_saving.void").size)
        assertEquals(1, org.query("SELECT 1 FROM association_log WHERE event = 'association_saving.void'").size)
    }

    @Test
    fun `TC-ASO-025-02 the same person is refused`() {
        val org = Org()
        val id = org.active()
        val saving = org.movement(id, "DEPOSITO", day(3), ordinary = 100, by = org.admin).created().read<String>("$.id")
        org
            .void(saving, by = org.admin)
            .code(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("ASSOCIATION_SAVING"))
        assertEquals("REGISTRADO", org.query("SELECT status FROM association_saving").single()["status"])
    }

    @Test
    fun `TC-ASO-025-03 a deposit that funds a later withdrawal`() {
        val org = Org()
        val id = org.active()
        val deposit = org.movement(id, "DEPOSITO", day(10), ordinary = 100_000).created().read<String>("$.id")
        val withdrawal = org.movement(id, "RETIRO", day(5), ordinary = 80_000).created().read<String>("$.id")
        org
            .void(deposit)
            .code(422, "ASO_SAVING_BELOW_ZERO")
            .andExpect(jsonPath("$.params.kind").value("ORDINARY"))
            .andExpect(jsonPath("$.params.date").value(day(5)))
        org.void(withdrawal).andExpect(status().isOk)
        org.void(deposit).andExpect(status().isOk)
        assertEquals(0, org.ledger(id).read<Int>("$.balances.ordinary"))
    }

    @Test
    fun `TC-ASO-025-04 version, already void and posted`() {
        val org = Org()
        val id = org.active()
        val saving = org.movement(id, "DEPOSITO", day(3), ordinary = 100).created().read<String>("$.id")
        org.void(saving, version = "\"9\"").code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        org.manager.post("$base/savings/$saving/void", """{"reason":"Error"}""").code(428, "VERSION_REQUIRED")
        org.void(saving).andExpect(status().isOk)
        org.void(saving, version = "\"2\"").code(409, "ASO_SAVING_POSTED").andExpect(jsonPath("$.params.reason").value("VOIDED"))
        val posted = org.movement(id, "DEPOSITO", day(2), ordinary = 100).created().read<String>("$.id")
        org.post(posted)
        org.void(posted, version = "\"2\"").code(409, "ASO_SAVING_POSTED").andExpect(jsonPath("$.params.reason").value("POSTED"))
    }

    @Test
    fun `TC-ASO-025-08 the database names the voider and the person who updates, and bars the author, when either is missing`() {
        val org = Org()
        val id = org.active()
        val saving = org.movement(id, "DEPOSITO", day(3), ordinary = 100).created().read<String>("$.id")
        val manager = org.userId(org.manager)

        fun refused(vararg sql: String) = TestTenants.ownerAttempt(org.tenant, *sql)

        fun voidWith(
            by: String,
            updatedBy: String,
        ) = "UPDATE association_saving SET status = 'ANULADO', voided_by = $by, voided_at = now(), void_reason = 'x', " +
            "updated_by = $updatedBy, updated_at = now(), version = 2 WHERE id = '$saving'"
        // No voider and no updater: the guard answers, not only the status check that follows it.
        assertTrue(refused(voidWith("NULL", "NULL"))!!.contains("the voider is the person who updates"))
        assertTrue(refused(voidWith("'$manager'", "NULL"))!!.contains("the voider is the person who updates"))
        assertNull(refused(voidWith("'$manager'", "'$manager'")))
    }

    @Test
    fun `TC-ASO-025-05 the database keeps the void`() {
        val org = Org()
        val id = org.active()
        val saving = org.movement(id, "DEPOSITO", day(3), ordinary = 100).created().read<String>("$.id")
        val author = org.userId(org.operator)
        val manager = org.userId(org.manager)

        fun voidAs(
            by: String,
            updatedBy: String = by,
            version: Int = 2,
        ) = "UPDATE association_saving SET status = 'ANULADO', voided_by = '$by', voided_at = now(), void_reason = 'x', " +
            "updated_by = '$updatedBy', " +
            "updated_at = now(), version = $version WHERE id = '$saving'"

        fun refused(vararg sql: String) = TestTenants.ownerAttempt(org.tenant, *sql)
        assertTrue(refused(voidAs(author))!!.contains("another person than whoever recorded it"))
        assertTrue(refused(voidAs(manager, updatedBy = author))!!.contains("the voider is the person who updates"))
        assertTrue(
            refused(
                "UPDATE association_saving SET ordinary = 5, version = 2 WHERE id = '$saving'",
            )!!.contains("only the void changes a record"),
        )
        val posted = org.movement(id, "DEPOSITO", day(2), ordinary = 100).created().read<String>("$.id")
        org.post(posted)
        assertTrue(
            refused(
                "UPDATE association_saving SET status = 'ANULADO', voided_by = '$manager', voided_at = now(), void_reason = 'x', " +
                    "updated_by = '$manager', updated_at = now(), version = 3 WHERE id = '$posted'",
            )!!.contains("a posted record is not voided here"),
        )
        assertTrue(refused(voidAs(manager), voidAs(manager, version = 3))!!.contains("a void record does not change"))
        assertTrue(
            refused(
                "UPDATE association_saving SET void_reason = 'x', version = 2 WHERE id = '$saving'",
            )!!.contains("the void is written once"),
        )
        assertTrue(refused("UPDATE association_saving SET version = 5 WHERE id = '$saving'")!!.contains("raises the version by one"))
        assertNull(refused(voidAs(manager)))
    }

    @Test
    fun `TC-ASO-025-06 permission, body and tenant`() {
        val org = Org()
        val id = org.active()
        val saving = org.movement(id, "DEPOSITO", day(3), ordinary = 100).created().read<String>("$.id")
        org.void(saving, by = org.operator).code(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(SAVING_VOID))
        org.manager.post("$base/savings/$saving/void", "{}", mapOf("If-Match" to "\"1\"")).code(400, "VALIDATION_FAILED")
        org.void(saving, reason = "x".repeat(301)).code(400, "VALIDATION_FAILED")
        val strangerSaving =
            Org().let { other ->
                other.movement(other.active(), "DEPOSITO", day(3), ordinary = 100).created().read<String>("$.id")
            }
        org.void(strangerSaving).code(404, "RESOURCE_NOT_FOUND")
        org.void("not-an-id").code(404, "RESOURCE_NOT_FOUND")
        assertEquals("REGISTRADO", org.query("SELECT status FROM association_saving").single()["status"])
    }

    // UC-ASO-026

    private fun month(org: Org): List<String> {
        val a = org.active()
        val b = org.active()
        val c = org.active()
        val d = org.active()
        org.payroll(a, "2025-03-31").created()
        org.payroll(b, "2025-03-31").created()
        org.payroll(c, "2025-03-31", ordinary = 40_000, reason = "Ajuste confirmado").created()
        val voided = org.payroll(d, "2025-03-31").created().read<String>("$.id")
        org.void(voided).andExpect(status().isOk)
        org.movement(a, "DEPOSITO", "2025-03-10", ordinary = 10_000, extraordinary = 5_000).created()
        org.payroll(a, "2025-04-30").created()
        return listOf(a, b, c, d)
    }

    @Test
    fun `TC-ASO-026-01 the month's records, flagged first, with totals`() {
        val org = Org()
        month(org)
        val list = org.reader.get("$base/savings", "month" to "2025-03").andExpect(status().isOk)
        assertEquals(5, list.read<Int>("$.page.total"))
        assertTrue(list.read<Boolean>("$.items[0].saving.flagged"))
        assertEquals("AH-2025-000003", list.read<String>("$.items[0].saving.number"))
        // The rest by the latest date, then the highest number: the payroll records of 31 March, then the deposit of the 10th.
        assertEquals(
            listOf("AH-2025-000004", "AH-2025-000002", "AH-2025-000001", "AH-2025-000005"),
            list.read<List<String>>("$.items[1:].saving.number"),
        )
        assertTrue(list.read<String>("$.items[0].member.name").startsWith("Asociado demo"))
        assertNotNull(list.read<String>("$.items[0].member.number"))
        assertEquals(110_000, list.read<Int>("$.totals.ordinary"))
        assertEquals(5_000, list.read<Int>("$.totals.extraordinary"))
        assertEquals(90_000, list.read<Int>("$.totals.employer"))
    }

    @Test
    fun `TC-ASO-026-02 filter by kind and month`() {
        val org = Org()
        month(org)
        assertEquals(4, org.reader.get("$base/savings", "month" to "2025-03", "kind" to "PLANILLA").read<Int>("$.page.total"))
        assertEquals(1, org.reader.get("$base/savings", "month" to "2025-03", "kind" to "DEPOSITO").read<Int>("$.page.total"))
        assertEquals(0, org.reader.get("$base/savings", "kind" to "RETIRO").read<Int>("$.page.total"))
        val all = org.reader.get("$base/savings")
        assertEquals(6, all.read<Int>("$.page.total"))
        assertEquals(140_000, all.read<Int>("$.totals.ordinary"))
    }

    @Test
    fun `TC-ASO-026-03 default order, invalid sort, filters and paging`() {
        val org = Org()
        month(org)
        org.reader.get("$base/savings", "sort" to "-name").andExpect(status().isOk)
        org.reader.get("$base/savings", "sort" to "amount").code(400, "SORT_FIELD_INVALID")
        org.reader
            .get(
                "$base/savings",
                "month" to "2026-3",
            ).code(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("month"))
        org.reader.get("$base/savings", "kind" to "OTRO").code(400, "QUERY_PARAM_INVALID")
        org.reader.get("$base/savings", "month" to "2025-03", "month" to "2025-04").code(400, "QUERY_PARAM_INVALID")
        org.reader.get("$base/savings", "size" to "201").code(400, "PAGE_SIZE_INVALID")
        val first = org.reader.get("$base/savings", "size" to "2")
        assertEquals(2, first.read<List<Any>>("$.items").size)
        assertTrue(first.read<Boolean>("$.page.hasNext"))
        val second = org.reader.get("$base/savings", "size" to "2", "page" to "2")
        assertNotEquals(first.read<List<String>>("$.items[*].saving.id"), second.read<List<String>>("$.items[*].saving.id"))
        val byDate = org.reader.get("$base/savings", "sort" to "date", "month" to "2025-03").read<List<String>>("$.items[*].saving.date")
        assertEquals(byDate.sorted(), byDate)
    }

    @Test
    fun `TC-ASO-026-04 permission and tenant`() {
        val org = Org()
        month(org)
        signedIn(org.tenant, SAVING_CREATE).get("$base/savings").code(403, "AUTH_FORBIDDEN")
        assertTrue(
            Org()
                .reader
                .get("$base/savings")
                .read<List<Any>>("$.items")
                .isEmpty(),
        )
    }

    private companion object {
        const val READ = "association_member.read"
        const val CREATE = "association_member.create"
        const val UPDATE = "association_member.update"
        const val SAVING_CREATE = "association_saving.create"
        const val SAVING_VOID = "association_saving.void"
    }
}
