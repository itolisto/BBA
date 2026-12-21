package com.bbacore.payroll.prl.operator

import com.bbacore.payroll.prl.ControlFixtures
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.BeforeEach
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.security.MessageDigest
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

/**
 * Shared fixture of the RUN-5 read-only half's tests (UC-PRL-091..093; BR-PRL-062): a company with human resources (two preparers), a
 * validator, a reviewer and a reader; employees with labour files of the second fortnight of November 2026 (`Q2`, `QUINCENAL`: a closing
 * period, so its run has cards) and an independent computation of the stamps from the stored rows, written from the use cases' text and not from
 * the application's code. Every person is invented.
 */
abstract class OperatorApiTestBase : AbstractApiTest() {
    protected val runs = "/api/v1/payroll/runs"
    protected val periods = "/api/v1/payroll/periods"
    protected val filesPath = "/api/v1/payroll/employees"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var suspensions = 920_000

    private var cuis = 4_700_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    protected fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    protected fun ResultActions.body(): String = andReturn().response.contentAsString

    protected fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    protected fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions {
        try {
            return andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))
        } catch (e: AssertionError) {
            throw AssertionError("${e.message} -- body: ${andReturn().response.contentAsString.take(300)}", e)
        }
    }

    private val roles =
        listOf(
            "PAYROLL_SALARIES" to "612010101",
            "PAYROLL_SEVERANCE" to "612010103",
            "PAYROLL_VACATION" to "612010104",
            "PAYROLL_AGUINALDO" to "612010105",
            "PAYROLL_BONO14" to "612010106",
            "PAYROLL_INCENTIVE_BONUS" to "612010107",
            "PAYROLL_EMPLOYER_CONTRIBUTIONS" to "612010108",
            "SALARIES_PAYABLE" to "211030101",
            "IGSS_EMPLOYEE_PAYABLE" to "211020103",
            "IGSS_EMPLOYER_PAYABLE" to "211020104",
            "IRTRA_PAYABLE" to "211020102",
            "ISR_SALARIES_WITHHELD" to "211020203",
            "PROVISION_AGUINALDO" to "231010201",
            "PROVISION_BONO14" to "231010202",
            "PROVISION_SEVERANCE" to "231010203",
            "PROVISION_VACATION" to "231010204",
            "PAYROLL_ADVANCES" to "112040102",
        )

    protected inner class Company {
        val tenant: UUID = TestTenants.create()
        private val ids = mutableMapOf<TestClient, String>()

        /** A browser signed in as a new user of this company with [permissions]; its user id is [userOf]. */
        fun person(vararg permissions: String): TestClient {
            val person = TestUsers.createPerson()
            val profile = TestUsers.createProfile(tenant, "P_${UUID.randomUUID().toString().take(8).uppercase()}", *permissions)
            val id = TestUsers.addUser(person, tenant, profile)
            return client().also { it.signIn(person.email) }.also { ids[it] = id.toString() }
        }

        /** The user id behind [client], a browser made by [person] or one of this company's own. */
        fun userOf(client: TestClient): String = ids.getValue(client)

        val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
        private val preparerPermissions =
            arrayOf(
                PrlPermissions.READ,
                PrlPermissions.EMPLOYEE,
                PrlPermissions.ATTENDANCE,
                PrlPermissions.PREPARE,
                "employee.read",
                "employee.create",
            )
        val hr = person(*preparerPermissions)
        val hr2 = person(*preparerPermissions)
        val operator = person(PrlPermissions.READ, PrlPermissions.PREPARE, PrlPermissions.REVIEW)
        val signedInWithout = person(PrlPermissions.PREPARE)
        val validator = person(PrlPermissions.VALIDATE, PrlPermissions.READ)
        val reviewer = person(PrlPermissions.REVIEW, PrlPermissions.READ)
        val reader = person(PrlPermissions.READ)
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")

        init {
            LedgerSeed.openYear(tenant, 2026)
            roles.forEach { (role, code) ->
                owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')")
            }
        }

        fun owner(vararg sql: String) =
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } } }

        fun refusedWith(sql: String): String {
            val failure = runCatching { owner(sql) }.exceptionOrNull() ?: error("not refused: $sql")
            return (failure as SQLException).message.orEmpty()
        }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun count(sql: String): Long = query(sql).single().values.single() as Long

        fun one(sql: String): String? =
            query(sql)
                .single()
                .values
                .single()
                ?.toString()

        /** A labour file of a fixed-salary employee ([frequency] `QUINCENAL` unless given), paid by cheque; answers the file's id. */
        fun file(
            code: String,
            frequency: String = "QUINCENAL",
        ): String {
            val partner =
                hr
                    .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${cuis++}"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            return hr
                .post(
                    filesPath,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"SALARIO_FIJO","frequency":"$frequency",""" +
                        """"restWeekday":7,""" +
                        """"position":"Puesto demo","hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","costCentreId":"$costCentre","businessLineId":"$businessLine",""" +
                        """"monthlySalary":400228,"paymentMethod":"CHEQUE"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        }

        /** A registered suspension of [file] written as the owner (its proof is a column set, not a file here). */
        fun suspend(
            file: String,
            period: String,
            from: String,
            to: String,
        ): String {
            val id = UUID.randomUUID().toString()
            owner(
                "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, " +
                    "effective_from, effective_to, reference, salary_adjustment, proof_key, proof_name, proof_mime, proof_size, " +
                    "recorded_by, created_by) VALUES ('$id', '$tenant', 'MOV-2026-${suspensions++}', 'SUSPENSION', 'REGISTRADA', " +
                    "'$period', 'QUINCENAL', '$file', '$from', '$to', 'Constancia IGSS demo', 0, 'k/$id', 'c.pdf', " +
                    "'application/pdf', 10, '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            )
            return id
        }

        /** A draft `ANTICIPO` of the month's `Q1` [period] (`MENSUAL_ANTICIPO` files; it needs no validated period), its control confirmed. */
        fun advance(period: String): String {
            ControlFixtures.confirm(hr, period, "MENSUAL_ANTICIPO")
            return hr
                .post(runs, """{"periodId":"$period","kind":"ANTICIPO","frequency":"MENSUAL_ANTICIPO"}""", key())
                .andExpect(status().isCreated)
                .read("$.id")
        }

        /** UC-PRL-082: [client] seals the advance's load as it stands. */
        fun sealLoad(
            run: String,
            client: TestClient = hr,
        ): ResultActions = client.post("$runs/$run/load-confirmation", null, ifMatch(run))

        fun open(
            kind: String,
            month: String,
        ): String = hr.post(periods, """{"kind":"$kind","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")

        fun validate(period: String) {
            val version = hr.get("$periods/$period/attendance").read<Int>("$.period.version")
            validator.post("$periods/$period/validate", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
        }

        /** The second fortnight of November, validated. */
        fun fortnight(): String = open("Q2", "2026-11").also { validate(it) }

        /** The ordinary run of [period], its control confirmed by human resources; answers its id. */
        fun prepare(
            period: String,
            frequency: String = "QUINCENAL",
            kind: String = "ORDINARIA",
        ): String {
            ControlFixtures.confirm(hr, period, frequency)
            return hr
                .post(runs, """{"periodId":"$period","kind":"$kind","frequency":"$frequency"}""", key())
                .andExpect(status().isCreated)
                .read("$.id")
        }

        fun version(run: String): Long = hr.get("$runs/$run").read<Int>("$.version").toLong()

        fun ifMatch(run: String): Map<String, String> = mapOf("If-Match" to "\"${version(run)}\"")

        /** Everyone who is a maker of [run] from a card (BR-PRL-053). */
        fun cardMakers(run: String): Set<String> =
            query(
                "SELECT user_id::text AS u FROM payroll_run_maker WHERE run_id = ?::uuid AND source = 'CARD'",
                run,
            ).map { it["u"] as String }.toSet()

        /** The submission's body for [run] as [client]: every card saved and the report generated and checked (UC-PRL-021, rev.), or null. */
        fun checkBody(
            run: String,
            client: TestClient = hr,
        ): String? = OperatorFixtures.checkBody(client, run)

        /** The submission of [run] by [client], with its operator check unless a [body] is given. */
        fun submit(
            run: String,
            client: TestClient = hr,
            body: String? = checkBody(run, client),
        ): ResultActions = client.post("$runs/$run/submit", body, ifMatch(run))

        fun recompute(run: String) {
            val (period, frequency) =
                query("SELECT period_id::text AS p, frequency AS f FROM payroll_run WHERE id = ?::uuid", run).single().let {
                    it["p"].toString() to it["f"].toString()
                }
            ControlFixtures.confirm(hr, period, frequency)
            hr.post("$runs/$run/recompute", null, ifMatch(run)).andExpect(status().isOk)
        }

        /** UC-PRL-091: [client] saves [file]'s card of [run] at the run's current version (or [version]). */
        fun saveCard(
            run: String,
            file: String,
            client: TestClient = hr,
            body: String? = """{"checked":true}""",
            headers: Map<String, String> = ifMatch(run),
        ): ResultActions = client.post("$runs/$run/cards/$file", body, headers)

        /** Every file of the run's card saved by [client]. */
        fun saveAllCards(
            run: String,
            client: TestClient = hr,
        ) {
            query("SELECT DISTINCT payroll_employee_id::text AS f FROM payroll_run_line WHERE run_id = ?::uuid ORDER BY 1", run).forEach {
                val result = saveCard(run, it["f"].toString(), client)
                check(result.andReturn().response.status in listOf(200, 201)) { "card refused: ${result.body()}" }
            }
        }

        /** UC-PRL-092: [client] generates the report of [run] at the run's current version. */
        fun generate(
            run: String,
            client: TestClient = hr,
            headers: Map<String, String> = ifMatch(run) + key(),
        ): ResultActions = client.post("$runs/$run/operator-reports", null, headers)

        /** UC-PRL-095: the file's monthly entry of the period (bonus in cents, the support text the file needs). */
        fun entry(
            period: String,
            file: String,
            bonus: Long,
            version: Int? = null,
        ): ResultActions =
            hr.put(
                "$periods/$period/monthly-entries/$file",
                """{"overtimeHours":0,"extraBonus":$bonus,"productivity":0,"support":"Acta 1"}""",
                version?.let { "\"$it\"" },
            )

        fun runLines(
            run: String,
            file: String,
        ): List<Map<String, Any?>> =
            query(
                "SELECT line_no, concept, quantity, amount, branch_id, cost_centre_id, business_line_id, project_id, adjust_reason, " +
                    "salary_changed FROM payroll_run_line WHERE run_id = ?::uuid AND payroll_employee_id = ?::uuid ORDER BY line_no",
                run,
                file,
            )
    }

    // ---- the independent computation of the stamps (UC-PRL-091 and UC-PRL-092, "The stamp (exact)") --------------------------------

    private fun text(value: Any?): String =
        when (value) {
            null -> "-"
            is Boolean -> if (value) "T" else "F"
            else -> value.toString().replace("\\", "\\\\").replace("|", "\\|")
        }

    private fun joined(vararg values: Any?): String = values.joinToString("|") { text(it) }

    private fun sha(lines: List<String>): String =
        MessageDigest.getInstance("SHA-256").digest(lines.joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }

    private fun lineOf(
        l: Map<String, Any?>,
        employee: String?,
        number: Any? = l["line_no"],
    ): String =
        joined(
            *(
                listOf<Any?>("L") + listOfNotNull(employee) +
                    listOf(
                        number,
                        l["concept"],
                        l["quantity"],
                        l["amount"],
                        l["branch_id"],
                        l["cost_centre_id"],
                        l["business_line_id"],
                        l["project_id"],
                        l["adjust_reason"],
                        l["salary_changed"],
                    )
            ).toTypedArray(),
        )

    /** The card's stamp as UC-PRL-091 states it, from the stored lines and the employee's live entry of the run's period. */
    protected fun cardStamp(
        c: Company,
        run: String,
        file: String,
    ): String {
        val entry =
            c
                .query(
                    "SELECT e.id::text AS id, (extract(epoch FROM e.saved_at) * 1000000)::bigint AS saved FROM payroll_monthly_entry e " +
                        "JOIN payroll_run r ON r.period_id = e.period_id WHERE r.id = ?::uuid AND e.payroll_employee_id = ?::uuid AND e.status <> 'DESCARTADA'",
                    run,
                    file,
                ).singleOrNull()
        return sha(
            listOf(joined("CARD1", run, file)) + c.runLines(run, file).mapIndexed { i, l -> lineOf(l, null, i + 1) } +
                joined("E", entry?.get("id"), entry?.get("saved")),
        )
    }

    /** The report's stamp as UC-PRL-092 states it: the run's lines, the roster's exclusions (given) and the annex's fingerprint (given). */
    protected fun reportStamp(
        c: Company,
        run: String,
        kind: String,
        excluded: List<Pair<String, String>>,
        annexFingerprint: String,
    ): String {
        val lines =
            c.query(
                "SELECT payroll_employee_id::text AS employee, line_no, concept, quantity, amount, branch_id, cost_centre_id, " +
                    "business_line_id, project_id, adjust_reason, salary_changed FROM payroll_run_line WHERE run_id = ?::uuid " +
                    "ORDER BY payroll_employee_id::text, line_no",
                run,
            )
        return sha(
            listOf(joined("REPORT1", run, kind)) + lines.map { lineOf(it, it["employee"].toString()) } +
                excluded.sortedBy { it.first }.map { joined("X", it.first, it.second) } + joined("A", annexFingerprint),
        )
    }
}
