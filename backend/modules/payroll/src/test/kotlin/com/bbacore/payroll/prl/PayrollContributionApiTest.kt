package com.bbacore.payroll.prl

import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.payroll.prl.operator.OperatorFixtures
import com.bbacore.platform.api.tenant.TenantTransaction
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
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

/**
 * Slice 20g: the payment of a month's IGSS (with INTECAP) or IRTRA (UC-PRL-030..032, UC-PRL-042, UC-PRL-043; BR-PRL-035) and payroll's
 * reports (UC-PRL-033..035, UC-PRL-044). The database's guards and agreements are broken as the owner role. Every person here is
 * invented; the amounts are the hand-worked case of `PayrollRunApiTest` (one guard's second quincena of November 2026).
 */
class PayrollContributionApiTest : AbstractApiTest() {
    private val runs = "/api/v1/payroll/runs"
    private val periods = "/api/v1/payroll/periods"
    private val payments = "/api/v1/payroll/contribution-payments"
    private val reports = "/api/v1/payroll/reports"

    @Autowired
    private lateinit var tenantTx: TenantTransaction

    @Autowired
    private lateinit var bookItems: PayrollBookItems

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_300_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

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
        )

    private inner class Company(
        withRoles: Boolean = true,
    ) {
        val tenant: UUID = TestTenants.create()
        val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
        val hr =
            signedIn(
                tenant,
                PrlPermissions.READ,
                PrlPermissions.EMPLOYEE,
                PrlPermissions.ATTENDANCE,
                PrlPermissions.PREPARE,
                PrlPermissions.APPROVE,
                "employee.read",
                "employee.create",
                "customer.read",
            )
        val validator = signedIn(tenant, PrlPermissions.VALIDATE, PrlPermissions.READ, PrlPermissions.PREPARE, PrlPermissions.APPROVE)
        val reviewer = signedIn(tenant, PrlPermissions.REVIEW, PrlPermissions.READ)
        val approver = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val verifier = signedIn(tenant, "employee.verify", "employee.read")
        val voider = signedIn(tenant, PrlPermissions.VOID, PrlPermissions.READ)
        val payer = signedIn(tenant, PrlPermissions.PAY)
        val payerVoider = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.VOID)
        val reader = signedIn(tenant, PrlPermissions.READ)
        val nobody = signedIn(tenant, PrlPermissions.VOID)
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")
        private val project: UUID = TestDimensions.project(tenant, "001")
        private val customer: UUID = customer()
        private val service: UUID =
            UUID.randomUUID().also {
                owner(
                    "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, consumable) VALUES ('$it', '$tenant', " +
                        "'SEG-${it.toString().take(6).uppercase()}', 'Servicio de seguridad', 'SERVICIO', false, false); " +
                        "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) " +
                        "VALUES ('$tenant', '$it', 0, 4500)",
                )
            }
        val posts: List<UUID> = contract()

        init {
            LedgerSeed.openYear(tenant, 2026)
            if (withRoles) {
                roles.forEach { (role, code) ->
                    owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')")
                }
            }
        }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        fun refusedWith(sql: String): String =
            (runCatching { owner(sql) }.exceptionOrNull() as SQLException?)?.message ?: error("not refused: $sql")

        fun <T> query(
            sql: String,
            read: (java.sql.ResultSet) -> T,
        ): List<T> =
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(read(rs)) } }
                }
            }

        private fun customer(): UUID {
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.executeUpdate(
                        "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                            "VALUES ('$round', '$tenant', 'CUSTOMER', '$id', 1, now())",
                    )
                    st.executeUpdate(
                        "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                            "VALUES ('$tenant', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
                    )
                    st.executeUpdate(
                        "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                            "segment, created_by, updated_by) VALUES ('$id', '$tenant', '$CUSTOMER', 'PENDIENTE_VALIDACION', " +
                            "'$round', 'Cliente institucional demo, S.A.', '56781234', 'NIT', 'EMPRESA', 'INSTITUCIONAL', " +
                            "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
                    )
                }
            }
            return id
        }

        private fun contract(): List<UUID> {
            val contract = UUID.randomUUID()
            owner(
                "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, project_id) VALUES " +
                    "('$contract', '$tenant', '$customer', 'CT-1', 'Sede', '$project')",
            )
            return (1..2).map { number ->
                UUID.randomUUID().also {
                    owner(
                        "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, " +
                            "schedule, shift_hours, monthly_hours) VALUES ('$it', '$tenant', '$contract', $number, 'PUESTO', '$service', " +
                            "'Puesto $number', '24x24', 24000, 360000)",
                    )
                }
            }
        }

        fun file(
            code: String,
            admin: Boolean = false,
            salary: Long = 400_228,
            branchId: UUID = branch,
        ): String {
            val partner =
                hr
                    .post(
                        "/api/v1/employees",
                        """{"name":"Colaborador demo $code","cui":"${cuis++}","bankName":"Banco demo","bankAccountType":"MONETARIA",""" +
                            """"bankAccountNumber":"00$cuis"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            val scheme = if (admin) """"SALARIO_FIJO","frequency":"MENSUAL","restWeekday":7""" else """"TURNOS","frequency":"QUINCENAL""""
            val id =
                hr
                    .post(
                        "/api/v1/payroll/employees",
                        """{"employeeId":"$partner","employeeCode":"$code","scheme":$scheme,"position":"Puesto demo",""" +
                            """"hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                            """"branchId":"$branchId","costCentreId":"$costCentre","businessLineId":"$businessLine",""" +
                            """"monthlySalary":$salary}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            if (!admin) {
                val version = hr.get("/api/v1/payroll/employees/$id").read<Int>("$.version")
                hr
                    .post(
                        "/api/v1/payroll/employees/$id/post-assignments",
                        """{"contractLineId":"${posts[0]}","validFrom":"2026-10-01"}""",
                        mapOf("If-Match" to "\"$version\""),
                    ).andExpect(status().isCreated)
            }
            return id
        }

        fun open(
            kind: String,
            month: String,
        ): String = hr.post(periods, """{"kind":"$kind","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")

        private fun periodVersion(period: String): String = hr.get("$periods/$period/attendance").read<Int>("$.period.version").toString()

        fun validate(period: String): ResultActions =
            validator.post("$periods/$period/validate", null, mapOf("If-Match" to "\"${periodVersion(period)}\""))

        /** The Q2 period of November with one guard G-1's attendance, validated: the hand-worked case of UC-PRL-017. */
        fun guardPeriod(): String {
            file("G-1")
            val period = open("Q2", "2026-11")
            hr
                .post(
                    "$periods/$period/attendance",
                    """{"fileName":"asistencia.csv","fileSha256":"${"a".repeat(
                        64,
                    )}","rows":[${row("G-1", "2026-11-17", hours = 14_000)},""" +
                        """${row("G-1", "2026-11-18", status = "AUSENCIA", hours = 0)},""" +
                        """${row("G-1", "2026-11-20", post = 2, kind = "RELEVO", hours = 6_000)}]}""",
                    key(),
                ).andExpect(status().isCreated)
            validate(period).andExpect(status().isOk)
            return period
        }

        fun bank(
            ledger: String = "111020101",
            active: Boolean = true,
        ): UUID =
            query("SELECT id::text FROM bank_account WHERE tenant_id = '$tenant' AND ledger_account_id = '${chart.getValue(ledger)}'") {
                UUID.fromString(it.getString(1))
            }.firstOrNull() ?: UUID.randomUUID().also {
                owner(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, " +
                        "active, currency) VALUES ('$it', '$tenant', 'Cuenta $ledger', 'Banco', 'MONETARIA', '${++cuis}', " +
                        "'${chart.getValue(ledger)}', $active, 'GTQ')",
                )
            }

        /** BR-PRL-076: the fortnight's control is confirmed before a preparation, unless a test is about the gate. */
        var confirmControl = true

        fun prepare(
            period: String,
            frequency: String = "QUINCENAL",
        ): ResultActions {
            if (confirmControl) ControlFixtures.confirm(hr, period, frequency)
            return hr.post(runs, """{"periodId":"$period","kind":"ORDINARIA","frequency":"$frequency"}""", key())
        }

        /** The control of the run's fortnight confirmed again (a recomputation needs it, BR-PRL-076). */
        fun confirmRunControl(run: String) {
            val (period, frequency) =
                query("SELECT period_id::text, frequency FROM payroll_run WHERE id = '$run' AND status = 'BORRADOR'") {
                    it.getString(1) to it.getString(2)
                }.firstOrNull() ?: return // a run past its draft is refused by its own status, not by the control
            ControlFixtures.confirm(hr, period, frequency)
        }

        fun act(
            run: String,
            action: String,
            client: TestClient,
            body: String? = null,
        ): ResultActions {
            if (action == "recompute" && confirmControl) confirmRunControl(run)
            val lot =
                if (action == "payment/void") {
                    query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY sequence LIMIT 1") {
                        it.getString(1)
                    }.firstOrNull()?.let { "?lotId=$it" }.orEmpty()
                } else {
                    ""
                }
            val sent = body ?: OperatorFixtures.forAction(action, client, run)
            return client.post("$runs/$run/$action$lot", sent, mapOf("If-Match" to "\"${hr.get("$runs/$run").read<Int>("$.version")}\""))
        }

        /** The entry of [run]'s live lot payment. */
        fun nomEntry(run: String): String =
            query("SELECT entry_id::text FROM payroll_payment WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY created_at LIMIT 1") {
                it.getString(1)
            }.single()

        /** [run] sent, reviewed and approved by three people and its first lot paid (its entries posted). */
        fun approve(run: String) {
            approveOnly(run)
            pay(run).andExpect(status().isCreated)
        }

        /** [run] sent, reviewed and approved, its lot unpaid. */
        fun approveOnly(run: String) {
            verifyBanks()
            act(run, "submit", hr).andExpect(status().isOk)
            act(run, "review", reviewer).andExpect(status().isOk)
            act(run, "approve", approver).andExpect(status().isOk)
        }

        fun close(run: String): ResultActions = pay(run)

        fun verifyBanks() {
            query("SELECT id::text FROM employee WHERE tenant_id = '$tenant' AND NOT bank_verified ORDER BY id") { it.getString(1) }
                .forEach { employee ->
                    val version = verifier.get("/api/v1/employees/$employee").read<Int>("$.version")
                    verifier
                        .post("/api/v1/employees/$employee/verify-bank", null, mapOf("If-Match" to "\"$version\""))
                        .andExpect(status().isOk)
                }
        }

        /** The company's bank account on the default ledger account: one is reused, a second would break its unique ledger account. */
        val defaultBank: UUID
            get() =
                query("SELECT id::text FROM bank_account WHERE tenant_id = '$tenant' AND active ORDER BY created_at LIMIT 1") {
                    UUID.fromString(it.getString(1))
                }.firstOrNull() ?: bank()

        fun lotOf(run: String): String? =
            query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'POR_PAGAR' ORDER BY sequence LIMIT 1") {
                it.getString(1)
            }.firstOrNull()

        /** Pays [run]'s first lot in full by transfer from a new bank account. */
        fun pay(
            run: String,
            client: TestClient = payer,
        ): ResultActions {
            val lot = lotOf(run)
            val lotField = lot?.let { ""","lotId":"$it"""" }.orEmpty()
            return client.post(
                "$runs/$run/payment",
                """{"bankAccountId":"$defaultBank","date":"2026-12-31"$lotField,"transferReference":"TRF-${UUID.randomUUID().toString().take(
                    8,
                )}","cheques":[]}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            )
        }

        /** The Q1 of November 2026 prepared, sent and reviewed, its approval waiting. */
        fun sentQ1(): String {
            val q1 = open("Q1", "2026-11")
            hr
                .post(
                    "$periods/$q1/attendance",
                    """{"fileName":"asistencia.csv","fileSha256":"${"b".repeat(
                        64,
                    )}","rows":[${row("G-1", "2026-11-05", hours = 12_000)}]}""",
                    key(),
                ).andExpect(status().isCreated)
            validate(q1).andExpect(status().isOk)
            val second = prepare(q1).andExpect(status().isCreated).read<String>("$.id")
            verifyBanks()
            act(second, "submit", hr).andExpect(status().isOk)
            act(second, "review", reviewer).andExpect(status().isOk)
            return second
        }

        /** The Q1 of November 2026 approved, its lot to pay. */
        fun approvedQ1(): String = sentQ1().also { act(it, "approve", approver).andExpect(status().isOk) }

        /** A closed run of [guardPeriod]. */
        fun approvedRun(): String = prepare(guardPeriod()).andExpect(status().isCreated).read<String>("$.id").also { approve(it) }

        fun pay(
            kind: String,
            bank: UUID,
            month: String = "2026-11",
            date: String = "2026-12-01",
            client: TestClient = payer,
            idempotency: Map<String, String> = key(),
        ): ResultActions =
            client.post(payments, """{"kind":"$kind","month":"$month","bankAccountId":"$bank","date":"$date"}""", idempotency)

        fun voidPayment(
            id: String,
            client: TestClient,
        ): ResultActions =
            client.post(
                "$payments/$id/void",
                """{"reason":"Pago duplicado"}""",
                mapOf(
                    "If-Match" to "\"${payerVoider.get("$payments/$id").read<Int>("$.version")}\"",
                ),
            )

        /** The lines of a payment's entry: account code, debit, credit, branch. */
        fun lines(payment: String): List<List<Any?>> =
            query(
                "SELECT a.code, l.debit, l.credit, l.branch_id::text FROM journal_entry_line l JOIN account a ON a.id = l.account_id " +
                    "WHERE l.entry_id = (SELECT entry_id FROM payroll_contribution_payment WHERE id = '$payment') ORDER BY l.line_no",
            ) { listOf(it.getString(1), it.getLong(2), it.getLong(3), it.getString(4)) }
    }

    private fun row(
        code: String,
        date: String,
        post: Int = 1,
        kind: String = "TURNO",
        status: String = "PRESENTE",
        hours: Long = 12_000,
    ) = """{"employeeCode":"$code","customerCode":"$CUSTOMER","contractReference":"ct-1","postNumber":$post,"date":"$date",""" +
        """"start":"06:00","end":"06:00","hours":$hours,"kind":"$kind","status":"$status","restDay":false}"""

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun csv(response: ResultActions): List<String> =
        response
            .andExpect(status().isOk)
            .andReturn()
            .response.contentAsString
            .trimStart(Char(0xFEFF))
            .trim()
            .split("\r\n")

    // ---- UC-PRL-030 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-030-01 a month's IGSS is paid in one entry, its shares on their own accounts`() {
        val c = Company()
        val run = c.approvedRun()
        val bank = c.bank()
        val idempotency = key()
        val paid = c.pay("IGSS", bank, idempotency = idempotency).andExpect(status().isCreated)
        // The worker's 9 746, the employer's 21 530 and INTECAP's 2 018 (the hand-worked case).
        assertEquals(33_294, paid.read<Int>("$.amount"))
        assertEquals("PAGADO", paid.read<String>("$.status"))
        assertEquals("2026-11", paid.read<String>("$.month"))
        assertEquals("2026-12-20", paid.read<String>("$.dueDate"))
        assertTrue(paid.read<String>("$.number").matches(Regex("PCS-2026-\\d{6}")))
        assertEquals(
            mapOf("IGSS_LABORAL" to 9_746, "IGSS_PATRONAL" to 21_530, "INTECAP" to 2_018),
            paid.read<List<Map<String, Any>>>("$.concepts").associate { it["concept"] as String to (it["amount"] as Number).toInt() },
        )
        assertEquals(listOf(run), paid.read<List<String>>("$.runs[*].runId"))
        // The same key again answers the stored payment, once.
        c.pay("IGSS", bank, idempotency = idempotency).andExpect(status().isCreated)
        assertEquals(1L, c.query("SELECT count(*) FROM payroll_contribution_payment") { it.getLong(1) }.single())
        // The entry EG: the liabilities cancelled where they were raised, the bank credited with no dimension.
        val id = paid.read<String>("$.id")
        assertEquals(
            listOf(
                listOf("211020103", 9_746L, 0L, c.branch.toString()),
                listOf("211020104", 23_548L, 0L, c.branch.toString()),
                listOf("111020101", 0L, 33_294L, null),
            ),
            c.lines(id),
        )
        val head =
            c
                .query(
                    "SELECT e.type, e.origin, e.document_type, e.document_date::text, e.reference, e.total, " +
                        "e.status FROM journal_entry e " +
                        "JOIN payroll_contribution_payment p ON p.entry_id = e.id WHERE p.id = '$id'",
                ) {
                    listOf(
                        it.getString(1),
                        it.getString(2),
                        it.getString(3),
                        it.getString(4),
                        it.getString(5),
                        it.getLong(6),
                        it.getString(7),
                    )
                }.single()
        assertEquals(
            listOf("EG", "PAYROLL", "PAYROLL_CONTRIBUTION_PAYMENT", "2026-12-01", paid.read<String>("$.number"), 33_294L, "POSTED"),
            head,
        )
        assertTrue(c.query("SELECT has_movements FROM bank_account WHERE id = '$bank'") { it.getBoolean(1) }.single())
        assertEquals(1, auditEvents(c.tenant, "payroll_contribution.create").size)
        // The run is untouched: still paid.
        assertEquals("PAGADA", c.hr.get("$runs/$run").read<String>("$.status"))
        // The book item on the bank account shows the payment's number and the kind (UC-TRE-021).
        val ref = DocumentRef(DocumentType.PAYROLL_CONTRIBUTION_PAYMENT, UUID.fromString(id))
        val detail = tenantTx.execute(c.tenant) { bookItems.details(listOf(ref)) }.getValue(ref)
        assertEquals(paid.read<String>("$.number"), detail.bankReference)
        assertEquals("IGSS", detail.party)
    }

    @Test
    fun `TC-PRL-030-02 IRTRA apart, one live payment per kind and month, nothing due, and the refusals`() {
        val c = Company()
        c.approvedRun()
        val bank = c.bank()
        // Nothing due in a month with no run; a bad kind or month; an unknown or inactive bank account; before the period's end; no permission.
        c.pay("IGSS", bank, month = "2026-10").expectError(422, "PRL_CONTRIBUTION_NOTHING_DUE")
        c.pay("OTRO", bank).expectError(400, "VALIDATION_FAILED")
        c.pay("IGSS", bank, month = "2026-13").expectError(400, "VALIDATION_FAILED")
        c.pay("IGSS", UUID.randomUUID()).expectError(400, "VALIDATION_FAILED")
        c.pay("IGSS", c.bank("111020102", active = false)).expectError(400, "VALIDATION_FAILED")
        c.pay("IGSS", bank, date = "2026-11-29").expectError(400, "VALIDATION_FAILED")
        c.pay("IGSS", bank, client = c.reader).expectError(403, "AUTH_FORBIDDEN")
        val irtra = c.pay("IRTRA", bank).andExpect(status().isCreated)
        assertEquals(2_018, irtra.read<Int>("$.amount"))
        assertEquals(
            listOf(listOf("211020102", 2_018L, 0L, c.branch.toString()), listOf("111020101", 0L, 2_018L, null)),
            c.lines(irtra.read("$.id")),
        )
        c
            .pay(
                "IRTRA",
                bank,
            ).expectError(409, "PRL_CONTRIBUTION_EXISTS")
            .andExpect(jsonPath("$.params.payment").value(irtra.read<String>("$.number")))
        // IGSS is another kind: paid beside it.
        c.pay("IGSS", bank).andExpect(status().isCreated)
        // A role with no account refuses with its code.
        val bare = Company()
        bare.approvedRun()
        bare.owner("DELETE FROM system_account WHERE tenant_id = '${bare.tenant}' AND role = 'IGSS_EMPLOYEE_PAYABLE'")
        bare.pay("IGSS", bare.bank()).expectError(422, "PRL_SYSTEM_ACCOUNT_MISSING")
    }

    // ---- UC-PRL-031, UC-PRL-042, UC-PRL-043 -----------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-031-01 the list in its default order, its filters, and TC-PRL-043-01 what the month owes`() {
        val c = Company()
        c.approvedRun()
        val bank = c.bank()
        val due = c.reader.get("$payments/due?month=2026-11")
        assertEquals(listOf("IGSS", "IRTRA"), due.read<List<String>>("$.items[*].kind"))
        assertEquals(listOf(33_294, 2_018), due.read<List<Int>>("$.items[*].owed"))
        assertEquals(listOf(0, 0), due.read<List<Int>>("$.items[*].paid"))
        assertEquals("2026-12-20", due.read<String>("$.items[0].dueDate"))
        val igss = c.pay("IGSS", bank).andExpect(status().isCreated).read<String>("$.id")
        c.pay("IRTRA", bank).andExpect(status().isCreated)
        val after = c.payer.get("$payments/due?month=2026-11")
        assertEquals(listOf(33_294, 2_018), after.read<List<Int>>("$.items[*].paid"))
        assertEquals(listOf(0, 0), after.read<List<Int>>("$.items[*].left"))
        assertEquals(igss, after.read<String>("$.items[0].paymentId"))
        c.reader.get("$payments/due").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$payments/due?month=2026-13").expectError(400, "QUERY_PARAM_INVALID")
        c.hr.get("$payments/due?month=2026-11").andExpect(status().isOk)
        client().get("$payments/due?month=2026-11").andExpect(status().isUnauthorized)

        val list = c.reader.get(payments)
        assertEquals(listOf("IGSS", "IRTRA"), list.read<List<String>>("$.items[*].kind"), "-month, then kind")
        assertEquals(listOf("IRTRA"), c.reader.get("$payments?kind=IRTRA").read<List<String>>("$.items[*].kind"))
        assertEquals(
            2,
            c.reader
                .get("$payments?month=2026-11&status=PAGADO")
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            c.reader
                .get("$payments?month=2026-10")
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(listOf("IRTRA", "IGSS"), c.reader.get("$payments?sort=-kind").read<List<String>>("$.items[*].kind"))
        c.reader.get("$payments?sort=amount").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get("$payments?kind=OTRO").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$payments?month=junio").expectError(400, "QUERY_PARAM_INVALID")
        c.hr.get(payments).andExpect(status().isOk)
        c.nobody.get(payments).expectError(403, "AUTH_FORBIDDEN")
        // TC-PRL-042-01: one payment whole, with its ETag.
        val one = c.reader.get("$payments/$igss").andExpect(status().isOk)
        assertEquals(33_294, one.read<Int>("$.amount"))
        assertEquals("Cuenta 111020101", one.read<String>("$.bankAccountName"))
        c.reader.get("$payments/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get("$payments/no-es-uuid").expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-PRL-032 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-032-01 a payment is voided by another person, its entry reversed, and the month paid again`() {
        val c = Company()
        c.approvedRun()
        val bank = c.bank()
        val paid = c.pay("IGSS", bank, client = c.payerVoider).andExpect(status().isCreated)
        val id = paid.read<String>("$.id")
        // Not by its recorder (BR-APR-007), not by one who cannot void, not with a stale version.
        c.voidPayment(id, c.payerVoider).expectError(422, "JRN_VOID_BY_AUTHOR")
        c.voidPayment(id, c.payer).expectError(403, "AUTH_FORBIDDEN")
        c.voider.post("$payments/$id/void", """{"reason":"x"}""", mapOf("If-Match" to "\"99\"")).expectError(412, "VERSION_CONFLICT")
        c.voider.post("$payments/$id/void", """{"reason":" "}""", mapOf("If-Match" to "\"1\"")).expectError(400, "VALIDATION_FAILED")
        val voided = c.voidPayment(id, c.voider).andExpect(status().isOk)
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertEquals("Pago duplicado", voided.read<String>("$.voidReason"))
        assertEquals(emptyList<Any>(), voided.read<List<Any>>("$.concepts"))
        assertEquals(
            "VOIDED",
            c
                .query("SELECT e.status FROM journal_entry e JOIN payroll_contribution_payment p ON p.entry_id = e.id") {
                    it.getString(1)
                }.single(),
        )
        assertEquals(1, auditEvents(c.tenant, "payroll_contribution.void").size)
        c.voidPayment(id, c.voider).expectError(409, "PRL_CONTRIBUTION_STATUS_INVALID")
        // The month is paid again: a new number, the old one kept.
        val again = c.pay("IGSS", bank).andExpect(status().isCreated)
        assertTrue(again.read<String>("$.number") != paid.read<String>("$.number"))
        assertEquals(2L, c.query("SELECT count(*) FROM payroll_contribution_payment") { it.getLong(1) }.single())
        // The due read counts only the live one.
        assertEquals(33_294, c.reader.get("$payments/due?month=2026-11").read<Int>("$.items[0].paid"))
    }

    @Test
    fun `TC-PRL-032-02 a run of a paid month is neither voided nor, in the database, changed`() {
        val c = Company()
        val run = c.approvedRun()
        val bank = c.bank()
        val paid = c.pay("IGSS", bank).andExpect(status().isCreated)
        // The run's lot payment, which its void waits for, is held by the month's payment.
        c
            .act(run, "payment/void", c.voider, """{"reason":"Error"}""")
            .expectError(409, "PRL_RUN_CONTRIBUTIONS_PAID")
            .andExpect(jsonPath("$.params.payment").value(paid.read<String>("$.number")))
        val lot = c.query("SELECT id::text FROM payroll_lot WHERE run_id = '$run'") { it.getString(1) }.single()
        assertTrue(
            c
                .refusedWith("UPDATE payroll_lot SET status = 'POR_PAGAR', bank_account_id = NULL, version = version + 1 WHERE id = '$lot'")
                .contains("its month's contributions are paid"),
        )
        // Voided, the payment lets the run go.
        c.voidPayment(paid.read("$.id"), c.voider).andExpect(status().isOk)
        c.act(run, "payment/void", c.voider, """{"reason":"Error"}""").andExpect(status().isOk)
        c.act(run, "void", c.voider, """{"reason":"Error"}""").andExpect(status().isOk)
        // A month with no approved run left owes nothing.
        c.pay("IGSS", bank).expectError(422, "PRL_CONTRIBUTION_NOTHING_DUE")
    }

    @Test
    fun `TC-PRL-032-05 a run not yet paid carried nothing, so its void is not held by a paid month`() {
        val c = Company()
        c.approvedRun()
        val bank = c.bank()
        val second = c.approvedQ1()
        // The month waits for the second run's lot (TC-PRL-030-04); its void frees it.
        c.act(second, "void", c.voider, """{"reason":"Error"}""").andExpect(status().isOk)
        assertEquals("ANULADA", c.query("SELECT status FROM payroll_run WHERE id = '$second'") { it.getString(1) }.single())
        c.pay("IGSS", bank).andExpect(status().isCreated)
        assertEquals(1L, c.query("SELECT count(*) FROM payroll_contribution_payment WHERE status = 'PAGADO'") { it.getLong(1) }.single())
    }

    @Test
    fun `TC-PRL-030-04 a run of the month with a lot to pay refuses the contribution payment, which the lot's payment frees`() {
        val c = Company()
        c.approvedRun()
        val bank = c.bank()
        val second = c.approvedQ1()
        c
            .pay("IGSS", bank)
            .expectError(409, "PRL_CONTRIBUTION_RUNS_PENDING")
            .andExpect(
                jsonPath(
                    "$.params.runs[0]",
                ).value(c.query("SELECT number FROM payroll_run WHERE id = '$second'") { it.getString(1) }.single()),
            )
        c.pay(second).andExpect(status().isCreated)
        c.pay("IGSS", bank).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-032-03 a second run of a paid month is not approved, and an IRTRA payment holds as the kind it pays`() {
        val c = Company()
        c.approvedRun()
        val bank = c.bank()
        // The month is paid for IRTRA alone: a second run with IRTRA lines is held at its approval, whatever else it holds.
        val paid = c.pay("IRTRA", bank).andExpect(status().isCreated)
        val second = c.sentQ1()
        c
            .act(second, "approve", c.approver)
            .expectError(409, "PRL_RUN_CONTRIBUTIONS_PAID")
            .andExpect(jsonPath("$.params.kind").value("IRTRA"))
        // The payment voided, the run is approved, and the month owes more than the payment paid: nothing live to pay again below it.
        c.voidPayment(paid.read("$.id"), c.voider).andExpect(status().isOk)
        c.act(second, "approve", c.approver).andExpect(status().isOk)
        c.pay(second).andExpect(status().isCreated)
        assertTrue(c.reader.get("$payments/due?month=2026-11").read<Int>("$.items[1].owed") > 2_018)
        c.pay("IRTRA", bank).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-030-03 the database keeps every guard of the payment, for every writer`() {
        val c = Company()
        val run = c.approvedRun()
        val bank = c.bank()
        val planEntry = c.nomEntry(run)

        fun insert(
            amount: Long = 33_294,
            month: String = "2026-11-01",
            date: String = "2026-12-01",
            bankId: UUID = bank,
            status: String = "PAGADO",
            version: Int = 1,
            kind: String = "IGSS",
            number: String = "PCS-2026-900001",
        ) = "INSERT INTO payroll_contribution_payment (id, tenant_id, number, kind, period_month, bank_account_id, payment_date, amount, " +
            "status, entry_id, version, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$number', '$kind', '$month', " +
            "'$bankId', '$date', $amount, '$status', '$planEntry', $version, '${UUID.randomUUID()}')"
        assertTrue(c.refusedWith(insert(amount = 33_293)).contains("the amount is what the month's closed runs owe of the kind"))
        assertTrue(c.refusedWith(insert(month = "2026-10-01")).contains("the amount is what the month's closed runs owe of the kind"))
        assertTrue(c.refusedWith(insert(kind = "IRTRA")).contains("the amount is what the month's closed runs owe of the kind"))
        assertTrue(c.refusedWith(insert(date = "2026-11-29")).contains("on or after the last period end"))
        assertTrue(c.refusedWith(insert(bankId = c.bank("111020102", active = false))).contains("an active bank account"))
        assertTrue(c.refusedWith(insert(status = "ANULADO")).contains("inserted PAGADO at version 1"))
        assertTrue(c.refusedWith(insert(version = 2)).contains("inserted PAGADO at version 1"))
        assertTrue(c.refusedWith(insert(month = "2026-11-02")).isNotEmpty())
        assertTrue(c.refusedWith(insert(number = "PCS-2025-900001")).isNotEmpty())
        // A payment whose entry is another document's (the run's own PL) never commits.
        assertTrue(c.refusedWith(insert()).contains("its entry must be its own EG"))

        // Pay it for real, then break what is left.
        val paid = c.pay("IGSS", bank, client = c.payerVoider).andExpect(status().isCreated)
        val payment = paid.read<String>("$.id")
        val recorder =
            c
                .query(
                    "SELECT created_by::text FROM payroll_contribution_payment WHERE id = '$payment'",
                ) { it.getString(1) }
                .single()
        val entry = c.query("SELECT entry_id::text FROM payroll_contribution_payment WHERE id = '$payment'") { it.getString(1) }.single()
        assertTrue(
            c
                .refusedWith(
                    insert(number = "PCS-2026-900002", status = "PAGADO").replace(planEntry, entry),
                ).contains("payroll_contribution_live_uq"),
        )
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_contribution_payment SET amount = 1, version = version + 1 WHERE id = '$payment'",
                ).contains("never change"),
        )
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_contribution_payment SET kind = 'IRTRA', version = version + 1 WHERE id = '$payment'",
                ).contains("never change"),
        )
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_contribution_payment SET updated_by = updated_by WHERE id = '$payment'",
                ).contains("version goes up by one"),
        )
        assertTrue(
            c
                .refusedWith("UPDATE payroll_contribution_payment SET status = 'PAGADO', version = version + 1 WHERE id = '$payment'")
                .contains("its only change is the void"),
        )
        val voidSet = "status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', version = version + 1"
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_contribution_payment SET status = 'ANULADO', void_reason = 'x', voided_at " +
                        "= now(), voided_by = '$recorder', " +
                        "version = version + 1 WHERE id = '$payment'",
                ).contains("whoever recorded a payment cannot void it"),
        )
        // Voided alone, the payment would leave its entry posted.
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_contribution_payment SET $voidSet WHERE id = '$payment'",
                ).contains("its entry must be its own EG"),
        )
        assertTrue(c.refusedWith("DELETE FROM payroll_contribution_payment WHERE id = '$payment'").isNotEmpty())
        assertTrue(c.refusedWith("TRUNCATE payroll_contribution_payment").isNotEmpty())
        // Its entry cannot be voided alone (BR-JRN-014).
        assertTrue(c.refusedWith("UPDATE journal_entry SET status = 'VOIDED', version = version + 1 WHERE id = '$entry'").isNotEmpty())

        // The agreement, clause by clause, with the payment's guard out of the way for the one statement.
        fun tampered(sql: String) =
            c.refusedWith(
                "ALTER TABLE payroll_contribution_payment DISABLE TRIGGER payroll_contribution_guard_tg; $sql; " +
                    "SET CONSTRAINTS payroll_contribution_check_tg IMMEDIATE; " +
                    "ALTER TABLE payroll_contribution_payment ENABLE TRIGGER payroll_contribution_guard_tg",
            )
        assertTrue(
            tampered(
                "UPDATE payroll_contribution_payment SET amount = amount + 1 WHERE id = '$payment'",
            ).contains("its entry must be its own EG"),
        )
        assertTrue(
            tampered("UPDATE payroll_contribution_payment SET payment_date = payment_date + 1 WHERE id = '$payment'")
                .contains("its entry must be its own EG"),
        )
        assertTrue(
            tampered("UPDATE payroll_contribution_payment SET bank_account_id = '${c.bank("111020102")}' WHERE id = '$payment'")
                .contains("one credit on the bank account's ledger account"),
        )

        // The shares: an amount of a concept changed (the line guard out of the way) leaves the entry's accounts off the shares.
        fun linesTampered(set: String) =
            tampered(
                "ALTER TABLE payroll_run_line DISABLE TRIGGER payroll_run_line_guard_tg; " +
                    "UPDATE payroll_run_line SET $set; " +
                    "ALTER TABLE payroll_run_line ENABLE TRIGGER payroll_run_line_guard_tg; " +
                    "UPDATE payroll_contribution_payment SET updated_by = updated_by WHERE id = '$payment'",
            )
        assertTrue(
            linesTampered("amount = amount + 1 WHERE run_id = '$run' AND concept = 'INTECAP'")
                .contains("each account's debits are one share of the month"),
        )
        val branch2 = TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "02"), "0201")
        assertTrue(
            linesTampered("branch_id = '$branch2' WHERE run_id = '$run' AND concept = 'IGSS_LABORAL'")
                .contains("each account's debits are one share of the month"),
        )
        assertTrue(
            linesTampered("amount = amount * 2 WHERE run_id = '$run' AND concept IN ('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP')")
                .contains("each account's debits are one share of the month"),
        )

        // The entry's own side, each clause with the payment's check forced at once: the two shares put on one account (one account per
        // share), a debit carrying a project, a debit with another branch (the signature of the account's dimensions), the bank's credit
        // given a dimension, and a stray line.
        fun entryTampered(set: String) =
            tampered(
                "ALTER TABLE journal_entry_line DISABLE TRIGGER journal_entry_line_append_only_tg; " +
                    "UPDATE journal_entry_line SET $set; " +
                    "ALTER TABLE journal_entry_line ENABLE TRIGGER journal_entry_line_append_only_tg; " +
                    "UPDATE payroll_contribution_payment SET updated_by = updated_by WHERE id = '$payment'",
            )
        val worker = c.chart.getValue("211020103")
        val third = c.chart.getValue("211020104")
        val project = c.query("SELECT id::text FROM project WHERE tenant_id = '${c.tenant}'") { it.getString(1) }.first()
        assertTrue(
            entryTampered("account_id = '$worker' WHERE entry_id = '$entry' AND account_id = '$third'")
                .contains("one account for each share of the month"),
        )
        assertTrue(
            entryTampered("project_id = '$project' WHERE entry_id = '$entry' AND account_id = '$worker'")
                .contains("one credit on the bank account's ledger account"),
        )
        assertTrue(
            entryTampered("branch_id = '$branch2' WHERE entry_id = '$entry' AND account_id = '$worker'")
                .contains("each account's debits are one share of the month"),
        )
        assertTrue(
            entryTampered("branch_id = '${c.branch}' WHERE entry_id = '$entry' AND debit = 0")
                .contains("one credit on the bank account's ledger account"),
        )
        // The journal's side alone: the entry voided with its payment standing, or naming a payment that does not exist.
        run {
            c
                .refusedWith(
                    "ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg; " +
                        "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = id, " +
                        "version = version + 1 WHERE id = '$entry'; " +
                        "SET CONSTRAINTS ALL IMMEDIATE; ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg",
                ).let { assertTrue(it.contains("its entry must be its own EG"), it) }
        }
        run {
            c
                .refusedWith(
                    "ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg; " +
                        "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = id, " +
                        "document_id = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$entry'; " +
                        "SET CONSTRAINTS ALL IMMEDIATE; ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg",
                ).let { assertTrue(it.contains("an entry of a contribution payment is that payment"), it) }
        }
        // Nothing of it stuck.
        assertEquals("PAGADO", c.payer.get("$payments/$payment").read<String>("$.status"))
        assertEquals("PAGADA", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    // ---- UC-PRL-033..035, UC-PRL-044 ---------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-033-01 the salary book of a year, its CSV, and a voided run left out`() {
        val c = Company()
        val run = c.approvedRun()
        val book = c.reader.get("$reports/salary-book?year=2026").andExpect(status().isOk)
        assertEquals(1, book.read<List<Any>>("$.employees").size)
        assertEquals("G-1", book.read<String>("$.employees[0].employeeCode"))
        assertEquals("Puesto demo", book.read<String>("$.employees[0].position"))
        assertEquals(1, book.read<List<Any>>("$.employees[0].rows").size)
        assertEquals(200_114, book.read<Int>("$.employees[0].rows[0].figures.salary"))
        assertEquals(-13_341, book.read<Int>("$.employees[0].rows[0].figures.absence"))
        assertEquals(10_006, book.read<Int>("$.employees[0].rows[0].figures.relief"))
        assertEquals(5_003, book.read<Int>("$.employees[0].rows[0].figures.overtime"))
        assertEquals(214_282, book.read<Int>("$.totals.gross"))
        assertEquals(9_746, book.read<Int>("$.totals.igss"))
        assertEquals(204_536, book.read<Int>("$.totals.net"))
        assertEquals(
            0,
            c.reader
                .get("$reports/salary-book?year=2025")
                .read<List<Any>>("$.employees")
                .size,
        )
        val file = csv(c.reader.getWith("$reports/salary-book?year=2026", mapOf("Accept" to "text/csv")))
        assertEquals("\"Libro de salarios 2026\"", file[0])
        assertEquals(4, file.size, "title, header, one row, the total")
        assertTrue(file[2].startsWith("\"G-1\",\"Colaborador demo G-1\""), file[2])
        assertTrue(file[3].startsWith("\"Total\""), file[3])
        assertEquals(1, auditEvents(c.tenant, "report.export").size)
        c.reader.get("$reports/salary-book").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/salary-book?year=1999").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/salary-book?year=2026&x=1").expectError(400, "QUERY_PARAM_INVALID")
        c.payer.get("$reports/salary-book?year=2026").expectError(403, "AUTH_FORBIDDEN")
        // A voided run is left out.
        c.act(run, "payment/void", c.voider, """{"reason":"Error"}""").andExpect(status().isOk)
        c.act(run, "void", c.voider, """{"reason":"Error"}""").andExpect(status().isOk)
        assertEquals(
            0,
            c.reader
                .get("$reports/salary-book?year=2026")
                .read<List<Any>>("$.employees")
                .size,
        )
    }

    @Test
    fun `TC-PRL-034-01 the month's IGSS payroll equals the run's contributions, its CSV`() {
        val c = Company()
        c.approvedRun()
        val igss = c.reader.get("$reports/igss?month=2026-11").andExpect(status().isOk)
        assertEquals(1, igss.read<List<Any>>("$.rows").size)
        assertEquals(201_782, igss.read<Int>("$.rows[0].base"))
        assertEquals(9_746, igss.read<Int>("$.rows[0].worker"))
        assertEquals(21_530, igss.read<Int>("$.rows[0].employer"))
        assertEquals(2_018, igss.read<Int>("$.rows[0].intecap"))
        assertEquals(2_018, igss.read<Int>("$.rows[0].irtra"))
        assertEquals(igss.read<Int>("$.rows[0].worker"), igss.read<Int>("$.totals.worker"))
        assertEquals(
            0,
            c.reader
                .get("$reports/igss?month=2026-10")
                .read<List<Any>>("$.rows")
                .size,
        )
        val file = csv(c.reader.getWith("$reports/igss?month=2026-11", mapOf("Accept" to "text/csv")))
        assertEquals("\"Planilla de IGSS 2026-11\"", file[0])
        // T-PRL P4: the employer's number row follows the title (empty while unset).
        assertTrue(file[1].startsWith("\"N"), file[1])
        assertEquals(5, file.size)
        c.reader.get("$reports/igss?month=2026-13").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/igss").expectError(400, "QUERY_PARAM_INVALID")
        c.payer.get("$reports/igss?month=2026-11").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PRL-034-03 the employer's number`() {
        val c = Company()
        val other = Company()
        c.approvedRun()
        val settings = signedIn(c.tenant, PrlPermissions.READ, PrlPermissions.SETTINGS)
        settings
            .put(
                "/api/v1/payroll/settings",
                """{"hourDivisor":240,"defaultFrequency":"QUINCENAL","employerIgssNumber":"1234567"}""",
                "\"${settings.get("/api/v1/payroll/settings").read<Int>("$.version")}\"",
            ).andExpect(status().isOk)
        assertEquals("1234567", c.reader.get("$reports/igss?month=2026-11").read<String>("$.employerIgssNumber"))
        val file = csv(c.reader.getWith("$reports/igss?month=2026-11", mapOf("Accept" to "text/csv")))
        assertTrue(file[1].contains("1234567"), file[1])
        other.reader
            .get("$reports/igss?month=2026-11")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.employerIgssNumber").doesNotExist())
    }

    @Test
    fun `TC-PRL-033-02 the yearly page of one employee`() {
        val c = Company()
        c.approvedRun()
        val file = c.query("SELECT id::text FROM payroll_employee WHERE tenant_id = '${c.tenant}'") { it.getString(1) }.single()
        val book = c.reader.get("$reports/salary-book?year=2026&employeeId=$file").andExpect(status().isOk)
        assertEquals(1, book.read<List<Any>>("$.employees").size)
        assertEquals(12, book.read<List<Any>>("$.employees[0].months").size)
        assertEquals((1..12).toList(), book.read<List<Int>>("$.employees[0].months[*].month"))
        // The November fortnight: salary 200 114 less an absence of 13 341 plus the relief 10 006; overtime 5 003; the incentive bonus 12 500.
        val november = "$.employees[0].months[10]"
        assertEquals(196_779, book.read<Int>("$november.ordinary"))
        assertEquals(5_003, book.read<Int>("$november.overtime"))
        assertEquals(12_500, book.read<Int>("$november.incentive"))
        assertEquals(214_282, book.read<Int>("$november.totalIncome"))
        assertEquals(9_746, book.read<Int>("$november.igss"))
        assertEquals(204_536, book.read<Int>("$november.net"))
        assertEquals(204_536, book.read<Int>("$november.balance"))
        assertEquals(0, book.read<Int>("$.employees[0].months[0].net"))
        assertEquals(204_536, book.read<Int>("$.employees[0].yearTotals.net"))
        assertEquals(0, book.read<Int>("$.employees[0].yearTotals.month"))
        assertEquals("G-1", book.read<String>("$.employees[0].identity.code"))
        assertTrue(book.read<String>("$.employees[0].identity.dpi").isNotBlank(), "the DPI of the partner, for the one file asked")
        book.andExpect(jsonPath("$.employer.igssNumber").doesNotExist())
    }

    @Test
    fun `TC-PRL-033-03 the page without employeeId, a bad id, another tenant`() {
        val c = Company()
        val other = Company()
        c.approvedRun()
        val alien = other.guardPeriod().let { other.query("SELECT id::text FROM payroll_employee") { r -> r.getString(1) }.single() }
        c.reader
            .get("$reports/salary-book?year=2026")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.employees[0].identity.dpi").doesNotExist())
        c.reader.get("$reports/salary-book?year=2026&employeeId=abc").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/salary-book?year=2026&employeeId=$alien").expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- T-PRL P4: UC-PRL-064..066 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-064-01 the month's provisions per employee, grouped, and a voided run left out`() {
        val c = Company()
        val run = c.approvedRun()
        val report = c.reader.get("$reports/provisions?month=2026-11").andExpect(status().isOk)
        assertEquals("2026-11", report.read<String>("$.month"))
        assertEquals(listOf("G-1"), report.read<List<String>>("$.rows[*].employee.code"))
        // The run's exact fractions (UC-PRL-017): 16 398, 16 398, 8 408 and 19 548.
        assertEquals(16_398, report.read<Int>("$.rows[0].aguinaldo"))
        assertEquals(16_398, report.read<Int>("$.rows[0].bono14"))
        assertEquals(8_408, report.read<Int>("$.rows[0].vacation"))
        assertEquals(19_548, report.read<Int>("$.rows[0].severance"))
        assertEquals(60_752, report.read<Int>("$.rows[0].total"))
        assertEquals("0101", report.read<String>("$.rows[0].branch.code"))
        assertEquals(60_752, report.read<Int>("$.totals.total"))
        report.andExpect(jsonPath("$.groups").doesNotExist())
        val grouped = c.reader.get("$reports/provisions?month=2026-11&groupBy=BRANCH").andExpect(status().isOk)
        assertEquals(listOf("0101"), grouped.read<List<String>>("$.groups[*].code"))
        assertEquals(60_752, grouped.read<Int>("$.groups[0].total"))
        assertEquals(
            0,
            c.reader
                .get("$reports/provisions?month=2026-10")
                .read<List<Any>>("$.rows")
                .size,
        )
        c.act(run, "payment/void", c.voider, """{"reason":"Error"}""").andExpect(status().isOk)
        c.act(run, "void", c.voider, """{"reason":"Error"}""").andExpect(status().isOk)
        assertEquals(
            0,
            c.reader
                .get("$reports/provisions?month=2026-11")
                .read<List<Any>>("$.rows")
                .size,
        )
    }

    @Test
    fun `TC-PRL-064-02 a benefit run's shortfall is left out`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        // With no opening the aguinaldo run books its whole payment as a shortfall line, a PROVISION_AGUINALDO of its own.
        val run =
            c.hr
                .post(runs, """{"periodId":"$period","kind":"AGUINALDO","frequency":"MENSUAL"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        assertTrue(
            c
                .query(
                    "SELECT count(*) FROM payroll_run_line WHERE run_id = '$run' AND concept = 'PROVISION_AGUINALDO'",
                ) { it.getLong(1) }
                .single() >
                0,
            "the run has its shortfall line",
        )
        c.approve(run)
        val report = c.reader.get("$reports/provisions?month=2026-11").andExpect(status().isOk)
        assertEquals(0, report.read<List<Any>>("$.rows").size, "the shortfall is in no figure")
        assertEquals(0, report.read<Int>("$.totals.total"))
        assertEquals(file, c.query("SELECT id::text FROM payroll_employee") { it.getString(1) }.single())
    }

    @Test
    fun `TC-PRL-064-03 the provisions grouped by branch and narrowed by employee and business line`() {
        val c = Company()
        val second = TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "02"), "0201")
        val files = listOf(c.file("P-1", admin = true), c.file("P-2", admin = true), c.file("P-3", admin = true, branchId = second))
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.approve(c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id"))
        val all = c.reader.get("$reports/provisions?month=2026-11&groupBy=BRANCH").andExpect(status().isOk)
        assertEquals(3, all.read<List<Any>>("$.rows").size)
        assertEquals(listOf("0101", "0201"), all.read<List<String>>("$.groups[*].code"))
        assertEquals(all.read<Int>("$.totals.total"), all.read<List<Int>>("$.groups[*].total").sum(), "the groups sum to the totals")
        assertEquals(2 * all.read<Int>("$.rows[0].total"), all.read<Int>("$.groups[0].total"))
        val one = c.reader.get("$reports/provisions?month=2026-11&employeeId=${files[2]}").andExpect(status().isOk)
        assertEquals(listOf("P-3"), one.read<List<String>>("$.rows[*].employee.code"))
        assertEquals(
            listOf("P-3"),
            c.reader.get("$reports/provisions?month=2026-11&branchId=$second").read<List<String>>("$.rows[*].employee.code"),
        )
        assertEquals(
            3,
            c.reader
                .get("$reports/provisions?month=2026-11&businessLineId=${c.businessLine}")
                .read<List<Any>>("$.rows")
                .size,
        )
        assertEquals(
            0,
            c.reader
                .get("$reports/provisions?month=2026-11&businessLineId=${UUID.randomUUID()}")
                .read<List<Any>>("$.rows")
                .size,
        )
    }

    @Test
    fun `TC-PRL-065-01 every employee's balances at a date, its CSV and its refusals`() {
        val c = Company()
        c.approvedRun()
        val report = c.reader.get("$reports/benefits?date=2026-11-30").andExpect(status().isOk)
        assertEquals("2026-11-30", report.read<String>("$.date"))
        assertEquals(listOf("G-1"), report.read<List<String>>("$.items[*].employee.code"))
        assertEquals("ACTIVO", report.read<String>("$.items[0].status"))
        // With no opening and nothing paid, the balance is what the run provisioned.
        assertEquals(16_398, report.read<Int>("$.items[0].aguinaldo"))
        assertEquals(16_398, report.read<Int>("$.items[0].bono14"))
        assertEquals(19_548, report.read<Int>("$.items[0].severance"))
        assertEquals(report.read<Int>("$.items[0].aguinaldo"), report.read<Int>("$.totals.aguinaldo"))
        assertEquals(
            0,
            c.reader
                .get("$reports/benefits?date=2026-11-30&status=BAJA")
                .read<List<Any>>("$.items")
                .size,
        )
        c.reader
            .get("$reports/benefits")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(1))
        val file = csv(c.reader.getWith("$reports/benefits?date=2026-11-30", mapOf("Accept" to "text/csv")))
        assertEquals(4, file.size, "title, header, one row, the total")
        c.reader.get("$reports/benefits?status=OTRO").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/benefits?date=2026-13-01").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/benefits?size=201").expectError(400, "PAGE_SIZE_INVALID")
        c.reader.get("$reports/benefits?sort=bogus").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get("$reports/benefits?sort=-aguinaldo").andExpect(status().isOk)
        c.payer.get("$reports/benefits").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PRL-065-02 the balances agree with the provision accounts of the ledger`() {
        val c = Company()
        c.approvedRun()
        val totals = c.reader.get("$reports/benefits?date=2026-11-30").andExpect(status().isOk)
        val reported = listOf("aguinaldo", "bono14", "vacation", "severance").sumOf { totals.read<Int>("$.totals.$it").toLong() }
        // No opening and nothing paid: the four columns are what the run credited to the four provision accounts.
        val ledger =
            c
                .query(
                    "SELECT coalesce(sum(l.credit - l.debit), 0) FROM journal_entry_line l JOIN account a ON a.id = l.account_id " +
                        "WHERE a.code IN ('231010201', '231010202', '231010203', '231010204')",
                ) { it.getLong(1) }
                .single()
        assertEquals(60_752L, reported)
        assertEquals(ledger, reported)
    }

    @Test
    fun `TC-PRL-066-01 the log holds payroll's events only, newest first, with the tie broken by id`() {
        val c = Company()
        c.approvedRun()
        // A journal entry's and a customer's events are in the company's log too, but not in payroll's.
        c.owner(
            "INSERT INTO audit_event (tenant_id, actor_type, action, entity_type) VALUES " +
                "('${c.tenant}', 'SYSTEM', 'journal.post', 'journal_entry'), ('${c.tenant}', 'SYSTEM', 'customer.update', 'customer')",
        )
        c.events(8, "payroll_run.demo")
        val all = c.reader.get("$reports/events?size=200").andExpect(status().isOk)
        val types = all.read<List<String>>("$.items[*].entityType")
        assertTrue(types.isNotEmpty())
        assertTrue(types.all { it in PayrollEventLog.ENTITY_TYPES }, "payroll's entity types only: $types")
        assertTrue(all.read<List<String>>("$.items[?(@.action == 'journal.post' || @.action == 'customer.update')].action").isEmpty())
        all.andExpect(jsonPath("$.items[0].before").doesNotExist()).andExpect(jsonPath("$.items[0].after").doesNotExist())
        // Newest first; events at the same instant come with the larger id first (the log's order, as the audit log's).
        val times = all.read<List<String>>("$.items[*].occurredAt").map { Instant.parse(it) }
        assertEquals(times.sortedDescending(), times)
        val ids = all.read<List<String>>("$.items[*].id")
        val ties =
            ids
                .zip(times)
                .groupBy({ it.second }, { it.first })
                .values
                .filter { it.size > 1 }
        assertTrue(ties.isNotEmpty(), "the demo events share instants")
        ties.forEach { assertEquals(it.sortedDescending(), it) }
        c.reader.get("$reports/events?sort=occurredAt").andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-066-02 the log is narrowed by type, entity, action, actor, dates and severity`() {
        val c = Company()
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        val run = UUID.randomUUID()
        val change = UUID.randomUUID()

        fun event(
            at: String,
            actor: UUID,
            action: String,
            type: String,
            entity: UUID,
            severity: String = "INFO",
        ) = "('${c.tenant}', timestamptz '$at', 'USER', '$actor', '$action', '$type', '$entity', '$severity')"
        c.owner(
            "INSERT INTO audit_event (tenant_id, occurred_at, actor_type, actor_id, action, entity_type, entity_id, severity) VALUES " +
                listOf(
                    event("2026-10-01 10:00:00+00", first, "payroll_run.close", "payroll_run", run),
                    event("2026-10-15 10:00:00+00", second, "payroll_run.void", "payroll_run", run, "WARNING"),
                    event("2026-11-20 10:00:00+00", first, "payroll_pay_change.approve", "payroll_pay_change", change),
                ).joinToString(),
        )

        fun actions(query: String) =
            c.reader
                .get("$reports/events?$query")
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].action")
        assertEquals(listOf("payroll_run.void", "payroll_run.close"), actions("entityType=payroll_run"))
        assertEquals(listOf("payroll_run.void", "payroll_run.close"), actions("entityType=payroll_run&entityId=$run"))
        assertEquals(emptyList<String>(), actions("entityType=payroll_run&entityId=$change"))
        assertEquals(
            listOf("payroll_pay_change.approve", "payroll_run.void", "payroll_run.close"),
            actions("entityType=payroll_run&entityType=payroll_pay_change"),
        )
        assertEquals(listOf("payroll_run.void"), actions("actorId=$second"))
        assertEquals(listOf("payroll_run.close", "payroll_pay_change.approve"), actions("actorId=$first").reversed())
        assertEquals(listOf("payroll_run.close"), actions("action=payroll_run.close"))
        assertEquals(listOf("payroll_run.void"), actions("dateFrom=2026-10-10&dateTo=2026-10-31"))
        assertEquals(listOf("payroll_run.void"), actions("severity=WARNING"))
    }

    /** Three monthly files on a branch and the run of November that provisions them: the first two hold the same salary, the third more. */
    private fun Company.monthOfThree(prefix: String): List<String> {
        val files =
            listOf(file("$prefix-1", admin = true), file("$prefix-2", admin = true), file("$prefix-3", admin = true, salary = 600_000))
        val period = open("MES", "2026-11")
        validate(period).andExpect(status().isOk)
        approve(prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id"))
        return files
    }

    private fun ResultActions.permission(): ResultActions = andExpect(jsonPath("$.params.permission").value("payroll.read"))

    @Test
    fun `TC-PRL-064-04 the provisions as a CSV, one row for each employee`() {
        val c = Company()
        c.monthOfThree("P")
        val file = csv(c.reader.getWith("$reports/provisions?month=2026-11", mapOf("Accept" to "text/csv")))
        assertEquals(6, file.size, "title, header, three employees, the total")
        assertTrue(file[0].contains("2026-11"), file[0])
        assertEquals(listOf("\"P-1\"", "\"P-2\"", "\"P-3\""), file.subList(2, 5).map { it.substringBefore(",") })
        assertTrue(file[5].startsWith("\"Total\""), file[5])
        val events = auditEvents(c.tenant, "report.export")
        assertEquals(1, events.size)
        assertTrue(events.single().after!!.contains("payroll-provisions"), events.single().after)
    }

    @Test
    fun `TC-PRL-064-05 the tie broken by id, the refusals, no permission and none of another tenant's`() {
        val c = Company()
        val other = Company()
        val files = c.monthOfThree("P")
        other.monthOfThree("Z")
        // P-1 and P-2 hold the same salary, so their totals tie; the file's id breaks it, ascending, in either direction.
        val byTotal = c.reader.get("$reports/provisions?month=2026-11&sort=total").andExpect(status().isOk)
        val ascending = byTotal.read<List<Int>>("$.rows[*].total")
        assertEquals(ascending.sorted(), ascending)
        assertEquals(ascending[0], ascending[1], "the first two tie")
        val tied = byTotal.read<List<String>>("$.rows[0:2].employee.id")
        assertEquals(tied.sorted(), tied)
        assertEquals(files[2], byTotal.read<String>("$.rows[2].employee.id"))
        val descending = c.reader.get("$reports/provisions?month=2026-11&sort=-total").andExpect(status().isOk)
        assertEquals(files[2], descending.read<String>("$.rows[0].employee.id"))
        val tiedBack = descending.read<List<String>>("$.rows[1:3].employee.id")
        assertEquals(tiedBack.sorted(), tiedBack)
        // Only this company's files, whichever sort.
        assertEquals(setOf("P-1", "P-2", "P-3"), byTotal.read<List<String>>("$.rows[*].employee.code").toSet())
        assertEquals(
            setOf("Z-1", "Z-2", "Z-3"),
            other.reader
                .get("$reports/provisions?month=2026-11")
                .read<List<String>>("$.rows[*].employee.code")
                .toSet(),
        )
        c.reader
            .get("$reports/provisions")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("month"))
        c.reader
            .get(
                "$reports/provisions?month=2027-13",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("month"))
        c.reader.get("$reports/provisions?month=2026-11&sort=foo").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get("$reports/provisions?month=2026-11&groupBy=PROJECT").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/provisions?month=2026-11&employeeId=abc").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/provisions?month=2026-11&page=2").expectError(400, "QUERY_PARAM_INVALID")
        c.payer
            .get("$reports/provisions?month=2026-11")
            .expectError(403, "AUTH_FORBIDDEN")
            .permission()
    }

    /** One guard with a run on the first branch (so his balances are above 0), three monthly files on a second one, the last of them ended. */
    private fun Company.balances(): Triple<List<String>, UUID, String> {
        approvedRun()
        val second = TestDimensions.branch(tenant, TestDimensions.region(tenant, "02"), "0201")
        val files = listOf("B-1", "B-2", "B-3").map { file(it, admin = true, branchId = second) }
        TerminationFixtures.terminate(tenant, files[2], "2026-10-31")
        val guard = query("SELECT id::text FROM payroll_employee WHERE employee_code = 'G-1'") { it.getString(1) }.single()
        return Triple(files, second, guard)
    }

    @Test
    fun `TC-PRL-065-03 the balances narrowed by status and branch, ordered with the tie broken by id, in pages`() {
        val c = Company()
        val (files, second, guard) = c.balances()
        val ended = c.reader.get("$reports/benefits?status=BAJA").andExpect(status().isOk)
        assertEquals(listOf(files[2]), ended.read<List<String>>("$.items[*].employee.id"))
        assertEquals(listOf("B-3"), ended.read<List<String>>("$.items[*].employee.code"))
        val onSecond = c.reader.get("$reports/benefits?branchId=$second").andExpect(status().isOk)
        assertEquals(files.toSet(), onSecond.read<List<String>>("$.items[*].employee.id").toSet())
        c.reader.get("$reports/benefits?branchId=$second&status=ACTIVO").andExpect(jsonPath("$.items.length()").value(2))
        // By vacation, descending: the guard holds a provision, the others tie at 0 and the file's id breaks it.
        val pages =
            (1..2).map { number ->
                c.reader.get("$reports/benefits?sort=-vacation&size=2&page=$number").andExpect(status().isOk)
            }
        pages[0].andExpect(jsonPath("$.page.hasNext").value(true))
        pages[1].andExpect(jsonPath("$.page.hasNext").value(false))
        val ids = pages.flatMap { it.read<List<String>>("$.items[*].employee.id") }
        assertEquals(4, ids.size)
        assertEquals(4, ids.toSet().size, "no row repeated between the pages")
        assertEquals(guard, ids[0])
        assertEquals(files.sortedBy { UUID.fromString(it) }, ids.drop(1))
        assertEquals(ids, c.reader.get("$reports/benefits?sort=-vacation&size=200").read<List<String>>("$.items[*].employee.id"))
    }

    @Test
    fun `TC-PRL-065-04 the balances as a CSV hold every row, not a page`() {
        val c = Company()
        val (files, _, _) = c.balances()
        val file = csv(c.reader.getWith("$reports/benefits?size=2&page=2", mapOf("Accept" to "text/csv")))
        assertEquals(7, file.size, "title, header, the guard and the three files, the total")
        assertEquals(
            setOf("G-1", "B-1", "B-2", "B-3"),
            file.subList(2, 6).map { it.substringBefore(",").trim('"') }.toSet(),
        )
        assertTrue(file[6].startsWith("\"Total\""), file[6])
        assertEquals(1, auditEvents(c.tenant, "report.export").size)
        assertEquals(3, files.size)
    }

    @Test
    fun `TC-PRL-065-05 the balances refuse a bad date, sort and size, and no permission, and list none of another tenant's`() {
        val c = Company()
        val other = Company()
        c.balances()
        other.file("Z-1", admin = true)
        c.reader
            .get(
                "$reports/benefits?date=2027-02-30",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("date"))
        c.reader.get("$reports/benefits?sort=foo").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get("$reports/benefits?size=500").expectError(400, "PAGE_SIZE_INVALID")
        c.payer
            .get("$reports/benefits")
            .expectError(403, "AUTH_FORBIDDEN")
            .permission()
        val codes = c.reader.get("$reports/benefits?size=200").read<List<String>>("$.items[*].employee.code")
        assertEquals(setOf("G-1", "B-1", "B-2", "B-3"), codes.toSet())
        assertEquals(listOf("Z-1"), other.reader.get("$reports/benefits").read<List<String>>("$.items[*].employee.code"))
    }

    private fun Company.events(
        count: Int,
        action: String,
    ) = owner(
        "INSERT INTO audit_event (tenant_id, occurred_at, actor_type, action, entity_type) SELECT '$tenant', " +
            "timestamptz '2026-11-01 10:00:00+00' + (g / 4) * interval '1 minute', 'SYSTEM', '$action', 'payroll_run' " +
            "FROM generate_series(1, $count) g",
    )

    @Test
    fun `TC-PRL-066-03 the log is read by cursor, no event repeated or skipped`() {
        val c = Company()
        c.events(120, "payroll_run.demo")
        val query = "$reports/events?entityType=payroll_run&action=payroll_run.demo"
        val everything =
            c.reader
                .get("$query&size=200")
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(120, everything.size)
        val seen = mutableListOf<String>()
        val sizes = mutableListOf<Int>()
        var cursor: String? = null
        var firstCursor: String? = null
        repeat(3) { number ->
            val page = c.reader.get("$query&size=50${cursor?.let { "&cursor=$it" }.orEmpty()}").andExpect(status().isOk)
            seen += page.read<List<String>>("$.items[*].id")
            sizes += page.read<List<Any>>("$.items").size
            if (number < 2) {
                page.andExpect(jsonPath("$.page.hasNext").value(true))
                cursor = page.read<String>("$.page.nextCursor")
                if (number == 0) firstCursor = cursor
            } else {
                page.andExpect(jsonPath("$.page.hasNext").value(false))
            }
        }
        assertEquals(listOf(50, 50, 20), sizes)
        assertEquals(everything, seen, "the three pages are the whole log in order, with no event repeated or skipped")
        assertEquals(120, seen.toSet().size)
        // A cursor issued for the newest-first order is not the oldest-first one's.
        c.reader.get("$query&size=50&sort=occurredAt&cursor=$firstCursor").expectError(400, "CURSOR_INVALID")
        c.reader.get("$query&size=50&sort=-occurredAt&cursor=$firstCursor").andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-066-04 the log refuses what it does not take, and no permission, and lists none of another tenant's`() {
        val c = Company()
        val other = Company()
        other.events(5, "payroll_run.other")
        c.events(1, "payroll_run.mine")
        c.reader
            .get("$reports/events?entityId=${UUID.randomUUID()}")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("entityId"))
        c.reader
            .get("$reports/events?entityType=journal_entry")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("entityType"))
        c.reader
            .get("$reports/events?dateFrom=2026-01-01&dateTo=2027-02-05")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("dateTo"))
        c.reader.get("$reports/events?sort=action").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get("$reports/events?size=500").expectError(400, "PAGE_SIZE_INVALID")
        c.reader.get("$reports/events?size=0").expectError(400, "PAGE_SIZE_INVALID")
        c.reader.get("$reports/events?entityType=payroll_run&entityId=abc").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/events?severity=FATAL").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/events?cursor=garbage").expectError(400, "CURSOR_INVALID")
        // A holder of the audit log's own permission alone does not read payroll's log.
        signedIn(c.tenant, "audit.read").get("$reports/events").expectError(403, "AUTH_FORBIDDEN").permission()
        val mine = c.reader.get("$reports/events?size=200").andExpect(status().isOk)
        assertEquals(listOf("payroll_run.mine"), mine.read<List<String>>("$.items[?(@.action == 'payroll_run.mine')].action"))
        assertEquals(emptyList<String>(), mine.read<List<String>>("$.items[?(@.action == 'payroll_run.other')].action"))
    }

    @Test
    fun `TC-PRL-035-01 the ISR withheld in a month equals the run's, and TC-PRL-044-01 the employee's certificate`() {
        val c = Company()
        val file = c.file("A-1", admin = true, salary = 3_000_000)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated)
        val runId = run.read<String>("$.id")
        val isr = run.read<List<Int>>("$.employees[0].lines[?(@.concept == 'ISR')].amount").sum()
        assertTrue(isr > 0, "a salary of 30 000 withholds ISR")
        c.approve(runId)
        val month = c.reader.get("$reports/isr?month=2026-11").andExpect(status().isOk)
        assertEquals("ISR_ASALARIADOS", month.read<String>("$.taxType"))
        assertEquals(isr, month.read<Int>("$.total"))
        assertEquals(listOf("A-1"), month.read<List<String>>("$.rows[*].employeeCode"))
        assertEquals(0, c.reader.get("$reports/isr?month=2026-10").read<Int>("$.total"))
        val rows = csv(c.reader.getWith("$reports/isr?month=2026-11", mapOf("Accept" to "text/csv")))
        assertEquals("\"ISR de asalariados 2026-11\"", rows[0])
        assertTrue(rows.last().startsWith("\"Total\""))
        // The certificate: the year's withholdings add up to the month's.
        val certificate = c.reader.get("$reports/isr-certificate?employeeId=$file&year=2026").andExpect(status().isOk)
        assertEquals("A-1", certificate.read<String>("$.employeeCode"))
        assertEquals(listOf("2026-11"), certificate.read<List<String>>("$.months[*].month"))
        assertEquals(isr, certificate.read<Int>("$.totals.isr"))
        assertEquals(3_000_000, certificate.read<Int>("$.totals.earnings"))
        assertEquals(0, c.reader.get("$reports/isr-certificate?employeeId=$file&year=2025").read<Int>("$.totals.isr"))
        c.reader.get("$reports/isr-certificate?employeeId=${UUID.randomUUID()}&year=2026").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get("$reports/isr-certificate?year=2026").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/isr-certificate?employeeId=$file").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$reports/isr-certificate?employeeId=nope&year=2026").expectError(400, "QUERY_PARAM_INVALID")
        c.payer.get("$reports/isr-certificate?employeeId=$file&year=2026").expectError(403, "AUTH_FORBIDDEN")
    }

    private companion object {
        const val CUSTOMER = "CLI-2026-000001"
    }
}
