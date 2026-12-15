package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-PRL-022 and UC-PRL-025 as widened by slice 20f (BR-PRL-034), UC-SAL-047 (TC-SAL-047-01, -03): an ordinary payroll run of an
 * associate's employee deducts the instalment of his credit sale. The whole path runs: the sale is issued, the run prepared, sent and
 * approved by three people, its entry credits the sale's receivable account, the balance falls everywhere and the run's void gives it
 * back. Every person here is invented.
 */
class PayrollDeductionRunApiTest : SaleTestBase() {
    private val runs = "/api/v1/payroll/runs"
    private val periods = "/api/v1/payroll/periods"
    private var cuis = 4_300_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    private val payrollRoles =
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
        )

    /** A company with an associate's credit sale, his labour file (an administrator paid monthly) and the people of a run. */
    private inner class Case {
        val c: SalesCompany = company()
        val code = "SOC-${UUID.randomUUID().toString().take(6)}"
        val customer: UUID = c.customer(associate = true)
        val sale: String
        val total: Long
        val end: LocalDate
        val month: YearMonth
        val hr =
            signedIn(
                c.tenant,
                "payroll.read",
                "payroll.employee",
                "payroll.attendance",
                "payroll.prepare",
                "employee.read",
                "employee.create",
                "customer.read",
            )
        val validator = signedIn(c.tenant, "payroll.validate", "payroll.read")
        val reviewer = signedIn(c.tenant, "payroll.review", "payroll.read")
        val approver = signedIn(c.tenant, "payroll.approve", "payroll.read")
        val closer = signedIn(c.tenant, "payroll.close", "payroll.read")
        val voider = signedIn(c.tenant, "payroll.void", "payroll.read")
        val planner = signedIn(c.tenant, "customer.approve", "sale.read")
        val reader = signedIn(c.tenant, "sale.read", "customer.read", "receipt.read")

        private val businessLine = TestDimensions.businessLine(c.tenant, "01")

        init {
            c.owner("UPDATE customer SET employee_code = '$code', version = version + 1 WHERE id = '$customer'")
            payrollRoles.forEach { (role, account) -> c.role(role, account) }
            val partner =
                hr
                    .post(
                        "/api/v1/employees",
                        """{"name":"Asociado demo $code","cui":"${cuis++}","bankName":"Banco demo","bankAccountType":"MONETARIA",""" +
                            """"bankAccountNumber":"00$cuis"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            hr
                .post(
                    "/api/v1/payroll/employees",
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"SALARIO_FIJO","frequency":"MENSUAL","restWeekday":7,""" +
                        """"position":"Puesto demo","hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"${c.b1}","costCentreId":"${c.cc}","businessLineId":"$businessLine","monthlySalary":400228}""",
                    key(),
                ).andExpect(status().isCreated)
            sale = c.issued(c.body(listOf(c.line(c.service, 1000, 100_000)), customer = customer))
            total = c.sale(sale).read<Number>("$.total").toLong()
            end = LocalDate.parse(c.sale(sale).read<String>("$.payrollPlan.firstPeriodEnd"))
            month = YearMonth.from(end)
        }

        /** The month's period, imported (no rows) and validated. */
        fun period(): String {
            val id = hr.post(periods, """{"kind":"MES","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read<String>("$.id")
            val version = hr.get("$periods/$id/attendance").read<Int>("$.period.version")
            validator.post("$periods/$id/validate", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
            return id
        }

        fun prepare(period: String): ResultActions =
            hr.post(runs, """{"periodId":"$period","kind":"ORDINARIA","frequency":"MENSUAL"}""", key())

        fun act(
            run: String,
            action: String,
            by: TestClient,
            body: String? = null,
        ): ResultActions = by.post("$runs/$run/$action", body, mapOf("If-Match" to "\"${hr.get("$runs/$run").read<Int>("$.version")}\""))

        /** [run] sent, reviewed and approved: no entry and no deduction yet. */
        fun approve(run: String) {
            act(run, "submit", hr).andExpect(status().isOk)
            act(run, "review", reviewer).andExpect(status().isOk)
            act(run, "approve", approver).andExpect(status().isOk)
        }

        fun close(run: String): ResultActions =
            closer.post(
                "$runs/$run/close",
                null,
                mapOf(
                    "If-Match" to "\"${hr.get("$runs/$run").read<Int>("$.version")}\"",
                    "Idempotency-Key" to UUID.randomUUID().toString(),
                ),
            )

        fun storeLines(run: String): Long =
            c
                .query(
                    "SELECT coalesce(sum(amount), 0) AS n FROM payroll_run_line WHERE run_id = ?::uuid AND concept = 'DESCUENTO_TIENDA'",
                    run,
                ).single()["n"]
                .long()

        fun deductions(): Long =
            c.query("SELECT count(*) AS n FROM sale_payroll_deduction WHERE sale_id = ?::uuid", sale).single()["n"].long()
    }

    @Test
    fun `TC-SAL-047-03 a closed run deducts the instalment and its void gives the balance back`() {
        val k = Case()
        val c = k.c
        val period = k.period()
        val run = k.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        val instalment = k.total / 5
        assertEquals(instalment, k.storeLines(run), "the instalment is a DESCUENTO_TIENDA line of the run")
        k.hr.get("$runs/$run").andExpect(status().isOk)
        assertEquals(0L, k.deductions(), "nothing is deducted until the run is closed")
        assertEquals(k.total, c.balance(k.customer))
        k.act(run, "submit", k.hr).andExpect(status().isOk)
        assertEquals(0L, k.deductions())
        k.hr.get("$runs/$run").andExpect(status().isOk)
        k.act(run, "review", k.reviewer).andExpect(status().isOk)
        k.act(run, "approve", k.approver).andExpect(status().isOk)
        // the approval deducts nothing and posts nothing: the close does
        assertEquals(0L, k.deductions())
        assertEquals(k.total, c.balance(k.customer))
        k.close(run).andExpect(status().isOk)
        // the deduction, the balance everywhere and the entry's receivable credit
        assertEquals(1L, k.deductions())
        val left = k.total - instalment
        assertEquals(left, c.balance(k.customer))
        assertEquals(left, c.sale(k.sale).read<Number>("$.balance").toLong())
        assertTrue(c.drift().isEmpty(), "${c.drift()}")
        val entry = c.query("SELECT entry_id FROM payroll_run WHERE id = ?::uuid", run).single()["entry_id"]
        val credits = c.entryLines(entry).filter { it["code"] == "112010102" }
        assertEquals(1, credits.size, "one credit line on the sale's receivable account: ${c.entryLines(entry)}")
        assertEquals(instalment, credits.single()["credit"].long())
        // the list: one instalment taken, the month's summary, the state from the labour file
        val list = k.reader.get("/api/v1/payroll-instalments", "month" to k.month.toString()).andExpect(status().isOk)
        val item = list.read<List<Map<String, Any?>>>("$.items").single { (it["sale"] as Map<*, *>)["id"] == k.sale }
        assertEquals("DEDUCIENDO", item["state"])
        assertEquals(instalment, item["deducted"].long())
        assertEquals(4, item["instalmentsLeft"])
        // the run's void releases it
        k.act(run, "void", k.voider, """{"reason":"Planilla errónea"}""").andExpect(status().isOk)
        assertEquals(k.total, c.balance(k.customer))
        assertEquals(k.total, c.sale(k.sale).read<Number>("$.balance").toLong())
        assertTrue(c.drift().isEmpty(), "${c.drift()}")
        assertEquals(0L, c.query("SELECT count(*) AS n FROM sale_payroll_deduction WHERE released_at IS NULL").single()["n"].long())
    }

    @Test
    fun `TC-PRL-049-05 a deduction that moved between the run and its close is refused`() {
        val k = Case()
        val period = k.period()
        val run = k.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        k.approve(run)
        // the plan is lengthened: the instalment due is no longer the one the run holds
        k.planner
            .put("/api/v1/sales/${k.sale}/payroll-plan", """{"instalments":10}""", "\"1\"")
            .andExpect(status().isOk)
        k
            .close(run)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("PRL_DEDUCTION_CHANGED"))
        assertEquals(0L, k.deductions())
        assertEquals(k.total, k.c.balance(k.customer))
        assertEquals("APROBADA", k.hr.get("$runs/$run").read<String>("$.status"))
        // the approved run is voided and prepared again: it has no entry to reverse and nothing to release
        k.act(run, "void", k.voider, """{"reason":"Plan cambiado"}""").andExpect(status().isOk)
        assertEquals(k.total, k.c.balance(k.customer))
    }
}
