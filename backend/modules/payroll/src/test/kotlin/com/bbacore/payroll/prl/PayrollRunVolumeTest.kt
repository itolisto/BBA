package com.bbacore.payroll.prl

import com.bbacore.payroll.prl.operator.OperatorFixtures
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * UC-PRL-017 at the volume the list names: 600 labour files of guards, a quincena's 9 000 attendance rows (600 guards, 15 days, read
 * in four imports of at most 2 500 rows), validated, then the run prepared, recomputed and read. The computation is a write in one
 * transaction, not a 60 ms read: its target is under 2 s for 600 employees. Written to `build/payroll-run-volume.txt`. A volume
 * test: it runs with `-PvolumeTests` (`scripts/verify.sh --full`). Every person is invented.
 */
@Tag("volume")
class PayrollRunVolumeTest : AbstractApiTest() {
    private val employees = 600
    private val days = 15

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ms(start: Long) = (System.nanoTime() - start) / 1_000_000

    @Test
    fun `TC-PRL-017-V the run of 600 guards is computed in under 2 s`() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
        val tenant = TestTenants.create()
        LedgerSeed.chart(tenant).let { chart ->
            LedgerSeed.openYear(tenant, 2026)
            mapOf(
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
            ).forEach { (role, code) ->
                TestTenants.asOwner(tenant) {
                    it.createStatement().executeUpdate(
                        "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')",
                    )
                }
            }
        }
        val hr =
            signedIn(
                tenant,
                PrlPermissions.READ,
                PrlPermissions.EMPLOYEE,
                PrlPermissions.ATTENDANCE,
                PrlPermissions.PREPARE,
                "employee.read",
                "employee.create",
                "customer.read",
            )
        val validator = signedIn(tenant, PrlPermissions.VALIDATE, PrlPermissions.READ)
        val reviewer = signedIn(tenant, PrlPermissions.REVIEW, PrlPermissions.READ)
        val approver = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val payer = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.READ)
        val branch = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")
        val project = TestDimensions.project(tenant, "001")
        val customer = UUID.randomUUID()
        val contract = UUID.randomUUID()
        val line = UUID.randomUUID()
        val service = UUID.randomUUID()
        val round = UUID.randomUUID()
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { st ->
                st.executeUpdate(
                    "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, consumable) VALUES ('$service', '$tenant', " +
                        "'SEG-VOL', 'Servicio de seguridad', 'SERVICIO', false, false)",
                )
                st.executeUpdate(
                    "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$service', 0, 4500)",
                )
                st.executeUpdate(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                        "VALUES ('$round', '$tenant', 'CUSTOMER', '$customer', 1, now())",
                )
                st.executeUpdate(
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                        "VALUES ('$tenant', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
                )
                st.executeUpdate(
                    "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                        "segment, created_by, updated_by) VALUES ('$customer', '$tenant', 'CLI-2026-000001', 'PENDIENTE_VALIDACION', " +
                        "'$round', 'Cliente institucional demo, S.A.', '56781234', 'NIT', 'EMPRESA', 'INSTITUCIONAL', " +
                        "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
                )
                st.executeUpdate(
                    "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, project_id) VALUES " +
                        "('$contract', '$tenant', '$customer', 'CT-1', 'Sede', '$project')",
                )
                st.executeUpdate(
                    "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, " +
                        "schedule, shift_hours, monthly_hours) VALUES ('$line', '$tenant', '$contract', 1, 'PUESTO', '$service', " +
                        "'Puesto 1', '24x24', 24000, 360000)",
                )
            }
        }

        var cui = 4_200_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L
        val setup = System.nanoTime()
        val codes =
            (1..employees).map { number ->
                val code = "V-%04d".format(number)
                val partner =
                    JsonPath.read<String>(
                        hr
                            .post(
                                "/api/v1/employees",
                                """{"name":"Colaborador demo $code","cui":"${cui++}","bankName":"Banco demo",""" +
                                    """"bankAccountType":"MONETARIA","bankAccountNumber":"00$cui"}""",
                                key(),
                            ).andExpect(status().isCreated)
                            .andReturn()
                            .response.contentAsString,
                        "$.id",
                    )
                val file =
                    hr
                        .post(
                            "/api/v1/payroll/employees",
                            """{"employeeId":"$partner","employeeCode":"$code","scheme":"TURNOS","frequency":"QUINCENAL",""" +
                                """"position":"Puesto demo","hireDate":"2026-01-01","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                                """"branchId":"$branch","costCentreId":"$costCentre","businessLineId":"$businessLine","monthlySalary":400228}""",
                            key(),
                        ).andExpect(status().isCreated)
                        .andReturn()
                        .response.contentAsString
                val id = JsonPath.read<String>(file, "$.id")
                val version = JsonPath.read<Int>(file, "$.version")
                hr
                    .post(
                        "/api/v1/payroll/employees/$id/post-assignments",
                        """{"contractLineId":"$line","validFrom":"2026-10-01"}""",
                        mapOf("If-Match" to "\"$version\""),
                    ).andExpect(status().isCreated)
                code
            }
        val setupMs = ms(setup)

        // The 21 fortnights before it, each validated, prepared, sent and approved by the three people: the year to date of the ISR
        // and the "changed since the last approved run" read real rows, as in the company's year (24 periods with the fortnights of
        // December to come).
        fun body(answer: org.springframework.test.web.servlet.ResultActions) = answer.andReturn().response.contentAsString

        fun ifMatchOf(path: String): Map<String, String> {
            val version = JsonPath.read<Int>(body(hr.get(path)), "$.version")
            return mapOf("If-Match" to "\"$version\"")
        }
        // The bank account and the verified bank details of every employee (the submission takes them, BR-SUP-023).
        val bank = UUID.randomUUID()
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { st ->
                st.executeUpdate(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id) " +
                        "SELECT '$bank', '$tenant', 'Cuenta de planilla', 'Banco', 'MONETARIA', '123456789', a.id FROM account a " +
                        "WHERE a.tenant_id = '$tenant' AND a.code = '111020101'",
                )
                st.executeUpdate(
                    "UPDATE employee SET bank_verified = true, updated_by = '${UUID.randomUUID()}', updated_at = now(), " +
                        "version = version + 1 WHERE tenant_id = '$tenant'",
                )
            }
        }

        fun payFirstLot(run: String) {
            val lot = JsonPath.read<String>(body(hr.get("/api/v1/payroll/runs/$run")), "$.lots[0].id")
            payer
                .post(
                    "/api/v1/payroll/runs/$run/payment",
                    """{"bankAccountId":"$bank","date":"2026-12-01","lotId":"$lot","transferReference":"TRF-${run.takeLast(
                        12,
                    )}","cheques":[]}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
        }
        val history = System.nanoTime()
        for (month in 1..11) {
            for (kind in listOf("Q1", "Q2")) {
                if (month == 11 && kind == "Q2") continue
                val earlier =
                    JsonPath.read<String>(
                        body(
                            hr
                                .post("/api/v1/payroll/periods", """{"kind":"$kind","month":"2026-%02d"}""".format(month), key())
                                .andExpect(status().is2xxSuccessful),
                        ),
                        "$.id",
                    )
                val periodVersion = JsonPath.read<Int>(body(hr.get("/api/v1/payroll/periods/$earlier/attendance")), "$.period.version")
                validator
                    .post("/api/v1/payroll/periods/$earlier/validate", null, mapOf("If-Match" to "\"$periodVersion\""))
                    .andExpect(status().isOk)
                ControlFixtures.confirm(hr, earlier, "QUINCENAL")
                val earlierRun =
                    JsonPath.read<String>(
                        body(
                            hr
                                .post(
                                    "/api/v1/payroll/runs",
                                    """{"periodId":"$earlier","kind":"ORDINARIA","frequency":"QUINCENAL"}""",
                                    key(),
                                ).andExpect(status().isCreated),
                        ),
                        "$.id",
                    )
                hr
                    .post(
                        "/api/v1/payroll/runs/$earlierRun/submit",
                        OperatorFixtures.checkBody(hr, earlierRun),
                        ifMatchOf("/api/v1/payroll/runs/$earlierRun"),
                    ).andExpect(status().isOk)
                reviewer
                    .post("/api/v1/payroll/runs/$earlierRun/review", null, ifMatchOf("/api/v1/payroll/runs/$earlierRun"))
                    .andExpect(status().isOk)
                approver
                    .post("/api/v1/payroll/runs/$earlierRun/approve", null, ifMatchOf("/api/v1/payroll/runs/$earlierRun"))
                    .andExpect(status().isOk)
                payFirstLot(earlierRun)
            }
        }
        val historyMs = ms(history)

        val period =
            JsonPath.read<String>(
                hr
                    .post("/api/v1/payroll/periods", """{"kind":"Q2","month":"2026-11"}""", key())
                    .andExpect(status().is2xxSuccessful)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )
        val rows =
            (16..30).flatMap { day ->
                codes.map { code ->
                    """{"employeeCode":"$code","customerCode":"CLI-2026-000001","contractReference":"ct-1","postNumber":1,""" +
                        """"date":"2026-11-%02d","start":"06:00","end":"06:00","hours":12000,"kind":"TURNO","status":"PRESENTE","restDay":false}"""
                            .format(day)
                }
            }
        assertEquals(employees * days, rows.size)
        val imported = System.nanoTime()
        rows.chunked(2_500).forEachIndexed { index, chunk ->
            hr
                .post(
                    "/api/v1/payroll/periods/$period/attendance",
                    """{"fileName":"asistencia-$index.csv","fileSha256":"${"a".repeat(63)}$index","rows":[${chunk.joinToString(",")}]}""",
                    key(),
                ).andExpect(status().isCreated)
        }
        val importMs = ms(imported)
        val version =
            JsonPath.read<Int>(
                hr
                    .get("/api/v1/payroll/periods/$period/attendance")
                    .andReturn()
                    .response.contentAsString,
                "$.period.version",
            )
        validator
            .post("/api/v1/payroll/periods/$period/validate", null, mapOf("If-Match" to "\"$version\""))
            .andExpect(status().isOk)

        ControlFixtures.confirm(hr, period, "QUINCENAL")
        val started = System.nanoTime()
        val created =
            hr
                .post("/api/v1/payroll/runs", """{"periodId":"$period","kind":"ORDINARIA","frequency":"QUINCENAL"}""", key())
                .andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString
        val prepareMs = ms(started)
        val run = JsonPath.read<String>(created, "$.id")
        assertEquals(employees, JsonPath.read<Int>(created, "$.employeeCount"))

        val runVersion = JsonPath.read<Int>(created, "$.version")
        ControlFixtures.confirm(hr, period, "QUINCENAL")
        val again = System.nanoTime()
        hr
            .post("/api/v1/payroll/runs/$run/recompute", null, mapOf("If-Match" to "\"$runVersion\""))
            .andExpect(status().isOk)
        val recomputeMs = ms(again)
        val read = System.nanoTime()
        hr.get("/api/v1/payroll/runs/$run").andExpect(status().isOk)
        val readMs = ms(read)

        // The approval posts the entry and runs every deferred proof of the run, its lines read once each.
        fun ifMatch(): Map<String, String> {
            val body =
                hr
                    .get("/api/v1/payroll/runs/$run")
                    .andReturn()
                    .response.contentAsString
            return mapOf("If-Match" to "\"${JsonPath.read<Int>(body, "$.version")}\"")
        }
        val check = OperatorFixtures.checkBody(hr, run) // the cards and the report are the operator's, outside the submission's own time
        val sent = System.nanoTime()
        hr.post("/api/v1/payroll/runs/$run/submit", check, ifMatch()).andExpect(status().isOk)
        val submitMs = ms(sent)
        val approved = System.nanoTime()
        reviewer.post("/api/v1/payroll/runs/$run/review", null, ifMatch()).andExpect(status().isOk)
        approver.post("/api/v1/payroll/runs/$run/approve", null, ifMatch()).andExpect(status().isOk)
        val approveMs = ms(approved)

        val paid = System.nanoTime()
        payFirstLot(run)
        val payMs = ms(paid)
        val fileStarted = System.nanoTime()
        val bankFile =
            payer
                .getWith(
                    "/api/v1/payroll/runs/$run/payment/bank-file?lotId=${JsonPath.read<String>(
                        body(hr.get("/api/v1/payroll/runs/$run")),
                        "$.lots[0].id",
                    )}",
                    mapOf(
                        "Accept" to "text/csv",
                    ),
                ).andExpect(status().isOk)
        val bankFileMs = ms(fileStarted)
        assertEquals(
            employees + 1,
            bankFile
                .andReturn()
                .response.contentAsString
                .trim()
                .split("\r\n")
                .size,
        )
        val slipsStarted = System.nanoTime()
        hr.get("/api/v1/payroll/runs/$run/payslips").andExpect(status().isOk)
        val payslipsMs = ms(slipsStarted)

        File("build/payroll-run-volume.txt").apply { parentFile.mkdirs() }.writeText(
            "files: $employees, attendance rows: ${rows.size}\n" +
                "setup (600 employees, files and posts through the API): $setupMs ms\n" +
                "history (21 fortnights prepared, sent and approved): $historyMs ms\n" +
                "attendance import (4 files): $importMs ms\n" +
                "prepare (the computation, one transaction): $prepareMs ms\n" +
                "recompute: $recomputeMs ms\n" +
                "read the run with its entry preview: $readMs ms\n" +
                "submit: $submitMs ms\n" +
                "review, approve and close (the entry PL and the deferred proofs): $approveMs ms\n" +
                "pay (the employees locked, the entry EG, its proofs): $payMs ms\n" +
                "bank file (600 rows): $bankFileMs ms\n" +
                "payslips (600): $payslipsMs ms\n",
        )
        assertTrue(prepareMs < 2_000, "the run of $employees guards took $prepareMs ms, the target is 2 000 ms")
        assertTrue(payMs < 2_000, "the payment of $employees employees took $payMs ms, the target is 2 000 ms")
        assertTrue(recomputeMs < 2_000, "the recomputation of $employees guards took $recomputeMs ms, the target is 2 000 ms")
    }
}
