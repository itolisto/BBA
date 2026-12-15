package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-047, UC-SAL-048 and UC-SAL-003 A17 (slice 20f, BR-PRL-034, BR-PRL-014): an associate's credit sale and its payroll plan, the
 * deductions that lower its balance everywhere, and the database's guards, broken as the owner role. A payroll run is a row the owner
 * writes with the triggers off (the run's own computation and approval are tested in `payroll`); every deduction is then written with
 * the triggers on. Every person here is invented.
 */
class PayrollInstalmentApiTest : SaleTestBase() {
    private fun SalesCompany.approver(): TestClient = signedIn(tenant, "customer.approve", "sale.read")

    private fun SalesCompany.reader(): TestClient = signedIn(tenant, "sale.read", "customer.read", "receipt.read")

    /** An associate with credit and an employee code of his own. */
    private fun SalesCompany.socio(): UUID =
        customer(associate = true).also {
            owner("UPDATE customer SET employee_code = 'T-${it.toString().take(8)}', version = version + 1 WHERE id = '$it'")
        }

    private fun SalesCompany.socioSale(amount: Long = 100_000): String =
        issued(body(listOf(line(service, 1000, amount)), customer = socio()))

    private fun SalesCompany.total(sale: String): Long = sale(sale).read<Number>("$.total").toLong()

    private fun SalesCompany.balanceOf(sale: String): Long = sale(sale).read<Number>("$.balance").toLong()

    private fun SalesCompany.firstPeriod(sale: String): LocalDate = LocalDate.parse(sale(sale).read<String>("$.payrollPlan.firstPeriodEnd"))

    private fun SalesCompany.customerOf(sale: String): UUID = UUID.fromString(sale(sale).read<String>("$.customer.id"))

    private fun planVersion(
        c: SalesCompany,
        sale: String,
    ): Long =
        c
            .query("SELECT version FROM sale_payroll_plan WHERE sale_id = ?::uuid", sale)
            .singleOrNull()
            ?.get("version")
            ?.long() ?: 1L

    private fun plan(
        c: SalesCompany,
        sale: String,
        body: String,
        version: Any = planVersion(c, sale),
        by: TestClient = c.approver(),
    ) = by.put("/api/v1/sales/$sale/payroll-plan", body, "\"$version\"")

    /**
     * An ordinary run of the period ending [end] at [status], written with the triggers off (its lines and entry are payroll's own test):
     * by default `APROBADA`, the status a run holds while its close writes its deductions. [settle] gives it its entry and its closer.
     */
    private fun SalesCompany.runAt(
        end: LocalDate,
        status: String = "APROBADA",
        entry: Any? = null,
    ): UUID {
        val run = UUID.randomUUID()
        val round = UUID.randomUUID()
        val kind = if (end.dayOfMonth == 15) "Q1" else "Q2"
        val month = end.withDayOfMonth(1)
        val user = UUID.randomUUID()
        val submitted = status != "BORRADOR"
        val reviewed = status in listOf("VALIDADA", "APROBADA", "CERRADA", "PAGADA")
        val approved = status in listOf("APROBADA", "CERRADA", "PAGADA")
        val closed = status in listOf("CERRADA", "PAGADA")
        owner(
            *(
                if (submitted) {
                    arrayOf(
                        "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                            "VALUES ('$round', '$tenant', 'PAYROLL', '$run', 1, now())",
                    )
                } else {
                    emptyArray()
                }
            ),
            *off,
            "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, validated_by, " +
                "validated_at, created_by) SELECT '${UUID.randomUUID()}', '$tenant', '$kind', '$month', " +
                "CASE '$kind' WHEN 'Q2' THEN date '$month' + 15 ELSE date '$month' END, '$end', 'VALIDADO', '$user', now(), '$user' " +
                "ON CONFLICT DO NOTHING",
            "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, validated_by, " +
                "validated_at, submitted_by, round_id, reviewed_by, reviewed_at, approved_by, approved_at, closed_by, closed_at, " +
                "entry_id, gross, deductions, net, employer_cost, " +
                "provisions, employee_count, line_count, created_by) SELECT '$run', '$tenant', 'NOM-${end.year}-${"%06d".format(
                    ++runs,
                )}', " +
                "id, '$end', 'ORDINARIA', 'QUINCENAL', '$status', '$user', '$user', now(), " +
                (if (submitted) "'$user', '$round'" else "NULL, NULL") + ", " +
                (if (reviewed) "'${UUID.randomUUID()}', now()" else "NULL, NULL") + ", " +
                (if (approved) "'${UUID.randomUUID()}', now()" else "NULL, NULL") + ", " +
                (if (closed) "'${UUID.randomUUID()}', now(), ${entry?.let { "'$it'" } ?: "NULL"}" else "NULL, NULL, NULL") + ", " +
                "100, 0, 100, 0, 0, 1, 1, '$user' FROM payroll_period WHERE tenant_id = '$tenant' " +
                "AND kind = '$kind' AND period_month = '$month'",
            *on,
        )
        return run
    }

    private fun SalesCompany.awaitingRun(end: LocalDate): UUID = runAt(end)

    private var runs = 0

    /** The owner switches off the user triggers of the run's own tables while a fixture row is written (their agreement is payroll's test). */
    private val tables = listOf("payroll_period", "payroll_run")
    private val off = tables.map { "ALTER TABLE $it DISABLE TRIGGER USER" }.toTypedArray()
    private val on = tables.map { "ALTER TABLE $it ENABLE TRIGGER USER" }.toTypedArray()

    private fun SalesCompany.deductSql(
        sale: String,
        run: UUID,
        end: LocalDate,
        amount: Long,
    ) = "INSERT INTO sale_payroll_deduction (id, tenant_id, sale_id, payroll_run_id, period_end, amount, applied_at, applied_by, " +
        "created_by) VALUES ('${UUID.randomUUID()}', '$tenant', '$sale', '$run', '$end', $amount, now(), '${UUID.randomUUID()}', " +
        "'${UUID.randomUUID()}')"

    /** The deduction and the run's close in one transaction (the deferred check wants the run closed at commit). */
    private fun SalesCompany.settle(
        sale: String,
        run: UUID,
        end: LocalDate,
        amount: Long,
        entry: Any?,
    ) = owner(
        listOf(
            deductSql(sale, run, end, amount),
            *off,
            "UPDATE payroll_run SET status = 'CERRADA', closed_by = '${UUID.randomUUID()}', closed_at = now(), entry_id = '$entry' " +
                "WHERE id = '$run'",
            *on,
        ).joinToString("; "),
    )

    private fun SalesCompany.saleEntry(sale: String): Any? =
        query("SELECT entry_id FROM sale WHERE id = ?::uuid", sale).single()["entry_id"]

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    @Test
    fun `TC-SAL-047-02 a SOCIO's credit sale gets the default plan, a cash sale none`() {
        val c = company()
        val sale = c.socioSale()
        assertEquals(5, c.sale(sale).read<Number>("$.payrollPlan.instalments").toInt())
        val first = c.firstPeriod(sale)
        assertTrue(first.isAfter(c.today()), "$first after the sale's date")
        assertTrue(first.dayOfMonth == 15 || first == first.withDayOfMonth(first.lengthOfMonth()), "a pay period's end")
        val other = c.issued(c.body(listOf(c.line(c.service, 1000, 50_000))))
        assertNull(c.sale(other).read<Any?>("$.payrollPlan"))
        assertEquals(
            0L,
            c.query("SELECT count(*) AS n FROM sale_payroll_plan WHERE sale_id = ?::uuid", other).single()["n"].long(),
        )
    }

    @Test
    fun `TC-SAL-048-01 the plan is set, TC-SAL-048-03 its version, status, holder and company`() {
        val c = company()
        val sale = c.socioSale()
        val version = planVersion(c, sale)
        val set = plan(c, sale, """{"instalments":12}""").andExpect(status().isOk)
        assertEquals(12, set.read<Number>("$.plan.instalments").toInt())
        assertEquals(version + 1, set.read<Number>("$.version").toLong(), "the plan's version, the sale's row is not touched")
        assertEquals(12, c.sale(sale).read<Number>("$.payrollPlan.instalments").toInt())
        assertEquals(
            1L,
            c
                .query(
                    "SELECT count(*) AS n FROM audit_event WHERE action = 'sale.payroll_plan' AND entity_id = ?::uuid",
                    sale,
                ).single()["n"]
                .long(),
        )
        // E3: below 5 and above 24
        for (n in listOf(4, 25)) {
            plan(c, sale, """{"instalments":$n}""")
                .andExpect(status().isUnprocessableEntity)
                .andExpect(
                    org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.code")
                        .value("SAL_PAYROLL_PLAN_INVALID"),
                ).andExpect(
                    org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.params.min")
                        .value(5),
                ).andExpect(
                    org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.params.max")
                        .value(24),
                )
        }
        // a first period that is not a pay period's end, or not after the sale's date
        plan(c, sale, """{"instalments":6,"firstPeriodEnd":"${c.firstPeriod(sale).plusDays(1)}"}""")
            .andExpect(status().isUnprocessableEntity)
        plan(c, sale, """{"instalments":6,"firstPeriodEnd":"${c.today().withDayOfMonth(1)}"}""").andExpect(status().isUnprocessableEntity)
        // a stale version and a person without customer.approve
        plan(c, sale, """{"instalments":6}""", version = version).andExpect(status().isPreconditionFailed)
        plan(c, sale, """{"instalments":6}""", by = c.reader()).andExpect(status().isForbidden)
        // a sale with no plan (a cash or non-associate sale) is not one to plan
        val other = c.issued(c.body(listOf(c.line(c.service, 1000, 50_000))))
        plan(c, other, """{"instalments":6}""").andExpect(status().isConflict)
        // no If-Match, a voided sale, and another company's sale
        c.approver().put("/api/v1/sales/$sale/payroll-plan", """{"instalments":6}""").andExpect(status().isPreconditionRequired)
        c.void(sale).andExpect(status().isOk)
        plan(c, sale, """{"instalments":6}""").andExpect(status().isConflict)
        val foreign = company()
        plan(foreign, foreign.socioSale(), """{"instalments":6}""", by = c.approver()).andExpect(status().isNotFound)
    }

    @Test
    fun `TC-SAL-047-01 the list shows the plan, the state and the unmatched, TC-SAL-047-05 its parameters and company`() {
        val c = company()
        val sale = c.socioSale(100_000)
        val total = c.total(sale)
        val month = c.today().toString().take(7)
        val list = c.reader().get("/api/v1/payroll-instalments", "month" to month).andExpect(status().isOk)
        assertEquals(month, list.read<String>("$.month"))
        val items = list.read<List<Map<String, Any?>>>("$.items")
        val mine = items.single { it["sale"].let { s -> (s as Map<*, *>)["id"] } == sale }
        assertEquals("SIN_EXPEDIENTE", mine["state"], "no labour file matches the employee code")
        assertEquals(total, mine["balance"].long())
        assertEquals(0L, mine["deducted"].long())
        assertEquals(5, mine["instalmentsLeft"])
        assertEquals(total / 5, ((mine["next"] as Map<*, *>)["amount"] as Number).toLong())
        assertEquals(total, list.read<Number>("$.summary.unmatched.balance").toLong())
        assertEquals(1, list.read<Number>("$.summary.unmatched.sales").toInt())
        // filters and refusals
        c
            .reader()
            .get("/api/v1/payroll-instalments", "month" to month, "state" to "SALDADA")
            .andExpect(status().isOk)
            .andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers
                    .jsonPath("$.items.length()")
                    .value(0),
            )
        c.reader().get("/api/v1/payroll-instalments", "state" to "X").andExpect(status().isBadRequest)
        c.reader().get("/api/v1/payroll-instalments", "month" to "2026-13").andExpect(status().isBadRequest)
        c.reader().get("/api/v1/payroll-instalments", "sort" to "nope").andExpect(status().isBadRequest)
        signedIn(c.tenant, "customer.read").get("/api/v1/payroll-instalments").andExpect(status().isForbidden)
        // another company reads none of this company's sales
        val foreign = company()
        val theirs =
            foreign
                .reader()
                .get("/api/v1/payroll-instalments", "month" to month)
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.items")
        assertTrue(theirs.none { (it["sale"] as Map<*, *>)["id"] == sale })
    }

    @Test
    fun `TC-SAL-047-03, TC-SAL-047-04, TC-SAL-048-04 a deduction lowers the balances, shows, blocks the void`() {
        val c = company()
        val sale = c.socioSale(100_000)
        val customer = c.customerOf(sale)
        val total = c.total(sale)
        val end = c.firstPeriod(sale)
        val run = c.awaitingRun(end)
        c.settle(sale, run, end, total / 5, c.saleEntry(sale))
        val left = total - total / 5
        // TC-SAL-048-02: the first pay period of a plan with a deduction cannot move
        plan(c, sale, """{"instalments":6,"firstPeriodEnd":"${end.plusMonths(1).withDayOfMonth(15)}"}""")
            .andExpect(status().isUnprocessableEntity)
        assertEquals(left, c.balanceOf(sale))
        assertEquals(left, c.balance(customer))
        assertTrue(c.drift().isEmpty(), "C-005 agrees with its sources: ${c.drift()}")
        // the list: one instalment taken
        val item =
            c
                .reader()
                .get("/api/v1/payroll-instalments", "month" to end.toString().take(7))
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.items")
                .single { (it["sale"] as Map<*, *>)["id"] == sale }
        assertEquals(total / 5, item["deducted"].long())
        assertEquals(4, item["instalmentsLeft"])
        // the aging at today (C-005) and the statement
        val aging =
            c
                .reader()
                .get(RECEIVABLES, "asOf" to c.today().toString(), "customerId" to customer.toString())
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.items")
                .sumOf { it["total"].long() }
        assertEquals(left, aging)
        val statement =
            c
                .reader()
                .get("/api/v1/customers/$customer/account-statement", "from" to c.today().toString(), "to" to c.today().toString())
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.movements")
        val deduction = statement.single { it["kind"] == "PAYROLL_DEDUCTION" }
        assertEquals(total / 5, deduction["credit"].long())
        assertTrue((deduction["number"] as String).startsWith("NOM-"))
        // E18: not voided while the deduction stands
        c
            .void(sale)
            .andExpect(status().isConflict)
            .andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers
                    .jsonPath("$.code")
                    .value("SAL_SALE_HAS_PAYROLL_DEDUCTION"),
            )
        // the run's void releases it
        c.owner(
            *off,
            "UPDATE payroll_run SET status = 'ANULADA', void_reason = 'Prueba', voided_at = now(), voided_by = '${UUID.randomUUID()}' " +
                "WHERE id = '$run'",
            *on,
            "UPDATE sale_payroll_deduction SET released_at = now(), released_by = '${UUID.randomUUID()}' WHERE payroll_run_id = '$run'",
        )
        assertEquals(total, c.balanceOf(sale))
        assertEquals(total, c.balance(customer))
        assertTrue(c.drift().isEmpty(), "${c.drift()}")
        val after =
            c
                .reader()
                .get("/api/v1/customers/$customer/account-statement", "from" to c.today().toString(), "to" to c.today().toString())
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.movements")
        assertEquals(total / 5, after.single { it["kind"] == "PAYROLL_DEDUCTION_RELEASE" }["charge"].long())
    }

    @Test
    fun `TC-SAL-047-03 the credit limit is read on the balance less the deductions`() {
        val c = company()
        val limited = c.customer(associate = true, limit = 150_000)
        c.owner("UPDATE customer SET employee_code = 'T-${limited.toString().take(8)}', version = version + 1 WHERE id = '$limited'")
        val first = c.issued(c.body(listOf(c.line(c.service, 1000, 100_000)), customer = limited))
        val again = { c.issue(c.body(listOf(c.line(c.service, 1000, 100_000)), customer = limited)) }
        again().expectError(422, "SAL_CREDIT_LIMIT_EXCEEDED")
        val end = c.firstPeriod(first)
        c.settle(first, c.awaitingRun(end), end, 60_000, c.saleEntry(first))
        again().andExpect(status().isCreated)
        assertTrue(c.drift().isEmpty(), "${c.drift()}")
    }

    @Test
    fun `TC-DB-20F the database keeps the plans and the deductions`() {
        val c = company()
        val sale = c.socioSale(100_000)
        val total = c.total(sale)
        val end = c.firstPeriod(sale)
        val entry = c.saleEntry(sale)
        // the plan: 5 to 24, a pay period's end after the sale, one per sale, never deleted, never for a cash or non-associate sale
        c.refused(
            "sale_payroll_plan_instalments_ck",
            "UPDATE sale_payroll_plan SET instalments = 4, version = version + 1 WHERE sale_id = '$sale'",
        )
        c.refused("is never deleted", "DELETE FROM sale_payroll_plan WHERE sale_id = '$sale'")
        val other = c.issued(c.body(listOf(c.line(c.service, 1000, 50_000))))
        c.refused(
            "SOCIO customer",
            "INSERT INTO sale_payroll_plan (tenant_id, sale_id, instalments, first_period_end, set_by, created_by, updated_by) " +
                "VALUES ('${c.tenant}', '$other', 5, '$end', '${UUID.randomUUID()}', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        c.refused("every change raises the version by one", "UPDATE sale_payroll_plan SET instalments = 8 WHERE sale_id = '$sale'")
        c.refused(
            "a plan starts at a pay period's end after the sale's date",
            "UPDATE sale_payroll_plan SET first_period_end = '${end.withDayOfMonth(10).plusMonths(1)}', version = version + 1 " +
                "WHERE sale_id = '$sale'",
        )
        // a deduction: within the sale's balance, of a run that is closed at commit, written while its run is approved and being closed
        val run = c.awaitingRun(end)
        c.refused("a deduction needs the sale's plan", c.deductSql(other, run, end, 1))
        c.refused("only an ordinary run of the deduction's pay period", c.deductSql(sale, run, end.plusMonths(2), 1))
        c.refused("customer_balance_balance_ck", c.deductSql(sale, run, end, total + 1))
        c.refused("belongs to a closed run", c.deductSql(sale, run, end, total / 5))
        c.settle(sale, run, end, total / 5, entry)
        // the sale's hold counts the deduction among what is applied: the customer owes enough, the sale does not
        c.issued(c.body(listOf(c.line(c.service, 1000, 100_000)), customer = c.customerOf(sale)))
        val next = if (end.dayOfMonth == 15) end.withDayOfMonth(end.lengthOfMonth()) else end.plusMonths(1).withDayOfMonth(15)
        c.refused("payroll deductions apply", c.deductSql(sale, c.awaitingRun(next), next, total))
        c.refused("written while its run is approved and being closed", c.deductSql(sale, run, end, 1))
        // a deduction is only released, once, and its amount never changes
        c.refused("changes only by its release", "UPDATE sale_payroll_deduction SET amount = 1 WHERE payroll_run_id = '$run'")
        c.refused("is never deleted", "DELETE FROM sale_payroll_deduction WHERE payroll_run_id = '$run'")
        // a live deduction needs its run closed: a released one, its run annulled (the deferred row check)
        c.refused(
            "annulled",
            "UPDATE sale_payroll_deduction SET released_at = now(), released_by = '${UUID.randomUUID()}' WHERE payroll_run_id = '$run'",
        )
        // the run's agreement: its deductions against its DESCUENTO_TIENDA lines (this run has none)
        c.refused("DESCUENTO_TIENDA lines", "SELECT sale_payroll_deduction_agrees('${c.tenant}', '$run')")
        // the first period of a plan with a deduction stays
        c.refused(
            "the first period of a plan with a deduction stays",
            "UPDATE sale_payroll_plan SET first_period_end = '${end.plusMonths(1).withDayOfMonth(15)}', version = version + 1 " +
                "WHERE sale_id = '$sale'",
        )
        // the sale is not cancelled in the database with a deduction standing (sale_receipts_hold)
        c.refused(
            "has a payroll deduction",
            "INSERT INTO sale_fel_outbox (id, tenant_id, sale_id, action, next_attempt_at, created_at) VALUES ('${UUID.randomUUID()}', " +
                "'${c.tenant}', '$sale', 'CANCEL', now(), now())",
            "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$sale'",
        )
        assertTrue(c.drift().isEmpty(), "${c.drift()}")
        // an annulled run releases its deductions (its agreement), the release being the run's void's
        c.owner(
            *off,
            "UPDATE payroll_run SET status = 'ANULADA', void_reason = 'Prueba', voided_at = now(), voided_by = '${UUID.randomUUID()}' " +
                "WHERE id = '$run'",
            *on,
        )
        c.refused("releases its store deductions", "SELECT sale_payroll_deduction_agrees('${c.tenant}', '$run')")
        // released once, never twice
        val release = "released_at = now(), released_by = '${UUID.randomUUID()}'"
        c.owner("UPDATE sale_payroll_deduction SET $release WHERE payroll_run_id = '$run'")
        c.refused("changes only by its release, once", "UPDATE sale_payroll_deduction SET $release WHERE payroll_run_id = '$run'")
    }

    @Test
    fun `TC-DB-20F-P1 a deduction is written only while its run is approved and stands only on a closed run`() {
        val c = company()
        val sale = c.socioSale(100_000)
        val total = c.total(sale)
        val end = c.firstPeriod(sale)
        val entry = c.saleEntry(sale)

        fun at(n: Int): LocalDate = end.plusMonths(n.toLong()).withDayOfMonth(15)
        // The insert: refused at every status but APROBADA (the close writes the deductions before the run turns CERRADA).
        listOf("BORRADOR", "EN_REVISION", "VALIDADA", "CERRADA", "PAGADA").forEachIndexed { i, status ->
            val run = c.runAt(at(i + 1), status, c.saleEntry(c.socioSale(10_000)))
            c.refused("written while its run is approved and being closed", c.deductSql(sale, run, at(i + 1), 1))
        }
        // Accepted while APROBADA: with the close in the same transaction it commits, and it holds from then on.
        val closing = c.runAt(at(6))
        c.settle(sale, closing, at(6), total / 5, entry)
        assertEquals(1L, c.query("SELECT count(*) AS n FROM sale_payroll_deduction WHERE payroll_run_id = '$closing'").single()["n"].long())
        // At commit a live deduction needs its run CERRADA or PAGADA: an approved run left approved refuses it.
        val staying = c.runAt(at(7))
        c.refused("belongs to a closed run", c.deductSql(sale, staying, at(7), 1))
        // The paid run keeps its deductions (PAGADA is a standing status for the row check).
        val paid = c.runAt(at(8))
        c.owner(
            c.deductSql(sale, paid, at(8), 1),
            *off,
            "UPDATE payroll_run SET status = 'PAGADA', closed_by = '${UUID.randomUUID()}', closed_at = now(), " +
                "entry_id = '${c.saleEntry(c.socioSale(10_000))}' " +
                "WHERE id = '$paid'",
            *on,
        )
        // The run's agreement reads CERRADA and PAGADA as standing (it goes on to the run's DESCUENTO_TIENDA lines, which these lack),
        // and refuses a deduction on a run that is not (an approved one holds none).
        c.refused("DESCUENTO_TIENDA lines", "SELECT sale_payroll_deduction_agrees('${c.tenant}', '$closing')")
        c.refused("DESCUENTO_TIENDA lines", "SELECT sale_payroll_deduction_agrees('${c.tenant}', '$paid')")
        val third = c.runAt(at(9))
        c.refused(
            "has no store deductions",
            c.deductSql(sale, third, at(9), 1),
            "SELECT sale_payroll_deduction_agrees('${c.tenant}', '$third')",
        )
    }
}
