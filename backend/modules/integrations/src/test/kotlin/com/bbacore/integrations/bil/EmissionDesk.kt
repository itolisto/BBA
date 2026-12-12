package com.bbacore.integrations.bil

import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

internal const val BILLS = "/api/v1/billing/bills"
internal const val BATCHES = "/api/v1/billing/batches"
private const val PERIODS = "/api/v1/payroll/periods"

/**
 * Slice 21b's fixture: batch billing's pieces on a [SalesCompany] (the chart, the roles, the periods, the sale invoices and the
 * simulated certifier are its own). A contract with posts and rates is written as the owner role; its attendance goes through payroll's
 * endpoints (guards' files, a period's import, its validation by another person), as `sales`' own `BillingCompany` does. Every person
 * and company here is invented.
 */
internal class EmissionDesk(
    val c: SalesCompany,
    private val signIn: (Array<out String>) -> TestClient,
) {
    val project: UUID = TestDimensions.project(c.tenant, "001")
    val preparer: TestClient by lazy { signIn(arrayOf("billing.read", "billing.prepare")) }
    val reviewer: TestClient by lazy { signIn(arrayOf("billing.read", "billing.review")) }
    val emitter: TestClient by lazy {
        signIn(arrayOf("billing.read", "billing.emit", "sale.create", "sale.read", "customer.read", "product.read"))
    }
    val reader: TestClient by lazy { signIn(arrayOf("billing.read", "sale.read")) }
    private val hr: TestClient by lazy {
        signIn(arrayOf("payroll.read", "payroll.employee", "payroll.attendance", "employee.read", "employee.create", "customer.read"))
    }
    private val validator: TestClient by lazy { signIn(arrayOf("payroll.validate", "payroll.read")) }
    private var cuis = 4_300_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    class Contract(
        val id: UUID,
        val reference: String,
        val customer: UUID,
        val customerCode: String,
    )

    class Post(
        val id: UUID,
        val number: Int,
    )

    fun codeOf(customer: UUID): String = c.query("SELECT code FROM customer WHERE id = ?", customer).single()["code"] as String

    fun contract(
        customer: UUID,
        reference: String,
        frequency: String? = "QUINCENAL",
        validTo: LocalDate? = null,
    ): Contract {
        val id = UUID.randomUUID()
        c.owner(
            "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, project_id, frequency, branch_id, valid_to) " +
                "VALUES ('$id', '${c.tenant}', '$customer', '$reference', 'Sede $reference', '$project', " +
                "${frequency?.let { "'$it'" } ?: "NULL"}, '${c.b1}', ${validTo?.let { "'$it'" } ?: "NULL"})",
        )
        return Contract(id, reference, customer, codeOf(customer))
    }

    /** Post [number] of 360 h a month rated [rate] from 2026-01-01. */
    fun post(
        contract: Contract,
        number: Int,
        rate: Long = 10_257,
    ): Post {
        val id = UUID.randomUUID()
        c.owner(
            "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, schedule, " +
                "shift_hours, monthly_hours) VALUES ('$id', '${c.tenant}', '${contract.id}', $number, 'PUESTO', '${c.service}', " +
                "'Puesto $number', '24x24', 24000, 360000)",
        )
        rate(id, LocalDate.of(2026, 1, 1), rate)
        return Post(id, number)
    }

    fun rate(
        line: UUID,
        from: LocalDate,
        rate: Long,
    ) = c.owner(
        "INSERT INTO customer_contract_rate (id, tenant_id, contract_line_id, valid_from, rate) " +
            "VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$line', '$from', $rate)",
    )

    fun guard(
        code: String,
        post: Post,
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
                        """"branchId":"${c.b1}","monthlySalary":400228}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val version = hr.get("/api/v1/payroll/employees/$file").read<Int>("$.version")
        hr
            .post(
                "/api/v1/payroll/employees/$file/post-assignments",
                """{"contractLineId":"${post.id}","validFrom":"2026-10-01"}""",
                mapOf("If-Match" to "\"$version\""),
            ).andExpect(status().isCreated)
        return code
    }

    fun row(
        code: String,
        contract: Contract,
        post: Int,
        date: String,
        hours: Long = 24_000,
    ) = """{"employeeCode":"$code","customerCode":"${contract.customerCode}","contractReference":"${contract.reference}",""" +
        """"postNumber":$post,"date":"$date","start":"06:00","end":"06:00","hours":$hours,"kind":"TURNO","status":"PRESENTE",""" +
        """"restDay":false}"""

    /** Payroll's period [kind] of [month] opened, [rows] imported and validated by another person. */
    fun validated(
        kind: String,
        month: String,
        vararg rows: String,
    ): String {
        val period =
            hr.post(PERIODS, """{"kind":"$kind","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read<String>("$.id")
        if (rows.isNotEmpty()) {
            hr
                .post(
                    "$PERIODS/$period/attendance",
                    """{"fileName":"asistencia.csv","fileSha256":"${"b".repeat(64)}","rows":[${rows.joinToString(",")}]}""",
                    key(),
                ).andExpect(status().isCreated)
        }
        val version = hr.get("$PERIODS/$period/attendance").read<Int>("$.period.version")
        validator.post("$PERIODS/$period/validate", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
        return period
    }

    /**
     * One contract (`CT-1`, `CT-2`, ...) with a post and a guard for each of [customers], whose first quincena of November is
     * validated with [days] full days in one payroll period (a company opens each period once).
     */
    inner class Fleet(
        val customers: List<UUID> = listOf(c.customer()),
        days: Int = 5,
        val rate: Long = 10_257,
    ) {
        val contracts = customers.mapIndexed { i, customer -> contract(customer, "CT-${i + 1}") }
        val posts = contracts.mapIndexed { i, contract -> post(contract, 1, rate) }
        val guards = contracts.mapIndexed { i, _ -> guard("G-${i + 1}", posts[i]) }
        val period: String =
            validated(
                "Q1",
                "2026-11",
                *contracts
                    .flatMapIndexed { i, contract -> (1..days).map { row(guards[i], contract, 1, "2026-11-%02d".format(it)) } }
                    .toTypedArray(),
            )
        val contract: Contract get() = contracts.first()
        val post: Post get() = posts.first()

        /** The pre-invoices of November's first quincena, one per contract in the contracts' order. */
        fun generate(): List<String> {
            val answer =
                preparer.post(BATCHES, """{"month":"2026-11","half":"Q1","contractIds":null}""", key()).andExpect(status().isCreated)
            val refs = answer.read<List<String>>("$.bills[*].contract.reference")
            val ids = answer.read<List<String>>("$.bills[*].id")
            return contracts.map { ids[refs.indexOf(it.reference)] }
        }

        fun billId(): String = generate().first()
    }

    /** UC-BIL-001: an extra service of [post], worked on [date]; its id. */
    fun extra(
        post: Post,
        date: String = "2026-11-03",
        hours: Long = 8_000,
    ): String =
        preparer
            .post(
                "/api/v1/billing/extra-services",
                """{"contractLineId":"${post.id}","workDate":"$date","hours":$hours,"reference":"OS-1"}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    fun bill(id: String): ResultActions = reader.get("$BILLS/$id").andExpect(status().isOk)

    fun version(id: String): Int = bill(id).read("$.version")

    fun review(id: String) {
        reviewer.post("$BILLS/review", """{"bills":[{"id":"$id","version":${version(id)}}]}""", emptyMap()).andExpect(status().isOk)
    }

    /** A pre-invoice generated and reviewed. */
    fun reviewed(f: Fleet): String = f.billId().also { review(it) }

    fun emit(
        vararg ids: String,
        by: TestClient = emitter,
    ): ResultActions =
        by.post("$BILLS/emit", """{"bills":[${ids.joinToString(",") { """{"id":"$it","version":${version(it)}}""" }}]}""", emptyMap())

    fun emitBody(
        body: String,
        by: TestClient = emitter,
    ): ResultActions = by.post("$BILLS/emit", body, emptyMap())
}
