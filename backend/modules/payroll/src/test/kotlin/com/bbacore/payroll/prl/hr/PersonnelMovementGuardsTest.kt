package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * `V20261219060300__prl_personnel_movements` (V338 HR-1, BR-PRL-071 to BR-PRL-074, BR-PRL-078): what the database keeps whoever writes,
 * the owner role included: the movement's moves, the file's new statuses, the opening salary and the Alta's bonus. A company with one
 * registered Alta, written through the real endpoint; every statement is tried as the owner and must be refused (or, where it is the
 * legal move, pass).
 */
class PersonnelMovementGuardsTest : AbstractApiTest() {
    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-07-01T18:00:00Z"))
    }

    private var cuis = 3_900_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create", "employee.update")
        val period: UUID = UUID.randomUUID()
        val movement: String
        val file: String

        init {
            signedIn(tenant, PrlPermissions.SETTINGS)
                .put(
                    "/api/v1/payroll/settings",
                    """{"hourDivisor":240,"defaultFrequency":"QUINCENAL","employerIgssNumber":"999"}""",
                    "\"0\"",
                ).andExpect(status().isOk)
            owner(
                "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status) " +
                    "VALUES ('$period', '$tenant', 'Q2', '2026-07-01', '2026-07-16', '2026-07-31', 'ABIERTO')",
            )
            val branch = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
            val costCentre = TestDimensions.costCenter(tenant, "11")
            val line = TestDimensions.businessLine(tenant, "01")
            val body =
                """{"givenNames":"Empleado Demo","surnames":"Dos","cui":"${cuis++}","position":"Auxiliar","scheme":"SALARIO_FIJO",""" +
                    """"hireDate":"2026-07-20","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                    """"branchId":"$branch","businessLineId":"$line",""" +
                    """"costCentreId":"$costCentre","monthlySalary":400228,"extraBonus":10000,"paymentMethod":"CHEQUE"}"""
            movement =
                JsonPath.read(
                    hr
                        .post("/api/v1/payroll/movements/hires", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                        .andExpect(status().isCreated)
                        .andReturn()
                        .response.contentAsString,
                    "$.id",
                )
            file = one("SELECT id::text AS id FROM payroll_employee")
        }

        fun owner(vararg sql: String) =
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } } }

        fun one(sql: String): String =
            TestTenants
                .query(tenant, sql)
                .single()
                .values
                .single()
                .toString()

        /** The message the owner role's first refused statement answers, or null when every one passes (and is rolled back). */
        fun refusal(vararg sql: String): String? = TestTenants.ownerAttempt(tenant, *sql)
    }

    private fun ResultActions.ok() = andExpect(status().is2xxSuccessful)

    @Test
    fun `the file's statuses move only with their movement`() {
        val c = Company()
        val bump = "version = version + 1"
        assertTrue(
            c
                .refusal(
                    "UPDATE payroll_employee SET status = 'ACTIVO', $bump WHERE id = '${c.file}'",
                )!!
                .contains("registered hire becomes active"),
        )
        assertTrue(
            c
                .refusal(
                    "UPDATE payroll_employee SET status = 'ALTA_RETIRADA', $bump WHERE id = '${c.file}'",
                )!!
                .contains("registered hire becomes active"),
        )
        assertTrue(
            c
                .refusal(
                    "UPDATE payroll_employee SET status = 'BAJA', termination_date = '2026-07-25', $bump WHERE id = '${c.file}'",
                )!!
                .contains("registered hire"),
        )
        assertNotNull(c.refusal("UPDATE payroll_employee SET status = 'FOO', $bump WHERE id = '${c.file}'"))
        // The initial load stays ACTIVO or ALTA_REGISTRADA at insert; nothing else.
        assertNotNull(
            c.refusal(
                "INSERT INTO payroll_employee (id, tenant_id, employee_id, employee_code, status, scheme," +
                    " frequency, position, hire_date, work_centre, " +
                    "activity, branch_id, payment_method, created_by) SELECT gen_random_uuid(), tenant_id," +
                    " employee_id, 'X-1', 'BAJA', scheme, frequency, " +
                    "position, hire_date, work_centre, activity, branch_id, payment_method, created_by FROM payroll_employee",
            ),
        )
        // A withdrawn Alta's file never changes; the withdrawal retires it.
        c.hr
            .post(
                "/api/v1/payroll/movements/${c.movement}/withdraw",
                """{"reason":"Registrada por error"}""",
                mapOf("If-Match" to "\"1\""),
            ).ok()
        assertEquals("ALTA_RETIRADA", c.one("SELECT status FROM payroll_employee WHERE id = '${c.file}'"))
        assertTrue(
            c
                .refusal(
                    "UPDATE payroll_employee SET position = 'Otro', $bump WHERE id = '${c.file}'",
                )!!
                .contains("withdrawn Alta never changes"),
        )
    }

    @Test
    fun `one live file per employee and per IGSS number, a withdrawn Alta's excepted`() {
        val c = Company()
        val clone = { employeeCode: String, igss: String ->
            "INSERT INTO payroll_employee (id, tenant_id, employee_id, employee_code, status, scheme," +
                " frequency, position, hire_date, work_centre, " +
                "activity, branch_id, igss_number, payment_method, created_by) SELECT gen_random_uuid()," +
                " tenant_id, employee_id, '$employeeCode', " +
                "'ALTA_REGISTRADA', scheme, frequency, position, hire_date, work_centre, activity, branch_id," +
                " $igss, payment_method, created_by " +
                "FROM payroll_employee WHERE id = '${c.file}'"
        }
        assertTrue(c.refusal(clone("EM-900001", "NULL"))!!.contains("payroll_employee_employee_uq"))
        c.hr
            .post(
                "/api/v1/payroll/movements/${c.movement}/withdraw",
                """{"reason":"Registrada por error"}""",
                mapOf("If-Match" to "\"1\""),
            ).ok()
        assertNull(c.refusal(clone("EM-900001", "'777'")), "a withdrawn Alta's file no longer holds the employee")
        c.owner(clone("EM-900001", "'777'"))
        assertNotNull(c.refusal(clone("EM-900002", "'777'")), "the IGSS number and the employee are held by the new file")
    }

    @Test
    fun `a draft's typed values are bounded in size`() {
        val c = Company()

        fun draft(size: Int) =
            "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, draft_data, recorded_by, created_by) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', 'MOV-2026-000998', 'ALTA', 'BORRADOR', " +
                "jsonb_build_object('note', repeat('x', $size)), gen_random_uuid(), gen_random_uuid())"
        assertNull(c.refusal(draft(1_000)))
        assertTrue(c.refusal(draft(70_000))!!.contains("payroll_movement_draft_size_ck"))
    }

    @Test
    fun `the movement moves only as BR-PRL-071 says`() {
        val c = Company()
        val bump = "version = version + 1"
        val id = c.movement
        // A new row is a draft or registered at version 1 and revision 1.
        assertNotNull(c.refusal("UPDATE payroll_personnel_movement SET status = 'AUTORIZADA', $bump WHERE id = '$id'"))
        assertTrue(
            c.refusal("UPDATE payroll_personnel_movement SET status = 'DESCARTADA', $bump WHERE id = '$id'")!!.contains("does not become"),
        )
        assertTrue(
            c
                .refusal(
                    "UPDATE payroll_personnel_movement SET status = 'REGISTRADA', revision = 2, $bump WHERE id = '$id'",
                )!!
                .contains("the revision a correction leaves is kept first"),
        )
        assertTrue(
            c
                .refusal(
                    "UPDATE payroll_personnel_movement SET number = 'MOV-2026-999999', $bump WHERE id = '$id'",
                )!!
                .contains("a correction is the next revision"),
        )
        assertNotNull(
            c.refusal(
                "UPDATE payroll_personnel_movement SET status = 'REGISTRADA', recorded_by = gen_random_uuid(), $bump WHERE id = '$id'",
            ),
        )
        assertTrue(c.refusal("UPDATE payroll_personnel_movement SET reason = 'x' WHERE id = '$id'")!!.contains("version goes up by one"))
        assertNotNull(c.refusal("DELETE FROM payroll_personnel_movement WHERE id = '$id'"))
        assertNotNull(c.refusal("TRUNCATE payroll_personnel_movement"))
        // An authorisation needs the approved run of its period and frequency.
        assertNotNull(
            c.refusal(
                "UPDATE payroll_personnel_movement SET status = 'AUTORIZADA', run_id = gen_random_uuid()," +
                    " authorised_by = gen_random_uuid(), " +
                    "authorised_at = now(), $bump WHERE id = '$id'",
            ),
        )
        // A correction dated outside its period is refused.
        assertTrue(
            c.refusal("UPDATE payroll_personnel_movement SET effective_from = '2026-08-01', revision = 2, $bump WHERE id = '$id'") != null,
        )
    }

    @Test
    fun `the opening salary and the bonus change only for a registered Alta`() {
        val c = Company()
        val salary = c.one("SELECT id::text FROM payroll_salary")
        // The legal correction: valid_from and monthly_salary of the INGRESO row of an ALTA_REGISTRADA file.
        assertNull(c.refusal("UPDATE payroll_salary SET monthly_salary = 450000 WHERE id = '$salary'"))
        assertTrue(c.refusal("UPDATE payroll_salary SET kind = 'CAMBIO', reason = 'x' WHERE id = '$salary'")!!.contains("never changed"))
        assertTrue(
            c.refusal("UPDATE payroll_salary SET valid_from = '2026-07-10' WHERE id = '$salary'") != null,
            "no salary before the hire",
        )
        // The same row of an ACTIVO file is frozen again (the file is made ACTIVO as a data fix would: guard off for the setup).
        val concept = c.one("SELECT id::text FROM payroll_pay_concept")
        assertNull(c.refusal("UPDATE payroll_pay_concept SET amount = 20000 WHERE id = '$concept'"))
        assertTrue(c.refusal("UPDATE payroll_pay_concept SET kind = 'COMISION' WHERE id = '$concept'")!!.contains("never changed"))
        assertNotNull(c.refusal("UPDATE payroll_pay_concept SET movement_id = NULL WHERE id = '$concept'"))
        // A concept with neither an approved change nor an Alta, or a movement's concept of another kind, is refused.
        val insert = { kind: String, link: String ->
            "INSERT INTO payroll_pay_concept (id, tenant_id, payroll_employee_id, kind, valid_from, amount, $link, created_by) " +
                "SELECT gen_random_uuid(), tenant_id, payroll_employee_id, '$kind', '2026-07-21', 100, id," +
                " created_by FROM payroll_personnel_movement"
        }
        assertNotNull(c.refusal(insert("COMISION", "movement_id")))
        // A withdrawn Alta's rows freeze with the file.
        c.hr
            .post(
                "/api/v1/payroll/movements/${c.movement}/withdraw",
                """{"reason":"Registrada por error"}""",
                mapOf("If-Match" to "\"1\""),
            ).ok()
        assertTrue(c.refusal("UPDATE payroll_salary SET monthly_salary = 450000 WHERE id = '$salary'")!!.contains("never changed"))
        assertTrue(c.refusal("UPDATE payroll_pay_concept SET amount = 20000 WHERE id = '$concept'") != null)
    }

    @Test
    fun `an Alta and its file are decided together, and a hire has its opening salary`() {
        val c = Company()
        val bump = "version = version + 1"
        val withdrawn =
            "UPDATE payroll_personnel_movement SET status = 'RETIRADA', withdrawn_by = gen_random_uuid(), withdrawn_at = now(), " +
                "withdraw_reason = 'Registrada por error', $bump WHERE id = '${c.movement}'"
        // The movement alone, the file left registered: refused at the end of the transaction.
        assertTrue(c.refusal(withdrawn, "SET CONSTRAINTS ALL IMMEDIATE")!!.contains("move together"))
        // Both together pass.
        assertNull(
            c.refusal(
                withdrawn,
                "UPDATE payroll_employee SET status = 'ALTA_RETIRADA', $bump WHERE id = '${c.file}'",
                "SET CONSTRAINTS ALL IMMEDIATE",
            ),
        )
        // A suspension holds an end date (the check): the table accepts none without it.
        assertNotNull(
            c.refusal(
                "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, " +
                    "effective_from, reference, salary_adjustment, proof_key, proof_name, proof_mime," +
                    " proof_size, recorded_by, created_by) " +
                    "SELECT gen_random_uuid(), tenant_id, 'MOV-2026-990001', 'SUSPENSION', 'REGISTRADA'," +
                    " period_id, frequency, payroll_employee_id, " +
                    "effective_from, 'Constancia 1', 0, 'k', 'n.pdf', 'application/pdf', 10, recorded_by, created_by " +
                    "FROM payroll_personnel_movement WHERE id = '${c.movement}'",
            ),
        )
    }

    @Test
    fun `TC-PRL-101-08 a file ends only with an authorised Baja on its date`() {
        val c = Company()
        val bump = "version = version + 1"
        val run = UUID.randomUUID()
        val user = UUID.randomUUID()
        val validator = UUID.randomUUID()
        val bajaId = UUID.randomUUID()
        // The setup the guards of the run flow would otherwise stand in for: a run row, the Alta authorised with it and its file active
        // (the movement's guard off for the statements that need an approved round, and its deferred checks cleared before it is on again).
        val first =
            listOf(
                "UPDATE payroll_period SET novelty_status = 'VALIDADO', validated_by = '$validator', " +
                    "validated_at = TIMESTAMPTZ '2026-07-31T00:00:00Z', version = version + 1 WHERE id = '${c.period}'",
                "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, " +
                    "validated_by, validated_at, gross, deductions, net, employer_cost, provisions, employee_count, line_count, " +
                    "created_by) SELECT '$run', tenant_id, 'NOM-2026-000001', period_id, '2026-07-31', 'ORDINARIA', 'QUINCENAL', " +
                    "'BORRADOR', '$user', '$validator', TIMESTAMPTZ '2026-07-31T00:00:00Z', 0, 0, 0, 0, 0, 0, 0, '$user' " +
                    "FROM payroll_personnel_movement WHERE id = '${c.movement}'",
                "ALTER TABLE payroll_personnel_movement DISABLE TRIGGER payroll_personnel_movement_guard_tg",
                "UPDATE payroll_personnel_movement SET status = 'AUTORIZADA', run_id = '$run', authorised_by = '$user', " +
                    "authorised_at = now(), $bump WHERE id = '${c.movement}'",
                "UPDATE payroll_employee SET status = 'ACTIVO', $bump WHERE id = '${c.file}'",
                "SET CONSTRAINTS ALL IMMEDIATE",
                "SET CONSTRAINTS ALL DEFERRED",
                "ALTER TABLE payroll_personnel_movement ENABLE TRIGGER payroll_personnel_movement_guard_tg",
            )
        // A Baja of the file, registered as the guard allows, then authorised with the guard off for that one statement.
        val baja =
            listOf(
                "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, period_id, frequency, " +
                    "payroll_employee_id, effective_from, reference, recorded_by, created_by) SELECT '$bajaId', tenant_id, " +
                    "'MOV-2026-990002', 'BAJA', 'REGISTRADA', period_id, frequency, payroll_employee_id, '2026-07-25', 'Carta 9', " +
                    "recorded_by, created_by FROM payroll_personnel_movement WHERE id = '${c.movement}'",
                "ALTER TABLE payroll_personnel_movement DISABLE TRIGGER payroll_personnel_movement_guard_tg",
                "UPDATE payroll_personnel_movement SET status = 'AUTORIZADA', run_id = '$run', authorised_by = '$user', " +
                    "authorised_at = now(), $bump WHERE id = '$bajaId'",
            )
        val end = { date: String ->
            "UPDATE payroll_employee SET status = 'BAJA', termination_date = '$date', termination_reason = 'x', " +
                "$bump WHERE id = '${c.file}'"
        }
        // No authorised Baja: refused.
        val none = c.refusal(*first.toTypedArray(), end("2026-07-25"))
        assertTrue(none!!.contains("only with its authorised Baja"), none)
        // An authorised Baja of another date: refused; of its own date: passes, and the Baja and its file agree at the commit.
        val other = c.refusal(*first.toTypedArray(), *baja.toTypedArray(), end("2026-07-26"))
        assertTrue(other!!.contains("only with its authorised Baja"), other)
        val own = c.refusal(*first.toTypedArray(), *baja.toTypedArray(), end("2026-07-25"), "SET CONSTRAINTS ALL IMMEDIATE")
        assertNull(own, own)
        // The authorised Baja alone, its file left active: refused at the end of the transaction.
        val alone = c.refusal(*first.toTypedArray(), *baja.toTypedArray(), "SET CONSTRAINTS ALL IMMEDIATE")
        assertTrue(alone!!.contains("authorised Baja and its file move together"), alone)
    }
}
