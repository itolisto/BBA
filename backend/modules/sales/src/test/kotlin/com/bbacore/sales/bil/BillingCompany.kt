package com.bbacore.sales.bil

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.LocalDate
import java.util.UUID

/**
 * A company for batch billing's tests (slice 21a): an institutional customer taken to `ACTIVO` through its round, its contracts, posts,
 * rentals and rates written as the owner role (as `payroll`'s `PeriodApiTest` writes them), and its attendance through payroll's own
 * endpoints: guards' files, their post assignments, a period's import and its validation by another person (BR-PRL-023). Every
 * person and company here is invented.
 */
internal class BillingCompany(
    private val signIn: (UUID, Array<out String>) -> TestClient,
) {
    val tenant: UUID = TestTenants.create()
    val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
    val project: UUID = TestDimensions.project(tenant, "001")
    val service: UUID = product("SERVICIO")
    val preparer: TestClient = client(BilPermissions.READ, BilPermissions.PREPARE)
    val reviewer: TestClient = client(BilPermissions.READ, BilPermissions.REVIEW)
    val reader: TestClient = client(BilPermissions.READ)
    private val hr: TestClient =
        client(
            "payroll.read",
            "payroll.employee",
            "payroll.attendance",
            "employee.read",
            "employee.create",
            "customer.read",
        )
    val validator: TestClient = client("payroll.validate", "payroll.read")
    private var codes = 0
    private var cuis = 4_100_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    fun client(vararg permissions: String): TestClient = signIn(tenant, permissions)

    fun idOf(client: TestClient): UUID = UUID.fromString(client.get("/api/v1/me").read<String>("$.user.id"))

    fun owner(vararg sql: String) {
        TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { s -> sql.forEach { s.executeUpdate(it) } } }
    }

    /** The SQLState of [sql] run as the owner in one transaction (committed when it passes), or null when it passes. */
    fun refused(vararg sql: String): String? = (runCatching { owner(*sql) }.exceptionOrNull() as SQLException?)?.sqlState

    fun query(sql: String): List<Map<String, Any?>> = TestTenants.query(tenant, sql)

    private fun product(kind: String): UUID =
        UUID.randomUUID().also {
            owner(
                "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, consumable) VALUES ('$it', '$tenant', " +
                    "'SEG-${it.toString().take(6).uppercase()}', 'Servicio de seguridad', '$kind', false, false)",
                "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$it', 0, 4500)",
            )
        }

    /** An `INSTITUCIONAL` customer taken to `ACTIVO` through its round; exempt until [exemptUntil] when given. Its code. */
    fun customer(
        name: String = "Cliente institucional ${codes + 1}, S.A.",
        exemptUntil: LocalDate? = null,
    ): Customer {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val n = ++codes
        val code = "CLI-2026-${"%06d".format(n)}"
        val exemption = exemptUntil?.let { "true, 'EXE-$n', '$it'" } ?: "false, NULL, NULL"
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'CUSTOMER', '$id', 1, now())",
            step(round, "SUBMIT"),
            "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                "fiscal_verified, vat_exempt, exemption_document, exemption_valid_until, segment, created_by, updated_by) VALUES ('$id', " +
                "'$tenant', '$code', 'PENDIENTE_VALIDACION', '$round', '$name', '${5_700_000 + n}', 'NIT', 'EMPRESA', true, $exemption, " +
                "'INSTITUCIONAL', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        owner(
            step(round, "VALIDATE"),
            "UPDATE customer SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
            step(round, "APPROVE"),
            "UPDATE customer SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
        )
        return Customer(id, code)
    }

    /** The customer stopped (`BLOQUEADO`), as the owner. */
    fun block(customer: Customer) =
        owner(
            "UPDATE customer SET status = 'BLOQUEADO', stop_reason = 'Prueba', stopped_at = now(), stopped_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '${customer.id}'",
        )

    private fun step(
        round: UUID,
        kind: String,
    ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
        "VALUES ('$tenant', '$round', '$kind', '${UUID.randomUUID()}', now())"

    /** A contract of [customer] billed by [frequency] (null: not batch-billed) at the company's branch. */
    fun contract(
        customer: Customer,
        reference: String,
        frequency: String? = Frequency.QUINCENAL,
        validTo: LocalDate? = null,
    ): Contract {
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, project_id, frequency, branch_id, valid_to) " +
                "VALUES ('$id', '$tenant', '${customer.id}', '$reference', 'Sede $reference', '$project', " +
                "${frequency?.let { "'$it'" } ?: "NULL"}, '$branch', ${validTo?.let { "'$it'" } ?: "NULL"})",
        )
        return Contract(id, reference, customer)
    }

    /** Post [number] (its contract's next) of 360 h a month, rated [rate] from 2026-01-01 when given. */
    fun post(
        contract: Contract,
        number: Int,
        rate: Long? = 10_257,
        monthly: Long = 360_000,
        validTo: LocalDate? = null,
    ): UUID =
        UUID.randomUUID().also {
            owner(
                "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, schedule, " +
                    "shift_hours, monthly_hours, valid_to) VALUES ('$it', '$tenant', '${contract.id}', $number, 'PUESTO', '$service', " +
                    "'Puesto $number', '24x24', 24000, $monthly, ${validTo?.let { d -> "'$d'" } ?: "NULL"})",
            )
            if (rate != null) rate(it, LocalDate.of(2026, 1, 1), rate)
        }

    fun rental(
        contract: Contract,
        number: Int,
        quantity: Long,
        rate: Long? = 45_000,
    ): UUID =
        UUID.randomUUID().also {
            owner(
                "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, quantity) " +
                    "VALUES ('$it', '$tenant', '${contract.id}', $number, 'RENTA', '$service', 'Renta $number', $quantity)",
            )
            if (rate != null) rate(it, LocalDate.of(2026, 1, 1), rate)
        }

    fun rate(
        line: UUID,
        from: LocalDate,
        rate: Long,
    ) = owner(
        "INSERT INTO customer_contract_rate (id, tenant_id, contract_line_id, valid_from, rate) " +
            "VALUES ('${UUID.randomUUID()}', '$tenant', '$line', '$from', $rate)",
    )

    // ---- payroll's attendance, through its endpoints ------------------------------------------------------------------------------

    /** A guard's file (`TURNOS`, `QUINCENAL`) assigned to [post] from 2026-10-01; its code. */
    fun guard(
        code: String,
        post: UUID,
    ): String {
        val partner =
            hr
                .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${cuis++}"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val file =
            hr
                .post(
                    "/api/v1/payroll/employees",
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"TURNOS","frequency":"QUINCENAL",""" +
                        """"position":"Agente","hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","monthlySalary":400228}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val version = hr.get("/api/v1/payroll/employees/$file").read<Int>("$.version")
        hr
            .post(
                "/api/v1/payroll/employees/$file/post-assignments",
                """{"contractLineId":"$post","validFrom":"2026-10-01"}""",
                mapOf("If-Match" to "\"$version\""),
            ).andExpect(status().isCreated)
        return code
    }

    /** Opens payroll's period [kind] (`Q1`, `Q2`) of [month], imports [rows] (when any) and validates it by another person. */
    fun validated(
        kind: String,
        month: String,
        vararg rows: String,
    ): String {
        val period = open(kind, month)
        if (rows.isNotEmpty()) {
            hr
                .post(
                    "$PERIODS/$period/attendance",
                    """{"fileName":"asistencia.csv","fileSha256":"${"b".repeat(64)}","rows":[${rows.joinToString(",")}]}""",
                    key(),
                ).andExpect(status().isCreated)
        }
        validate(period)
        return period
    }

    fun open(
        kind: String,
        month: String,
    ): String = hr.post(PERIODS, """{"kind":"$kind","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")

    fun periodVersion(period: String): Int = hr.get("$PERIODS/$period/attendance").read("$.period.version")

    fun validate(period: String): ResultActions =
        validator
            .post("$PERIODS/$period/validate", null, mapOf("If-Match" to "\"${periodVersion(period)}\""))
            .andExpect(status().isOk)

    /** One attendance row of [code] at [contract]'s post [post] on [date]. */
    fun row(
        code: String,
        contract: Contract,
        post: Int,
        date: String,
        hours: Long = 24_000,
        kind: String = "TURNO",
    ) = """{"employeeCode":"$code","customerCode":"${contract.customer.code}","contractReference":"${contract.reference}",""" +
        """"postNumber":$post,"date":"$date","start":"06:00","end":"06:00","hours":$hours,"kind":"$kind","status":"PRESENTE",""" +
        """"restDay":false}"""

    class Customer(
        val id: UUID,
        val code: String,
    )

    class Contract(
        val id: UUID,
        val reference: String,
        val customer: Customer,
    )

    companion object {
        const val PERIODS = "/api/v1/payroll/periods"

        fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())
    }
}

internal fun <T> ResultActions.read(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

internal fun ResultActions.body(): String = andReturn().response.contentAsString
