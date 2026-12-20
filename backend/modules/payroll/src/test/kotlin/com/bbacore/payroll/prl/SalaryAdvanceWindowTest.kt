package com.bbacore.payroll.prl

import com.bbacore.payroll.api.SalaryAdvanceIneligibility
import com.bbacore.payroll.api.SalaryAdvanceWindow
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * TC-PAY-073-01 (T-TRE stage 1, V338:Q16, BR-PAY-053): what `payroll.api.SalaryAdvanceWindow` answers, per reason and in the order of the
 * reasons, from labour files made through the API and runs written as the owner role. The run that closes the month is the file's own
 * (`Q2` for a fortnightly file, `MES` for a monthly one) and counts once it is past `BORRADOR`; a discarded or voided one, another
 * frequency's, a fortnight's `Q1` run and an `ANTICIPO` do not. Every person is invented.
 */
class SalaryAdvanceWindowTest : AbstractApiTest() {
    @Autowired private lateinit var window: SalaryAdvanceWindow

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private var cuis = 4_400_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L
    private var runNumber = 0

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val hr =
            signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create")
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")

        fun owner(vararg sql: String) =
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } } }

        private val files = mutableMapOf<UUID, String>()
        private val periods = mutableMapOf<Pair<String, String>, UUID>()
        private val validator = UUID.randomUUID()

        /** A partners employee with no labour file. */
        fun partner(code: String): UUID =
            UUID.fromString(
                hr
                    .post(
                        "/api/v1/employees",
                        """{"name":"Colaborador demo $code","cui":"${cuis++}","bankName":"Banco demo","bankAccountType":"MONETARIA",""" +
                            """"bankAccountNumber":"00$cuis"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id"),
            )

        /** A partners employee with a labour file of [frequency], hired on [hire]; the file's code is [code]. */
        fun employee(
            code: String,
            frequency: String,
            hire: String = "2026-02-01",
        ): UUID {
            val partner = partner(code)
            val file =
                hr
                    .post(
                        "/api/v1/payroll/employees",
                        """{"employeeId":"$partner","employeeCode":"$code","scheme":"SALARIO_FIJO","frequency":"$frequency",""" +
                            """"restWeekday":7,"position":"Puesto demo","hireDate":"$hire","workCentre":"CE1",""" +
                            """"activity":"NO_AGRICOLA","branchId":"$branch","monthlySalary":400228}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            files[partner] = file
            return partner
        }

        fun terminate(
            partner: UUID,
            date: String,
        ) {
            TerminationFixtures.terminate(tenant, files.getValue(partner), date)
        }

        /** A period of [kind] in [month] (`YYYY-MM`) and one run on it, written as the owner: no guard of the run flow is exercised. */
        fun run(
            month: String,
            kind: String,
            runKind: String,
            frequency: String,
            status: String,
        ) {
            val start = LocalDate.parse("$month-01")
            val periodStart = if (kind == "Q2") start.plusDays(15) else start
            val periodEnd = if (kind == "Q1") start.plusDays(14) else start.plusMonths(1).minusDays(1)
            val user = validator
            val preparer = UUID.randomUUID()
            val round = UUID.randomUUID()
            val inReview = status != "BORRADOR" && status != "DESCARTADA"
            val period =
                periods.getOrPut(month to kind) {
                    UUID.randomUUID().also { id ->
                        owner(
                            "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status) " +
                                "VALUES ('$id', '$tenant', '$kind', '$start', '$periodStart', '$periodEnd', 'ABIERTO')",
                            "UPDATE payroll_period SET novelty_status = 'VALIDADO', validated_by = '$user', " +
                                "validated_at = TIMESTAMPTZ '2026-12-01T00:00:00Z', version = version + 1 WHERE id = '$id'",
                        )
                    }
                }
            val run = UUID.randomUUID()
            owner(
                "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, " +
                    "validated_by, validated_at, gross, deductions, net, employer_cost, provisions, employee_count, line_count, " +
                    "created_by) VALUES ('$run', '$tenant', '${"NOM-${periodEnd.year}-${"%06d".format(++runNumber)}"}', '$period', " +
                    "'$periodEnd', '$runKind', '$frequency', 'BORRADOR', '$preparer', " +
                    "${if (runKind == "ANTICIPO") "NULL, NULL" else "'$user', TIMESTAMPTZ '2026-12-01T00:00:00Z'"}, " +
                    "0, 0, 0, 0, 0, 0, 0, '$preparer')",
            )
            if (inReview) {
                owner(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                        "VALUES ('$round', '$tenant', 'PAYROLL', '$run', 1, now(), 2)",
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                        "VALUES ('$tenant', '$round', 'SUBMIT', '$preparer', now())",
                    // A run past its draft holds lines; the deferred check that says so is off for this one transaction.
                    "ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_check_tg",
                    // An advance past its draft was submitted by who confirmed its load (RUN-2, BR-PRL-054): the fixture sets that directly.
                    "ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_guard_tg",
                    "UPDATE payroll_run SET status = '$status', submitted_by = '$preparer', round_id = '$round', " +
                        (
                            if (runKind == "ANTICIPO") {
                                "month_confirmed = true, zero_confirmed = true, load_confirmed_by = '$preparer', " +
                                    "load_confirmed_at = TIMESTAMPTZ '2026-12-01T00:00:00Z', load_stamp = repeat('a', 64), "
                            } else {
                                ""
                            }
                        ) +
                        "version = version + 1 WHERE id = '$run'",
                    "ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_guard_tg",
                    "ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_check_tg",
                )
            } else if (status != "BORRADOR") {
                owner("UPDATE payroll_run SET status = '$status', version = version + 1 WHERE id = '$run'")
            }
        }

        fun check(
            employee: UUID,
            date: String,
        ) = tenantTransaction.execute(tenant) { window.check(employee, LocalDate.parse(date)) }

        fun eligible(date: String) = tenantTransaction.execute(tenant) { window.eligible(LocalDate.parse(date)) }
    }

    @Test
    fun `TC-PAY-073-01 the window answers each reason in order and lists the eligible employees`() {
        val c = Company()
        val monthly = c.employee("W-01", "MENSUAL", hire = "2026-02-01")
        val fortnightly = c.employee("W-02", "QUINCENAL", hire = "2026-02-01")
        val advance = c.employee("W-03", "MENSUAL_ANTICIPO", hire = "2026-02-01")
        val late = c.employee("W-04", "MENSUAL", hire = "2026-12-20")
        val gone = c.employee("W-05", "MENSUAL", hire = "2026-02-01")
        val noFile = c.partner("W-06")
        c.terminate(gone, "2026-12-05")

        // Nothing is in process yet: a file is eligible on any date from its hire on, in the order of the file codes.
        assertEquals(listOf(monthly, fortnightly, advance), c.eligible("2026-12-10"))
        c.check(monthly, "2026-12-10").also {
            assertEquals(true, it.eligible)
            assertNull(it.reason)
            assertEquals(LocalDate.parse("2026-02-01"), it.hireDate)
            assertEquals(LocalDate.parse("2026-12-01"), it.monthStart)
            assertEquals(LocalDate.parse("2026-12-31"), it.monthEnd)
        }
        assertEquals(SalaryAdvanceIneligibility.NO_FILE, c.check(noFile, "2026-12-10").reason)
        assertNull(c.check(noFile, "2026-12-10").hireDate)
        assertEquals(SalaryAdvanceIneligibility.FILE_NOT_ACTIVE, c.check(gone, "2026-12-10").reason)
        assertEquals(SalaryAdvanceIneligibility.HIRED_AFTER, c.check(late, "2026-12-10").reason)
        assertEquals(true, c.check(late, "2026-12-20").eligible, "the hire date itself is allowed")

        // Runs that do not close the month, or are not past BORRADOR, hold nothing back.
        c.run("2026-12", "MES", "ORDINARIA", "MENSUAL", "BORRADOR")
        c.run("2026-11", "MES", "ORDINARIA", "MENSUAL", "DESCARTADA")
        c.run("2026-12", "Q1", "ORDINARIA", "QUINCENAL", "EN_REVISION")
        c.run("2026-12", "Q1", "ANTICIPO", "MENSUAL_ANTICIPO", "EN_REVISION")
        assertEquals(listOf(monthly, fortnightly, advance), c.eligible("2026-12-10"))

        // The month's closing run of a monthly file, past BORRADOR, closes the month to that frequency only.
        c.run("2026-11", "MES", "ORDINARIA", "MENSUAL", "EN_REVISION")
        assertEquals(SalaryAdvanceIneligibility.MONTH_IN_PROCESS, c.check(monthly, "2026-11-20").reason)
        assertEquals(true, c.check(advance, "2026-11-20").eligible, "a MENSUAL_ANTICIPO file's run is its own")
        assertEquals(true, c.check(monthly, "2026-12-10").eligible, "another month is open")

        // The fortnightly file's closing run is the Q2 one.
        c.run("2026-12", "Q2", "ORDINARIA", "QUINCENAL", "EN_REVISION")
        assertEquals(SalaryAdvanceIneligibility.MONTH_IN_PROCESS, c.check(fortnightly, "2026-12-03").reason)
        assertEquals(listOf(monthly, advance), c.eligible("2026-12-10"))
    }
}
