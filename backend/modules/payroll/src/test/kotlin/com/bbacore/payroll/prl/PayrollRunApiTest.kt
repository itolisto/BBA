package com.bbacore.payroll.prl

import com.bbacore.payroll.api.HeldCasesToDecide
import com.bbacore.payroll.api.PayrollLotsToPay
import com.bbacore.payroll.prl.hr.PersonnelMovements
import com.bbacore.payroll.prl.operator.OperatorFixtures
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-017..025 (BR-PRL-024..032): a validated period's run prepared, listed, seen, recomputed, sent, approved or rejected,
 * discarded and voided, by three different people, with its entry PL. The database's guards are broken as the owner role. Every
 * person here is invented; the amounts are worked by hand from the provisional legal parameters (the migration's load).
 */
class PayrollRunApiTest : AbstractApiTest() {
    private val runs = "/api/v1/payroll/runs"
    private val periods = "/api/v1/payroll/periods"
    private val batches = "/api/v1/payroll/batches"

    @Autowired
    private lateinit var tenantTx: TenantTransaction

    @Autowired
    private lateinit var lotsToPay: PayrollLotsToPay

    @Autowired
    private lateinit var casesToDecide: HeldCasesToDecide

    private fun Company.userOf(
        column: String,
        run: String,
        table: String = "payroll_run",
    ): UUID = UUID.fromString(query("SELECT $column::text FROM $table WHERE id = '$run'") { it.getString(1) }.single())

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_100_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    /** The roles a run posts to, on accounts of the official chart (the IRTRA payable stands in with another liability). */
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
            // T-PRL P2 (D-1): the advance's role, on the chart's "Gastos por aplicar" (the demo names its own 112040113).
            "PAYROLL_ADVANCES" to "112040102",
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
                PrlPermissions.REVIEW,
                PrlPermissions.APPROVE,
                "employee.read",
                "employee.create",
                "customer.read",
            )
        val validator =
            signedIn(
                tenant,
                PrlPermissions.VALIDATE,
                PrlPermissions.READ,
                PrlPermissions.PREPARE,
                PrlPermissions.REVIEW,
                PrlPermissions.APPROVE,
            )
        val reviewer = signedIn(tenant, PrlPermissions.REVIEW, PrlPermissions.READ)
        val approver = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val manager = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val voider = signedIn(tenant, PrlPermissions.VOID, PrlPermissions.READ)
        val payer = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.READ)
        val payerVoider = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.VOID, PrlPermissions.READ)
        val decider = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val verifier = signedIn(tenant, "employee.verify", "employee.read")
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

        fun refused(sql: String): String? = (runCatching { owner(sql) }.exceptionOrNull() as SQLException?)?.sqlState

        fun refusedWith(sql: String): String? =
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

        /** A labour file: a guard (`TURNOS`, `QUINCENAL`) on post 1 from 2026-10-01, or an administrator (`SALARIO_FIJO`, `MENSUAL`). */
        fun file(
            code: String,
            admin: Boolean = false,
            salary: Long = 400_228,
            method: String? = null,
            hire: String = "2026-02-01",
            frequency: String = "MENSUAL",
            allowed: Boolean = true,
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
            val scheme =
                if (admin) """"SALARIO_FIJO","frequency":"$frequency","restWeekday":7""" else """"TURNOS","frequency":"QUINCENAL""""
            val id =
                hr
                    .post(
                        "/api/v1/payroll/employees",
                        """{"employeeId":"$partner","employeeCode":"$code","scheme":$scheme,"position":"Puesto demo",""" +
                            """"hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                            """"branchId":"$branch","costCentreId":"$costCentre","businessLineId":"$businessLine",""" +
                            """"overtimeAllowed":$allowed,"productivityAllowed":$allowed,""" +
                            """"monthlySalary":$salary${method?.let { ""","paymentMethod":"$it"""" }.orEmpty()}}""",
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

        fun import(
            period: String,
            vararg rows: String,
        ): ResultActions =
            hr.post(
                "$periods/$period/attendance",
                """{"fileName":"asistencia.csv","fileSha256":"${"a".repeat(64)}","rows":[${rows.joinToString(",")}]}""",
                key(),
            )

        fun periodVersion(period: String): String = hr.get("$periods/$period/attendance").read<Int>("$.period.version").toString()

        fun validate(period: String): ResultActions =
            validator.post("$periods/$period/validate", null, mapOf("If-Match" to "\"${periodVersion(period)}\""))

        fun reopen(period: String): ResultActions =
            validator.post(
                "$periods/$period/reopen",
                """{"reason":"Corrección"}""",
                mapOf("If-Match" to "\"${periodVersion(period)}\""),
            )

        /** The Q2 period of November with one guard G-1's attendance, validated: the hand-worked case of UC-PRL-017. */
        fun guardPeriod(): String {
            file("G-1")
            val period = open("Q2", "2026-11")
            import(
                period,
                row("G-1", "2026-11-17", hours = 14_000),
                row("G-1", "2026-11-18", status = "AUSENCIA", hours = 0),
                row("G-1", "2026-11-20", post = 2, kind = "RELEVO", hours = 6_000),
            ).andExpect(status().isCreated)
            validate(period).andExpect(status().isOk)
            return period
        }

        /** A bank account on [ledger]'s account of the chart (the payment's source). */
        fun bank(
            ledger: String = "111020101",
            active: Boolean = true,
            currency: String = "GTQ",
        ): UUID {
            // One bank account per ledger account: the default one is reused.
            if (active && currency == "GTQ") {
                query("SELECT id::text FROM bank_account WHERE tenant_id = '$tenant' AND ledger_account_id = '${chart.getValue(ledger)}'") {
                    it.getString(1)
                }.firstOrNull()?.let { return UUID.fromString(it) }
            }
            return UUID.randomUUID().also {
                owner(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, " +
                        "active, currency) VALUES ('$it', '$tenant', 'Cuenta $ledger', 'Banco', 'MONETARIA', '${++cuis}', " +
                        "'${chart.getValue(ledger)}', $active, '$currency')",
                )
            }
        }

        /** Every employee's bank details verified by someone other than whoever set them. */
        fun verifyBanks() {
            query(
                "SELECT id::text FROM employee WHERE tenant_id = '$tenant' AND NOT bank_verified ORDER BY id",
            ) { it.getString(1) }.forEach { employee ->
                val version = verifier.get("/api/v1/employees/$employee").read<Int>("$.version")
                verifier
                    .post("/api/v1/employees/$employee/verify-bank", null, mapOf("If-Match" to "\"$version\""))
                    .andExpect(status().isOk)
            }
        }

        /** [run] sent, reviewed and approved by three people (APROBADA, its first lot POR_PAGAR; the bank details verified first). */
        fun approve(run: String) {
            verifyBanks()
            act(run, "submit", hr).andExpect(status().isOk)
            act(run, "review", reviewer).andExpect(status().isOk)
            act(run, "approve", approver).andExpect(status().isOk)
        }

        /** [run] approved, its payment lot waiting (the flow has no close since V338:Q5). */
        fun approved(run: String): ResultActions {
            approve(run)
            return hr.get("$runs/$run").andExpect(status().isOk)
        }

        /** [run] approved and its first lot paid by [payer] from a new bank account (PAGADA, its entries posted). */
        fun close(run: String): ResultActions {
            approve(run)
            payLot(run)
            return hr.get("$runs/$run").andExpect(status().isOk)
        }

        /** The bank account the helpers pay from (one per company: a ledger account holds one bank account). */
        val defaultBank: UUID by lazy { bank() }

        /** The query naming [run]'s first paid lot (empty when none is paid). */
        fun lotQ(run: String): String =
            query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY sequence LIMIT 1") {
                it.getString(1)
            }.firstOrNull()?.let { "?lotId=$it" }.orEmpty()

        /** The id of [run]'s first paid lot. */
        fun paidLot(run: String): String =
            query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY sequence LIMIT 1") {
                it.getString(1)
            }.single()

        /** The NOM entry of [run]'s live lot payment. */
        fun nomEntry(run: String): String =
            query("SELECT entry_id::text FROM payroll_payment WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY created_at LIMIT 1") {
                it.getString(1)
            }.single()

        /** Pays [run]'s first lot in full: a transfer for the transfer recipients and a cheque for each cheque recipient. */
        fun payLot(
            run: String,
            bank: UUID = defaultBank,
            date: String = "2026-12-31",
        ) {
            val lot = checkNotNull(lotOf(run))
            val cheques =
                query(
                    "SELECT payroll_employee_id::text FROM payroll_lot_line WHERE lot_id = '$lot' AND method = 'CHEQUE' AND net > 0 " +
                        "ORDER BY payroll_employee_id",
                ) { it.getString(1) }.map { id -> id to "${++cuis}" }
            val transfers =
                query(
                    "SELECT count(*) FROM payroll_lot_line WHERE lot_id = '$lot' AND method = 'TRANSFERENCIA' AND net > 0",
                ) { it.getLong(1) }
                    .single()
            val reference = if (transfers > 0) "TRF-${++cuis}" else null
            val answer = pay(run, bank, lot = lot, date = date, cheques = cheques, reference = reference)
            check(
                answer.andReturn().response.status == 201,
            ) { "payment of $lot refused: ${answer.andReturn().response.contentAsString.take(400)}" }
        }

        /** The id of [run]'s first lot still to pay (null when it has none). */
        fun lotOf(run: String): String? =
            query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'POR_PAGAR' ORDER BY sequence LIMIT 1") {
                it.getString(1)
            }.firstOrNull()

        /** An approved run of [guardPeriod]. */
        fun closedRun(): String {
            val run = prepare(guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
            approved(run)
            return run
        }

        /** Pays [run]: the transfer's [reference] and one (labour file, number) cheque for each employee paid by cheque. */
        fun pay(
            run: String,
            bank: UUID,
            client: TestClient = payer,
            date: String = "2026-12-01",
            idempotency: Map<String, String> = key(),
            reference: String? = "TRF-001",
            cheques: List<Pair<String, String>> = emptyList(),
            lot: String? = lotOf(run),
        ): ResultActions {
            val ref = reference?.let { ""","transferReference":"$it"""" }.orEmpty()
            val list = cheques.joinToString(",") { """{"employeeId":"${it.first}","number":"${it.second}"}""" }
            val lotField = lot?.let { ""","lotId":"$it"""" }.orEmpty()
            return client.post(
                "$runs/$run/payment",
                """{"bankAccountId":"$bank","date":"$date"$lotField$ref,"cheques":[$list]}""",
                idempotency,
            )
        }

        /** Four guards in the November fortnight, one shift each: G-2 and G-3 paid by cheque, G-1 and G-4 by transfer. */
        fun mixedRun(
            methods: Map<String, String> = mapOf("G-2" to "CHEQUE", "G-3" to "CHEQUE"),
            approve: Boolean = true,
        ): String {
            val codes = listOf("G-1", "G-2", "G-3", "G-4")
            codes.forEach { file(it, method = methods[it]) }
            val period = open("Q2", "2026-11")
            import(
                period,
                row("G-1", "2026-11-17", hours = 14_000),
                row("G-2", "2026-11-18", hours = 12_000),
                row("G-3", "2026-11-19", hours = 10_000),
                row("G-4", "2026-11-20", hours = 9_000),
            ).andExpect(status().isCreated)
            validate(period).andExpect(status().isOk)
            val run = prepare(period).andExpect(status().isCreated).read<String>("$.id")
            if (approve) approved(run)
            return run
        }

        /** The labour file of [code]. */
        fun staffFile(code: String): String =
            query(
                "SELECT id::text FROM payroll_employee WHERE tenant_id = '$tenant' AND employee_code = '$code'",
            ) { it.getString(1) }.single()

        /** The run's employees by code: the labour file's id and the net. */
        fun staff(run: String): Map<String, Pair<String, Long>> {
            val body =
                hr
                    .get("$runs/$run")
                    .andReturn()
                    .response.contentAsString
            val codes = JsonPath.read<List<String>>(body, "$.employees[*].employeeCode")
            val files = JsonPath.read<List<String>>(body, "$.employees[*].fileId")
            val nets = JsonPath.read<List<Number>>(body, "$.employees[*].net")
            return codes.indices.associate { codes[it] to (files[it] to nets[it].toLong()) }
        }

        /** The SQL of a direct insert of a payment of [run], dated [date], of [amount] (the run's net by default), on [entry]. */
        fun insertPayment(
            run: String,
            bank: UUID,
            date: String,
            amount: Int? = null,
            entry: String? = null,
        ): String {
            val net = amount ?: query("SELECT net FROM payroll_run WHERE id = '$run'") { it.getInt(1) }.single()
            val entryId =
                entry ?: query("SELECT id::text FROM journal_entry WHERE tenant_id = '$tenant' LIMIT 1") { it.getString(1) }.firstOrNull()
                    ?: UUID.randomUUID().toString()
            return "INSERT INTO payroll_payment (id, tenant_id, run_id, bank_account_id, payment_date, amount, transfer_amount, " +
                "transfer_reference, status, entry_id, created_by) " +
                "VALUES ('${UUID.randomUUID()}', '$tenant', '$run', '$bank', '$date', $net, $net, 'REF-0001', 'PAGADO', '$entryId', " +
                "'${UUID.randomUUID()}')"
        }

        /** BR-PRL-076: the fortnight's control is confirmed before a preparation, unless a test is about the gate. */
        var confirmControl = true

        /** Who declares and who confirms the control before a preparation, when not human resources (they become makers, BR-PRL-053). */
        var declarant: TestClient? = null
        var confirmer: TestClient? = null

        fun prepare(
            period: String,
            frequency: String = "QUINCENAL",
            client: TestClient = hr,
        ): ResultActions {
            if (confirmControl) ControlFixtures.confirm(declarant ?: hr, period, frequency, confirmer ?: declarant ?: hr)
            return client.post(runs, """{"periodId":"$period","kind":"ORDINARIA","frequency":"$frequency"}""", key())
        }

        fun version(run: String): Map<String, String> = mapOf("If-Match" to "\"${hr.get("$runs/$run").read<Int>("$.version")}\"")

        fun act(
            run: String,
            action: String,
            client: TestClient,
            body: String? = null,
        ): ResultActions {
            // The submission takes the verified bank details of every transfer recipient (BR-SUP-023): verified here unless asked not to.
            if (action == "submit" && verifyOnSubmit) verifyBanks()
            if (action == "recompute" && confirmControl) confirmRunControl(run)
            val path = if (action == "payment/void") "$action${lotQ(run)}" else action
            return client.post("$runs/$run/$path", body ?: OperatorFixtures.forAction(action, client, run), version(run))
        }

        /** False in a test that submits with bank details unverified. */
        var verifyOnSubmit = true

        /** The control of the run's fortnight confirmed again (a recomputation needs it, BR-PRL-076). */
        fun confirmRunControl(run: String) {
            val (period, frequency) =
                query("SELECT period_id::text, frequency FROM payroll_run WHERE id = '$run' AND status = 'BORRADOR'") {
                    it.getString(1) to it.getString(2)
                }.firstOrNull() ?: return // a run past its draft is refused by its own status, not by the control
            ControlFixtures.confirm(hr, period, frequency)
        }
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
    ): ResultActions {
        try {
            return andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))
        } catch (e: AssertionError) {
            throw AssertionError("${e.message} -- body: ${andReturn().response.contentAsString.take(300)}", e)
        }
    }

    /** An employee's concept amounts in a run's body. */
    private fun ResultActions.concepts(code: String): Map<String, Long> {
        val body = andReturn().response.contentAsString
        val lines = JsonPath.read<List<Map<String, Any>>>(body, "$.employees[?(@.employeeCode == '$code')].lines[*]")
        return lines.groupBy { it["concept"] as String }.mapValues { (_, rows) -> rows.sumOf { (it["amount"] as Number).toLong() } }
    }

    @Test
    fun `TC-PRL-017-01 a guard's run, as the hand-worked case`() {
        val c = Company()
        val period = c.guardPeriod()
        val created = c.prepare(period).andExpect(status().isCreated)
        assertTrue(created.read<String>("$.number").matches(Regex("NOM-2026-\\d{6}")))
        assertEquals("BORRADOR", created.read<String>("$.status"))
        // Salary 400 228 a month: 200 114 a quincena; one absence at a thirtieth (13 340.93 -> 13 341); 2 hours past the 12 at 150 %
        // of 400 228 / 240 (5 002.85 -> 5 003) and a relief of 6 hours at the ordinary rate (10 005.7 -> 10 006); the bonus of a half month.
        val concepts = created.concepts("G-1")
        assertEquals(200_114, concepts["SALARIO"])
        assertEquals(-13_341, concepts["AUSENCIA"])
        assertEquals(10_006, concepts["RELEVO_ORDINARIO"])
        assertEquals(5_003, concepts["HORAS_EXTRA"])
        assertEquals(12_500, concepts["BONIFICACION"])
        // The base 201 782 at each rate, rounded half up once per concept.
        assertEquals(9_746, concepts["IGSS_LABORAL"])
        assertEquals(21_530, concepts["IGSS_PATRONAL"])
        assertEquals(2_018, concepts["INTECAP"])
        assertEquals(2_018, concepts["IRTRA"])
        // BR-PRL-029 (T-PRL P2): the exact fractions. The ordinary pay 196 779 (salary, absence, relief) over 12 for aguinaldo and Bono 14;
        // the wage 201 782 (with the overtime) over 24 for vacation; severance (6 x 201 782 + 196 779) over 72.
        assertEquals(16_398, concepts["PROVISION_AGUINALDO"])
        assertEquals(16_398, concepts["PROVISION_BONO14"])
        assertEquals(19_548, concepts["PROVISION_SEVERANCE"])
        assertEquals(8_408, concepts["PROVISION_VACATION"])
        // The second quincena of the month projects the year's ISR: below the single deduction, none.
        assertEquals(null, concepts["ISR"])
        assertEquals(214_282, created.read<Int>("$.gross"))
        assertEquals(9_746, created.read<Int>("$.deductions"))
        assertEquals(204_536, created.read<Int>("$.net"))
        assertEquals(25_566, created.read<Int>("$.employerCost"))
        assertEquals(60_752, created.read<Int>("$.provisions"))
        assertEquals(1, created.read<Int>("$.employeeCount"))
        // The legal parameters are provisional until the reviewer signs them (BR-PRL-038).
        assertTrue(created.read<List<String>>("$.pendingKeys").containsAll(listOf("IGSS_LABORAL_BP", "RECARGO_EXTRA_BP")))
        assertEquals(1, auditEvents(c.tenant, "payroll_run.create").size)
        // TC-PRL-019-01: the entry's preview balances, by role, and carries the guard's project.
        val preview = created.read<List<Map<String, Any?>>>("$.entryPreview")
        assertEquals(preview.sumOf { (it["debit"] as Number).toLong() }, preview.sumOf { (it["credit"] as Number).toLong() })
        assertEquals(214_282 + 25_566 + 60_752L, preview.sumOf { (it["debit"] as Number).toLong() })
        assertTrue(preview.filter { it["role"] == "PAYROLL_SALARIES" }.all { it["projectId"] != null })
        assertTrue(preview.filter { it["role"] == "SALARIES_PAYABLE" }.all { it["projectId"] == null })
        assertTrue(preview.all { it["accountId"] != null })
    }

    @Test
    fun `TC-PRL-017-01 an administrator's monthly run`() {
        val c = Company()
        c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val created = c.prepare(period, "MENSUAL").andExpect(status().isCreated)
        val concepts = created.concepts("A-1")
        assertEquals(400_228, concepts["SALARIO"])
        assertEquals(25_000, concepts["BONIFICACION"])
        assertEquals(19_331, concepts["IGSS_LABORAL"])
        assertEquals(42_704, concepts["IGSS_PATRONAL"])
        assertEquals(4_002, concepts["INTECAP"])
        assertEquals(33_352, concepts["PROVISION_BONO14"])
        assertEquals(38_911, concepts["PROVISION_SEVERANCE"])
        assertEquals(16_676, concepts["PROVISION_VACATION"])
        assertEquals(425_228, created.read<Int>("$.gross"))
        assertEquals(405_897, created.read<Int>("$.net"))
        assertEquals(50_708, created.read<Int>("$.employerCost"))
        assertEquals(122_291, created.read<Int>("$.provisions"))
    }

    @Test
    fun `TC-PRL-017-02 refused when the period is open, a run lives, the validator prepares, a parameter is missing`() {
        val c = Company()
        c.file("G-1")
        val open = c.open("Q2", "2026-11")
        c.prepare(open).expectError(409, "PRL_NOVELTIES_NOT_VALIDATED").andExpect(jsonPath("$.params.status").value("ABIERTO"))
        c.validate(open).andExpect(status().isOk)
        // The validator prepares neither (E5).
        c.prepare(open, client = c.validator).expectError(403, "PRL_PREPARER_IS_VALIDATOR")
        val first = c.prepare(open).andExpect(status().isCreated).read<String>("$.id")
        c.prepare(open).expectError(409, "PRL_RUN_EXISTS").andExpect(jsonPath("$.params.run").value(first))
        // A frequency that is not the period's, an unknown period, a kind not built yet, an adjustment on an ordinary run.
        c.prepare(open, "MENSUAL").expectError(400, "VALIDATION_FAILED")
        c.hr
            .post(runs, """{"periodId":"${UUID.randomUUID()}","kind":"ORDINARIA","frequency":"QUINCENAL"}""", key())
            .expectError(400, "VALIDATION_FAILED")
        c.hr
            .post(runs, """{"periodId":"$open","kind":"AGUINALDO","frequency":"QUINCENAL","adjustments":[]}""", key())
            .expectError(400, "VALIDATION_FAILED")
        c.hr
            .post(runs, """{"periodId":"$open","kind":"BONO14","frequency":"QUINCENAL","aguinaldoPart":"FULL"}""", key())
            .expectError(400, "VALIDATION_FAILED")
        c.hr
            .post(runs, """{"periodId":"$open","kind":"ORDINARIA","frequency":"QUINCENAL","adjustments":[]}""", key())
            .expectError(400, "VALIDATION_FAILED")
        // A month of 2027 has no ISR parameters in force.
        c.file("A-1", admin = true)
        val next = c.open("MES", "2027-01")
        c.validate(next).andExpect(status().isOk)
        c
            .prepare(next, "MENSUAL")
            .expectError(422, "PRL_LEGAL_PARAMETER_MISSING")
            .andExpect(jsonPath("$.params.key").value("ISR_ASALARIADO_DEDUCCION_UNICA"))
        // A period with no file to pay.
        val empty = c.open("Q1", "2026-01")
        c.validate(empty).andExpect(status().isOk)
        c.prepare(empty).expectError(422, "PRL_RUN_EMPTY")
        // No permission.
        signedIn(c.tenant, PrlPermissions.READ).post(runs, """{"periodId":"$open"}""", key()).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PRL-017-02 the same request again answers the stored run`() {
        val c = Company()
        val period = c.guardPeriod()
        val key = key()
        val body = """{"periodId":"$period","kind":"ORDINARIA","frequency":"QUINCENAL"}"""
        ControlFixtures.confirm(c.hr, period, "QUINCENAL")
        val id =
            c.hr
                .post(runs, body, key)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        assertEquals(
            id,
            c.hr
                .post(runs, body, key)
                .andExpect(status().isCreated)
                .read<String>("$.id"),
        )
        assertEquals(1, auditEvents(c.tenant, "payroll_run.create").size)
    }

    @Test
    fun `TC-PRL-018-01 default order, filters, the permissions, TC-PRL-018-02 invalid sort and another tenant`() {
        val c = Company()
        val q2 = c.guardPeriod()
        val first = c.prepare(q2).andExpect(status().isCreated).read<String>("$.id")
        c.act(first, "discard", c.hr).andExpect(status().isOk)
        c.file("A-1", admin = true)
        val mes = c.open("MES", "2026-11")
        c.validate(mes).andExpect(status().isOk)
        val second = c.prepare(q2).andExpect(status().isCreated).read<String>("$.id")
        val third = c.prepare(mes, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        val list = c.hr.get(runs).andExpect(status().isOk)
        assertEquals(listOf(third, second, first), list.read<List<String>>("$.items[*].id"))
        assertEquals(3, list.read<Int>("$.page.total"))
        assertEquals(listOf(first), c.hr.get(runs, "status" to "DESCARTADA").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(third), c.hr.get(runs, "periodId" to mes).read<List<String>>("$.items[*].id"))
        assertEquals(3, c.hr.get(runs, "year" to "2026").read<Int>("$.page.total"))
        assertEquals(0, c.hr.get(runs, "year" to "2025").read<Int>("$.page.total"))
        assertEquals(
            listOf(first, second, third).sorted(),
            c.hr
                .get(runs, "kind" to "ORDINARIA")
                .read<List<String>>("$.items[*].id")
                .sorted(),
        )
        c.hr.get(runs, "sort" to "foo").expectError(400, "SORT_FIELD_INVALID")
        c.hr.get(runs, "status" to "X").expectError(400, "QUERY_PARAM_INVALID")
        signedIn(c.tenant, "customer.read").get(runs).expectError(403, "AUTH_FORBIDDEN")
        signedIn(c.tenant, PrlPermissions.READ).get(runs).andExpect(status().isOk)
        assertEquals(0, Company().hr.get(runs).read<Int>("$.page.total"))
    }

    @Test
    fun `TC-PRL-019-02 another tenant's run is not found`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        Company().hr.get("$runs/$run").expectError(404, "RESOURCE_NOT_FOUND")
        c.hr.get("$runs/nope").expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(
            run,
            c.hr
                .get("$runs/$run")
                .andExpect(status().isOk)
                .read<String>("$.id"),
        )
    }

    @Test
    fun `TC-PRL-020-01 recomputed after a correction, TC-PRL-020-02 refused`() {
        val c = Company()
        val period = c.guardPeriod()
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        val number = c.hr.get("$runs/$run").read<String>("$.number")
        // The period is reopened: the draft is stale, and neither sent nor recomputed until it is validated again.
        c.reopen(period).andExpect(status().isOk)
        assertEquals(true, c.hr.get("$runs/$run").read<Boolean>("$.stale"))
        c.act(run, "submit", c.hr).expectError(409, "PRL_NOVELTIES_NOT_VALIDATED")
        c.act(run, "recompute", c.hr).expectError(409, "PRL_NOVELTIES_NOT_VALIDATED")
        // A correction: one more day of absence through a novelty, then validated again.
        c.hr
            .put(
                "$periods/$period/novelties/${c.hr.get("/api/v1/payroll/employees").read<String>("$.items[0].id")}",
                """{"items":[{"kind":"AUSENCIA_DIAS","quantity":1000,"reason":"Permiso sin goce"}]}""",
                "\"${c.periodVersion(period)}\"",
            ).andExpect(status().isOk)
        c.validate(period).andExpect(status().isOk)
        assertEquals(true, c.hr.get("$runs/$run").read<Boolean>("$.stale"))
        // The validator who validated it again may not recompute; its preparer may.
        c.act(run, "recompute", c.validator).expectError(403, "PRL_PREPARER_IS_VALIDATOR")
        val before = c.hr.get("$runs/$run").read<Int>("$.version")
        val again = c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(number, again.read<String>("$.number"))
        assertEquals(before + 1, again.read<Int>("$.version"))
        assertFalse(again.read<Boolean>("$.stale"))
        // 2 days of absence now: 26 681.87 -> 26 682 (the attendance's one and the novelty's).
        assertEquals(-26_682, again.concepts("G-1")["AUSENCIA"])
        assertEquals(1, auditEvents(c.tenant, "payroll_run.recompute").size)
        c.hr.post("$runs/$run/recompute", null, mapOf("If-Match" to "\"1\"")).expectError(412, "VERSION_CONFLICT")
        c.hr.post("$runs/$run/recompute", null).expectError(428, "VERSION_REQUIRED")
        // Not a draft any more.
        c.act(run, "discard", c.hr).andExpect(status().isOk)
        c.act(run, "recompute", c.hr).expectError(409, "PRL_RUN_STATUS_INVALID")
    }

    @Test
    fun `TC-PRL-021-01 submitted, TC-PRL-021-02 twice`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        val sent = c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals("EN_REVISION", sent.read<String>("$.status"))
        assertEquals("OPEN", sent.read<String>("$.approval.status"))
        assertEquals(2, sent.read<Int>("$.approval.stepCount"))
        assertNotNull(sent.read<String>("$.approval.roundId"))
        assertEquals(1, auditEvents(c.tenant, "payroll_run.submit").size)
        c.act(run, "submit", c.hr).expectError(409, "PRL_RUN_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("EN_REVISION"))
        c.act(run, "recompute", c.hr).expectError(409, "PRL_RUN_STATUS_INVALID")
        c.act(run, "discard", c.hr).expectError(409, "PRL_RUN_STATUS_INVALID")
        // The lines of a run past its draft are frozen, for every writer.
        assertEquals("23514", c.refused("DELETE FROM payroll_run_line WHERE run_id = '$run'"))
    }

    @Test
    fun `TC-PRL-022-05 a run still in review is not approved`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c
            .act(run, "approve", c.approver)
            .expectError(409, "PRL_RUN_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("EN_REVISION"))
    }

    @Test
    fun `TC-PRL-023-01 returned by the reviewer, recomputed and sent again, TC-PRL-023-02 no reason`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        val firstRound = c.hr.get("$runs/$run").read<String>("$.approval.roundId")
        c.act(run, "reject", c.reviewer).andExpect(status().isBadRequest)
        c.act(run, "reject", c.reviewer, """{"reason":""}""").expectError(400, "VALIDATION_FAILED")
        c.act(run, "reject", c.validator, """{"reason":"Revisar"}""").expectError(403, "PRL_APPROVER_IS_VALIDATOR")
        c.act(run, "reject", c.hr, """{"reason":"Revisar"}""").expectError(422, "APR_SEGREGATION_OF_DUTIES")
        // The approver's code does not return a run still in review; no code at all learns nothing.
        c
            .act(run, "reject", signedIn(c.tenant, PrlPermissions.APPROVE), """{"reason":"Revisar"}""")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.REVIEW))
        c.act(run, "reject", signedIn(c.tenant, PrlPermissions.READ), """{"reason":"Revisar"}""").expectError(403, "AUTH_FORBIDDEN")
        val rejected = c.act(run, "reject", c.reviewer, """{"reason":"Revisar las horas"}""").andExpect(status().isOk)
        assertEquals("BORRADOR", rejected.read<String>("$.status"))
        assertEquals("REJECTED", rejected.read<String>("$.approval.status"))
        assertEquals("Revisar las horas", rejected.read<String>("$.approval.reason"))
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        val again = c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertTrue(again.read<String>("$.approval.roundId") != firstRound)
        assertEquals(2, again.read<Int>("$.approval.number"))
        assertEquals(2, again.read<Int>("$.approval.stepCount"))
        val returns = auditEvents(c.tenant, "payroll_run.return")
        assertEquals(1, returns.size)
        assertEquals(0, auditEvents(c.tenant, "payroll_run.reject").size)
    }

    @Test
    fun `TC-PRL-023-03 returned by the approver clears the review, and TC-PRL-023-04 an approved run is not returned`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        // The reviewer holds no `payroll.approve`: the return of a reviewed run asks for it.
        c.act(run, "reject", c.reviewer, """{"reason":"Revisar"}""").expectError(403, "AUTH_FORBIDDEN")
        c.act(run, "reject", c.validator, """{"reason":"Revisar"}""").expectError(403, "PRL_APPROVER_IS_VALIDATOR")
        c.act(run, "reject", c.hr, """{"reason":"Revisar"}""").expectError(422, "APR_SEGREGATION_OF_DUTIES")
        val returned = c.act(run, "reject", c.approver, """{"reason":"Falta un descuento"}""").andExpect(status().isOk)
        assertEquals("BORRADOR", returned.read<String>("$.status"))
        assertEquals(null, returned.read<String>("$.reviewedBy"))
        assertEquals(null, returned.read<String>("$.reviewedAt"))
        val event = auditEvents(c.tenant, "payroll_run.return").single()
        assertEquals("VALIDADA", JsonPath.read<String>(checkNotNull(event.after), "$.from"))
        // An approved run is voided, never returned.
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.approve(run)
        c
            .act(run, "reject", c.approver, """{"reason":"Tarde"}""")
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
    }

    // ---- T-PRL P1: the review and the close (UC-PRL-048, UC-PRL-049) -----------------------------------------------------------------

    @Test
    fun `TC-PRL-048-01 a submitted run is reviewed by a third person, nothing posts`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        val reviewed = c.act(run, "review", c.reviewer).andExpect(status().isOk)
        assertEquals("VALIDADA", reviewed.read<String>("$.status"))
        assertNotNull(reviewed.read<String>("$.reviewedBy"))
        assertNotNull(reviewed.read<String>("$.reviewedAt"))
        assertEquals("OPEN", reviewed.read<String>("$.approval.status"))
        assertNotNull(reviewed.read<String>("$.approval.validatedBy"))
        assertEquals(null, reviewed.read<String>("$.entryId"))
        val steps =
            c.query(
                "SELECT s.kind FROM approval_step s JOIN payroll_run r ON r.round_id = s.round_id WHERE r.id = '$run' ORDER BY s.occurred_at, s.id",
            ) { it.getString(1) }
        assertTrue("VALIDATE" in steps, "$steps")
        assertEquals(0L, c.query("SELECT count(*) FROM journal_entry WHERE document_id = '$run'") { it.getLong(1) }.single())
        assertEquals(1, auditEvents(c.tenant, "payroll_run.review").size)
        // The reviewer, a holder of no other code, then reads it (the actor of a step sees its result).
        assertEquals("VALIDADA", c.reviewer.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-048-02 the preparer and the period's validator do not review`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.hr).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.act(run, "review", c.validator).expectError(403, "PRL_APPROVER_IS_VALIDATOR")
        assertEquals("EN_REVISION", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-048-03 refused for a draft, a reviewed run, a stale version and no version`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "review", c.reviewer).expectError(409, "PRL_RUN_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("BORRADOR"))
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        val stale = c.hr.get("$runs/$run").read<Int>("$.version") - 1
        c.reviewer.post("$runs/$run/review", null, mapOf("If-Match" to "\"$stale\"")).expectError(412, "VERSION_CONFLICT")
        c.reviewer.post("$runs/$run/review", null, emptyMap()).expectError(428, "VERSION_REQUIRED")
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).expectError(409, "PRL_RUN_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("VALIDADA"))
    }

    @Test
    fun `TC-PRL-048-04 only a holder of payroll review reviews, TC-PRL-048-05 another company's run is not found`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c
            .act(run, "review", signedIn(c.tenant, PrlPermissions.APPROVE, PrlPermissions.READ))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.REVIEW))
        val other = Company()
        other.reviewer.post("$runs/$run/review", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isNotFound)
        assertEquals("EN_REVISION", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-048-06 the database refuses a review without its round's validation and a submission with no round`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        assertTrue(
            c
                .refusedWith("UPDATE payroll_run SET status = 'EN_REVISION', version = version + 1 WHERE id = '$run'")!!
                .contains("submitted on a new two-step PAYROLL round"),
        )
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        // VALIDADA with a reviewer whose VALIDATE step the round does not hold.
        val message =
            c.refusedWith(
                "UPDATE payroll_run SET status = 'VALIDADA', reviewed_by = '${UUID.randomUUID()}', reviewed_at = now(), " +
                    "version = version + 1 WHERE id = '$run'",
            )!!
        assertTrue(message.contains("VALIDADA only with its open round holding the validation of its reviewer"), message)
        // The reviewer stamp alone, on a run that stays in review, is refused.
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_run SET reviewed_by = '${UUID.randomUUID()}', reviewed_at = now(), version = version + 1 WHERE id = '$run'",
                )!!
                .contains("its review is set by its review only"),
        )
    }

    @Test
    fun `TC-PRL-026-16 the payer is none of the preparer, reviewer, approver, maker or case decider of the run`() {
        val c = Company()
        val period = c.guardPeriod()
        // One person for each step, each holding the payment code too.
        val preparer = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.PAY, PrlPermissions.READ)
        val reviewer = signedIn(c.tenant, PrlPermissions.REVIEW, PrlPermissions.PAY, PrlPermissions.READ)
        val approver = signedIn(c.tenant, PrlPermissions.APPROVE, PrlPermissions.PAY, PrlPermissions.READ)
        val run = c.prepare(period, client = preparer).andExpect(status().isCreated).read<String>("$.id")
        c.verifyBanks()
        c.act(run, "submit", preparer).andExpect(status().isOk)
        c.act(run, "review", reviewer).andExpect(status().isOk)
        c.act(run, "approve", approver).andExpect(status().isOk)
        val bank = c.bank()
        listOf(preparer to "PREPARER", reviewer to "REVIEWER", approver to "APPROVER").forEach { (client, role) ->
            c
                .pay(run, bank, client = client)
                .expectError(422, "PRL_PAYER_NOT_INDEPENDENT")
                .andExpect(jsonPath("$.params.role").value(role))
        }
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_payment") { it.getLong(1) }.single())
        // The database proves the bar for the owner role, whoever writes.
        val message =
            c.refusedWith(
                "INSERT INTO payroll_payment (id, tenant_id, run_id, lot_id, bank_account_id, payment_date, amount, transfer_amount, " +
                    "transfer_reference, status, entry_id, created_by) SELECT '${UUID.randomUUID()}', l.tenant_id, l.run_id, " +
                    "l.id, '$bank', " +
                    "'2026-12-01', l.amount, l.amount, 'REF-0001', 'PAGADO', " +
                    "(SELECT id FROM journal_entry WHERE tenant_id = l.tenant_id LIMIT 1), r.approved_by " +
                    "FROM payroll_lot l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id WHERE l.run_id = '$run'",
            )!!
        assertTrue(
            message.contains("the payer is none of the run's makers, reviewer, approver and case deciders") || message.contains("entry"),
            message,
        )
        c.pay(run, bank, client = c.payer).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-024-01 discarded, then the period is prepared again`() {
        val c = Company()
        val period = c.guardPeriod()
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "discard", c.approver).expectError(403, "AUTH_FORBIDDEN")
        val discarded = c.act(run, "discard", c.hr).andExpect(status().isOk)
        assertEquals("DESCARTADA", discarded.read<String>("$.status"))
        val number = discarded.read<String>("$.number")
        val again = c.prepare(period).andExpect(status().isCreated)
        assertTrue(again.read<String>("$.number") != number)
        c.act(run, "discard", c.hr).expectError(409, "PRL_RUN_STATUS_INVALID")
        assertEquals(1, auditEvents(c.tenant, "payroll_run.discard").size)
    }

    @Test
    fun `TC-PRL-025-02 the preparer who holds the void code is refused`() {
        val c = Company()
        val period = c.guardPeriod()
        val preparer = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.VOID, PrlPermissions.READ)
        val run = c.prepare(period, client = preparer).andExpect(status().isCreated).read<String>("$.id")
        c.verifyBanks()
        c.act(run, "submit", preparer).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        // A run in review or reviewed is not voided; the preparer is refused first, whatever the status.
        c.act(run, "void", c.voider, """{"reason":"Error"}""").expectError(409, "PRL_RUN_STATUS_INVALID")
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        c
            .act(run, "void", preparer, """{"reason":"Error"}""")
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("PAYROLL_RUN"))
        // The database refuses it too, for the owner role.
        assertEquals(
            "23514",
            c.refused(
                "UPDATE payroll_run SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = prepared_by, version = version + 1 WHERE id = '$run'",
            ),
        )
    }

    @Test
    fun `TC-PRL-025-06 an approved run is voided with its lot dropped and no entry to reverse`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        val lot = checkNotNull(c.lotOf(run))
        val voided = c.act(run, "void", c.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertEquals("ANULADA", voided.read<String>("$.status"))
        assertEquals(null, voided.read<String>("$.entryId"))
        assertEquals(listOf("ANULADO"), c.query("SELECT status FROM payroll_lot WHERE id = '$lot'") { it.getString(1) })
        assertEquals(0L, c.query("SELECT count(*) FROM journal_entry WHERE document_id = '$run'") { it.getLong(1) }.single())
        assertEquals(0L, c.query("SELECT count(*) FROM journal_entry WHERE reversal_of IS NOT NULL") { it.getLong(1) }.single())
        assertEquals(1, auditEvents(c.tenant, "payroll_run.void").size)
        assertEquals(1, auditEvents(c.tenant, "payroll_lot.drop").size)
        assertEquals("APROBADA", JsonPath.read<String>(checkNotNull(auditEvents(c.tenant, "payroll_run.void").single().after), "$.from"))
        // The period is prepared again.
        c
            .prepare(
                c.query("SELECT period_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single(),
            ).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-025-07 an approved run with a paid lot is not voided`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        c.payLot(run)
        c.act(run, "void", c.voider, """{"reason":"Error"}""").expectError(409, "PRL_RUN_PAID")
        assertEquals("PAGADA", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-017-03 the database keeps every guard of the run`() {
        val c = Company()
        val period = c.guardPeriod()
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        val sql = "payroll_run"
        // The figures are the lines' (the deferred proof, at commit) and a draft's lines are the only ones that change.
        assertTrue(
            c
                .refusedWith(
                    "UPDATE $sql SET gross = gross + 1, net = net + 1, version = version + 1 WHERE id = '$run'",
                )!!
                .contains("figures are not its lines"),
        )
        assertTrue(
            c
                .refusedWith(
                    "UPDATE $sql SET status = 'EN_REVISION', version = version + 1 WHERE id = '$run'",
                )!!
                .contains("submitted on a new two-step PAYROLL round"),
        )
        assertTrue(
            c.refusedWith("UPDATE $sql SET status = 'APROBADA', version = version + 1 WHERE id = '$run'")!!.contains("is not a transition"),
        )
        assertTrue(
            c.refusedWith("UPDATE $sql SET number = 'NOM-2026-999999', version = version + 1 WHERE id = '$run'")!!.contains("never change"),
        )
        assertTrue(c.refusedWith("UPDATE $sql SET version = version + 2 WHERE id = '$run'")!!.contains("version goes up by one"))
        assertTrue(c.refusedWith("DELETE FROM $sql WHERE id = '$run'")!!.isNotEmpty())
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_run_line SET amount = amount + 1 WHERE run_id = '$run' AND line_no = 1",
                )!!
                .contains("replaced with its run's recomputation"),
        )
        // A line written beside a draft's figures is a draft's own business, but the proof re-runs on the next change of the run.
        c.owner(
            "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, amount, branch_id) SELECT tenant_id, run_id, 999, payroll_employee_id, 'SALARIO', 1, branch_id FROM payroll_run_line WHERE run_id = '$run' LIMIT 1",
        )
        assertTrue(
            c
                .refusedWith(
                    "UPDATE $sql SET updated_at = now(), version = version + 1 WHERE id = '$run'",
                )!!
                .contains("figures are not its lines"),
        )
        // A run inserted by hand: not a draft, an open period's, the validator's own, with no copy of the validation.
        val file = c.query("SELECT payroll_employee_id FROM payroll_run_line WHERE run_id = '$run' LIMIT 1") { it.getString(1) }.single()
        val insert = { status: String, by: String, validated: String ->
            "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, " +
                "prepared_by, validated_by, validated_at, " +
                "gross, deductions, net, employer_cost, provisions, employee_count, line_count, created_by) " +
                "SELECT '${UUID.randomUUID()}', tenant_id, 'NOM-2026-900001', period_id, period_end, " +
                "'COMPLEMENTARIA', frequency, '$status', $by, $validated, " +
                "0, 0, 0, 0, 0, 0, 0, prepared_by FROM payroll_run WHERE id = '$run'"
        }
        assertTrue(c.refusedWith(insert("APROBADA", "prepared_by", "validated_by, validated_at"))!!.contains("inserted BORRADOR"))
        assertTrue(c.refusedWith(insert("EN_APROBACION", "prepared_by", "validated_by, validated_at"))!!.contains("inserted BORRADOR"))
        assertTrue(c.refusedWith(insert("BORRADOR", "validated_by", "validated_by, validated_at"))!!.contains("does not prepare the run"))
        assertTrue(
            c.refusedWith(insert("BORRADOR", "prepared_by", "validated_by, now()"))!!.contains("copies the validation of its period"),
        )
        assertNotNull(file)
        // A second live ordinary run of the period and frequency.
        assertEquals(
            "23505",
            c.refused(
                "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, " +
                    "prepared_by, validated_by, validated_at, " +
                    "gross, deductions, net, employer_cost, provisions, employee_count, line_count, created_by) " +
                    "SELECT '${UUID.randomUUID()}', tenant_id, 'NOM-2026-900002', period_id, period_end, kind, " +
                    "frequency, 'BORRADOR', prepared_by, validated_by, validated_at, " +
                    "0, 0, 0, 0, 0, 0, 0, prepared_by FROM payroll_run WHERE id = '$run'",
            ),
        )
    }

    @Test
    fun `TC-PRL-022-04 a decided run keeps its stamps, no bare UPDATE pays it, only its preparer recomputes it`() {
        val c = Company()
        val period = c.guardPeriod()
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        // A second holder of the code does not rewrite the preparer's draft, in the service or in the database (BR-PRL-030).
        val second = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.READ)
        c.act(run, "recompute", second).andExpect(status().isForbidden)
        assertTrue(
            c
                .refusedWith("UPDATE payroll_run SET updated_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$run'")!!
                .contains("recomputed by its preparer"),
        )
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        val other = UUID.randomUUID()
        assertTrue(
            c
                .refusedWith("UPDATE payroll_run SET submitted_by = '$other', version = version + 1 WHERE id = '$run'")!!
                .contains("submitter is set by its submission only"),
        )
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_run SET reviewed_by = '$other', reviewed_at = now(), version = version + 1 WHERE id = '$run'",
                )!!
                .contains("its review is set by its review only"),
        )
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        // The close is set by the close only, and an approved run takes no entry by a bare UPDATE.
        assertTrue(
            c
                .refusedWith("UPDATE payroll_run SET closed_by = '$other', closed_at = now(), version = version + 1 WHERE id = '$run'")!!
                .contains("its close is set by its close only"),
        )
        // A bare UPDATE does not pay a run: slice 20e's guard wants its live payment of the whole net.
        assertTrue(
            c
                .refusedWith("UPDATE payroll_run SET status = 'PAGADA', version = version + 1 WHERE id = '$run'")!!
                .contains("PAGADA only once every lot is paid"),
        )
        val voider = c.query("SELECT approved_by::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()
        val voidSet = "status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$voider', version = version + 1"
        assertTrue(c.refusedWith("UPDATE payroll_run SET $voidSet, round_id = '$other' WHERE id = '$run'")!!.contains("keeps its round"))
        assertTrue(
            c
                .refusedWith("UPDATE payroll_run SET $voidSet, approved_at = now() WHERE id = '$run'")!!
                .contains("its approval is set by its approval only"),
        )
    }

    @Test
    fun `TC-PER-003-27 the close check holds a month until the first lot of its run is paid`() {
        val c = Company()
        val period = c.guardPeriod()
        val closer = signedIn(c.tenant, "period.read", "period.close")
        val periodsOf =
            c
                .query("SELECT id::text, month FROM accounting_period WHERE tenant_id = '${c.tenant}' ORDER BY month") {
                    it.getString(1) to
                        it.getInt(2)
                }.toMap()
                .entries
                .associate { it.value to it.key }
        // October holds nothing: no pay period of it.
        closer.post("/api/v1/periods/${periodsOf.getValue(10)}/close", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        closer
            .post("/api/v1/periods/${periodsOf.getValue(11)}/close", null, mapOf("If-Match" to "\"1\""))
            .expectError(409, "PER_DOCUMENTS_PENDING")
            .andExpect(jsonPath("$.params.check").value("PRL_PERIODS_UNPAID"))
            .andExpect(jsonPath("$.params.holder").value("PAYROLL"))
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        // An approved run has no entry yet (its first lot is unpaid): the month still waits.
        c.approve(run)
        closer
            .post("/api/v1/periods/${periodsOf.getValue(11)}/close", null, mapOf("If-Match" to "\"1\""))
            .expectError(409, "PER_DOCUMENTS_PENDING")
            .andExpect(jsonPath("$.params.check").value("PRL_PERIODS_UNPAID"))
        // The first lot is paid and posted: the blocking check clears.
        c.payLot(run)
        val checks =
            signedIn(c.tenant, "period.read", PrlPermissions.READ)
                .get("/api/v1/periods/${periodsOf.getValue(11)}/checks")
                .andExpect(status().isOk)
        assertEquals(0, checks.read<List<Int>>("$.items[?(@.code == 'PRL_PERIODS_UNPAID')].count").single())
        assertEquals(0, checks.read<List<Int>>("$.items[?(@.code == 'PRL_RUNS_UNPAID')].count").single())
    }

    // ---- slice 20e: the payment of a run (UC-PRL-026..029) --------------------------------------------------------------------------

    @Test
    fun `TC-PRL-026-13 an approved lot is paid in two entries, NOM and PROV, its bank file and payslips follow`() {
        val c = Company()
        val run = c.closedRun()
        val bank = c.bank()
        c.verifyBanks()
        val net =
            c.hr
                .get("$runs/$run")
                .read<Int>("$.net")
                .toLong()
        // Not before the period's end, not from an unknown or inactive account, not without the permission.
        c.pay(run, bank, date = "2026-11-29").expectError(400, "VALIDATION_FAILED")
        c.pay(run, UUID.randomUUID()).expectError(400, "VALIDATION_FAILED")
        c.pay(run, c.bank("111020102", active = false)).expectError(400, "VALIDATION_FAILED")
        c.pay(run, bank, client = c.hr).expectError(403, "AUTH_FORBIDDEN")
        val lot = checkNotNull(c.lotOf(run))
        c.payer.get("$runs/$run/payment/bank-file?lotId=$lot").expectError(409, "PRL_LOT_STATUS_INVALID")
        val idempotency = key()
        val paid = c.pay(run, bank, idempotency = idempotency, lot = lot).andExpect(status().isCreated)
        assertEquals("PAGADA", paid.read<String>("$.status"))
        assertEquals("PAGADO", paid.read<String>("$.payments[0].status"))
        assertEquals(net, paid.read<Int>("$.payments[0].amount").toLong())
        // The same key again answers the stored payment, once.
        c.pay(run, bank, idempotency = idempotency, lot = lot).andExpect(status().isCreated)
        assertEquals(1L, c.query("SELECT count(*) FROM payroll_payment WHERE run_id = '$run'") { it.getLong(1) }.single())
        // The entry EG: the net debits SALARIES_PAYABLE on the dimensions of the run's lines, the bank is credited, no dimension.
        val entry = paid.read<String>("$.payments[0].entryId")
        val head =
            c
                .query(
                    "SELECT type, origin, document_type, document_date::text, reference, total, status FROM journal_entry WHERE id = '$entry'",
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
        val lotNumber = c.query("SELECT number FROM payroll_lot WHERE id = '$lot'") { it.getString(1) }.single()
        assertEquals(listOf("PL", "PAYROLL", "PAYROLL_PAYMENT", "2026-11-30", lotNumber, "POSTED"), head.take(5) + head.last())
        assertEquals("PAGADO", c.query("SELECT status FROM payroll_lot WHERE id = '$lot'") { it.getString(1) }.single())
        // NOM credits the bank once, for the net, with no dimension, and carries no SALARIES_PAYABLE line.
        val lines =
            c.query(
                "SELECT account_id::text, debit, credit, project_id::text FROM journal_entry_line WHERE entry_id = '$entry' ORDER BY line_no",
            ) { listOf(it.getString(1), it.getLong(2), it.getLong(3), it.getString(4)) }
        assertEquals(1, lines.count { it[0] == c.chart.getValue("111020101").toString() })
        assertEquals(
            listOf(c.chart.getValue("111020101").toString(), 0L, net, null),
            lines.single {
                it[0] ==
                    c.chart.getValue("111020101").toString()
            },
        )
        assertEquals(0, lines.count { it[0] == c.chart.getValue("211030101").toString() })
        assertEquals(lines.sumOf { it[1] as Long }, lines.sumOf { it[2] as Long })
        // PROV: the four provisions of the lot, on its own document, dated the period's end.
        val provision =
            c
                .query(
                    "SELECT type, document_date::text, total, id::text FROM journal_entry WHERE tenant_id = '${c.tenant}' " +
                        "AND document_type = 'PAYROLL_LOT' AND document_id = '$lot' AND status = 'POSTED'",
                ) { listOf(it.getString(1), it.getString(2), it.getLong(3), it.getString(4)) }
                .single()
        assertEquals(listOf("PL", "2026-11-30"), provision.take(2))
        assertTrue((provision[2] as Long) > 0)
        assertTrue(c.query("SELECT has_movements FROM bank_account WHERE id = '$bank'") { it.getBoolean(1) }.single())
        assertEquals(1, auditEvents(c.tenant, "payroll_payment.create").size)
        // Paid once: a second payment and a void of the paid run are refused (BR-PRL-032).
        c.pay(run, bank, lot = lot).expectError(409, "PRL_RUN_STATUS_INVALID")
        c.act(run, "void", c.voider, """{"reason":"Error"}""").expectError(409, "PRL_RUN_PAID")
        // TC-PRL-027-01: the bank file, one row per employee with a net above 0, its sum the net.
        val file = c.payer.getWith("$runs/$run/payment/bank-file?lotId=$lot", mapOf("Accept" to "text/csv")).andExpect(status().isOk)
        val rows =
            file
                .andReturn()
                .response.contentAsString
                .trimStart(Char(0xFEFF))
                .trim()
                .split("\r\n")
        assertEquals("\"Cuenta\",\"Tipo de cuenta\",\"Nombre\",\"Monto\",\"Referencia\"", rows[0])
        assertEquals(2, rows.size)
        val amount = "${net / 100}.${(net % 100).toString().padStart(2, '0')}"
        assertTrue(rows[1].endsWith(",$amount,\"TRF-001\""), rows[1])
        assertEquals(net, paid.read<Int>("$.payments[0].transferAmount").toLong())
        assertEquals("TRF-001", paid.read<String>("$.payments[0].transferReference"))
        assertEquals(0, paid.read<List<Any>>("$.payments[0].cheques").size)
        assertEquals(1, auditEvents(c.tenant, "payroll_payment.export").size)
        c.hr.getWith("$runs/$run/payment/bank-file?lotId=$lot", mapOf("Accept" to "text/csv")).expectError(403, "AUTH_FORBIDDEN")
        // The file follows the lot's snapshot: a detail changed after the payment does not change it (TC-PRL-026-17).
        c.owner("UPDATE employee SET bank_account_number = '0099887766', version = version + 1 WHERE tenant_id = '${c.tenant}'")
        val again = c.payer.getWith("$runs/$run/payment/bank-file?lotId=$lot", mapOf("Accept" to "text/csv")).andExpect(status().isOk)
        assertTrue(
            again
                .andReturn()
                .response.contentAsString
                .contains(rows[1].substringBefore(",")),
        )
    }

    @Test
    fun `TC-PRL-021-07 a transfer employee whose bank details are not verified refuses the submission`() {
        val c = Company()
        val period = c.guardPeriod()
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        c.verifyOnSubmit = false
        c
            .act(run, "submit", c.hr)
            .expectError(422, "PRL_BANK_NOT_VERIFIED")
            .andExpect(jsonPath("$.params.employees[0]").value("G-1"))
        assertEquals("BORRADOR", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_run_recipient") { it.getLong(1) }.single())
        // Verified, the snapshot is taken at the submission: one row with the method, the bank details and the net (TC-PRL-021-06).
        c.verifyBanks()
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals(
            listOf("TRANSFERENCIA"),
            c.query(
                "SELECT method FROM payroll_run_recipient WHERE run_id = '$run' AND bank_name IS NOT NULL AND net > 0",
            ) { it.getString(1) },
        )
    }

    @Test
    fun `TC-PRL-028-01 the payslips of a closed or paid run, one per employee, strictly for payroll read`() {
        val c = Company()
        val period = c.guardPeriod()
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        c.hr.get("$runs/$run/payslips").expectError(409, "PRL_RUN_STATUS_INVALID")
        c.approve(run)
        c.hr.get("$runs/$run/payslips").expectError(409, "PRL_RUN_STATUS_INVALID") // approved, no lot paid
        c.payLot(run)
        val net = c.hr.get("$runs/$run").read<Int>("$.net")
        val slips = c.hr.get("$runs/$run/payslips").andExpect(status().isOk)
        assertEquals(1, slips.read<List<Any>>("$.payslips").size)
        assertEquals(net, slips.read<Int>("$.payslips[0].net"))
        assertEquals("G-1", slips.read<String>("$.payslips[0].employeeCode"))
        val file = slips.read<String>("$.payslips[0].fileId")
        assertEquals(
            1,
            c.hr
                .get("$runs/$run/payslips", "employeeId" to file)
                .read<List<Any>>("$.payslips")
                .size,
        )
        assertEquals(
            0,
            c.hr
                .get("$runs/$run/payslips", "employeeId" to UUID.randomUUID().toString())
                .read<List<Any>>("$.payslips")
                .size,
        )
        c.hr.get("$runs/$run/payslips", "employeeId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        // The payment code alone does not read salaries (BR-PRL-019).
        signedIn(c.tenant, PrlPermissions.PAY).get("$runs/$run/payslips").expectError(403, "AUTH_FORBIDDEN")
        c.hr.get("$runs/${UUID.randomUUID()}/payslips").andExpect(status().isNotFound)
    }

    @Test
    fun `TC-PRL-029-06 a lot's payment voided by another person, its lot back to pay and payable again`() {
        val c = Company()
        val run = c.closedRun()
        val bank = c.bank()
        c.verifyBanks()
        val paid = c.pay(run, bank, client = c.payerVoider).andExpect(status().isCreated)
        val entry = paid.read<String>("$.payments[0].entryId")
        val lot = c.paidLot(run)
        val body = """{"reason":"Cuenta equivocada"}"""
        // The recorder is refused (BR-APR-007), whoever holds the code; so is a holder of no code or a reason of no text.
        c.act(run, "payment/void", c.payerVoider, body).expectError(422, "JRN_VOID_BY_AUTHOR")
        c.act(run, "payment/void", c.payer, body).expectError(403, "AUTH_FORBIDDEN")
        c.act(run, "payment/void", c.voider, """{"reason":""}""").expectError(400, "VALIDATION_FAILED")
        c.voider.post("$runs/$run/payment/void${c.lotQ(run)}", body, mapOf("If-Match" to "\"999\"")).expectError(412, "VERSION_CONFLICT")
        val voided = c.act(run, "payment/void", c.voider, body).andExpect(status().isOk)
        assertEquals("APROBADA", voided.read<String>("$.status"))
        assertEquals("POR_PAGAR", voided.read<String>("$.lots[0].status"))
        assertEquals("ANULADO", voided.read<String>("$.payments[0].status"))
        assertEquals("Cuenta equivocada", voided.read<String>("$.payments[0].voidReason"))
        assertEquals(listOf("VOIDED"), c.query("SELECT status FROM journal_entry WHERE id = '$entry'") { it.getString(1) })
        // NOM and PROV are both reversed.
        assertEquals(1L, c.query("SELECT count(*) FROM journal_entry WHERE reversal_of = '$entry'") { it.getLong(1) }.single())
        assertEquals(2L, c.query("SELECT count(*) FROM journal_entry WHERE reversal_of IS NOT NULL") { it.getLong(1) }.single())
        assertEquals("WARNING", auditEvents(c.tenant, "payroll_payment.void").single().severity)
        // Not twice, and the lot is payable again, now by anyone with the code: its payments keep both.
        c.voider.post("$runs/$run/payment/void?lotId=$lot", body, c.version(run)).expectError(409, "PRL_LOT_STATUS_INVALID")
        val again = c.pay(run, bank).andExpect(status().isCreated)
        assertEquals("PAGADA", again.read<String>("$.status"))
        assertEquals(listOf("ANULADO", "PAGADO"), again.read<List<String>>("$.payments[*].status"))
        assertEquals(2, auditEvents(c.tenant, "payroll_payment.create").size)
    }

    @Test
    fun `TC-PRL-050-11 the batches are lots, waiting and paid, in order, with filters and the split by method`() {
        val c = Company()
        val mixed = c.mixedRun()
        val staff = c.staff(mixed)
        val net =
            c.hr
                .get("$runs/$mixed")
                .read<Int>("$.net")
                .toLong()
        val cheques = staff.getValue("G-2").second + staff.getValue("G-3").second
        // A draft of another period is no batch; once approved its lot waits, after the first run in number order.
        val q1 = c.open("Q1", "2026-11")
        c.import(q1, row("G-1", "2026-11-03", hours = 14_000)).andExpect(status().isCreated)
        c.validate(q1).andExpect(status().isOk)
        val second = c.prepare(q1).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(
            listOf(mixed),
            c.payer
                .get(batches)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].runId"),
        )
        c.approved(second)
        val waiting = c.payer.get(batches, "sort" to "number").andExpect(status().isOk)
        assertEquals(listOf(mixed, second), waiting.read<List<String>>("$.items[*].runId"))
        assertEquals(listOf("POR_PAGAR", "POR_PAGAR"), waiting.read<List<String>>("$.items[*].status"))
        assertEquals(listOf("LOT-2026-000001", "LOT-2026-000002"), waiting.read<List<String>>("$.items[*].lotNumber"))
        assertEquals(2, waiting.read<Int>("$.page.total"))
        assertEquals(listOf<Any?>(null, null), waiting.read<List<Any?>>("$.items[*].bankAccount"))
        assertEquals(listOf<Any?>(null, null), waiting.read<List<Any?>>("$.items[*].transferReference"))
        // The forecast follows each employee's snapshot method: two cheques and two transfers, the split adding to the net.
        assertEquals(2, waiting.read<Int>("$.items[0].chequeCount"))
        assertEquals(cheques, waiting.read<Int>("$.items[0].chequeTotal").toLong())
        assertEquals(2, waiting.read<Int>("$.items[0].transferCount"))
        assertEquals(net - cheques, waiting.read<Int>("$.items[0].transferTotal").toLong())
        // A later change of a file's method does not move the lot (the snapshot is the lot's).
        c.owner(
            "UPDATE payroll_employee SET payment_method = 'TRANSFERENCIA', version = version + 1 WHERE id = '${staff.getValue(
                "G-2",
            ).first}'",
        )
        assertEquals(2, c.payer.get(batches, "sort" to "number").read<Int>("$.items[0].chequeCount"))
        c.owner("UPDATE payroll_employee SET payment_method = 'CHEQUE', version = version + 1 WHERE id = '${staff.getValue("G-2").first}'")

        val bank = c.bank()
        val chequeNumbers = listOf(staff.getValue("G-2").first to "004521", staff.getValue("G-3").first to "004522")
        c.pay(mixed, bank, reference = "TRF-100", cheques = chequeNumbers).andExpect(status().isCreated)
        val list = c.payer.get(batches, "sort" to "number").andExpect(status().isOk)
        assertEquals(listOf("PAGADO", "POR_PAGAR"), list.read<List<String>>("$.items[*].status"))
        assertEquals(bank.toString(), list.read<String>("$.items[0].bankAccount.id"))
        assertEquals("TRF-100", list.read<String>("$.items[0].transferReference"))
        assertEquals("2026-12-01", list.read<String>("$.items[0].paymentDate"))
        assertTrue(list.read<String>("$.items[0].entryNumber").startsWith("PL-"))
        assertTrue(list.read<String>("$.items[0].provisionEntryNumber").startsWith("PL-"))

        // The filters, the sort and the invalid queries (TC-PRL-050-04).
        assertEquals(listOf(mixed), c.payer.get(batches, "status" to "PAGADO").read<List<String>>("$.items[*].runId"))
        assertEquals(listOf(second), c.payer.get(batches, "status" to "POR_PAGAR").read<List<String>>("$.items[*].runId"))
        assertEquals(2, c.payer.get(batches, "year" to "2026").read<Int>("$.page.total"))
        assertEquals(0, c.payer.get(batches, "year" to "2025").read<Int>("$.page.total"))
        assertEquals(2, c.payer.get(batches, "kind" to "ORDINARIA").read<Int>("$.page.total"))
        assertEquals(0, c.payer.get(batches, "kind" to "AGUINALDO").read<Int>("$.page.total"))
        // The default sort is `-number`: the lot drawn last comes first (the numbers follow the order the runs were approved in).
        assertEquals(listOf(second, mixed), c.payer.get(batches).read<List<String>>("$.items[*].runId"))
        assertEquals(listOf(mixed, second), c.payer.get(batches, "sort" to "number").read<List<String>>("$.items[*].runId"))
        assertEquals(listOf(mixed, second), c.payer.get(batches, "sort" to "-periodStart").read<List<String>>("$.items[*].runId"))
        val firstPage = c.payer.get(batches, "size" to "1")
        assertEquals(true, firstPage.read<Boolean>("$.page.hasNext"))
        c.payer.get(batches, "sort" to "foo").expectError(400, "SORT_FIELD_INVALID")
        c.payer.get(batches, "status" to "BORRADOR").expectError(400, "QUERY_PARAM_INVALID")
        c.payer.get(batches, "year" to "x").expectError(400, "QUERY_PARAM_INVALID")
        // Another company sees none of these rows (TC-PRL-050-06).
        assertEquals(0, Company().payer.get(batches).read<Int>("$.page.total"))
        // Voided, the lot waits again and holds no payment.
        c.act(mixed, "payment/void", c.voider, """{"reason":"Cuenta equivocada"}""").andExpect(status().isOk)
        val again = c.payer.get(batches, "sort" to "number").andExpect(status().isOk)
        assertEquals(listOf("POR_PAGAR", "POR_PAGAR"), again.read<List<String>>("$.items[*].status"))
        assertEquals(null, again.read<String>("$.items[0].transferReference"))
    }

    @Test
    fun `TC-PRL-050-05 payroll pay or payroll read opens the batches, nothing else does`() {
        val c = Company()
        signedIn(c.tenant, PrlPermissions.PAY).get(batches).andExpect(status().isOk)
        signedIn(c.tenant, PrlPermissions.READ).get(batches).andExpect(status().isOk)
        signedIn(c.tenant, PrlPermissions.PREPARE, "customer.read").get(batches).expectError(403, "AUTH_FORBIDDEN")
        client().get(batches).expectError(401, "AUTH_UNAUTHENTICATED")
    }

    /** The bank credit lines of [entry] on the ledger account [ledger], their amounts ascending. */
    private fun Company.bankCredits(
        entry: String,
        ledger: String = "111020101",
    ): List<Long> =
        query(
            "SELECT credit FROM journal_entry_line WHERE entry_id = '$entry' AND account_id = '${chart.getValue(ledger)}' AND credit > 0 " +
                "ORDER BY credit",
        ) { it.getLong(1) }

    private fun csvRows(response: ResultActions): List<String> =
        response
            .andReturn()
            .response.contentAsString
            .trimStart(Char(0xFEFF))
            .trim()
            .split("\r\n")

    @Test
    fun `TC-PRL-026-04 a run paid by one transfer and a cheque for each employee paid by cheque, with its file and payslips`() {
        val c = Company()
        val run = c.mixedRun()
        val bank = c.bank()
        c.verifyBanks()
        val staff = c.staff(run)
        val net =
            c.hr
                .get("$runs/$run")
                .read<Int>("$.net")
                .toLong()
        val transfer = staff.getValue("G-1").second + staff.getValue("G-4").second
        val cheque2 = staff.getValue("G-2").second
        val cheque3 = staff.getValue("G-3").second
        assertEquals(net, transfer + cheque2 + cheque3)
        // TC-PRL-019-03: each employee's method is in the run; TC-PRL-028-01: so it is on the payslips of a closed run, no cheque yet.
        val before = c.hr.get("$runs/$run")
        assertEquals(listOf("CHEQUE"), before.read<List<String>>("$.employees[?(@.employeeCode == 'G-2')].paymentMethod"))
        assertEquals(listOf("TRANSFERENCIA"), before.read<List<String>>("$.employees[?(@.employeeCode == 'G-1')].paymentMethod"))
        c.hr.get("$runs/$run/payslips").expectError(409, "PRL_RUN_STATUS_INVALID") // no lot paid yet: no payslips
        c
            .payer
            .getWith("$runs/$run/payment/bank-file?lotId=${c.lotOf(run)}", mapOf("Accept" to "text/csv"))
            .expectError(409, "PRL_LOT_STATUS_INVALID")

        val cheques = listOf(staff.getValue("G-2").first to "004521", staff.getValue("G-3").first to "004522")
        val paid = c.pay(run, bank, reference = "TRF-100", cheques = cheques).andExpect(status().isCreated)
        assertEquals("PAGADA", paid.read<String>("$.status"))
        assertEquals(net, paid.read<Int>("$.payments[0].amount").toLong())
        assertEquals(transfer, paid.read<Int>("$.payments[0].transferAmount").toLong())
        assertEquals("TRF-100", paid.read<String>("$.payments[0].transferReference"))
        assertEquals(listOf("G-2", "G-3"), paid.read<List<String>>("$.payments[0].cheques[*].employeeCode"))
        assertEquals(listOf("004521", "004522"), paid.read<List<String>>("$.payments[0].cheques[*].number"))
        assertEquals(listOf(cheque2, cheque3), paid.read<List<Number>>("$.payments[0].cheques[*].amount").map { it.toLong() })
        // The entry credits the bank with the transfer total and one line per cheque (BR-TRE-011); the debits are the run's net.
        val entry = paid.read<String>("$.payments[0].entryId")
        assertEquals(listOf(transfer, cheque2, cheque3).sorted(), c.bankCredits(entry))
        assertEquals(
            c.query("SELECT sum(credit) FROM journal_entry_line WHERE entry_id = '$entry'") { it.getLong(1) }.single(),
            c.query("SELECT sum(debit) FROM journal_entry_line WHERE entry_id = '$entry'") { it.getLong(1) }.single(),
        )
        val descriptions =
            c.query(
                "SELECT description FROM journal_entry_line WHERE entry_id = '$entry' AND credit > 0",
            ) { it.getString(1) }
        assertTrue(
            descriptions.any { it.contains("004521") } &&
                descriptions.any { it.contains("004522") } &&
                descriptions.any { it.contains("TRF-100") },
        )
        val payment = paid.read<String>("$.payments[0].id")
        assertEquals(
            net,
            c
                .query(
                    "SELECT transfer_amount + (SELECT sum(amount) FROM payroll_payment_cheque WHERE payment_id = '$payment') FROM payroll_payment WHERE id = '$payment'",
                ) {
                    it.getLong(1)
                }.single(),
        )
        // The references are claimed on the bank account: the transfer's and each cheque's.
        assertEquals(
            listOf("CHEQUE" to 2L, "TRANSFERENCIA" to 1L),
            c.query(
                "SELECT voucher_kind, count(*) FROM bank_reference WHERE document_id = '$payment' AND document_type = 'PAYROLL_PAYMENT' " +
                    "AND released_at IS NULL AND bank_account_id = '$bank' GROUP BY voucher_kind ORDER BY voucher_kind",
            ) { it.getString(1) to it.getLong(2) },
        )
        val event = auditEvents(c.tenant, "payroll_payment.create").single()
        assertTrue(event.after!!.contains("\"chequesCount\": 2") && event.after!!.contains("\"transferCount\": 2"), event.after)
        assertTrue(
            event.after!!.contains("\"transferTotal\": $transfer") && event.after!!.contains("\"chequesTotal\": ${cheque2 + cheque3}"),
        )

        // TC-PRL-027-01: the bank file holds the employees paid by transfer, its sum the transfer, the reference the transfer's.
        val rows =
            csvRows(c.payer.getWith("$runs/$run/payment/bank-file${c.lotQ(run)}", mapOf("Accept" to "text/csv")).andExpect(status().isOk))
        assertEquals(3, rows.size)
        assertTrue(rows.drop(1).all { it.endsWith(",\"TRF-100\"") }, rows.toString())
        assertTrue(rows.none { it.contains("G-2") || it.contains("G-3") }, rows.toString())
        assertTrue(rows.drop(1).any { it.contains("G-1") } && rows.drop(1).any { it.contains("G-4") }, rows.toString())
        val amounts =
            rows.drop(1).map { row ->
                row
                    .split(",")[3]
                    .trim('"')
                    .replace(".", "")
                    .toLong()
            }
        assertEquals(transfer, amounts.sum())
        // TC-PRL-028-02: the cheque's number on its employee's payslip only; a run not closed has no payslips.
        val paidSlips = c.hr.get("$runs/$run/payslips").andExpect(status().isOk)
        assertEquals(listOf("004521"), paidSlips.read<List<String>>("$.payslips[?(@.employeeCode == 'G-2')].chequeNumber"))
        assertEquals(listOf("004522"), paidSlips.read<List<String>>("$.payslips[?(@.employeeCode == 'G-3')].chequeNumber"))
        assertEquals(listOf<String?>(null), paidSlips.read<List<String?>>("$.payslips[?(@.employeeCode == 'G-1')].chequeNumber"))
        assertEquals(listOf("TRANSFERENCIA"), paidSlips.read<List<String>>("$.payslips[?(@.employeeCode == 'G-4')].paymentMethod"))
        // A later change of the file's method does not rewrite what the payment paid.
        c.owner(
            "UPDATE payroll_employee SET payment_method = 'TRANSFERENCIA', version = version + 1 " +
                "WHERE id = '${staff.getValue("G-2").first}'",
        )
        assertEquals(
            listOf("CHEQUE"),
            c.hr.get("$runs/$run").read<List<String>>("$.employees[?(@.employeeCode == 'G-2')].paymentMethod"),
        )
    }

    @Test
    fun `TC-PRL-026-05 the cheques must match, the references are checked and one in use is refused with nothing kept`() {
        val c = Company()
        val run = c.mixedRun()
        val bank = c.bank()
        c.verifyBanks()
        val staff = c.staff(run)

        fun file(code: String) = staff.getValue(code).first

        val both = listOf(file("G-2") to "5001", file("G-3") to "5002")
        // E6: a cheque missing, one for a transfer employee, a repeated employee, an employee outside the run.
        c
            .pay(run, bank, cheques = both.take(1))
            .expectError(422, "PRL_CHEQUES_MISMATCH")
            .andExpect(jsonPath("$.params.employees[0]").value("G-3"))
        c
            .pay(run, bank, cheques = both + (file("G-1") to "5003"))
            .expectError(422, "PRL_CHEQUES_MISMATCH")
            .andExpect(jsonPath("$.params.employees[0]").value("G-1"))
        c
            .pay(run, bank, cheques = both + (file("G-2") to "5004"))
            .expectError(422, "PRL_CHEQUES_MISMATCH")
            .andExpect(jsonPath("$.params.employees[0]").value("G-2"))
        val stranger = UUID.randomUUID().toString()
        c
            .pay(run, bank, cheques = both + (stranger to "5005"))
            .expectError(422, "PRL_CHEQUES_MISMATCH")
            .andExpect(jsonPath("$.params.employees[0]").value(stranger))
        c.pay(run, bank, cheques = emptyList()).expectError(422, "PRL_CHEQUES_MISMATCH")
        // E3: a number of 21 digits or not digits, the same number twice (leading zeros do not tell them apart), a reference too short
        // or missing while someone is paid by transfer.
        c
            .pay(run, bank, cheques = listOf(file("G-2") to "1".repeat(21), file("G-3") to "5002"))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("cheques[0].number"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        c
            .pay(run, bank, cheques = listOf(file("G-2") to "5001", file("G-3") to "05001"))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("cheques[1].number"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
        c
            .pay(run, bank, reference = "TR", cheques = both)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("transferReference"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_SHORT"))
        c
            .pay(run, bank, reference = null, cheques = both)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))

        // E8: a reference held by another live document of the account, the transfer's and then a cheque's (leading zeros ignored).
        fun hold(
            kind: String,
            reference: String,
            type: String,
        ) = c.owner(
            "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id) " +
                "VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$bank', '$kind', bank_reference_key('$kind', '$reference'), '$type', " +
                "'${UUID.randomUUID()}')",
        )
        hold("TRANSFERENCIA", "TRF-USED", "BANK_MOVEMENT")
        c.pay(run, bank, reference = "trf-used", cheques = both).expectError(409, "TRE_REFERENCE_DUPLICATE")
        hold("CHEQUE", "7001", "SUPPLIER_PAYMENT")
        c
            .pay(run, bank, reference = "TRF-NEW", cheques = listOf(file("G-2") to "5001", file("G-3") to "07001"))
            .expectError(409, "TRE_REFERENCE_DUPLICATE")
        // Nothing was written, and no reference stayed claimed: the transfer's claim of the last attempt went with its transaction.
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_payment") { it.getLong(1) }.single())
        assertEquals(
            0L,
            c.query("SELECT count(*) FROM bank_reference WHERE document_type = 'PAYROLL_PAYMENT'") { it.getLong(1) }.single(),
        )
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
        c.pay(run, bank, reference = "TRF-NEW", cheques = both).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-021-07 only the employees paid by transfer need verified bank details`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyOnSubmit = false
        // Nobody is verified: the two paid by transfer are named, the two paid by cheque are not.
        val refused = c.act(run, "submit", c.hr).expectError(422, "PRL_BANK_NOT_VERIFIED")
        assertEquals(listOf("G-1", "G-4"), refused.read<List<String>>("$.params.employees"))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_run_recipient") { it.getLong(1) }.single())
        c.verifyBanks()
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals(4L, c.query("SELECT count(*) FROM payroll_run_recipient WHERE run_id = '$run'") { it.getLong(1) }.single())
        assertEquals(
            2L,
            c.query("SELECT count(*) FROM payroll_run_recipient WHERE run_id = '$run' AND method = 'CHEQUE'") { it.getLong(1) }.single(),
        )
    }

    @Test
    fun `TC-PRL-026-09 a run of employees all paid by cheque has no transfer, no reference and needs no bank details`() {
        val c = Company()
        c.file("G-1", method = "CHEQUE")
        val period = c.open("Q2", "2026-11")
        c.import(period, row("G-1", "2026-11-17", hours = 14_000)).andExpect(status().isCreated)
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        c.approved(run)
        val bank = c.bank()
        val staff = c.staff(run)
        val net = staff.getValue("G-1").second
        val cheque = listOf(staff.getValue("G-1").first to "000123")
        // No reference when nobody is paid by transfer; the cheque is required.
        c
            .pay(run, bank, cheques = cheque)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("transferReference"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        c.pay(run, bank, reference = null).expectError(422, "PRL_CHEQUES_MISMATCH")
        val paid = c.pay(run, bank, reference = null, cheques = cheque).andExpect(status().isCreated)
        assertEquals(0, paid.read<Int>("$.payments[0].transferAmount"))
        assertEquals(null, paid.read<String?>("$.payments[0].transferReference"))
        assertEquals(listOf(net), c.bankCredits(paid.read("$.payments[0].entryId")))
        assertEquals(
            listOf("CHEQUE" to 1L),
            c.query("SELECT voucher_kind, count(*) FROM bank_reference WHERE document_type = 'PAYROLL_PAYMENT' GROUP BY voucher_kind") {
                it.getString(1) to it.getLong(2)
            },
        )
        // TC-PRL-027-02: a run paid only by cheque gives the header row alone.
        val rows =
            csvRows(c.payer.getWith("$runs/$run/payment/bank-file${c.lotQ(run)}", mapOf("Accept" to "text/csv")).andExpect(status().isOk))
        assertEquals(listOf("\"Cuenta\",\"Tipo de cuenta\",\"Nombre\",\"Monto\",\"Referencia\""), rows)
        assertEquals(
            "000123",
            c.hr
                .get("$runs/$run/payslips")
                .read<String>("$.payslips[0].chequeNumber"),
        )
    }

    @Test
    fun `TC-PRL-029-02 a voided payment frees its transfer reference and keeps its cheque numbers`() {
        val c = Company()
        val run = c.mixedRun()
        val bank = c.bank()
        c.verifyBanks()
        val staff = c.staff(run)
        val cheques = listOf(staff.getValue("G-2").first to "8001", staff.getValue("G-3").first to "8002")
        val paid = c.pay(run, bank, client = c.payerVoider, reference = "TRF-900", cheques = cheques).andExpect(status().isCreated)
        val payment = paid.read<String>("$.payments[0].id")

        fun live(kind: String) =
            c
                .query(
                    "SELECT count(*) FROM bank_reference WHERE document_id = '$payment' AND voucher_kind = '$kind' AND released_at IS NULL",
                ) { it.getLong(1) }
                .single()
        assertEquals(1L, live("TRANSFERENCIA"))
        assertEquals(2L, live("CHEQUE"))
        c.act(run, "payment/void", c.voider, """{"reason":"Cuenta equivocada"}""").andExpect(status().isOk)
        assertEquals(0L, live("TRANSFERENCIA"))
        assertEquals(2L, live("CHEQUE"))
        // The same cheque numbers are not typed again, new ones are; the transfer's reference is free for the next payment.
        c.pay(run, bank, reference = "TRF-900", cheques = cheques).expectError(409, "TRE_REFERENCE_DUPLICATE")
        val again =
            c
                .pay(
                    run,
                    bank,
                    reference = "TRF-900",
                    cheques =
                        listOf(
                            staff.getValue("G-2").first to "8003",
                            staff.getValue("G-3").first to "8004",
                        ),
                ).andExpect(status().isCreated)
        assertEquals(listOf("ANULADO", "PAGADO"), again.read<List<String>>("$.payments[*].status"))
        assertEquals(listOf("8001", "8002"), again.read<List<String>>("$.payments[0].cheques[*].number"))
        assertEquals(listOf("8003", "8004"), again.read<List<String>>("$.payments[1].cheques[*].number"))
    }

    @Test
    fun `TC-PRL-019-03 the run shows the last return's reason after it is sent again, and each employee's method`() {
        val c = Company()
        val period = c.guardPeriod()
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(null, c.hr.get("$runs/$run").read<String?>("$.returnReason"))
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "reject", c.reviewer, """{"reason":"Revisar las horas"}""").andExpect(status().isOk)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.approve(run)
        val closed = c.hr.get("$runs/$run").andExpect(status().isOk)
        assertEquals("Revisar las horas", closed.read<String>("$.returnReason"))
        assertEquals("APROBADA", closed.read<String>("$.status"))
        assertEquals(listOf("TRANSFERENCIA"), closed.read<List<String>>("$.employees[*].paymentMethod"))
        assertNotNull(closed.read<String>("$.reviewedBy"))
        assertNotNull(closed.read<String>("$.approvedBy"))
        assertNull(closed.read<String>("$.closedBy"))
        assertNull(closed.read<String>("$.entryNumber"))
    }

    @Test
    fun `TC-PRL-026-07 an approved run is not paid and another company's run is not found`() {
        val a = Company()
        val period = a.guardPeriod()
        val run = a.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        a.approve(run)
        val bank = a.bank()
        a.verifyBanks()
        assertEquals("APROBADA", a.hr.get("$runs/$run").read<String>("$.status"))
        // An approved run is paid by its lot; another company's run and lot are not found.
        val b = Company()
        b.pay(run, b.bank(), lot = a.lotOf(run)).andExpect(status().isNotFound)
        assertEquals(0L, a.query("SELECT count(*) FROM payroll_payment") { it.getLong(1) }.single())
    }

    /** The SQL of a direct insert of a payment of [lot] of [run], by [by] (the run's approver by default), dated [date], of [amount]. */
    private fun Company.insertLotPayment(
        run: String,
        lot: String,
        bank: UUID,
        date: String,
        amount: Long? = null,
        by: String = "r.approved_by",
        withLot: Boolean = true,
    ): String {
        val cents = amount ?: query("SELECT amount FROM payroll_lot WHERE id = '$lot'") { it.getLong(1) }.single()
        return "INSERT INTO payroll_payment (id, tenant_id, run_id, lot_id, bank_account_id, payment_date, amount, transfer_amount, " +
            "transfer_reference, status, entry_id, created_by) SELECT '${UUID.randomUUID()}', r.tenant_id, r.id, " +
            (if (withLot) "'$lot'" else "NULL") + ", '$bank', '$date', $cents, $cents, 'REF-0001', 'PAGADO', '${UUID.randomUUID()}', $by " +
            "FROM payroll_run r WHERE r.id = '$run'"
    }

    @Test
    fun `TC-PRL-026-23 the database keeps every guard of the lot's payment, for every writer`() {
        val c = Company()
        val period = c.guardPeriod()
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        val bank = c.bank()
        c.approve(run)
        val lot = checkNotNull(c.lotOf(run))
        val amount = c.query("SELECT amount FROM payroll_lot WHERE id = '$lot'") { it.getLong(1) }.single()
        // A payment of an approved run with no lot, a part of the lot, before the period's end, from an inactive account, by the approver.
        assertTrue(
            c.refusedWith(c.insertLotPayment(run, lot, bank, "2026-12-01", withLot = false))!!.contains("without a lot only on a CERRADA"),
        )
        assertTrue(
            c.refusedWith(c.insertLotPayment(run, lot, bank, "2026-12-01", amount = amount - 1))!!.contains("the lot's whole amount"),
        )
        assertTrue(c.refusedWith(c.insertLotPayment(run, lot, bank, "2026-11-29"))!!.contains("on or after its period's end"))
        assertTrue(
            c
                .refusedWith(
                    c.insertLotPayment(run, lot, c.bank("111020102", active = false), "2026-12-01", by = "'${UUID.randomUUID()}'"),
                )!!
                .contains("an active bank account"),
        )
        assertTrue(
            c
                .refusedWith(c.insertLotPayment(run, lot, bank, "2026-12-01"))!!
                .contains("the payer is none of the run's makers, reviewer, approver and case deciders"),
        )
        // No bare UPDATE pays the run.
        assertTrue(
            c
                .refusedWith("UPDATE payroll_run SET status = 'PAGADA', version = version + 1 WHERE id = '$run'")!!
                .contains("PAGADA only once every lot is paid"),
        )
        // Pay it for real, then break what is left.
        c.pay(run, bank, client = c.payerVoider).andExpect(status().isCreated)
        val payment = c.query("SELECT id::text FROM payroll_payment WHERE run_id = '$run'") { it.getString(1) }.single()
        val recorder = c.query("SELECT created_by::text FROM payroll_payment WHERE id = '$payment'") { it.getString(1) }.single()
        val entry = c.query("SELECT entry_id::text FROM payroll_payment WHERE id = '$payment'") { it.getString(1) }.single()
        assertTrue(
            c.refusedWith("UPDATE payroll_payment SET amount = 1, version = version + 1 WHERE id = '$payment'")!!.contains("never change"),
        )
        // A second live payment of the same lot.
        assertTrue(c.refusedWith(c.insertLotPayment(run, lot, bank, "2026-12-01", by = "'${UUID.randomUUID()}'")) != null)
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$recorder', " +
                        "version = version + 1 WHERE id = '$payment'",
                )!!
                .contains("whoever recorded a payment cannot void it"),
        )
        val voidSet = "status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', version = version + 1"
        // Voided alone, the payment would leave its lot and its run paid.
        val alone = c.refusedWith("UPDATE payroll_payment SET $voidSet WHERE id = '$payment'")!!
        assertTrue(alone.contains("voided while its run is PAGADA") || alone.contains("its entry must be the lot's NOM"), alone)
        assertTrue(c.refusedWith("DELETE FROM payroll_payment WHERE id = '$payment'") != null)
        assertTrue(c.refusedWith("TRUNCATE payroll_payment") != null)
        // Its entry cannot be voided alone (BR-JRN-014).
        assertTrue(c.refusedWith("UPDATE journal_entry SET status = 'VOIDED', version = version + 1 WHERE id = '$entry'") != null)
        // A run paid by a bare lot move: the lot back to POR_PAGAR with its payment standing, or the run APROBADA with no lot to pay.
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_lot SET status = 'POR_PAGAR', bank_account_id = NULL, version = version + 1 WHERE id = '$lot'",
                )!!
                .contains("back to POR_PAGAR with its payment voided"),
        )
        assertTrue(
            c
                .refusedWith("UPDATE payroll_run SET status = 'APROBADA', version = version + 1 WHERE id = '$run'")!!
                .contains("back to APROBADA only with a lot to pay again"),
        )
        // Nothing of it stuck.
        assertEquals("PAGADA", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals("PAGADO", c.query("SELECT status FROM payroll_lot WHERE id = '$lot'") { it.getString(1) }.single())
    }

    // ---- slice 20h: the aguinaldo and Bono 14 runs (UC-PRL-017, BR-PRL-036) ----------------------------------------------------------

    private fun Company.benefit(
        period: String,
        kind: String,
        part: String? = null,
        employees: List<String>? = null,
        frequency: String = "MENSUAL",
    ): ResultActions =
        hr.post(
            runs,
            """{"periodId":"$period","kind":"$kind","frequency":"$frequency"""" +
                (part?.let { ""","aguinaldoPart":"$it"""" } ?: "") +
                (employees?.let { ids -> ""","employees":[${ids.joinToString(",") { """{"employeeId":"$it"}""" }}]""" } ?: "") + "}",
            key(),
        )

    /** The closed ordinary run of a monthly period (its accruals are the provisions the benefit draws on). */
    private fun Company.refusal(sql: String): String = checkNotNull(refusedWith(sql)) { "not refused: $sql" }

    private fun Company.approveOrdinary(period: String): String {
        val run = prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        close(run)
        return run
    }

    @Test
    fun `TC-PRL-017-06 an aguinaldo run draws the provision and books the shortfall, approved, posted and paid as any run`() {
        val c = Company()
        c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.approveOrdinary(period)
        // Hired on 1 February 2026: 303 days of 365 of the salary 400 228 is 332 244; the November accrual of 1/12 (33 352) is the
        // provision the employee holds, so the shortfall booked to the expense is 298 905.
        val created = c.benefit(period, "AGUINALDO").andExpect(status().isCreated)
        assertEquals("FULL", created.read<String>("$.aguinaldoPart"))
        assertEquals("AGUINALDO", created.read<String>("$.kind"))
        val concepts = created.concepts("A-1")
        assertEquals(332_244, concepts["AGUINALDO_PAGO"])
        assertEquals(298_892, concepts["PROVISION_AGUINALDO"])
        assertEquals(setOf("AGUINALDO_PAGO", "PROVISION_AGUINALDO"), concepts.keys)
        assertEquals(332_244, created.read<Int>("$.gross"))
        assertEquals(0, created.read<Int>("$.deductions"))
        assertEquals(332_244, created.read<Int>("$.net"))
        assertEquals(0, created.read<Int>("$.employerCost"))
        assertEquals(298_892, created.read<Int>("$.provisions"))
        // The exemption's parameter is provisional until the reviewer signs it.
        assertTrue(created.read<List<String>>("$.pendingKeys").contains("AGUINALDO_BONO14_EXENTO_PCT"))
        val run = created.read<String>("$.id")
        // The entry's preview: the provision debited for the whole payment, the shortfall expensed and credited to it, the net owed.
        val preview = created.read<List<Map<String, Any?>>>("$.entryPreview")

        fun side(
            role: String,
            key: String,
        ) = preview.filter { it["role"] == role }.sumOf { (it[key] as Number).toLong() }
        assertEquals(332_244, side("PROVISION_AGUINALDO", "debit"))
        assertEquals(298_892, side("PAYROLL_AGUINALDO", "debit"))
        assertEquals(298_892, side("PROVISION_AGUINALDO", "credit"))
        assertEquals(332_244, side("SALARIES_PAYABLE", "credit"))
        assertEquals(631_136, preview.sumOf { (it["debit"] as Number).toLong() })
        assertEquals(preview.sumOf { (it["debit"] as Number).toLong() }, preview.sumOf { (it["credit"] as Number).toLong() })
        // Nobody is paid twice: the employee holds a live payment, so a second whole run has no one to pay.
        c.benefit(period, "AGUINALDO").expectError(422, "PRL_RUN_EMPTY")
        // Three people, as any run; the entry holds the preview's lines.
        c.approve(run)
        c.verifyBanks()
        c.payLot(run)
        assertEquals("PAGADA", c.hr.get("$runs/$run").read<String>("$.status"))
        val entry = c.nomEntry(run)
        assertEquals(
            332_244L,
            c
                .query(
                    "SELECT debit FROM journal_entry_line WHERE entry_id = '$entry' AND account_id = '${c.chart.getValue("231010201")}' " +
                        "AND debit > 0",
                ) { it.getLong(1) }
                .single(),
        )
        assertEquals(2, auditEvents(c.tenant, "payroll_run.approve").size)
        assertEquals(332_244, c.hr.get("$runs/$run").read<Int>("$.payments[0].amount"))
    }

    @Test
    fun `TC-PRL-017-06 a voided aguinaldo run frees the employee, the preparer is refused its void`() {
        val c = Company()
        c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        c.act(run, "void", c.hr, """{"reason":"Error"}""").expectError(403, "AUTH_FORBIDDEN")
        val voided = c.act(run, "void", c.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertEquals("ANULADA", voided.read<String>("$.status"))
        // Voided, the run no longer counts: the whole aguinaldo can be prepared again.
        c.benefit(period, "AGUINALDO").andExpect(status().isCreated)
    }

    /** Closes the accounting month of [period]'s end after the run was prepared, as the owner with the guard's triggers off. */
    private fun Company.closeNovember() =
        owner(
            "ALTER TABLE accounting_period DISABLE TRIGGER USER; " +
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2026 AND month = 11; " +
                "ALTER TABLE accounting_period ENABLE TRIGGER USER",
        )

    @Test
    fun `TC-PRL-017-06 an aguinaldo closed after its month closed posts today with its date kept, is paid and voided`() {
        val c = Company()
        c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        c.verifyBanks()
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.closeNovember()
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        // BR-JRN-018: the entry keeps the document's date, 30 November, and posts on a later day in an open month.
        c.payLot(run, date = "2026-12-01")
        assertEquals("PAGADA", c.hr.get("$runs/$run").read<String>("$.status"))
        val entry = c.nomEntry(run)
        val dates =
            c
                .query("SELECT document_date::text, entry_date::text FROM journal_entry WHERE id = '$entry'") {
                    it.getString(1) to it.getString(2)
                }.single()
        assertEquals("2026-11-30" to "2026-12-01", dates)
        // The payment's void by another person reverses it, today (BR-JRN-019); the run is approved again.
        c.act(run, "payment/void", c.payerVoider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertEquals("VOIDED", c.query("SELECT status FROM journal_entry WHERE id = '$entry'") { it.getString(1) }.single())
    }

    @Test
    fun `TC-PRL-017-06 an aguinaldo closed after its month closed is paid as any run`() {
        val c = Company()
        c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        c.verifyBanks()
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.closeNovember()
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        val paid = c.pay(run, c.bank()).andExpect(status().isCreated)
        assertEquals("PAGADA", paid.read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-017-07 the halves are runs for the employees chosen, the first in December and the second the rest`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        c.file("A-2", admin = true, salary = 600_000)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        // A half needs its employees; a whole run takes none.
        c.benefit(period, "AGUINALDO", part = "FIRST_HALF").expectError(400, "VALIDATION_FAILED")
        c.benefit(period, "AGUINALDO", part = "FULL", employees = listOf(file)).expectError(400, "VALIDATION_FAILED")
        c
            .benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(UUID.randomUUID().toString()))
            .expectError(400, "VALIDATION_FAILED")
        // Half of 332 244 for the one chosen, nothing for the other.
        val first = c.benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(file)).andExpect(status().isCreated)
        assertEquals("FIRST_HALF", first.read<String>("$.aguinaldoPart"))
        assertEquals(1, first.read<Int>("$.employeeCount"))
        assertEquals(166_122, first.concepts("A-1")["AGUINALDO_PAGO"])
        val firstRun = first.read<String>("$.id")
        // The second half follows an approved first half, not a draft; the same half twice is refused.
        c
            .benefit(period, "AGUINALDO", part = "SECOND_HALF", employees = listOf(file))
            .expectError(409, "PRL_BENEFIT_EMPLOYEE_INVALID")
            .andExpect(jsonPath("$.params.reason").value("NO_FIRST_HALF"))
        c
            .benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(file))
            .expectError(409, "PRL_BENEFIT_EMPLOYEE_INVALID")
            .andExpect(jsonPath("$.params.reason").value("ALREADY_PAID"))
        // The whole run pays the others, A-2 alone: A-1 holds a live half.
        val rest = c.benefit(period, "AGUINALDO").andExpect(status().isCreated)
        assertEquals(1, rest.read<Int>("$.employeeCount"))
        assertEquals(null, rest.concepts("A-1")["AGUINALDO_PAGO"])
        assertTrue((rest.concepts("A-2")["AGUINALDO_PAGO"] ?: 0) > 0)
        c.close(firstRun)
        val second = c.benefit(period, "AGUINALDO", part = "SECOND_HALF", employees = listOf(file)).andExpect(status().isCreated)
        assertEquals(166_122, second.concepts("A-1")["AGUINALDO_PAGO"])
        // Recomputed, the draft keeps its employees and its half.
        val recomputed = c.act(second.read<String>("$.id"), "recompute", c.hr).andExpect(status().isOk)
        assertEquals("SECOND_HALF", recomputed.read<String>("$.aguinaldoPart"))
        assertEquals(166_122, recomputed.concepts("A-1")["AGUINALDO_PAGO"])
        // The first half stays while the second half that follows it lives (the void is refused with a code), once its payment is voided.
        c.act(firstRun, "payment/void", c.voider, """{"reason":"Error"}""").andExpect(status().isOk)
        c
            .act(firstRun, "void", c.voider, """{"reason":"Error"}""")
            .expectError(409, "PRL_BENEFIT_HALF_IN_USE")
            .andExpect(jsonPath("$.params.run").value(second.read<String>("$.id")))
        // Nothing is left of A-1's aguinaldo once the second half lives (the first half paid again).
        c.payLot(firstRun)
        c
            .benefit(period, "AGUINALDO", part = "SECOND_HALF", employees = listOf(file))
            .expectError(409, "PRL_BENEFIT_EMPLOYEE_INVALID")
            .andExpect(jsonPath("$.params.reason").value("NOTHING_DUE"))
    }

    @Test
    fun `TC-PRL-017-08 a Bono 14 run pays the average salary of the year ending in June, in the period that closes it`() {
        val c = Company()
        c.file("A-1", admin = true)
        val june = c.open("MES", "2026-06")
        c.validate(june).andExpect(status().isOk)
        // Hired on 1 February 2026: 150 days of 365 of 400 228 is 164 477, the provision covering none of it.
        val created = c.benefit(june, "BONO14").andExpect(status().isCreated)
        assertEquals("BONO14", created.read<String>("$.kind"))
        val concepts = created.concepts("A-1")
        assertEquals(164_477, concepts["BONO14_PAGO"])
        assertEquals(164_477, concepts["PROVISION_BONO14"])
        val run = created.read<String>("$.id")
        assertEquals(
            null,
            c.query("SELECT aguinaldo_part FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single(),
        )
        c.approve(run)
        c.payLot(run)
        val entry = c.nomEntry(run)
        assertEquals(
            164_477L,
            c
                .query(
                    "SELECT debit FROM journal_entry_line WHERE entry_id = '$entry' AND account_id = '${c.chart.getValue("231010202")}' " +
                        "AND debit > 0",
                ) { it.getLong(1) }
                .single(),
        )
        // A second whole run has no one left.
        c.benefit(june, "BONO14").expectError(422, "PRL_RUN_EMPTY")
        // A benefit hangs on the period that closes its year: 30 June, 30 November.
        val november = c.open("MES", "2026-11")
        c.validate(november).andExpect(status().isOk)
        c.benefit(november, "BONO14").expectError(422, "PRL_BENEFIT_PERIOD_INVALID").andExpect(jsonPath("$.params.expected").value("06-30"))
        c.benefit(june, "AGUINALDO").expectError(422, "PRL_BENEFIT_PERIOD_INVALID").andExpect(jsonPath("$.params.expected").value("11-30"))
    }

    @Test
    fun `TC-PRL-017-09 the database keeps the benefit runs' shape and pays nobody twice, for every writer`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        // The part is the run's own, from its insert, and never changes.
        assertTrue(
            c
                .refusal(
                    "UPDATE payroll_run SET aguinaldo_part = 'FIRST_HALF', version = version + 1 " +
                        "WHERE id = '$run'",
                ).contains("never changes"),
        )
        // A benefit run's shape: the part exactly for the aguinaldo, the period ending where the year ends.
        val june = c.open("MES", "2026-06")
        c.validate(june).andExpect(status().isOk)
        val copy = { number: String, id: String, kind: String, part: String, onJune: Boolean ->
            "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, aguinaldo_part, frequency, status, " +
                "prepared_by, validated_by, validated_at, gross, deductions, net, employer_cost, provisions, employee_count, " +
                "line_count, created_by) " +
                "SELECT '$id', r.tenant_id, '$number', pp.id, pp.end_date, '$kind', $part, r.frequency, 'BORRADOR', r.prepared_by, " +
                "pp.validated_by, pp.validated_at, r.gross, r.deductions, r.net, r.employer_cost, r.provisions, r.employee_count, " +
                "r.line_count, r.prepared_by FROM payroll_run r JOIN payroll_period pp ON pp.id = " +
                (if (onJune) "'$june'" else "r.period_id") + " WHERE r.id = '$run'"
        }

        fun shape(
            number: String,
            kind: String,
            part: String,
            onJune: Boolean,
        ) {
            val message = c.refusal(copy(number, UUID.randomUUID().toString(), kind, part, onJune))
            assertTrue(message.contains("payroll_run_benefit_ck"), message)
        }
        // Each clause alone: an aguinaldo with no part, a part on Bono 14, Bono 14 on 30 November, an aguinaldo on 30 June.
        shape("NOM-2026-900001", "AGUINALDO", "NULL", false)
        shape("NOM-2026-900002", "BONO14", "'FULL'", true)
        shape("NOM-2026-900003", "BONO14", "NULL", false)
        shape("NOM-2026-900007", "AGUINALDO", "'FULL'", true)
        // Only the payment's and the provision's concepts, and a provision line never above the payment.
        assertTrue(
            c
                .refusal(
                    "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, amount, branch_id) " +
                        "SELECT tenant_id, run_id, 998, payroll_employee_id, 'ISR', 100, branch_id FROM payroll_run_line " +
                        "WHERE run_id = '$run' LIMIT 1; " +
                        "UPDATE payroll_run SET deductions = deductions + 100, net = net - 100, line_count = line_count + 1, " +
                        "updated_by = prepared_by, version = version + 1 WHERE id = '$run'",
                ).contains("holds only the concepts of its kind"),
        )
        assertTrue(
            c
                .refusal(
                    "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, amount, branch_id) " +
                        "SELECT tenant_id, run_id, 998, payroll_employee_id, 'PROVISION_AGUINALDO', 100, branch_id " +
                        "FROM payroll_run_line WHERE run_id = '$run' LIMIT 1; " +
                        "UPDATE payroll_run SET provisions = provisions + 100, line_count = line_count + 1, " +
                        "updated_by = prepared_by, version = version + 1 WHERE id = '$run'",
                ).contains("is the shortfall of its employee's payment"),
        )
        // One payment line per employee in a run, for every writer.
        assertTrue(
            c
                .refusal(
                    "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, amount, branch_id) " +
                        "SELECT tenant_id, run_id, 997, payroll_employee_id, 'AGUINALDO_PAGO', 1, branch_id FROM payroll_run_line " +
                        "WHERE run_id = '$run' AND concept = 'AGUINALDO_PAGO' LIMIT 1",
                ).contains("payroll_run_line_benefit_uq"),
        )
        // A second live run of the same kind and year paying the same employee, but not a pair of halves.
        val twin = UUID.randomUUID().toString()
        val lines =
            "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, quantity, amount, branch_id, " +
                "cost_centre_id, business_line_id, project_id) SELECT tenant_id, '$twin', line_no, payroll_employee_id, concept, " +
                "quantity, amount, branch_id, cost_centre_id, business_line_id, project_id FROM payroll_run_line WHERE run_id = '$run'"
        assertTrue(
            c
                .refusal(copy("NOM-2026-900004", twin, "AGUINALDO", "'FULL'", false) + "; " + lines)
                .contains("an employee is paid once a year in a AGUINALDO run"),
        )
        assertTrue(
            c
                .refusal(copy("NOM-2026-900005", twin, "AGUINALDO", "'FIRST_HALF'", false) + "; " + lines)
                .contains("an employee is paid once a year"),
        )
        // A second half with no first half of the year behind it (the whole run discarded first, so nothing else is live).
        c.act(run, "discard", c.hr).andExpect(status().isOk)
        assertTrue(
            c
                .refusal(copy("NOM-2026-900006", twin, "AGUINALDO", "'SECOND_HALF'", false) + "; " + lines)
                .contains("the second half of an aguinaldo follows a first half of the same year"),
        )
        assertNotNull(file)
    }

    @Test
    fun `TC-PRL-017-09 a first half that is no longer live leaves no second half behind, for every writer`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val first = c.benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(file)).andExpect(status().isCreated)
        val firstRun = first.read<String>("$.id")
        c.close(firstRun)
        c.benefit(period, "AGUINALDO", part = "SECOND_HALF", employees = listOf(file)).andExpect(status().isCreated)
        // The first half annulled behind the application's back: the proof of the first half's own row refuses it.
        val refused =
            c.refusal(
                "ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_guard_tg; " +
                    "UPDATE payroll_run SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = prepared_by " +
                    "WHERE id = '$firstRun'; " +
                    "DO \$\$ BEGIN PERFORM payroll_run_benefit_agrees('${c.tenant}', '$firstRun'); END \$\$",
            )
        assertTrue(refused.contains("stays while a second half of the same year follows it"), refused)
    }

    // ---- T-PRL P4 (BR-PRL-036 rev., 048, 050): the 20h run nets the paid applications ---------------------------------------------

    private val benefits = "/api/v1/payroll"

    /** An approved aguinaldo opening of [amount] for the cycle of December 2025 (the one a November run pays), recorded by human resources. */
    private fun Company.opening(
        file: String,
        amount: Long,
        approved: Boolean = true,
    ): String {
        val id =
            hr
                .post(
                    "$benefits/employees/$file/benefit-openings",
                    """{"benefit":"AGUINALDO","cycleStart":"2025-12-01","amount":$amount,"reference":"Saldo inicial demo"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        if (approved) decider.post("$benefits/benefit-openings/$id/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        return id
    }

    /** An application of [amount] requested by human resources, approved by the decider and paid by the payer (cheque), the PAGADA id. */
    private fun Company.paidApplication(
        file: String,
        amount: Long,
        bank: UUID,
        cheque: String = "1001",
    ): String {
        val id =
            hr
                .post(
                    "$benefits/employees/$file/benefit-applications",
                    """{"benefit":"AGUINALDO","amount":$amount,"date":"2026-11-10","reference":"Solicitud demo"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        decider.post("$benefits/benefit-applications/$id/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        payer
            .post(
                "$benefits/benefit-applications/$id/payment",
                """{"bankAccountId":"$bank","date":"2026-11-20","method":"CHEQUE","reference":"$cheque"}""",
                key(),
            ).andExpect(status().isCreated)
        return id
    }

    private fun Company.netted(application: String): String? =
        query("SELECT netted_run_id::text FROM payroll_benefit_application WHERE id = '$application'") { it.getString(1) }.single()

    private fun Company.voidApplication(application: String): ResultActions {
        val version = query("SELECT version FROM payroll_benefit_application WHERE id = '$application'") { it.getLong(1) }.single()
        return voider.post(
            "$benefits/benefit-applications/$application/void",
            """{"reason":"Error de captura"}""",
            mapOf("If-Match" to "\"$version\"") + key(),
        )
    }

    private fun ResultActions.side(
        role: String,
        key: String,
    ): Long =
        JsonPath
            .read<List<Number>>(andReturn().response.contentAsString, "$.entryPreview[?(@.role == '$role')].$key")
            .sumOf { it.toLong() }

    @Test
    fun `TC-PRL-017-26 a full aguinaldo nets a paid application`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        // An opening that holds more than the statutory amount of 332 244: no shortfall, the application of 50 000 is netted.
        c.opening(file, 1_000_000)
        c.paidApplication(file, 50_000, bank)
        val created = c.benefit(period, "AGUINALDO").andExpect(status().isCreated)
        val concepts = created.concepts("A-1")
        assertEquals(332_244, concepts["AGUINALDO_PAGO"])
        assertEquals(-50_000, concepts["APLICACION_NETEADA"])
        assertNull(concepts["PROVISION_AGUINALDO"], "the opening covers the payment: no shortfall line")
        // The netted line is an earning of the run: the employee's net is the amount less the application.
        assertEquals(282_244, created.read<Int>("$.net"))
        assertEquals(0, created.read<Int>("$.deductions"))
        assertEquals(0, created.read<Int>("$.provisions"))
        assertEquals(282_244, created.side("PROVISION_AGUINALDO", "debit"))
        assertEquals(282_244, created.side("SALARIES_PAYABLE", "credit"))
        assertEquals(0, created.side("PAYROLL_AGUINALDO", "debit"))
    }

    @Test
    fun `TC-PRL-033-07 the salary book's yearly totals count a netted application where it was paid`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(file, 1_000_000)
        // The application of 50 000 is paid on 2026-11-20 and netted by the aguinaldo run of 332 244.
        c.paidApplication(file, 50_000, bank)
        c.close(c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id"))
        val book = c.decider.get("/api/v1/payroll/reports/salary-book?year=2026").andExpect(status().isOk)
        val person = "$.employees[?(@.employeeCode == 'A-1')]"
        // The run's row is as it was: the netting line is in it, so its net is the amount less the application.
        assertEquals(1, book.read<List<Any>>("$person.rows[*]").size)
        assertEquals(-50_000, book.read<List<Int>>("$person.rows[0].figures.nettedApplication").single())
        assertEquals(282_244, book.read<List<Int>>("$person.rows[0].figures.net").single())
        // The year adds the application where the monthly page counts it: the employee received the statutory amount once.
        assertEquals(332_244, book.read<List<Int>>("$person.yearTotals.net").single())
        assertEquals(332_244, book.read<List<Int>>("$person.totals.net").single())
        assertEquals(332_244, book.read<List<Int>>("$person.totals.gross").single())
        assertEquals(0, book.read<List<Int>>("$person.totals.nettedApplication").single())
        assertEquals(332_244, book.read<List<Int>>("$person.yearTotals.aguinaldo").single())
        assertEquals(332_244, book.read<Int>("$.totals.net"))
    }

    @Test
    fun `TC-PRL-060-03 a netted application counts once in the account`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(file, 1_000_000)
        val application = c.paidApplication(file, 50_000, bank)

        fun aguinaldo(): Map<String, Any> =
            JsonPath
                .read<List<Map<String, Any>>>(
                    c.decider
                        .get("$benefits/employees/$file/benefits")
                        .andExpect(status().isOk)
                        .andReturn()
                        .response.contentAsString,
                    "$.accounts[?(@.benefit == 'AGUINALDO' && @.cycleStart == '2025-12-01')]",
                ).single()
        // Before the run: the application is a payment of the account, and nothing else is.
        val before = aguinaldo()
        assertEquals(50_000, (before["applied"] as Number).toInt())
        assertEquals(0, (before["paid"] as Number).toInt())
        // The run's close nets it: the run's line is the payment, the application is no longer counted a second time.
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        c.close(run)
        assertEquals(run, c.netted(application), "the close sets the netting")
        val after = aguinaldo()
        assertEquals(332_244, (after["paid"] as Number).toInt(), "the run's line")
        assertEquals(0, (after["applied"] as Number).toInt(), "the netted application is not applied twice")

        fun figure(
            account: Map<String, Any>,
            name: String,
        ) = (account[name] as Number).toLong()
        assertEquals(
            figure(after, "opening") + figure(after, "accrued") - 332_244,
            figure(after, "balance"),
            "the balance is what the statutory payment leaves: the 50 000 is not taken off again",
        )
    }

    @Test
    fun `TC-PRL-017-27 the opening counts in the provision held, a pending one does not`() {
        val c = Company()
        val covered = c.file("A-1", admin = true)
        c.file("A-2", admin = true)
        val pending = c.file("A-3", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(covered, 300_000)
        c.opening(pending, 300_000, approved = false)
        val created = c.benefit(period, "AGUINALDO").andExpect(status().isCreated)
        // 332 244 less the opening of 300 000 is the shortfall; the others hold nothing (an opening in PENDIENTE is not counted).
        assertEquals(32_244, created.concepts("A-1")["PROVISION_AGUINALDO"])
        assertEquals(332_244, created.concepts("A-2")["PROVISION_AGUINALDO"])
        assertEquals(332_244, created.concepts("A-3")["PROVISION_AGUINALDO"])
    }

    @Test
    fun `TC-PRL-017-28 the halves and a net below 0`() {
        val c = Company()
        val first = c.file("A-1", admin = true)
        val second = c.file("A-2", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(first, 1_000_000)
        c.opening(second, 1_000_000)
        c.paidApplication(first, 100_000, bank, cheque = "1001")
        c.paidApplication(second, 400_000, bank, cheque = "1002")
        // The first half nets nothing: its payment stays whole.
        val half = c.benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(first)).andExpect(status().isCreated)
        assertEquals(166_122, half.concepts("A-1")["AGUINALDO_PAGO"])
        assertNull(half.concepts("A-1")["APLICACION_NETEADA"])
        c.close(half.read<String>("$.id"))
        // The second half pays the rest of the statutory amount less the whole application (the line is the application, not a half).
        val rest = c.benefit(period, "AGUINALDO", part = "SECOND_HALF", employees = listOf(first)).andExpect(status().isCreated)
        assertEquals(166_122, rest.concepts("A-1")["AGUINALDO_PAGO"])
        assertEquals(-100_000, rest.concepts("A-1")["APLICACION_NETEADA"])
        assertEquals(66_122, rest.read<Int>("$.net"))
        // Another employee holds an application above the statutory amount: the whole run is refused, nothing is written.
        val before = c.query("SELECT count(*) FROM payroll_run WHERE tenant_id = '${c.tenant}'") { it.getLong(1) }.single()
        c
            .benefit(period, "AGUINALDO")
            .expectError(422, "PRL_NET_NEGATIVE")
            .andExpect(jsonPath("$.params.employees[0]").value("A-2"))
        assertEquals(before, c.query("SELECT count(*) FROM payroll_run WHERE tenant_id = '${c.tenant}'") { it.getLong(1) }.single())
    }

    @Test
    fun `TC-PRL-017-29 a first half that would leave the application unnettable is refused`() {
        val c = Company()
        val over = c.file("A-1", admin = true)
        val fits = c.file("A-2", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(over, 1_000_000)
        c.opening(fits, 1_000_000)
        // The statutory amount is 332,244: a first half of 166,122 leaves 166,122 for the second half to net.
        c.paidApplication(over, 166_123, bank, cheque = "1001")
        c.paidApplication(fits, 166_122, bank, cheque = "1002")
        val before = c.query("SELECT count(*) FROM payroll_run WHERE tenant_id = '${c.tenant}'") { it.getLong(1) }.single()
        c
            .benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(over))
            .expectError(422, "PRL_NET_NEGATIVE")
            .andExpect(jsonPath("$.params.employees[0]").value("A-1"))
        assertEquals(before, c.query("SELECT count(*) FROM payroll_run WHERE tenant_id = '${c.tenant}'") { it.getLong(1) }.single())
        // An application that the second half can net exactly is accepted, and the first half still nets nothing.
        val half = c.benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(fits)).andExpect(status().isCreated)
        assertEquals(166_122, half.concepts("A-2")["AGUINALDO_PAGO"])
        assertNull(half.concepts("A-2")["APLICACION_NETEADA"])
        c.close(half.read<String>("$.id"))
        val rest = c.benefit(period, "AGUINALDO", part = "SECOND_HALF", employees = listOf(fits)).andExpect(status().isCreated)
        assertEquals(-166_122, rest.concepts("A-2")["APLICACION_NETEADA"])
        assertEquals(0, rest.read<Int>("$.net"))
    }

    @Test
    fun `TC-PRL-020-03 a recompute re-reads the applications`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(file, 1_000_000)
        val created = c.benefit(period, "AGUINALDO").andExpect(status().isCreated)
        val run = created.read<String>("$.id")
        val number = created.read<String>("$.number")
        assertNull(created.concepts("A-1")["APLICACION_NETEADA"])
        c.paidApplication(file, 50_000, bank)
        val recomputed = c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(-50_000, recomputed.concepts("A-1")["APLICACION_NETEADA"])
        assertEquals(282_244, recomputed.read<Int>("$.net"))
        assertEquals(number, recomputed.read<String>("$.number"))
    }

    @Test
    fun `TC-PRL-026-19 the lot's payment nets the applications`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(file, 1_000_000)
        val application = c.paidApplication(file, 50_000, bank)
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        assertNull(c.netted(application), "a draft nets nothing")
        val closed = c.close(run)
        assertEquals("PAGADA", closed.read<String>("$.status"))
        assertEquals(run, c.netted(application))
        c
            .voidApplication(application)
            .expectError(409, "PRL_APPLICATION_NETTED")
            .andExpect(jsonPath("$.params.run").value(run))
        val entry =
            c
                .query(
                    "SELECT entry_id::text FROM payroll_payment WHERE run_id = '$run' AND status = 'PAGADO'",
                ) { it.getString(1) }
                .single()
        assertEquals(
            282_244L,
            c
                .query(
                    "SELECT debit FROM journal_entry_line WHERE entry_id = '$entry' AND account_id = '${c.chart.getValue("231010201")}' " +
                        "AND debit > 0",
                ) { it.getLong(1) }
                .single(),
        )
    }

    @Test
    fun `TC-PRL-026-19 an application changed since the preparation`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(file, 1_000_000)
        val first = c.paidApplication(file, 50_000, bank, cheque = "1001")
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        // A second application paid after the preparation: the close would net another sum than the line shows.
        val second = c.paidApplication(file, 20_000, bank, cheque = "1002")
        c
            .pay(run, bank)
            .expectError(409, "PRL_DEDUCTION_CHANGED")
            .andExpect(jsonPath("$.params.employees[0]").value("A-1"))
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
        assertNull(c.netted(first))
        assertNull(c.netted(second))
    }

    @Test
    fun `TC-PRL-026-19 a first half paid after an application was paid is refused`() {
        val c = Company()
        val closing = c.file("A-1", admin = true)
        val drafted = c.file("A-2", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(closing, 1_000_000)
        c.opening(drafted, 1_000_000)
        // The statutory amount is 332,244: the first half pays 166,122 and leaves 166,122 for the second half to net.
        val first = c.paidApplication(closing, 100_000, bank, cheque = "1001")
        c.paidApplication(drafted, 100_000, bank, cheque = "1002")
        val run = c.benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(closing)).andExpect(status().isCreated)
        val approved = run.read<String>("$.id")
        c.approve(approved)
        val draft = c.benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(drafted)).andExpect(status().isCreated)
        val draftId = draft.read<String>("$.id")
        val lines = c.query("SELECT count(*) FROM payroll_run_line WHERE run_id = '$draftId'") { it.getLong(1) }.single()
        // Two applications now exceed 166,122 for each employee: the preparation fitted, what is paid since does not.
        val second = c.paidApplication(closing, 66_123, bank, cheque = "1003")
        c.paidApplication(drafted, 66_123, bank, cheque = "1004")
        c
            .pay(approved, bank)
            .expectError(409, "PRL_DEDUCTION_CHANGED")
            .andExpect(jsonPath("$.params.employees[0]").value("A-1"))
        assertEquals("APROBADA", c.hr.get("$runs/$approved").read<String>("$.status"))
        assertEquals(0L, c.query("SELECT count(*) FROM journal_entry WHERE document_id = '$approved'") { it.getLong(1) }.single())
        assertNull(c.netted(first))
        assertNull(c.netted(second))
        // A recompute of the draft re-applies the preparation's ceiling and writes nothing.
        c
            .act(draftId, "recompute", c.hr)
            .expectError(422, "PRL_NET_NEGATIVE")
            .andExpect(jsonPath("$.params.employees[0]").value("A-2"))
        assertEquals("BORRADOR", c.hr.get("$runs/$draftId").read<String>("$.status"))
        assertEquals(lines, c.query("SELECT count(*) FROM payroll_run_line WHERE run_id = '$draftId'") { it.getLong(1) }.single())
        // The refused run is voided and prepared again once the second application is voided: the new first half closes.
        c.act(approved, "void", c.voider, """{"reason":"Aplicacion nueva"}""").andExpect(status().isOk)
        c.voidApplication(second).andExpect(status().isOk)
        val again = c.benefit(period, "AGUINALDO", part = "FIRST_HALF", employees = listOf(closing)).andExpect(status().isCreated)
        c.close(again.read<String>("$.id"))
    }

    @Test
    fun `TC-PRL-072-04 an application netted by a run is not voided until the run is`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(file, 1_000_000)
        val application = c.paidApplication(file, 50_000, bank)
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        c.close(run)
        c
            .voidApplication(application)
            .expectError(409, "PRL_APPLICATION_NETTED")
            .andExpect(jsonPath("$.params.run").value(run))
        c.act(run, "payment/void", c.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertNull(c.netted(application), "the payment's void clears netted_run_id")
        c.voidApplication(application).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADA"))
    }

    @Test
    fun `TC-PRL-025-05 the void frees the applications`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val bank = c.bank()
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.opening(file, 1_000_000)
        val application = c.paidApplication(file, 50_000, bank)
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        c.close(run)
        assertEquals(run, c.netted(application))
        c.act(run, "payment/void", c.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertNull(c.netted(application))
        c.voidApplication(application).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADA"))
    }

    // ---- T-PRL-RUN RUN-1: held cases, lots and the return of an approved run (UC-PRL-022, 023, 074..080) ---------------------------

    private val cases = "/api/v1/payroll/held-cases"

    /** [run] sent and reviewed (VALIDADA), its approval waiting; the bank details verified first. */
    private fun Company.reviewed(run: String) {
        verifyBanks()
        act(run, "submit", hr).andExpect(status().isOk)
        act(run, "review", reviewer).andExpect(status().isOk)
    }

    private fun Company.mark(
        run: String,
        employee: String,
        note: String = "Pendiente de verificar su documentación",
        client: TestClient = approver,
    ): ResultActions = client.post("$runs/$run/held-cases", """{"employeeId":"$employee","note":"$note"}""", version(run))

    private fun Company.caseAct(
        id: String,
        action: String,
        client: TestClient,
        body: String? = null,
        version: Long? = null,
        idempotency: String = UUID.randomUUID().toString(),
    ): ResultActions {
        val current = version ?: query("SELECT version FROM payroll_held_case WHERE id = '$id'") { it.getLong(1) }.single()
        return client.post("$cases/$id/$action", body, mapOf("If-Match" to "\"$current\"", "Idempotency-Key" to idempotency))
    }

    private fun Company.caseState(id: String): List<String?> =
        query(
            "SELECT stage, round_id::text, (SELECT lot_id::text FROM payroll_lot_line WHERE held_case_id = '$id') FROM payroll_held_case WHERE id = '$id'",
        ) {
            listOf(it.getString(1), it.getString(2), it.getString(3))
        }.single()

    @Test
    fun `TC-PRL-075-01 a hold, TC-PRL-076-01 taken back, TC-PRL-022-21 the approval makes the first lot without the held employee`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.reviewed(run)
        val staff = c.staff(run)
        val net = c.hr.get("$runs/$run").read<Int>("$.net")
        val held = staff.getValue("G-4").first
        val marked = c.mark(run, held).andExpect(status().isCreated)
        assertEquals("MARCADA", marked.read<String>("$.stage"))
        assertEquals("Pendiente de verificar su documentación", marked.read<String>("$.note"))
        assertEquals("G-4", marked.read<String>("$.employeeCode"))
        // The run's lines, net and recipients stay as they were.
        assertEquals(net, c.hr.get("$runs/$run").read<Int>("$.net"))
        assertEquals(4, c.query("SELECT count(*) FROM payroll_run_recipient WHERE run_id = '$run'") { it.getInt(1) }.single())
        assertEquals(1, auditEvents(c.tenant, "payroll_held_case.mark").size)
        // Taken back before the approval: the case is not live, and the audit says so.
        val id = marked.read<String>("$.id")
        c.caseAct(id, "remove", c.approver).andExpect(status().isOk)
        assertEquals(1, auditEvents(c.tenant, "payroll_held_case.unmark").size)
        val again = c.mark(run, held).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        // The first lot has the three others, from the snapshot; the case goes to the accountant with the approval; nothing posts.
        val lot =
            c
                .query("SELECT id::text, number, status, amount FROM payroll_lot WHERE run_id = '$run'") {
                    listOf(it.getString(1), it.getString(2), it.getString(3), it.getLong(4))
                }.single()
        assertEquals("LOT-2026-000001", lot[1])
        assertEquals("POR_PAGAR", lot[2])
        assertEquals(3, c.query("SELECT count(*) FROM payroll_lot_line WHERE lot_id = '${lot[0]}'") { it.getInt(1) }.single())
        val others = staff.filterKeys { it != "G-4" }.values.sumOf { it.second }
        assertEquals(others, lot[3])
        assertEquals("CONTABILIDAD", c.caseState(again)[0])
        assertEquals(
            c
                .query("SELECT approved_by::text FROM payroll_run WHERE id = '$run'") {
                    it.getString(1)
                }.single(),
            c.query("SELECT sent_by::text FROM payroll_held_case WHERE id = '$again'") { it.getString(1) }.single(),
        )
        assertEquals(null, c.query("SELECT entry_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single())
        // Too late to take it back (TC-PRL-076-02), and the removed case is not on the list.
        c
            .caseAct(
                again,
                "remove",
                c.approver,
            ).expectError(409, "PRL_CASE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.stage").value("CONTABILIDAD"))
        assertEquals(listOf(again), c.hr.get("$cases?runId=$run").read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-PRL-075-02 the marker's bars, TC-PRL-075-03 wrong status and bad bodies, TC-PRL-075-04 version and permission`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        val staff = c.staff(run)
        val g4 = staff.getValue("G-4").first
        c.verifyBanks()
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        // A run still in review takes no hold.
        c.mark(run, g4).expectError(409, "PRL_RUN_STATUS_INVALID")
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        // The preparer, the reviewer's code, the period's validator.
        c.mark(run, g4, client = c.hr).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        c.mark(run, g4, client = c.validator).expectError(403, "PRL_APPROVER_IS_VALIDATOR")
        c
            .mark(
                run,
                g4,
                client = c.reviewer,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.APPROVE))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_held_case") { it.getLong(1) }.single())
        // Bad bodies and an employee that is not on the run.
        c.mark(run, g4, note = "no").expectError(400, "VALIDATION_FAILED")
        c.mark(run, g4, note = "x".repeat(401)).expectError(400, "VALIDATION_FAILED")
        c.mark(run, UUID.randomUUID().toString()).expectError(400, "VALIDATION_FAILED")
        // A stale version, no version, another company's run.
        c.approver
            .post("$runs/$run/held-cases", """{"employeeId":"$g4","note":"Pendiente de revisar"}""", mapOf("If-Match" to "\"1\""))
            .expectError(412, "VERSION_CONFLICT")
        c.approver
            .post(
                "$runs/$run/held-cases",
                """{"employeeId":"$g4","note":"Pendiente de revisar"}""",
            ).expectError(428, "VERSION_REQUIRED")
        val other = Company()
        other.approver
            .post(
                "$runs/$run/held-cases",
                """{"employeeId":"$g4","note":"Pendiente de revisar"}""",
                c.version(run),
            ).expectError(404, "RESOURCE_NOT_FOUND")
        // A second live case of the employee.
        c.mark(run, g4).andExpect(status().isCreated)
        c.mark(run, g4).expectError(409, "PRL_CASE_STATUS_INVALID")
        assertEquals(1L, c.query("SELECT count(*) FROM payroll_held_case") { it.getLong(1) }.single())
    }

    /** A mixed run (G-1..G-4, G-2 by cheque) reviewed, G-4 held by the approver and the run approved: the case waits at the accountant. */
    private fun Company.caseRun(): Triple<String, String, Map<String, Pair<String, Long>>> {
        val run = mixedRun(methods = mapOf("G-2" to "CHEQUE"), approve = false)
        reviewed(run)
        val staff = staff(run)
        val id = mark(run, staff.getValue("G-4").first).andExpect(status().isCreated).read<String>("$.id")
        act(run, "approve", approver).andExpect(status().isOk)
        return Triple(run, id, staff)
    }

    private val answerBody = """{"outcome":"CONFIRMAR","note":"Confirmado con su documentación"}"""

    @Test
    fun `TC-PRL-077-01 the accountant confirms, TC-PRL-077-03 TC-PRL-077-04 TC-PRL-077-05 the refusals, TC-PRL-079-01 sent back and`() {
        val c = Company()
        val (run, id, staff) = c.caseRun()
        val g4net = staff.getValue("G-4").second
        // The preparer is a maker; the approver who sent it holds no `payroll.review`; an outcome that does not apply stays refused.
        c
            .caseAct(
                id,
                "answer",
                c.hr,
                answerBody,
            ).expectError(422, "PRL_MAKER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("ANSWERER"))
        c
            .caseAct(
                id,
                "answer",
                c.approver,
                answerBody,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.REVIEW))
        for (outcome in listOf("RETIRAR_BAJA", "SUELDO_ANTERIOR")) {
            c
                .caseAct(id, "answer", c.reviewer, """{"outcome":"$outcome","note":"Sin movimiento"}""")
                .expectError(422, "PRL_CASE_OUTCOME_INVALID")
                .andExpect(jsonPath("$.params.outcome").value(outcome))
        }
        c.caseAct(id, "answer", c.reviewer, """{"outcome":"OTRO","note":"Sin movimiento"}""").expectError(400, "VALIDATION_FAILED")
        c.caseAct(id, "answer", c.reviewer, answerBody, version = 99).expectError(412, "VERSION_CONFLICT")
        assertEquals("CONTABILIDAD", c.caseState(id)[0])
        val answered = c.caseAct(id, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        assertEquals("GERENCIA", answered.read<String>("$.stage"))
        assertEquals("CONFIRMAR", answered.read<String>("$.outcome"))
        assertEquals(g4net, answered.read<Int>("$.proposedNet").toLong())
        assertEquals(1, auditEvents(c.tenant, "payroll_held_case.answer").size)
        // Its stored lines are the run's lines of the employee, and its round is open with the answerer as submitter.
        val same =
            c
                .query(
                    "SELECT (SELECT sum(amount) FROM payroll_held_case_line WHERE held_case_id = '$id'), " +
                        "(SELECT sum(l.amount) FROM payroll_run_line l JOIN payroll_held_case h ON h.payroll_employee_id = " +
                        "l.payroll_employee_id " +
                        "AND h.run_id = l.run_id WHERE h.id = '$id')",
                ) { listOf(it.getLong(1), it.getLong(2)) }
                .single()
        assertEquals(same[1], same[0])
        assertEquals("OPEN", c.query("SELECT status FROM approval_round WHERE id = '${c.caseState(id)[1]}'") { it.getString(1) }.single())
        // Answered once: a second answer, and the wrong stage for the accountant's tools.
        c.caseAct(id, "answer", c.reviewer, answerBody).expectError(409, "PRL_CASE_STATUS_INVALID")
        // TC-PRL-079-02/03: the answerer cannot ask, a bad note, a stale version; the manager asks.
        c.caseAct(id, "ask", c.reviewer, """{"note":"¿Falta algo?"}""").expectError(403, "AUTH_FORBIDDEN")
        c.caseAct(id, "ask", c.manager, """{"note":"x"}""").expectError(400, "VALIDATION_FAILED")
        c.caseAct(id, "ask", c.manager, """{"note":"¿Falta algún documento?"}""", version = 99).expectError(412, "VERSION_CONFLICT")
        val firstRound = c.caseState(id)[1]
        val asked = c.caseAct(id, "ask", c.manager, """{"note":"¿Falta algún documento?"}""").andExpect(status().isOk)
        assertEquals("CONTABILIDAD", asked.read<String>("$.stage"))
        assertEquals("¿Falta algún documento?", asked.read<String>("$.askNote"))
        assertEquals("REJECTED", c.query("SELECT status FROM approval_round WHERE id = '$firstRound'") { it.getString(1) }.single())
        c.caseAct(id, "ask", c.manager, """{"note":"¿Falta algún documento?"}""").expectError(409, "PRL_CASE_STATUS_INVALID")
        c.caseAct(id, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        assertTrue(c.caseState(id)[1] != firstRound)
        assertEquals(
            2L,
            c
                .query("SELECT count(*) FROM approval_round WHERE subject_type = 'PAYROLL_HELD_CASE' AND subject_id = '$id'") {
                    it.getLong(1)
                }.single(),
        )
    }

    @Test
    fun `TC-PRL-078-02 a case released before the first lot is paid joins it, TC-PRL-078-04 the bars, TC-PRL-078-07 TC-PRL-080-01`() {
        val c = Company()
        val (run, id, staff) = c.caseRun()
        val lotBefore =
            c
                .query("SELECT id::text, amount FROM payroll_lot WHERE run_id = '$run'") {
                    listOf(it.getString(1), it.getLong(2))
                }.single()
        // Nothing to release before the answer.
        c.caseAct(id, "release", c.manager).expectError(409, "PRL_CASE_STATUS_INVALID")
        c.caseAct(id, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        // The bars: no `payroll.approve`; the one who marked and sent it; the answerer; a stale version; another company's case.
        c.caseAct(id, "release", c.reviewer).expectError(403, "AUTH_FORBIDDEN")
        c.caseAct(id, "release", c.approver).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        c.caseAct(id, "release", c.manager, version = 99).expectError(412, "VERSION_CONFLICT")
        Company().let { other -> other.caseAct(id, "release", other.manager, version = 2).expectError(404, "RESOURCE_NOT_FOUND") }
        val key = UUID.randomUUID().toString()
        val current = c.query("SELECT version FROM payroll_held_case WHERE id = '$id'") { it.getLong(1) }.single()
        val released = c.caseAct(id, "release", c.manager, idempotency = key, version = current).andExpect(status().isOk)
        assertEquals("RESUELTA", released.read<String>("$.stage"))
        assertEquals(staff.getValue("G-4").second, released.read<Int>("$.finalNet").toLong())
        val again = c.caseAct(id, "release", c.manager, idempotency = key, version = current).andExpect(status().isOk)
        assertEquals(released.read<String>("$.id"), again.read<String>("$.id"))
        // One lot only: the employee joined the open lot, which grew by the case's net.
        val lot =
            c
                .query(
                    "SELECT id::text, amount FROM payroll_lot WHERE run_id = '$run'",
                ) { listOf(it.getString(1), it.getLong(2)) }
                .single()
        assertEquals(lotBefore[0], lot[0])
        assertEquals((lotBefore[1] as Long) + staff.getValue("G-4").second, lot[1])
        assertEquals(
            1L,
            c.query("SELECT count(*) FROM payroll_lot_line WHERE lot_id = '${lot[0]}' AND source = 'CASE'") { it.getLong(1) }.single(),
        )
        assertEquals("APPROVED", c.query("SELECT status FROM approval_round WHERE subject_id = '$id'") { it.getString(1) }.single())
        // The list (UC-PRL-080): its default order and filters.
        val list = c.hr.get("$cases?runId=$run").andExpect(status().isOk)
        assertEquals(listOf(id), list.read<List<String>>("$.items[*].id"))
        assertEquals(
            lot[0].let {
                c.query("SELECT number FROM payroll_lot WHERE id = '$it'") { r -> r.getString(1) }.single()
            },
            list.read<String>("$.items[0].lotNumber"),
        )
        assertEquals(
            0,
            c.hr
                .get("$cases?stage=GERENCIA")
                .read<List<Any>>("$.items")
                .size,
        )
        c.hr.get("$cases?sort=note").expectError(400, "SORT_FIELD_INVALID")
        signedIn(c.tenant, PrlPermissions.PAY).get(cases).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(
            0,
            Company()
                .hr
                .get("$cases?runId=$run")
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-PRL-078-01 a held employee is paid once, through a complementary lot, TC-PRL-027-03 its bank file, TC-PRL-028-05 payslips`() {
        val c = Company()
        val (run, id, staff) = c.caseRun()
        c.payLot(run)
        // The first lot paid, the case open: the run stays APROBADA.
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
        c.caseAct(id, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        c.caseAct(id, "release", c.manager).andExpect(status().isOk)
        val lots =
            c.query("SELECT number, status, id::text FROM payroll_lot WHERE run_id = '$run' ORDER BY sequence") {
                listOf(it.getString(1), it.getString(2), it.getString(3))
            }
        assertEquals(listOf("LOT-2026-000001", "LOT-2026-000002"), lots.map { it[0] })
        assertEquals(listOf("PAGADO", "POR_PAGAR"), lots.map { it[1] })
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
        // The payslips of a run: the paid lot's employees only, and by lot (TC-PRL-028-05).
        val slips = c.hr.get("$runs/$run/payslips").andExpect(status().isOk)
        assertEquals(3, slips.read<List<Any>>("$.payslips").size)
        assertEquals(0, slips.read<List<Any>>("$.payslips[?(@.employeeCode == 'G-4')]").size)
        assertEquals(
            3,
            c.hr
                .get("$runs/$run/payslips?lotId=${lots[0][2]}")
                .read<List<Any>>("$.payslips")
                .size,
        )
        c.hr.get("$runs/$run/payslips?lotId=${lots[1][2]}").expectError(409, "PRL_LOT_STATUS_INVALID")
        // Its bank file (TC-PRL-027-03): the paid lot's transfer lines, not its cheque; the unpaid lot answers 409.
        val file =
            c.payer
                .getWith(
                    "$runs/$run/payment/bank-file?lotId=${lots[0][2]}",
                    mapOf("Accept" to "text/csv"),
                ).andExpect(status().isOk)
        val rows =
            file
                .andReturn()
                .response.contentAsString
                .trimStart(Char(0xFEFF))
                .trim()
                .split("\r\n")
        assertEquals(1 + 2, rows.size) // G-1 and G-3 by transfer; G-2 is paid by cheque
        c.payer.get("$runs/$run/payment/bank-file?lotId=${lots[1][2]}").expectError(409, "PRL_LOT_STATUS_INVALID")
        // Paying the complementary lot ends the run; the employee is in one lot only.
        c.payLot(run)
        assertEquals("PAGADA", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals(
            1L,
            c
                .query("SELECT count(*) FROM payroll_lot_line WHERE payroll_employee_id = '${staff.getValue("G-4").first}'") {
                    it.getLong(1)
                }.single(),
        )
        assertEquals(
            4,
            c.hr
                .get("$runs/$run/payslips")
                .read<List<Any>>("$.payslips")
                .size,
        )
    }

    /** A user who proposes pay changes and may review and approve: a maker of every run of the period he changed (UC-PRL-048). */
    private fun Company.proposer() =
        signedIn(tenant, PrlPermissions.EMPLOYEE, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)

    /** [maker] proposes an extra bonus for [file] from the first day of the November Q2 and the decider approves it. */
    private fun Company.changeBy(
        maker: TestClient,
        file: String,
    ) {
        val id =
            maker
                .post(
                    "/api/v1/payroll/employees/$file/pay-changes",
                    """{"kind":"BONO_EXTRA","effectiveFrom":"2026-11-16","support":"Acta 2026-001","amount":30000}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        decider.post("/api/v1/payroll/pay-changes/$id/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-022-01 approved and not posted, TC-PRL-022-02 the bars`() {
        val c = Company()
        val run = c.prepare(c.guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        val both = signedIn(c.tenant, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)
        c.verifyBanks()
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", both).andExpect(status().isOk)
        c.act(run, "approve", c.hr).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.act(run, "approve", c.validator).expectError(403, "PRL_APPROVER_IS_VALIDATOR")
        c.act(run, "approve", both).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("VALIDADA", c.hr.get("$runs/$run").read<String>("$.status"))
        val approved = c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("APROBADA", approved.read<String>("$.status"))
        assertTrue(approved.read<String>("$.approvedBy").isNotBlank())
        assertEquals("APPROVED", approved.read<String>("$.approval.status"))
        assertEquals(null, c.query("SELECT entry_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single())
        assertEquals(
            0L,
            c
                .query("SELECT count(*) FROM journal_entry WHERE tenant_id = '${c.tenant}' AND document_id = '$run'") {
                    it.getLong(1)
                }.single(),
        )
    }

    @Test
    fun `TC-PRL-023-06 TC-PRL-023-11 returned from approved, lot dropped, no entry left, TC-PRL-023-07 bars, TC-PRL-023-08 not once a`() {
        val c = Company()
        val maker = c.proposer()
        val period = c.guardPeriod()
        val file = c.staffFile("G-1")
        c.changeBy(maker, file)
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        val both = signedIn(c.tenant, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)
        c.verifyBanks()
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", both).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        val body = """{"reason":"Falta un descuento"}"""
        // The preparer, the reviewer (the round's VALIDATE step), the approver, the run's own validator (`validated_by`: who validated the
        // novelties the run rests on) and the maker are barred, each with its own code.
        c.act(run, "reject", c.hr, body).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        c
            .act(
                run,
                "reject",
                both,
                body,
            ).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("VALIDATOR"))
        c.act(run, "reject", c.approver, body).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        c.act(run, "reject", c.validator, body).expectError(403, "PRL_APPROVER_IS_VALIDATOR")
        // The run's validator is its own column, none of the round's reviewer and approver (the engine bars those on their steps).
        assertEquals(
            1L,
            c
                .query(
                    "SELECT count(*) FROM payroll_run WHERE id = '$run' AND validated_by IS NOT NULL AND validated_by <> reviewed_by " +
                        "AND validated_by <> approved_by",
                ) { it.getLong(1) }
                .single(),
        )
        c
            .act(
                run,
                "reject",
                maker,
                body,
            ).expectError(422, "PRL_MAKER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("RETURNER"))
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
        // TC-PRL-023-09: the database refuses the return with a live lot, whoever writes.
        assertTrue(
            c.refusedWith("UPDATE payroll_run SET status = 'BORRADOR', version = version + 1 WHERE id = '$run'")!!.contains("payroll_run"),
        )
        val returned = c.act(run, "reject", c.manager, body).andExpect(status().isOk)
        assertEquals("BORRADOR", returned.read<String>("$.status"))
        assertEquals("Falta un descuento", returned.read<String>("$.returnReason"), "TC-PRL-023-10: the draft shows the reason")
        assertEquals(listOf("ANULADO"), c.query("SELECT status FROM payroll_lot WHERE run_id = '$run'") { it.getString(1) })
        // TC-PRL-023-11: no entry of the run, of its payment or of its lots stays live.
        assertEquals(
            0L,
            c
                .query(
                    "SELECT count(*) FROM journal_entry WHERE status = 'POSTED' AND document_id IN (SELECT '$run'::uuid UNION " +
                        "SELECT id FROM payroll_lot WHERE run_id = '$run' UNION SELECT id FROM payroll_payment WHERE run_id = '$run')",
                ) { it.getLong(1) }
                .single(),
        )
        assertEquals(null, c.query("SELECT entry_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single())
        val event = auditEvents(c.tenant, "payroll_run.return").single()
        assertEquals("APROBADA", JsonPath.read<String>(checkNotNull(event.after), "$.from"))
        assertEquals("Falta un descuento", JsonPath.read<String>(checkNotNull(event.after), "$.reason"))
        // It can be recomputed and sent again: a new lot at its approval.
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", both).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals(
            1L,
            c.query("SELECT count(*) FROM payroll_lot WHERE run_id = '$run' AND status = 'POR_PAGAR'") { it.getLong(1) }.single(),
        )
        // A case with the accountant: refused with the case's code; once a lot is paid, with the lot's.
        val d = Company()
        val (other, _, _) = d.caseRun()
        d.act(other, "reject", d.manager, body).expectError(409, "PRL_CASES_OPEN")
        assertEquals("APROBADA", d.hr.get("$runs/$other").read<String>("$.status"))
        d.payLot(other)
        d.act(other, "reject", d.manager, body).expectError(409, "PRL_LOT_STATUS_INVALID")
        assertEquals("APROBADA", d.hr.get("$runs/$other").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-048-08 a maker is barred from the review`() {
        val c = Company()
        val maker = c.proposer()
        val period = c.guardPeriod()
        c.changeBy(maker, c.staffFile("G-1"))
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        c.verifyBanks()
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c
            .act(run, "review", maker)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.step").value("VALIDATE"))
            .andExpect(jsonPath("$.params.role").value("EDITOR"))
        assertEquals("EN_REVISION", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-074-01 a lot with its lines and payment, TC-PRL-074-02 the snapshot, TC-PRL-074-03 no permission and other company`() {
        val c = Company()
        val run = c.mixedRun(methods = mapOf("G-2" to "CHEQUE"))
        val lot = checkNotNull(c.lotOf(run))
        val before = c.payer.get("/api/v1/payroll/lots/$lot").andExpect(status().isOk)
        assertEquals("LOT-2026-000001", before.read<String>("$.number"))
        assertEquals("POR_PAGAR", before.read<String>("$.status"))
        assertEquals(4, before.read<List<Any>>("$.lines").size)
        assertEquals(1, before.read<List<Any>>("$.lines[?(@.method == 'CHEQUE')]").size)
        assertEquals(null, before.read<String>("$.bankAccountId"))
        assertEquals(null, before.read<Any>("$.payment"))
        val masked = before.read<List<String>>("$.lines[?(@.method == 'TRANSFERENCIA')].accountNumberMasked")
        assertTrue(masked.all { it.startsWith("*") && it.takeLast(4).all(Char::isDigit) }, masked.toString())
        c.payLot(run)
        val after = c.payer.get("/api/v1/payroll/lots/$lot").andExpect(status().isOk)
        assertEquals("PAGADO", after.read<String>("$.status"))
        assertTrue(after.read<String>("$.bankAccountId").isNotBlank())
        assertTrue(after.read<String>("$.payment.entryNumber").isNotBlank())
        assertTrue(after.read<String>("$.payment.provisionEntryNumber").isNotBlank())
        // The two entries' ids, so the page links them (final pass, PAY-05).
        assertTrue(after.read<String>("$.payment.entryId").isNotBlank())
        assertTrue(after.read<String>("$.payment.provisionEntryId").isNotBlank())
        // TC-PRL-074-02: a detail changed afterwards is not re-read, the snapshot stands.
        val snapshot = before.read<List<String>>("$.lines[?(@.employeeCode == 'G-1')].accountNumberMasked").single()
        c.owner("UPDATE employee SET bank_account_number = '0099887766', version = version + 1 WHERE tenant_id = '${c.tenant}'")
        assertEquals(
            snapshot,
            c.payer
                .get("/api/v1/payroll/lots/$lot")
                .read<List<String>>("$.lines[?(@.employeeCode == 'G-1')].accountNumberMasked")
                .single(),
        )
        // `payroll.pay` alone reads a lot (the treasurer's "Por atender" line opens on it; the seeded TESORERIA holds no `payroll.read`).
        signedIn(c.tenant, PrlPermissions.PAY).get("/api/v1/payroll/lots/$lot").andExpect(status().isOk)
        // No permission, another company, an unknown id.
        signedIn(c.tenant, PrlPermissions.EMPLOYEE).get("/api/v1/payroll/lots/$lot").expectError(403, "AUTH_FORBIDDEN")
        Company().payer.get("/api/v1/payroll/lots/$lot").expectError(404, "RESOURCE_NOT_FOUND")
        c.payer.get("/api/v1/payroll/lots/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
    }

    /** A run of [guardPeriod] whose IGSS line the owner role raises by the whole net while it is a draft: the zero-net run (BR-PRL-031). */
    private fun Company.zeroNetRun(): String {
        val run = prepare(guardPeriod()).andExpect(status().isCreated).read<String>("$.id")
        val net = hr.get("$runs/$run").read<Int>("$.net")
        val result =
            (
                runCatching {
                    owner(
                        "ALTER TABLE payroll_run_line DISABLE TRIGGER payroll_run_line_guard_tg; " +
                            "UPDATE payroll_run_line SET amount = amount + $net WHERE run_id = '$run' AND concept = 'IGSS_LABORAL'; " +
                            "ALTER TABLE payroll_run_line ENABLE TRIGGER payroll_run_line_guard_tg; " +
                            "UPDATE payroll_run SET deductions = deductions + $net, net = 0, version = version + 1 WHERE id = '$run'",
                    )
                }.exceptionOrNull() as SQLException?
            )?.message
        check(result == null) { "zeroing refused: $result" }
        return run
    }

    @Test
    fun `TC-PRL-022-22 a run whose every net is zero is posted and closed at its approval`() {
        val c = Company()
        val run = c.zeroNetRun()
        c.reviewed(run)
        val approved = c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("CERRADA", approved.read<String>("$.status"))
        assertEquals(approved.read<String>("$.approvedBy"), approved.read<String>("$.closedBy"))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_lot WHERE run_id = '$run'") { it.getLong(1) }.single())
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_payment WHERE run_id = '$run'") { it.getLong(1) }.single())
        assertEquals(
            1L,
            c
                .query(
                    "SELECT count(*) FROM journal_entry WHERE document_type = 'PAYROLL_RUN' AND document_id = '$run' AND type = 'PL'",
                ) {
                    it.getLong(1)
                }.single(),
        )
        c.act(run, "approve", c.approver).expectError(409, "PRL_RUN_STATUS_INVALID")
    }

    /** The owner role raises [code]'s IGSS line of the draft [run] by his whole net: his net is 0 and the run's falls by it. */
    private fun Company.zeroNetOf(
        run: String,
        code: String,
    ) {
        val (file, net) = staff(run).getValue(code)
        val result =
            (
                runCatching {
                    owner(
                        "ALTER TABLE payroll_run_line DISABLE TRIGGER payroll_run_line_guard_tg; " +
                            "UPDATE payroll_run_line SET amount = amount + $net WHERE run_id = '$run' AND payroll_employee_id = '$file' " +
                            "AND concept = 'IGSS_LABORAL'; ALTER TABLE payroll_run_line ENABLE TRIGGER payroll_run_line_guard_tg; " +
                            "UPDATE payroll_run SET deductions = deductions + $net, net = net - $net, version = version + 1 WHERE id = '$run'",
                    )
                }.exceptionOrNull() as SQLException?
            )?.message
        check(result == null) { "zeroing refused: $result" }
    }

    @Test
    fun `TC-PRL-022-23 a zero lot with an open case is paid at its creation`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.zeroNetOf(run, "G-1")
        c.reviewed(run)
        val staff = c.staff(run)
        for (code in listOf("G-2", "G-3", "G-4")) c.mark(run, staff.getValue(code).first).andExpect(status().isCreated)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        val lot =
            c
                .query("SELECT id::text, status, amount FROM payroll_lot WHERE run_id = '$run'") {
                    listOf(it.getString(1), it.getString(2), it.getLong(3))
                }.single()
        assertEquals("PAGADO", lot[1])
        assertEquals(0L, lot[2])
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_payment WHERE run_id = '$run'") { it.getLong(1) }.single())
        // One PL on the lot, no bank line; the run stays approved while the cases are open.
        val lines =
            c
                .query(
                    "SELECT count(*), count(*) FILTER (WHERE a.code = '111020101') FROM journal_entry e JOIN " +
                        "journal_entry_line l ON l.entry_id = e.id " +
                        "JOIN account a ON a.id = l.account_id WHERE e.document_type = 'PAYROLL_LOT' AND e.document_id = '${lot[0]}' AND e.type = 'PL'",
                ) { listOf(it.getLong(1), it.getLong(2)) }
                .single()
        assertTrue(lines[0] > 0)
        assertEquals(0L, lines[1])
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
        // TC-PRL-023-11: a zero lot is a paid lot, so the return is refused and its PL stays live (nothing is voided by a refusal).
        c.act(run, "reject", c.manager, """{"reason":"Falta un descuento"}""").expectError(409, "PRL_LOT_STATUS_INVALID")
        assertEquals(
            1L,
            c
                .query(
                    "SELECT count(*) FROM journal_entry WHERE document_type = 'PAYROLL_LOT' AND document_id = '${lot[0]}' " +
                        "AND status = 'POSTED'",
                ) { it.getLong(1) }
                .single(),
        )
        // The void of the run is refused too, a paid zero lot being a paid lot (no half void leaves a live entry).
        c.act(run, "void", c.voider, """{"reason":"Error"}""").expectError(409, "PRL_RUN_PAID")
        assertEquals(
            1L,
            c
                .query(
                    "SELECT count(*) FROM journal_entry WHERE document_type = 'PAYROLL_LOT' AND document_id = '${lot[0]}' " +
                        "AND status = 'POSTED'",
                ) { it.getLong(1) }
                .single(),
        )
        // The paid zero lot takes no line later (the month's contributions were counted without it).
        val g2 = staff.getValue("G-2").first
        val columns = "tenant_id, lot_id, payroll_employee_id, source, method, bank_name, account_type, account_number, net, created_by"
        val late =
            c.refusedWith(
                "INSERT INTO payroll_lot_line ($columns) SELECT tenant_id, '${lot[0]}', payroll_employee_id, 'RUN', method, bank_name, " +
                    "account_type, account_number, net, created_by FROM payroll_run_recipient WHERE run_id = '$run' AND payroll_employee_id = '$g2'",
            )!!
        assertTrue(late.contains("written with a lot to pay"), late)
    }

    @Test
    fun `TC-PRL-022-24 a changed recipient is refused at the approval`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.reviewed(run)
        // After the submission one employee's bank details move.
        c.owner(
            "UPDATE employee SET bank_account_number = '0099887766', version = version + 1 WHERE tenant_id = '${c.tenant}' AND name LIKE '%G-1'",
        )
        val refused = c.act(run, "approve", c.approver)
        refused.andExpect(status().is4xxClientError).andExpect(jsonPath("$.code").value("PRL_RECIPIENT_CHANGED"))
        assertTrue(refused.read<List<String>>("$.params.employees").contains("G-1"))
        assertEquals("VALIDADA", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_lot WHERE run_id = '$run'") { it.getLong(1) }.single())
    }

    @Test
    fun `TC-PRL-022-26 a case with no note cannot exist`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.reviewed(run)
        val g4 = c.staff(run).getValue("G-4").first
        val insert =
            "INSERT INTO payroll_held_case (id, tenant_id, run_id, payroll_employee_id, stage, note, marked_by, updated_by) " +
                "SELECT '${UUID.randomUUID()}', tenant_id, id, '$g4', 'MARCADA', 'NOTE', prepared_by, prepared_by FROM payroll_run WHERE id = '$run'"
        val noNote = c.refusedWith(insert.replace("'NOTE'", "''"))!!
        assertTrue(noNote.contains("payroll_held_case_note_ck"), noNote)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_held_case") { it.getLong(1) }.single())
    }

    /** The fixture of the database's guards: [g3] and [g4] held (cases [caseA], [caseB]) by the approver, the run approved: [lot] holds the rest. */
    private class Guarded(
        val run: String,
        val lot: String,
        val g1: String,
        val g3: String,
        val g4: String,
        val caseA: String,
        val caseB: String,
    )

    private fun Company.guarded(): Guarded {
        val run = mixedRun(methods = mapOf("G-2" to "CHEQUE"), approve = false)
        val staff = staff(run)
        reviewed(run)
        val g3 = staff.getValue("G-3").first
        val g4 = staff.getValue("G-4").first
        val caseA = mark(run, g3).andExpect(status().isCreated).read<String>("$.id")
        val caseB = mark(run, g4).andExpect(status().isCreated).read<String>("$.id")
        act(run, "approve", approver).andExpect(status().isOk)
        return Guarded(run, lotOf(run)!!, staff.getValue("G-1").first, g3, g4, caseA, caseB)
    }

    @Test
    fun `TC-PRL-074-05 a lot's number is the LOT series' in order of creation, the database refuses the derived shape`() {
        val c = Company()
        val mixed = c.mixedRun()
        val q1 = c.open("Q1", "2026-11")
        c.import(q1, row("G-1", "2026-11-03", hours = 14_000)).andExpect(status().isCreated)
        c.validate(q1).andExpect(status().isOk)
        val second = c.prepare(q1).andExpect(status().isCreated).read<String>("$.id")
        c.approved(second)
        val numbers =
            c.query("SELECT number FROM payroll_lot WHERE tenant_id = '${c.tenant}' ORDER BY created_at, number") { it.getString(1) }
        assertEquals(listOf("LOT-2026-000001", "LOT-2026-000002"), numbers)
        // The month, the cut and the sequence are the lot's own fields.
        val firstLot = checkNotNull(c.lotOf(mixed))
        val lot = c.payer.get("/api/v1/payroll/lots/$firstLot").andExpect(status().isOk)
        assertEquals("2026-11", lot.read<String>("$.periodMonth"))
        assertEquals("Q2", lot.read<String>("$.periodKind"))
        assertEquals(0, lot.read<Int>("$.sequence"))
        val derived =
            c.refusedWith(
                "INSERT INTO payroll_lot (id, tenant_id, run_id, number, sequence, status, amount, created_by, updated_by) " +
                    "SELECT '${UUID.randomUUID()}', tenant_id, run_id, 'LOT-2026-11-Q2-C09', 1, 'POR_PAGAR', 0, created_by, created_by " +
                    "FROM payroll_lot WHERE id = '$firstLot'",
            )!!
        assertTrue(derived.contains("payroll_lot_number_ck"), derived)
    }

    @Test
    fun `TC-PRL-022-27 the database refuses a second lot to pay of a run`() {
        val c = Company()
        val g = c.guarded()
        val second =
            c.refusedWith(
                "INSERT INTO payroll_lot (id, tenant_id, run_id, number, sequence, status, amount, created_by, updated_by) " +
                    "SELECT '${UUID.randomUUID()}', tenant_id, run_id, 'LOT-2026-000099', 1, 'POR_PAGAR', 0, created_by, created_by " +
                    "FROM payroll_lot WHERE id = '${g.lot}'",
            )!!
        assertTrue(second.contains("payroll_lot_open_uq"), second)
    }

    @Test
    fun `TC-PRL-022-30 the database refuses a lot line of an employee already in a live lot of the run`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)
        // The first lot is paid; the second lot (LOT-2026-000002) takes the released case of G-3.
        c.caseAct(g.caseA, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        c.caseAct(g.caseA, "release", c.manager).andExpect(status().isOk)
        val second = c.lotOf(g.run)!!
        val line =
            c.refusedWith(
                "INSERT INTO payroll_lot_line (tenant_id, lot_id, payroll_employee_id, source, method, bank_name, account_type, " +
                    "account_number, net, created_by) SELECT tenant_id, '$second', payroll_employee_id, source, method, bank_name, " +
                    "account_type, account_number, net, created_by FROM payroll_lot_line WHERE lot_id = '${g.lot}' LIMIT 1",
            )!!
        assertTrue(line.contains("an employee is paid in one live lot of the run"), line)
    }

    @Test
    fun `TC-PRL-022-31 the database refuses an approved run closed with a net above zero`() {
        val c = Company()
        val g = c.guarded()
        val closed =
            c.refusedWith(
                "UPDATE payroll_run SET status = 'CERRADA', closed_by = approved_by, closed_at = now(), version = version + 1 " +
                    "WHERE id = '${g.run}'",
            )!!
        assertTrue(closed.contains("only a run whose net is 0"), closed)
        assertEquals("APROBADA", c.hr.get("$runs/${g.run}").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-022-32 a run closed under the old flow keeps the proof of its entry`() {
        val c = Company()
        val run = c.mixedRun(methods = mapOf("G-2" to "CHEQUE"))
        c.closedUnderTheOldFlow(run, checkNotNull(c.lotOf(run)))
        val entry = c.query("SELECT entry_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()
        // The owner voids the run's PL alone (the journal's guards, the entry's own deferred trigger and the run's BEFORE guard off) and keeps
        // the run CERRADA: the run row's own deferred proof, payroll_run_entry_agrees, refuses it at the commit.
        val refusal =
            c.tamperDeferred(
                listOf("journal_entry" to "journal_entry_payroll_run_tg", "payroll_run" to "payroll_run_guard_tg"),
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'Prueba', reversed_by = '$entry' WHERE id = '$entry'",
                "UPDATE payroll_run SET version = version WHERE id = '$run'",
            )
        assertNotNull(refusal, "a closed run whose PL is voided is refused")
        assertTrue(refusal!!.contains("its entry must be its own PL"), refusal)
        assertEquals("CERRADA", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-022-33 the database refuses a recipient that is not the employee's verified bank details`() {
        val c = Company()
        val run = c.mixedRun(methods = mapOf("G-2" to "CHEQUE"), approve = false)
        val g1 = c.staff(run).getValue("G-1").first
        c.verifyBanks()
        val diverted =
            c.refusedWith(
                "INSERT INTO payroll_run_recipient (tenant_id, run_id, payroll_employee_id, method, bank_name, account_type, " +
                    "account_number, net, created_by) SELECT tenant_id, id, '$g1', 'TRANSFERENCIA', 'Banco', 'MONETARIA', '0099887766', " +
                    "1, " +
                    "prepared_by FROM payroll_run WHERE id = '$run'",
            )!!
        assertTrue(diverted.contains("a transfer recipient takes the employee's verified bank details"), diverted)
    }

    private fun lotLineFor(
        g: Guarded,
        employee: String,
        account: String,
    ) = "INSERT INTO payroll_lot_line (tenant_id, lot_id, payroll_employee_id, source, method, bank_name, account_type, " +
        "account_number, net, created_by) SELECT tenant_id, '${g.lot}', payroll_employee_id, 'RUN', method, bank_name, account_type, " +
        "$account, net, created_by FROM payroll_run_recipient WHERE run_id = '${g.run}' AND payroll_employee_id = '$employee'"

    @Test
    fun `TC-PRL-022-34 the database refuses a lot line that pays another account than the snapshot`() {
        val c = Company()
        val g = c.guarded()
        val line = c.refusedWith(lotLineFor(g, g.g3, "'0099887766'"))!!
        assertTrue(line.contains("a line pays as the run's snapshot says"), line)
    }

    @Test
    fun `TC-PRL-022-35 the database refuses a lot line of the run for a held employee`() {
        val c = Company()
        val g = c.guarded()
        val held = c.refusedWith(lotLineFor(g, g.g3, "account_number"))!!
        assertTrue(held.contains("is not held"), held)
    }

    @Test
    fun `TC-PRL-022-36 the database never updates a row written once`() {
        val c = Company()
        c.guarded()
        for (table in listOf("payroll_lot_line", "payroll_run_recipient", "payroll_run_maker")) {
            val update = c.refusedWith("UPDATE $table SET created_at = created_at WHERE tenant_id = '${c.tenant}'")!!
            assertTrue(update.contains("a row is written once"), "$table: $update")
        }
    }

    private fun Company.caseLine(
        g: Guarded,
        case: String,
        owner: String,
    ) = refusedWith(
        "INSERT INTO payroll_held_case_line (tenant_id, held_case_id, line_no, payroll_employee_id, concept, amount, branch_id) " +
            "SELECT tenant_id, '$case', 1, '$owner', 'SALARIO', 100, branch_id FROM payroll_run_line WHERE run_id = '${g.run}' LIMIT 1",
    )!!

    @Test
    fun `TC-PRL-022-37 the database refuses a case line of another employee`() {
        val c = Company()
        val g = c.guarded()
        assertTrue(
            c.caseLine(g, g.caseA, g.g1).contains("written for the case's employee while the case is with the accountant"),
        )
    }

    @Test
    fun `TC-PRL-022-38 the database refuses a case line once the case is answered`() {
        val c = Company()
        val g = c.guarded()
        c.caseAct(g.caseA, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        assertTrue(
            c.caseLine(g, g.caseA, g.g3).contains("written for the case's employee while the case is with the accountant"),
        )
    }

    @Test
    fun `TC-PRL-022-39 the database refuses a case salary of a case not answered with the previous salary`() {
        val c = Company()
        val g = c.guarded()
        val salary =
            c.refusedWith(
                "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, kind, monthly_salary, valid_from, held_case_id, " +
                    "created_by) SELECT '${UUID.randomUUID()}', tenant_id, '${g.g3}', 'CASO', 100000, DATE '2026-11-16', " +
                    "'${g.caseA}', created_by " +
                    "FROM payroll_salary WHERE payroll_employee_id = '${g.g3}' LIMIT 1",
            )!!
        assertTrue(salary.contains("a case salary belongs to the employee's held case answered with the previous salary"), salary)
    }

    /**
     * Turns [run], approved with its [lot] still to pay, into a run as the flow before RUN-1 left it: `CERRADA` with its one `PL` on
     * `PAYROLL_RUN` (the lot's lines, net on the salaries payable), closed by its approver, and no lot. The guards the old flow never met are
     * off for the fixture only; the deferred proofs of the run and of its entry stay on and run at the commit.
     */
    private fun Company.closedUnderTheOldFlow(
        run: String,
        lot: String,
    ) {
        val switch = { verb: String ->
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.execute("ALTER TABLE payroll_run $verb TRIGGER payroll_run_guard_tg")
                    st.execute("ALTER TABLE payroll_run $verb TRIGGER payroll_run_contribution_tg")
                    st.execute("ALTER TABLE payroll_lot $verb TRIGGER USER")
                    st.execute("ALTER TABLE payroll_lot_line $verb TRIGGER USER")
                }
            }
        }
        switch("DISABLE")
        try {
            TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { oldFlowRows(it, run, lot) } }
        } finally {
            switch("ENABLE")
        }
    }

    private fun Company.oldFlowRows(
        st: java.sql.Statement,
        run: String,
        lot: String,
    ) {
        val entry = UUID.randomUUID()
        // The entry's number is the one its counter has just given (BR-NUM-001).
        st.executeUpdate(
            "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$tenant', 'PL', 2026, 1) " +
                "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
        )
        st.executeUpdate(
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, " +
                "total, line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                "document_purpose, document_date, posting_seq) " +
                "SELECT '$entry', r.tenant_id, (SELECT 'PL-2026-' || lpad(n.last_value::text, 6, '0') FROM number_sequence n " +
                "WHERE n.tenant_id = r.tenant_id AND n.type = 'PL' AND n.year = 2026), 'PL', 'PAYROLL', " +
                "r.period_end, (SELECT p.id FROM accounting_period p WHERE p.tenant_id = r.tenant_id " +
                "AND r.period_end BETWEEN p.starts_on AND p.ends_on), 'Planilla', 'POSTED', 'GTQ', " +
                "(SELECT sum(debit) FROM payroll_lot_entry_lines(r.tenant_id, '$lot', NULL)), " +
                "(SELECT count(*) FROM payroll_lot_entry_lines(r.tenant_id, '$lot', NULL)), r.number, now(), r.approved_by, now(), " +
                "r.approved_by, 'PAYROLL_RUN', r.id, 'MAIN', r.period_end, nextval('journal_entry_posting_seq') " +
                "FROM payroll_run r WHERE r.id = '$run'",
        )
        st.executeUpdate(
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                "business_line_id, project_id, entry_date, period_id, entry_number, posting_seq) " +
                "SELECT e.tenant_id, e.id, row_number() OVER (), l.account_id, l.debit, l.credit, l.branch_id, l.cost_centre_id, " +
                "l.business_line_id, l.project_id, e.entry_date, e.period_id, e.number, e.posting_seq " +
                "FROM journal_entry e, payroll_lot_entry_lines(e.tenant_id, '$lot', NULL) l WHERE e.id = '$entry'",
        )
        st.executeUpdate("DELETE FROM payroll_lot_line WHERE lot_id = '$lot'")
        st.executeUpdate("DELETE FROM payroll_lot WHERE id = '$lot'")
        st.executeUpdate(
            "UPDATE payroll_run SET status = 'CERRADA', closed_by = approved_by, closed_at = now(), entry_id = '$entry', " +
                "version = version + 1 WHERE id = '$run'",
        )
    }

    @Test
    fun `TC-PRL-029-12 a run closed under the old flow is paid, its payment voided and paid again, no internal error`() {
        val c = Company()
        val run = c.mixedRun(methods = mapOf("G-2" to "CHEQUE"))
        val lot = checkNotNull(c.lotOf(run))
        val cheques =
            c
                .query(
                    "SELECT payroll_employee_id::text FROM payroll_lot_line WHERE lot_id = '$lot' AND method = 'CHEQUE' AND net > 0 " +
                        "ORDER BY payroll_employee_id",
                ) { it.getString(1) }
                .map { it to "${900000 + (1..99999).random()}" }
        c.closedUnderTheOldFlow(run, lot)
        assertEquals("CERRADA", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_lot WHERE run_id = '$run'") { it.getLong(1) }.single())
        // Paid as built: no lot named, one EG of the run's whole net.
        c
            .pay(run, c.defaultBank, lot = null, date = "2026-12-31", reference = "TRF-OLD-1", cheques = cheques)
            .andExpect(status().isCreated)
        assertEquals("PAGADA", c.hr.get("$runs/$run").read<String>("$.status"))
        // Voided by another person, no lot in the request: the run goes back to CERRADA, its payment ANULADO, its EG voided.
        c.act(run, "payment/void", c.payerVoider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertEquals("CERRADA", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals(
            listOf("ANULADO"),
            c.query("SELECT status FROM payroll_payment WHERE run_id = '$run'") { it.getString(1) },
        )
        assertEquals(
            listOf("PL:POSTED", "EG:VOIDED"),
            c.query(
                "SELECT type || ':' || status FROM journal_entry WHERE document_id IN ('$run', " +
                    "(SELECT id FROM payroll_payment WHERE run_id = '$run')) AND origin = 'PAYROLL' ORDER BY type DESC",
            ) { it.getString(1) },
        )
        // A lot request on a run with no lot is refused with a code, never an internal error.
        c.act(run, "payment/void", c.payerVoider, """{"reason":"Otra vez"}""").expectError(409, "PRL_RUN_STATUS_INVALID")
        // And it is paid again, as built.
        c
            .pay(
                run,
                c.defaultBank,
                lot = null,
                date = "2026-12-31",
                reference = "TRF-OLD-2",
                cheques =
                    cheques.map {
                        it.first to
                            "${it.second}1"
                    },
            ).andExpect(status().isCreated)
        assertEquals("PAGADA", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-022-40 the database refuses a bank set on the run outside a lot's payment`() {
        val c = Company()
        val g = c.guarded()
        val bank = c.bank()
        val runBank = c.refusedWith("UPDATE payroll_run SET bank_account_id = '$bank', version = version + 1 WHERE id = '${g.run}'")!!
        assertTrue(runBank.contains("an approved run changes only its bank"), runBank)
    }

    @Test
    fun `TC-PRL-022-41 the database refuses a move of the run's advance account`() {
        val c = Company()
        val g = c.guarded()
        val moved =
            c.refusedWith(
                "UPDATE payroll_run SET advance_account_id = '${c.chart.getValue(
                    "112040102",
                )}', version = version + 1 WHERE id = '${g.run}'",
            )!!
        assertTrue(moved.contains("its advance account is set while the draft is prepared only"), moved)
    }

    @Test
    fun `TC-PRL-022-42 the database refuses an answer by the one who held the case`() {
        val c = Company()
        val g = c.guarded()
        val selfAnswer =
            c.refusedWith(
                "UPDATE payroll_held_case SET stage = 'GERENCIA', answered_by = marked_by, answered_at = now(), outcome = 'CONFIRMAR', " +
                    "version = version + 1 WHERE id = '${g.caseB}' AND stage = 'CONTABILIDAD'",
            )!!
        assertTrue(selfAnswer.contains("answered by the round's submitter"), selfAnswer)
    }

    @Test
    fun `TC-PRL-022-43 the database refuses a change of a held case's note after its answer`() {
        val c = Company()
        val g = c.guarded()
        c.caseAct(g.caseA, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        val frozen = c.refusedWith("UPDATE payroll_held_case SET note = 'otra nota', version = version + 1 WHERE id = '${g.caseA}'")!!
        assertTrue(frozen.contains("its run, employee, note and mark never change"), frozen)
    }

    @Test
    fun `TC-PRL-022-44 the database refuses a case moved to another case's round`() {
        val c = Company()
        val g = c.guarded()
        c.caseAct(g.caseA, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        c.caseAct(g.caseB, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        val roundB = c.caseState(g.caseB)[1]
        val swapped = c.refusedWith("UPDATE payroll_held_case SET round_id = '$roundB', version = version + 1 WHERE id = '${g.caseA}'")!!
        assertTrue(swapped.contains("a move changes its own columns only"), swapped)
    }

    @Test
    fun `TC-PRL-022-45 the database refuses a release by the one who held the case`() {
        val c = Company()
        val g = c.guarded()
        c.caseAct(g.caseA, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        val releaser =
            c.refusedWith(
                "UPDATE payroll_held_case SET stage = 'RESUELTA', released_by = marked_by, released_at = now(), final_net = 1, " +
                    "version = version + 1 WHERE id = '${g.caseA}'",
            )!!
        assertTrue(releaser.contains("released by the approver of its round, who did not hold or answer it"), releaser)
    }

    /** G-4's case answered `SUELDO_ANTERIOR` (a raise took effect in the fortnight) and released: its CASO salary row is written. */
    private fun Company.caseSalaryRun(): Pair<Guarded, String> {
        val run = mixedRun(methods = mapOf("G-2" to "CHEQUE"), approve = false)
        val staff = staff(run)
        val g4 = staff.getValue("G-4").first
        owner(
            "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason) " +
                "SELECT '${UUID.randomUUID()}', tenant_id, payroll_employee_id, DATE '2026-11-16', monthly_salary + 100000, 'CAMBIO', " +
                "'Aumento' " +
                "FROM payroll_salary WHERE payroll_employee_id = '$g4' AND kind = 'INGRESO'",
        )
        // V338 HR-2: the raise changes the roster's fingerprint (the salary in force), so the run is recomputed on the confirmed control.
        act(run, "recompute", hr).andExpect(status().isOk)
        reviewed(run)
        val case = mark(run, g4).andExpect(status().isCreated).read<String>("$.id")
        act(run, "approve", approver).andExpect(status().isOk)
        caseAct(case, "answer", reviewer, """{"outcome":"SUELDO_ANTERIOR","note":"Con su sueldo anterior"}""").andExpect(status().isOk)
        caseAct(case, "release", manager).andExpect(status().isOk)
        return Guarded(run, lotOf(run)!!, staff.getValue("G-1").first, staff.getValue("G-3").first, g4, case, case) to g4
    }

    @Test
    fun `TC-PRL-022-46 a case salary stays out of the readers of the employee's salary`() {
        val c = Company()
        val (_, g4) = c.caseSalaryRun()
        val rows = c.query("SELECT kind FROM payroll_salary WHERE payroll_employee_id = '$g4' ORDER BY kind") { it.getString(1) }
        assertEquals(listOf("CAMBIO", "CASO", "INGRESO"), rows)
        // The labour file's salary history lists the two real salaries, the one in force is the raise, never the case's row.
        val file = c.hr.get("/api/v1/payroll/employees/$g4").andExpect(status().isOk)
        assertEquals(listOf("CAMBIO", "INGRESO"), file.read<List<String>>("$.salaries[*].kind").sorted())
    }

    @Test
    fun `TC-PRL-022-47 the database allows one case salary for each case`() {
        val c = Company()
        val (g, g4) = c.caseSalaryRun()
        val insert =
            "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, kind, monthly_salary, valid_from, held_case_id, reason, " +
                "created_at) SELECT '${UUID.randomUUID()}', tenant_id, payroll_employee_id, kind, monthly_salary, valid_from, " +
                "held_case_id, reason, created_at + interval '1 second' FROM payroll_salary WHERE held_case_id = '${g.caseA}'"
        // The guard (a case salary of a case awaiting its release) is off for the fixture: the unique index is under test.
        val second =
            runCatching {
                TestTenants.asOwner(c.tenant) { connection ->
                    connection.createStatement().use { st ->
                        st.execute("ALTER TABLE payroll_salary DISABLE TRIGGER payroll_salary_guard_tg")
                        st.execute(insert)
                    }
                }
            }.exceptionOrNull()?.message!!
        assertTrue(second.contains("payroll_salary_case_uq"), second)
        assertEquals(
            1L,
            c
                .query(
                    "SELECT count(*) FROM payroll_salary WHERE payroll_employee_id = '$g4' AND held_case_id IS NOT NULL",
                ) { it.getLong(1) }
                .single(),
        )
    }

    /** Runs [sql] and touches [entry]'s status in one owner transaction, so the deferred proofs of the entry run at the commit; the refusal's text. */
    private fun Company.tamper(
        entry: String,
        vararg sql: String,
    ): String? = tamperWith(entry, false, *sql)

    /**
     * As [tamper], with the statements written under a SAVEPOINT released before the commit (a nested transaction: its rows carry the
     * subtransaction's xid, not the transaction's).
     */
    private fun Company.tamperUnderSavepoint(
        entry: String,
        vararg sql: String,
    ): String? = tamperWith(entry, true, *sql)

    private fun Company.tamperWith(
        entry: String,
        savepoint: Boolean,
        vararg sql: String,
    ): String? {
        val restore = {
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.execute("ALTER TABLE journal_entry_line ENABLE TRIGGER journal_entry_line_append_only_tg")
                    st.execute("ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg")
                }
            }
        }
        return try {
            runCatching {
                TestTenants.asOwner(tenant) { connection ->
                    connection.createStatement().use { st ->
                        // The journal's own guards (a posted line never changes, an entry only voids) are off for the fixture, in a
                        // transaction the refused proof rolls back: the lot's proof is what is under test.
                        st.execute("ALTER TABLE journal_entry_line DISABLE TRIGGER journal_entry_line_append_only_tg")
                        st.execute("ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg")
                        val saved = if (savepoint) connection.setSavepoint() else null
                        sql.forEach { st.executeUpdate(it) }
                        saved?.let { connection.releaseSavepoint(it) }
                        st.executeUpdate("UPDATE journal_entry SET status = status WHERE id = '$entry'")
                    }
                }
            }.exceptionOrNull()?.message
        } finally {
            restore()
        }
    }

    /** The statements as the owner with the journal's guards off, committed (so every deferred trigger runs); the refusal's message, or null. */
    private fun Company.tamperDeferred(
        switchedOff: List<Pair<String, String>>,
        vararg sql: String,
    ): String? {
        val restore = {
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.execute("ALTER TABLE journal_entry_line ENABLE TRIGGER journal_entry_line_append_only_tg")
                    st.execute("ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg")
                    switchedOff.forEach { (table, trigger) -> st.execute("ALTER TABLE $table ENABLE TRIGGER $trigger") }
                }
            }
        }
        return try {
            runCatching {
                TestTenants.asOwner(tenant) { connection ->
                    connection.createStatement().use { st ->
                        st.execute("ALTER TABLE journal_entry_line DISABLE TRIGGER journal_entry_line_append_only_tg")
                        st.execute("ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg")
                        switchedOff.forEach { (table, trigger) -> st.execute("ALTER TABLE $table DISABLE TRIGGER $trigger") }
                        sql.forEach { st.executeUpdate(it) }
                    }
                }
            }.exceptionOrNull()?.message
        } finally {
            restore()
        }
    }

    private fun Company.provEntry(lot: String): String =
        query("SELECT id::text FROM journal_entry WHERE document_type = 'PAYROLL_LOT' AND document_id = '$lot' AND status = 'POSTED'") {
            it.getString(1)
        }.single()

    private fun firstLine(
        entry: String,
        side: String,
    ) = "(SELECT id FROM journal_entry_line WHERE entry_id = '$entry' AND $side > 0 ORDER BY line_no LIMIT 1)"

    @Test
    fun `TC-PRL-026-14 a lot paid after its month closed posts on the recording day with the payment date on its bank lines`() {
        val c = Company()
        val g = c.guarded()
        c.closeNovember()
        // BR-JRN-018 (provisional, logged): both entries keep the period's end as their document date and post in the open month; the bank
        // movement's date is the payment's, kept on the payment and on each bank line's description as a human aid (the reconciliation
        // matches on the entry's date within its window).
        c.payLot(g.run, date = "2026-12-01")
        val nom = c.nomEntry(g.run)
        val prov = c.provEntry(g.lot)
        val dates =
            c.query("SELECT document_date::text, entry_date::text FROM journal_entry WHERE id IN ('$nom', '$prov') ORDER BY id") {
                it.getString(1) to it.getString(2)
            }
        assertEquals(listOf("2026-11-30" to "2026-12-01", "2026-11-30" to "2026-12-01"), dates)
        assertEquals(
            "2026-12-01",
            c.query("SELECT payment_date::text FROM payroll_payment WHERE lot_id = '${g.lot}'") { it.getString(1) }.single(),
        )
        val bankLines =
            c.query("SELECT description FROM journal_entry_line WHERE entry_id = '$nom' AND credit > 0 AND description NOT LIKE 'LOT-%'") {
                it.getString(1)
            }
        assertTrue(bankLines.isNotEmpty() && bankLines.all { it.contains("2026-12-01") }, bankLines.toString())
        // A complementary lot released after the close (its own number) is paid the next day: its entries are dated as the first lot's.
        for (case in listOf(g.caseA, g.caseB)) {
            c.caseAct(case, "answer", c.reviewer, answerBody).andExpect(status().isOk)
            c.caseAct(case, "release", c.manager).andExpect(status().isOk)
        }
        c.payLot(g.run, date = "2026-12-02")
        val second =
            c
                .query("SELECT id::text, number FROM payroll_lot WHERE run_id = '${g.run}' AND sequence = 1") {
                    it.getString(1) to it.getString(2)
                }.single()
        assertEquals("LOT-2026-000002", second.second)
        val secondDates =
            c.query(
                "SELECT e.document_date::text, e.entry_date::text FROM journal_entry e JOIN payroll_payment p ON p.entry_id = e.id " +
                    "WHERE p.lot_id = '${second.first}' AND p.status = 'PAGADO'",
            ) { it.getString(1) to it.getString(2) }
        assertEquals(listOf("2026-11-30" to "2026-12-01"), secondDates)
        assertEquals(
            "2026-12-02",
            c.query("SELECT payment_date::text FROM payroll_payment WHERE lot_id = '${second.first}'") { it.getString(1) }.single(),
        )
    }

    @Test
    fun `TC-PRL-078-09 each held employee is paid exactly once across the lots of the run`() {
        val c = Company()
        val g = c.guarded()
        val net =
            c.hr
                .get("$runs/${g.run}")
                .read<Int>("$.net")
                .toLong()
        c.payLot(g.run)
        // Both cases are released after the first lot was paid: the two employees share the complementary lot, then it is paid.
        for (case in listOf(g.caseA, g.caseB)) {
            c.caseAct(case, "answer", c.reviewer, answerBody).andExpect(status().isOk)
            c.caseAct(case, "release", c.manager).andExpect(status().isOk)
        }
        c.payLot(g.run)
        assertEquals("PAGADA", c.hr.get("$runs/${g.run}").read<String>("$.status"))
        // Every employee of the run is in exactly one live lot, and the live payments add up to the run's net.
        val perEmployee =
            c.query(
                "SELECT l.payroll_employee_id::text, count(*) FROM payroll_lot_line l JOIN payroll_lot t ON t.id = l.lot_id " +
                    "WHERE t.run_id = '${g.run}' AND t.status = 'PAGADO' GROUP BY 1",
            ) { it.getString(1) to it.getLong(2) }
        assertEquals(4, perEmployee.size)
        assertTrue(perEmployee.all { it.second == 1L }, perEmployee.toString())
        assertEquals(
            net,
            c.query("SELECT sum(amount) FROM payroll_payment WHERE run_id = '${g.run}' AND status = 'PAGADO'") { it.getLong(1) }.single(),
        )
        assertEquals(
            2L,
            c.query("SELECT count(*) FROM payroll_lot WHERE run_id = '${g.run}' AND status = 'PAGADO'") { it.getLong(1) }.single(),
        )
    }

    @Test
    fun `TC-PRL-026-25 the database refuses a NOM line on another account than the lot's lines give`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)
        val nom = c.nomEntry(g.run)
        val refusal =
            c.tamper(
                nom,
                "UPDATE journal_entry_line SET account_id = '${c.chart.getValue("112040102")}' WHERE id = ${firstLine(nom, "debit")}",
            )
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("the lot's NOM"), refusal)
        // The NOM stands untouched: the run's lot is paid.
        assertEquals("PAGADO", c.query("SELECT status FROM payroll_lot WHERE id = '${g.lot}'") { it.getString(1) }.single())
    }

    @Test
    fun `TC-PRL-026-26 the database refuses a NOM line with another dimension than the lot's lines give`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)
        val nom = c.nomEntry(g.run)
        val refusal =
            c.tamper(
                nom,
                "UPDATE journal_entry_line SET cost_center_id = NULL WHERE id = ${firstLine(nom, "debit")} AND cost_center_id IS NOT NULL",
                "UPDATE journal_entry_line SET business_line_id = NULL WHERE id = ${firstLine(
                    nom,
                    "debit",
                )} AND business_line_id IS NOT NULL",
            )
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("the lot's NOM"), refusal)
    }

    @Test
    fun `TC-PRL-026-27 the database refuses a PROV line that is not what the lot's lines give`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)
        val prov = c.provEntry(g.lot)
        val refusal =
            c.tamper(
                prov,
                "UPDATE journal_entry_line SET account_id = '${c.chart.getValue("112040102")}' WHERE id = ${firstLine(prov, "credit")}",
            )
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("payroll_lot"), refusal)
        assertTrue(refusal.contains("its entry must be a PL referencing the lot"), refusal)
    }

    @Test
    fun `TC-PRL-026-28 a lot posts its NOM and its PROV exactly once`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)

        fun live(type: String) =
            c
                .query(
                    "SELECT count(*) FROM journal_entry WHERE document_type = '$type' AND status = 'POSTED' AND " +
                        "document_id IN (SELECT id FROM payroll_payment WHERE lot_id = '${g.lot}' UNION SELECT '${g.lot}'::uuid)",
                ) { it.getLong(1) }
                .single()
        assertEquals(1L, live("PAYROLL_PAYMENT"))
        assertEquals(1L, live("PAYROLL_LOT"))
        // The API refuses a second payment of the paid lot and nothing more is posted.
        val bank = c.defaultBank
        c.pay(g.run, bank, lot = g.lot, date = "2026-12-31", reference = "TRF-X").andExpect(status().isConflict)
        assertEquals(1L, live("PAYROLL_PAYMENT"))
        assertEquals(1L, live("PAYROLL_LOT"))
        // The database refuses a second live payment of the lot, whoever writes.
        val second =
            c.refusedWith(
                "INSERT INTO payroll_payment (id, tenant_id, run_id, lot_id, bank_account_id, payment_date, amount, transfer_amount, " +
                    "status, entry_id, created_by, updated_by) SELECT '${UUID.randomUUID()}', tenant_id, run_id, lot_id, " +
                    "bank_account_id, " +
                    "payment_date, amount, transfer_amount, status, entry_id, created_by, updated_by FROM payroll_payment " +
                    "WHERE lot_id = '${g.lot}'",
            )!!
        assertTrue(second.contains("payroll_payment"), second)
    }

    @Test
    fun `TC-PRL-026-29 the database refuses a paid lot whose PROV was voided alone`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)
        val prov = c.provEntry(g.lot)
        val refusal =
            c.tamper(
                prov,
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'Prueba', reversed_by = '${c.nomEntry(
                    g.run,
                )}' WHERE id = '$prov'",
            )
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("a paid lot posts its entry on its own document exactly once"), refusal)
    }

    @Test
    fun `TC-PRL-026-32 the accounts are proved for lines written under a savepoint too`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)
        val nom = c.nomEntry(g.run)
        val prov = c.provEntry(g.lot)
        val wrong = c.chart.getValue("112040102")
        val nomRefusal =
            c.tamperUnderSavepoint(
                nom,
                "UPDATE journal_entry_line SET account_id = '$wrong' WHERE id = ${firstLine(nom, "debit")}",
            )
        assertNotNull(nomRefusal, "a NOM line on a wrong account, written under a savepoint, is refused")
        assertTrue(nomRefusal!!.contains("the lot's NOM"), nomRefusal)
        val provRefusal =
            c.tamperUnderSavepoint(prov, "UPDATE journal_entry_line SET account_id = '$wrong' WHERE id = ${firstLine(prov, "credit")}")
        assertNotNull(provRefusal, "a PROV line on a wrong account, written under a savepoint, is refused")
        assertTrue(provRefusal!!.contains("its entry must be a PL referencing the lot"), provRefusal)
    }

    @Test
    fun `TC-PRL-026-33 the database refuses a lot marked paid at the commit with no entry at all`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)
        val nom = c.nomEntry(g.run)
        val prov = c.provEntry(g.lot)
        // The owner role voids an entry (the journal's guards, its own deferred trigger and the row's BEFORE guard off) and keeps the lot PAGADO with its
        // payment row: the deferred triggers of the lot row and of the payment row carry the proof alone.
        val lotRefusal =
            c.tamperDeferred(
                listOf("journal_entry" to "journal_entry_payroll_lot_tg", "payroll_lot" to "payroll_lot_guard_tg"),
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'Prueba', reversed_by = '$nom' WHERE id = '$prov'",
                "UPDATE payroll_lot SET version = version WHERE id = '${g.lot}'",
            )
        assertNotNull(lotRefusal, "the lot row's own trigger refuses a paid lot with no live PROV")
        assertTrue(lotRefusal!!.contains("a paid lot posts its entry on its own document exactly once"), lotRefusal)
        val paymentRefusal =
            c.tamperDeferred(
                listOf("journal_entry" to "journal_entry_payroll_payment_tg", "payroll_payment" to "payroll_payment_guard_tg"),
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'Prueba', reversed_by = '$prov' WHERE id = '$nom'",
                "UPDATE payroll_payment SET updated_at = updated_at WHERE entry_id = '$nom'",
            )
        assertNotNull(paymentRefusal, "the payment row's own trigger refuses a live payment whose NOM is not posted")
        assertTrue(paymentRefusal!!.contains("its entry must be the lot's NOM"), paymentRefusal)
    }

    @Test
    fun `TC-PRL-026-31 the database refuses a PROV that references no lot`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)
        val prov = c.provEntry(g.lot)
        val refusal = c.tamper(prov, "UPDATE journal_entry SET reference = NULL WHERE id = '$prov'")
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("its entry must be a PL referencing the lot"), refusal)
    }

    @Test
    fun `TC-PRL-029-11 the void of a lot's payment leaves no live entry of the lot`() {
        val c = Company()
        val g = c.guarded()
        c.payLot(g.run)
        val nom = c.nomEntry(g.run)
        val prov = c.provEntry(g.lot)
        c.act(g.run, "payment/void", c.payerVoider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertEquals(
            0L,
            c
                .query(
                    "SELECT count(*) FROM journal_entry WHERE status = 'POSTED' AND id IN ('$nom', '$prov') OR " +
                        "(status = 'POSTED' AND document_id = '${g.lot}')",
                ) { it.getLong(1) }
                .single(),
        )
        assertEquals(
            listOf("VOIDED", "VOIDED"),
            c.query("SELECT status FROM journal_entry WHERE id IN ('$nom', '$prov')") { it.getString(1) },
        )
        assertEquals("POR_PAGAR", c.query("SELECT status FROM payroll_lot WHERE id = '${g.lot}'") { it.getString(1) }.single())
        // Paid again: one NOM and one PROV live again, the voided ones do not count.
        c.payLot(g.run, date = "2026-12-31")
        assertEquals(
            2L,
            c
                .query(
                    "SELECT count(*) FROM journal_entry WHERE status = 'POSTED' AND document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_LOT') " +
                        "AND " +
                        "document_id IN (SELECT id FROM payroll_payment WHERE lot_id = '${g.lot}' UNION SELECT '${g.lot}'::uuid)",
                ) { it.getLong(1) }
                .single(),
        )
    }

    @Test
    fun `TC-PRL-022-28 a role without an account refuses the zero-net post`() {
        val c = Company()
        val run = c.zeroNetRun()
        c.owner("DELETE FROM system_account WHERE tenant_id = '${c.tenant}' AND role = 'PROVISION_AGUINALDO'")
        c.reviewed(run)
        c
            .act(
                run,
                "approve",
                c.approver,
            ).expectError(422, "PRL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("PROVISION_AGUINALDO"))
        assertEquals("VALIDADA", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-026-23 a lot's lines written in several statements of one transaction are proved whole at the commit`() {
        val c = Company()
        val (run, _, _) = c.caseRun()
        val lot = c.lotOf(run)!!
        val nets = c.query("SELECT net FROM payroll_lot_line WHERE lot_id = '$lot' ORDER BY payroll_employee_id LIMIT 3") { it.getLong(1) }
        assertEquals(3, nets.size)
        val newLot = UUID.randomUUID()
        val columns = "tenant_id, lot_id, payroll_employee_id, source, method, bank_name, account_type, account_number, net, created_by"
        val line = { offset: Int, net: Long ->
            "INSERT INTO payroll_lot_line ($columns) SELECT tenant_id, '$newLot', payroll_employee_id, source, method, bank_name, " +
                "account_type, account_number, $net, created_by FROM payroll_lot_line WHERE lot_id = '$lot' " +
                "ORDER BY payroll_employee_id OFFSET $offset LIMIT 1"
        }

        fun write(lastNet: Long) =
            runCatching {
                TestTenants.asOwner(c.tenant) { connection ->
                    connection.createStatement().use { st ->
                        // The employee's one-live-lot guard is off for the fixture: the proof at the commit is what is under test.
                        st.execute("ALTER TABLE payroll_lot_line DISABLE TRIGGER payroll_lot_line_guard_tg")
                        st.execute(
                            "INSERT INTO payroll_lot (id, tenant_id, run_id, number, sequence, status, amount, created_by, updated_by) " +
                                "SELECT '$newLot', tenant_id, run_id, 'LOT-2026-000098', 1, 'POR_PAGAR', ${nets.sum()}, " +
                                "created_by, created_by FROM payroll_lot WHERE id = '$lot'",
                        )
                        st.execute(line(0, nets[0]))
                        st.execute(line(1, nets[1]))
                        st.execute(line(2, lastNet))
                        st.execute("ALTER TABLE payroll_lot_line ENABLE TRIGGER payroll_lot_line_guard_tg")
                    }
                }
            }.exceptionOrNull() as SQLException?
        // The last statement breaks the lot (a line's net is not its employee's net, and the sum differs): the commit is refused.
        val refused = write(nets[2] + 1)
        assertNotNull(refused)
        assertTrue(refused!!.message!!.contains("payroll_lot"), refused.message)
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_lot WHERE id = '$newLot'") { it.getLong(1) }.single())
    }

    @Test
    fun `TC-PER-006-08 the preview counts the lots and the cases, TC-PER-003-27 an open case or unpaid complementary lot is a warning`() {
        val c = Company()
        val (run, id, _) = c.caseRun()
        val november =
            c
                .query(
                    "SELECT id::text FROM accounting_period WHERE tenant_id = '${c.tenant}' AND month = 11",
                ) { it.getString(1) }
                .single()
        val reader = signedIn(c.tenant, "period.read", PrlPermissions.READ)

        fun count(code: String) =
            reader
                .get(
                    "/api/v1/periods/$november/checks",
                ).andExpect(status().isOk)
                .read<List<Int>>("$.items[?(@.code == '$code')].count")
                .single()
        // The first lot waits: the month is held.
        assertEquals(1, count("PRL_PERIODS_UNPAID"))
        c.payLot(run)
        // The first lot paid clears the blocking check; the open case is the warning.
        assertEquals(0, count("PRL_PERIODS_UNPAID"))
        assertEquals(1, count("PRL_RUNS_UNPAID"))
        c.caseAct(id, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        c.caseAct(id, "release", c.manager).andExpect(status().isOk)
        // The complementary lot to pay stays the warning until it is paid.
        assertEquals(1, count("PRL_RUNS_UNPAID"))
        c.payLot(run)
        assertEquals(0, count("PRL_RUNS_UNPAID"))
    }

    @Test
    fun `TC-REP-004-19 the lots to pay are for the person who made none of the run, TC-REP-004-22 another company never counts`() {
        val c = Company()
        val maker = c.proposer()
        val period = c.guardPeriod()
        c.changeBy(maker, c.staffFile("G-1"))
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        val preparer = c.userOf("prepared_by", run)
        val reviewer = c.userOf("reviewed_by", run)
        val approver = c.userOf("approved_by", run)
        val makerId =
            c
                .query("SELECT user_id::text FROM payroll_run_maker WHERE run_id = '$run' AND source = 'PAY_CHANGE'") {
                    UUID.fromString(it.getString(1))
                }.single()
        val seventh = UUID.randomUUID()

        fun lots(user: UUID) = tenantTx.execute(c.tenant) { lotsToPay.count(user) }!!
        listOf(preparer, reviewer, approver, makerId).forEach { assertEquals(0L, lots(it).count) }
        assertEquals(1L, lots(seventh).count)
        assertEquals(1L, lots(seventh).waiting)
        // UC-REP-004's `oldest`: the lot waits since its run's approval (today); nothing is counted for the run's own people.
        assertEquals(LocalDate.of(2026, 12, 1), lots(seventh).oldest)
        assertNull(lots(preparer).oldest)
        // Another company's lots are never counted.
        val other = Company()
        assertEquals(0L, tenantTx.execute(other.tenant) { lotsToPay.count(seventh) }!!.waiting)
        // The lot paid leaves the list.
        c.payLot(run)
        assertEquals(0L, lots(seventh).count)
    }

    @Test
    fun `TC-REP-004-20 the held cases to answer, TC-REP-004-21 the held cases to release`() {
        val c = Company()
        val (run, id, _) = c.caseRun()
        val sender = c.userOf("approved_by", run)
        val reviewer = c.userOf("reviewed_by", run)
        val preparer = c.userOf("prepared_by", run)
        val accountant = UUID.randomUUID()

        fun cases(
            user: UUID,
            answer: Boolean = true,
            release: Boolean = true,
        ) = tenantTx.execute(c.tenant) {
            casesToDecide.count(user, answer, release)
        }!!
        // A case with the accountant: counted for the accountants who are neither the sender nor a maker.
        assertEquals(1L, cases(reviewer).count)
        assertEquals(1L, cases(accountant).count)
        // UC-REP-004's `oldest` (UX-4): the case waits since it was sent; null where the person may take none.
        assertEquals(LocalDate.of(2026, 12, 1), cases(accountant).oldest)
        assertNull(cases(sender).oldest)
        assertEquals(0L, cases(sender).count)
        assertEquals(0L, cases(preparer).count)
        assertEquals(0L, cases(accountant, answer = false).count)
        c.caseAct(id, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        val answerer = c.userOf("answered_by", id, "payroll_held_case")
        // Answered, it waits for the manager: not the one who held it, nor who answered it, nor the reviewer.
        val manager = UUID.randomUUID()
        assertEquals(1L, cases(manager).count)
        assertEquals(LocalDate.of(2026, 12, 1), cases(manager).oldest, "waiting since the accountant's answer")
        assertEquals(0L, cases(sender).count)
        assertEquals(0L, cases(answerer).count)
        assertEquals(0L, cases(manager, release = false).count)
        assertEquals(1L, cases(manager).waiting)
        assertEquals(0L, tenantTx.execute(Company().tenant) { casesToDecide.count(manager, true, true) }!!.waiting)
    }

    // ---- T-PRL-HR HR-1 stage 3: the run's approval authorises the fortnight's movements (UC-PRL-022, BR-PRL-071) --------------------

    @Autowired
    private lateinit var personnelMovements: PersonnelMovements

    private val movementsPath = "/api/v1/payroll/movements"

    /**
     * [run] recomputed (a movement recorded since its preparation is read, and the submission's `PRL_RUN_MOVEMENTS_CHANGED` check passes),
     * sent and reviewed (the caller verified the bank details of its recipients before), so a hire registered meanwhile is left alone.
     */
    private fun Company.sentAndReviewed(run: String) {
        act(run, "recompute", hr).andExpect(status().isOk)
        verifyOnSubmit = false
        act(run, "submit", hr).andExpect(status().isOk)
        act(run, "review", reviewer).andExpect(status().isOk)
    }

    /** The body of an Alta of a person hired [hire] (a fresh CUI), paid by cheque unless [bank] names an account. */
    private fun Company.hireBody(
        hire: String = "2026-11-20",
        scheme: String = "SALARIO_FIJO",
        employerIgss: String? = "999",
        bank: String? = null,
    ): String {
        val cui = cuis++
        val payment =
            if (bank == null) {
                """"paymentMethod":"CHEQUE""""
            } else {
                """"paymentMethod":"TRANSFERENCIA","bankName":"Banco demo","bankAccountType":"MONETARIA","bankAccountNumber":"$bank""""
            }
        val employer = employerIgss?.let { ""","employerIgssNumber":"$it"""" }.orEmpty()
        return """{"givenNames":"Empleado Demo","surnames":"Alta $cui","cui":"$cui","position":"Auxiliar","scheme":"$scheme",""" +
            """"hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA","branchId":"$branch",""" +
            """"businessLineId":"$businessLine","costCentreId":"$costCentre","monthlySalary":400228,""" +
            """$payment$employer}"""
    }

    private fun Company.recordHire(body: String): ResultActions = hr.post("$movementsPath/hires", body, key())

    private fun Company.recordBaja(
        file: String,
        date: String,
        reference: String,
        reason: String? = null,
        by: TestClient = hr,
    ): ResultActions {
        val extra = reason?.let { ""","reason":"$it"""" }.orEmpty()
        return by.post(
            "$movementsPath/terminations",
            """{"employeeId":"$file","terminationDate":"$date","reference":"$reference"$extra}""",
            key(),
        )
    }

    private fun Company.movementStatus(id: String): String =
        query("SELECT status FROM payroll_personnel_movement WHERE id = '$id'") { it.getString(1) }.single()

    private fun Company.fileStatus(id: String): String =
        query("SELECT status FROM payroll_employee WHERE id = '$id'") {
            it.getString(1)
        }.single()

    /** A registered suspension of [file] written as the owner (its proof is a column set, not a file here). */
    private fun Company.suspend(
        file: String,
        number: String,
        period: String? = null,
        frequency: String = "QUINCENAL",
        updatedAt: Instant = clock.instant(),
        from: String = "2026-11-18",
        to: String = "2026-11-19",
        adjustment: Long? = 0,
    ): String {
        val id = UUID.randomUUID().toString()
        val period =
            period ?: query("SELECT id::text FROM payroll_period WHERE tenant_id = '$tenant' AND kind = 'Q2'") { it.getString(1) }.single()
        owner(
            "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, " +
                "effective_from, effective_to, reference, salary_adjustment, proof_key, proof_name, proof_mime, proof_size, " +
                "recorded_by, created_by, updated_at) VALUES ('$id', '$tenant', '$number', 'SUSPENSION', 'REGISTRADA', '$period', " +
                "'$frequency', " +
                "'$file', '$from', '$to', 'Constancia 1', ${adjustment ?: "NULL"}, 'k/$id', 'c.pdf', 'application/pdf', 10, " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}', '$updatedAt')",
        )
        return id
    }

    /** A staff document of [file] recorded by human resources and approved by the decider: an `AUSENCIA_SIN_GOCE` with its backed adjustment. */
    private fun Company.document(
        file: String,
        from: String,
        to: String,
        adjustment: Long?,
    ) {
        val adj = adjustment?.let { ""","salaryAdjustment":$it""" }.orEmpty()
        val id =
            hr
                .post(
                    "/api/v1/payroll/employees/$file/staff-documents",
                    """{"kind":"AUSENCIA_SIN_GOCE","dateFrom":"$from","dateTo":"$to","reference":"Acta 55"$adj}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        decider.post("/api/v1/payroll/staff-documents/$id/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-022-55 the approval authorises the Alta, Baja and suspension, the held person's waits, TC-PRL-100-18 employer number`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        val staff = c.staff(run)
        val g2 = staff.getValue("G-2").first
        val g3 = staff.getValue("G-3").first
        val g4 = staff.getValue("G-4").first
        val alta = c.recordHire(c.hireBody()).andExpect(status().isCreated).read<String>("$.id")
        val altaFile = c.query("SELECT id::text FROM payroll_employee WHERE status = 'ALTA_REGISTRADA'") { it.getString(1) }.single()
        val baja =
            c
                .recordBaja(
                    g3,
                    "2026-11-25",
                    "Carta 7",
                    reason = "Renuncia voluntaria",
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val held = c.recordBaja(g4, "2026-11-26", "Carta 8").andExpect(status().isCreated).read<String>("$.id")
        val suspension = c.suspend(g2, "MOV-2026-900001")
        assertEquals("REGISTRADA", c.movementStatus(alta))
        // Nothing is authorised before the approval; the company's employer number is still empty.
        assertEquals(null, c.hr.get("/api/v1/payroll/settings").read<String?>("$.employerIgssNumber"))
        c.sentAndReviewed(run)
        c.mark(run, g4).andExpect(status().isCreated)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        val approver = c.userOf("approved_by", run)
        // The Alta, the Baja and the suspension are authorised with the run, stamped with it and its approver; the held person's waits.
        for (id in listOf(alta, baja, suspension)) {
            val stamps =
                c
                    .query(
                        "SELECT status, run_id::text, authorised_by::text, authorised_at IS NOT NULL, version FROM payroll_personnel_movement WHERE id = '$id'",
                    ) {
                        listOf(it.getString(1), it.getString(2), it.getString(3), it.getBoolean(4), it.getInt(5))
                    }.single()
            assertEquals(listOf("AUTORIZADA", run, approver.toString(), true, 2), stamps)
        }
        assertEquals("REGISTRADA", c.movementStatus(held))
        // Files: the hire is active, the Baja ended on its date with its reason and its open post ended the same day, the suspension and
        // the held person's file stay active (a suspension is no end).
        assertEquals("ACTIVO", c.fileStatus(altaFile))
        val ended =
            c
                .query("SELECT status, termination_date::text, termination_reason FROM payroll_employee WHERE id = '$g3'") {
                    listOf(it.getString(1), it.getString(2), it.getString(3))
                }.single()
        assertEquals(listOf("BAJA", "2026-11-25", "Renuncia voluntaria"), ended)
        assertEquals(
            "2026-11-25",
            c.query("SELECT valid_to::text FROM payroll_post_assignment WHERE payroll_employee_id = '$g3'") { it.getString(1) }.single(),
        )
        assertEquals("ACTIVO", c.fileStatus(g2))
        assertEquals("ACTIVO", c.fileStatus(g4))
        // The audit: one authorisation event for each movement, the file's own events, the settings' (the employer's number, once).
        assertEquals(3, auditEvents(c.tenant, "payroll_movement.authorise").size)
        assertEquals(1, auditEvents(c.tenant, "payroll_employee.terminate").size)
        assertEquals("999", c.hr.get("/api/v1/payroll/settings").read<String>("$.employerIgssNumber"))
        assertEquals(1, auditEvents(c.tenant, "payroll_settings.update").size)
        // The Alta's authorisation is the run's: a later correction or withdrawal of an authorised movement is refused.
        c.hr
            .post("$movementsPath/$alta/withdraw", """{"reason":"Registrada por error"}""", mapOf("If-Match" to "\"2\""))
            .expectError(409, "PRL_MOVEMENT_STATUS_INVALID")
    }

    @Test
    fun `TC-PRL-100-18 an employer number the settings already hold is never replaced by an Alta`() {
        val c = Company()
        signedIn(c.tenant, PrlPermissions.SETTINGS)
            .put(
                "/api/v1/payroll/settings",
                """{"hourDivisor":240,"defaultFrequency":"QUINCENAL","employerIgssNumber":"888"}""",
                "\"0\"",
            ).andExpect(status().isOk)
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        c.recordHire(c.hireBody(employerIgss = null)).andExpect(status().isCreated)
        c.recordHire(c.hireBody(employerIgss = "777")).expectError(422, "PRL_EMPLOYER_IGSS_MISMATCH")
        c.sentAndReviewed(run)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("ACTIVO", c.query("SELECT status FROM payroll_employee WHERE employee_code LIKE 'EXP-%'") { it.getString(1) }.single())
        assertEquals("888", c.hr.get("/api/v1/payroll/settings").read<String>("$.employerIgssNumber"))
        assertEquals(1, auditEvents(c.tenant, "payroll_settings.update").size, "only the owner's own change")
    }

    @Test
    fun `TC-PRL-022-56 a held case withdraws or confirms the movement, TC-PRL-022-59 an Alta withdrawn by a case`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        val staff = c.staff(run)
        val g3 = staff.getValue("G-3").first
        val g4 = staff.getValue("G-4").first
        val bajaG3 = c.recordBaja(g3, "2026-11-25", "Carta 3").andExpect(status().isCreated).read<String>("$.id")
        val bajaG4 = c.recordBaja(g4, "2026-11-26", "Carta 4").andExpect(status().isCreated).read<String>("$.id")
        val alta = c.recordHire(c.hireBody()).andExpect(status().isCreated).read<String>("$.id")
        val altaFile = c.query("SELECT id::text FROM payroll_employee WHERE status = 'ALTA_REGISTRADA'") { it.getString(1) }.single()
        c.sentAndReviewed(run)
        val caseG3 = c.mark(run, g3).andExpect(status().isCreated).read<String>("$.id")
        val caseG4 = c.mark(run, g4).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        // Held, neither Baja is authorised; the Alta of the fortnight is.
        assertEquals("REGISTRADA", c.movementStatus(bajaG3))
        assertEquals("REGISTRADA", c.movementStatus(bajaG4))
        assertEquals("AUTORIZADA", c.movementStatus(alta))
        // `RETIRAR_ALTA` needs an Alta of the fortnight for the employee (G-3 has a Baja): refused.
        c
            .caseAct(caseG3, "answer", c.reviewer, """{"outcome":"RETIRAR_ALTA","note":"No es un alta"}""")
            .expectError(422, "PRL_CASE_OUTCOME_INVALID")
            .andExpect(jsonPath("$.params.reason").value("NO_MOVEMENT"))
        // G-3's Baja is withdrawn with the case's note (the file stays active); G-4's is confirmed with the run.
        val note = "Se retira la baja por error de fecha"
        c.caseAct(caseG3, "answer", c.reviewer, """{"outcome":"RETIRAR_BAJA","note":"$note"}""").andExpect(status().isOk)
        c.caseAct(caseG4, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        assertEquals("REGISTRADA", c.movementStatus(bajaG3), "an answer decides nothing: the release does")
        c.caseAct(caseG3, "release", c.manager).andExpect(status().isOk)
        c.caseAct(caseG4, "release", c.manager).andExpect(status().isOk)
        val withdrawn =
            c
                .query(
                    "SELECT status, withdraw_reason, withdrawn_by IS NOT NULL, run_id IS NULL FROM payroll_personnel_movement WHERE id = '$bajaG3'",
                ) {
                    listOf(it.getString(1), it.getString(2), it.getBoolean(3), it.getBoolean(4))
                }.single()
        assertEquals(listOf("RETIRADA", note, true, true), withdrawn)
        assertEquals("ACTIVO", c.fileStatus(g3))
        val confirmed =
            c
                .query("SELECT status, run_id::text, authorised_by::text FROM payroll_personnel_movement WHERE id = '$bajaG4'") {
                    listOf(it.getString(1), it.getString(2), it.getString(3))
                }.single()
        assertEquals(listOf("AUTORIZADA", run, c.userOf("released_by", caseG4, "payroll_held_case").toString()), confirmed)
        val ended =
            c
                .query("SELECT status, termination_date::text, termination_reason FROM payroll_employee WHERE id = '$g4'") {
                    listOf(it.getString(1), it.getString(2), it.getString(3))
                }.single()
        assertEquals(listOf("BAJA", "2026-11-26", "Documento Carta 4"), ended)
        assertEquals(1, auditEvents(c.tenant, "payroll_movement.withdraw").size)
        // TC-PRL-022-59: the seam's withdrawal of an Alta (the case of a hired person) retires the file too; here the Alta is authorised,
        // so it is refused; a registered one (recorded after the return) is withdrawn.
        assertThrows<ApiException> {
            tenantTx.execute(c.tenant) { personnelMovements.withdrawForCase(UUID.fromString(alta), note, UUID.randomUUID()) }
        }.also { assertEquals(PrlErrorCode.PRL_MOVEMENT_STATUS_INVALID, it.errorCode) }
        assertEquals("ACTIVO", c.fileStatus(altaFile))
        val other = Company()
        other.mixedRun(approve = false)
        other.verifyBanks()
        val pending = other.recordHire(other.hireBody()).andExpect(status().isCreated).read<String>("$.id")
        val pendingFile = other.query("SELECT id::text FROM payroll_employee WHERE status = 'ALTA_REGISTRADA'") { it.getString(1) }.single()
        tenantTx.execute(other.tenant) { personnelMovements.withdrawForCase(UUID.fromString(pending), note, UUID.randomUUID()) }
        assertEquals("RETIRADA", other.movementStatus(pending))
        assertEquals("ALTA_RETIRADA", other.fileStatus(pendingFile))
    }

    @Test
    fun `TC-PRL-126-13 the held cases act only after the approval, a RETIRAR_ALTA is never compared with the annex`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        val alta = c.recordHire(c.hireBody()).andExpect(status().isCreated).read<String>("$.id")
        val altaFile = c.query("SELECT id::text FROM payroll_employee WHERE status = 'ALTA_REGISTRADA'") { it.getString(1) }.single()
        c.sentAndReviewed(run)
        val frozen = c.query("SELECT fingerprint FROM payroll_run_annex WHERE run_id = '$run'") { it.getString(1) }.single()
        // Marking a case moves no movement (UC-PRL-075): the approval still finds the annex it froze.
        val case = c.mark(run, altaFile).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        c.caseAct(case, "answer", c.reviewer, """{"outcome":"RETIRAR_ALTA","note":"No se presentó"}""").andExpect(status().isOk)
        c.caseAct(case, "release", c.manager).andExpect(status().isOk)
        assertEquals("RETIRADA", c.movementStatus(alta))
        assertEquals("ALTA_RETIRADA", c.fileStatus(altaFile))
        // The release calls no annex check and adds no row: the frozen row is read back with the Alta in it.
        val read = c.hr.get("$runs/$run/personnel-annex").andExpect(status().isOk)
        assertEquals(frozen, read.read<String>("$.fingerprint"))
        assertEquals(1, read.read<List<Any>>("$.annex.records[?(@.movementId=='$alta')]").size)
        assertEquals(1, c.query("SELECT count(*) FROM payroll_run_annex WHERE run_id = '$run'") { it.getInt(1) }.single())
    }

    @Test
    fun `TC-PRL-022-57 an authorisation survives the run's return and its void`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        val g3 = c.staff(run).getValue("G-3").first
        val baja = c.recordBaja(g3, "2026-11-25", "Carta 7").andExpect(status().isCreated).read<String>("$.id")
        c.sentAndReviewed(run)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("AUTORIZADA", c.movementStatus(baja))
        c.act(run, "reject", c.manager, """{"reason":"Falta un descuento"}""").andExpect(status().isOk)
        assertEquals("BORRADOR", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals("AUTORIZADA", c.movementStatus(baja), "the return does not undo it")
        assertEquals("BAJA", c.fileStatus(g3))
        // The recorder can neither correct nor withdraw an authorised movement, the run in draft again or not.
        c.hr
            .post("$movementsPath/$baja/withdraw", """{"reason":"Se retira la baja"}""", mapOf("If-Match" to "\"2\""))
            .expectError(409, "PRL_MOVEMENT_STATUS_INVALID")
        // A second approval authorises nothing more: the movement keeps its first authorisation.
        val first = c.query("SELECT authorised_at::text FROM payroll_personnel_movement WHERE id = '$baja'") { it.getString(1) }.single()
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals(
            first,
            c.query("SELECT authorised_at::text FROM payroll_personnel_movement WHERE id = '$baja'") { it.getString(1) }.single(),
        )
        // The void of an approved run leaves it too.
        val d = Company()
        val voidRun = d.mixedRun(approve = false)
        d.verifyBanks()
        val g2 = d.staff(voidRun).getValue("G-2").first
        val alta = d.recordHire(d.hireBody()).andExpect(status().isCreated).read<String>("$.id")
        val bajaD = d.recordBaja(g2, "2026-11-25", "Carta 2").andExpect(status().isCreated).read<String>("$.id")
        d.sentAndReviewed(voidRun)
        d.act(voidRun, "approve", d.approver).andExpect(status().isOk)
        d.act(voidRun, "void", d.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertEquals("ANULADA", d.hr.get("$runs/$voidRun").read<String>("$.status"))
        assertEquals("AUTORIZADA", d.movementStatus(alta))
        assertEquals("AUTORIZADA", d.movementStatus(bajaD))
        assertEquals("BAJA", d.fileStatus(g2))
    }

    @Test
    fun `TC-PRL-022-58 only a run that stands authorises, TC-PRL-101-09 a Baja before the latest salary, TC-PRL-101-10 overtaken`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        val g3 = c.staff(run).getValue("G-3").first
        val raise = { from: String ->
            c.owner(
                "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason) VALUES " +
                    "('${UUID.randomUUID()}', '${c.tenant}', '$g3', '$from', 450000, 'CAMBIO', 'Ajuste')",
            )
        }
        raise("2026-11-20")
        c
            .recordBaja(g3, "2026-11-18", "Carta 7")
            .expectError(422, "PRL_MOVEMENT_DATE_INVALID")
            .andExpect(jsonPath("$.params.min").value("2026-11-20"))
        val baja = c.recordBaja(g3, "2026-11-20", "Carta 7").andExpect(status().isCreated).read<String>("$.id")
        // A salary that starts after the Baja's date while it waits: the approval refuses, and nothing changes.
        raise("2026-11-22")
        c.sentAndReviewed(run)
        c
            .act(run, "approve", c.approver)
            .expectError(422, "PRL_MOVEMENT_DATE_INVALID")
            .andExpect(jsonPath("$.params.min").value("2026-11-22"))
        assertEquals("VALIDADA", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals("REGISTRADA", c.movementStatus(baja))
        assertEquals("ACTIVO", c.fileStatus(g3))
        // The run that has not been approved authorises nothing, whoever asks (the database checks the round, not that the run stands).
        assertThrows<ApiException> {
            tenantTx.execute(
                c.tenant,
            ) { personnelMovements.authoriseForCase(UUID.fromString(baja), UUID.fromString(run), UUID.randomUUID(), false) }
        }.also { assertEquals(PrlErrorCode.PRL_RUN_STATUS_INVALID, it.errorCode) }
        assertEquals("REGISTRADA", c.movementStatus(baja))
    }

    @Test
    fun `TC-PRL-100-17 a transfer hire's bank details are verified by another user before the submission, the approval authorises it`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        c.verifyOnSubmit = false
        val account = "00" + (cuis++).toString().takeLast(8)
        val alta = c.recordHire(c.hireBody(bank = account)).andExpect(status().isCreated).read<String>("$.id")
        // The hire is registered after the preparation: the recomputation puts it into the run (BR-PRL-071), and a transfer recipient's
        // details must be verified before the submission (BR-PRL-051): refused until a holder of `employee.verify` who did not set them
        // verifies them through the employee's own endpoint (BR-SUP-023); the stopgap check (UC-PRL-021 E7) deadlocks nothing.
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).expectError(422, "PRL_BANK_NOT_VERIFIED")
        c.verifyBanks()
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("AUTORIZADA", c.movementStatus(alta))
        val verified =
            c
                .query("SELECT bank_verified FROM employee WHERE bank_account_number = '$account'") { it.getBoolean(1) }
                .single()
        assertTrue(verified)
        val event = auditEvents(c.tenant, "payroll_movement.authorise").single()
        assertTrue(JsonPath.read<Boolean>(checkNotNull(event.after), "$.bankVerified"))
        assertFalse(checkNotNull(event.after).contains(account), "no whole account number in the audit")
    }

    @Test
    fun `TC-PRL-022-60 the right to verify travels with the seam call, a held hire's confirmation verifies only when it is carried`() {
        for (mayVerify in listOf(false, true)) {
            val c = Company()
            c.file("G-1")
            val period = c.open("Q2", "2026-11")
            val account = "00" + (cuis++).toString().takeLast(8)
            val alta =
                c
                    .recordHire(
                        c.hireBody(hire = "2026-11-17", bank = account, scheme = "TURNOS"),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            val altaFile = c.query("SELECT id::text FROM payroll_employee WHERE status = 'ALTA_REGISTRADA'") { it.getString(1) }.single()
            val code = c.query("SELECT employee_code FROM payroll_employee WHERE id = '$altaFile'") { it.getString(1) }.single()
            c.hr
                .post(
                    "/api/v1/payroll/employees/$altaFile/post-assignments",
                    """{"contractLineId":"${c.posts[0]}","validFrom":"2026-11-17"}""",
                    mapOf("If-Match" to "\"${c.hr.get("/api/v1/payroll/employees/$altaFile").read<Int>("$.version")}\""),
                ).andExpect(status().isCreated)
            c.import(period, row("G-1", "2026-11-17", hours = 14_000), row(code, "2026-11-18", hours = 8_000)).andExpect(status().isCreated)
            c.validate(period).andExpect(status().isOk)
            val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
            c.verifyBanks()
            c.sentAndReviewed(run)
            // The hire's file is held: the approval leaves its movement registered, for the case's release to confirm.
            c.mark(run, altaFile).andExpect(status().isCreated)
            c.act(run, "approve", c.approver).andExpect(status().isOk)
            assertEquals("REGISTRADA", c.movementStatus(alta))
            // The test's own bank verification of the whole company reached the hire: a change of the account clears it, so that the
            // confirmation is what may verify the new one.
            val changed = "99" + account.takeLast(8)
            c.owner(
                "UPDATE employee SET bank_account_number = '$changed', bank_verified = false, bank_verified_by = NULL, " +
                    "bank_verified_at = NULL, version = version + 1 WHERE bank_account_number = '$account'",
            )
            val actor = c.userOf("approved_by", run)
            tenantTx.execute(c.tenant) {
                personnelMovements.authoriseForCase(UUID.fromString(alta), UUID.fromString(run), actor, mayVerify)
            }
            assertEquals("AUTORIZADA", c.movementStatus(alta))
            val verified =
                c
                    .query(
                        "SELECT bank_verified FROM employee WHERE bank_account_number = '$changed'",
                    ) { it.getBoolean(1) }
                    .single()
            assertEquals(mayVerify, verified)
            val event = auditEvents(c.tenant, "payroll_movement.authorise").single()
            assertTrue(JsonPath.read<Boolean>(checkNotNull(event.after), "$.bankVerified") == mayVerify)
        }
    }

    @Test
    fun `TC-PRL-008-05 a guard's post and TC-PRL-011-05 attendance are taken for a registered hire, not for a withdrawn one`() {
        val c = Company()
        val period = c.open("Q2", "2026-11")
        val alta = c.recordHire(c.hireBody(hire = "2026-11-17", scheme = "TURNOS")).andExpect(status().isCreated).read<String>("$.id")
        val file = c.query("SELECT id::text FROM payroll_employee WHERE status = 'ALTA_REGISTRADA'") { it.getString(1) }.single()
        val code = c.query("SELECT employee_code FROM payroll_employee WHERE id = '$file'") { it.getString(1) }.single()
        val post = { from: String ->
            c.hr.post(
                "/api/v1/payroll/employees/$file/post-assignments",
                """{"contractLineId":"${c.posts[0]}","validFrom":"$from"}""",
                mapOf("If-Match" to "\"${c.hr.get("/api/v1/payroll/employees/$file").read<Int>("$.version")}\""),
            )
        }
        post("2026-11-17").andExpect(status().isCreated)
        c.import(period, row(code, "2026-11-18")).andExpect(status().isCreated)
        // A file that is not a hire's is as before: the withdrawn Alta's takes neither.
        val version = c.hr.get("$movementsPath/$alta").read<Int>("$.version")
        c.hr
            .post(
                "$movementsPath/$alta/withdraw",
                """{"reason":"Registrada por error"}""",
                mapOf("If-Match" to "\"$version\""),
            ).andExpect(status().isOk)
        assertEquals("ALTA_RETIRADA", c.fileStatus(file))
        assertEquals(
            "2026-11-17",
            c.query("SELECT valid_to::text FROM payroll_post_assignment WHERE payroll_employee_id = '$file'") { it.getString(1) }.single(),
            "the withdrawn hire's open post ends on its first day",
        )
        post("2026-11-18").expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE")
        assertEquals("UNKNOWN_EMPLOYEE", c.import(period, row(code, "2026-11-19")).read<String>("$.params.rows[0].issue"))
    }

    @Test
    fun `TC-PRL-022-61 a movement's recorder is a maker of the run and cannot approve it, a withdrawn movement's recorder is none`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        val staff = c.staff(run)
        val recorder = c.proposer()
        val withdrawer = c.proposer()
        c.recordBaja(staff.getValue("G-3").first, "2026-11-25", "Carta 61", by = recorder).andExpect(status().isCreated)
        val withdrawn =
            c
                .recordBaja(
                    staff.getValue("G-2").first,
                    "2026-11-24",
                    "Carta 62",
                    by = withdrawer,
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        withdrawer
            .post("$movementsPath/$withdrawn/withdraw", """{"reason":"Fecha equivocada"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        c.sentAndReviewed(run)
        // The submission noted the recorder of the movement that takes effect as the run's maker, from the movements; not the withdrawn one's.
        val makers = c.query("SELECT source FROM payroll_run_maker WHERE run_id = '$run' ORDER BY source") { it.getString(1) }
        // V338 HR-2: the preparer also declared the control (a maker of source DECLARATION).
        // The operator's check adds CARD and OPERATOR_REPORT.
        assertEquals(listOf("CARD", "DECLARATION", "MOVEMENT", "OPERATOR_REPORT", "PREPARER"), makers)
        val maker = c.query("SELECT user_id::text FROM payroll_run_maker WHERE run_id = '$run' AND source = 'MOVEMENT'") { it.getString(1) }
        val recordedBy =
            c.query(
                "SELECT recorded_by::text FROM payroll_personnel_movement WHERE reference = 'Carta 61'",
            ) { it.getString(1) }
        assertEquals(recordedBy.single(), maker.single())
        // The round's engine bars him from the approval, as it bars any maker from a step (TC-PRL-048-08); the run stays reviewed.
        c
            .act(run, "approve", recorder)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("EDITOR"))
        assertEquals("VALIDADA", c.hr.get("$runs/$run").read<String>("$.status"))
        // The recorder of the withdrawn movement is no maker: he approves; the Baja of the first is authorised by his approval.
        c.act(run, "approve", withdrawer).andExpect(status().isOk)
        assertEquals(
            "AUTORIZADA",
            c
                .query("SELECT status FROM payroll_personnel_movement WHERE reference = 'Carta 61'") {
                    it.getString(1)
                }.single(),
        )
        // Once approved, the recorder cannot return it either (the maker's own code, BR-PRL-053).
        c
            .act(run, "reject", recorder, """{"reason":"Quiero devolverla"}""")
            .expectError(422, "PRL_MAKER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.source").value("MOVEMENT"))
    }

    @Test
    fun `TC-PRL-022-62 the recorder of a held person's Baja cannot release the case that authorises it, another approver can`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        val staff = c.staff(run)
        val g4 = staff.getValue("G-4").first
        val recorder = c.proposer()
        val baja = c.recordBaja(g4, "2026-11-26", "Carta 63", by = recorder).andExpect(status().isCreated).read<String>("$.id")
        c.sentAndReviewed(run)
        val case = c.mark(run, g4).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("REGISTRADA", c.movementStatus(baja))
        c.caseAct(case, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        // The recorder holds the permission and is no step of the case's round by his own hand, yet the run's makers are barred from releasing.
        c
            .caseAct(case, "release", recorder)
            .expectError(422, "PRL_MAKER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("RELEASER"))
            .andExpect(jsonPath("$.params.source").value("MOVEMENT"))
        assertEquals("REGISTRADA", c.movementStatus(baja))
        assertEquals("ACTIVO", c.fileStatus(g4))
        c.caseAct(case, "release", c.manager).andExpect(status().isOk)
        assertEquals("AUTORIZADA", c.movementStatus(baja))
        assertEquals("BAJA", c.fileStatus(g4))
    }

    @Autowired
    private lateinit var movementStore: com.bbacore.payroll.prl.hr.MovementStore

    @Test
    fun `TC-PRL-022-63 an authorisation of a movement read before its withdrawal is refused and rolled back, not overwritten`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        val g3 = c.staff(run).getValue("G-3").first
        val baja = c.recordBaja(g3, "2026-11-25", "Carta 64").andExpect(status().isCreated).read<String>("$.id")
        // The row as an authorisation would have read it, then the recorder withdraws it (the lock serialises the real paths; this is the
        // stale read the conditional update guards).
        val stale = tenantTx.execute(c.tenant) { checkNotNull(movementStore.find(UUID.fromString(baja), lock = false)) }
        c.hr
            .post("$movementsPath/$baja/withdraw", """{"reason":"Fecha equivocada"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        val refused =
            assertThrows<ApiException> {
                tenantTx.execute(c.tenant) {
                    movementStore.update(stale, mapOf("status" to "AUTORIZADA", "run_id" to UUID.fromString(run)), UUID.randomUUID())
                }
            }
        assertEquals(PrlErrorCode.PRL_MOVEMENT_STATUS_INVALID, refused.errorCode)
        assertEquals("RETIRADA", refused.params["status"])
        assertEquals("RETIRADA", c.movementStatus(baja))
    }

    @Test
    fun `TC-PRL-017-30 a registered Baja cuts a monthly salary, a withdrawn one changes nothing, the authorised one alike`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val withdraw = { id: String ->
            c.hr
                .post("$movementsPath/$id/withdraw", """{"reason":"Fecha equivocada"}""", mapOf("If-Match" to "\"1\""))
                .andExpect(status().isOk)
        }
        // A Baja registered and withdrawn before the run is prepared: the whole month (400 228; the bonus Q250.00).
        withdraw(c.recordBaja(file, "2026-11-12", "Carta 30").andExpect(status().isCreated).read("$.id"))
        val prepared = c.prepare(period, "MENSUAL").andExpect(status().isCreated)
        val run = prepared.read<String>("$.id")
        assertEquals(400_228, prepared.concepts("A-1")["SALARIO"])
        assertEquals(25_000, prepared.concepts("A-1")["BONIFICACION"])
        // The registered Baja of 12 November cuts the pay to 12 days: 400 228 x 12 / 30 = 160 091.2 -> 160 091; the bonus 25 000 x 12 / 30.
        val baja = c.recordBaja(file, "2026-11-12", "Carta 31").andExpect(status().isCreated).read<String>("$.id")
        val cut = c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(160_091, cut.concepts("A-1")["SALARIO"])
        assertEquals(10_000, cut.concepts("A-1")["BONIFICACION"])
        // The file is active and has no end until the run's approval authorises the Baja (V338:Q10, BR-PRL-019).
        assertEquals(
            listOf("ACTIVO", null),
            c
                .query("SELECT status, termination_date::text FROM payroll_employee WHERE id = '$file'") {
                    listOf(it.getString(1), it.getString(2))
                }.single(),
        )
        c.approve(run)
        assertEquals("AUTORIZADA", c.movementStatus(baja))
        assertEquals(
            listOf("BAJA", "2026-11-12"),
            c
                .query("SELECT status, termination_date::text FROM payroll_employee WHERE id = '$file'") {
                    listOf(it.getString(1), it.getString(2))
                }.single(),
        )
        assertEquals(160_091, c.hr.get("$runs/$run").concepts("A-1")["SALARIO"])
        // The run returned and computed again, now from the ended file and its authorised Baja: the same figure.
        c.act(run, "reject", c.manager, """{"reason":"Falta un descuento"}""").andExpect(status().isOk)
        val again = c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(160_091, again.concepts("A-1")["SALARIO"])
        assertEquals(10_000, again.concepts("A-1")["BONIFICACION"])
    }

    @Test
    fun `TC-PRL-017-31 a registered Baja stops a guard's validated attendance at its date`() {
        val c = Company()
        val period = c.guardPeriod()
        val file = c.staffFile("G-1")
        // Before: the days 16 to 30 (the full quincena), the absence of the 18th, 2 hours over the day of the 17th, the relief of the 20th.
        val whole = c.prepare(period).andExpect(status().isCreated)
        assertEquals(10_006, whole.concepts("G-1")["RELEVO_ORDINARIO"])
        val run = whole.read<String>("$.id")
        val baja = c.recordBaja(file, "2026-11-18", "Carta 32").andExpect(status().isCreated).read<String>("$.id")
        val cut = c.act(run, "recompute", c.hr).andExpect(status().isOk)
        val concepts = cut.concepts("G-1")
        // Three days (16, 17, 18): 400 228 x 3 / 30 = 40 022.8 -> 40 023, the bonus 2 500; the absence of the 18th and the overtime of the
        // 17th stay; the relief of the 20th is past the date and is not paid.
        assertEquals(40_023, concepts["SALARIO"])
        assertEquals(2_500, concepts["BONIFICACION"])
        assertEquals(-13_341, concepts["AUSENCIA"])
        assertEquals(5_003, concepts["HORAS_EXTRA"])
        assertEquals(null, concepts["RELEVO_ORDINARIO"])
        assertEquals("ACTIVO", c.fileStatus(file))
        // A Baja withdrawn changes nothing: the run is computed as the whole quincena again.
        c.hr
            .post("$movementsPath/$baja/withdraw", """{"reason":"Fecha equivocada"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        val back = c.act(run, "recompute", c.hr).andExpect(status().isOk).concepts("G-1")
        assertEquals(200_114, back["SALARIO"])
        assertEquals(10_006, back["RELEVO_ORDINARIO"])
    }

    // ---- HR-2 stage 2a: the "Control de personal" gate in the run's steps (UC-PRL-021 E9, UC-PRL-048 E6, UC-PRL-022 E13) -----------------

    private fun Company.runStatus(run: String): String =
        query("SELECT status FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()

    @Test
    fun `TC-PRL-021-11 a Baja recorded after the confirmation refuses the submission until confirmed again and recomputed`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(400_228, c.hr.get("$runs/$run").concepts("A-1")["SALARIO"])
        // The Baja is recorded after the preparation: the Baja declaration is stale, so the submission is refused.
        val baja = c.recordBaja(file, "2026-11-12", "Carta 70").andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).notConfirmed("DECLARATION_STALE", "BAJA")
        assertEquals("BORRADOR", c.runStatus(run))
        // HR declares and confirms again: the control passes, but the run was computed on the roster before the Baja.
        c.confirmRunControl(run)
        c.act(run, "submit", c.hr).notConfirmed("ROSTER_CHANGED")
        // The recomputation reads the Baja: the leaver is paid to the Baja's date (400 228 x 12 / 30).
        val cut = c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(160_091, cut.concepts("A-1")["SALARIO"])
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("AUTORIZADA", c.movementStatus(baja))
        assertEquals(160_091, c.hr.get("$runs/$run").concepts("A-1")["SALARIO"])
    }

    @Test
    fun `TC-PRL-021-12 a draft refuses the submission and a withdrawal turns the declaration stale`() {
        val c = Company()
        val first = c.file("A-1", admin = true)
        val second = c.file("A-2", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val baja = c.recordBaja(first, "2026-11-12", "Carta 71").andExpect(status().isCreated).read<String>("$.id")
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(160_091, c.hr.get("$runs/$run").concepts("A-1")["SALARIO"])
        // A draft saved after the confirmation takes no effect on the roster but blocks the control until it is discarded.
        val draft =
            c.hr
                .post("$movementsPath/terminations", """{"draft":true,"employeeId":"$second"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        c.act(run, "submit", c.hr).notConfirmed("HR_PENDING", "BAJA")
        c.hr.post("$movementsPath/$draft/withdraw", "{}", mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        // The Baja withdrawn: its declaration is stale, and the run still holds its cut.
        c.hr
            .post("$movementsPath/$baja/withdraw", """{"reason":"Fecha equivocada"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        c.act(run, "submit", c.hr).notConfirmed("DECLARATION_STALE", "BAJA")
        // Confirmed again and recomputed: the withdrawn Baja changes nothing, the whole month is paid.
        val whole = c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(400_228, whole.concepts("A-1")["SALARIO"])
        c.act(run, "submit", c.hr).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-021-13 an aguinaldo run reads no movement and is outside the gate`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.approveOrdinary(period)
        val run = c.benefit(period, "AGUINALDO").andExpect(status().isCreated).read<String>("$.id")
        // A registered movement of the fortnight changed after the benefit run was computed (written by the owner: the window shuts the
        // API once the ordinary run is past its draft): the benefit run is not refused, and its submission reads no control.
        c.suspend(file, "MOV-2026-900002", period = period, frequency = "MENSUAL", updatedAt = clock.instant().plusSeconds(60))
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        // It computed on no roster: a benefit run keeps no fingerprint.
        assertEquals(null, c.query("SELECT roster_fingerprint FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single())
    }

    @Test
    fun `TC-PRL-021-14 a Baja corrected out of the fortnight after the confirmation turns its declaration stale`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.open("MES", "2026-12")
        c.validate(period).andExpect(status().isOk)
        val baja = c.recordBaja(file, "2026-11-12", "Carta 73").andExpect(status().isCreated).read<String>("$.id")
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(160_091, c.hr.get("$runs/$run").concepts("A-1")["SALARIO"])
        // The Baja is corrected to a date of December: it no longer sits in the run's fortnight, which still holds the cut.
        c.hr
            .put(
                "$movementsPath/$baja",
                """{"terminationDate":"2026-12-10","reference":"Carta 73"}""",
                "\"1\"",
            ).andExpect(status().isOk)
        assertEquals(
            0,
            c.query("SELECT count(*) FROM payroll_personnel_movement WHERE period_id = '$period'") { it.getInt(1) }.single(),
            "the movement now sits in another period",
        )
        c.act(run, "submit", c.hr).notConfirmed("DECLARATION_STALE", "BAJA")
        // Confirmed again the control passes, the run (which holds the cut) does not.
        c.confirmRunControl(run)
        c.act(run, "submit", c.hr).notConfirmed("ROSTER_CHANGED")
        val whole = c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(400_228, whole.concepts("A-1")["SALARIO"])
        c.act(run, "submit", c.hr).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-021-15 an Alta corrected to another frequency turns the declaration of the fortnight it left stale`() {
        val c = Company()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        c.verifyOnSubmit = false // the hire is paid by cheque and has no bank details to verify
        c.open("MES", "2026-11")
        val body = c.hireBody()
        val alta = c.recordHire(body).andExpect(status().isCreated).read<String>("$.id")
        // Recorded after the preparation: the first refusal; the recomputation (on a confirmed control) puts the hire in the run.
        c.act(run, "submit", c.hr).notConfirmed("DECLARATION_STALE", "ALTA")
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        // The hire is corrected to the monthly frequency: it leaves the fortnightly run, which holds its line.
        c.hr
            .put("$movementsPath/$alta", body.dropLast(1) + ""","frequency":"MENSUAL"}""", "\"1\"")
            .andExpect(status().isOk)
        c.act(run, "submit", c.hr).notConfirmed("DECLARATION_STALE", "ALTA")
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-021-17 a salary changed after the confirmation changes the roster, and the run is refused until it is recomputed`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        // A raise taking effect inside the period, written after the confirmation (the salary in force is part of the roster).
        c.owner(
            "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason) " +
                "SELECT '${UUID.randomUUID()}', tenant_id, payroll_employee_id, DATE '2026-11-16', monthly_salary + 100000, 'CAMBIO', " +
                "'Aumento' FROM payroll_salary WHERE payroll_employee_id = '$file' AND kind = 'INGRESO'",
        )
        c.act(run, "submit", c.hr).notConfirmed("ROSTER_CHANGED")
        // Declared and confirmed again, the control passes; the run, computed on the old roster, still does not.
        c.confirmRunControl(run)
        c.act(run, "submit", c.hr).notConfirmed("ROSTER_CHANGED")
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-021-18 a pending file change of the staff refuses the submission until it is decided`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        val request =
            FileChangeFixtures
                .propose(c.hr, file, "phone" to FileChangeFixtures.text("5555-0001"))
                .andExpect(status().isCreated)
        val id = request.read<String>("$.id")
        c.act(run, "submit", c.hr).notConfirmed("HR_PENDING")
        c.decider
            .post("/api/v1/payroll/file-changes/$id/approve", null, mapOf("If-Match" to "\"${request.read<Int>("$.version")}\""))
            .andExpect(status().isOk)
        // Decided, the request changed the file: the control is confirmed again and the run recomputed.
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-020-04 a recomputation waits for a movement write holding the period, so the two are ordered`() {
        val c = Company()
        c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        val pool =
            java.util.concurrent.Executors
                .newSingleThreadExecutor()
        try {
            // A movement write holds the period `FOR SHARE` from its window check to its commit (`MovementWindow`): the owner role holds it
            // the same way, and the recomputation (the period `FOR NO KEY UPDATE`) answers only after the holder commits.
            val answer =
                TestTenants.asOwner(c.tenant) { connection ->
                    connection.createStatement().use { it.execute("SELECT id FROM payroll_period WHERE id = '$period' FOR SHARE") }
                    val recompute =
                        pool.submit<Int> {
                            c
                                .act(run, "recompute", c.hr)
                                .andReturn()
                                .response.status
                        }
                    Thread.sleep(1_500)
                    assertFalse(recompute.isDone, "the recomputation waits for the movement write's period lock")
                    recompute
                }
            assertEquals(200, answer.get(30, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `TC-PRL-022-64 a roster changed after the submission refuses the review and the approval, a return and a recomputation clear it`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val baja = c.recordBaja(file, "2026-11-12", "Carta 72").andExpect(status().isCreated).read<String>("$.id")
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        // The API shuts movements once the run leaves its draft, so the change (a correction: the movement's revision moves) is written by
        // the owner role, the guard off for that one statement (each owner call is its own transaction, so no deferred check is pending
        // when the guard is switched back on). The gate is the review's and the approval's own defence.
        val guard = "ALTER TABLE payroll_personnel_movement %s TRIGGER payroll_personnel_movement_guard_tg"
        c.owner(guard.format("DISABLE"))
        try {
            c.owner("UPDATE payroll_personnel_movement SET revision = revision + 1, version = version + 1 WHERE id = '$baja'")
        } finally {
            c.owner(guard.format("ENABLE"))
        }
        c.act(run, "review", c.reviewer).notConfirmed("DECLARATION_STALE", "BAJA")
        assertEquals("EN_REVISION", c.runStatus(run))
        c.act(run, "reject", c.reviewer, """{"reason":"Un movimiento cambió"}""").andExpect(status().isOk)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        // The same change after the review: the approval refuses it, before it authorises anything.
        c.owner(guard.format("DISABLE"))
        try {
            c.owner("UPDATE payroll_personnel_movement SET revision = revision + 1, version = version + 1 WHERE id = '$baja'")
        } finally {
            c.owner(guard.format("ENABLE"))
        }
        c.act(run, "approve", c.approver).notConfirmed("DECLARATION_STALE", "BAJA")
        assertEquals("VALIDADA", c.runStatus(run))
        assertEquals("REGISTRADA", c.movementStatus(baja))
        // Returned, confirmed again, recomputed and sent again: the approval passes, and its own authorisation never trips the gate.
        c.act(run, "reject", c.manager, """{"reason":"Un movimiento cambió"}""").andExpect(status().isOk)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("AUTORIZADA", c.movementStatus(baja))
        assertEquals(160_091, c.hr.get("$runs/$run").concepts("A-1")["SALARIO"])
    }

    // ---- HR-2 stage 2a: the gate's reasons at each of the five steps (BR-PRL-076) ---------------------------------------------------------

    /** A raise taking effect inside the period, written by the owner: the salary in force is part of the roster. */
    private fun Company.raise(
        file: String,
        from: String = "2026-11-16",
    ) = owner(
        "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason) " +
            "SELECT '${UUID.randomUUID()}', tenant_id, payroll_employee_id, DATE '$from', monthly_salary + 100000, 'CAMBIO', " +
            "'Aumento' FROM payroll_salary WHERE payroll_employee_id = '$file' AND kind = 'INGRESO' ORDER BY valid_from LIMIT 1",
    )

    /** A registered movement corrected after the declaration, written by the owner (the API shuts movements once a run leaves its draft). */
    private fun Company.bumpMovement(id: String) {
        val guard = "ALTER TABLE payroll_personnel_movement %s TRIGGER payroll_personnel_movement_guard_tg"
        owner(guard.format("DISABLE"))
        try {
            owner("UPDATE payroll_personnel_movement SET revision = revision + 1, version = version + 1 WHERE id = '$id'")
        } finally {
            owner(guard.format("ENABLE"))
        }
    }

    /**
     * The three reasons that can stand at [step] once the control was confirmed, each in its turn, cumulatively and in the gate's order of
     * precedence reversed: a raise (`ROSTER_CHANGED`), a pending file change (`HR_PENDING`), a registered movement corrected
     * (`DECLARATION_STALE`). `DECLARATION_MISSING` and `NOT_CONFIRMED` only stand before a confirmation: TC-PRL-017-34.
     */
    private fun gateAt(step: String) {
        val c = Company()
        c.confirmControl = false
        val file = c.file("A-1", admin = true)
        val other = c.file("A-2", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val baja = c.recordBaja(other, "2026-11-20", "Carta 90").andExpect(status().isCreated).read<String>("$.id")
        ControlFixtures.confirm(c.hr, period, "MENSUAL")
        var run = ""
        if (step != "create") run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        if (step == "review" || step == "approve") {
            c.verifyBanks()
            c.act(run, "submit", c.hr).andExpect(status().isOk)
        }
        if (step == "approve") c.act(run, "review", c.reviewer).andExpect(status().isOk)

        fun attempt(): ResultActions =
            when (step) {
                "create" -> c.prepare(period, "MENSUAL")
                "recompute" -> c.act(run, "recompute", c.hr)
                "submit" -> c.act(run, "submit", c.hr)
                "review" -> c.act(run, "review", c.reviewer)
                else -> c.act(run, "approve", c.approver)
            }
        c.raise(file)
        attempt().notConfirmed("ROSTER_CHANGED")
        FileChangeFixtures.propose(c.hr, file, "phone" to FileChangeFixtures.text("5555-0001")).andExpect(status().isCreated)
        attempt().notConfirmed("HR_PENDING")
        c.bumpMovement(baja)
        attempt().notConfirmed("DECLARATION_STALE", "BAJA")
        // Every refusal wrote nothing: no run at the preparation, the run where it was at the others.
        val expected = mapOf("recompute" to "BORRADOR", "submit" to "BORRADOR", "review" to "EN_REVISION", "approve" to "VALIDADA")
        if (step == "create") {
            assertEquals(0, c.query("SELECT count(*) FROM payroll_run") { it.getInt(1) }.single())
        } else {
            assertEquals(expected.getValue(step), c.runStatus(run))
        }
    }

    @Test
    fun `TC-PRL-017-34 the gate at the preparation, each reason`() {
        val c = Company()
        c.confirmControl = false
        c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.prepare(period, "MENSUAL").notConfirmed("DECLARATION_MISSING", "ALTA", "BAJA", "SUSPENSION")
        // Declared and not confirmed.
        ControlFixtures.declare(c.hr, period, "MENSUAL")
        c.prepare(period, "MENSUAL").notConfirmed("NOT_CONFIRMED")
        ControlFixtures.confirm(c.hr, period, "MENSUAL")
        assertEquals(0, c.query("SELECT count(*) FROM payroll_run") { it.getInt(1) }.single())
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        // The run holds the fingerprint of the roster it was computed on: the control's.
        val roster = c.hr.get("$periods/$period/personnel-control", "frequency" to "MENSUAL").read<String>("$.rosterFingerprint")
        assertEquals(roster, c.query("SELECT roster_fingerprint FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single())
        // The other four reasons stand at the preparation too.
        gateAt("create")
    }

    @Test
    fun `TC-PRL-020-05 the gate at the recomputation, each reason`() = gateAt("recompute")

    @Test
    fun `TC-PRL-021-19 the gate at the submission, each reason`() = gateAt("submit")

    @Test
    fun `TC-PRL-048-09 the gate at the review, each reason`() = gateAt("review")

    @Test
    fun `TC-PRL-022-66 the gate at the approval, each reason`() = gateAt("approve")

    // ---- HR-2 stage 2a: the run's staff are the roster's, and the absence adjustment of BR-PRL-073 (UC-PRL-017) ---------------------

    private fun ResultActions.quantity(
        code: String,
        concept: String,
    ): Long? =
        JsonPath
            .read<List<Number?>>(
                andReturn().response.contentAsString,
                "$.employees[?(@.employeeCode == '$code')].lines[?(@.concept == '$concept')].quantity",
            ).firstOrNull()
            ?.toLong()

    @Test
    fun `TC-PRL-017-35 the roster is the staff, a file it leaves out has no lines`() {
        val c = Company()
        c.confirmControl = false
        val paid = c.file("A-1", admin = true, frequency = "QUINCENAL")
        val suspended = c.file("A-2", admin = true, frequency = "QUINCENAL")
        c.file("A-3", admin = true, frequency = "QUINCENAL", hire = "2026-12-15")
        val back = c.file("A-4", admin = true, frequency = "QUINCENAL")
        val before = c.file("A-5", admin = true, frequency = "QUINCENAL")
        val period = c.open("Q2", "2026-11")
        c.validate(period).andExpect(status().isOk)
        // A suspension in force on the 30th keeps the file, paid to the day before it begins (V338:Q7-SUSP); one that began before the period
        // leaves no day to pay, outside the fortnight; one that ended on the 20th does not matter here (and its adjustment is 0).
        c.suspend(suspended, "MOV-2026-900101", period, from = "2026-11-25", to = "2026-12-05")
        c.suspend(back, "MOV-2026-900102", period, from = "2026-11-18", to = "2026-11-20")
        c.suspend(before, "MOV-2026-900103", period, from = "2026-11-10", to = "2026-12-05")
        ControlFixtures.confirm(c.hr, period, "QUINCENAL")
        val created = c.prepare(period).andExpect(status().isCreated)
        val codes = created.read<List<String>>("$.employees[*].employeeCode").sorted()
        assertEquals(listOf("A-1", "A-2", "A-4"), codes)
        assertEquals(200_114, created.concepts("A-1")["SALARIO"])
        assertEquals(200_114, created.concepts("A-4")["SALARIO"])
        // The 16th to the 24th, 9 days: 400 228 x 9 / 30 = 120 068.4, 120 068; the file is not terminated, only paid to the day before.
        assertEquals(120_068, created.concepts("A-2")["SALARIO"])
        assertEquals(
            listOf<String?>(null),
            c.query("SELECT termination_date::text FROM payroll_employee WHERE id = '$suspended'") { it.getString(1) },
        )
        assertEquals(paid, c.staffFile("A-1"))
    }

    @Test
    fun `TC-PRL-017-36 the adjustment of a suspension is prorated to the days inside the period`() {
        val c = Company()
        val first = c.file("A-1", admin = true, frequency = "QUINCENAL")
        c.file("A-2", admin = true, frequency = "QUINCENAL")
        val period = c.open("Q2", "2026-11")
        c.validate(period).andExpect(status().isOk)
        // 2026-11-10 to 2026-11-24 (15 days, 9 of them inside the 16th to the 30th): 300 000 x 9 / 15 = 180 000.
        c.suspend(first, "MOV-2026-900111", period, from = "2026-11-10", to = "2026-11-24", adjustment = 300_000)
        val run = c.prepare(period).andExpect(status().isCreated)
        val one = run.concepts("A-1")
        assertEquals(200_114, one["SALARIO"])
        assertEquals(-180_000, one["AUSENCIA"])
        assertEquals(0L, run.quantity("A-1", "AUSENCIA"))
        // The IGSS base follows the absence: less than the file with none.
        assertTrue(one.getValue("IGSS_LABORAL") < run.concepts("A-2").getValue("IGSS_LABORAL"))
        assertEquals(null, run.concepts("A-2")["AUSENCIA"])
    }

    @Test
    fun `TC-PRL-017-42 a Baja and a suspension in one fortnight never cut the same day twice`() {
        val c = Company()
        val codes = listOf("D-1", "D-2", "D-3", "D-4").associateWith { c.file(it, admin = true, frequency = "QUINCENAL") }
        val period = c.open("Q2", "2026-11")
        c.validate(period).andExpect(status().isOk)
        // The run is prepared first: the suspensions below were authorised by an earlier approval, which a draft stands for here.
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        // D-1: leaves on the 20th (5 days paid, 400 228 x 5 / 30 = 66 704.67 -> 66 705); an authorised suspension of the 10th to the 25th (16 days) with
        // 160 000 ends after the Baja: only its days up to the 20th (16th to 20th: 5) are cut, 160 000 x 5 / 16 = 50 000, not the 10 days of
        // the period (100 000, more than the pay).
        c.authorised(
            c.suspend(codes.getValue("D-1"), "MOV-2026-900301", period, from = "2026-11-10", to = "2026-11-25", adjustment = 160_000),
            run,
        )
        c.recordBaja(codes.getValue("D-1"), "2026-11-20", "Carta 81").andExpect(status().isCreated)
        // D-2: leaves on the 18th (3 days paid, 40 022.8 -> 40 023); a suspension that starts on the 22nd, after the Baja, cuts nothing.
        c.authorised(
            c.suspend(codes.getValue("D-2"), "MOV-2026-900302", period, from = "2026-11-22", to = "2026-11-27", adjustment = 60_000),
            run,
        )
        c.recordBaja(codes.getValue("D-2"), "2026-11-18", "Carta 82").andExpect(status().isCreated)
        // D-3: leaves on the 18th; a suspension of the 16th to the 17th with an adjustment above the pay is capped at the pay of the 3 days.
        c.authorised(
            c.suspend(codes.getValue("D-3"), "MOV-2026-900303", period, from = "2026-11-16", to = "2026-11-17", adjustment = 400_228),
            run,
        )
        c.recordBaja(codes.getValue("D-3"), "2026-11-18", "Carta 83").andExpect(status().isCreated)
        // D-4: leaves on the 20th while a suspension runs to the cut-off: in force on the 30th, the file is outside the fortnight (BR-PRL-075).
        c.authorised(
            c.suspend(codes.getValue("D-4"), "MOV-2026-900304", period, from = "2026-11-10", to = "2026-11-30", adjustment = 210_000),
            run,
        )
        c.recordBaja(codes.getValue("D-4"), "2026-11-20", "Carta 84").andExpect(status().isCreated)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        val lines = c.hr.get("$runs/$run")
        assertEquals(66_705, lines.concepts("D-1")["SALARIO"])
        assertEquals(-50_000, lines.concepts("D-1")["AUSENCIA"])
        assertEquals(40_023, lines.concepts("D-2")["SALARIO"])
        assertEquals(null, lines.concepts("D-2")["AUSENCIA"])
        assertEquals(40_023, lines.concepts("D-3")["SALARIO"])
        assertEquals(-40_023, lines.concepts("D-3")["AUSENCIA"])
        assertEquals(emptyMap<String, Long>(), lines.concepts("D-4"))
    }

    @Test
    fun `TC-PRL-017-43 a leaver suspended on the cut-off is paid to the day before it begins and no later run takes him`() {
        val c = Company()
        val codes = listOf("E-1", "E-2", "E-3", "E-4").associateWith { c.file(it, admin = true, frequency = "MENSUAL") }
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")

        fun leaver(
            code: String,
            number: String,
            from: String,
            adjustment: Long,
        ) {
            c.authorised(
                c.suspend(codes.getValue(code), number, period, "MENSUAL", from = from, to = "2026-11-30", adjustment = adjustment),
                run,
            )
            c.recordBaja(codes.getValue(code), "2026-11-20", "Carta $code").andExpect(status().isCreated)
        }
        // November, a monthly file, 400 228, leaving on the 20th. E-1: suspended from the 10th with a typed 300 000: paid the 1st to the 9th,
        // 400 228 x 9 / 30 = 120 068.4 -> 120 068, and nothing deducted (the suspension's days are not paid days). E-2: suspended from the 25th,
        // after the Baja: paid to the 20th, 400 228 x 20 / 30 = 266 818.67 -> 266 819, nothing deducted. E-3 and E-4: the suspension began
        // before the period, or on its first day: no day to pay, outside the fortnight (SUSPENSION_VIGENTE).
        leaver("E-1", "MOV-2026-900401", "2026-11-10", 300_000)
        leaver("E-2", "MOV-2026-900402", "2026-11-25", 100_000)
        leaver("E-3", "MOV-2026-900403", "2026-10-25", 100_000)
        leaver("E-4", "MOV-2026-900404", "2026-11-01", 100_000)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        val lines = c.hr.get("$runs/$run")
        assertEquals(120_068, lines.concepts("E-1")["SALARIO"])
        assertEquals(null, lines.concepts("E-1")["AUSENCIA"])
        assertEquals(266_819, lines.concepts("E-2")["SALARIO"])
        assertEquals(null, lines.concepts("E-2")["AUSENCIA"])
        assertEquals(emptyMap<String, Long>(), lines.concepts("E-3"))
        assertEquals(emptyMap<String, Long>(), lines.concepts("E-4"))
        // Approved, the Baja writes the file's termination date: the next month's roster has none of the four, so its run has no staff.
        c.approved(run)
        val december = c.open("MES", "2026-12")
        c.validate(december).andExpect(status().isOk)
        c.prepare(december, "MENSUAL").expectError(422, "PRL_RUN_EMPTY")
    }

    @Test
    fun `TC-PRL-017-44 a guard who leaves suspended is paid to the day before the suspension, and no later run takes him`() {
        val c = Company()
        val codes = listOf("G-1", "G-2", "G-3", "G-4").associateWith { c.file(it) }
        val period = c.open("Q2", "2026-11")
        // Each guard is absent on the 18th, the 24th and the 28th (the validated attendance the pay is read from).
        c
            .import(
                period,
                *codes.keys
                    .flatMap { code ->
                        listOf("18", "24", "28").map { row(code, "2026-11-$it", status = "AUSENCIA", hours = 0) }
                    }.toTypedArray(),
            ).andExpect(status().isCreated)
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")

        fun leaver(
            code: String,
            number: String,
            from: String,
            baja: String,
            to: String = "2026-11-30",
        ) {
            val suspension = c.suspend(codes.getValue(code), number, period, from = from, to = to, adjustment = 0)
            c.authorised(suspension, run)
            c.recordBaja(codes.getValue(code), baja, "Carta $code").andExpect(status().isCreated)
        }
        // November Q2 (16th to 30th), monthly salary 400 228 cents, so 400 228 / 30 = 13 340.93 a day, one rounding per amount (half up).
        // G-1: Baja on the 27th, suspension from the 22nd to the 30th, in force on the cut-off: the pay end is the 21st, 6 paid days (16th to
        // 21st): SALARIO 400 228 x 6 / 30 = 80 045.6 -> 80 046. His three absences are the 18th, the 24th and the 28th; the 24th and the 28th
        // are past the pay end (and inside the suspension), so only the 18th counts: 1 day, 400 228 x 1 / 30 -> 13 341.
        // G-2: the same Baja, a suspension from the 29th (after it): the pay end is the 27th, 12 paid days: 400 228 x 12 / 30 = 160 091.2 ->
        // 160 091; the 18th and the 24th count, the 28th is past the Baja: 2 days, 400 228 x 2 / 30 = 26 681.87 -> 26 682.
        // G-3: leaves on the 20th, suspended from the 10th: no day of the fortnight left to pay, outside it.
        // G-4: the same Baja, the suspension of the 22nd to the 25th is over by the cut-off, so not in force on it: the pay end is the Baja, the
        // 27th, 12 paid days = 160 091; the 18th counts (1 day), the 24th is dropped (inside the suspension), the 28th is past the Baja, and the
        // 4 suspended days (22nd to 25th) are not paid: 5 absence days, 400 228 x 5 / 30 = 66 704.67 -> 66 705.
        leaver("G-1", "MOV-2026-900601", "2026-11-22", "2026-11-27")
        leaver("G-2", "MOV-2026-900602", "2026-11-29", "2026-11-27")
        leaver("G-3", "MOV-2026-900603", "2026-11-10", "2026-11-20")
        leaver("G-4", "MOV-2026-900604", "2026-11-22", "2026-11-27", to = "2026-11-25")
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        val lines = c.hr.get("$runs/$run")
        assertEquals(80_046, lines.concepts("G-1")["SALARIO"])
        assertEquals(-13_341, lines.concepts("G-1")["AUSENCIA"])
        assertEquals(160_091, lines.concepts("G-2")["SALARIO"])
        assertEquals(-26_682, lines.concepts("G-2")["AUSENCIA"])
        assertEquals(emptyMap<String, Long>(), lines.concepts("G-3"))
        assertEquals(160_091, lines.concepts("G-4")["SALARIO"])
        assertEquals(-66_705, lines.concepts("G-4")["AUSENCIA"])
        // Approved, each Baja writes the file's termination date: the next fortnight's roster has none of the four.
        c.approved(run)
        val december = c.open("Q1", "2026-12")
        c.validate(december).andExpect(status().isOk)
        c.prepare(december).expectError(422, "PRL_RUN_EMPTY")
    }

    @Test
    fun `TC-PRL-017-45 a person suspended at the cut-off is not terminated, paid to the day before and paid again after`() {
        val c = Company()
        val guards = listOf("G-1", "G-2").associateWith { c.file(it) }
        val admin = c.file("A-1", admin = true, frequency = "QUINCENAL")
        val period = c.open("Q2", "2026-11")
        c
            .import(
                period,
                *guards.keys
                    .flatMap { code ->
                        listOf("18", "24", "28").map { row(code, "2026-11-$it", status = "AUSENCIA", hours = 0) }
                    }.toTypedArray(),
            ).andExpect(status().isCreated)
        c.validate(period).andExpect(status().isOk)
        // November Q2 (16th to 30th), salary 400 228 / 30 = 13 340.93 a day. G-1, not leaving: suspended from the 26th, in force on the
        // cut-off: the pay end is the 25th, 10 paid days: SALARIO 400 228 x 10 / 30 = 133 409.33 -> 133 409; of the absences (18th, 24th, 28th)
        // the 18th and the 24th count, the 28th is past the pay end: 2 days, 400 228 x 2 / 30 -> 26 682. G-2, not leaving: suspended from the
        // 20th to the 22nd, over by the cut-off: the whole 15 days are the base, SALARIO 200 114; the absences of the 18th, 24th and 28th are 3
        // days and the 3 suspended days are not paid: 6 days, 400 228 x 6 / 30 = 80 045.6 -> 80 046 (before V338:Q7-SUSP the guard kept his base for
        // the suspension's days). A-1, fixed salary, suspended from the 26th: the pay end is the 25th, 400 228 x 10 / 30 -> 133 409.
        c.suspend(guards.getValue("G-1"), "MOV-2026-900701", period, from = "2026-11-26", to = "2026-12-20", adjustment = 0)
        c.suspend(guards.getValue("G-2"), "MOV-2026-900702", period, from = "2026-11-20", to = "2026-11-22", adjustment = 0)
        c.suspend(admin, "MOV-2026-900703", period, from = "2026-11-26", to = "2026-12-20", adjustment = 0)
        val run = c.prepare(period).andExpect(status().isCreated)
        assertEquals(133_409, run.concepts("G-1")["SALARIO"])
        assertEquals(-26_682, run.concepts("G-1")["AUSENCIA"])
        assertEquals(200_114, run.concepts("G-2")["SALARIO"])
        assertEquals(-80_046, run.concepts("G-2")["AUSENCIA"])
        assertEquals(133_409, run.concepts("A-1")["SALARIO"])
        // Nobody is terminated: the pay end is the run's computation end only.
        assertEquals(
            listOf<String?>(null, null, null),
            c.query(
                "SELECT termination_date::text FROM payroll_employee WHERE tenant_id = '${c.tenant}' ORDER BY employee_code",
            ) { it.getString(1) },
        )
        // The December `Q1` (1st to 15th), the suspension still in force on the 15th (to the 20th of December): A-1 and G-1 have no day to pay
        // (it began before the period): outside the fortnight; G-2 is paid whole again.
        val december = c.open("Q1", "2026-12")
        c.validate(december).andExpect(status().isOk)
        val next = c.prepare(december).andExpect(status().isCreated)
        assertEquals(listOf("G-2"), next.read<List<String>>("$.employees[*].employeeCode"))
    }

    @Test
    fun `TC-PRL-017-37 the adjustment rounds half up, sums its contributions and is capped at the base pay`() {
        val c = Company()
        val codes = listOf("B-1", "B-2", "B-3", "B-4", "B-5").associateWith { c.file(it, admin = true, frequency = "QUINCENAL") }
        val period = c.open("Q2", "2026-11")
        // 2026-11-02 to 2026-11-29: 28 days, 14 inside: 101 x 14 / 28 = 50.5 -> 51; 100 x 14 / 28 = 50.
        c.suspend(codes.getValue("B-1"), "MOV-2026-900121", period, from = "2026-11-02", to = "2026-11-29", adjustment = 101)
        c.suspend(codes.getValue("B-2"), "MOV-2026-900122", period, from = "2026-11-02", to = "2026-11-29", adjustment = 100)
        // One cent over two days with one inside (the 16th): 0.5 -> 1, half up.
        c.suspend(codes.getValue("B-3"), "MOV-2026-900123", period, from = "2026-11-15", to = "2026-11-16", adjustment = 1)
        // A suspension and an approved absence with an adjustment: 150 000 x 9 / 15 = 90 000 and 50 000 (both days inside) add up.
        c.suspend(codes.getValue("B-4"), "MOV-2026-900124", period, from = "2026-11-10", to = "2026-11-24", adjustment = 150_000)
        c.document(codes.getValue("B-4"), "2026-11-28", "2026-11-29", 50_000)
        // An adjustment above the period's base pay is the base pay: 400 228 over two days inside the period.
        c.document(codes.getValue("B-5"), "2026-11-16", "2026-11-17", 400_228)
        c.validate(period).andExpect(status().isOk) // a document is decided before the period is validated (UC-PRL-021)
        val run = c.prepare(period).andExpect(status().isCreated)
        assertEquals(-51, run.concepts("B-1")["AUSENCIA"])
        assertEquals(-50, run.concepts("B-2")["AUSENCIA"])
        assertEquals(-1, run.concepts("B-3")["AUSENCIA"])
        assertEquals(-140_000, run.concepts("B-4")["AUSENCIA"])
        assertEquals(-200_114, run.concepts("B-5")["AUSENCIA"])
        assertEquals(200_114, run.concepts("B-5")["SALARIO"])
    }

    @Test
    fun `TC-PRL-017-38 an absence with an adjustment is not also counted in days, one without keeps salary over 30`() {
        val c = Company()
        val with = c.file("D-1", admin = true, frequency = "QUINCENAL")
        val without = c.file("D-2", admin = true, frequency = "QUINCENAL")
        val period = c.open("Q2", "2026-11")
        c.document(with, "2026-11-20", "2026-11-21", 50_000)
        c.document(without, "2026-11-20", "2026-11-21", null)
        c.validate(period).andExpect(status().isOk) // a document is decided before the period is validated (UC-PRL-021)
        val run = c.prepare(period).andExpect(status().isCreated)
        assertEquals(-50_000, run.concepts("D-1")["AUSENCIA"])
        assertEquals(0L, run.quantity("D-1", "AUSENCIA"))
        // BR-PRL-005: 400 228 x 2 / 30 = 26 681.87 -> 26 682, quantity 2 days in thousandths.
        assertEquals(-26_682, run.concepts("D-2")["AUSENCIA"])
        assertEquals(2_000L, run.quantity("D-2", "AUSENCIA"))
    }

    @Test
    fun `TC-PRL-017-39 a guard stays in the fortnight and is paid nothing for the days inside a suspension`() {
        val c = Company()
        val period = c.guardPeriod()
        val file = c.staffFile("G-1")
        val whole = c.prepare(period).andExpect(status().isCreated)
        val baseline = whole.concepts("G-1")
        assertEquals(-13_341, baseline["AUSENCIA"])
        assertEquals(5_003, baseline["HORAS_EXTRA"])
        val run = whole.read<String>("$.id")
        // A suspension of the 17th and the 18th (an overtime shift and an absence): the guard keeps the rest of his attendance.
        c.suspend(file, "MOV-2026-900131", period, from = "2026-11-17", to = "2026-11-18")
        val cut = c.act(run, "recompute", c.hr).andExpect(status().isOk).concepts("G-1")
        // V338:Q7-SUSP: the two suspended days are not paid. They are two absence days at salary / 30 (400 228 x 2 / 30 = 26 681.87, 26 682):
        // the absence of the 18th is one of them (its attendance row is dropped, so no day counts twice), the overtime of the 17th is gone.
        assertEquals(-26_682, cut["AUSENCIA"])
        assertEquals(null, cut["HORAS_EXTRA"])
        assertEquals(baseline["SALARIO"], cut["SALARIO"])
        assertEquals(baseline["RELEVO_ORDINARIO"], cut["RELEVO_ORDINARIO"])
        // The guard is still in the run (a guard is never excluded by a suspension).
        assertEquals(listOf("G-1"), c.hr.get("$runs/$run").read<List<String>>("$.employees[*].employeeCode"))
    }

    // ---- HR-2 advisor review: what the roster's fingerprint covers (BR-PRL-075, BR-PRL-076) -------------------------------------------------

    /**
     * A change made after the compute: the submission is refused by the gate (the control's own reason first), then, on a control
     * confirmed again, by the run's own fingerprint (`ROSTER_CHANGED`); a recomputation brings the run up to date and it is sent.
     */
    private fun Company.refusedUntilRecomputed(run: String): ResultActions {
        act(run, "submit", hr).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("PRL_PERSONNEL_NOT_CONFIRMED"))
        confirmRunControl(run)
        act(run, "submit", hr).notConfirmed("ROSTER_CHANGED")
        act(run, "recompute", hr).andExpect(status().isOk)
        val recomputed = hr.get("$runs/$run")
        act(run, "submit", hr).andExpect(status().isOk)
        return recomputed
    }

    /** A suspension an earlier approval authorised (by [run]): a file holds one registered movement at a time, so it is registered, then authorised. */
    private fun Company.authorised(
        movement: String,
        run: String,
    ) = rewriteMovement(
        movement,
        "status = 'AUTORIZADA', run_id = '$run', authorised_by = '${UUID.randomUUID()}', authorised_at = now(), version = version + 1",
    )

    /** A column of a registered movement written by the owner, as a correction by another channel would: no revision step. */
    private fun Company.rewriteMovement(
        id: String,
        set: String,
    ) {
        val guard = "ALTER TABLE payroll_personnel_movement %s TRIGGER payroll_personnel_movement_guard_tg"
        owner(guard.format("DISABLE"))
        try {
            owner("UPDATE payroll_personnel_movement SET $set WHERE id = '$id'")
        } finally {
            owner(guard.format("ENABLE"))
        }
    }

    @Test
    fun `TC-PRL-021-20 a Baja corrected inside the fortnight, the person still in it, is a changed roster`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val baja = c.recordBaja(file, "2026-11-12", "Carta 74").andExpect(status().isCreated).read<String>("$.id")
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(160_091, c.hr.get("$runs/$run").concepts("A-1")["SALARIO"]) // 400 228 x 12 / 30
        c.hr
            .put("$movementsPath/$baja", """{"terminationDate":"2026-11-20","reference":"Carta 74"}""", "\"1\"")
            .andExpect(status().isOk)
        // The run still holds the 12 days: 400 228 x 20 / 30 = 266 818.67 -> 266 819 after the recomputation.
        assertEquals(266_819, c.refusedUntilRecomputed(run).concepts("A-1")["SALARIO"])
    }

    @Test
    fun `TC-PRL-021-21 a suspension's span changed without its revision is a changed roster`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val suspension = c.suspend(file, "MOV-2026-900201", period, "MENSUAL", from = "2026-11-10", to = "2026-11-20", adjustment = 110_000)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        // 11 days, all inside the month: the whole 110 000 is deducted.
        assertEquals(-110_000, c.hr.get("$runs/$run").concepts("A-1")["AUSENCIA"])
        // The span is moved to the 10th to the 25th (16 days) with the same adjustment, by the owner: nothing but the dates changes.
        c.rewriteMovement(suspension, "effective_to = DATE '2026-11-25'")
        // The whole adjustment is still deducted (every day of the span is inside the month), but the roster's lines moved.
        assertEquals(-110_000, c.refusedUntilRecomputed(run).concepts("A-1")["AUSENCIA"])
    }

    @Test
    fun `TC-PRL-021-22 a suspension's salary adjustment changed without its revision is a changed roster`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val suspension = c.suspend(file, "MOV-2026-900202", period, "MENSUAL", from = "2026-11-10", to = "2026-11-20", adjustment = 110_000)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(-110_000, c.hr.get("$runs/$run").concepts("A-1")["AUSENCIA"])
        c.rewriteMovement(suspension, "salary_adjustment = 55000")
        assertEquals(-55_000, c.refusedUntilRecomputed(run).concepts("A-1")["AUSENCIA"])
    }

    @Test
    fun `TC-PRL-021-23 a suspension's start corrected moves the leaver's pay end, so the run must be computed again`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        val suspension = c.suspend(file, "MOV-2026-900203", period, "MENSUAL", from = "2026-11-10", to = "2026-11-30", adjustment = 110_000)
        c.authorised(suspension, run)
        c.recordBaja(file, "2026-11-20", "Carta 85").andExpect(status().isCreated)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        // Suspended from the 10th and leaving on the 20th: paid the 1st to the 9th, 400 228 x 9 / 30 = 120 068.
        assertEquals(120_068, c.hr.get("$runs/$run").concepts("A-1")["SALARIO"])
        // The start is corrected to the 12th (by the owner, the revision unchanged): the pay end is the 11th, 11 days = 146 750.27 -> 146 750.
        c.rewriteMovement(suspension, "effective_from = DATE '2026-11-12'")
        assertEquals(146_750, c.refusedUntilRecomputed(run).concepts("A-1")["SALARIO"])
    }

    @Test
    fun `TC-PRL-020-06 the preparation and each recomputation write computed_at, read with the period held (RUN-3's check)`() {
        val c = Company()
        c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")

        fun stamp() = c.query("SELECT computed_at::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()
        val first = stamp() // written by the preparation (not null), read before the lines are computed
        clock.setTo(clock.instant().plusSeconds(120))
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertTrue(stamp() > first, "a recomputation moves computed_at")
    }

    // ---- HR-2 advisor review: a run computed before the gate has no fingerprint (BR-PRL-076) ----------------------------------------------

    /** The run's fingerprint erased by the owner, as a run computed before the migration has none (the run's guards off for that one statement, as the migration itself never touched a row). */
    private fun Company.eraseFingerprint(run: String) {
        val guards = listOf("payroll_run_roster_guard_tg", "payroll_run_guard_tg")
        guards.forEach { owner("ALTER TABLE payroll_run DISABLE TRIGGER $it") }
        try {
            owner("UPDATE payroll_run SET roster_fingerprint = NULL WHERE id = '$run'")
        } finally {
            guards.forEach { owner("ALTER TABLE payroll_run ENABLE TRIGGER $it") }
        }
    }

    @Test
    fun `TC-PRL-022-69 a run past its draft with no fingerprint is refused as a changed roster, a recomputation clears it`() {
        val c = Company()
        c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        // Computed before the gate existed: never on a confirmed roster, so the control being confirmed now does not vouch for its lines.
        c.eraseFingerprint(run)
        c.act(run, "review", c.reviewer).notConfirmed("ROSTER_CHANGED")
        assertEquals("EN_REVISION", c.runStatus(run))
        // The way out is the existing one: return, confirm the control, recompute (which writes the fingerprint), send.
        c.act(run, "reject", c.reviewer, """{"reason":"Calculada antes del control de personal"}""").andExpect(status().isOk)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertTrue(c.query("SELECT roster_fingerprint FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single() != null)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        // The same at the approval.
        c.eraseFingerprint(run)
        c.act(run, "approve", c.approver).notConfirmed("ROSTER_CHANGED")
        assertEquals("VALIDADA", c.runStatus(run))
        c.act(run, "reject", c.manager, """{"reason":"Calculada antes del control de personal"}""").andExpect(status().isOk)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
    }

    // ---- HR-2 advisor review: the control's declarant and confirmer are makers of the run (BR-PRL-053, BR-PRL-076) -------------------------

    private fun Company.controlMaker() =
        signedIn(tenant, PrlPermissions.EMPLOYEE, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)

    @Test
    fun `TC-PRL-022-67 the control's declarant and confirmer are makers and the engine bars them from the approval`() {
        val c = Company()
        c.declarant = c.controlMaker()
        c.confirmer = c.controlMaker()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        c.verifyOnSubmit = false
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        // Their rows are in the run's makers with the source DECLARATION (the one maker source a person holds, the declarant and the confirmer being
        // two people here); the engine's step of a maker is an EDIT, so the approval is refused as for any maker of the run (TC-PRL-022-61).
        val sources =
            c.query("SELECT source FROM payroll_run_maker WHERE run_id = '$run' ORDER BY source") { it.getString(1) }
        assertEquals(listOf("CARD", "DECLARATION", "DECLARATION", "OPERATOR_REPORT", "PREPARER"), sources)
        for (maker in listOfNotNull(c.declarant, c.confirmer)) {
            c.act(run, "approve", maker).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        }
        assertEquals("VALIDADA", c.hr.get("$runs/$run").read<String>("$.status"))
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        // Once approved, neither can return it (the maker's own code, BR-PRL-053).
        for (maker in listOfNotNull(c.declarant, c.confirmer)) {
            c
                .act(run, "reject", maker, """{"reason":"Quiero devolverla"}""")
                .expectError(422, "PRL_MAKER_NOT_INDEPENDENT")
                .andExpect(jsonPath("$.params.source").value("DECLARATION"))
        }
    }

    @Test
    fun `TC-PRL-022-68 the control's declarant and confirmer cannot release a held case of the run`() {
        val c = Company()
        c.declarant = c.controlMaker()
        c.confirmer = c.controlMaker()
        val run = c.mixedRun(approve = false)
        c.verifyBanks()
        c.verifyOnSubmit = false
        val g4 = c.staff(run).getValue("G-4").first
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        val case = c.mark(run, g4).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        c.caseAct(case, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        // As the recorder of a movement (TC-PRL-022-62), the run's makers are barred from releasing, with the source they were noted for.
        for (maker in listOfNotNull(c.declarant, c.confirmer)) {
            c
                .caseAct(case, "release", maker)
                .expectError(422, "PRL_MAKER_NOT_INDEPENDENT")
                .andExpect(jsonPath("$.params.role").value("RELEASER"))
                .andExpect(jsonPath("$.params.source").value("DECLARATION"))
        }
        c.caseAct(case, "release", c.manager).andExpect(status().isOk)
    }

    // ---- RUN-3 (UC-PRL-095, UC-PRL-086, UC-PRL-087; BR-PRL-057): the month's entries ------------------------------------------------

    private val monthlyEntries = "/api/v1/payroll/monthly-entries"

    /** UC-PRL-095: [file]'s entry of [period]; the support is "Acta 1" unless given, the agreement and the indicator only when asked. */
    private fun Company.saveEntry(
        period: String,
        file: String,
        hours: Long = 0,
        bonus: Long = 0,
        productivity: Long = 0,
        support: String? = "Acta 1",
        agreement: String? = null,
        indicator: String? = null,
        version: Int? = null,
        client: TestClient = hr,
    ): ResultActions {
        fun text(
            name: String,
            value: String?,
        ) = value?.let { ""","$name":"$it"""" }.orEmpty()
        return client.put(
            "$periods/$period/monthly-entries/$file",
            """{"overtimeHours":$hours,"extraBonus":$bonus,"productivity":$productivity${text("support", support)}""" +
                """${text("agreement", agreement)}${text("indicator", indicator)}}""",
            version?.let { "\"$it\"" },
        )
    }

    private fun Company.entryStatus(
        period: String,
        file: String,
    ): List<String> =
        query(
            "SELECT status FROM payroll_monthly_entry WHERE period_id = '$period' AND payroll_employee_id = '$file' ORDER BY created_at",
        ) {
            it.getString(1)
        }

    private fun Company.monthPeriod(month: String = "2026-11"): String = open("MES", month).also { validate(it).andExpect(status().isOk) }

    @Test
    fun `TC-PRL-095-01 a first entry names its saver and carries the values it replaces`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.changeBy(c.proposer(), file) // a standing bonus of Q300.00 from the 16th: Q150.00 in the month, split
        val saved =
            c
                .saveEntry(
                    period,
                    file,
                    hours = 8_500,
                    bonus = 30_000,
                    productivity = 50_000,
                    agreement = "Convenio 7",
                    indicator = "Metas",
                ).andExpect(status().isCreated)
        assertEquals("BORRADOR", saved.read<String>("$.entry.status"))
        assertEquals(8_500, saved.read<Int>("$.entry.overtimeHours"))
        assertEquals(15_000, saved.read<Int>("$.standing.extraBonus"))
        assertEquals(0, saved.read<Int>("$.standing.productivity"))
        assertEquals("A-1", saved.read<String>("$.code"))
        assertEquals(1, saved.read<Int>("$.entry.version"))
        assertEquals(1, auditEvents(c.tenant, "payroll_monthly_entry.save").size)
        val grid = c.hr.get("$periods/$period/monthly-entries").andExpect(status().isOk)
        assertEquals("BORRADOR", grid.read<String>("$.items[0].entry.status"))
    }

    @Test
    fun `TC-PRL-095-02 a second save replaces the first at its version`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        c.saveEntry(period, file, bonus = 20_000).expectError(428, "VERSION_REQUIRED")
        c.saveEntry(period, file, bonus = 20_000, version = 1).andExpect(status().isOk).andExpect(jsonPath("$.entry.version").value(2))
        c.saveEntry(period, file, bonus = 30_000, version = 1).expectError(412, "VERSION_CONFLICT")
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
        assertEquals(
            20_000L,
            c.query("SELECT extra_bonus FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getLong(1) }.single(),
        )
    }

    @Test
    fun `TC-PRL-095-03 the body is checked field by field and nothing is written`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        val oneCharacter = c.saveEntry(period, file, hours = 8_500, support = "a").andExpect(status().isBadRequest)
        assertTrue(
            oneCharacter
                .andReturn()
                .response.contentAsString
                .contains("support"),
        )
        c.saveEntry(period, file, hours = 100_010).andExpect(status().isBadRequest)
        c.saveEntry(period, file, hours = 8_505).andExpect(status().isBadRequest)
        c.saveEntry(period, file, bonus = 100_000_001).andExpect(status().isBadRequest)
        // A bonus that differs from the standing one has no support; a productivity has no agreement or no indicator.
        c.saveEntry(period, file, bonus = 5_000, support = null).andExpect(status().isBadRequest)
        c.saveEntry(period, file, productivity = 5_000, agreement = "Convenio 7").andExpect(status().isBadRequest)
        c.saveEntry(period, file, productivity = 5_000).andExpect(status().isBadRequest)
        assertEquals(emptyList<String>(), c.entryStatus(period, file))
        // An entry equal to the standing values and with no hours needs no support (A1).
        c.saveEntry(period, file, support = null).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-095-04 a file's permissions and scheme bound its entry`() {
        val c = Company()
        val noOvertime = c.file("A-1", admin = true)
        val noProductivity = c.file("A-2", admin = true)
        val guard = c.file("G-1")
        c.owner("UPDATE payroll_employee SET overtime_allowed = false, version = version + 1 WHERE id = '$noOvertime'")
        c.owner("UPDATE payroll_employee SET productivity_allowed = false, version = version + 1 WHERE id = '$noProductivity'")
        val month = c.monthPeriod()
        c
            .saveEntry(month, noOvertime, hours = 1_000)
            .expectError(422, "PRL_CONCEPT_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.concept").value("HORAS_EXTRA"))
            .andExpect(jsonPath("$.params.employees[0]").value("A-1"))
        c.saveEntry(month, noOvertime, hours = 0, bonus = 1_000).andExpect(status().isCreated)
        c
            .saveEntry(month, noProductivity, productivity = 1_000, agreement = "Convenio 7", indicator = "Metas")
            .expectError(422, "PRL_CONCEPT_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.concept").value("INCENTIVO_PRODUCTIVIDAD"))
        val fortnight = c.open("Q2", "2026-11")
        c
            .saveEntry(fortnight, guard)
            .expectError(422, "PRL_CONCEPT_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.concept").value("MONTHLY_ENTRY"))
        assertEquals(listOf("BORRADOR"), c.entryStatus(month, noOvertime))
        assertEquals(emptyList<String>(), c.entryStatus(month, noProductivity))
    }

    @Test
    fun `TC-PRL-095-05 the period must close a month the file's frequency pays in`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val first = c.open("Q1", "2026-11")
        c.saveEntry(first, file).expectError(422, "PRL_MONTHLY_ENTRY_PERIOD_INVALID").andExpect(jsonPath("$.params.periodKind").value("Q1"))
        val second = c.open("Q2", "2026-11")
        c
            .saveEntry(second, file)
            .expectError(422, "PRL_MONTHLY_ENTRY_PERIOD_INVALID")
            .andExpect(jsonPath("$.params.frequency").value("MENSUAL"))
        c.hr.get("$periods/$first/monthly-entries").expectError(422, "PRL_MONTHLY_ENTRY_PERIOD_INVALID")
        assertEquals(emptyList<String>(), c.entryStatus(second, file))
    }

    @Test
    fun `TC-PRL-095-06 once the run leaves its draft the entry cannot be written, by the API or by the database`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val other = c.file("A-2", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals(listOf("EN_PLANILLA"), c.entryStatus(period, file))
        val number = c.hr.get("$runs/$run").read<String>("$.number")
        c.saveEntry(period, file, bonus = 20_000, version = 2).expectError(409, "PRL_MONTHLY_ENTRY_FROZEN").andExpect(
            jsonPath("$.params.runNumber").value(number),
        )
        c.saveEntry(period, other, bonus = 20_000).expectError(409, "PRL_MONTHLY_ENTRY_FROZEN")
        val entry = c.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single()
        // The same write as the owner: refused by the guard (a value of a frozen entry, a new entry of a run past its draft).
        assertEquals("23514", c.refused("UPDATE payroll_monthly_entry SET extra_bonus = 5, version = version + 1 WHERE id = '$entry'"))
        assertEquals(
            "23514",
            c.refused(
                "INSERT INTO payroll_monthly_entry (id, tenant_id, period_id, payroll_employee_id, status, saved_by, saved_at, " +
                    "created_by) " +
                    "VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$period', '$other', 'BORRADOR', '${UUID.randomUUID()}', now(), '${UUID.randomUUID()}')",
            ),
        )
        assertEquals(10_000L, c.query("SELECT extra_bonus FROM payroll_monthly_entry WHERE id = '$entry'") { it.getLong(1) }.single())
    }

    @Test
    fun `TC-PRL-095-07 a save and a discard take the period lock, so they are ordered with a preparation`() {
        val c = Company()
        val saved = c.file("A-1", admin = true)
        val discarded = c.file("A-2", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, discarded, bonus = 10_000).andExpect(status().isCreated)
        val entry = c.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single()
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")

        fun thread(work: () -> Int): Pair<Thread, java.util.concurrent.atomic.AtomicInteger> {
            val result =
                java.util.concurrent.atomic
                    .AtomicInteger(0)
            return Thread { result.set(work()) }.also { it.start() } to result
        }
        lateinit var save: Pair<Thread, java.util.concurrent.atomic.AtomicInteger>
        lateinit var discard: Pair<Thread, java.util.concurrent.atomic.AtomicInteger>
        // A preparation holds the period FOR NO KEY UPDATE until it commits, and moves the run's computed_at as it commits: each write
        // answers only after it, so its saved_at (read after the lock) is later than the run's computed_at and the run is stale (E9).
        TestTenants.asOwner(c.tenant) { connection ->
            connection.createStatement().use {
                it
                    .executeQuery(
                        "SELECT id FROM payroll_period WHERE id = '$period' FOR NO KEY UPDATE",
                    ).close()
            }
            save =
                thread {
                    c
                        .saveEntry(period, saved, bonus = 20_000)
                        .andReturn()
                        .response.status
                }
            discard =
                thread {
                    c.hr
                        .post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"1\""))
                        .andReturn()
                        .response.status
                }
            Thread.sleep(1_500)
            assertTrue(save.first.isAlive, "the save waits for the preparation's period lock")
            assertTrue(discard.first.isAlive, "the discard waits for the preparation's period lock")
            connection.createStatement().use {
                it.executeUpdate(
                    "UPDATE payroll_run SET computed_at = '${clock.instant()}', version = version + 1 WHERE id = '$run'",
                )
            }
        }
        save.first.join(30_000)
        discard.first.join(30_000)
        assertEquals(201, save.second.get())
        assertEquals(200, discard.second.get())
        c
            .act(run, "submit", c.hr)
            .expectError(409, "PRL_RUN_ENTRIES_CHANGED")
            .andExpect(jsonPath("$.params.employees.length()").value(2))
    }

    @Test
    fun `TC-PRL-095-08 another company's period or file, and no permission`() {
        val c = Company()
        val other = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        val foreign = other.monthPeriod()
        c.saveEntry(foreign, file).expectError(404, "RESOURCE_NOT_FOUND")
        val foreignFile = other.file("A-9", admin = true)
        c.saveEntry(period, foreignFile).expectError(404, "RESOURCE_NOT_FOUND")
        c.saveEntry(period, file, client = c.reviewer).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(emptyList<String>(), c.entryStatus(period, file))
    }

    @Test
    fun `TC-PRL-095-09 the database refuses what the service refuses`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val noOvertime = c.file("A-2", admin = true)
        val noProductivity = c.file("A-3", admin = true)
        val guard = c.file("G-1")
        c.owner("UPDATE payroll_employee SET overtime_allowed = false, version = version + 1 WHERE id = '$noOvertime'")
        c.owner("UPDATE payroll_employee SET productivity_allowed = false, version = version + 1 WHERE id = '$noProductivity'")
        val month = c.monthPeriod()
        val first = c.open("Q1", "2026-11")
        val user = UUID.randomUUID()

        fun insert(
            period: String,
            employee: String,
            set: String = "",
        ) = c.refused(
            "INSERT INTO payroll_monthly_entry (id, tenant_id, period_id, payroll_employee_id, status, saved_by, saved_at, created_by" +
                (if (set.isEmpty()) "" else ", " + set.substringBefore("=")) +
                ") VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$period', '$employee', 'BORRADOR', '$user', now(), '$user'" +
                (if (set.isEmpty()) "" else ", " + set.substringAfter("=")) +
                ")",
        )
        assertEquals("23514", insert(month, guard))
        assertEquals("23514", insert(first, file))
        assertEquals("23514", insert(month, noOvertime, "overtime_hours=1000"))
        assertEquals("23514", insert(month, noProductivity, "productivity=1000"))
        c.saveEntry(month, file, bonus = 1_000).andExpect(status().isCreated)
        val entry = c.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$month'") { it.getString(1) }.single()
        // Hours need their support, in the database too (the application knows the standing value, the database only the hours).
        assertEquals("23514", insert(month, file, "overtime_hours=1000"))
        // A save moves saved_at forward (the staleness mark of a run): a write of a draft that keeps it is refused.
        assertEquals("23514", c.refused("UPDATE payroll_monthly_entry SET extra_bonus = 2000, version = version + 1 WHERE id = '$entry'"))
        // The freeze names a run being submitted and moves nothing else, saved_at included.
        val run = c.prepare(month, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        val freeze = "status = 'EN_PLANILLA', run_id = '$run', version = version + 1"
        assertEquals(
            "23514",
            c.refused("UPDATE payroll_monthly_entry SET $freeze, saved_at = saved_at + interval '1 minute' WHERE id = '$entry'"),
        )
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals(listOf("EN_PLANILLA"), c.entryStatus(month, file))
        // The integration is the approval's: the run is still in review, and it is the run the entry was frozen into.
        assertEquals("23514", c.refused("UPDATE payroll_monthly_entry SET status = 'INTEGRADA', version = version + 1 WHERE id = '$entry'"))
        assertEquals(
            "23514",
            c.refused(
                "UPDATE payroll_monthly_entry SET status = 'INTEGRADA', run_id = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$entry'",
            ),
        )
        assertEquals(
            "23514",
            c.refused(
                "UPDATE payroll_monthly_entry SET saved_at = saved_at + interval '1 minute', version = version + 1 WHERE id = '$entry'",
            ),
        )
        assertNotNull(c.refused("DELETE FROM payroll_monthly_entry WHERE id = '$entry'"))
        assertEquals(1_000L, c.query("SELECT extra_bonus FROM payroll_monthly_entry WHERE id = '$entry'") { it.getLong(1) }.single())
    }

    @Test
    fun `TC-PRL-086-01 the grid lists the fixed-salary files the period closes, with their standing values and entries`() {
        val c = Company()
        val first = c.file("A-1", admin = true)
        val second = c.file("A-2", admin = true)
        val fortnightly = c.file("A-3", admin = true)
        c.file("G-1")
        c.owner("UPDATE payroll_employee SET frequency = 'QUINCENAL', version = version + 1 WHERE id = '$fortnightly'")
        val period = c.monthPeriod()
        c.changeBy(c.proposer(), first)
        c.saveEntry(period, second, bonus = 1_000).andExpect(status().isCreated)
        val grid = c.hr.get("$periods/$period/monthly-entries").andExpect(status().isOk)
        assertEquals(listOf("A-1", "A-2"), grid.read<List<String>>("$.items[*].code"))
        assertEquals(15_000, grid.read<Int>("$.items[0].standing.extraBonus"))
        assertNull(grid.read<Any?>("$.items[0].entry"))
        assertEquals("BORRADOR", grid.read<String>("$.items[1].entry.status"))
        assertEquals(true, grid.read<Boolean>("$.items[0].overtimeAllowed"))
        // The fortnightly file is on the fortnight that closes the month.
        val closing = c.open("Q2", "2026-11")
        assertEquals(listOf("A-3"), c.hr.get("$periods/$closing/monthly-entries").read<List<String>>("$.items[*].code"))
    }

    @Test
    fun `TC-PRL-086-02 no permission, another company's period`() {
        val c = Company()
        val other = Company()
        c.file("A-1", admin = true)
        val period = c.monthPeriod()
        val nobody = signedIn(c.tenant)
        nobody.get("$periods/$period/monthly-entries").expectError(403, "AUTH_FORBIDDEN")
        c.hr.get("$periods/${other.monthPeriod()}/monthly-entries").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-086-03 a discarded entry shows none`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 1_000).andExpect(status().isCreated)
        val entry = c.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single()
        c.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        assertNull(c.hr.get("$periods/$period/monthly-entries").read<Any?>("$.items[0].entry"))
    }

    @Test
    fun `TC-PRL-087-01 a discarded entry stays as DESCARTADA and the run pays the standing values again`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.changeBy(c.proposer(), file)
        c.saveEntry(period, file, bonus = 30_000).andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(30_000, c.hr.get("$runs/$run").concepts("A-1")["BONO_EXTRA"])
        val entry = c.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single()
        val discarded = c.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        assertEquals("DESCARTADA", discarded.read<String>("$.entry.status"))
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(15_000, c.hr.get("$runs/$run").concepts("A-1")["BONO_EXTRA"])
        assertEquals(listOf("DESCARTADA"), c.entryStatus(period, file))
        assertEquals(1, auditEvents(c.tenant, "payroll_monthly_entry.discard").size)
        // A new entry replaces the discarded one: the row stays, a new one is live.
        c.saveEntry(period, file, bonus = 40_000).andExpect(status().isCreated)
        assertEquals(listOf("DESCARTADA", "BORRADOR"), c.entryStatus(period, file))
    }

    @Test
    fun `TC-PRL-087-02 a frozen run or entry cannot be discarded, nor a discarded one again`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        val entry = c.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single()
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"2\"")).expectError(409, "PRL_MONTHLY_ENTRY_FROZEN")
        // Returned to its draft, the entry is a draft again and may be discarded; a second discard names no live entry.
        c.act(run, "reject", c.reviewer, """{"reason":"Revisar"}""").andExpect(status().isOk)
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
        val version = c.query("SELECT version FROM payroll_monthly_entry WHERE id = '$entry'") { it.getLong(1) }.single()
        c.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
        c.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"${version + 1}\"")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-087-03 no permission, stale, another company's entry`() {
        val c = Company()
        val other = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        val entry = c.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single()
        c.reviewer.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"1\"")).expectError(403, "AUTH_FORBIDDEN")
        c.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"9\"")).expectError(412, "VERSION_CONFLICT")
        c.hr.post("$monthlyEntries/$entry/discard", null, emptyMap()).expectError(428, "VERSION_REQUIRED")
        other.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"1\"")).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
    }

    @Test
    fun `TC-PRL-087-04 a file that no longer fits its entry can still discard it`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        c.owner("UPDATE payroll_employee SET frequency = 'QUINCENAL', version = version + 1 WHERE id = '$file'")
        val entry = c.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single()
        c.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        assertEquals(listOf("DESCARTADA"), c.entryStatus(period, file))
    }

    @Test
    fun `TC-PRL-017-46 an entry replaces the standing values, with no split of the 16th and no overtime without one`() {
        val c = Company()
        val first = c.file("A-1", admin = true)
        val second = c.file("A-2", admin = true)
        val period = c.monthPeriod()
        val maker = c.proposer()
        c.changeBy(maker, first) // Q300.00 from the 16th: Q150.00 of the month by the ÷ 30 split
        c.changeBy(maker, second)
        c
            .saveEntry(period, first, hours = 8_500, bonus = 30_000, productivity = 50_000, agreement = "Convenio 7", indicator = "Metas")
            .andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated)
        val withEntry = run.concepts("A-1")
        // 8.5 hours at 150 % of 400 228 / 240 (21 262.11 -> 21 262); the bonus and the productivity as entered, whole.
        assertEquals(21_262, withEntry["HORAS_EXTRA"])
        assertEquals(30_000, withEntry["BONO_EXTRA"])
        assertEquals(50_000, withEntry["INCENTIVO_PRODUCTIVIDAD"])
        val without = run.concepts("A-2")
        assertEquals(15_000, without["BONO_EXTRA"])
        assertNull(without["HORAS_EXTRA"])
        assertNull(without["INCENTIVO_PRODUCTIVIDAD"])
    }

    @Test
    fun `TC-PRL-017-47 a fixed-salary file's legacy overtime novelty is not read, and a guard keeps its attendance hours`() {
        val c = Company()
        val admin = c.file("A-1", admin = true)
        val month = c.open("MES", "2026-11")
        // A novelty written before RUN-3 (the API refuses a new one): not read.
        val writer = UUID.randomUUID()
        c.owner("UPDATE payroll_period SET contributors = contributors || '$writer'::uuid, version = version + 1 WHERE id = '$month'")
        c.owner(
            "INSERT INTO payroll_novelty (id, tenant_id, period_id, payroll_employee_id, kind, quantity, reason, " +
                "last_changed_by, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$month', '$admin', 'HORAS_EXTRA', 4000, " +
                "'x', '$writer', '$writer')",
        )
        c.validate(month).andExpect(status().isOk)
        val run = c.prepare(month, "MENSUAL").andExpect(status().isCreated)
        assertNull(run.concepts("A-1")["HORAS_EXTRA"])
        // A guard's overtime is the hours worked past 12, with the permission off: it is paid (BR-PRL-070 binds the entries only).
        val guardPeriod = c.guardPeriod()
        c.owner("UPDATE payroll_employee SET overtime_allowed = false, version = version + 1 WHERE employee_code = 'G-1'")
        val guards = c.prepare(guardPeriod).andExpect(status().isCreated)
        assertEquals(5_003, guards.concepts("G-1")["HORAS_EXTRA"])
    }

    @Test
    fun `TC-PRL-017-48 a hire on the 16th or on the 1st of a 31-day month is paid the days in service`() {
        val c = Company()
        c.file("H-16", admin = true, hire = "2026-10-16")
        c.file("H-01", admin = true, hire = "2026-10-01")
        val period = c.open("MES", "2026-10").also { c.validate(it).andExpect(status().isOk) }
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated)
        // Salary Q4,002.28: 16 of 30 days (213 454.93 -> 213 455), and the whole month.
        assertEquals(213_455, run.concepts("H-16")["SALARIO"])
        assertEquals(400_228, run.concepts("H-01")["SALARIO"])
    }

    @Test
    fun `TC-PRL-020-07 a recomputation reads the entry saved after the preparation`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertNull(c.hr.get("$runs/$run").concepts("A-1")["BONO_EXTRA"])
        val before = c.query("SELECT computed_at FROM payroll_run WHERE id = '$run'") { it.getTimestamp(1).toInstant() }.single()
        c.saveEntry(period, file, bonus = 12_345).andExpect(status().isCreated)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(12_345, c.hr.get("$runs/$run").concepts("A-1")["BONO_EXTRA"])
        assertTrue(
            c.query("SELECT computed_at FROM payroll_run WHERE id = '$run'") { it.getTimestamp(1).toInstant() }.single().isAfter(before),
        )
    }

    @Test
    fun `TC-PRL-021-24 an entry saved or discarded after the computation trips the submission, a recomputation clears it`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        c
            .act(run, "submit", c.hr)
            .expectError(409, "PRL_RUN_ENTRIES_CHANGED")
            .andExpect(jsonPath("$.params.employees[0]").value("A-1"))
        assertEquals("BORRADOR", c.hr.get("$runs/$run").read<String>("$.status"))
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        // Returned, the entry is a draft again; discarded, the computation is stale once more.
        c.act(run, "reject", c.reviewer, """{"reason":"Revisar"}""").andExpect(status().isOk)
        val entry = c.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single()
        val version = c.query("SELECT version FROM payroll_monthly_entry WHERE id = '$entry'") { it.getLong(1) }.single()
        c.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
        c.act(run, "submit", c.hr).expectError(409, "PRL_RUN_ENTRIES_CHANGED")
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-021-25 the submission freezes the entries and their savers are makers of the run`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        val saver = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)
        c.saveEntry(period, file, bonus = 10_000, client = saver).andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals(listOf("EN_PLANILLA"), c.entryStatus(period, file))
        val makers =
            c.query(
                "SELECT source FROM payroll_run_maker WHERE run_id = '$run' AND source <> 'DECLARATION' " +
                    "ORDER BY source",
            ) { it.getString(1) }
        assertEquals(listOf("CARD", "MONTHLY_ENTRY", "OPERATOR_REPORT", "PREPARER"), makers)
        c.saveEntry(period, file, bonus = 20_000, version = 2).expectError(409, "PRL_MONTHLY_ENTRY_FROZEN")
        c.act(run, "review", saver).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-021-26 a permission withdrawn after the entry refuses the submission`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, hours = 2_000).andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.owner("UPDATE payroll_employee SET overtime_allowed = false, version = version + 1 WHERE id = '$file'")
        c
            .act(run, "submit", c.hr)
            .expectError(422, "PRL_CONCEPT_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.concept").value("HORAS_EXTRA"))
            .andExpect(jsonPath("$.params.employees[0]").value("A-1"))
        assertEquals("BORRADOR", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
    }

    @Test
    fun `TC-PRL-022-70 the approval integrates the entries with the run`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        assertEquals(listOf("INTEGRADA"), c.entryStatus(period, file))
        assertEquals(
            run,
            c.query("SELECT run_id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single(),
        )
        assertEquals(10_000, c.hr.get("$runs/$run").concepts("A-1")["BONO_EXTRA"])
    }

    @Test
    fun `TC-PRL-022-71 a permission withdrawn between the submission and the approval refuses the approval`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, hours = 2_000).andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.owner("UPDATE payroll_employee SET overtime_allowed = false, version = version + 1 WHERE id = '$file'")
        c
            .act(
                run,
                "approve",
                c.approver,
            ).expectError(422, "PRL_CONCEPT_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.concept").value("HORAS_EXTRA"))
        assertEquals("VALIDADA", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals(listOf("EN_PLANILLA"), c.entryStatus(period, file))
    }

    @Test
    fun `TC-PRL-023-12 a return thaws the entries, from the review and from the approval`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "reject", c.reviewer, """{"reason":"Revisar"}""").andExpect(status().isOk)
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
        assertNull(c.query("SELECT run_id::text FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getString(1) }.single())
        // Sent again and approved, then returned by a person with no part in it: the entry is a draft again, and a save over it passes.
        c.approve(run)
        assertEquals(listOf("INTEGRADA"), c.entryStatus(period, file))
        c.act(run, "reject", c.manager, """{"reason":"Falta un descuento"}""").andExpect(status().isOk)
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
        val version = c.query("SELECT version FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getInt(1) }.single()
        c.saveEntry(period, file, bonus = 20_000, version = version).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-025-10 the void thaws the month's entries for the next run`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        val saver = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.READ)
        c.saveEntry(period, file, bonus = 10_000, client = saver).andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        assertEquals(listOf("INTEGRADA"), c.entryStatus(period, file))
        c.act(run, "void", c.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
        // The next run reads the entry again, freezes it and records its saver as a maker.
        val next = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(10_000, c.hr.get("$runs/$next").concepts("A-1")["BONO_EXTRA"])
        c.act(next, "submit", c.hr).andExpect(status().isOk)
        assertEquals(listOf("EN_PLANILLA"), c.entryStatus(period, file))
        val makers =
            c.query(
                "SELECT source FROM payroll_run_maker WHERE run_id = '$next' AND source <> 'DECLARATION' " +
                    "ORDER BY source",
            ) { it.getString(1) }
        assertEquals(listOf("CARD", "MONTHLY_ENTRY", "OPERATOR_REPORT", "PREPARER"), makers)
    }

    /** The total of [concept] [code]'s lines hold in the runs of [period] that are not voided or discarded (what is actually paid). */
    private fun Company.paid(
        period: String,
        code: String,
        concept: String = "BONO_EXTRA",
    ): Long =
        query(
            "SELECT coalesce(sum(l.amount), 0) FROM payroll_run_line l " +
                "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                "WHERE r.period_id = '$period' AND f.employee_code = '$code' AND l.concept = '$concept' " +
                "AND r.status NOT IN ('ANULADA', 'DESCARTADA')",
        ) { it.getLong(1) }.single()

    @Test
    fun `TC-PRL-025-11 an entry is paid once whatever the runs, a void and a new run pay it again once, and only once`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        val first = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(10_000L, c.paid(period, "A-1"))
        c.approve(first)
        assertEquals(listOf("INTEGRADA"), c.entryStatus(period, file))
        // The month already has its run: a second one is refused, so the integrated entry is never read again.
        c.confirmControl = false // the control of a month with a run past its draft is shut: the refusal under test is the run's
        c.prepare(period, "MENSUAL").expectError(409, "PRL_RUN_EXISTS")
        c.confirmControl = true
        assertEquals(10_000L, c.paid(period, "A-1"))
        // Void and a new run: the entry is a draft again and the new run pays it once; the voided run's lines stay as history.
        for (round in 1..2) {
            val live =
                c
                    .query(
                        "SELECT id::text FROM payroll_run WHERE period_id = '$period' AND status = 'APROBADA'",
                    ) { it.getString(1) }
                    .single()
            c.act(live, "void", c.voider, """{"reason":"Error de monto $round"}""").andExpect(status().isOk)
            assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
            assertEquals(0L, c.paid(period, "A-1"))
            val next = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
            assertEquals(10_000, c.hr.get("$runs/$next").concepts("A-1")["BONO_EXTRA"])
            c.approve(next)
            assertEquals(listOf("INTEGRADA"), c.entryStatus(period, file))
            assertEquals(10_000L, c.paid(period, "A-1"))
        }
        // One live entry the whole way, and it names the last run.
        assertEquals(1, c.query("SELECT count(*) FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getInt(1) }.single())
    }

    @Test
    fun `TC-PRL-023-13 a return thaws the entries and the recomputed run pays them once`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        val run = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals(listOf("EN_PLANILLA"), c.entryStatus(period, file))
        c.act(run, "reject", c.reviewer, """{"reason":"Revisar el bono"}""").andExpect(status().isOk)
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
        // A frozen entry on a draft could not be corrected: the saver changes it now, the run is stale until recomputed, then pays it once.
        val version = c.query("SELECT version FROM payroll_monthly_entry WHERE period_id = '$period'") { it.getInt(1) }.single()
        c.saveEntry(period, file, bonus = 25_000, version = version).andExpect(status().isOk)
        c.act(run, "submit", c.hr).expectError(409, "PRL_RUN_ENTRIES_CHANGED")
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        assertEquals(25_000, c.hr.get("$runs/$run").concepts("A-1")["BONO_EXTRA"])
        c.approve(run)
        assertEquals(listOf("INTEGRADA"), c.entryStatus(period, file))
        assertEquals(25_000L, c.paid(period, "A-1"))
    }

    @Test
    fun `TC-PRL-024-02 a discarded run leaves its entries drafts and the next run pays them once`() {
        val c = Company()
        val file = c.file("A-1", admin = true)
        val period = c.monthPeriod()
        c.saveEntry(period, file, bonus = 10_000).andExpect(status().isCreated)
        val first = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.act(first, "discard", c.hr).andExpect(status().isOk)
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, file))
        assertEquals(0L, c.paid(period, "A-1"))
        val next = c.prepare(period, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(10_000, c.hr.get("$runs/$next").concepts("A-1")["BONO_EXTRA"])
        c.approve(next)
        assertEquals(listOf("INTEGRADA"), c.entryStatus(period, file))
        assertEquals(10_000L, c.paid(period, "A-1"))
        // A discarded entry is marked, not deleted, and moves the staleness mark: a discard after the computation refuses the submission.
        val other = Company()
        val code = other.file("A-9", admin = true)
        val month = other.monthPeriod()
        other.saveEntry(month, code, bonus = 5_000).andExpect(status().isCreated)
        val run = other.prepare(month, "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        val entry = other.query("SELECT id::text FROM payroll_monthly_entry WHERE period_id = '$month'") { it.getString(1) }.single()
        other.hr.post("$monthlyEntries/$entry/discard", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        assertEquals(listOf("DESCARTADA"), other.entryStatus(month, code))
        other.act(run, "submit", other.hr).expectError(409, "PRL_RUN_ENTRIES_CHANGED")
        other.act(run, "recompute", other.hr).andExpect(status().isOk)
        assertNull(other.hr.get("$runs/$run").concepts("A-9")["BONO_EXTRA"])
    }

    @Test
    fun `TC-PRL-021-27 the saver of an entry is barred from the approval and a held case, an administrator too, after a return too`() {
        val c = Company()
        listOf("G-1", "G-2", "G-3", "G-4").forEach { c.file(it, method = if (it == "G-2" || it == "G-3") "CHEQUE" else null) }
        val admin = c.file("A-1", admin = true, frequency = "QUINCENAL")
        val period = c.open("Q2", "2026-11")
        c
            .import(
                period,
                row("G-1", "2026-11-17", hours = 14_000),
                row("G-2", "2026-11-18", hours = 12_000),
                row("G-3", "2026-11-19", hours = 10_000),
                row("G-4", "2026-11-20", hours = 9_000),
            ).andExpect(status().isCreated)
        c.validate(period).andExpect(status().isOk)
        // The saver holds every payroll permission, an administrator's: the bar is the person's, whatever the profile.
        val saver =
            signedIn(
                c.tenant,
                PrlPermissions.PREPARE,
                PrlPermissions.REVIEW,
                PrlPermissions.APPROVE,
                PrlPermissions.VALIDATE,
                PrlPermissions.VOID,
                PrlPermissions.PAY,
                PrlPermissions.READ,
            )
        c.saveEntry(period, admin, bonus = 10_000, client = saver).andExpect(status().isCreated)
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        val g4 = c.staff(run).getValue("G-4").first
        c.verifyBanks()
        c.verifyOnSubmit = false
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.mark(run, g4).andExpect(status().isCreated)
        c.act(run, "approve", saver).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        // A return and a new submission: the entry is frozen again, the saver is still a maker, the approval is still refused.
        c.act(run, "reject", c.manager, """{"reason":"Revisar"}""").andExpect(status().isOk)
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, admin))
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals(listOf("EN_PLANILLA"), c.entryStatus(period, admin))
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        val case = c.mark(run, g4).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "approve", saver).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        c.caseAct(case, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        c
            .caseAct(case, "release", saver)
            .expectError(422, "PRL_MAKER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("RELEASER"))
            .andExpect(jsonPath("$.params.source").value("MONTHLY_ENTRY"))
        c.caseAct(case, "release", c.manager).andExpect(status().isOk)
    }

    /** A company with four guards and an administrator of the second fortnight, validated: the run of TC-PRL-021-27's shape. */
    private fun operatorRun(c: Company): Pair<String, String> {
        listOf("G-1", "G-2", "G-3", "G-4").forEach { c.file(it, method = if (it == "G-2" || it == "G-3") "CHEQUE" else null) }
        c.file("A-1", admin = true, frequency = "QUINCENAL")
        val period = c.open("Q2", "2026-11")
        c
            .import(
                period,
                row("G-1", "2026-11-17", hours = 14_000),
                row("G-2", "2026-11-18", hours = 12_000),
                row("G-3", "2026-11-19", hours = 10_000),
                row("G-4", "2026-11-20", hours = 9_000),
            ).andExpect(status().isCreated)
        c.validate(period).andExpect(status().isOk)
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        c.verifyBanks()
        c.verifyOnSubmit = false
        return run to c.staff(run).getValue("G-4").first
    }

    private val everyPermission =
        arrayOf(
            PrlPermissions.PREPARE,
            PrlPermissions.REVIEW,
            PrlPermissions.APPROVE,
            PrlPermissions.VALIDATE,
            PrlPermissions.VOID,
            PrlPermissions.PAY,
            PrlPermissions.READ,
        )

    @Test
    fun `TC-PRL-021-31 a card saver, replaced or not, is barred from the approval and a held case, an administrator too`() {
        val c = Company()
        val (run, g4) = operatorRun(c)
        val saver = signedIn(c.tenant, *everyPermission)
        val replaced = signedIn(c.tenant, *everyPermission)
        val g1 = c.staff(run).getValue("G-1").first
        // `replaced` saves G-1's card first and `saver` takes it over; the submitter's own cards are saved by the fixture for the rest
        replaced.post("$runs/$run/cards/$g1", """{"checked":true}""", c.version(run)).andExpect(status().isCreated)
        saver.post("$runs/$run/cards/$g1", """{"checked":true}""", c.version(run)).andExpect(status().isOk)
        val body = OperatorFixtures.checkBody(c.hr, run)
        // the fixture's cards by the submitter replace the saver's: the saver and the replaced one are still makers, the rows are never removed
        c.act(run, "submit", c.hr, body).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        val case = c.mark(run, g4).andExpect(status().isCreated).read<String>("$.id")
        listOf(saver, replaced).forEach {
            c.act(run, "approve", it).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        }
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        c.caseAct(case, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        listOf(saver, replaced).forEach {
            c
                .caseAct(case, "release", it)
                .expectError(422, "PRL_MAKER_NOT_INDEPENDENT")
                .andExpect(jsonPath("$.params.role").value("RELEASER"))
                .andExpect(jsonPath("$.params.source").value("CARD"))
        }
        c.caseAct(case, "release", c.manager).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-021-32 the generator of the report is barred from the approval and a held case when another prepared the run`() {
        val c = Company()
        val (run, g4) = operatorRun(c)
        val submitter = signedIn(c.tenant, *everyPermission)
        c.act(run, "submit", submitter).andExpect(status().isOk)
        assertEquals(
            listOf(c.userOf("submitted_by", run).toString()),
            c.query("SELECT user_id::text FROM payroll_run_maker WHERE run_id = '$run' AND source = 'OPERATOR_REPORT'") { it.getString(1) },
        )
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        val case = c.mark(run, g4).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "approve", submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        c.caseAct(case, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        c
            .caseAct(
                case,
                "release",
                submitter,
            ).expectError(422, "PRL_MAKER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("RELEASER"))
        c.caseAct(case, "release", c.manager).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-021-28 an entry of a file the roster leaves out is not frozen or integrated while it is unpaid`() {
        val c = Company()
        c.confirmControl = false
        val paid = c.file("A-1", admin = true, frequency = "QUINCENAL")
        val left = c.file("A-2", admin = true, frequency = "QUINCENAL")
        val period = c.open("Q2", "2026-11")
        c.validate(period).andExpect(status().isOk)
        c.saveEntry(period, paid, bonus = 10_000).andExpect(status().isCreated)
        val ghost = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.READ)
        c.saveEntry(period, left, bonus = 20_000, client = ghost).andExpect(status().isCreated)
        // A hire dated after the cut-off takes the second file off the roster (ALTA_POSTERIOR), as the owner's correction of its hire date.
        c.owner("ALTER TABLE payroll_salary DISABLE TRIGGER payroll_salary_guard_tg")
        try {
            c.owner("UPDATE payroll_salary SET valid_from = DATE '2026-12-15' WHERE payroll_employee_id = '$left' AND kind = 'INGRESO'")
        } finally {
            c.owner("ALTER TABLE payroll_salary ENABLE TRIGGER payroll_salary_guard_tg")
        }
        c.owner("UPDATE payroll_employee SET hire_date = DATE '2026-12-15', version = version + 1 WHERE id = '$left'")
        ControlFixtures.confirm(c.hr, period, "QUINCENAL")
        val run = c.prepare(period).andExpect(status().isCreated)
        assertEquals(listOf("A-1"), run.read<List<String>>("$.employees[*].employeeCode"))
        val id = run.read<String>("$.id")
        val leftEntry =
            c
                .query(
                    "SELECT id::text FROM payroll_monthly_entry WHERE payroll_employee_id = '$left'",
                ) { it.getString(1) }
                .single()
        // The database refuses to freeze an entry into a run that has no line of its file, the owner's write included.
        assertEquals(
            "23514",
            c.refused(
                "UPDATE payroll_monthly_entry SET status = 'EN_PLANILLA', run_id = '$id', version = version + 1 WHERE id = '$leftEntry'",
            ),
        )
        c.approve(id)
        assertEquals(listOf("INTEGRADA"), c.entryStatus(period, paid))
        assertEquals(listOf("BORRADOR"), c.entryStatus(period, left))
        assertEquals(10_000L, c.paid(period, "A-1"))
        assertEquals(0L, c.paid(period, "A-2"))
        // The saver of the unpaid entry is no maker of the run.
        val makers =
            c
                .query(
                    "SELECT count(*) FROM payroll_run_maker WHERE run_id = '$id' AND user_id = " +
                        "(SELECT saved_by FROM payroll_monthly_entry WHERE payroll_employee_id = '$left')",
                ) { it.getInt(1) }
                .single()
        assertEquals(0, makers)
    }

    private companion object {
        const val CUSTOMER = "CLI-2026-000001"
    }
}
